package org.umamo.render.eval

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.interop.skinning.LiftedChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.liftMocSkinning
import org.umamo.interop.skinning.lowerSkins
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.testkit.requireSample
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Differential validation, against the runtime, of what the MOC3 export writes a skin as.
 *
 * Our eval holds a skinned drawable as one mesh whose vertices its deformers share by weight.  The export cuts it
 * into segments welded by glue (docs/format/MOC3.md §5.6), and the runtime poses that file.  So each vertex of each
 * written segment is set beside our position for the skin's vertex it was cut from: the cut means what the skin
 * means when the two are at one place.
 *
 * Our eval and the runtime's do not place a vertex on the same bits, least of all under nested warps, so each
 * vertex is held to the distance its own placements are already apart by.  A skin's vertex is a weighted mean of
 * where each of its deformers puts it and where its parent does, so it can sit no farther from the runtime's than
 * the farthest of those.  Two more files give them: the source with its chains' glue taken out, where each
 * segment's vertices rest where its own deformer puts them, and the puppet with no weights at all, where each
 * drawable's rest where its parent does.
 *
 * Four legs over every corpus file with a chain, a bake merged by the signature and a project merged by vertex
 * UID.  With no file at hand every object of a chain is made by the lowering's rule alone.  Then three changes to a
 * skin, written back onto the file's own chain: its last deformer taken out, whose weight goes back to the parent, a
 * weight moved between the two deformers that share a vertex, and every weight of the skin changed, with some of what
 * the first deformer carries alone left to the parent.
 *
 * Every pose is handed to both sides: the default, and each parameter that drives a skin at both ends of its keys
 * and between them, where the weights decide where a shared vertex lands.
 *
 * Gated on `relive.dumpModel`, `relive.coreLib`, `cmo3.probe`, and `moc3.samples`.
 */
class LoweredSkinOracleTest {
	private val outputDirectory = File("build/lowered-skin")

	/**
	 * One corpus file with its chains merged.
	 *
	 * @property String       name         The file's name, with what kind of file it is.
	 * @property PuppetModel  asStored     The import with its segments and glue as stored.
	 * @property PuppetModel  merged       The import with its chains merged.
	 * @property StoredChains storedChains The file, for a lowering to write a skin back onto.
	 */
	private class Source(val name: String, val asStored: PuppetModel, val merged: PuppetModel, val storedChains: StoredChains) {
		/** The record of each merged chain. */
		val chains: List<LiftedChain> get() = storedChains.chains
	}

	/**
	 * One puppet to export and pose, either a source's merged puppet as it is or with a skin changed.
	 *
	 * @property String        label           What was done to it.
	 * @property PuppetModel   session         The puppet.
	 * @property StoredChains? storedChains    The file to write its skins back onto, or null to write them by rule.
	 * @property Boolean       changesItsSkins Whether the puppet's skins are not the source's, so its file cannot be either.
	 */
	private class Case(val label: String, val session: PuppetModel, val storedChains: StoredChains?, val changesItsSkins: Boolean = false)

	/**
	 * What a leg has found so far.
	 *
	 * @property StringBuilder report The per-file table.
	 */
	private class Tally(val report: StringBuilder) {
		/** Every way a file fell short. */
		val failures = ArrayList<String>()

		/** The exports that held a written chain. */
		var exports = 0

		/** The vertices compared away from the default pose whose own placements agree with the runtime closely. */
		var closelyBoundPosed = 0
	}

	/**
	 * Every corpus file with a chain that merges: each bake, and each project that has a bake beside it.
	 *
	 * @return List<Source> The files.
	 */
	private fun sources(): List<Source> =
		buildList {
			for (moc3File in corpusMocs()) {
				val asStored = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(moc3File.readBytes()), null))

				if (asStored.glues.isEmpty()) {
					continue
				}

				val lift = liftMocSkinning(asStored)

				if (lift.lifted.isNotEmpty()) {
					add(Source("${moc3File.nameWithoutExtension}.moc3", asStored, lift.puppet, StoredChains(asStored, lift.puppet, lift.lifted)))
				}
			}

			for ((name, cmo3File, _) in corpusTwins()) {
				val root = Cmo3.read(cmo3File).root as? CModelSource ?: continue
				val imported = Cmo3Import.importModelSource(root, liftSkinning = true)

				imported.storedChains?.let { storedChains -> add(Source("$name.cmo3", imported.stored, imported.puppet, storedChains)) }
			}
		}

	@Test
	fun aSkinWrittenByRuleAlonePosesAsTheSkinDoes() {
		compareEach("Skins written with no file at hand, against the runtime") { source -> Case("by rule", source.merged, null) }
	}

	@Test
	fun aSkinWithItsLastDeformerTakenOutPosesAsTheSkinDoes() {
		compareEach("Skins with their last deformer taken out, written onto their file, against the runtime") { source ->
			Case("last deformer out", source.merged.withSkins(source.chains) { skin -> SkinBinding(skin.influences.dropLast(1)) }, source.storedChains, changesItsSkins = true)
		}
	}

	@Test
	fun aSkinWithAWeightMovedPosesAsTheSkinDoes() {
		compareEach("Skins with a weight moved, written onto their file, against the runtime") { source ->
			Case("weight moved", source.merged.withSkins(source.chains, ::withAWeightMoved), source.storedChains, changesItsSkins = true)
		}
	}

	@Test
	fun aSkinReweightedThroughoutPosesAsTheSkinDoes() {
		compareEach("Skins with every weight changed, written onto their file, against the runtime") { source ->
			Case("reweighted throughout", source.merged.withSkins(source.chains, ::reweightedThroughout), source.storedChains, changesItsSkins = true)
		}
	}

	/**
	 * The puppet with each merged chain's skin changed.
	 *
	 * @param List<LiftedChain> chains The merged chains.
	 * @param Function          change What a skin becomes, or the skin itself to leave it.
	 * @return PuppetModel The changed puppet.
	 */
	private fun PuppetModel.withSkins(chains: List<LiftedChain>, change: (SkinBinding) -> SkinBinding): PuppetModel {
		val skinnedIds = chains.mapTo(HashSet()) { chain -> chain.drawableId }

		return copy(drawables = drawables.map { drawable -> if (drawable.id in skinnedIds) drawable.copy(skin = drawable.skin?.let(change)) else drawable })
	}

	/**
	 * A skin with half of what one deformer carries of a vertex given to the other deformer that carries it.
	 *
	 * @param SkinBinding skin The skin.
	 * @return SkinBinding The changed skin; the skin itself when no vertex is carried by exactly two deformers.
	 */
	private fun withAWeightMoved(skin: SkinBinding): SkinBinding {
		val vertexCount = (skin.influences.maxOfOrNull { influence -> influence.vertices.maxOrNull() ?: -1 } ?: -1) + 1
		val shared = (0 until vertexCount).firstOrNull { vertexIndex -> skin.influences.count { influence -> vertexIndex in influence.vertices } == 2 } ?: return skin
		val (giver, taker) = skin.influences.filter { influence -> shared in influence.vertices }
		val moved = giver.weights[giver.vertices.indexOf(shared)] * 0.5f

		return SkinBinding(
			skin.influences.map { influence ->
				when (influence) {
					giver -> influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(shared)] -= moved })
					taker -> influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(shared)] += moved })
					else -> influence
				}
			},
		)
	}

	/**
	 * A skin with every weight that can move moved, and no vertex under more than two deformers: what two deformers share
	 * goes halfway to an even split, and what the first deformer carries alone keeps three quarters of its weight, the
	 * rest going to the parent.
	 *
	 * @param SkinBinding skin The skin.
	 * @return SkinBinding The changed skin.
	 */
	private fun reweightedThroughout(skin: SkinBinding): SkinBinding {
		val holderCount = HashMap<Int, Int>()
		skin.influences.forEach { influence -> influence.vertices.forEach { vertexIndex -> holderCount.merge(vertexIndex, 1, Int::plus) } }

		return SkinBinding(
			skin.influences.mapIndexed { influenceIndex, influence ->
				influence.copy(
					weights =
						FloatArray(influence.memberCount) { memberIndex ->
							val weight = influence.weights[memberIndex]

							when {
								holderCount.getValue(influence.vertices[memberIndex]) == 2 -> weight * 0.5f + 0.25f
								influenceIndex == 0 -> weight * 0.75f
								else -> weight
							}
						},
				)
			},
		)
	}

	/**
	 * Runs one leg: exports each source's case, has the runtime pose it, and holds the leg to its gate.
	 *
	 * @param String   title  The leg's table title.
	 * @param Function caseOf The puppet to export for a source.
	 */
	private fun compareEach(title: String, caseOf: (Source) -> Case) {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val tally =
			Tally(
				StringBuilder(
					"## $title\n\n" +
						"| File | Chains | Poses | Vertices compared | Farthest from the runtime, px | Farthest its own placements are, px | Vertices closely bound |\n" +
						"| --- | --- | --- | --- | --- | --- | --- |\n",
				),
			)
		outputDirectory.mkdirs()

		for (source in sources()) {
			compare(source, caseOf(source), dumpModel, coreLib, tally)
		}

		println(tally.report)
		assertTrue(tally.failures.isEmpty(), "$title:\n" + tally.failures.take(20).joinToString("\n"))

		if (tally.exports == 0) {
			skipTest("no corpus file holds a skinning chain; skipping the lowered skins")
		}

		assertTrue(tally.closelyBoundPosed > 0, "no vertex whose placements agree with the runtime to $CLOSE_PIXELS px was compared away from the default pose, so the posed legs showed nothing")
	}

	/**
	 * How far apart two meshes' vertices are at one place in each, along the axis they differ most on.
	 *
	 * @param FloatArray first       One mesh's vertices, x then y.
	 * @param Int        firstPlace  The vertex's place in it.
	 * @param FloatArray second      The other mesh's vertices.
	 * @param Int        secondPlace The vertex's place in that one.
	 * @return Float The distance in pixels.
	 */
	private fun apart(first: FloatArray, firstPlace: Int, second: FloatArray, secondPlace: Int): Float =
		maxOf(abs(first[firstPlace * 2] - second[secondPlace * 2]), abs(first[firstPlace * 2 + 1] - second[secondPlace * 2 + 1]))

	/**
	 * Exports one puppet, has the runtime pose the file, and sets each vertex of each written segment beside our
	 * position for the skin's vertex it was cut from.
	 *
	 * @param Source source    The file the puppet came from.
	 * @param Case   case      The puppet to export.
	 * @param File   dumpModel The dump_model binary.
	 * @param File   coreLib   The runtime to dlopen.
	 * @param Tally  tally     Takes the export's row and whatever fell short.
	 */
	private fun compare(source: Source, case: Case, dumpModel: File, coreLib: File, tally: Tally) {
		val name = "${source.name} (${case.label})"
		val lowered = lowerSkins(case.session, case.storedChains)

		if (lowered.limitedDrawableIds.isNotEmpty()) {
			tally.failures.add("$name: ${lowered.limitedDrawableIds.size} skins have no exact form in a file, so nothing can be said of them")
		}

		// Each segment's vertices where its own deformer puts them: the file as stored, its chains unwelded.
		val storedSegmentIds = source.chains.flatMapTo(HashSet()) { chain -> chain.segmentIds }
		val unwelded = source.asStored.copy(glues = source.asStored.glues.filterNot { glue -> glue.meshA in storedSegmentIds && glue.meshB in storedSegmentIds })
		// Each drawable's vertices where its parent alone puts them: the puppet with no weights, shown.
		val skinnedIds = lowered.chains.mapTo(HashSet()) { chain -> chain.drawableId }
		val unweighted = case.session.copy(drawables = case.session.drawables.map { drawable -> if (drawable.id in skinnedIds) drawable.copy(skin = null, isVisible = true) else drawable })
		val writtenBytes = Moc3.write(Moc3Export.toMocDocument(case.session, storedChains = case.storedChains).document)
		val unweldedFile = File(outputDirectory, "${source.name}.unwelded.moc3").apply { writeBytes(Moc3.write(Moc3Export.toMocDocument(unwelded).document)) }
		val unweightedFile = File(outputDirectory, "${source.name}.unweighted.moc3").apply { writeBytes(Moc3.write(Moc3Export.toMocDocument(unweighted).document)) }
		val writtenFile = File(outputDirectory, "${source.name}.${case.label.replace(' ', '-')}.moc3").apply { writeBytes(writtenBytes) }

		if (case.changesItsSkins && writtenBytes.contentEquals(Moc3.write(Moc3Export.toMocDocument(source.asStored).document))) {
			tally.failures.add("$name: the change wrote the file its source writes, so nothing was changed")
		}

		val evaluator = CpuDeformationEvaluator()
		val storedChainOf = source.chains.associateBy { chain -> chain.drawableId }
		val bakedParameters = case.session.parameters.mapTo(HashSet<ParameterId>()) { parameter -> parameter.id }
		val poses = skinOraclePoses(case.session, skinnedIds, bakedParameters)
		var compared = 0
		var closelyBound = 0
		var farthest = 0f
		var farthestBound = 0f
		tally.exports++

		for ((poseIndex, pose) in poses.withIndex()) {
			val named = pose.mapKeys { (parameterId, _) -> parameterId.raw }
			val unweldedDump = runOracleDump(dumpModel, coreLib, unweldedFile, named, withPositions = true)
			val unweightedDump = runOracleDump(dumpModel, coreLib, unweightedFile, named, withPositions = true)
			val writtenDump = runOracleDump(dumpModel, coreLib, writtenFile, named, withPositions = true)
			val unweldedWorld = evaluator.evaluate(unwelded, pose).worldPositions
			val unweightedWorld = evaluator.evaluate(unweighted, pose).worldPositions
			val sessionWorld = evaluator.evaluate(case.session, pose).worldPositions

			for (chain in lowered.chains) {
				val skinned = sessionWorld[chain.drawableId]

				if (skinned == null) {
					tally.failures.add("$name ${chain.drawableId.raw} at pose $poseIndex: our eval does not show the skinned drawable")

					continue
				}

				// Per vertex of the skinned mesh: the farthest any one placement of it sits from the runtime's.
				val bound = FloatArray(chain.vertexCount)
				val isBound = BooleanArray(chain.vertexCount)
				val record = storedChainOf[chain.drawableId]

				record?.segmentIds?.forEachIndexed { segmentIndex, segmentId ->
					val ours = unweldedWorld[segmentId]
					val theirs = oracleCanvasPositions(unweldedDump, segmentId.raw)

					if (ours != null && theirs != null && ours.size == theirs.size) {
						record.segmentVertices[segmentIndex].forEachIndexed { place, vertexIndex ->
							if (vertexIndex < bound.size) {
								bound[vertexIndex] = maxOf(bound[vertexIndex], apart(ours, place, theirs, place))
								isBound[vertexIndex] = true
							}
						}
					}
				}

				val parentOurs = unweightedWorld[chain.drawableId]
				val parentTheirs = oracleCanvasPositions(unweightedDump, chain.drawableId.raw)

				if (parentOurs != null && parentTheirs != null && parentOurs.size == parentTheirs.size && parentOurs.size == bound.size * 2) {
					for (vertexIndex in bound.indices) {
						bound[vertexIndex] = maxOf(bound[vertexIndex], apart(parentOurs, vertexIndex, parentTheirs, vertexIndex))
					}
				} else {
					// Without where the parent puts a vertex, nothing bounds one the parent holds weight on.
					isBound.fill(false)
				}

				for ((segmentIndex, segmentId) in chain.segmentIds.withIndex()) {
					val theirs = oracleCanvasPositions(writtenDump, segmentId.raw)
					val vertices = chain.segmentVertices[segmentIndex]

					if (theirs == null || theirs.size != vertices.size * 2) {
						tally.failures.add("$name ${segmentId.raw} at pose $poseIndex: the runtime shows ${theirs?.let { positions -> positions.size / 2 } ?: "no such mesh"} where the cut has ${vertices.size} vertices")

						continue
					}

					var worstOver = 0f

					for ((place, vertexIndex) in vertices.withIndex()) {
						if (!isBound[vertexIndex]) {
							continue
						}

						val distance = apart(skinned, vertexIndex, theirs, place)
						compared++
						farthest = maxOf(farthest, distance)
						farthestBound = maxOf(farthestBound, bound[vertexIndex])
						worstOver = maxOf(worstOver, distance - bound[vertexIndex])

						if (bound[vertexIndex] <= CLOSE_PIXELS) {
							closelyBound++

							if (poseIndex > 0) {
								tally.closelyBoundPosed++
							}
						}
					}

					if (worstOver > SLACK_PIXELS) {
						tally.failures.add("$name ${segmentId.raw} of ${chain.drawableId.raw} at pose $poseIndex: a vertex sits $worstOver px farther from the runtime's than any one placement of it does")
					}
				}
			}
		}

		tally.report.append("| ${source.name} | ${lowered.chains.size} | ${poses.size} | $compared | $farthest | $farthestBound | $closelyBound |\n")

		if (compared == 0) {
			tally.failures.add("$name: no vertex was compared")
		}
	}

	private companion object {
		/**
		 * How much farther from the runtime's a written vertex may sit than its own placements do, in pixels: what
		 * rounding a weighted mean costs on a canvas a few thousand pixels wide.
		 */
		const val SLACK_PIXELS = 0.005f

		/** The distance, in pixels, under which a vertex's own placements count as agreeing with the runtime. */
		const val CLOSE_PIXELS = 0.05f
	}
}