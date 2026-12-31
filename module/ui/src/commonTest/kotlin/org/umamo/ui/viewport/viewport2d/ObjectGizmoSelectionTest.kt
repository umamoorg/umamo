package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.brush.BrushDab
import org.umamo.edit.structure.toggleSelectable
import org.umamo.runtime.model.DrawableId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * Pins the Object overlay's region selection over drawable centroids ([circleStrokeSelection],
 * [boxSelection]) and the one anchor holder they read ([ObjectSelectionAnchors]).  The rig's quad centroid
 * sits at screen (200, 150) and the other drawable's at about (346.7, 136.7).
 */
class ObjectGizmoSelectionTest {
	private val quad = SelectionTarget.Drawable(RIG_QUAD)
	private val other = SelectionTarget.Drawable(RIG_OTHER)
	private val centroids =
		mapOf<SelectionTarget, FloatArray>(
			SelectionTarget.Drawable(RIG_QUAD) to floatArrayOf(10f, -10f),
			SelectionTarget.Drawable(RIG_OTHER) to floatArrayOf(140f / 3f, -20f / 3f),
		)
	private val model = gizmoRigModel()

	/**
	 * One dab over the rig.
	 *
	 * @param Selection working The working selection.
	 * @param Boolean   erasing Whether the dab erases.
	 * @param Float     x       The brush center's x in world space.
	 * @param Float     z       The brush center's z in world space.
	 * @return Selection The painted selection.
	 */
	private fun dab(working: Selection, erasing: Boolean, x: Float, z: Float): Selection = circleStrokeSelection(working, erasing, listOf(dabAt(x, z)), centroids, model)

	/** A dab at the given world-space coordinates with radius 5. */
	private fun dabAt(x: Float, z: Float): BrushDab = BrushDab(x, z, radius = 5f, pressure = 1f, fromX = x, fromY = z)

	/** A dab adds what it covers and makes the last of it active. */
	@Test
	fun aDabAddsWhatItCovers() {
		val painted = dab(Selection(setOf(other), other), erasing = false, x = 10f, z = -10f)

		assertEquals(setOf(other, quad), painted.targets)
		assertEquals(quad, painted.active)
	}

	/** In a multi-dab stroke, the last dab covering a target determines the active object, matching sequential single dabs. */
	@Test
	fun theLastObjectReachedIsActive() {
		val overOther = dabAt(140f / 3f, -20f / 3f)
		val overQuad = dabAt(10f, -10f)
		val pastQuad = dabAt(-35f, 22f)

		assertEquals(quad, circleStrokeSelection(Selection(), false, listOf(overOther, overQuad, pastQuad), centroids, model).active)
		assertEquals(other, circleStrokeSelection(Selection(), false, listOf(pastQuad, overQuad, overOther), centroids, model).active)
	}

	/** An erasing dab removes; when it removes the active target, the last one left becomes active. */
	@Test
	fun anErasingDabRemovesAndMovesTheActive() {
		val painted = dab(Selection(setOf(other, quad), quad), erasing = true, x = 10f, z = -10f)

		assertEquals(setOf(other), painted.targets)
		assertEquals(other, painted.active)
	}

	/** A dab that covers nothing returns the working selection itself. */
	@Test
	fun anEmptyDabReturnsTheWorkingSelection() {
		val working = Selection(setOf(quad), quad)

		assertSame(working, dab(working, erasing = false, x = -35f, z = 22f))
	}

	/** A drawable that cannot be selected is never painted. */
	@Test
	fun aDabSkipsAnUnselectableDrawable() {
		val session = gizmoObjectSession(emptyList())
		session.toggleSelectable(quad)

		val painted = circleStrokeSelection(Selection(), false, listOf(dabAt(10f, -10f)), centroids, session.model.value)

		assertEquals(emptySet(), painted.targets)
	}

	/** A box dragged in any direction encloses the same centroids. */
	@Test
	fun aReversedBoxEnclosesTheSame() {
		val forward = boxSelection(Selection(), Offset(180f, 130f), Offset(220f, 170f), false, RIG_CAMERA, RIG_AREA_SIZE, centroids, model)
		val reversed = boxSelection(Selection(), Offset(220f, 170f), Offset(180f, 130f), false, RIG_CAMERA, RIG_AREA_SIZE, centroids, model)

		assertEquals(setOf(quad), forward.targets)
		assertEquals(forward.targets, reversed.targets)
		assertEquals(quad, reversed.active)
	}

	/** An additive box that encloses nothing keeps the selection and its active target. */
	@Test
	fun anEmptyAdditiveBoxKeepsTheActive() {
		val current = Selection(setOf(quad), quad)

		val boxed = boxSelection(current, Offset(20f, 20f), Offset(60f, 60f), true, RIG_CAMERA, RIG_AREA_SIZE, centroids, model)

		assertEquals(setOf(quad), boxed.targets)
		assertEquals(quad, boxed.active)
	}

	/** The holder reads its source only when refreshed, and serves that snapshot until the next refresh. */
	@Test
	fun theAnchorsServeTheirLastSnapshot() {
		var reads = 0
		var source = mapOf<SelectionTarget, FloatArray>(quad to floatArrayOf(1f, 2f))
		val anchors =
			ObjectSelectionAnchors {
				reads++
				source
			}
		assertEquals(emptyMap(), anchors.anchors)

		anchors.refresh()
		source = mapOf(other to floatArrayOf(3f, 4f))

		assertEquals(setOf<SelectionTarget>(quad), anchors.anchors.keys)
		assertEquals(1, reads)
	}

	/** The tint preview's ids are the selection's drawables, whatever else it holds. */
	@Test
	fun theSelectedDrawableIdsSkipOtherTargets() {
		val selection = Selection(setOf(quad, SelectionTarget.Drawable(DrawableId("x"))), quad)

		assertEquals(setOf(RIG_QUAD, DrawableId("x")), selection.selectedDrawableIds())
	}
}