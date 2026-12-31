package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.SelectionTarget
import org.umamo.edit.setMeshSelectMode
import org.umamo.render.eval.warpLatticeAt
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.OVERLAY_FLAG_ACTIVE
import org.umamo.render.puppet.OVERLAY_FLAG_BACK
import org.umamo.render.puppet.OVERLAY_FLAG_SELECTED
import org.umamo.render.puppet.overlayFlagIsBack
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.assertArrayNear
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests [LatticeCageProducer]: grid lines without cell diagonals, one centered dot per cell, rest or
 * drag positions, and value reuse while inputs are unchanged.
 */
class LatticeCageProducerTest {
	private val sizes = MeshOverlaySizes(vertexDotRadiusPx = 3f, edgeWidthPx = 1f, faceDotRadiusPx = 2f)
	private val owner: ElementOwner = ElementOwner.Deformer(LATTICE_RIG_BODY)

	/**
	 * The rig in Edit mode on the body warp's lattice.
	 *
	 * @return EditorSession The session.
	 */
	private fun latticeSession(): EditorSession {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.setMode(EditorMode.Edit)

		return session
	}

	@Test
	fun aLatticeDrawsItsGridLinesAndOneCenteredDotPerCell() {
		val session = latticeSession()
		val cage = assertNotNull(LatticeCageProducer().produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null))
		val mesh = cage.overlay.meshes.single()

		assertEquals(MeshOverlayKind.Edit, cage.overlay.kind)
		assertEquals(owner, mesh.owner)
		assertEquals(4 + 1, mesh.vertexCount, "four points and the cell's center")
		assertEquals(4, mesh.vertexDotCount, "the center draws no vertex dot")
		assertEquals(
			setOf(setOf(0, 1), setOf(2, 3), setOf(0, 2), setOf(1, 3)),
			mesh.edgeEndpoints.toList().chunked(2).map { pair -> pair.toSet() }.toSet(),
			"the four sides, no diagonal",
		)
		assertContentEquals(intArrayOf(4, 4, 4, 4, 4, 4), mesh.faceDotCorners, "both triangles dot at the center")
		assertEquals(2, mesh.trianglesPerFaceDot, "and share the one dot, so it draws once")
		assertEquals(6, cage.triangleIndicesByOwner.getValue(owner).size, "the cell fills as two triangles")

		// The body warp spans world x 0..40 and z -40..0, so its center is (20, -20).
		val positions = cage.positionsByOwner.getValue(owner)
		assertArrayNear(floatArrayOf(0f, 0f, 40f, 0f, 0f, -40f, 40f, -40f, 20f, -20f), positions, 1e-4f, "the rest lattice and its center")
		assertEquals(40f, cage.dotSpacingByOwner.getValue(owner), 1e-4f, "and how far apart its points sit, for the dots to shrink to at low zoom")
	}

	@Test
	fun aSelectedCellLightsBothItsTriangles() {
		val session = latticeSession()
		session.setMeshSelectMode(MeshSelectMode.Face)
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf(MeshElement.Face(0))), activeElement = ActiveMeshElement(owner, MeshElement.Face(0))))
		val mesh = assertNotNull(LatticeCageProducer().produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null)).overlay.meshes.single()

		assertContentEquals(byteArrayOf(OVERLAY_FLAG_ACTIVE, OVERLAY_FLAG_ACTIVE), mesh.faceFlags, "the active cell, on both of its triangles")
		assertEquals(0, mesh.activeFace, "the active dot is read through the cell's first triangle")
		assertEquals(5, mesh.vertexFlags.size, "a flag for the center too")
		assertEquals(0.toByte(), mesh.vertexFlags[4], "which stays idle")
		assertContentEquals(ByteArray(4) { OVERLAY_FLAG_SELECTED }, mesh.edgeFlags, "the cell's four sides light, as a face's edges do")
	}

	@Test
	fun theCageComesBackByIdentityAndADragMovesOnlyThePositions() {
		val session = latticeSession()
		val producer = LatticeCageProducer()
		val first = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null))

		assertSame(first, producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null), "nothing changed")

		val dragged = floatArrayOf(10f, 0f, 40f, 0f, 0f, -40f, 40f, -40f)
		val moving = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, CageDragPreview(mapOf(LATTICE_RIG_BODY to dragged), null)))
		assertSame(first.overlay, moving.overlay, "a drag keeps the overlay")
		assertArrayNear(floatArrayOf(10f, 0f, 40f, 0f, 0f, -40f, 40f, -40f, 22.5f, -20f), moving.positionsByOwner.getValue(owner), 1e-4f, "the cage follows the drag, its center with it")
		// Top row width is 30 (nearest neighbor for its points); the other two points remain 40 apart.
		assertEquals(30f, moving.dotSpacingByOwner.getValue(owner), 1e-4f, "and the spacing is measured off the dragged points")

		val settled = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null))
		assertSame(first.positionsByOwner.getValue(owner), settled.positionsByOwner.getValue(owner), "the rest positions come back as they were")
		assertEquals(40f, settled.dotSpacingByOwner.getValue(owner), 1e-4f, "and the rest spacing with them")
	}

	/** Marks a mirrored deep lattice back-facing everywhere while leaving a flat mirror unmarked. */
	@Test
	fun aDeepLatticeDrawnMirroredMarksEveryPartBackFacing() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.setMode(EditorMode.Pose)
		val pose = mapOf(LATTICE_RIG_PARAMETER to 0.5f)
		val grid = assertNotNull(warpLatticeAt(session.model.value, pose, LATTICE_RIG_BODY)).gridLocal
		val mirroredPoints = FloatArray(grid.size) { componentIndex -> if (componentIndex % 2 == 0) 40f - grid[componentIndex] else grid[componentIndex] }
		val producer = LatticeCageProducer()
		val isBack = { flag: Byte -> overlayFlagIsBack(flag) }

		val facing = WarpLatticeForm(grid.copyOf(), LatticeDepth.PerPoint(FloatArray(4) { 10f }))
		val front = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null, pose, DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to facing))))
		assertTrue(front.overlay.meshes.single().vertexFlags.none(isBack), "a deep lattice in the grid's own order faces the viewer")

		val flatMirror = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null, pose, DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to WarpLatticeForm(mirroredPoints)))))
		assertTrue(flatMirror.overlay.meshes.single().vertexFlags.none(isBack), "a flat mirror is a mirror on purpose")

		val deepMirror = WarpLatticeForm(mirroredPoints, LatticeDepth.PerPoint(FloatArray(4) { 10f }))
		val back = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null, pose, DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to deepMirror))))
		val mesh = back.overlay.meshes.single()
		assertEquals(5, mesh.vertexFlags.size)
		assertTrue(mesh.vertexFlags.all(isBack), "every point and the cell's center")
		assertTrue(mesh.edgeFlags.all(isBack), "every grid line")
		assertContentEquals(byteArrayOf(OVERLAY_FLAG_BACK, OVERLAY_FLAG_BACK), mesh.faceFlags, "both of the cell's triangles, idle beside it")
		assertSame(flatMirror.positionsByOwner.getValue(owner), back.positionsByOwner.getValue(owner), "a depth-only change keeps the positions")
		assertEquals(flatMirror.dotSpacingByOwner.getValue(owner), back.dotSpacingByOwner.getValue(owner), "and the spacing measured off them")
		assertTrue(back.dotSpacingByOwner.getValue(owner) > 0f)
	}

	/** The body lattice's right column drawn on its left, 40 behind it, so only depth tells the two apart. */
	@Test
	fun aLatticeFoldedInDepthKeepsItsDotSpacing() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.setMode(EditorMode.Pose)
		val pose = mapOf(LATTICE_RIG_PARAMETER to 0.5f)
		val producer = LatticeCageProducer()
		val foldedPoints = floatArrayOf(0f, 0f, 0f, 0f, 0f, 40f, 0f, 40f)
		val cageAt = { form: WarpLatticeForm ->
			assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null, pose, DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to form))))
		}

		val folded = cageAt(WarpLatticeForm(foldedPoints, LatticeDepth.PerPoint(floatArrayOf(0f, 40f, 0f, 40f))))
		assertEquals(40f, folded.dotSpacingByOwner.getValue(owner), 1e-4f, "as far apart as the lattice laid flat")

		val nearer = cageAt(WarpLatticeForm(foldedPoints, LatticeDepth.PerPoint(floatArrayOf(0f, 25f, 0f, 25f))))
		assertSame(folded.positionsByOwner.getValue(owner), nearer.positionsByOwner.getValue(owner), "a depth-only change keeps the positions")
		assertEquals(25f, nearer.dotSpacingByOwner.getValue(owner), 1e-4f, "and measures the spacing again")

		val dragged = floatArrayOf(0f, 0f, 0f, 0f, 0f, -40f, 0f, -40f)
		session.setMode(EditorMode.Edit)
		val depth = mapOf<DeformerId, LatticeDepth>(LATTICE_RIG_BODY to LatticeDepth.PerPoint(floatArrayOf(0f, 40f, 0f, 40f)))
		val moving = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, CageDragPreview(mapOf(LATTICE_RIG_BODY to dragged), null, depth)))
		assertEquals(40f, moving.dotSpacingByOwner.getValue(owner), 1e-4f, "a drag reads the depth it previews")
	}

	@Test
	fun noCageOutsideALatticeSession() {
		val producer = LatticeCageProducer()
		val objectMode = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		assertNull(producer.produce(objectMode.mode.value, objectMode.meshSelection.value, objectMode.model.value, sizes, null), "Object mode draws the lattice layer instead")

		val meshSession = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))
		meshSession.setMode(EditorMode.Edit)
		assertNull(producer.produce(meshSession.mode.value, meshSession.meshSelection.value, meshSession.model.value, sizes, null), "a mesh session's cage rides the art")
	}

	@Test
	fun inPoseModeTheCageIsTheLatticeAtThePoseMarkedWhilePending() {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.setMode(EditorMode.Pose)
		val pose = mapOf(LATTICE_RIG_PARAMETER to 0.5f)
		val grid = assertNotNull(warpLatticeAt(session.model.value, pose, LATTICE_RIG_BODY)).gridLocal
		val pending = mapOf(LATTICE_RIG_BODY to WarpLatticeForm(FloatArray(grid.size) { componentIndex -> grid[componentIndex] + if (componentIndex % 2 == 0) 5f else 0f }))
		val producer = LatticeCageProducer()

		val held = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null, pose, DeformerFormOverrides(lattices = pending)))
		val heldWorld = assertNotNull(warpLatticeAt(session.model.value, pose, LATTICE_RIG_BODY, DeformerFormOverrides(lattices = pending))).world
		assertArrayNear(heldWorld, held.positionsByOwner.getValue(owner).copyOf(heldWorld.size), 1e-4f, "the cage is the posed lattice with its pending shape")
		assertEquals(MeshStyle.PendingCage, held.overlay.meshes.single().style, "and is marked pending")

		val dragForms = mapOf(LATTICE_RIG_BODY to WarpLatticeForm(FloatArray(grid.size) { componentIndex -> grid[componentIndex] + if (componentIndex % 2 == 0) 9f else 0f }))
		val dragged = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, CageDragPreview(null, dragForms), pose, DeformerFormOverrides(lattices = pending)))
		assertEquals(heldWorld[0] + 4f, dragged.positionsByOwner.getValue(owner)[0], 1e-3f, "a posed drag's forms win over the pending ones")

		val keyed = assertNotNull(producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, null, pose, DeformerFormOverrides.Empty))
		assertEquals(MeshStyle.Plain, keyed.overlay.meshes.single().style, "nothing pending, no mark")
	}
}