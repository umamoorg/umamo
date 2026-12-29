package org.umamo.interop.skinning

import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.OrgChild
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the lowering on every skinning chain of the corpus, from both ends.
 *
 * Lowered onto its own file, a lifted import comes back as that file: no difference a model diff reports, every
 * list in the file's order, and every array of every chain object on the file's bits.  That is what lets an export
 * of an untouched lifted document write nothing.
 *
 * Lowered with no file at hand, as a `.uma` saved from the same document is, the same skins come out as the same
 * meshes, weights, and keyforms under whatever ids the editor's rule gives, which the test counts against the
 * file's own.  Lifted from that, they are the skins they were: what an export writes for a skin is a skin again when
 * its file is opened.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class SkinningRoundTripProbeTest {
	@Test
	fun aLiftedFileLowersBackToWhatItHolds() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the skinning round-trip probe")
		}

		val report = StringBuilder("## Lowered onto its file, per file\n\n| File | Chains | Chain objects | Off the file's bits | Model diff | Lists out of order |\n| --- | --- | --- | --- | --- | --- |\n")
		val failures = ArrayList<String>()
		var chainCount = 0

		for (file in files) {
			val stored = file.puppet ?: continue
			val imported = file.lifted ?: continue
			val storedChains = imported.storedChains

			if (storedChains == null) {
				failures.add("${file.name}: no chain lifted")

				continue
			}

			val lowered = lowerSkins(imported.puppet, storedChains)
			val diff = diffPuppetModels(stored, lowered.puppet)
			val loweredById = lowered.puppet.drawables.associateBy { drawable -> drawable.id }
			val chainObjects = imported.liftedChains.flatMap { chain -> chain.segmentIds + listOfNotNull(chain.originalId) }
			val offBits = chainObjects.flatMap { id -> bitDifferences(stored.drawables.first { drawable -> drawable.id == id }, loweredById[id]) }
			val glueDifferences = glueBitDifferences(stored.glues, lowered.puppet.glues)
			val outOfOrder =
				listOfNotNull(
					"drawables".takeIf { stored.drawables.map { drawable -> drawable.id } != lowered.puppet.drawables.map { drawable -> drawable.id } },
					"parts".takeIf { stored.parts.map { part -> part.id } != lowered.puppet.parts.map { part -> part.id } },
					"glues".takeIf { stored.glues.map { glue -> Triple(glue.meshA, glue.meshB, glue.id) } != lowered.puppet.glues.map { glue -> Triple(glue.meshA, glue.meshB, glue.id) } },
					"root children".takeIf { stored.rootChildren != lowered.puppet.rootChildren },
					"part children".takeIf { stored.parts.associate { part -> part.id to part.children } != lowered.puppet.parts.associate { part -> part.id to part.children } },
					"deformer parts".takeIf { stored.deformers.associate { deformer -> deformer.id to deformer.partId } != lowered.puppet.deformers.associate { deformer -> deformer.id to deformer.partId } },
					"render tree".takeIf { stored.renderRoot != lowered.puppet.renderRoot },
				)
			chainCount += lowered.chains.size
			report.append("| ${file.name} | ${lowered.chains.size} | ${chainObjects.size} | ${offBits.size + glueDifferences.size} | ${if (diff.isEmpty) "empty" else "not empty"} | ${outOfOrder.ifEmpty { listOf("none") }.joinToString()} |\n")

			if (!diff.isEmpty) {
				failures.add("${file.name}: lowered onto its file, the model differs from the file: $diff".take(DIFFERENCE_LENGTH))
			}

			failures.addAll((offBits + glueDifferences).take(DIFFERENCES_SHOWN).map { difference -> "${file.name}: $difference" })
			failures.addAll(outOfOrder.map { list -> "${file.name}: the $list are not in the file's order" })

			if (lowered.puppet.drawables.any { drawable -> drawable.skin != null }) {
				failures.add("${file.name}: a drawable still has a skin")
			}

			if (lowered.limitedDrawableIds.isNotEmpty()) {
				failures.add("${file.name}: ${lowered.limitedDrawableIds.map { id -> id.raw }} gave weight up")
			}
		}

		println(report)
		assertTrue(failures.isEmpty(), "a lifted file does not lower back to itself:\n" + failures.take(FAILURES_SHOWN).joinToString("\n"))

		if (files.map { file -> file.name }.containsAll(SKINNED_MODELS)) {
			assertEquals(19, chainCount, "lowered chains")
		}
	}

	@Test
	fun aSkinNoFileHoldsLowersToTheSameMeshesAndWeights() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the skinning round-trip probe")
		}

		val report =
			StringBuilder(
				"## Lowered with no file, per file\n\n| File | Chains | Segments | Differences | Segment ids as the file's | Segment names | Part ids | Glue ids | Hidden meshes made |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		var segmentTotal = 0
		var segmentIdsKept = 0
		var partIdsKept = 0
		var glueTotal = 0
		var glueIdsKept = 0

		for (file in files) {
			val stored = file.puppet ?: continue
			val imported = file.lifted ?: continue
			val lowered = lowerSkins(imported.puppet)
			val storedById = stored.drawables.associateBy { drawable -> drawable.id }
			val loweredById = lowered.puppet.drawables.associateBy { drawable -> drawable.id }
			val loweredChainOf = lowered.chains.associateBy { chain -> chain.drawableId }
			var differences = 0
			var idsKept = 0
			var namesKept = 0
			var partsKept = 0
			var gluesKept = 0
			var glues = 0
			var segments = 0

			for (record in imported.liftedChains) {
				val chain = loweredChainOf[record.drawableId]

				if (chain == null || chain.segmentIds.size != record.segmentIds.size) {
					failures.add("${file.name} / ${record.drawableId.raw}: ${chain?.segmentIds?.size} segments against ${record.segmentIds.size}")

					continue
				}

				val found = ArrayList<String>()
				val storedSegments = record.segmentIds.map { id -> storedById.getValue(id) }
				val loweredSegments = chain.segmentIds.map { id -> loweredById.getValue(id) }
				segments += storedSegments.size

				for (segmentIndex in storedSegments.indices) {
					val storedSegment = storedSegments[segmentIndex]
					val loweredSegment = loweredSegments[segmentIndex]
					found.addAll(segmentDifferences(storedSegment, record.segmentVertices[segmentIndex], loweredSegment, chain.segmentVertices[segmentIndex]))
					idsKept += if (storedSegment.id == loweredSegment.id) 1 else 0
					namesKept += if (storedSegment.name == loweredSegment.name) 1 else 0
				}

				for (storedGlue in stored.glues) {
					val indexA = record.segmentIds.indexOf(storedGlue.meshA)
					val indexB = record.segmentIds.indexOf(storedGlue.meshB)

					if (indexA < 0 || indexB < 0) {
						continue
					}

					glues++
					val loweredGlue = lowered.puppet.glues.firstOrNull { glue -> glue.meshA == chain.segmentIds[indexA] && glue.meshB == chain.segmentIds[indexB] }

					if (loweredGlue == null) {
						found.add("no glue between segments $indexA and $indexB")

						continue
					}

					gluesKept += if (storedGlue.id == loweredGlue.id) 1 else 0

					if (weightsByVertex(storedGlue, record.segmentVertices[indexA]) != weightsByVertex(loweredGlue, chain.segmentVertices[indexA])) {
						found.add("glue $indexA to $indexB: pairs or weights")
					}
				}

				val storedPart = stored.parts.firstOrNull { part -> OrgChild.Drawable(record.segmentIds.first()) in part.children }
				partsKept += if (storedPart != null && storedPart.id == chain.partId) 1 else 0
				differences += found.size
				failures.addAll(found.take(DIFFERENCES_SHOWN).map { difference -> "${file.name} / ${record.drawableId.raw}: $difference" })
			}

			val hiddenMade = lowered.chains.count { chain -> chain.originalId != null }
			segmentTotal += segments
			segmentIdsKept += idsKept
			partIdsKept += partsKept
			glueTotal += glues
			glueIdsKept += gluesKept
			report.append("| ${file.name} | ${lowered.chains.size} | $segments | $differences | $idsKept | $namesKept | $partsKept | $gluesKept of $glues | $hiddenMade |\n")

			if (lowered.limitedDrawableIds.isNotEmpty()) {
				failures.add("${file.name}: ${lowered.limitedDrawableIds.map { id -> id.raw }} gave weight up")
			}
		}

		println(report)
		println("## Lowered with no file, ids\n\n- $segmentIdsKept of $segmentTotal segment ids, $partIdsKept part ids, and $glueIdsKept of $glueTotal glue ids are the file's own")
		assertTrue(failures.isEmpty(), "a skin lowered with no file is not its file's meshes and weights:\n" + failures.take(FAILURES_SHOWN).joinToString("\n"))
	}

	@Test
	fun aSkinLoweredWithNoFileLiftsBackToTheSkinItWas() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the skinning round-trip probe")
		}

		val report = StringBuilder("## Lowered with no file and lifted again, per file\n\n| File | Skins | Lifted again | Refused | Model diff | Lists changed |\n| --- | --- | --- | --- | --- | --- |\n")
		val failures = ArrayList<String>()
		var liftedAgain = 0

		for (file in files) {
			val session = file.lifted?.puppet ?: continue
			val skins = session.drawables.count { drawable -> drawable.skin != null }
			val relift = reliftedAfterLowering(session)
			val diff = diffPuppetModels(session, relift.puppet)
			val changedLists =
				listOfNotNull(
					"drawables".takeIf { session.drawables.map { drawable -> drawable.id } != relift.puppet.drawables.map { drawable -> drawable.id } },
					"parts".takeIf { session.parts != relift.puppet.parts },
					"root children".takeIf { session.rootChildren != relift.puppet.rootChildren },
					"deformer parts".takeIf { session.deformers.associate { deformer -> deformer.id to deformer.partId } != relift.puppet.deformers.associate { deformer -> deformer.id to deformer.partId } },
					"glues".takeIf { session.glues.map { glue -> Triple(glue.meshA, glue.meshB, glue.id) } != relift.puppet.glues.map { glue -> Triple(glue.meshA, glue.meshB, glue.id) } },
					"render tree".takeIf { session.renderRoot != relift.puppet.renderRoot },
				)
			liftedAgain += relift.lifted.size
			report.append("| ${file.name} | $skins | ${relift.lifted.size} | ${relift.refused.size} | ${if (diff.isEmpty) "empty" else "not empty"} | ${changedLists.ifEmpty { listOf("none") }.joinToString()} |\n")

			for (refused in relift.refused) {
				failures.add("${file.name}: ${refused.segmentIds.first().raw} is refused: ${refused.violations.take(DIFFERENCES_SHOWN).map { violation -> violation.description }}")
			}

			if (!diff.isEmpty) {
				failures.add("${file.name}: lifted again, the model differs from the one lowered: $diff".take(DIFFERENCE_LENGTH))
			}

			failures.addAll(changedLists.map { list -> "${file.name}: the $list are not as they were" })
		}

		println(report)
		assertTrue(failures.isEmpty(), "a skin lowered with no file does not lift back to itself:\n" + failures.take(FAILURES_SHOWN).joinToString("\n"))

		if (files.map { file -> file.name }.containsAll(SKINNED_MODELS)) {
			assertEquals(19, liftedAgain, "skins lifted again")
		}
	}

	/**
	 * Where a lowered drawable is not its file's drawable, bit for bit, in what places and draws its vertices.
	 *
	 * @param Drawable  stored  The file's drawable.
	 * @param Drawable? lowered The lowered drawable under the same id.
	 * @return List<String> The differences.
	 */
	private fun bitDifferences(stored: Drawable, lowered: Drawable?): List<String> {
		val label = stored.id.raw
		val storedMesh = stored.mesh
		val loweredMesh = lowered?.mesh

		if (lowered == null || storedMesh == null || loweredMesh == null) {
			return listOf("$label: not in the lowered puppet, or no mesh")
		}

		val storedCells = stored.geometryGrid?.cells.orEmpty()
		val loweredCells = lowered.geometryGrid?.cells.orEmpty()

		return listOfNotNull(
			"$label: canvas positions".takeIf { !sameBits(storedMesh.positions, loweredMesh.positions) },
			"$label: base positions".takeIf { !sameBits(storedMesh.localPositions, loweredMesh.localPositions) },
			"$label: UVs".takeIf { !sameBits(storedMesh.uvs, loweredMesh.uvs) },
			"$label: triangles".takeIf { !storedMesh.indices.contentEquals(loweredMesh.indices) },
			"$label: keyform cells".takeIf {
				storedCells.size != loweredCells.size ||
					storedCells.indices.any { cellIndex -> !storedCells[cellIndex].coordinate.contentEquals(loweredCells[cellIndex].coordinate) || !sameBits(storedCells[cellIndex].form.positionDeltas, loweredCells[cellIndex].form.positionDeltas) }
			},
			"$label: name, parent, or what is seen".takeIf {
				stored.name != lowered.name ||
					stored.parentDeformerId != lowered.parentDeformerId ||
					stored.isVisible != lowered.isVisible ||
					stored.isSelectable != lowered.isSelectable ||
					stored.maskedBy != lowered.maskedBy ||
					stored.drawOrder.toRawBits() != lowered.drawOrder.toRawBits() ||
					stored.opacity.toRawBits() != lowered.opacity.toRawBits() ||
					stored.atlasTileId != lowered.atlasTileId
			},
		)
	}

	/**
	 * Where the lowered glues are not the file's, glue for glue and bit for bit.
	 *
	 * @param List<Glue> stored  The file's glues.
	 * @param List<Glue> lowered The lowered puppet's.
	 * @return List<String> The differences.
	 */
	private fun glueBitDifferences(stored: List<Glue>, lowered: List<Glue>): List<String> {
		if (stored.size != lowered.size) {
			return listOf("${lowered.size} glues against ${stored.size}")
		}

		return stored.indices.mapNotNull { glueIndex ->
			val storedGlue = stored[glueIndex]
			val loweredGlue = lowered[glueIndex]
			val samePairs =
				storedGlue.pairs.size == loweredGlue.pairs.size &&
					storedGlue.pairs.indices.all { pairIndex ->
						val storedPair = storedGlue.pairs[pairIndex]
						val loweredPair = loweredGlue.pairs[pairIndex]

						storedPair.indexA == loweredPair.indexA &&
							storedPair.indexB == loweredPair.indexB &&
							storedPair.weightA.toRawBits() == loweredPair.weightA.toRawBits() &&
							storedPair.weightB.toRawBits() == loweredPair.weightB.toRawBits()
					}

			"glue ${storedGlue.meshA.raw} to ${storedGlue.meshB.raw}: pairs, weights, id, or intensity".takeIf {
				!samePairs || storedGlue.id != loweredGlue.id || storedGlue.intensity.toRawBits() != loweredGlue.intensity.toRawBits() || storedGlue.meshA != loweredGlue.meshA || storedGlue.meshB != loweredGlue.meshB
			}
		}
	}

	/**
	 * Where a segment lowered with no file is not its file's segment, each vertex found through the skinned mesh's
	 * numbering, since the two hold their vertices in different orders.
	 *
	 * @param Drawable stored          The file's segment.
	 * @param IntArray storedVertices  The skinned mesh's vertex of each of its vertices.
	 * @param Drawable lowered         The lowered segment.
	 * @param IntArray loweredVertices The skinned mesh's vertex of each of its vertices.
	 * @return List<String> The differences.
	 */
	private fun segmentDifferences(stored: Drawable, storedVertices: IntArray, lowered: Drawable, loweredVertices: IntArray): List<String> {
		val label = "${stored.id.raw} as ${lowered.id.raw}"
		val storedMesh = stored.mesh ?: return listOf("$label: the file's segment has no mesh")
		val loweredMesh = lowered.mesh ?: return listOf("$label: the lowered segment has no mesh")

		if (storedVertices.sorted() != loweredVertices.sorted()) {
			return listOf("$label: vertex set")
		}

		val loweredPlaceOf = loweredVertices.withIndex().associate { (place, vertexIndex) -> vertexIndex to place }
		val places = IntArray(storedVertices.size) { place -> loweredPlaceOf.getValue(storedVertices[place]) }
		val storedCells = stored.geometryGrid?.cells.orEmpty()
		val loweredCells = lowered.geometryGrid?.cells.orEmpty()
		val storedTriangles = (0 until storedMesh.indices.size / 3).mapTo(HashSet()) { triangleIndex -> canonicalTriangle(List(3) { corner -> storedVertices[storedMesh.indices[triangleIndex * 3 + corner]] }) }
		val loweredTriangles = (0 until loweredMesh.indices.size / 3).mapTo(HashSet()) { triangleIndex -> canonicalTriangle(List(3) { corner -> loweredVertices[loweredMesh.indices[triangleIndex * 3 + corner]] }) }

		/**
		 * Whether a per-vertex array of the lowered segment holds the file's values, each at the vertex's own place.
		 *
		 * @param FloatArray storedValues  The file's values.
		 * @param FloatArray loweredValues The lowered segment's.
		 * @return Boolean True when every vertex's pair matches bit for bit.
		 */
		fun sameAtEachVertex(storedValues: FloatArray, loweredValues: FloatArray): Boolean = storedVertices.indices.all { place -> sameVertex(storedValues, place, loweredValues, places[place]) }

		return listOfNotNull(
			"$label: canvas positions".takeIf { !sameAtEachVertex(storedMesh.positions, loweredMesh.positions) },
			"$label: base positions".takeIf { !sameAtEachVertex(storedMesh.localPositions, loweredMesh.localPositions) },
			"$label: UVs".takeIf { !sameAtEachVertex(storedMesh.uvs, loweredMesh.uvs) },
			"$label: triangles".takeIf { storedTriangles != loweredTriangles },
			"$label: keyform cells".takeIf {
				storedCells.size != loweredCells.size ||
					storedCells.indices.any { cellIndex ->
						!storedCells[cellIndex].coordinate.contentEquals(loweredCells[cellIndex].coordinate) ||
							!sameAtEachVertex(storedCells[cellIndex].form.positionDeltas, loweredCells[cellIndex].form.positionDeltas)
					}
			},
			"$label: parent deformer".takeIf { stored.parentDeformerId != lowered.parentDeformerId },
		)
	}

	/**
	 * A glue's weights by the skinned mesh's vertex its pair welds, so two glues that list their pairs in different
	 * orders over differently ordered meshes compare.
	 *
	 * @param Glue     glue            The glue.
	 * @param IntArray verticesOfMeshA The skinned mesh's vertex of each of mesh A's vertices.
	 * @return Map<Int, Pair<Int, Int>> Each welded vertex's A and B weight bits.
	 */
	private fun weightsByVertex(glue: Glue, verticesOfMeshA: IntArray): Map<Int, Pair<Int, Int>> = glue.pairs.associate { pair -> verticesOfMeshA[pair.indexA] to (pair.weightA.toRawBits() to pair.weightB.toRawBits()) }

	/**
	 * Whether two float arrays hold the same bits.
	 *
	 * @param FloatArray left  One array.
	 * @param FloatArray right The other.
	 * @return Boolean True when they are the same length and every float matches bit for bit.
	 */
	private fun sameBits(left: FloatArray, right: FloatArray): Boolean = left.size == right.size && left.indices.all { index -> left[index].toRawBits() == right[index].toRawBits() }

	private companion object {
		/** The models that hold a skinning chain. */
		val SKINNED_MODELS = setOf("EricaTamamo", "EricaTamamoCubism53", "modelD", "miku", "miku_verycursed", "modelE")

		/** How many failures the assertion message lists. */
		const val FAILURES_SHOWN = 40

		/** How many differences of one file, or of one chain, are listed. */
		const val DIFFERENCES_SHOWN = 6

		/** How much of a model diff is printed. */
		const val DIFFERENCE_LENGTH = 1200
	}
}