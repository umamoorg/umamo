package org.umamo.interop.skinning

import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Loose edges on a skinned drawable, written as segments and joined again: each goes to a segment that holds both its
 * vertices, the hidden mesh holds them all, and a segment's edge that another segment draws a triangle on is none.
 */
class SkinLooseEdgeTest {
	private val stored = stripPuppet().withDerivedRenderRoot()

	/**
	 * The vertex of a mesh that stands where a strip vertex does.
	 *
	 * @param DrawableMesh mesh        The mesh, cut from the strip or joined to it.
	 * @param Int          stripVertex The strip vertex.
	 * @return Int Its index in the mesh, or -1 when the mesh does not hold it.
	 */
	private fun vertexAt(mesh: DrawableMesh, stripVertex: Int): Int =
		(0 until mesh.vertexCount).indexOfFirst { vertexIndex -> mesh.positions[vertexIndex * 2] == RIG_CANVAS[stripVertex * 2] && mesh.positions[vertexIndex * 2 + 1] == RIG_CANVAS[stripVertex * 2 + 1] }

	/**
	 * A drawable's loose edges, as the strip vertices they join.
	 *
	 * @param Drawable drawable The drawable.
	 * @return Set<Set<Int>> The two strip vertices of each edge.
	 */
	private fun edgesOf(drawable: Drawable): Set<Set<Int>> {
		val mesh = checkNotNull(drawable.mesh)
		val stripVertexOf = (0..5).associateBy { stripVertex -> vertexAt(mesh, stripVertex) }

		return mesh.looseEdges.toList().chunked(2).mapTo(HashSet()) { ends -> ends.mapTo(HashSet()) { vertexIndex -> stripVertexOf.getValue(vertexIndex) } }
	}

	/**
	 * A drawable with loose edges in place of its own.
	 *
	 * @param Drawable       drawable The drawable.
	 * @param List<IntArray> edges    The two strip vertices of each edge.
	 * @param IntArray?      indices  Its triangles as strip vertices, or null for the ones it has.
	 * @return Drawable The drawable.
	 */
	private fun withEdges(drawable: Drawable, edges: List<IntArray>, indices: IntArray? = null): Drawable {
		val mesh = checkNotNull(drawable.mesh)
		val looseEdges = edges.flatMap { ends -> ends.map { stripVertex -> vertexAt(mesh, stripVertex) }.sorted() }.toIntArray()

		return drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, indices?.map { stripVertex -> vertexAt(mesh, stripVertex) }?.toIntArray() ?: mesh.indices, looseEdges))
	}

	@Test
	fun edgesOnASkinComeBackInTheirOrder() {
		val lifted = liftSkinningChains(stored, listOf(stripChain(stored))).puppet
		// One edge over both segments, one within the tip's, and one within the root's.
		val session = lifted.withDrawable(RIG_ORIGINAL) { drawable -> withEdges(drawable, listOf(intArrayOf(0, 4), intArrayOf(2, 5), intArrayOf(0, 3))) }
		val lowered = lowerSkins(session)
		val relift = liftedAgain(lowered)
		val chain = lowered.chains.single()

		assertEquals(listOf(setOf(setOf(0, 3)), setOf(setOf(2, 5))), chain.segmentIds.map { id -> edgesOf(lowered.puppet.drawable(id)) }, "each segment has the edge it holds both ends of")
		assertContentEquals(session.drawable(RIG_ORIGINAL).mesh?.looseEdges, lowered.puppet.drawable(RIG_ORIGINAL).mesh?.looseEdges, "the hidden mesh has every edge")
		assertTrue(diffPuppetModels(session, relift.puppet).isEmpty, "the puppet came back changed: ${diffPuppetModels(session, relift.puppet)}")
		assertEquals(emptyList(), lowered.notices(session, partJoinsPieces = true, holdsLooseEdges = true))
	}

	/** Each segment of a file lists the edges it shares with a triangle its neighbor draws, and those are no loose edges of the joined mesh. */
	@Test
	fun aSideOfAnotherSegmentsTriangleIsNotLoose() {
		// Without the triangle v2-v3-v4 the tip draws none on v2-v3, which is a side of the root's v1-v3-v2.
		val openStrip =
			stored
				.withDrawable(RIG_SEGMENT_TIP) { tip -> withEdges(tip, listOf(intArrayOf(2, 3), intArrayOf(2, 4)), intArrayOf(3, 5, 4)) }
				.withDrawable(RIG_ORIGINAL) { original -> withEdges(original, listOf(intArrayOf(2, 4)), intArrayOf(0, 1, 2, 1, 3, 2, 3, 5, 4)) }

		for (withOriginal in listOf(true, false)) {
			val lift = liftSkinningChains(openStrip, listOf(stripChain(openStrip, withOriginal)))

			assertEquals(emptyList(), lift.refused)
			assertEquals(setOf(setOf(2, 4)), edgesOf(lift.puppet.drawable(lift.lifted.single().drawableId)), "with the original: $withOriginal")
		}
	}

	/** Where a file's chain has no hidden mesh, an edge over two segments has nowhere to go and is reported. */
	@Test
	fun anEdgeNoSegmentHoldsIsReportedWhereThereIsNoHiddenMesh() {
		val lift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))
		val storedChains = StoredChains(stored, lift.puppet, lift.lifted)

		/** The lifted puppet with [edges] on its skinned drawable. */
		fun edged(vararg edges: IntArray): PuppetModel = lift.puppet.withDrawable(RIG_SEGMENT_ROOT) { drawable -> withEdges(drawable, edges.toList()) }

		val across = edged(intArrayOf(0, 4), intArrayOf(0, 3))
		val lowered = lowerSkins(across, storedChains)
		val dropped = ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinEdgesDropped(listOf(across.drawable(RIG_SEGMENT_ROOT).name)))

		assertEquals(null, lowered.chains.single().originalId)
		assertEquals(listOf<DrawableId>(RIG_SEGMENT_ROOT), lowered.cutEdgeDrawableIds)
		assertEquals(listOf<ExportNotice>(dropped), lowered.notices(across, partJoinsPieces = true, holdsLooseEdges = true))
		assertEquals(emptyList(), lowered.notices(across, partJoinsPieces = true, holdsLooseEdges = false), "a format with no loose edges says so of every drawable itself")
		assertEquals(setOf(setOf(0, 3)), edgesOf(lowered.puppet.drawable(lowered.chains.single().segmentIds.first())), "the edge a segment holds is written")

		val within = edged(intArrayOf(0, 3), intArrayOf(2, 5))

		assertEquals(emptyList(), lowerSkins(within, storedChains).notices(within, partJoinsPieces = true, holdsLooseEdges = true))
	}
}