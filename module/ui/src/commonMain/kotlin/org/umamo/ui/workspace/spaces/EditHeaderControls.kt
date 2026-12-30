package org.umamo.ui.workspace.spaces

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.MAX_PROPORTIONAL_RADIUS_WORLD
import org.umamo.edit.MIN_PROPORTIONAL_RADIUS_WORLD
import org.umamo.edit.MeshSelection
import org.umamo.edit.selectsObjects
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.ObserveForCommands
import org.umamo.ui.action.rowLabelText
import org.umamo.ui.action.titleText
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.StackAxis
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.button.ButtonGroup
import org.umamo.ui.kit.button.ButtonGroupItem
import org.umamo.ui.kit.chip.ChipToggle
import org.umamo.ui.kit.chip.DropdownChip
import org.umamo.ui.kit.chip.FilterSectionLabel
import org.umamo.ui.kit.chip.PopupChip
import org.umamo.ui.kit.field.Checkbox
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.kit.field.formatDecimals
import org.umamo.ui.kit.menu.Menu
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.workspace.commands.ProportionalConnectedRequest

/* Shared Edit- and Pose-mode header controls for the 2D viewport and UV editor.  Controls dispatch
 * through the command registry except the proportional size field, which each header routes to its
 * surface's radius.  Command groups are read from the registry so headers, pies, and menus stay aligned. */

/** Opacity of the proportional panel while the tool is off. */
private const val PROPORTIONAL_PANEL_INACTIVE_ALPHA = 0.5f

/** Horizontal inset of rows inside header dropdown panels. */
private val HEADER_PANEL_ROW_INSET = 8.dp

/** Vertical gap between groups inside the proportional panel. */
private val PROPORTIONAL_PANEL_GROUP_GAP = 6.dp

/** Decimal places shown and committed by the Proportional Size field. */
private const val PROPORTIONAL_SIZE_DECIMALS = 2

/**
 * Whether a header shows the controls that act on a mesh's or a lattice's elements (the select-mode buttons,
 * proportional editing): wherever those are what the session selects, so they leave the header while bones are posed
 * whole and while bones are edited, each of which is two points no halo reaches.
 *
 * @param EditorMode    mode          The editor mode.
 * @param MeshSelection meshSelection The session's element selection.
 * @return Boolean True where a mesh's or a lattice's elements are what is selected.
 */
internal fun showsElementControls(mode: EditorMode, meshSelection: MeshSelection): Boolean = !mode.selectsObjects(meshSelection) && !meshSelection.editsBones

/**
 * The vertex / edge / face select-mode buttons: the select-mode family as a radio ButtonGroup whose lit segment
 * is the selection's current mode, shown only where [shownIn] accepts.
 *
 * @param Function shownIn Whether a mode and element selection show the buttons: wherever elements are what is
 *                         selected by default ([showsElementControls]); a surface that edits in fewer modes passes its own.
 */
@Composable
internal fun MeshSelectModeButtons(shownIn: (EditorMode, MeshSelection) -> Boolean = ::showsElementControls) {
	val commands = LocalCommands.current
	val session = LocalEditorSession.current ?: return
	val editorMode by session.mode.collectAsState()
	val meshSelection by session.meshSelection.collectAsState()

	if (!shownIn(editorMode, meshSelection)) {
		return
	}

	// Keyed on the select mode for its changes alone: each rebuilds the segments, whose commands say which is lit.
	ButtonGroup(items = key(meshSelection.selectMode) { familyButtons(CommandFamily.SelectMode, commands, labeled = false) })
}

/**
 * Transform pivot selector chip backed by [CommandFamily.PivotMode].
 */
@Composable
internal fun PivotModeDropdown() {
	val commands = LocalCommands.current
	val session = LocalEditorSession.current
	val enabled = session != null
	val pivotMode = session?.pivotMode?.collectAsState()?.value
	val title = stringResource(Res.string.header_transform_pivot_point)
	// Keyed on the pivot for its changes alone: each rebuilds the options, whose commands say which is current.  Only
	// the options are keyed, so a pick leaves the open panel in place.
	val pivots = key(pivotMode) { familyButtons(CommandFamily.PivotMode, commands, labeled = true) }
	PopupChip(
		contentDescription = title,
		icon = pivots.firstOrNull { pivot -> pivot.selected }?.icon,
		enabled = enabled,
	) {
		FilterSectionLabel(title)
		ButtonGroup(
			items = pivots,
			modifier = Modifier.fillMaxWidth().padding(horizontal = HEADER_PANEL_ROW_INSET),
			axis = StackAxis.Vertical,
		)
	}
}

/** Selects whether a header mounts the 2D viewport's world snaps or the UV editor's texture-space snaps. */
internal enum class SnapMenuKind {
	Viewport2D,
	UvEditor,
}

/**
 * Snap menu dropdown backed by the surface's cursor and selection snap command sections.
 *
 * @param SnapMenuKind kind Which surface's snaps the menu offers.
 */
@Composable
internal fun SnapDropdown(kind: SnapMenuKind) {
	val commands = LocalCommands.current
	val session = LocalEditorSession.current
	var expanded by remember { mutableStateOf(false) }
	val (cursorSnaps, selectionSnaps) =
		when (kind) {
			SnapMenuKind.Viewport2D -> CommandSection.SnapCursor to CommandSection.SnapSelection
			SnapMenuKind.UvEditor -> CommandSection.UvSnapCursor to CommandSection.UvSnapSelection
		}
	val cursorItems = commands.inGroup(cursorSnaps).map { snap -> snapMenuItem(snap) { commands.invoke(snap.id) } }
	val selectionItems = commands.inGroup(selectionSnaps).map { snap -> snapMenuItem(snap) { commands.invoke(snap.id) } }
	DropdownChip(
		expanded = expanded,
		onExpandRequest = { expanded = true },
		contentDescription = stringResource(Res.string.cmd_snap_pie),
		icon = LocalUmamoIcons.snap,
		enabled = session != null,
	) {
		Menu(
			items = cursorItems + MenuItem.Separator + selectionItems,
			onDismissRequest = { expanded = false },
			positionProvider = BelowAnchorPositionProvider,
		)
	}
}

/**
 * Builds a menu entry for a snap command with its label and glyph, running [onSelect] when picked.
 *
 * @param Command  snap     The snap command.
 * @param Function onSelect Dispatches the command.
 * @return MenuItem.Action The entry.
 */
@Composable
private fun snapMenuItem(snap: Command, onSelect: () -> Unit): MenuItem.Action =
	MenuItem.Action(label = snap.rowLabelText() ?: snap.id, onSelect = onSelect, icon = snap.icon)

/**
 * The Proportional Size row of the proportional panel: the radius a surface's proportional editing reaches,
 * in that surface's own pixels, and where an edit of it goes.  Each header supplies its own, because the two
 * surfaces keep different radii: the 2D viewport's is the session's world radius, a UV editor's is the
 * shown texture's own radius in texels.
 *
 * @property Float                           value         The radius the field shows.
 * @property Function                        onValueChange Takes an edited radius.
 * @property ClosedFloatingPointRange<Float> range         The radii the field accepts.
 */
@Immutable
internal class ProportionalSizeField(
	val value: Float,
	val onValueChange: (Float) -> Unit,
	val range: ClosedFloatingPointRange<Float>,
)

/**
 * Builds the 2D viewport's Proportional Size row over the session's world radius, live while proportional editing is
 * on and remembered while it is off, edited straight through the session (a value with no command to carry
 * it, like the operation strip's write-back).
 *
 * @return ProportionalSizeField? The row, or null with no document open.
 */
@Composable
internal fun sessionProportionalSizeField(): ProportionalSizeField? {
	val session = LocalEditorSession.current ?: return null
	val settings by session.proportionalSettings.collectAsState()

	return ProportionalSizeField(
		value = settings.radiusWorld,
		onValueChange = session::setProportionalRadius,
		range = MIN_PROPORTIONAL_RADIUS_WORLD..MAX_PROPORTIONAL_RADIUS_WORLD,
	)
}

/**
 * Proportional-editing toggle and settings panel as one [PopupChip].  The panel stays editable while the
 * tool is off so settings take effect on the next toggle.
 *
 * @param ProportionalSizeField? size    The surface's Proportional Size row, or null to leave the row out.
 * @param Function               shownIn Whether a mode and element selection show the control.
 */
@Composable
internal fun ProportionalEditControls(
	size: ProportionalSizeField?,
	shownIn: (EditorMode, MeshSelection) -> Boolean = ::showsElementControls,
) {
	val commands = LocalCommands.current
	val colors = LocalUmamoColors.current
	val session = LocalEditorSession.current ?: return
	val editorMode by session.mode.collectAsState()
	val proportionalEdit by session.proportionalEdit.collectAsState()
	val settings by session.proportionalSettings.collectAsState()
	val meshSelection by session.meshSelection.collectAsState()

	if (!shownIn(editorMode, meshSelection)) {
		return
	}

	// The tool's own command says whether it is on: the same answer its key and the palette act on.
	ObserveForCommands(proportionalEdit)
	val toggle = commands["mesh.proportional.toggle"]
	val enabled = toggle?.isOn() == true
	val stateIcon =
		when {
			enabled && settings.connectedOnly -> LocalUmamoIcons.proportionalConnected
			enabled -> LocalUmamoIcons.proportionalOn
			else -> LocalUmamoIcons.proportionalOff
		}
	// Keyed on the falloff for its changes alone: each rebuilds the curves, whose commands say which is current.
	val curves = key(settings.falloff) { familyButtons(CommandFamily.ProportionalFalloff, commands, labeled = true) }
	PopupChip(
		contentDescription = stringResource(Res.string.header_proportional_falloff),
		icon = stateIcon,
		iconToggle =
			toggle?.let { command ->
				ChipToggle(
					active = enabled,
					onToggle = { commands.invoke(command.id) },
					contentDescription = command.titleText() ?: command.id,
				)
			},
		valueIcon = curves.firstOrNull { curve -> curve.selected }?.icon,
		valueIconTint = if (enabled) null else colors.textMuted,
	) {
		// Dim the panel while off, keeping controls editable.
		Column(modifier = Modifier.alpha(if (enabled) 1f else PROPORTIONAL_PANEL_INACTIVE_ALPHA)) {
			Tooltip(
				text = stringResource(Res.string.transform_options_connected_description),
				modifier = Modifier.padding(horizontal = HEADER_PANEL_ROW_INSET, vertical = 2.dp),
			) {
				Checkbox(
					checked = settings.connectedOnly,
					onCheckedChange = { checked -> commands.invoke("mesh.proportional.connectedToggle", ProportionalConnectedRequest(checked)) },
					label = stringResource(Res.string.transform_options_connected),
				)
			}
			Spacer(modifier = Modifier.height(PROPORTIONAL_PANEL_GROUP_GAP))
			// Expanded falloff curve selector with the active curve highlighted.
			ButtonGroup(
				items = curves,
				modifier = Modifier.fillMaxWidth().padding(horizontal = HEADER_PANEL_ROW_INSET),
				axis = StackAxis.Vertical,
			)

			if (size != null) {
				Spacer(modifier = Modifier.height(PROPORTIONAL_PANEL_GROUP_GAP))
				ProportionalSizeRow(size)
			}
		}
	}
}

/**
 * A property field row over the proportional radius, in pixels.  A commit of the radius the
 * field already shows is no edit: the field commits on focus loss as well as on Enter, so closing the panel
 * hands back what it showed, rounded to its places, and that must not nudge a radius the wheel left between
 * them.
 *
 * @param ProportionalSizeField size The row's value, sink, and range.
 */
@Composable
private fun ProportionalSizeRow(size: ProportionalSizeField) {
	PropertyFieldRow(
		label = stringResource(Res.string.transform_options_proportional_size),
		description = stringResource(Res.string.transform_options_proportional_size_description),
		modifier = Modifier.padding(horizontal = HEADER_PANEL_ROW_INSET, vertical = 2.dp),
	) {
		NumberField(
			value = size.value,
			onValueChange = { radius ->
				if (formatDecimals(radius, PROPORTIONAL_SIZE_DECIMALS) != formatDecimals(size.value, PROPORTIONAL_SIZE_DECIMALS)) {
					size.onValueChange(radius)
				}
			},
			range = size.range,
			decimals = PROPORTIONAL_SIZE_DECIMALS,
			unitSuffix = stringResource(Res.string.unit_pixels),
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/**
 * A command family as button-group segments, in the family's order: each wears its command's glyph, is lit while its
 * command is the one in effect, and dispatches it when picked.  A segment is its glyph, so a member with none drawn
 * has no segment.
 *
 * @param CommandFamily   family   The family the segments stand for.
 * @param CommandRegistry commands The registry the family is listed from and its segments dispatch through.
 * @param Boolean         labeled  Whether a segment shows its member's label beside the glyph, as an option list does.
 * @return List<ButtonGroupItem> The segments.
 */
@Composable
private fun familyButtons(
	family: CommandFamily,
	commands: CommandRegistry,
	labeled: Boolean,
): List<ButtonGroupItem> =
	commands.inGroup(family).mapNotNull { member ->
		member.icon?.let { icon ->
			val label = member.rowLabelText() ?: member.id

			ButtonGroupItem(
				icon = icon,
				selected = member.isOn(),
				onClick = { commands.invoke(member.id) },
				contentDescription = label,
				label = label.takeIf { labeled },
			)
		}
	}