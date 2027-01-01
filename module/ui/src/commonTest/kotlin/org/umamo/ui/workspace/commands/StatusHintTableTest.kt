package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.ui.action.KEYMAP_PRESET_IDS
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.action.keymapPresetSpecs
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.status_bind_brush
import org.umamo.ui.resources.status_bind_edit_mode
import org.umamo.ui.resources.status_bind_envelope_falloff
import org.umamo.ui.resources.status_bind_envelope_radius
import org.umamo.ui.resources.status_bind_extrude
import org.umamo.ui.resources.status_bind_grab
import org.umamo.ui.resources.status_bind_insert_key
import org.umamo.ui.resources.status_bind_rotate
import org.umamo.ui.resources.status_bind_scale
import org.umamo.ui.resources.status_bind_visibility
import org.umamo.ui.resources.status_select_mode
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBoneChain
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.statusbar.STATUS_HINT_LIMIT
import org.umamo.ui.workspace.statusbar.everyStatusHintFor
import org.umamo.ui.workspace.statusbar.statusHintsFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins which commands the status bar may suggest, and in which document states.
 *
 * The status bar recomputes its suggestions when the registered table (document), editor mode, what is
 * being edited, hovered space, or keymap changes.  Because availability is a live query the composition cannot
 * observe, a hinted command's availability and suggestedWhen must depend on the document, the mode,
 * and what is being edited alone.  This test pins the full hinted table so any new hint is checked against that rule.
 */
class StatusHintTableTest {
	/**
	 * When a hinted command is suggested, across the four states the status bar recomputes on.
	 *
	 * @property Boolean noDocument Whether it is suggested with no document open.
	 * @property Boolean objectMode Whether it is suggested in Object mode.
	 * @property Boolean editMode   Whether it is suggested in Edit mode.
	 * @property Boolean poseMode   Whether it is suggested in Pose mode.
	 */
	private data class SuggestedIn(val noDocument: Boolean, val objectMode: Boolean, val editMode: Boolean, val poseMode: Boolean)

	/**
	 * Whether each hinted command is suggested over [session], by id.  The space dimension is left
	 * out because CommandSpacesTableTest covers it.
	 *
	 * @param EditorSession? session The session the tables close over, or null for no document.
	 * @return Map<String, Boolean> Every hinted command's id with whether it is suggested.
	 */
	private fun suggestedById(session: EditorSession?): Map<String, Boolean> =
		everyCommandTable(session)
			.mapNotNull { command ->
				command.hint?.let { hint -> command.id to (command.availability.isAvailable() && hint.suggestedWhen.isAvailable()) }
			}.toMap()

	/** The hinted commands, each with the states it is suggested in; every other command carries no hint. */
	@Test
	fun theHintedCommandsAreExactlyThese() {
		val inObjectModeOnly = SuggestedIn(noDocument = false, objectMode = true, editMode = false, poseMode = false)
		val inElementModes = SuggestedIn(noDocument = false, objectMode = false, editMode = true, poseMode = true)
		val outsideEditMode = SuggestedIn(noDocument = false, objectMode = true, editMode = false, poseMode = true)
		// Pose mode also accepts brushes on lattices, but the status bar omits the hint due to limited space.
		val inEditModeOnly = SuggestedIn(noDocument = false, objectMode = false, editMode = true, poseMode = false)
		val inPoseModeOnly = SuggestedIn(noDocument = false, objectMode = false, editMode = false, poseMode = true)
		val withADocument = SuggestedIn(noDocument = false, objectMode = true, editMode = true, poseMode = true)
		// The fixture's Edit session is over a mesh; aBoneSessionSuggestsItsOwnList pins the session these are suggested in.
		val overBonesAlone = SuggestedIn(noDocument = false, objectMode = false, editMode = false, poseMode = false)
		val expected =
			mapOf(
				"mode.toggleEdit" to outsideEditMode,
				"object.toggleVisibility" to inObjectModeOnly,
				"mesh.grab" to withADocument,
				"mesh.scale" to withADocument,
				"mesh.rotate" to withADocument,
				"mesh.extrude" to overBonesAlone,
				"bone.envelopeRadius" to overBonesAlone,
				"bone.envelopeFalloff" to overBonesAlone,
				"brush.last" to inEditModeOnly,
				"mesh.selectMode.vertex" to inElementModes,
				"mesh.selectMode.edge" to inElementModes,
				"mesh.selectMode.face" to inElementModes,
				"uv.pinPlacement" to inObjectModeOnly,
				"keyform.insert" to outsideEditMode,
				"keyform.delete" to outsideEditMode,
				"keyform.insertPie" to inPoseModeOnly,
			)
		val noDocument = suggestedById(null)
		val objectMode = suggestedById(commandFixtureSession(EditorMode.Object))
		val editMode = suggestedById(commandFixtureSession(EditorMode.Edit))
		val poseMode = suggestedById(commandFixtureSession(EditorMode.Pose))
		val actual =
			noDocument.keys.associateWith { id ->
				SuggestedIn(
					noDocument = noDocument.getValue(id),
					objectMode = objectMode.getValue(id),
					editMode = editMode.getValue(id),
					poseMode = poseMode.getValue(id),
				)
			}

		assertEquals(expected, actual)
	}

	/**
	 * An Edit session over bones suggests Extrude ahead of the two envelope sizes (so narrow windows
	 * keep Extrude visible), and none of the suggestions are cut under any preset.
	 */
	@Test
	fun aBoneSessionSuggestsItsOwnList() {
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(setOf(turn), turn))
		session.setMode(EditorMode.Edit)
		assertTrue(session.meshSelection.value.editsBones, "precondition: the session edits a bone")

		val suggested = suggestedById(session)

		for (id in listOf("mesh.extrude", "bone.envelopeRadius", "bone.envelopeFalloff")) {
			assertEquals(true, suggested[id], id)
		}

		assertEquals(false, suggested["brush.last"], "a bone takes no brush")

		for (presetId in KEYMAP_PRESET_IDS) {
			val uncut = everyStatusHintFor(everyCommandTable(session), Keymap.fromSpecs(keymapPresetSpecs(presetId)), SpaceKind.Viewport2D)

			assertEquals(listOf(Res.string.status_bind_extrude, Res.string.status_bind_envelope_radius, Res.string.status_bind_envelope_falloff), uncut.map { hint -> hint.label }.takeLast(3), "$presetId ends with them")
			assertTrue(uncut.size <= STATUS_HINT_LIMIT, "$presetId has ${uncut.size} suggestions, and the strip shows $STATUS_HINT_LIMIT: ${uncut.map { hint -> hint.label.key }}")
		}
	}

	/** Under the default keymap, each mode suggests its own list over a viewport. */
	@Test
	fun eachModeSuggestsItsOwnListOverAViewport() {
		val transforms = listOf(Res.string.status_bind_grab, Res.string.status_bind_rotate, Res.string.status_bind_scale)
		val objectHints = statusHintsFor(everyCommandTable(commandFixtureSession(EditorMode.Object)), defaultKeymap(), SpaceKind.Viewport2D)
		val editHints = statusHintsFor(everyCommandTable(commandFixtureSession(EditorMode.Edit)), defaultKeymap(), SpaceKind.Viewport2D)
		val poseHints = statusHintsFor(everyCommandTable(commandFixtureSession(EditorMode.Pose)), defaultKeymap(), SpaceKind.Viewport2D)

		assertEquals(transforms + Res.string.status_bind_edit_mode + Res.string.status_bind_visibility, objectHints.map { hint -> hint.label })
		assertEquals(transforms + Res.string.status_bind_brush + Res.string.status_select_mode, editHints.map { hint -> hint.label })
		assertEquals(transforms + Res.string.status_bind_insert_key + Res.string.status_bind_edit_mode + Res.string.status_select_mode, poseHints.map { hint -> hint.label })
		assertEquals(2, poseHints.single { hint -> hint.label == Res.string.status_bind_insert_key }.chords.size, "I and K, one entry")
	}

	/** Over a UV editor the brush is suggested while meshes are edited, and not over a lattice, which takes a brush in a viewport alone. */
	@Test
	fun aBrushIsSuggestedOverAUvEditorForMeshesAlone() {
		for ((target, suggestedOver) in listOf(SelectionTarget.Drawable(LATTICE_RIG_ART) to setOf(SpaceKind.Viewport2D, SpaceKind.UvEditor), SelectionTarget.Deformer(LATTICE_RIG_BODY) to setOf(SpaceKind.Viewport2D))) {
			val session = latticeRigSession(listOf(target))
			session.setMode(EditorMode.Edit)
			val commands = everyCommandTable(session)

			for (kind in SpaceKind.entries) {
				val suggested = statusHintsFor(commands, defaultKeymap(), kind).map { hint -> hint.label }
				assertEquals(kind in suggestedOver, Res.string.status_bind_brush in suggested, "$target over $kind")
			}
		}
	}

	/**
	 * Under the default keymap no space, in any mode, has more to suggest than the strip shows.  The
	 * cut drops the trailing suggestions without a trace, so a hint that pushes a list past the limit
	 * fails here by name instead of quietly taking another off the bar.
	 */
	@Test
	fun noSuggestionIsCutUnderTheDefaultKeymap() {
		for (mode in EditorMode.entries) {
			val commands = everyCommandTable(commandFixtureSession(mode))

			for (kind in SpaceKind.entries) {
				val uncut = everyStatusHintFor(commands, defaultKeymap(), kind)
				assertTrue(uncut.size <= STATUS_HINT_LIMIT, "$kind in $mode mode has ${uncut.size} suggestions, and the strip shows $STATUS_HINT_LIMIT")
			}
		}
	}
}