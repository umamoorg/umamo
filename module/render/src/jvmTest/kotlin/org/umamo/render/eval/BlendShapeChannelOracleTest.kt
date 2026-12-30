package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.model.BlendShape
import org.umamo.format.moc3.model.BlendShapeKeyform
import org.umamo.format.moc3.model.Rgb
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.runtime.model.ParameterId
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Posed differential test for blend-shape opacity and multiply/screen color deltas against the
 * official Cubism Core oracle.
 *
 * Derives poses directly from format records carrying non-zero channel deltas (color deltas are
 * additive, so zero is identity).  Gated on `relive.dumpModel`, `relive.coreLib`, and `moc3.samples`.
 */
class BlendShapeChannelOracleTest {
	/** Caps the poses per model so a densely-keyed rig cannot turn this into a multi-minute run. */
	private val maximumPosesPerModel = 12

	/**
	 * Whether [color] carries any additive contribution (absent or all-zero rows contribute nothing).
	 *
	 * @param Rgb? color The delta row.
	 * @return Boolean True when the row would change the result.
	 */
	private fun isNonZero(color: Rgb?): Boolean =
		color != null && (color.r != 0f || color.g != 0f || color.b != 0f)

	/**
	 * Whether [keyform] carries a non-zero opacity or color delta.
	 *
	 * @param BlendShapeKeyform keyform One key's delta payload.
	 * @return Boolean True when a channel would move.
	 */
	private fun carriesChannelDelta(keyform: BlendShapeKeyform): Boolean =
		when (keyform) {
			is BlendShapeKeyform.Mesh -> {
				keyform.form.opacity != 0f || isNonZero(keyform.form.multiplyColor) || isNonZero(keyform.form.screenColor)
			}

			is BlendShapeKeyform.Warp -> {
				keyform.form.opacity != 0f || isNonZero(keyform.form.multiplyColor) || isNonZero(keyform.form.screenColor)
			}

			is BlendShapeKeyform.Rotation -> {
				keyform.form.opacity != 0f || isNonZero(keyform.form.multiplyColor) || isNonZero(keyform.form.screenColor)
			}

			is BlendShapeKeyform.Part -> {
				false
			}
		}

	/**
	 * The poses that activate each record carrying a channel delta: its driving parameter set to the
	 * key position of the key whose row is non-zero, everything else left at its default.
	 *
	 * @param MocDocument document The decoded model.
	 * @return List<Map<String, Float>> One pose per (record, interesting key).
	 */
	private fun channelDeltaPoses(document: MocDocument): List<Map<String, Float>> {
		val poses = LinkedHashSet<Map<String, Float>>()

		for (record: BlendShape in document.blendShapes) {
			val parameterId = document.parameters.getOrNull(record.parameterIndex)?.id ?: continue

			for (keyIndex in record.keyforms.indices) {
				if (keyIndex == record.neutralKeyIndex || !carriesChannelDelta(record.keyforms[keyIndex])) {
					continue
				}

				val keyPosition = record.keyPositions.getOrNull(keyIndex) ?: continue
				poses.add(mapOf(parameterId to keyPosition))
			}
		}

		return poses.take(maximumPosesPerModel)
	}

	@Test
	fun blendShapeChannelDeltasMatchTheOracle() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val samples =
			System.getProperty("moc3.samples")
				?.let(::File)
				?.takeIf { it.isDirectory }
				?.walkTopDown()
				// work/ holds our own bake outputs - same model, different name, no new coverage.
				?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
				?.sortedBy { it.name }
				?.toList()
				.orEmpty()
		Assume.assumeTrue("[oracle] absent -Dmoc3.samples", samples.isNotEmpty())

		var comparedDrawableStates = 0
		var posedModels = 0
		val mismatches = ArrayList<String>()

		for (mocFile in samples) {
			val mocDocument = runCatching { Moc3.read(mocFile.readBytes()) }.getOrNull() ?: continue
			val poses = channelDeltaPoses(mocDocument)

			if (poses.isEmpty()) {
				continue
			}

			posedModels++
			// Match the app's ingest path; the compared channels are rebase-invariant.
			val puppet = org.umamo.render.restMeshesToCanvasSpace(Moc3Import.fromMocDocument(mocDocument, null))
			println("[oracle] ${mocFile.name}: ${poses.size} blend-shape channel-delta poses")

			for (pose in poses) {
				val dump = runOracleDump(dumpModel, coreLib, mocFile, pose)
				val parameterValues = pose.entries.associate { ParameterId(it.key) to it.value }
				val inputs = preparePose(puppet, parameterValues)

				for (drawableInputs in inputs.drawables) {
					val oracleEntry = dump.entries[drawableInputs.drawableId.raw] ?: continue

					if (oracleNeverEvaluated(oracleEntry)) {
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

		// Require at least one posed model so the gate cannot pass vacuously (modelC carries non-zero deltas).
		assertTrue(posedModels > 0, "no corpus model carried a blend-shape channel delta to pose")
		println(
			"[oracle] blend-shape channels: $comparedDrawableStates drawable states across $posedModels models, " +
				"${mismatches.size} mismatches",
		)
		assertTrue(
			mismatches.isEmpty(),
			"blend-shape channel deltas disagree with the oracle:\n" + mismatches.take(20).joinToString("\n"),
		)
	}

	/**
	 * Records a channel mismatch when ours differs from the oracle beyond tolerance.
	 *
	 * @param ArrayList mismatches The shared collector.
	 * @param String    label      The model/pose/drawable identifier.
	 * @param String    channel    Which channel is being compared.
	 * @param Float     oracle     The oracle's value.
	 * @param Float     ours       Our evaluated value.
	 */
	private fun checkChannel(mismatches: ArrayList<String>, label: String, channel: String, oracle: Float, ours: Float) {
		if (!oracleCloseEnough(oracle.toDouble(), ours.toDouble())) {
			mismatches.add("$label $channel: oracle=$oracle ours=$ours")
		}
	}
}