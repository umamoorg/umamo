package org.umamo.ui.workspace.commands

import org.umamo.edit.CONTROLLER_SLOT_COUNT
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.ControllerInput
import org.umamo.ui.action.bindableCommands
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.viewport.followSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A knob on a controller slot moves every parameter on the slot, and its rest commits them as one step. */
class ControllerSlotCommandsTest {
	private val angleX = ParameterId("ParamAngleX")
	private val bodyX = ParameterId("ParamBodyAngleX")
	private val mouth = ParameterId("ParamMouthOpenY")
	private val model =
		PuppetModel(
			parameters =
				listOf(
					Parameter(angleX, "Angle X", -30f, 30f, 0f),
					Parameter(bodyX, "Body X", -10f, 10f, 0f),
					Parameter(mouth, "Mouth Open", 0f, 1f, 0f),
				),
			parts = emptyList(),
			deformers = emptyList(),
			drawables =
				listOf(
					Drawable(
						id = DrawableId("face"),
						name = "face",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), intArrayOf(0, 1, 2)),
						geometryGrid = null,
					),
				),
			rootChildren = emptyList(),
			rootPartId = null,
		)
	private val session = EditorSession(model)
	private val liveParams = LiveParams(session.pose.value)
	private val pose = LiveParamsAdapter(liveParams, session)
	private val registry = CommandRegistry().also { registry -> registry.registerAll(controllerSlotCommands(session, pose, SessionAvailability(session))) }

	/**
	 * Turns slot 3's knob through [positions], each one message.
	 *
	 * @param Float positions Where the knob stands at each message.
	 */
	private fun turn(vararg positions: Float) {
		positions.forEach { position -> assertTrue(registry.invoke("controller.slot.3", ControllerInput.Move(position))) }
	}

	@Test
	fun aMovePreviewsEveryParameterOnTheSlotAndNoOther() {
		session.setControllerSlot(angleX, 3)
		session.setControllerSlot(bodyX, 3)
		session.setControllerSlot(mouth, 4)
		val mouthBefore = liveParams.values[mouth]

		turn(1f)

		assertEquals(30f, liveParams.values[angleX])
		assertEquals(10f, liveParams.values[bodyX])
		assertEquals(mouthBefore, liveParams.values[mouth], "a parameter on another slot stays")
		assertFalse(session.canUndo.value, "a move is a preview, no step yet")
	}

	@Test
	fun theRestCommitsTheTurnAsOneStep() {
		session.setControllerSlot(angleX, 3)
		session.setControllerSlot(bodyX, 3)
		val stepsBefore = session.historyView.value.steps.size

		turn(0.6f, 0.8f, 1f)
		registry.invoke("controller.slot.3", ControllerInput.End)

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one step for the whole turn")
		assertEquals(30f, session.pose.value[angleX])
		assertEquals(10f, session.pose.value[bodyX])

		registry.invoke("controller.slot.3", ControllerInput.End)

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "a rest with nothing moved records nothing")
	}

	/**
	 * Two knobs turned together are two steps, and the one that rests first records nothing of the other: undoing the
	 * second leaves its parameter where it started, never at a value it was passing through.
	 */
	@Test
	fun aRestCommitsItsOwnSlotAloneAndLeavesTheOtherTurning() {
		session.setControllerSlot(angleX, 3)
		session.setControllerSlot(mouth, 4)

		turn(1f)
		registry.invoke("controller.slot.4", ControllerInput.Move(0.5f))
		registry.endControllerGesture("controller.slot.3")
		liveParams.followSession(session)

		assertEquals(30f, session.pose.value[angleX])
		assertEquals(0f, session.pose.value[mouth], "a value the other knob is passing through is no step's")
		assertEquals(0.5f, liveParams.values[mouth], "and the viewport still shows it")

		registry.endControllerGesture("controller.slot.4")
		liveParams.followSession(session)

		assertEquals(0.5f, session.pose.value[mouth], "the other knob's own rest commits it, with no further move")

		session.undo()
		liveParams.followSession(session)

		assertEquals(mapOf(angleX to 30f, mouth to 0f), liveParams.values.filterKeys { id -> id != bodyX })
	}

	/** In Edit mode a slot is no command at all, so a knob nudged there ends nothing a command ends: a bone being extruded. */
	@Test
	fun editModeRunsNoSlot() {
		session.setControllerSlot(angleX, 3)
		val face = SelectionTarget.Drawable(DrawableId("face"))
		session.setSelection(Selection(setOf(face), face))
		session.setMode(EditorMode.Edit)
		val heard = mutableListOf<String>()
		registry.observeDispatch { command -> heard += command.id }

		assertFalse(registry.invoke("controller.slot.3", ControllerInput.Move(1f)))
		assertFalse(registry.invoke("controller.slot.3", ControllerInput.Nudge(0.1f)))
		assertEquals(emptyList(), heard)
	}

	/** Edit mode shows the rig at rest and pins the pose, so a knob moves nothing at all, posed rig or not. */
	@Test
	fun editModeMovesNothing() {
		session.setControllerSlot(angleX, 3)
		pose.preview(bodyX, 5f)
		pose.commit(setOf(bodyX))
		val posedBefore = session.pose.value
		val liveBefore = liveParams.values
		val face = SelectionTarget.Drawable(DrawableId("face"))
		session.setSelection(Selection(setOf(face), face))
		session.setMode(EditorMode.Edit)

		assertTrue(session.posePinned, "fixture: Edit mode pins the pose")

		registry.invoke("controller.slot.3", ControllerInput.Move(1f))
		registry.endControllerGesture("controller.slot.3")

		assertEquals(posedBefore, session.pose.value, "the rig's whole pose is as it was")
		assertEquals(liveBefore, liveParams.values, "and so is what the viewport is handed")
	}

	@Test
	fun aSlotDrivesNothingWithoutAPositionAndIsListedForBinding() {
		val slots = controllerSlotCommands(session, pose, SessionAvailability(session))

		assertEquals(CONTROLLER_SLOT_COUNT, slots.size)
		assertTrue(slots.all { command -> command.input == CommandInput.Value && !command.isAvailable(null) }, "a chord or the palette never runs one")
		assertEquals(slots.map { command -> command.id }, bindableCommands(slots).map { command -> command.id }, "the keybindings page lists every slot")
		assertEquals(listOf(7), slots[6].labelArguments, "each titled with its own number")
	}

	/**
	 * Turns slot 3's encoder through [amounts], each one message.
	 *
	 * @param Float amounts How far each message turns it, as a share of the range.
	 */
	private fun spin(vararg amounts: Float) {
		amounts.forEach { amount -> assertTrue(registry.invoke("controller.slot.3", ControllerInput.Nudge(amount))) }
	}

	/** An encoder continues from where the parameter is, so after an undo it carries on from the restored value. */
	@Test
	fun anEncoderTurnsOnFromTheValueNowWithNoJump() {
		session.setControllerSlot(angleX, 3)
		val stepsBefore = session.historyView.value.steps.size

		spin(0.1f, 0.1f)
		registry.invoke("controller.slot.3", ControllerInput.End)

		assertEquals(12f, session.pose.value.getValue(angleX), 1e-4f)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "the turn is one step")

		spin(0.1f)
		registry.invoke("controller.slot.3", ControllerInput.End)
		session.undo()
		// What the host's MirrorSessionIntoLiveParams does after every pose change: hand the session's pose to the viewport.
		liveParams.followSession(session)

		assertEquals(12f, liveParams.values.getValue(angleX), 1e-4f, "fixture: the undo restored the first turn's value")

		spin(-0.05f)

		assertEquals(9f, liveParams.values.getValue(angleX), 1e-4f, "the next turn starts from the restored value")
	}

	/** Edit mode pins the pose, so an encoder moves nothing either. */
	@Test
	fun editModeTurnsNothing() {
		session.setControllerSlot(angleX, 3)
		pose.preview(bodyX, 5f)
		pose.commit(setOf(bodyX))
		val posedBefore = session.pose.value
		val face = SelectionTarget.Drawable(DrawableId("face"))
		session.setSelection(Selection(setOf(face), face))
		session.setMode(EditorMode.Edit)

		registry.invoke("controller.slot.3", ControllerInput.Nudge(0.5f))
		registry.endControllerGesture("controller.slot.3")

		assertEquals(posedBefore, session.pose.value, "the rig's whole pose is as it was")
	}
}