package org.umamo.ui.viewport.uv

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.TexelAxis
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.UvMedianMove
import org.umamo.edit.transform.beginUvOperator
import org.umamo.edit.transform.displayToUv
import org.umamo.edit.transform.moveUvMedianAdjustable
import org.umamo.edit.transform.previewUvMedianMove
import org.umamo.edit.withParameter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The area the strip registers in. */
private const val STRIP_AREA = "uv-area"

/**
 * Tests typed UV Vertex / Median values as rigid Edit-mode moves in y-down texels, registered for the
 * operation strip without turning proportional editing off.  Quad vertices 0 and 1 sit at display (100, 100)
 * and (120, 100) on the 256-texel page, so their median is (110, 156) in y-down texels.
 */
class UvMedianMoveTest {
	/** The surface's proportional radius, unseeded until the first registration needs it. */
	private val radiusState: MutableState<Float?> = mutableStateOf(null)

	/**
	 * An Edit session over the quad with vertices 0 and 1 selected.
	 *
	 * @return EditorSession The session.
	 */
	private fun session(): EditorSession = uvEditSession(elements = listOf(MeshElement.Vertex(0), MeshElement.Vertex(1)))

	/**
	 * The move of the session's covered coordinates on the page, captured from its committed model.
	 *
	 * @param EditorSession session The session.
	 * @return UvMedianMove The move.
	 */
	private fun moveOf(session: EditorSession): UvMedianMove {
		val geometries = uvRigGeometries(session.model.value, uvRigPageFrame(), shown = listOf(UV_RIG_QUAD))

		return assertNotNull(uvMedianMove(session.meshSelection.value, geometries, uvRigPageFrame(), radiusState))
	}

	/**
	 * The quad's stored coordinates for display corners [display].
	 *
	 * @param FloatArray display The corners, interleaved (x, y), display y up.
	 * @return List<Float> The stored coordinates.
	 */
	private fun uvsAt(vararg display: Float): List<Float> = displayToUv(display, UV_RIG_PAGE_SIDE, UV_RIG_PAGE_SIDE).toList()

	/**
	 * Sets one of the live strip record's float rows, as the strip does.
	 *
	 * @param EditorSession session The session.
	 * @param String        key     The row.
	 * @param Float         value   Its new value.
	 */
	private fun adjustFloat(session: EditorSession, key: String, value: Float) {
		val record = assertNotNull(session.adjustableOperation.value)
		val row = record.parameters.first { parameter -> parameter.key == key } as OperatorParameter.FloatParameter
		session.adjustLastOperation(record.parameters.withParameter(key, row.copy(value = value)), adjustedKey = key)
	}

	/** Moves the covered coordinates rigidly by the median delta. */
	@Test
	fun aTypedXMovesTheCoveredCoordinatesRigidly() {
		val session = session()

		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 130f, STRIP_AREA)

		assertEquals(uvsAt(120f, 100f, 140f, 100f, 120f, 120f, 100f, 120f), uvRigUvsOf(session, UV_RIG_QUAD))
	}

	/** Interprets Y downward from the top edge: smaller values move coordinates up the page. */
	@Test
	fun aTypedYReadsDownFromTheTop() {
		val session = session()

		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.Y, 136f, STRIP_AREA)

		assertEquals(uvsAt(100f, 120f, 120f, 120f, 120f, 120f, 100f, 120f), uvRigUvsOf(session, UV_RIG_QUAD))
	}

	/** Records one undo step labeled as a UV move, or nothing when the median is unchanged. */
	@Test
	fun theMoveIsOneStepAndAnEmptyMoveIsNone() {
		val session = session()
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 110f, STRIP_AREA)
		assertSame(before, session.model.value, "the median was already there")
		assertNull(session.adjustableOperation.value, "and nothing registered")

		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 130f, STRIP_AREA)
		val steps = session.historyView.value.steps
		assertEquals(stepsBefore + 1, steps.size)
		assertEquals("change.uv.move", steps.last().labelKey)
	}

	/** Leaves the session unchanged during preview, then commits the full move on release. */
	@Test
	fun aPreviewCommitsNothingAndTheReleaseLandsTheWholeMove() {
		val session = session()
		val before = session.model.value
		val move = moveOf(session)

		assertNotNull(session.previewUvMedianMove(move, TexelAxis.X, 125f))
		assertSame(before, session.model.value)

		session.moveUvMedianAdjustable(move, TexelAxis.X, 130f, STRIP_AREA)
		val record = assertNotNull(session.adjustableOperation.value)
		assertEquals(STRIP_AREA, record.areaId)
		assertEquals(20f, (record.parameters.first { parameter -> parameter.key == TransformParameterKeys.MOVE_X } as OperatorParameter.FloatParameter).value)
	}

	/** A strip adjustment replays the move from the base. */
	@Test
	fun theStripReplaysTheMoveFromTheBase() {
		val session = session()
		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 130f, STRIP_AREA)
		val stepsBefore = session.historyView.value.steps.size

		adjustFloat(session, TransformParameterKeys.MOVE_X, 5f)

		assertEquals(uvsAt(105f, 100f, 125f, 100f, 120f, 120f, 100f, 120f), uvRigUvsOf(session, UV_RIG_QUAD))
		assertEquals(stepsBefore, session.historyView.value.steps.size, "the adjustment amends the step")
	}

	/** Keeps proportional editing enabled when adjusting a Move row. */
	@Test
	fun adjustingAMoveRowLeavesProportionalEditingOn() {
		val session = session()
		session.toggleProportionalEdit()
		val proportional = assertNotNull(session.proportionalEdit.value)

		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 130f, STRIP_AREA)
		adjustFloat(session, TransformParameterKeys.MOVE_X, 5f)

		assertEquals(proportional, session.proportionalEdit.value)
	}

	/** Enabling proportional editing from the strip preserves falloff, Connected Only, and 2D world radius. */
	@Test
	fun turningProportionalOnFromTheStripKeepsTheRememberedSettings() {
		val session = session()
		session.setProportionalFalloff(ProportionalFalloff.Sharp)
		session.toggleProportionalConnected()
		session.setProportionalRadius(345f)
		assertNull(session.proportionalEdit.value, "precondition: proportional editing is off")

		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 130f, STRIP_AREA)
		assertEquals(uvProportionalRadiusSeed(UV_RIG_PAGE_SIDE, UV_RIG_PAGE_SIDE), radiusState.value, "the surface's radius is seeded for the rows")
		val record = assertNotNull(session.adjustableOperation.value)
		val toggle = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.PROPORTIONAL } as OperatorParameter.BooleanParameter
		session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.PROPORTIONAL, toggle.copy(value = true)), adjustedKey = TransformParameterKeys.PROPORTIONAL)

		val state = assertNotNull(session.proportionalEdit.value)
		assertEquals(ProportionalFalloff.Sharp, state.falloff)
		assertTrue(state.connectedOnly)
		assertEquals(345f, state.radiusWorld, "the 2D radius is not reset to the default")
	}

	/** Enabling proportional editing from the strip pulls nearby unselected vertices in another edited mesh. */
	@Test
	fun turningProportionalOnFromTheStripReachesAnotherMeshInTheEdit() {
		// Only quad vertex 1 at (120, 100) is covered.  The triangle's (140, 100) corner is 20 texels away
		// (inside the 32-texel radius), and its (160, 100) corner is 40 texels away (outside).
		val session = uvEditSession(editing = listOf(UV_RIG_QUAD, UV_RIG_OTHER), elements = listOf(MeshElement.Vertex(1)))
		session.setProportionalFalloff(ProportionalFalloff.Linear)
		val geometries = uvRigGeometries(session.model.value, uvRigPageFrame(), shown = listOf(UV_RIG_QUAD, UV_RIG_OTHER))
		val move = assertNotNull(uvMedianMove(session.meshSelection.value, geometries, uvRigPageFrame(), radiusState))
		val otherBefore = uvRigUvsOf(session, UV_RIG_OTHER)

		session.moveUvMedianAdjustable(move, TexelAxis.X, 130f, STRIP_AREA)
		assertEquals(otherBefore, uvRigUvsOf(session, UV_RIG_OTHER), "the typed move takes no falloff")
		val record = assertNotNull(session.adjustableOperation.value)
		val toggle = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.PROPORTIONAL } as OperatorParameter.BooleanParameter
		session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.PROPORTIONAL, toggle.copy(value = true)), adjustedKey = TransformParameterKeys.PROPORTIONAL)

		val otherAfter = uvRigUvsOf(session, UV_RIG_OTHER)
		assertEquals(otherBefore[0] + 10f * (1f - 20f / 32f) / UV_RIG_PAGE_SIDE, otherAfter[0], 1e-5f, "the near corner takes three eighths of the move")
		assertEquals(otherBefore.subList(2, 4), otherAfter.subList(2, 4), "the corner outside the radius stays")
	}

	/** Adjusting Proportional Size updates the surface's texel radius without modifying the session's world radius. */
	@Test
	fun anAdjustedProportionalSizeLandsOnTheSurface() {
		val session = session()
		session.setProportionalRadius(345f)
		session.moveUvMedianAdjustable(moveOf(session), TexelAxis.X, 130f, STRIP_AREA)

		adjustFloat(session, TransformParameterKeys.PROPORTIONAL_SIZE, 12f)

		assertEquals(12f, radiusState.value, "the texel radius lands on the surface")
		assertEquals(345f, session.proportionalSettings.value.radiusWorld, "the world radius stays")
	}

	/** Ignores panel previews and commits while a UV transform operator is active. */
	@Test
	fun nothingLandsWhileAUvTransformRuns() {
		val session = session()
		val move = moveOf(session)
		session.beginUvOperator(MeshOperatorKind.Grab, STRIP_AREA)
		assertNotNull(session.activeUvOperator.value, "precondition: the operator latched")
		val before = session.model.value

		assertNull(session.previewUvMedianMove(move, TexelAxis.X, 130f))
		session.moveUvMedianAdjustable(move, TexelAxis.X, 130f, STRIP_AREA)

		assertSame(before, session.model.value)
	}
}