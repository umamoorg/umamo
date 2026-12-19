package org.umamo.render.eval

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.interop.skinning.LiftedChain
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.testkit.requireSample
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Differential validation, against the runtime, of a CMO3 imported with its skinning chains lifted into skinned
 * drawables.
 *
 * The runtime poses the editor's bake, which holds each chain as segments welded by glue.  Our eval of the lifted
 * import holds each chain as one mesh, so every lifted mesh is read back through the lift's record as its segments'
 * vertices and hashed the way the runtime hashes the segment.  A segment that agrees with the runtime in the file as
 * stored must still agree lifted: measuring against the stored import rather than a pinned count keeps the gate off
 * the nested-warp residuals the other oracles already carry.
 *
 * Every pose is handed to both sides: the default, and each parameter that drives a chain at both ends of its keys
 * and between them, where the weights decide where a shared vertex lands.
 *
 * Gated on `relive.dumpModel`, `relive.coreLib`, `cmo3.probe`, and `moc3.samples`.
 */
class LiftedSkinOracleTest {
	/** Where between a parameter's first and last key the in-between pose sits; off every corpus key. */
	private val betweenFraction = 0.37f

	@Test
	fun aLiftedImportAgreesWithTheRuntimeWhereverTheFileAsStoredDoes() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val evaluator = CpuDeformationEvaluator()
		val report =
			StringBuilder(
				"## Lifted imports against the runtime\n\n" +
					"| File | Chains | Poses | Segments compared | Agreeing as stored | Agreeing lifted | Other drawables off the stored bits |\n" +
					"| --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		var liftedFiles = 0
		var posedAgreements = 0

		for ((name, cmo3File, moc3File) in corpusTwins()) {
			val root = Cmo3.read(cmo3File).root as? CModelSource ?: continue
			val lifted = Cmo3Import.importModelSource(root, liftSkinning = true)

			// A chain that did not lift is compared by nothing here, so it must not pass for agreement.
			if (lifted.refusedChains.isNotEmpty()) {
				failures.add("$name: ${lifted.refusedChains.size} chains did not lift, first ${lifted.refusedChains.first().violations.take(2).map { violation -> violation.description }}")
			}

			if (lifted.liftedChains.isEmpty()) {
				continue
			}

			liftedFiles++
			val asStored = Cmo3Import.fromModelSource(root)
			val chainDrawables = lifted.liftedChains.flatMapTo(HashSet()) { chain -> chain.segmentIds + chain.drawableId }
			// The runtime refuses a pose that names a parameter its file lacks, and a bake may drop one.
			val bakedParameters = Moc3Import.fromMocDocument(Moc3.read(moc3File.readBytes()), null).parameters.mapTo(HashSet()) { parameter -> parameter.id }
			val poses = posesOf(lifted.puppet, lifted.liftedChains, bakedParameters)
			var compared = 0
			var agreeingStored = 0
			var agreeingLifted = 0
			var othersOff = 0

			for ((poseIndex, pose) in poses.withIndex()) {
				val dump = runOracleDump(dumpModel, coreLib, moc3File, pose.mapKeys { (parameterId, _) -> parameterId.raw })
				val storedWorld = evaluator.evaluate(asStored, pose).worldPositions
				val liftedWorld = evaluator.evaluate(lifted.puppet, pose).worldPositions

				for (chain in lifted.liftedChains) {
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
								posedAgreements++
							}
						}

						if (liftedAgrees) {
							agreeingLifted++
						}

						if (storedAgrees && !liftedAgrees) {
							failures.add("$name ${segmentId.raw} at pose $poseIndex: agrees with the runtime as stored, not lifted")
						}
					}
				}

				// Nothing outside the chains moves: the rest of the puppet evaluates on the stored import's bits.
				for (drawable in lifted.puppet.drawables) {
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

			report.append("| $name | ${lifted.liftedChains.size} | ${poses.size} | $compared | $agreeingStored | $agreeingLifted | $othersOff |\n")

			if (othersOff > 0) {
				failures.add("$name: $othersOff drawables outside the chains evaluate off the stored import's bits")
			}

			if (compared == 0) {
				failures.add("$name: no segment was compared")
			}
		}

		println(report)

		assertTrue(failures.isEmpty(), "lifted imports against the runtime:\n" + failures.take(20).joinToString("\n"))

		if (liftedFiles == 0) {
			skipTest("no corpus twin holds a skinning chain; skipping the lifted import oracle")
		}

		assertTrue(posedAgreements > 0, "no segment agreed with the runtime away from the default pose, so the posed legs compared nothing")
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