package org.umamo.ui.viewport.uv

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.brush.BrushDab
import org.umamo.edit.structure.toggleSelectable
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * Pins what a circle stroke over the UV editor's islands covers ([uvCircleStrokeSelection]).  On the rig's page the
 * quad spans (100, 100) to (120, 120) and the triangle's corners are (140, 100), (160, 100), and (140, 120).
 */
class UvObjectGizmoSelectionTest {
	private val quad = SelectionTarget.Drawable(UV_RIG_QUAD)
	private val other = SelectionTarget.Drawable(UV_RIG_OTHER)
	private val overQuad = dabAt(100f, 100f)
	private val overOther = dabAt(160f, 100f)
	private val clearOfBoth = dabAt(60f, 60f)

	/** A dab at the given display coordinates with radius 5. */
	private fun dabAt(x: Float, y: Float): BrushDab = BrushDab(x, y, radius = 5f, pressure = 1f, fromX = x, fromY = y)

	/** The selection [dabs] paint over the rig's page. */
	private fun painted(working: Selection, erasing: Boolean, vararg dabs: BrushDab, model: PuppetModel = uvRigModel()): Selection =
		uvCircleStrokeSelection(working, erasing, dabs.toList(), uvRigGeometries(model, uvRigPageFrame()), model)

	/** Covering any vertex selects the island; covering only its interior does not. */
	@Test
	fun anIslandIsCoveredByAnyOfItsVertices() {
		assertEquals(Selection(setOf(quad), quad), painted(Selection(), false, overQuad))
		assertEquals(Selection(), painted(Selection(), false, dabAt(110f, 110f)))
	}

	/** The last island touched by a stroke becomes active, regardless of where the stroke ends. */
	@Test
	fun theLastIslandReachedIsActive() {
		assertEquals(Selection(setOf(other, quad), quad), painted(Selection(), false, overOther, overQuad, clearOfBoth))
		assertEquals(Selection(setOf(quad, other), other), painted(Selection(), false, clearOfBoth, overQuad, overOther))
	}

	/** An erasing stroke removes what it covers and moves the active item to one still selected. */
	@Test
	fun anErasingStrokeRemovesAndMovesTheActive() {
		assertEquals(Selection(setOf(other), other), painted(Selection(setOf(other, quad), quad), true, overQuad))
	}

	/** A stroke that covers nothing returns the working selection itself. */
	@Test
	fun aStrokeOverNothingReturnsTheWorkingSelection() {
		val working = Selection(setOf(quad), quad)

		assertSame(working, painted(working, false, clearOfBoth))
	}

	/** An unselectable drawable's island is ignored by the stroke. */
	@Test
	fun anUnselectableIslandIsSkipped() {
		val session = uvObjectSession(emptyList())
		session.toggleSelectable(quad)

		assertEquals(Selection(setOf(other), other), painted(Selection(), false, overOther, overQuad, model = session.model.value))
	}
}