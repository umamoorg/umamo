package org.umamo.ui.workspace.shell

import org.umamo.edit.EditorSession
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.kit.menu.MenuBarController
import org.umamo.ui.kit.menu.PieMenuNumbering
import org.umamo.ui.kit.textentry.InlineEditController
import org.umamo.ui.kit.textentry.KeyCaptureController
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.SplitterDragCancelController
import org.umamo.ui.workspace.rowdrag.RowDragCancelController
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews

/**
 * Aggregated state consulted by the shell's modal key ladder.
 * Fields default to inert instances so tests only configure the modal under test.
 *
 * @property ShellOverlayState            overlays             Modal chrome flags (confirm, alerts, palette, preferences, Help).
 * @property MenuBarController            menuBarController    Menu-bar seam; an open menu claims Escape.
 * @property InlineEditController         inlineEditController Inline-editor seam; an open field claims the keyboard.
 * @property KeyCaptureController         keyCapture           Key-capture seam; binding a chord owns all keys.
 * @property EditorSession?               editorSession        Open document's session, or null.
 * @property SelectionHandle?             selection            Object-selection handle, or null.
 * @property AreaDragController           dragController       Area corner-drag state.
 * @property SplitterDragCancelController splitterDragCancel   Divider-drag cancel seam.
 * @property RowDragCancelController      rowDragCancel        Row-drag cancel seam.
 * @property ScrubCancelController        scrubCancel          Number-field scrub cancel seam.
 * @property RelationPickController       relationPick         Relation-pick eyedropper seam.
 * @property KeyformSheetViews            keyformSheets        Open keyform sheets registry.
 * @property CommandRegistry              commandRegistry      Registry for pie picks and keymap fallthrough.
 * @property Keymap                       keymap               Active keymap for fallthrough dispatch.
 * @property PieMenuNumbering             pieMenuNumbering     Which digit picks each choice of the open pie.
 */
internal class ShellModalState(
	val overlays: ShellOverlayState = ShellOverlayState(),
	val menuBarController: MenuBarController = MenuBarController(),
	val inlineEditController: InlineEditController = InlineEditController(),
	val keyCapture: KeyCaptureController = KeyCaptureController(),
	val editorSession: EditorSession? = null,
	val selection: SelectionHandle? = null,
	val dragController: AreaDragController = AreaDragController(),
	val splitterDragCancel: SplitterDragCancelController = SplitterDragCancelController(),
	val rowDragCancel: RowDragCancelController = RowDragCancelController(),
	val scrubCancel: ScrubCancelController = ScrubCancelController(),
	val relationPick: RelationPickController = RelationPickController(),
	val keyformSheets: KeyformSheetViews = KeyformSheetViews(),
	val commandRegistry: CommandRegistry = CommandRegistry(),
	val keymap: Keymap = Keymap(emptyMap()),
	val pieMenuNumbering: PieMenuNumbering = PieMenuNumbering.Sequential,
)