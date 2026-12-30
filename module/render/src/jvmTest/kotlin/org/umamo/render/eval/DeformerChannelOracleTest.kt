package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.model.Deformer
import org.umamo.format.moc3.model.RotationDeformer
import org.umamo.format.moc3.model.WarpDeformer
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.runtime.model.ParameterId
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Posed differential validation of deformer channel cascading (opacity, multiply, screen) against
 * the Umamo C++ runtime.
 *
 * Reads [MocDocument] directly to find deformers with non-identity channels and derives a sweep over
 * their driving parameters' key positions and midpoints.
 *
 * Gated on `relive.dumpModel`, `relive.coreLib`, and `moc3.samples`; skips when absent.
 */
class DeformerChannelOracleTest {
	/** Cubism identity: fully opaque, white multiply, black screen. */
	private val opaque = 1f
	private val multiplyIdentity = Triple(1f, 1f, 1f)
	private val screenIdentity = Triple(0f, 0f, 0f)

	/** How many midpoints to insert between consecutive key positions on a swept axis. */
	private val midpointsPerSegment = 1

	/** Caps the poses per model so a densely-keyed rig cannot turn this into a multi-minute run. */
	private val maximumPosesPerModel = 24

	@Test
	fun deformerChannelsCascadeToDrawablesLikeTheOracle() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val samples =
			System.getProperty("moc3.samples")
				?.let(::File)
				?.takeIf { it.isDirectory }
				?.walkTopDown()
				// work/ holds our own bake outputs - same model, different name, no new coverage.
				?.filter { it.isFile && it.extension == "moc3" && "work" !in it.path.split(File.separatorChar) }
				?.sortedBy { it.name }
				?.toList()
				.orEmpty()
		Assume.assumeTrue("[oracle] absent -Dmoc3.samples", samples.isNotEmpty())

		var comparedModels = 0
		var comparedDrawableStates = 0
		var skippedNeverEvaluated = 0
		val mismatches = ArrayList<String>()

		for (mocFile in samples) {
			val mocDocument = runCatching { Moc3.read(mocFile.readBytes()) }.getOrNull() ?: continue
			val drivingParameters = parametersDrivingChannelledDeformers(mocDocument)

			if (drivingParameters.isEmpty()) {
				continue
			}

			// Rebase to canvas space to match the app's ingest path (channels are rebase-invariant).
			val puppet = org.umamo.render.restMeshesToCanvasSpace(Moc3Import.fromMocDocument(mocDocument, null))
			val poses = derivePoses(mocDocument, drivingParameters)
			comparedModels++
			println("[oracle] ${mocFile.name}: ${drivingParameters.size} channelled-deformer parameters, ${poses.size} poses")

			for (pose in poses) {
				val dump = runOracleDump(dumpModel, coreLib, mocFile, pose)
				val parameterValues = pose.entries.associate { ParameterId(it.key) to it.value }
				val inputs = preparePose(puppet, parameterValues)

				for (drawableInputs in inputs.drawables) {
					val oracleEntry = dump.entries[drawableInputs.drawableId.raw] ?: continue

					/*
					 * The runtime skips art meshes whose binding or ancestor deformer is out of its keyed
					 * parameter range, leaving all fields zeroed.  Umamo evaluates them live; exclude them
					 * here so this test isolates the channel cascade.
					 */
					if (oracleNeverEvaluated(oracleEntry)) {
						skippedNeverEvaluated++

						continue
					}

					comparedDrawableStates++
					val label = "${mocFile.name} pose=$pose ${drawableInputs.drawableId.raw}"
					checkChannel(mismatches, label, "op", oracleEntry.opacity, drawableInputs.opacity)

					if (oracleEntry.multiplyRgba.size == 4 && oracleEntry.screenRgba.size == 4) {
						checkChannel(mismatches, label, "mulR", oracleEntry.multiplyRgba[0], drawableInputs.multiplyColor.red)
						checkChannel(mismatches, label, "mulG", oracleEntry.multiplyRgba[1], drawableInputs.multiplyColor.green)
						checkChannel(mismatches, label, "mulB", oracleEntry.multiplyRgba[2], drawableInputs.multiplyColor.blue)
						checkChannel(mismatches, label, "scrR", oracleEntry.screenRgba[0], drawableInputs.screenColor.red)
						checkChannel(mismatches, label, "scrG", oracleEntry.screenRgba[1], drawableInputs.screenColor.green)
						checkChannel(mismatches, label, "scrB", oracleEntry.screenRgba[2], drawableInputs.screenColor.blue)
					}
				}
			}
		}

		Assume.assumeTrue("[oracle] no corpus model authors a deformer channel", comparedModels > 0)
		assertTrue(
			mismatches.isEmpty(),
			"deformer-channel cascade mismatches (${mismatches.size} of $comparedDrawableStates drawable states):\n" +
				mismatches.take(40).joinToString("\n") +
				if (mismatches.size > 40) "\n… and ${mismatches.size - 40} more" else "",
		)
		println(
			"[oracle] compared $comparedDrawableStates drawable channel states across $comparedModels models, " +
				"all within tolerance ($skippedNeverEvaluated skipped as never-evaluated by the oracle)",
		)
	}

	/**
	 * Finds the parameters driving any deformer that authors a non-identity opacity or color.
	 *
	 * @param MocDocument mocDocument The decoded model.
	 * @return Map<String, FloatArray> Parameter id → the key positions of the axes that drive one.
	 */
	private fun parametersDrivingChannelledDeformers(mocDocument: MocDocument): Map<String, FloatArray> {
		val driving = LinkedHashMap<String, FloatArray>()

		for (deformer in mocDocument.deformers) {
			if (!authorsAChannel(deformer)) {
				continue
			}

			val binding = mocDocument.keyformBinding(deformer.keyformBindingIndex) ?: continue

			for (axis in binding.axes) {
				val parameter = mocDocument.parameters.getOrNull(axis.parameterIndex) ?: continue
				// Union the key positions when several channelled deformers share a parameter, so a
				// sweep visits every key any of them is authored at.
				val existing = driving[parameter.id]
				driving[parameter.id] =
					if (existing == null) {
						axis.keyPositions.copyOf()
					} else {
						(existing.toSortedSet() + axis.keyPositions.toSortedSet()).toFloatArray()
					}
			}
		}

		return driving
	}

	/**
	 * Whether any of this deformer's keyforms departs from the identity channels.
	 *
	 * @param Deformer deformer The warp or rotation deformer.
	 * @return Boolean True when it authors an opacity or color worth sweeping.
	 */
	private fun authorsAChannel(deformer: Deformer): Boolean {
		val channels =
			when (deformer) {
				is WarpDeformer -> deformer.keyforms.map { Triple(it.opacity, it.multiplyColor, it.screenColor) }
				is RotationDeformer -> deformer.keyforms.map { Triple(it.opacity, it.multiplyColor, it.screenColor) }
			}

		return channels.any { (opacity, multiplyColor, screenColor) ->
			opacity != opaque ||
				(multiplyColor != null && Triple(multiplyColor.r, multiplyColor.g, multiplyColor.b) != multiplyIdentity) ||
				(screenColor != null && Triple(screenColor.r, screenColor.g, screenColor.b) != screenIdentity)
		}
	}

	/**
	 * Builds a pose sweep: the default pose, then each driving parameter moved alone across its key
	 * positions and segment midpoints.
	 *
	 * @param MocDocument mocDocument       The decoded model (for parameter defaults).
	 * @param Map         drivingParameters Parameter id → key positions to visit.
	 * @return List<Map<String, Float>> The poses to evaluate, default pose first.
	 */
	private fun derivePoses(mocDocument: MocDocument, drivingParameters: Map<String, FloatArray>): List<Map<String, Float>> {
		val poses = ArrayList<Map<String, Float>>()
		poses.add(emptyMap())

		for ((parameterId, keyPositions) in drivingParameters) {
			val parameter = mocDocument.parameters.firstOrNull { it.id == parameterId } ?: continue
			val sorted = keyPositions.distinct().sorted()
			val visits = ArrayList<Float>(sorted)

			for (keyIndex in 0 until sorted.size - 1) {
				val low = sorted[keyIndex]
				val high = sorted[keyIndex + 1]

				for (step in 1..midpointsPerSegment) {
					visits.add(low + (high - low) * step / (midpointsPerSegment + 1f))
				}
			}

			// Keep raw key positions (even outside [min, max]) so both evaluators exercise clamping/wrapping.
			for (value in visits.distinct().sorted()) {
				// Skip the default - the empty pose already covers it, and repeating it wastes a dump.
				if (value == parameter.defaultValue) {
					continue
				}

				poses.add(mapOf(parameterId to value))

				if (poses.size >= maximumPosesPerModel) {
					println("[oracle] pose sweep capped at $maximumPosesPerModel; later parameters not visited")

					return poses
				}
			}
		}

		return poses
	}

	private fun checkChannel(mismatches: ArrayList<String>, label: String, channel: String, oracle: Float, ours: Float) {
		if (!oracleCloseEnough(oracle.toDouble(), ours.toDouble())) {
			mismatches.add("$label $channel: oracle=$oracle ours=$ours")
		}
	}
}