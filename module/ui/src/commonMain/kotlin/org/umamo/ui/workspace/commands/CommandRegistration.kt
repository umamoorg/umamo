package org.umamo.ui.workspace.commands

import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.SelectableKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TopologyEdit
import org.umamo.edit.editsElements
import org.umamo.edit.editsKeys
import org.umamo.edit.selectsObjects
import org.umamo.edit.selectsObjectsOf
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandTable
import org.umamo.ui.kit.field.ScrubCancelController

/*
 * The machinery every command table in this package shares: how a group gets registered, and the
 * availability tiers the document-scoped groups all query.
 *
 * A table is a plain List<Command> built by a function that closes over the state its handlers need,
 * through commandTable, which names the table its commands belong to.  The shell registers each through
 * registerAll inside a DisposableEffect keyed on exactly that state, so a document swap or a renderer
 * change re-registers the groups whose handlers went stale and leaves the rest alone.
 */

/**
 * Builds a command table: [commands] in the order given, each placed in [table].
 *
 * The table is the one thing a command cannot say of itself, since a Command is built before it is handed here.
 * The family or section a command is shown in is its own to name and is left as it is: a family draws its members
 * from whichever tables hold them.
 *
 * @param CommandTable table    The table the calling function builds.
 * @param Command      commands The table's commands, in registration order.
 * @return List<Command> The commands, each within [table].
 */
internal fun commandTable(table: CommandTable, vararg commands: Command): List<Command> = commands.map { command -> command.copy(table = table) }

/**
 * Registers every command in [commands] and returns the matching cleanup, so a DisposableEffect's
 * onDispose can never fall out of sync with what was registered.
 *
 * The hand-mirrored unregister list this replaced rotted the moment a command was added to one list and
 * not the other, which fails silently: the command simply outlives its handler's state.
 *
 * @param List<Command> commands The commands to register.
 * @return Function The cleanup unregistering exactly those commands.
 * @warning Registration is insertion-ordered and re-registering MOVES a group to the tail.  Two things
 *   read that order verbatim: the command palette, for a blank query, and the status bar, which lists
 *   each tier's hints in it and cuts the list at STATUS_HINT_LIMIT - so the order also decides WHICH
 *   hint falls off.  Harmless today because no group's effect key flips while a document stays open;
 *   adding an independently-flipping key to one of those effects would make the palette reorder itself,
 *   and the status bar swap its last suggestion, at runtime.
 */
internal fun CommandRegistry.registerAll(commands: List<Command>): () -> Unit {
	commands.forEach { command -> register(command) }

	return { commands.forEach { command -> unregister(command.id) } }
}

/**
 * Whether a gesture over the document is running: A modal transform, a select drag, or a number field's scrub.  Until it
 * ends, the document is not what is shown.
 *
 * @param EditorSession?        session     The open document's session, or null.
 * @param ScrubCancelController scrubCancel Holds the cancel of a scrub while one runs.
 * @return Boolean True while one runs.
 */
internal fun gestureRuns(session: EditorSession?, scrubCancel: ScrubCancelController): Boolean =
	scrubCancel.cancel != null || session?.activeOperator != null || session?.viewportGestureActive?.value == true

/**
 * What a command on objects acts on: the one object it is run with, which is how a menu opened on a row runs it, or the
 * selection.
 *
 * @param Any?          argument What the command was run with.
 * @param EditorSession session  The open document's session.
 * @return Selection The object alone, or the session's selection when [argument] names none.
 */
internal fun selectionFor(argument: Any?, session: EditorSession): Selection =
	(argument as? SelectionTarget)?.let { target -> Selection(setOf(target), target) } ?: session.selection.value

/**
 * The availability tiers the document-scoped command groups share.
 *
 * One instance per registration pass, so the session groups hold the same [CommandAvailability] objects
 * rather than copies apiece.  Each lambda reads live session state at query time, so the palette's filter
 * and the keymap's dispatch guard always see the current context - the tiers are computed fresh per query,
 * never sampled at registration.
 *
 * @property EditorSession? session The open document's session, or null when none is open.
 */
internal class SessionAvailability(private val session: EditorSession?) {
	/** Applies whenever a document is open - the tier most session commands sit in. */
	val hasDocument = CommandAvailability { session != null }

	/** Applies while the pose can be moved, which is outside Edit mode: That shows the rig at rest and pins the pose. */
	val poseUnpinned = CommandAvailability { session != null && !session.posePinned }

	/** Applies only in Edit mode, where the rest geometry - topology, UVs - is the domain. */
	val inEditMode = CommandAvailability { session?.mode?.value == EditorMode.Edit }

	/**
	 * Applies in the modes that edit elements (Edit and Pose), whatever the session holds there: what switches the
	 * item being edited reads, since it acts while whole bones are posed too.
	 */
	val inElementMode = CommandAvailability { session?.mode?.value?.editsElements == true }

	/**
	 * Applies while elements are what is selected: Edit mode, and Pose mode over a lattice, where the session's
	 * vertices or lattice points are the domain.  Not while whole bones are posed, which holds no elements.
	 */
	val editingElements = CommandAvailability { session?.let { live -> live.mode.value.editsElements && !live.selectsObjects } == true }

	/**
	 * Applies while the selected elements are a mesh's or a lattice's: the ones that come as points, lines, and
	 * faces, and that a proportional halo can reach.  Not over bones, which are two points each.
	 */
	val editingMeshesOrLattices = CommandAvailability { session?.let { live -> live.mode.value.editsElements && !live.selectsObjects && !live.meshSelection.value.editsBones } == true }

	/** One tier for each edit that only some kinds of Edit session allow, so every command of an edit shares its own. */
	private val editTiers: Map<TopologyEdit, CommandAvailability> =
		TopologyEdit.entries.associateWith { edit ->
			CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Edit && live.meshSelection.value.allows(edit) } == true }
		}

	/**
	 * Applies in an Edit session whose elements allow [edit] ([MeshSelection.allows]): a mesh's, a lattice's, or a
	 * bone's.  A command of an edit the session does not allow is grayed there, and its chord does nothing.
	 *
	 * @param TopologyEdit edit The edit the command makes.
	 * @return CommandAvailability The tier for that edit.
	 */
	fun editAllows(edit: TopologyEdit): CommandAvailability = editTiers.getValue(edit)

	/** Applies only in Object mode, where whole objects - and the art placements under drawables - are the domain. */
	val inObjectMode = CommandAvailability { session?.mode?.value == EditorMode.Object }

	/**
	 * Applies wherever the session selects whole objects of [kind] ([EditorMode.selectsObjectsOf]): every kind in Object
	 * mode, and bones in Pose mode while bones are posed.  The tier of the by-kind selection commands.
	 *
	 * @param SelectableKind kind The kind of object.
	 * @return CommandAvailability The tier for that kind.
	 */
	fun selectsObjectsOf(kind: SelectableKind): CommandAvailability =
		CommandAvailability { session != null && session.mode.value.selectsObjectsOf(kind, session.meshSelection.value) }

	/** Applies outside Edit mode, which edits the rest state alone: every command that inserts, removes, or moves a key. */
	val canEditKeys = CommandAvailability { session?.mode?.value?.editsKeys == true }

	/** Applies only in Pose mode, where the posed deformers are what a key writes on. */
	val inPoseMode = CommandAvailability { session?.mode?.value == EditorMode.Pose }

	/** Applies in Pose mode while a lattice is posed: its points are the domain. */
	val posingLattices = CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Pose && !live.selectsObjects } == true }

	/** Applies in Pose mode while whole bones are posed. */
	val posingBones = CommandAvailability { session?.let { live -> live.mode.value == EditorMode.Pose && live.selectsObjects } == true }

	/** Applies only while a Circle-select brush is live, since the radius steps have nothing to resize otherwise. */
	val circleToolLive = CommandAvailability { session?.activeSelectTool?.value is ActiveSelectTool.Circle }

	/**
	 * Applies when the document's atlas is repackable: it has tiles to pack, and its stored
	 * coordinates address the pages (a fully layer-addressed document has no page mapping to
	 * re-derive, and flipping one to page addressing is a bigger change than a repack).  A MOC3-origin
	 * document has no tiles at all, so this also keeps the command off the packed endpoint.
	 */
	val canRepackAtlas =
		CommandAvailability {
			val atlas = session?.model?.value?.atlas
			atlas != null && atlas.tiles.isNotEmpty() && atlas.storedUvsAddressPages
		}

	/**
	 * Applies when the document has art tiles to mesh from, outside Pose mode.  A MOC3-origin document has none
	 * (its drawables sample packed pages, where cutting one drawable's art out would pick up its neighbours'),
	 * so the command stays off there.  A generated mesh is a rest edit of drawables, which Pose mode - acting
	 * on deformers at a pose - never makes.
	 */
	val canGenerateMeshFromArt =
		CommandAvailability {
			session != null && session.mode.value != EditorMode.Pose && session.model.value.atlas.tiles.isNotEmpty()
		}

	/** Applies while an operation may still be adjusted - the strip's F9 has something to open. */
	val hasAdjustableOperation = CommandAvailability { session?.adjustableOperation?.value != null }

	/** Applies while the undo stack has a step to take back, and while a modal transform runs, which Undo cancels. */
	val canUndo = CommandAvailability { session?.let { live -> live.canUndo.value || live.activeOperator != null } == true }

	/** Applies while the undo stack has a step to take again. */
	val canRedo = CommandAvailability { session?.canRedo?.value == true }
}