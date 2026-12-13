package org.umamo.render.eval

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.interop.skinning.LiftedChain
import org.umamo.interop.skinning.RefusedChain
import org.umamo.interop.skinning.liftMocSkinning
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.testkit.requireSample
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Differential validation, against the runtime, of an import with its skinning chains lifted into skinned drawables.
 *
 * The runtime poses a bake, which holds each chain as segments welded by glue.  Our eval of the lifted import holds
 * each chain as one mesh, so every lifted mesh is read back through the lift's record as its segments' vertices and
 * hashed the way the runtime hashes the segment.  A segment that agrees with the runtime in the file as stored must
 * still agree lifted: measuring against the stored import rather than a pinned count keeps the gate off the
 * nested-warp residuals the other oracles already carry.
 *
 * Two legs.  A CMO3 project is lifted by vertex UID and compared with the runtime's pose of its bake.  A MOC3 bake is
 * lifted by the signature and compared with the runtime's pose of that same file, which is the bake's own truth.
 *
 * Every pose is handed to both sides: the default, and each parameter that drives a chain at both ends of its keys
 * and between them, where the weights decide where a shared vertex lands.
 *
 * Gated on `relive.dumpModel`, `relive.coreLib`, `cmo3.probe`, and `moc3.samples`.
 */
class LiftedSkinOracleTest {
	/** Where between a parameter's first and last key the in-between pose sits; off every corpus key. */
	private val betweenFraction = 0.37f

	/**
	 * One file imported both ways.
	 *
	 * @property String name The file's base name.
	 * @property File moc3File The bake the runtime poses.
	 * @property PuppetModel asStored The import with its segments and glue as stored.
	 * @property PuppetModel lifted The import with its chains lifted.
	 * @property List<LiftedChain> chains The record of each lifted chain.
	 * @property List<RefusedChain> refused The chains that did not lift.
	 * @property Set<ParameterId> bakedParameters The parameters the bake holds, which are the ones a pose may name.
	 */
	private class LiftedFile(
		val name: String,
		val moc3File: File,
		val asStored: PuppetModel,
		val lifted: PuppetModel,
		val chains: List<LiftedChain>,
		val refused: List<RefusedChain>,
		val bakedParameters: Set<ParameterId>,
	)

	/**
	 * What a leg has found so far.
	 *
	 * @property StringBuilder report The per-file table.
	 */
	private class Tally(val report: StringBuilder) {
		/** Every way a file fell short. */
		val failures = ArrayList<String>()

		/** The files that held a lifted chain. */
		var liftedFiles = 0

		/** The segments that agreed with the runtime away from the default pose. */
		var posedAgreements = 0
	}

	@Test
	fun aLiftedImportAgreesWithTheRuntimeWhereverTheFileAsStoredDoes() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val tally = tallyOf("Lifted imports against the runtime")

		for ((name, cmo3File, moc3File) in corpusTwins()) {
			val root = Cmo3.read(cmo3File).root as? CModelSource ?: continue
			val lifted = Cmo3Import.importModelSource(root, liftSkinning = true)

			if (lifted.liftedChains.isEmpty() && lifted.refusedChains.isEmpty()) {
				continue
			}

			// The runtime refuses a pose that names a parameter its file lacks, and a bake may drop one.
			val bakedParameters = Moc3Import.fromMocDocument(Moc3.read(moc3File.readBytes()), null).parameters.mapTo(HashSet()) { parameter -> parameter.id }
			compare(LiftedFile(name, moc3File, Cmo3Import.fromModelSource(root), lifted.puppet, lifted.liftedChains, lifted.refusedChains, bakedParameters), dumpModel, coreLib, tally)
		}

		conclude(tally, "lifted imports against the runtime")
	}

	@Test
	fun aLiftedBakeAgreesWithTheRuntimeWhereverTheBakeAsStoredDoes() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val tally = tallyOf("Lifted bakes against the runtime")

		for (moc3File in corpusMocs()) {
			val asStored = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(moc3File.readBytes()), null))

			if (asStored.glues.isEmpty()) {
				continue
			}

			val lift = liftMocSkinning(asStored)

			if (lift.lifted.isEmpty() && lift.refused.isEmpty()) {
				continue
			}

			compare(LiftedFile(moc3File.nameWithoutExtension, moc3File, asStored, lift.puppet, lift.lifted, lift.refused, asStored.parameters.mapTo(HashSet()) { parameter -> parameter.id }), dumpModel, coreLib, tally)
		}

		conclude(tally, "lifted bakes against the runtime")
	}

	/**
	 * A leg's empty tally under its table heading.
	 *
	 * @param String title The table's title.
	 * @return Tally The tally.
	 */
	private fun tallyOf(title: String): Tally =
		Tally(
			StringBuilder(
				"## $title\n\n" +
					"| File | Chains | Poses | Segments compared | Agreeing as stored | Agreeing lifted | Other drawables off the stored bits |\n" +
					"| --- | --- | --- | --- | --- | --- | --- |\n",
			),
		)

	/**
	 * Prints a leg's table and holds it to its gate: nothing fell short, and the posed poses compared something.
	 *
	 * @param Tally tally What the leg found.
	 * @param String subject What the leg compared, for the failure message.
	 */
	private fun conclude(tally: Tally, subject: String) {
		println(tally.report)
		assertTrue(tally.failures.isEmpty(), "$subject:\n" + tally.failures.take(20).joinToString("\n"))

		if (tally.liftedFiles == 0) {
			skipTest("no corpus file holds a skinning chain; skipping $subject")
		}

		assertTrue(tally.posedAgreements > 0, "no segment agreed with the runtime away from the default pose, so the posed legs compared nothing")
	}

	/**
	 * Compares one file's lifted import with the runtime, segment by segment and pose by pose, against the same
	 * file imported as stored.
	 *
	 * @param LiftedFile file The file imported both ways.
	 * @param File dumpModel The dump_model binary.
	 * @param File coreLib The runtime to dlopen.
	 * @param Tally tally Takes the file's row and whatever fell short.
	 */
	private fun compare(file: LiftedFile, dumpModel: File, coreLib: File, tally: Tally) {
		val name = file.name

		// A chain that did not lift is compared by nothing here, so it must not pass for agreement.
		if (file.refused.isNotEmpty()) {
			tally.failures.add("$name: ${file.refused.size} chains did not lift, first ${file.refused.first().violations.take(2).map { violation -> violation.description }}")
		}

		if (file.chains.isEmpty()) {
			return
		}

		tally.liftedFiles++
		val evaluator = CpuDeformationEvaluator()
		val chainDrawables = file.chains.flatMapTo(HashSet()) { chain -> chain.segmentIds + chain.drawableId }
		val poses = posesOf(file.lifted, file.chains, file.bakedParameters)
		var compared = 0
		var agreeingStored = 0
		var agreeingLifted = 0
		var othersOff = 0

		for ((poseIndex, pose) in poses.withIndex()) {
			val dump = runOracleDump(dumpModel, coreLib, file.moc3File, pose.mapKeys { (parameterId, _) -> parameterId.raw })
			val storedWorld = evaluator.evaluate(file.asStored, pose).worldPositions
			val liftedWorld = evaluator.evaluate(file.lifted, pose).worldPositions

			for (chain in file.chains) {
				val merged = liftedWorld[chain.drawableId]

				for ((segmentIndex, segmentId) in chain.segmentIds.withIndex()) {
					val entry = dump.entries[segmentId.raw] ?: continue
					val vertices = chain.segmentVertices[segmentIndex]

					// A bake of another revision of the mesh is no oracle for it.
					if (entry.vtx != vertices.size) {
						continue
					}

					val liftedSegment = merged?.let { positions -> FloatArray(vertices.size * 2) { componentIndex -> positions[vertices[componentIndex / 2] * 2 + componentIndex % 2] } }
					val storedAgrees = agreesWith(storedWorld[segmentId], entry, dump)
					val liftedAgrees = agreesWith(liftedSegment, entry, dump)
					compared++

					if (storedAgrees) {
						agreeingStored++

						if (poseIndex > 0) {
							tally.posedAgreements++
						}
					}

					if (liftedAgrees) {
						agreeingLifted++
					}

					if (storedAgrees && !liftedAgrees) {
						tally.failures.add("$name ${segmentId.raw} at pose $poseIndex: agrees with the runtime as stored, not lifted")
					}
				}
			}

			// Nothing outside the chains moves: the rest of the puppet evaluates on the stored import's bits.
			for (drawable in file.lifted.drawables) {
				if (drawable.id in chainDrawables) {
					continue
				}

				val stored = storedWorld[drawable.id]
				val other = liftedWorld[drawable.id]

				if ((stored == null) != (other == null) || (stored != null && other != null && !stored.contentEquals(other))) {
					othersOff++
				}
			}
		}

		tally.report.append("| $name | ${file.chains.size} | ${poses.size} | $compared | $agreeingStored | $agreeingLifted | $othersOff |\n")

		if (othersOff > 0) {
			tally.failures.add("$name: $othersOff drawables outside the chains evaluate off the stored import's bits")
		}

		if (compared == 0) {
			tally.failures.add("$name: no segment was compared")
		}
	}

	/**
	 * Whether our positions for a segment are the runtime's: hidden on both sides, or drawn on both with a matching
	 * position hash.
	 *
	 * @param FloatArray? world Our positions for the segment, or null when our eval hides it.
	 * @param OracleEntry entry The runtime's dump of the segment.
	 * @param OracleDump dump The dump, for the canvas transform.
	 * @return Boolean True when the two agree.
	 */
	private fun agreesWith(world: FloatArray?, entry: OracleEntry, dump: OracleDump): Boolean {
		if (world == null) {
			return oracleNeverEvaluated(entry)
		}

		return !oracleNeverEvaluated(entry) && oracleCloseEnough(oracleTransformedHash(world, dump.originX, -dump.originY, dump.pixelsPerUnit), entry.vposH)
	}

	/**
	 * The poses a lifted file is compared at: the default, then every parameter that drives a chain at its first
	 * key, its last, and between the two.
	 *
	 * A chain is driven by what keys its influences' deformers, each with the deformers above it, and by what keys
	 * its influences' own offsets.
	 *
	 * @param PuppetModel puppet The lifted puppet.
	 * @param List<LiftedChain> chains Its lifted chains.
	 * @param Set<ParameterId> bakedParameters The parameters the bake holds, which are the ones a pose may name.
	 * @return List<Map<ParameterId, Float>> The poses, the default first.
	 */
	private fun posesOf(puppet: PuppetModel, chains: List<LiftedChain>, bakedParameters: Set<ParameterId>): List<Map<ParameterId, Float>> {
		val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
		val keysByParameter = LinkedHashMap<ParameterId, Pair<Float, Float>>()

		/**
		 * Widens each of the axes' parameters to cover the axis's keys.
		 *
		 * @param List<KeyformAxis> axes The axes.
		 */
		fun cover(axes: List<KeyformAxis>) {
			for (axis in axes) {
				if (axis.keys.isEmpty() || axis.parameterId !in bakedParameters) {
					continue
				}

				val known = keysByParameter[axis.parameterId]
				val first = minOf(known?.first ?: axis.keys.first(), axis.keys.first())
				val last = maxOf(known?.second ?: axis.keys.last(), axis.keys.last())
				keysByParameter[axis.parameterId] = first to last
			}
		}

		for (chain in chains) {
			for (influence in drawableById[chain.drawableId]?.skin?.influences.orEmpty()) {
				cover(influence.offsetGrid?.axes.orEmpty())

				for (deformer in puppet.deformerChain(influence.deformerId)) {
					when (deformer) {
						is Deformer.Rotation -> cover(deformer.geometryGrid?.axes.orEmpty())
						is Deformer.Warp -> cover(deformer.geometryGrid?.axes.orEmpty())
					}
				}
			}
		}

		return listOf(
			emptyMap(),
			keysByParameter.mapValues { (_, keys) -> keys.first },
			keysByParameter.mapValues { (_, keys) -> keys.second },
			keysByParameter.mapValues { (_, keys) -> keys.first + (keys.second - keys.first) * betweenFraction },
		)
	}
}