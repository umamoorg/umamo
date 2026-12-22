package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorSession
import org.umamo.edit.parameter.createParameter
import org.umamo.edit.parameter.createParameterGroup
import org.umamo.edit.parameter.deleteParameter
import org.umamo.edit.parameter.deleteParameterGroup
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.commandMenuItem
import org.umamo.ui.action.rememberCommandMenuFor
import org.umamo.ui.action.titleText
import org.umamo.ui.kit.menu.MenuItem

/*
 * The panel's menus, as lists of entries.  Every place that offers an entry - a row's context menu, the
 * panel background's, the header's Add Parameter dropdown - builds it here, so an entry means the same
 * thing wherever it shows.
 *
 * The builders are composable for the sake of their callbacks: a lambda written in composition is kept
 * across recompositions while what it captures is unchanged.  A row's menu holds a command's row, whose
 * grayed state is a live query, so it is handed back as the builder its menu calls as it opens.
 *
 * What a row's menu reads from the command registry is the same for every row but the parameter it runs
 * with, so the panel resolves it once (ParameterRowMenus) and each row only supplies its parameter.
 */

/** The command a parameter menu's Toggle Repeat entry runs, with the parameter as its argument. */
private const val TOGGLE_REPEAT_COMMAND = "parameter.toggleRepeat"

/** A slider row's Control submenu, to be run with the row's parameter. */
private val SINGLE_CONTROL_ROWS = listOf(CommandMenuRow.Family(CommandFamily.ParameterControl))

/** A pad row's Control submenu, to be run with the pair's horizontal member. */
private val PAIR_CONTROL_ROWS = listOf(CommandMenuRow.Family(CommandFamily.PairControl))

/** A slider row's Controller Slot submenu, to be run with the row's parameter. */
private val SINGLE_SLOT_ROWS = listOf(CommandMenuRow.Family(CommandFamily.ControllerSlot))

/** One pad axis's Controller Slot rows, inline, to be run with that axis's parameter. */
private val AXIS_SLOT_ROWS = listOf(CommandMenuRow.Members(CommandFamily.ControllerSlot))

/**
 * What a parameter menu builds its Toggle Repeat rows from: the command and its title, resolved in composition,
 * and the registry and keymap a row dispatches through.
 *
 * @property Command         command  The registered Toggle Repeat command.
 * @property String          title    The command's resolved title.
 * @property CommandRegistry commands The registry a row dispatches through.
 * @property Keymap          keymap   The keymap a row's accelerator is read from.
 */
internal class ToggleRepeatEntry(
	val command: Command,
	val title: String,
	private val commands: CommandRegistry,
	private val keymap: Keymap,
) {
	/**
	 * The command's row run on [parameterId], grayed as the command is for it when this is called.
	 *
	 * @param ParameterId parameterId The parameter the row toggles.
	 * @param String      label       The row's label: the title, or an axis name in a pad's submenu.
	 * @return MenuItem The row.
	 */
	fun rowFor(parameterId: ParameterId, label: String = title): MenuItem = commandMenuItem(command, label, commands, keymap, argument = parameterId)
}

/**
 * The Toggle Repeat entry as this composition resolves it, the same object while it resolves the same.
 *
 * @return ToggleRepeatEntry? The entry, or null while the command is not registered.
 */
@Composable
private fun toggleRepeatEntry(): ToggleRepeatEntry? {
	val commands = LocalCommands.current
	val keymap = LocalKeymap.current
	val command = commands[TOGGLE_REPEAT_COMMAND] ?: return null
	val title = command.titleText() ?: command.id

	return remember(command, title, commands, keymap) { ToggleRepeatEntry(command, title, commands, keymap) }
}

/**
 * What every parameter row's menu reads from the command registry, resolved once for the panel: the Toggle Repeat
 * entry, the Control submenu of a slider's row and of a pad's, and the Controller Slot rows.  A row supplies only the
 * parameter each runs with.
 *
 * Immutable so Compose compares it by value, and every member is the same object while the registry resolves the
 * same, so a row handed this again skips.
 *
 * @property ToggleRepeatEntry? toggleRepeat  The Toggle Repeat entry, or null while the command is not registered.
 * @property Function           singleControl A slider row's Control submenu, run with the parameter the menu opens on.
 * @property Function           pairControl   A pad row's Control submenu, run with the pair's horizontal member.
 * @property Function           singleSlot    A slider row's Controller Slot submenu, run with the parameter the menu
 *   opens on.
 * @property Function           axisSlot      One pad axis's Controller Slot rows, inline, run with that axis.
 * @property String             slotHeading   The Controller Slot family's heading, for a pad's submenu of axes.
 */
@Immutable
internal data class ParameterRowMenus(
	val toggleRepeat: ToggleRepeatEntry?,
	val singleControl: (ParameterId) -> List<MenuItem>,
	val pairControl: (ParameterId) -> List<MenuItem>,
	val singleSlot: (ParameterId) -> List<MenuItem>,
	val axisSlot: (ParameterId) -> List<MenuItem>,
	val slotHeading: String,
)

/**
 * The rows' share of the command registry as this composition resolves it.
 *
 * @return ParameterRowMenus The entry, the submenu builders, and the slot rows.
 */
@Composable
internal fun rememberParameterRowMenus(): ParameterRowMenus {
	val toggleRepeat = toggleRepeatEntry()
	val singleControl = rememberCommandMenuFor(SINGLE_CONTROL_ROWS)
	val pairControl = rememberCommandMenuFor(PAIR_CONTROL_ROWS)
	val singleSlot = rememberCommandMenuFor(SINGLE_SLOT_ROWS)
	val axisSlot = rememberCommandMenuFor(AXIS_SLOT_ROWS)
	val slotHeading = stringResource(CommandFamily.ControllerSlot.heading)

	return remember(toggleRepeat, singleControl, pairControl, singleSlot, axisSlot, slotHeading) {
		ParameterRowMenus(toggleRepeat, singleControl, pairControl, singleSlot, axisSlot, slotHeading)
	}
}

/**
 * Creates a parameter and opens its name for inline rename.
 *
 * @param EditorSession?      session     The editing session, or null with none, which creates nothing.
 * @param ParametersViewState viewState   The panel's view state, which holds the rename target.
 * @param String              defaultName The name the parameter starts with.
 * @param ParameterKind       kind        Whether it is a key-form or a blend-shape parameter.
 */
internal fun createParameterForRename(
	session: EditorSession?,
	viewState: ParametersViewState,
	defaultName: String,
	kind: ParameterKind,
) {
	session?.let { viewState.renamingParameterId = it.createParameter(defaultName, kind) }
}

/**
 * Creates an empty parameter group and opens its name for inline rename.
 *
 * @param EditorSession?      session     The editing session, or null with none, which creates nothing.
 * @param ParametersViewState viewState   The panel's view state, which holds the rename target.
 * @param String              defaultName The name the group starts with.
 */
internal fun createParameterGroupForRename(session: EditorSession?, viewState: ParametersViewState, defaultName: String) {
	session?.let { viewState.renamingGroupId = it.createParameterGroup(defaultName) }
}

/**
 * The entries that create a parameter: Add Key Form Parameter, and Add Blend Shape Parameter where the
 * runtime target has them.
 *
 * The gate lives here so no creation path can bypass it.  Blend-shape parameters are a 4.2 feature;
 * under an older runtime target the entry disappears, while the blend-shape parameters a document
 * already holds keep working and rendering.
 *
 * @param ParameterLabels     labels        The panel's localized chrome.
 * @param RuntimeTarget       runtimeTarget The document's runtime target, which decides what may be created.
 * @param EditorSession?      session       The editing session, or null with none, which disables the entries.
 * @param ParametersViewState viewState     The panel's view state, which holds the rename target.
 * @return List<MenuItem> The entries, in menu order.
 */
@Composable
internal fun createParameterMenuItems(
	labels: ParameterLabels,
	runtimeTarget: RuntimeTarget,
	session: EditorSession?,
	viewState: ParametersViewState,
): List<MenuItem> =
	listOfNotNull(
		MenuItem.Action(
			label = labels.addKeyFormParameter,
			onSelect = { createParameterForRename(session, viewState, labels.defaultParameterName, ParameterKind.NORMAL) },
			enabled = session != null,
		),
		if (!runtimeTarget.supports(RuntimeFeature.BlendShapeParameters)) {
			null
		} else {
			MenuItem.Action(
				label = labels.addBlendShapeParameter,
				onSelect = { createParameterForRename(session, viewState, labels.defaultParameterName, ParameterKind.BLEND_SHAPE) },
				enabled = session != null,
			)
		},
	)

/**
 * The New Group entry.
 *
 * @param ParameterLabels     labels    The panel's localized chrome.
 * @param EditorSession?      session   The editing session, or null with none, which disables the entry.
 * @param ParametersViewState viewState The panel's view state, which holds the rename target.
 * @return MenuItem The entry.
 */
@Composable
internal fun newParameterGroupMenuItem(labels: ParameterLabels, session: EditorSession?, viewState: ParametersViewState): MenuItem =
	MenuItem.Action(
		label = labels.newGroup,
		onSelect = { createParameterGroupForRename(session, viewState, labels.defaultGroupName) },
		enabled = session != null,
	)

/**
 * A group header's context menu: New Group, Rename, and Delete Group.
 *
 * @param ParameterGroupId    groupId   The group the menu acts on.
 * @param ParameterLabels     labels    The panel's localized chrome.
 * @param EditorSession?      session   The editing session, or null with none, which disables the entries.
 * @param ParametersViewState viewState The panel's view state, which holds the rename target.
 * @return List<MenuItem> The entries, in menu order.
 */
@Composable
internal fun parameterGroupMenuItems(
	groupId: ParameterGroupId,
	labels: ParameterLabels,
	session: EditorSession?,
	viewState: ParametersViewState,
): List<MenuItem> =
	listOf(
		newParameterGroupMenuItem(labels, session, viewState),
		MenuItem.Action(
			label = labels.rename,
			onSelect = { viewState.renamingGroupId = groupId },
			enabled = session != null,
		),
		MenuItem.Separator,
		MenuItem.Action(
			label = labels.deleteGroup,
			onSelect = { session?.deleteParameterGroup(groupId) },
			enabled = session != null,
		),
	)

/**
 * A slider row's context menu: Rename, Toggle Repeat, the Control and Controller Slot submenus, and Delete Parameter,
 * then the entries that create.
 *
 * @param Parameter           parameter       The parameter the menu acts on.
 * @param ParameterLabels     labels          The panel's localized chrome.
 * @param EditorSession?      session         The editing session, or null with none, which disables the entries.
 * @param ParametersViewState viewState       The panel's view state, which holds the rename target.
 * @param List<MenuItem>      createMenuItems The entries that create, which every parameter menu ends with.
 * @param ParameterRowMenus   rowMenus        What the menu reads from the command registry, resolved by the panel.
 * @return Function The builder the menu calls as it opens: the entries, in menu order.
 */
@Composable
internal fun parameterSliderMenuItems(
	parameter: Parameter,
	labels: ParameterLabels,
	session: EditorSession?,
	viewState: ParametersViewState,
	createMenuItems: List<MenuItem>,
	rowMenus: ParameterRowMenus,
): () -> List<MenuItem> {
	val parameterId = parameter.id

	return {
		buildList {
			addAll(
				listOfNotNull(
					MenuItem.Action(
						label = labels.rename,
						onSelect = { viewState.renamingParameterId = parameterId },
						enabled = session != null,
					),
					rowMenus.toggleRepeat?.rowFor(parameterId),
				),
			)
			addAll(rowMenus.singleControl(parameterId))
			addAll(rowMenus.singleSlot(parameterId))
			addAll(
				listOf(
					MenuItem.Action(
						label = labels.deleteParameter,
						onSelect = { session?.deleteParameter(parameterId) },
						enabled = session != null,
					),
					MenuItem.Separator,
				),
			)
			addAll(createMenuItems)
		}
	}
}

/**
 * A pad row's context menu.  A pad holds two axes, so Rename, Toggle Repeat, and Delete Parameter each open a
 * submenu that asks which one; the axis names in it are user data, never localized.  The Control submenu between
 * them is the pair's, run with its horizontal member.  Each axis follows a controller slot of its own, so the
 * Controller Slot submenu asks which axis too, and each axis opens the slots as a check list.
 *
 * @param Parameter           horizontal      The pad's X-axis parameter.
 * @param Parameter           vertical        The pad's Y-axis parameter.
 * @param ParameterLabels     labels          The panel's localized chrome.
 * @param EditorSession?      session         The editing session, or null with none, which disables the entries.
 * @param ParametersViewState viewState       The panel's view state, which holds the rename target.
 * @param List<MenuItem>      createMenuItems The entries that create, which every parameter menu ends with.
 * @param ParameterRowMenus   rowMenus        What the menu reads from the command registry, resolved by the panel.
 * @return Function The builder the menu calls as it opens: the entries, in menu order.
 */
@Composable
internal fun parameterPadMenuItems(
	horizontal: Parameter,
	vertical: Parameter,
	labels: ParameterLabels,
	session: EditorSession?,
	viewState: ParametersViewState,
	createMenuItems: List<MenuItem>,
	rowMenus: ParameterRowMenus,
): () -> List<MenuItem> {
	val toggleRepeat = rowMenus.toggleRepeat
	val horizontalId = horizontal.id

	return {
		buildList {
			addAll(
				listOfNotNull(
					MenuItem.Submenu(
						label = labels.rename,
						items =
							listOf(
								MenuItem.Action(
									horizontal.name,
									onSelect = { viewState.renamingParameterId = horizontal.id },
									enabled = session != null,
								),
								MenuItem.Action(
									vertical.name,
									onSelect = { viewState.renamingParameterId = vertical.id },
									enabled = session != null,
								),
							),
						enabled = session != null,
					),
					toggleRepeat?.let { entry ->
						val rows = listOf(horizontal, vertical).map { axis -> entry.rowFor(axis.id, axis.name) }

						MenuItem.Submenu(label = entry.title, items = rows, enabled = rows.any { row -> (row as? MenuItem.Action)?.enabled == true })
					},
				),
			)
			addAll(rowMenus.pairControl(horizontalId))
			addAll(pairSlotMenu(horizontal, vertical, rowMenus))
			addAll(
				listOf(
					MenuItem.Submenu(
						label = labels.deleteParameter,
						items =
							listOf(
								MenuItem.Action(
									horizontal.name,
									onSelect = { session?.deleteParameter(horizontal.id) },
									enabled = session != null,
								),
								MenuItem.Action(
									vertical.name,
									onSelect = { session?.deleteParameter(vertical.id) },
									enabled = session != null,
								),
							),
						enabled = session != null,
					),
					MenuItem.Separator,
				),
			)
			addAll(createMenuItems)
		}
	}
}

/**
 * A pad's Controller Slot submenu: one submenu per axis, under the axis's name, holding that axis's slot check list.
 *
 * @param Parameter         horizontal The pad's X-axis parameter.
 * @param Parameter         vertical   The pad's Y-axis parameter.
 * @param ParameterRowMenus rowMenus   What the menu reads from the command registry, resolved by the panel.
 * @return List<MenuItem> The submenu, or nothing while the slot commands are not registered.
 */
private fun pairSlotMenu(horizontal: Parameter, vertical: Parameter, rowMenus: ParameterRowMenus): List<MenuItem> {
	val axes =
		listOf(horizontal, vertical).mapNotNull { axis ->
			val rows = rowMenus.axisSlot(axis.id)

			rows.takeIf { slotRows -> slotRows.isNotEmpty() }?.let { slotRows ->
				MenuItem.Submenu(label = axis.name, items = slotRows, enabled = slotRows.any { row -> (row as? MenuItem.Action)?.enabled == true })
			}
		}

	if (axes.isEmpty()) {
		return emptyList()
	}

	return listOf(MenuItem.Submenu(label = rowMenus.slotHeading, items = axes, enabled = axes.any { axis -> axis.enabled }))
}