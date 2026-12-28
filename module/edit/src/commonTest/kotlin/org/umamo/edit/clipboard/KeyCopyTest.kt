package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyClipboardTestRig.keysAt
import org.umamo.edit.keyform.withTrackKeyRemoved
import org.umamo.runtime.model.KeyformTrackRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Pins what a copy of keys holds. */
class KeyCopyTest {
	private val rig = KeyClipboardTestRig
	private val model = rig.model()

	@Test
	fun aCopyGroupsItsKeysByTrackAndParameter() {
		val keys = model.keysAt(rig.faceShape, rig.turn, 30f, -30f) + model.keysAt(rig.faceOpacity, rig.turn, 0f) + model.keysAt(rig.faceShape, rig.nod, 0f)
		val copy = assertNotNull(model.keyCopyOf(keys, mapOf(rig.nod.id to 12f), setOf(SelectionTarget.Drawable(rig.ear))))

		assertEquals(4, copy.count)
		assertEquals(
			listOf(Triple(rig.faceShape as KeyformTrackRef, rig.turn, listOf(-30f, 30f)), Triple(rig.faceOpacity, rig.turn, listOf(0f)), Triple(rig.faceShape, rig.nod, listOf(0f))),
			copy.keys.map { entry -> Triple(entry.track, entry.parameter, entry.values) },
		)
		assertEquals(mapOf(rig.turn.id to 0f, rig.nod.id to 12f), copy.pose, "every parameter the tracks are keyed on, at its default when the pose does not name it")
		assertEquals(setOf<SelectionTarget>(SelectionTarget.Drawable(rig.ear)), copy.selection)
	}

	@Test
	fun aShapeRemembersWhatItIsMeasuredFromAndAValueDoesNot() {
		val copy = assertNotNull(model.keyCopyOf(model.keysAt(rig.faceShape, rig.turn, 30f) + model.keysAt(rig.fringeShape, rig.turn, 30f) + model.keysAt(rig.leftArmShape, rig.turn, 30f) + model.keysAt(rig.faceOpacity, rig.turn, 30f), emptyMap(), emptySet()))

		assertEquals(listOf(ShapeFit(null, false, ShapeSize.Mesh(3)), ShapeFit(null, false, ShapeSize.Lattice(1, 1)), ShapeFit(null, false, ShapeSize.Pivot), null), copy.keys.map { entry -> entry.fit })
		assertEquals(ShapeFit(rig.fringe, true, ShapeSize.Mesh(3)), model.shapeFitOf(rig.shapeOf(rig.strand).owner))
	}

	@Test
	fun aLaterEditDoesNotReachACopy() {
		val grid = model.drawables.single { drawable -> drawable.id == rig.ear }.geometryGrid
		val copy = assertNotNull(model.keyCopyOf(model.keysAt(rig.earShape, rig.turn, 30f), emptyMap(), emptySet()))
		model.withTrackKeyRemoved(rig.earShape, rig.turn, 2)

		assertSame<Any?>(grid, copy.keys.single().grid)
	}

	@Test
	fun keysThatAreNotThereMakeNoCopy() {
		assertNull(model.keyCopyOf(emptyList(), emptyMap(), emptySet()))
		assertNull(model.keyCopyOf(listOf(Triple(rig.earShape, rig.turn, 9), Triple(rig.earShape, rig.nod, 0), Triple(rig.shapeOf(rig.cheek), rig.turn, 0)), emptyMap(), emptySet()))
	}
}