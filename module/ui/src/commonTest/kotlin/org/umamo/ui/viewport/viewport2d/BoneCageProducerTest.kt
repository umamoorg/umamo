package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.render.puppet.DirectMeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.OVERLAY_FLAG_ACTIVE
import org.umamo.render.puppet.OVERLAY_FLAG_IDLE
import org.umamo.render.puppet.OVERLAY_FLAG_SELECTED
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.assertArrayNear
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins the bone cage Edit mode draws: every session bone as its kite, with a dot on its head and on its tail alone;
 * the two points lit as a mesh's vertices are, and the kite's lines and fill lit when both are selected; a drag's
 * points in place of the rest; a bone with no length as its two points; the same cage handed back while nothing it
 * reads changed; and no cage outside Edit mode or over a session with no bone.
 *
 * The rig's root bone rests from the world origin to twenty above it.
 */
class BoneCageProducerTest {
	private val sizes = MeshOverlaySizes(3f, 1f, 3f)
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val owner: ElementOwner = ElementOwner.Bone(LATTICE_RIG_TURN)
	private val head: MeshElement = MeshElement.Vertex(BONE_HEAD_VERTEX)
	private val tail: MeshElement = MeshElement.Vertex(BONE_TAIL_VERTEX)

	/**
	 * A session over the lattice rig's bone chain after Tab on its root bone, with [elements] of it selected, the last
	 * active.
	 *
	 * @param List<MeshElement> elements The points to select.
	 * @return EditorSession The session.
	 */
	private fun boneEditSession(elements: List<MeshElement> = emptyList()): EditorSession {
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(setOf(turn), turn))
		session.setMode(EditorMode.Edit)
		assertTrue(session.meshSelection.value.editsBones)

		if (elements.isNotEmpty()) {
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to elements.toSet()), activeElement = ActiveMeshElement(owner, elements.last())))
		}

		return session
	}

	private fun produce(producer: BoneCageProducer, session: EditorSession, live: Map<DeformerId, FloatArray>? = null): DirectMeshOverlay? =
		producer.produce(session.mode.value, session.meshSelection.value, session.model.value, sizes, live)

	@Test
	fun aSessionBoneDrawsItsKiteWithADotOnItsHeadAndItsTail() {
		val cage = assertNotNull(produce(BoneCageProducer(), boneEditSession()))
		val entry = cage.overlay.meshes.single()

		assertEquals(MeshOverlayKind.Edit, cage.overlay.kind)
		assertEquals(owner, entry.owner)
		assertEquals(4, entry.vertexCount, "the head, the tail, and the kite's two shoulders")
		assertEquals(2, entry.vertexDotCount, "of which the head and the tail draw a dot")
		assertEquals(5, entry.edgeCount, "the kite's outline and the line across its shoulders")
		assertEquals(6, cage.triangleIndicesByOwner.getValue(owner).size, "its two filled halves")
		assertArrayNear(floatArrayOf(0f, 0f, 0f, 20f), cage.positionsByOwner.getValue(owner).copyOf(4), 1e-4f, "from the head at the origin to the tail twenty above it")
		assertTrue(entry.vertexFlags.isEmpty() && entry.edgeFlags.isEmpty(), "nothing selected, nothing flagged")
	}

	@Test
	fun thePointsLightAsVerticesAndTheKiteLightsWhenBothAreSelected() {
		val tailAlone = assertNotNull(produce(BoneCageProducer(), boneEditSession(listOf(tail)))).overlay.meshes.single()
		assertEquals(listOf(OVERLAY_FLAG_IDLE, OVERLAY_FLAG_ACTIVE, OVERLAY_FLAG_IDLE, OVERLAY_FLAG_IDLE), tailAlone.vertexFlags.toList(), "the active tail, and no shoulder")
		assertEquals(BONE_TAIL_VERTEX, tailAlone.activeVertex)
		assertTrue(tailAlone.edgeFlags.all { flag -> flag == OVERLAY_FLAG_IDLE }, "one point is not the bone")
		assertTrue(tailAlone.faceFlags.all { flag -> flag == OVERLAY_FLAG_IDLE })

		val whole = assertNotNull(produce(BoneCageProducer(), boneEditSession(listOf(head, tail)))).overlay.meshes.single()
		assertEquals(listOf(OVERLAY_FLAG_SELECTED, OVERLAY_FLAG_ACTIVE, OVERLAY_FLAG_IDLE, OVERLAY_FLAG_IDLE), whole.vertexFlags.toList())
		assertTrue(whole.edgeFlags.all { flag -> flag == OVERLAY_FLAG_SELECTED }, "both points selected light every line of the kite")
		assertEquals(listOf(OVERLAY_FLAG_SELECTED, OVERLAY_FLAG_SELECTED), whole.faceFlags.toList(), "and fill it")
		assertNull(whole.activeEdge)
	}

	@Test
	fun aDragsPointsStandInForTheRest() {
		val producer = BoneCageProducer()
		val session = boneEditSession(listOf(tail))
		val rest = assertNotNull(produce(producer, session))
		val dragged = mapOf(LATTICE_RIG_TURN to floatArrayOf(0f, 0f, 10f, 20f))

		val moving = assertNotNull(produce(producer, session, dragged))

		assertNotSame(rest, moving)
		assertArrayNear(floatArrayOf(0f, 0f, 10f, 20f), moving.positionsByOwner.getValue(owner).copyOf(4), 1e-4f, "the kite runs to the dragged tail")
		assertSame(moving, produce(producer, session, dragged), "the same drag frame hands back the same cage")
		assertSame(rest.overlay, moving.overlay, "and only the positions changed, so the flags are not uploaded again")
	}

	@Test
	fun aBoneWithNoLengthIsItsTwoPointsAlone() {
		val session = boneEditSession()
		val rig = session.model.value
		val flat = EditorSession(rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == LATTICE_RIG_TURN) (deformer as Deformer.Rotation).copy(length = 0f) else deformer }))
		flat.setSelection(Selection(setOf(turn), turn))
		flat.setMode(EditorMode.Edit)

		val cage = assertNotNull(produce(BoneCageProducer(), flat))
		val entry = cage.overlay.meshes.single()

		assertEquals(2, entry.vertexCount, "its head and its tail, one on the other")
		assertEquals(2, entry.vertexDotCount)
		assertEquals(0, entry.edgeCount, "with no kite between them")
		assertArrayNear(floatArrayOf(0f, 0f, 0f, 0f), cage.positionsByOwner.getValue(owner), 1e-4f, "both on the head")
	}

	@Test
	fun thereIsNoCageOutsideEditModeOrOverNoBone() {
		val producer = BoneCageProducer()
		val session = boneEditSession()
		assertNotNull(produce(producer, session))

		session.setMode(EditorMode.Object)
		assertNull(produce(producer, session), "Object mode draws bones as deformers, not as a cage")

		val lattices = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		lattices.setMode(EditorMode.Edit)
		assertNull(produce(producer, lattices), "a lattice session has its own cage")
	}
}