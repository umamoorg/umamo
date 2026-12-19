package org.umamo.edit.transform

import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.TransformPivotMode
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the pure gesture-capture builder the three gizmo overlays share.  This logic - the covered-vertex
 * anchor, the pivot-mode fallback chain, the per-mesh pivot-group derivation, and the proportional halo -
 * lived open-coded in three Compose overlays with no test coverage of its own; the overlays' own tests could
 * not reach it.  These assertions are that missing gate.
 */
class ModalTransformCaptureTest {
	private val meshA: ElementOwner = ElementOwner.Drawable(DrawableId("a"))
	private val meshB: ElementOwner = ElementOwner.Drawable(DrawableId("b"))

	/** A single square mesh (4 verts, 2 tris) whose vertices span (0,0)-(2,2), so its centroid is (1,1). */
	private fun square(id: ElementOwner, offsetX: Float = 0f, offsetY: Float = 0f): ModalCaptureSource =
		ModalCaptureSource(
			owner = id,
			positions =
				floatArrayOf(
					offsetX + 0f,
					offsetY + 0f,
					offsetX + 2f,
					offsetY + 0f,
					offsetX + 2f,
					offsetY + 2f,
					offsetX + 0f,
					offsetY + 2f,
				),
			topology = trianglesOf(intArrayOf(0, 1, 2, 0, 2, 3)),
			coveredIndices = setOf(0, 1, 2, 3),
		)

	private fun build(
		sources: List<ModalCaptureSource>,
		pivotMode: TransformPivotMode = TransformPivotMode.MedianPoint,
		scope: IndividualOriginScope = IndividualOriginScope.ConnectivityIsland,
		activeAnchor: Pair<Float, Float>? = null,
		cursorAnchor: Pair<Float, Float>? = null,
	): ModalTransformCapture? =
		buildModalTransformCapture(sources, pivotMode, scope, MeshOperatorKind.Grab, activeAnchor, cursorAnchor)

	/**
	 * [source] with nothing selected: the same mesh offered as a bystander.
	 *
	 * @param ModalCaptureSource source The mesh.
	 * @return ModalCaptureSource The mesh with an empty covered set.
	 */
	private fun uncovered(source: ModalCaptureSource): ModalCaptureSource = ModalCaptureSource(source.owner, source.positions, source.topology, emptySet())

	/** The median anchor is the covered-vertex mean pooled across every moving mesh, not a per-mesh average. */
	@Test
	fun medianAnchorIsTheCoveredMeanAcrossMeshes() {
		// One square at origin (centroid 1,1) and one shifted to (10,10)-(12,12) (centroid 11,11); the pooled
		// mean of all eight vertices is (6,6).  A per-mesh average would give the midpoint (6,6) too, so make
		// the mesh sizes differ to tell them apart.
		val small = square(meshA)
		val wide =
			ModalCaptureSource(
				owner = meshB,
				positions = floatArrayOf(10f, 10f, 12f, 10f), // just two vertices -> pulls the pooled mean less
				topology = trianglesOf(intArrayOf()),
				coveredIndices = setOf(0, 1),
			)
		val capture = build(listOf(small, wide))!!
		// Pooled: (0+2+2+0 + 10+12) / 6 = 26/6, (0+0+2+2 + 10+10) / 6 = 24/6 = 4.
		assertEquals(26f / 6f, capture.anchor.first, 1e-4f)
		assertEquals(24f / 6f, capture.anchor.second, 1e-4f)
	}

	/** Active Element and Cursor each fall back to the median when the caller resolved no anchor. */
	@Test
	fun activeAndCursorFallBackToMedian() {
		val sources = listOf(square(meshA))
		assertEquals(1f to 1f, build(sources, TransformPivotMode.ActiveElement, activeAnchor = null)!!.anchor)
		assertEquals(1f to 1f, build(sources, TransformPivotMode.Cursor, cursorAnchor = null)!!.anchor)
		// A resolved anchor is used verbatim.
		assertEquals(5f to 7f, build(sources, TransformPivotMode.ActiveElement, activeAnchor = 5f to 7f)!!.anchor)
		assertEquals(9f to 3f, build(sources, TransformPivotMode.Cursor, cursorAnchor = 9f to 3f)!!.anchor)
	}

	/** A shared-pivot mode makes one group per mesh, pivoted at the shared anchor. */
	@Test
	fun sharedPivotModesMakeOneGroupAtTheAnchor() {
		val capture = build(listOf(square(meshA), square(meshB, offsetX = 10f)), TransformPivotMode.MedianPoint)!!
		assertEquals(2, capture.entries.size)

		for (entry in capture.entries) {
			assertEquals(1, entry.groups.size, "shared pivot is a single group")
			assertEquals(capture.anchor.first, entry.groups.single().pivotX, 1e-4f)
			assertEquals(capture.anchor.second, entry.groups.single().pivotY, 1e-4f)
			assertEquals(setOf(0, 1, 2, 3), entry.groups.single().vertexIndices)
		}
	}

	/** WholeMesh Individual Origins pivots each mesh about its OWN centroid, not the shared anchor. */
	@Test
	fun individualOriginsWholeMeshUsesEachMeshOwnCentroid() {
		val capture =
			build(
				listOf(square(meshA), square(meshB, offsetX = 10f)),
				TransformPivotMode.IndividualOrigins,
				scope = IndividualOriginScope.WholeMesh,
			)!!
		val groupA = capture.entries.first { it.owner == meshA }.groups.single()
		val groupB = capture.entries.first { it.owner == meshB }.groups.single()
		assertEquals(1f, groupA.pivotX, 1e-4f)
		assertEquals(11f, groupB.pivotX, 1e-4f) // shifted square's own centroid, not the shared (6,1) anchor
	}

	/** ConnectivityIsland Individual Origins splits one mesh's disjoint islands into separate groups. */
	@Test
	fun individualOriginsConnectivityIslandSplitsDisjointIslands() {
		// Two disjoint triangles in one mesh (verts 0-2 and 3-5, no shared edge).
		val twoIslands =
			ModalCaptureSource(
				owner = meshA,
				positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 10f, 10f, 11f, 10f, 10f, 11f),
				topology = trianglesOf(intArrayOf(0, 1, 2, 3, 4, 5)),
				coveredIndices = setOf(0, 1, 2, 3, 4, 5),
			)
		val groups =
			build(listOf(twoIslands), TransformPivotMode.IndividualOrigins, scope = IndividualOriginScope.ConnectivityIsland)!!
				.entries
				.single()
				.groups
		assertEquals(2, groups.size, "two disjoint islands -> two pivot groups")
		assertEquals(setOf(setOf(0, 1, 2), setOf(3, 4, 5)), groups.map { it.vertexIndices }.toSet())
	}

	/** An all-uncovered source list returns null (no gesture), and so does an empty one. */
	@Test
	fun allUncoveredSourcesBuildNothing() {
		val empty = ModalCaptureSource(meshB, floatArrayOf(5f, 5f), trianglesOf(intArrayOf()), emptySet())
		assertNull(build(listOf(empty)), "no covered vertices anywhere -> no capture")
		assertNull(build(listOf(uncovered(square(meshA)), empty)), "bystanders alone are nothing to move")
		assertNull(build(emptyList()))
	}

	/** With proportional off, every mesh's moved set is exactly its covered set. */
	@Test
	fun noProportionalLeavesMovedSetEqualToCovered() {
		val capture = build(listOf(square(meshA)))!!
		capture.applyProportional(null, 100f)
		val entry = capture.entries.single()
		assertTrue(entry.influence.isEmpty())
		assertEquals(entry.coveredIndices, entry.movedIndices)
	}

	/** Proportional editing with a wide radius pulls unselected neighbours into the moved set. */
	@Test
	fun proportionalHaloAddsInfluencedNeighboursToTheMovedSet() {
		// One selected vertex at the origin, one unselected vertex a short hop away, on a shared edge.
		val mesh =
			ModalCaptureSource(
				owner = meshA,
				positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
				topology = trianglesOf(intArrayOf(0, 1, 2)),
				coveredIndices = setOf(0),
			)
		val capture = build(listOf(mesh))!!
		capture.applyProportional(ProportionalEditState(ProportionalFalloff.Linear, radiusWorld = 5f), 5f)
		val entry = capture.entries.single()
		assertTrue(entry.influence.isNotEmpty(), "neighbours within the radius take weight")
		assertTrue(entry.movedIndices.containsAll(entry.coveredIndices))
		assertTrue(entry.movedIndices.size > entry.coveredIndices.size, "the halo grew the moved set")
		// Re-deriving from the same frozen positions is idempotent, never compounding.
		val movedOnce = entry.movedIndices
		capture.applyProportional(ProportionalEditState(ProportionalFalloff.Linear, radiusWorld = 5f), 5f)
		assertEquals(movedOnce, entry.movedIndices)
	}

	/** Connected Only measures the halo geodesically, so it cannot leap to a disjoint island. */
	@Test
	fun connectedOnlyHaloDoesNotLeapToADisjointIsland() {
		// Selected vertex 0 on the first triangle; the second triangle (verts 3-5) sits close in space but
		// shares no edge, so a geodesic halo must never reach it.
		val mesh =
			ModalCaptureSource(
				owner = meshA,
				positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0.5f, 0.5f, 1.5f, 0.5f, 0.5f, 1.5f),
				topology = trianglesOf(intArrayOf(0, 1, 2, 3, 4, 5)),
				coveredIndices = setOf(0),
			)
		val capture = build(listOf(mesh))!!
		capture.applyProportional(ProportionalEditState(ProportionalFalloff.Linear, radiusWorld = 100f, connectedOnly = true), 100f)
		val influenced = capture.entries.single().influence.keys
		assertTrue(influenced.all { it in setOf(1, 2) }, "geodesic halo stays on the connected island: $influenced")
	}

	/** An uncovered source becomes a bystander after the covered ones, with no groups, whatever order it was offered in. */
	@Test
	fun anUncoveredSourceBecomesABystanderAfterTheCoveredOnes() {
		val meshC: ElementOwner = ElementOwner.Drawable(DrawableId("c"))
		val capture = assertNotNull(build(listOf(uncovered(square(meshB, offsetX = 3f)), square(meshA), square(meshC, offsetX = 9f))))
		assertEquals(listOf(meshA, meshC, meshB), capture.owners, "the bystander follows every moving mesh")
		val entry = capture.entries.last()
		assertTrue(entry.coveredIndices.isEmpty() && entry.groups.isEmpty() && entry.movedIndices.isEmpty(), "a bystander moves nothing of its own")
		assertEquals((1f + 10f) / 2f to 1f, capture.anchor, "and it takes no part in the median")
	}

	/** A straight-line halo reaches a nearby bystander; Connected Only never leaves the selected mesh. */
	@Test
	fun aStraightLineHaloReachesABystanderAndConnectedOnlyDoesNot() {
		// Vertex 1 of mesh A at (2,0) is selected; the bystander's (3,0) corner is 1 away, its (5,2) corner past 3.
		val selected = square(meshA).let { source -> ModalCaptureSource(source.owner, source.positions, source.topology, setOf(1)) }
		val capture = assertNotNull(build(listOf(selected, uncovered(square(meshB, offsetX = 3f)))))
		val bystander = capture.entries.last()

		capture.applyProportional(ProportionalEditState(ProportionalFalloff.Linear, radiusWorld = 3f), 3f)
		assertEquals(setOf(0, 3), bystander.influence.keys, "the bystander's corners within 3 of (2,0) take weight")
		assertEquals(1f - 1f / 3f, assertNotNull(bystander.influence[0]).weight, 1e-6f, "its nearest corner is 1 away")
		assertEquals(bystander.influence.keys, bystander.movedIndices, "the halo is all a bystander moves")

		capture.applyProportional(ProportionalEditState(ProportionalFalloff.Linear, radiusWorld = 3f, connectedOnly = true), 3f)
		assertTrue(bystander.influence.isEmpty() && bystander.movedIndices.isEmpty(), "Connected Only leaves the bystander where it is")
		assertTrue(capture.entries.first().influence.isNotEmpty(), "while the selected mesh keeps its own halo")
	}

	/** Under Individual Origins a bystander's halo turns about the island that reached it, in the other mesh. */
	@Test
	fun aBystandersHaloTakesTheReachingIslandsPivot() {
		val capture = assertNotNull(build(listOf(square(meshA), uncovered(square(meshB, offsetX = 3f))), pivotMode = TransformPivotMode.IndividualOrigins))
		capture.applyProportional(ProportionalEditState(ProportionalFalloff.Linear, radiusWorld = 2f), 2f)
		val influence = assertNotNull(capture.entries.last().influence[0], "the bystander's (3,0) corner is 1 from mesh A")
		assertEquals(1f to 1f, influence.pivotX to influence.pivotY, "it turns about mesh A's island centroid, not its own")
	}

	/**
	 * Whole objects moved with a whole bone among them all scale by one number, each from its own origin: the bone's
	 * head, and the mean of the art's vertices.  Without a bone, or over a bone's points in an element edit, the two
	 * factors stay free.
	 */
	@Test
	fun wholeObjectsMovedWithABoneScaleByOneNumber() {
		val boneOwner: ElementOwner = ElementOwner.Bone(DeformerId("bone"))
		val head = ModalCaptureSource(boneOwner, floatArrayOf(5f, 7f), ElementTopology.unconnected(1), setOf(0))
		val art = square(meshA, offsetX = 10f)

		val mixed = assertNotNull(build(listOf(art, head), scope = IndividualOriginScope.WholeMesh))
		assertEquals(listOf(11f to 1f, 5f to 7f), mixed.entries.map { entry -> entry.groups.single().uniformScaleOrigin }, "the art beside the bone scales as the bone does")
		assertEquals(mixed.anchor, mixed.entries.first().groups.single().let { group -> group.pivotX to group.pivotY }, "about the shared pivot still")

		val ownOrigins = assertNotNull(build(listOf(art, head), pivotMode = TransformPivotMode.IndividualOrigins, scope = IndividualOriginScope.WholeMesh))
		assertEquals(listOf(11f to 1f, 5f to 7f), ownOrigins.entries.map { entry -> entry.groups.single().uniformScaleOrigin })

		val artAlone = assertNotNull(build(listOf(art), scope = IndividualOriginScope.WholeMesh))
		assertNull(artAlone.entries.single().groups.single().uniformScaleOrigin, "art with no bone keeps its two factors")

		val bonePoints = ModalCaptureSource(boneOwner, floatArrayOf(5f, 7f, 5f, 17f), ElementTopology.unconnected(2), setOf(0, 1))
		val elementEdit = assertNotNull(build(listOf(bonePoints), scope = IndividualOriginScope.ConnectivityIsland))
		assertTrue(elementEdit.entries.single().groups.all { group -> group.uniformScaleOrigin == null }, "a bone's points are points")
	}

	/**
	 * A triangle topology over just the vertices its triangles name.
	 *
	 * @param IntArray triangles Three vertex indices per triangle.
	 * @return ElementTopology The topology.
	 */
	private fun trianglesOf(triangles: IntArray): ElementTopology = ElementTopology.ofTriangles((triangles.maxOrNull() ?: -1) + 1, triangles)
}