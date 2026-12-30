package org.umamo.edit.keyform

import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAction
import org.umamo.edit.KeyformAim
import org.umamo.edit.ParameterSelection
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies geometry-track key editing: moving, crossing, inserting, collapsing, and drag planning.
 * Collapsing a drawable removes its grid (falling back to rest mesh); collapsing a deformer retains
 * the remaining form because deformers have no rest lattice.
 */
class KeyformGeometryEditsTest {
	private val angleX = ParameterId("ParamAngleX")
	private val angleY = ParameterId("ParamAngleY")
	private val drawableId = DrawableId("d")
	private val deformerId = DeformerId("w")
	private val parameter = Parameter(angleX, "ParamAngleX", min = -30f, max = 30f, default = 0f)

	/** A three-key mesh-delta grid over ParamAngleX, one delta per key. */
	private fun meshGrid(): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			axes = listOf(KeyformAxis(angleX, floatArrayOf(-30f, 0f, 30f))),
			cells =
				listOf(
					KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(-1f, 0f))),
					KeyformCell(intArrayOf(1), MeshDeltaForm(floatArrayOf(0f, 0f))),
					KeyformCell(intArrayOf(2), MeshDeltaForm(floatArrayOf(1f, 0f))),
				),
		)

	private fun model(): PuppetModel =
		PuppetModel(
			parameters = listOf(parameter),
			parts = emptyList(),
			deformers =
				listOf(
					Deformer.Warp(
						id = deformerId,
						name = "w",
						parent = null,
						partId = null,
						rows = 2,
						columns = 2,
						isQuadTransform = true,
						geometryGrid =
							KeyformGrid(
								axes = listOf(KeyformAxis(angleX, floatArrayOf(-30f, 0f, 30f))),
								cells =
									listOf(
										KeyformCell(intArrayOf(0), WarpLatticeForm(FloatArray(8))),
										KeyformCell(intArrayOf(1), WarpLatticeForm(FloatArray(8))),
										KeyformCell(intArrayOf(2), WarpLatticeForm(FloatArray(8))),
									),
							),
					),
				),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "d",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = null,
						geometryGrid = meshGrid(),
					),
				),
			rootChildren = emptyList(),
			rootPartId = null,
		)

	/**
	 * Two-parameter model keyed only on the vertical axis, matching a 2D pad whose active parameter
	 * is the horizontal axis.
	 */
	private fun padModel(): PuppetModel {
		val vertical = Parameter(angleY, "ParamAngleY", min = -30f, max = 30f, default = 0f)
		val onVertical = KeyformGrid(listOf(KeyformAxis(angleY, floatArrayOf(-30f, 0f, 30f))), meshGrid().cells)
		val base = model()

		return base.copy(
			parameters = listOf(parameter, vertical),
			drawables = listOf(base.drawables.single().copy(geometryGrid = onVertical)),
		)
	}

	/** The drawable's geometry axis keys after an edit. */
	private fun keysOf(puppet: PuppetModel): List<Float> =
		assertNotNull(puppet.drawables.single().geometryGrid).axes.single().keys.toList()

	/** Moving a geometry key repositions it without touching the cells it addresses. */
	@Test
	fun movingAGeometryKeyRepositionsIt() {
		val moved = model().withGeometryKeyMoved(KeyformOwner.Drawable(drawableId), parameter, keyIndex = 1, toValue = 12f)
		assertEquals(listOf(-30f, 12f, 30f), keysOf(moved))
		assertEquals(
			listOf(-1f, 0f, 1f),
			assertNotNull(moved.drawables.single().geometryGrid)
				.cells
				.sortedBy { cell -> cell.coordinate[0] }
				.map { cell -> cell.form.positionDeltas[0] },
			"a move changes key positions only - the cells stay where they were",
		)
	}

	/** Dragging a key past its neighbor re-sorts the axis and permutes cells to carry its form. */
	@Test
	fun movingAGeometryKeyCrossesItsNeighbour() {
		val moved = model().withGeometryKeyMoved(KeyformOwner.Drawable(drawableId), parameter, keyIndex = 1, toValue = 99f)
		assertEquals(listOf(-30f, 30f, 99f), keysOf(moved), "the axis re-sorts")
		assertEquals(
			listOf(-1f, 1f, 0f),
			assertNotNull(moved.drawables.single().geometryGrid)
				.cells
				.sortedBy { cell -> cell.coordinate[0] }
				.map { cell -> cell.form.positionDeltas[0] },
			"the moved key's own form (0) travelled to the end; the key it passed (1) shifted down",
		)
	}

	/** Inserting a geometry key holds the interpolated form, so the deformation through it is unchanged. */
	@Test
	fun insertingAGeometryKeyHoldsTheInterpolatedForm() {
		val inserted = model().withGeometryKeyInserted(KeyformOwner.Drawable(drawableId), parameter, 15f)
		assertEquals(listOf(-30f, 0f, 15f, 30f), keysOf(inserted))
		val grid = assertNotNull(inserted.drawables.single().geometryGrid)
		// Halfway between the deltas at 0 and 30, which hold 0 and 1.
		val insertedCell = assertNotNull(grid.cells.firstOrNull { cell -> cell.coordinate[0] == 2 })
		assertEquals(0.5f, insertedCell.form.positionDeltas[0], 1e-5f)
	}

	/** Collapsing a drawable below two keys removes its grid so it falls back to its rest mesh. */
	@Test
	fun removingCollapsesADrawablesAxis() {
		val owner = KeyformOwner.Drawable(drawableId)
		val once = model().withGeometryKeyRemoved(owner, parameter, keyIndex = 1)
		assertEquals(listOf(-30f, 30f), keysOf(once))
		val twice = once.withGeometryKeyRemoved(owner, parameter, keyIndex = 1)
		assertNull(twice.drawables.single().geometryGrid, "below two keys the axis collapses entirely")
	}

	/** Collapsing a deformer retains the last key's form because deformers have no rest lattice. */
	@Test
	fun removingCollapsesADeformersAxisOntoTheKeyThatWasLeft() {
		val owner = KeyformOwner.Deformer(deformerId)
		val once = model().withGeometryKeyRemoved(owner, parameter, keyIndex = 1)
		val warp = once.deformers.single() as Deformer.Warp
		assertEquals(listOf(-30f, 30f), assertNotNull(warp.geometryGrid).axes.single().keys.toList())
		val left = assertNotNull(warp.geometryGrid).cells.single { cell -> cell.coordinate[0] == 0 }
		val twice = once.withGeometryKeyRemoved(owner, parameter, keyIndex = 1)
		val unkeyed = assertNotNull((twice.deformers.single() as Deformer.Warp).geometryGrid, "without a grid the warp and what is under it would be hidden")
		assertEquals(emptyList(), unkeyed.axes)
		assertSame(left.form, unkeyed.cells.single().form)
	}

	/** A part carries no geometry, so every op leaves the model alone rather than throwing. */
	@Test
	fun ownersWithoutGeometryAreLeftAlone() {
		val puppet = model()
		val owner = KeyformOwner.Glue(drawableId, drawableId)
		assertSame(puppet, puppet.withGeometryKeyMoved(owner, parameter, keyIndex = 0, toValue = 10f))
		assertSame(puppet, puppet.withGeometryKeyInserted(owner, parameter, 10f))
		assertSame(puppet, puppet.withGeometryKeyRemoved(owner, parameter, keyIndex = 0))
	}

	/** Near-coincident keys are addressed by ordinal rather than value lookup. */
	@Test
	fun nearCoincidentKeysAreStillIndividuallyAddressable() {
		val owner = KeyformOwner.Drawable(drawableId)
		// Move key 1 close to key 2, then move key 2 to ensure ordinal addressing keeps key 1 put.
		val crowded = model().withGeometryKeyMoved(owner, parameter, keyIndex = 1, toValue = 30f)
		val middle = keysOf(crowded)[1]
		assertTrue(30f - middle < 0.01f, "the middle key should have clamped right up against the last (at $middle)")
		val moved = crowded.withGeometryKeyMoved(owner, parameter, keyIndex = 2, toValue = 99f)
		assertEquals(middle, keysOf(moved)[1], "moving the last key must not disturb the one beside it")
	}

	/** A pose resolves to the exact key ordinal it sits on, or -1 between keys. */
	@Test
	fun aPoseResolvesToTheKeyItStandsOn() {
		val puppet = model()
		val geometry = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		assertEquals(1, puppet.trackKeyIndexAtPose(geometry, parameter, mapOf(angleX to 0f)))
		assertEquals(2, puppet.trackKeyIndexAtPose(geometry, parameter, mapOf(angleX to 30f)))
		assertEquals(-1, puppet.trackKeyIndexAtPose(geometry, parameter, mapOf(angleX to 15f)), "between keys")
	}

	/** An owner with no geometry resolves to nothing rather than throwing. */
	@Test
	fun aTrackWithNoGridResolvesToNothing() {
		val glue = KeyformTrackRef.Geometry(KeyformOwner.Glue(drawableId, drawableId))
		assertEquals(-1, model().trackKeyIndexAtPose(glue, parameter, mapOf(angleX to 0f)))
	}

	/** Moving multiple keys to one value commits as a single undo step. */
	@Test
	fun movingSeveralKeysToOneValueIsOneStep() {
		val session = EditorSession(model())
		val drawableTrack = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		val deformerTrack = KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId))
		session.moveTrackKeys(
			listOf(Triple(drawableTrack, parameter, 1), Triple(deformerTrack, parameter, 1)),
			toValue = 12f,
		)

		assertEquals(listOf(-30f, 12f, 30f), keysOf(session.model.value), "the drawable's key moved")
		val warp = session.model.value.deformers.single() as Deformer.Warp
		assertEquals(
			listOf(-30f, 12f, 30f),
			assertNotNull(warp.geometryGrid).axes.single().keys.toList(),
			"and so did the deformer's, to the same place",
		)

		session.undo()
		assertEquals(listOf(-30f, 0f, 30f), keysOf(session.model.value), "one undo restores both")
		assertTrue(!session.canUndo.value, "because there was only ever one step")
	}

	/**
	 * Builds the test model with ParamAngleX over [min]..[max] and custom key positions.
	 *
	 * @param Float      min          Parameter minimum.
	 * @param Float      max          Parameter maximum.
	 * @param FloatArray drawableKeys Drawable key positions.
	 * @param FloatArray warpKeys     Warp key positions.
	 * @return Pair<PuppetModel, Parameter> The model and parameter.
	 */
	private fun rangedModel(min: Float, max: Float, drawableKeys: FloatArray, warpKeys: FloatArray): Pair<PuppetModel, Parameter> {
		val ranged = parameter.copy(min = min, max = max, default = min)
		val base = model()
		val drawable = base.drawables.single()
		val warp = base.deformers.single() as Deformer.Warp
		val puppet =
			base.copy(
				parameters = listOf(ranged),
				drawables = listOf(drawable.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(angleX, drawableKeys)), meshGrid().cells))),
				deformers =
					listOf(warp.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(angleX, warpKeys)), assertNotNull(warp.geometryGrid).cells))),
			)

		return puppet to ranged
	}

	/** The warp's geometry axis keys after an edit. */
	private fun warpKeysOf(puppet: PuppetModel): List<Float> =
		assertNotNull((puppet.deformers.single() as Deformer.Warp).geometryGrid).axes.single().keys.toList()

	/** Anchored drags land at the exact target value despite float32 fraction rounding. */
	@Test
	fun theHandsStackLandsExactlyWhereItWasLetGo() {
		val (puppet, ranged) = rangedModel(0f, 1f, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0f, 0.5f, 1f))
		val stack =
			listOf(
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId)), ranged, 1),
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId)), ranged, 1),
			)
		val fraction = (0.1f - 0.5f) / 1f

		val withoutHand = EditorSession(puppet)
		withoutHand.dragTrackKeys(stack, fraction)
		assertTrue(keysOf(withoutHand.model.value)[1] != 0.1f, "the fraction alone misses the target, so the hand is what lands it")

		val session = EditorSession(puppet)
		session.dragTrackKeys(stack, fraction, TrackKeyDragAnchor(angleX, from = 0.5f, to = 0.1f))

		assertEquals(listOf(0f, 0.1f, 1f), keysOf(session.model.value))
		assertEquals(listOf(0f, 0.1f, 1f), warpKeysOf(session.model.value), "the whole stack lands together")
	}

	/** An anchored key crossing a neighbor still lands at the exact value and reports its new ordinal. */
	@Test
	fun aHandCrossingANeighbourLandsExactly() {
		val (puppet, ranged) = rangedModel(-1f, 1f, floatArrayOf(-1f, 0f, 1f), floatArrayOf(-1f, 0f, 1f))
		val session = EditorSession(puppet)
		val stack =
			listOf(
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId)), ranged, 0),
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId)), ranged, 0),
			)

		val landed = session.dragTrackKeys(stack, (0.1f + 1f) / 2f, TrackKeyDragAnchor(angleX, from = -1f, to = 0.1f))

		assertEquals(listOf(0f, 0.1f, 1f), keysOf(session.model.value))
		assertEquals(listOf(1, 1), landed)
	}

	/** Unanchored keys in the same drag travel by the fraction delta. */
	@Test
	fun theRestOfTheGroupTravelsByTheFraction() {
		val (puppet, ranged) = rangedModel(0f, 1f, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0f, 0.7f, 1f))
		val session = EditorSession(puppet)
		val keys =
			listOf(
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId)), ranged, 1),
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId)), ranged, 1),
			)

		session.dragTrackKeys(keys, -0.4f, TrackKeyDragAnchor(angleX, from = 0.5f, to = 0.1f))

		assertEquals(0.1f, keysOf(session.model.value)[1])
		assertTrue(abs(warpKeysOf(session.model.value)[1] - 0.3f) < 1e-6f, "the warp key moved by the same share")
	}

	/** Clamping any member of a group drag stops the anchor short of its target as well. */
	@Test
	fun aWallLimitedGroupIgnoresTheHand() {
		val (puppet, ranged) = rangedModel(0f, 1f, floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0.2f, 0.6f, 1f))
		val session = EditorSession(puppet)
		val keys =
			listOf(
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId)), ranged, 1),
				Triple(KeyformTrackRef.Geometry(KeyformOwner.Deformer(deformerId)), ranged, 0),
			)

		session.dragTrackKeys(keys, -0.4f, TrackKeyDragAnchor(angleX, from = 0.5f, to = 0.1f))

		assertEquals(0f, warpKeysOf(session.model.value)[0], "the warp key stopped at the wall")
		assertTrue(abs(keysOf(session.model.value)[1] - 0.3f) < 1e-6f, "and the hand stopped with it, short of 0.1")
	}

	/**
	 * A dragged key nudged beside a neighbor by EPS_SPAN reports its own new ordinal rather than
	 * the neighbor's.
	 */
	@Test
	fun aKeyDraggedOntoItsNeighbourReportsItsOwnOrdinal() {
		val session = EditorSession(model())
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		// Keys [-30, 0, 30] with 0 and 30 selected, dragged left until the key at 0 reaches the key at -30.
		val landed = session.dragTrackKeys(listOf(Triple(track, parameter, 1), Triple(track, parameter, 2)), fraction = -0.5f)

		val keys = keysOf(session.model.value)
		assertEquals(-30f, keys[0], "the key already at the end did not move")
		assertTrue(keys[1] > -30f && keys[1] < -29.99f, "the dragged key was nudged clear of it, at ${keys[1]}")
		assertEquals(0f, keys[2])
		assertEquals(listOf(1, 2), landed, "the dragged keys report THEIR ordinals, not the resident key's")
	}

	/** With multiple targeted parameters and no named axis, the edit parks and prompts the user. */
	@Test
	fun anAmbiguousTargetParksTheEditUntilAnAxisIsPicked() {
		// Drawable is keyed on vertical axis only while active parameter is horizontal.
		val session = EditorSession(padModel())
		session.setParameterSelection(ParameterSelection(setOf(angleX, angleY), active = angleX))
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))

		session.captureKeyOnTrack(track, parameterId = null, aim = KeyformAim.Position(15f, keyIndex = null))
		val parked = assertNotNull(session.pendingParameterChoice.value, "the edit parks rather than guessing")
		assertEquals(KeyformAction.Capture, parked.action)
		assertContentEquals(listOf(angleX, angleY), parked.candidates, "listed in model order")
		assertEquals(listOf(-30f, 0f, 30f), keysOf(session.model.value), "and nothing was written yet")

		session.resolveParameterChoice(angleY)
		assertNull(session.pendingParameterChoice.value, "answering clears the prompt")
		assertEquals(listOf(-30f, 0f, 15f, 30f), keysOf(session.model.value), "the key landed on the PICKED axis")
	}

	/** A caller specifying an explicit axis bypasses the prompt. */
	@Test
	fun aNamedAxisBypassesTheChoicePrompt() {
		val session = EditorSession(padModel())
		session.setParameterSelection(ParameterSelection(setOf(angleX, angleY), active = angleX))
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))

		session.captureKeyOnTrack(track, parameterId = angleY, aim = KeyformAim.Position(15f, keyIndex = null))
		assertNull(session.pendingParameterChoice.value, "a named axis is the answer, so nothing is asked")
		assertEquals(listOf(-30f, 0f, 15f, 30f), keysOf(session.model.value))
	}

	/** Dragging a multi-key selection translates all keys by the same delta. */
	@Test
	fun draggingASelectionMovesEveryKeyByTheSameDistance() {
		val session = EditorSession(model())
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		// -30 and 0, dragged a tenth of the 60-wide range: +6 each.
		val landed = session.dragTrackKeys(listOf(Triple(track, parameter, 0), Triple(track, parameter, 1)), fraction = 0.1f)

		assertEquals(listOf(-24f, 6f, 30f), keysOf(session.model.value))
		assertEquals(listOf(0, 1), landed, "neither key crossed anything, so both keep their ordinals")
		session.undo()
		assertEquals(listOf(-30f, 0f, 30f), keysOf(session.model.value), "one undo restores the whole drag")
		assertTrue(!session.canUndo.value, "because it was one step")
	}

	/** Group drags stop at the most constrained member to preserve key spacing. */
	@Test
	fun aGroupDragStopsAtItsMostConstrainedMember() {
		val session = EditorSession(model())
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		// Key at 30 is at maximum, so the whole drag is refused.
		session.dragTrackKeys(listOf(Triple(track, parameter, 1), Triple(track, parameter, 2)), fraction = 0.5f)
		assertEquals(listOf(-30f, 0f, 30f), keysOf(session.model.value), "nothing moved, so nothing piled up")

		// Half of that is reachable: the key at 0 can take +15, the key at 30 cannot move at all.
		session.dragTrackKeys(listOf(Triple(track, parameter, 0), Triple(track, parameter, 1)), fraction = 0.25f)
		assertEquals(listOf(-15f, 15f, 30f), keysOf(session.model.value), "both moved the same 15, and the gap is intact")
	}

	/** A key crossing a neighbor reports its new ordinal so callers can update selection. */
	@Test
	fun aGroupDragReportsWhereEachKeyLanded() {
		val session = EditorSession(model())
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		// Only the FIRST key is selected; dragging it +40 carries it past the key at 0.
		val landed = session.dragTrackKeys(listOf(Triple(track, parameter, 0)), fraction = 40f / 60f)
		assertEquals(listOf(0f, 10f, 30f), keysOf(session.model.value), "it crossed the key at 0 and the axis re-sorted")
		assertEquals(listOf(1), landed, "and it now sits at ordinal 1")
	}

	/** Each member clamps to its own parameter range. */
	@Test
	fun aBatchMoveClampsPerParameter() {
		val session = EditorSession(model())
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))
		session.moveTrackKeys(listOf(Triple(track, parameter, 1)), toValue = 9999f)
		assertEquals(30f, keysOf(session.model.value).last(), "clamped to the parameter's maximum")
	}

	/** Landing queries share the edit planner and report the same ordinals as the edits. */
	@Test
	fun theLandingQueriesAgreeWithTheEditsTheyDescribe() {
		val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawableId))

		// Drags a single key past its neighbour, with keys [-30, 0, 30] and the first sent to +10.
		val moveSession = EditorSession(model())
		val predictedMove = moveSession.model.value.trackKeyIndexAfterMove(track, parameter, keyIndex = 0, toValue = 10f)
		assertEquals(1, predictedMove, "it crosses the key at 0")
		assertEquals(predictedMove, moveSession.moveTrackKey(track, parameter, keyIndex = 0, toValue = 10f))

		// The same crossing as a group drag, and a clamp the drag refuses outright.
		val dragSession = EditorSession(model())
		val keys = listOf(Triple(track, parameter, 0))
		val predictedDrag = dragSession.model.value.trackKeyDragLandings(keys, fraction = 40f / 60f)
		assertEquals(listOf(1), predictedDrag)
		assertEquals(predictedDrag, dragSession.dragTrackKeys(keys, fraction = 40f / 60f))
		assertEquals(
			listOf(1),
			dragSession.model.value.trackKeyDragLandings(listOf(Triple(track, parameter, 1)), fraction = 0f),
			"a drag that moves nothing reports the ordinals it was given",
		)
	}
}