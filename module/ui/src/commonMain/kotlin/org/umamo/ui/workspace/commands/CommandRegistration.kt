package org.umamo.ui.workspace.commands

import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.SelectableKind
import org.umamo.edit.Selection
import org.umamo.edit.TopologyEdit
import org.umamo.edit.editsElements
import org.umamo.edit.editsKeys
import org.umamo.edit.editsUvs
import org.umamo.edit.selectsObjects
import org.umamo.edit.selectsObjectsOf
import org.umamo.edit.takesBrush
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandTable
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind

/*
 * Shared registration helpers and availability tiers for command tables in this package.
 * The shell registers each table through registerAll inside a DisposableEffect keyed on the
 * state its handlers capture.
 */

/**
 * Assigns [table] to each command in [commands], preserving order.
 *
 * @param CommandTable table    Target command table.
 * @param Command      commands Commands in registration order.
 * @return List<Command> The tagged commands.
 */
internal fun commandTable(table: CommandTable, vararg commands: Command): List<Command> = commands.map { command -> command.copy(table = table) }

/**
 * Registers [commands] and returns a cleanup callback that unregisters the exact same ids.
 *
 * @param List<Command> commands Commands to register.
 * @return Function Cleanup unregistering those commands.
 * @warning Registration is insertion-ordered and re-registering moves a group to the tail.
 *          Both the blank-query command palette and the status bar's truncated hint list follow that order.
 */
internal fun CommandRegistry.registerAll(commands: List<Command>): () -> Unit {
	commands.forEach { command -> register(command) }

	return { commands.forEach { command -> unregister(command.id) } }
}

/**
 * Returns true when a modal transform, viewport gesture, or number-field scrub is active.
 *
 * @param EditorSession?        session     Open document's session, or null.
 * @param ScrubCancelController scrubCancel Holds the active scrub's cancel callback.
 * @return Boolean True while a gesture is running.
 */
internal fun gestureRuns(session: EditorSession?, scrubCancel: ScrubCancelController): Boolean =
	scrubCancel.cancel != null || session?.activeOperator != null || session?.viewportGestureActive?.value == true

/**
 * Returns the [Selection] carried by [argument] (for Outliner context menus), or the session's selection.
 *
 * @param Any?          argument Command invocation argument.
 * @param EditorSession session  Open document's session.
 * @return Selection Target selection.
 */
internal fun selectionFor(argument: Any?, session: EditorSession): Selection = argument as? Selection ?: session.selection.value

/**
 * Whether a tool armed or running in [areaId] is the one to show as active for [argument]: a toolbar button's own surface
 * matches its area alone, and anything else matches every area.
 *
 * @param Any?   argument Command invocation argument.
 * @param String areaId   The area the tool is armed or running in.
 * @return Boolean True when the tool counts as active.
 */
internal fun isActiveFor(argument: Any?, areaId: String): Boolean = argument !is HoveredSurface || argument.areaId == areaId

/**
 * Shared availability tiers for document-scoped command groups.
 *
 * Each lambda reads live session state when queried.
 *
 * @property EditorSession? session Open document's session, or null when no document is open.
 */
internal class SessionAvailability(private val session: EditorSession?) {
	/** Applies whenever a document is open. */
	val hasDocument = CommandAvailability { session != null }

	/** Applies to a toolbar button wherever the transforms and the select tools work: everywhere but a UV editor in a mode that edits no UVs. */
	val toolsWorkThere = CommandArgumentAvailability { argument -> !isUvEditor(argument) || session?.mode?.value?.editsUvs == true }

	/** Applies while the pose can move (outside Edit mode). */
	val poseUnpinned = CommandAvailability { session != null && !session.posePinned }

	/** Applies only in Edit mode. */
	val inEditMode = CommandAvailability { session?.mode?.value == EditorMode.Edit }

	/** Applies in Edit and Pose modes, including whole-bone posing. */
	val inElementMode = CommandAvailability { session?.mode?.value?.editsElements == true }

	/** Applies in Edit mode and lattice Pose mode, where elements are selected. */
	val editingElements = CommandAvailability { session?.let { live -> live.mode.value.editsElements && !live.selectsObjects } == true }

	/** Applies when editing mesh or lattice elements (excluding bones). */
	val editingMeshesOrLattices = CommandAvailability { session?.let { live -> live.mode.value.editsElements && !live.selectsObjects && !live.meshSelection.value.editsBones } == true }

	/** Applies when the current mode and selection accept a brush ([takesBrush]), if only in a viewport. */
	val takesBrush = CommandAvailability { session?.let { live -> live.mode.value.takesBrush(live.meshSelection.value) } == true }

	/** Applies when the current mode and selection accept a brush in a UV editor as well. */
	val takesUvBrush = CommandAvailability { session?.let { live -> live.mode.value.takesBrush(live.meshSelection.value, editsUvs = true) } == true }

	/** Applies to a toolbar button wherever brushes work: everywhere but a UV editor over a selection with no UVs to brush. */
	val brushesWorkThere = CommandArgumentAvailability { argument -> !isUvEditor(argument) || takesUvBrush.isAvailable() }

	/** Applies while a brush is armed in any viewport or UV editor. */
	val brushArmed = CommandAvailability { session?.armedBrush?.value != null }

	/** Applies in Edit mode over meshes, whose vertices have UVs. */
	val editingMeshes = CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Edit && live.meshSelection.value.editsMeshes } == true }

	/** Cached availability tier per [TopologyEdit]. */
	private val editTiers: Map<TopologyEdit, CommandAvailability> =
		TopologyEdit.entries.associateWith { edit ->
			CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Edit && live.meshSelection.value.allows(edit) } == true }
		}

	/**
	 * Applies in Edit mode when the current selection supports [edit] ([MeshSelection.allows]).
	 *
	 * @param TopologyEdit edit The topology edit to gate.
	 * @return CommandAvailability The tier for [edit].
	 */
	fun editAllows(edit: TopologyEdit): CommandAvailability = editTiers.getValue(edit)

	/** Applies only in Object mode. */
	val inObjectMode = CommandAvailability { session?.mode?.value == EditorMode.Object }

	/** Applies in Object mode, and in Edit and Pose modes over mesh or lattice elements: wherever a mesh or a warp shows a form of its own. */
	val showingForms = CommandAvailability { inObjectMode.isAvailable() || editingMeshesOrLattices.isAvailable() }

	/**
	 * Applies when the session selects whole objects of [kind] ([EditorMode.selectsObjectsOf]).
	 *
	 * @param SelectableKind kind Object kind to gate.
	 * @return CommandAvailability The tier for [kind].
	 */
	fun selectsObjectsOf(kind: SelectableKind): CommandAvailability =
		CommandAvailability { session != null && session.mode.value.selectsObjectsOf(kind, session.meshSelection.value) }

	/** Applies outside Edit mode, where keys can be inserted, removed, or moved. */
	val canEditKeys = CommandAvailability { session?.mode?.value?.editsKeys == true }

	/** Applies only in Pose mode. */
	val inPoseMode = CommandAvailability { session?.mode?.value == EditorMode.Pose }

	/** Applies in Pose mode while posing a lattice. */
	val posingLattices = CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Pose && !live.selectsObjects } == true }

	/** Applies in Pose mode while posing whole bones. */
	val posingBones = CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Pose && live.selectsObjects } == true }

	/** Applies while a radius-based tool (Circle select or a brush) is active. */
	val roundToolUp = CommandAvailability { session?.let { live -> live.activeSelectTool.value is ActiveSelectTool.Circle || live.armedBrush.value != null } == true }

	/**
	 * Applies when the atlas has packable tiles and stored UVs address atlas pages.
	 * MOC3-origin documents have no tiles and are excluded.
	 */
	val canRepackAtlas =
		CommandAvailability {
			val atlas = session?.model?.value?.atlas
			atlas != null && atlas.tiles.isNotEmpty() && atlas.storedUvsAddressPages
		}

	/** Applies outside Pose mode when the document has source art tiles to mesh from. */
	val canGenerateMeshFromArt =
		CommandAvailability {
			session != null &&
				session.model.value.atlas.tiles.isNotEmpty() &&
				when (session.mode.value) {
					EditorMode.Object -> true
					EditorMode.Edit -> session.meshSelection.value.editsMeshes
					EditorMode.Pose -> false
				}
		}

	/** Applies while an operation can still be adjusted via the operation strip. */
	val hasAdjustableOperation = CommandAvailability { session?.adjustableOperation?.value != null }

	/** Applies when undo history is non-empty or a modal transform can be cancelled. */
	val canUndo = CommandAvailability { session?.let { live -> live.canUndo.value || live.activeOperator != null } == true }

	/** Applies when redo history is non-empty. */
	val canRedo = CommandAvailability { session?.canRedo?.value == true }

	/**
	 * Whether [argument] is the surface of a UV editor's toolbar button.
	 *
	 * @param Any? argument Command invocation argument.
	 * @return Boolean True for a UV editor's surface.
	 */
	private fun isUvEditor(argument: Any?): Boolean = (argument as? HoveredSurface)?.kind == SpaceKind.UvEditor
}