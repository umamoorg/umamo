package org.umamo.ui.workspace.spaces.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.rememberCommandMenu
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.menu_select

/*
 * Context-menu command layouts for the 2D viewport in each mode.
 * Pointer-driven operations (Rip, Vertex Slide, object switch) are omitted because the pointer
 * sits on the menu when invoked.
 */

/** Object mode context menu rows. */
private val OBJECT_ROWS =
	listOf(
		CommandMenuRow.Members(CommandSection.EditClipboard),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("mesh.duplicate"),
		CommandMenuRow.Single("object.delete"),
		CommandMenuRow.Family(CommandFamily.Parent, openerId = "object.parent"),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("object.toggleVisibility"),
		CommandMenuRow.Single("object.hideUnselected"),
		CommandMenuRow.Single("object.unhideAll"),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.Select),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.Snap, openerId = "snap.pie"),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("mesh.generateFromArt"),
		CommandMenuRow.Single("mesh.generateQuad"),
		CommandMenuRow.Family(CommandFamily.DefaultForm),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.Add, openerId = "object.add"),
		CommandMenuRow.Single("bone.addAngleParameter"),
		CommandMenuRow.Family(CommandFamily.BoneNames),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.Weights),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("view.frameSelected"),
	)

// Edit mode's menu entries.
private val EDIT_ROWS =
	listOf(
		CommandMenuRow.Members(CommandSection.EditClipboard),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.MergeTarget, openerId = "mesh.merge"),
		CommandMenuRow.Single("mesh.connect"),
		CommandMenuRow.Single("mesh.duplicate"),
		CommandMenuRow.Single("mesh.extrude"),
		CommandMenuRow.Separator,
		selectSubmenu(listOf(CommandMenuRow.Single("mesh.selectLinked"))),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.Snap, openerId = "snap.pie"),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.VertexGroups, openerId = "vertexGroup.pie"),
		CommandMenuRow.Family(CommandFamily.Weights),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("mesh.generateFromArt"),
		CommandMenuRow.Single("mesh.generateQuad"),
		CommandMenuRow.Single("lattice.subdivide"),
		CommandMenuRow.Family(CommandFamily.DefaultForm),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("view.frameSelected"),
	)

/** Pose mode context menu rows. */
private val POSE_ROWS =
	listOf(
		CommandMenuRow.Members(CommandFamily.KeyformKey),
		CommandMenuRow.Family(CommandFamily.InsertKey, openerId = "keyform.insertPie"),
		CommandMenuRow.Single("keyform.clearPoseEdits"),
		CommandMenuRow.Family(CommandFamily.DefaultForm),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.BoneNames),
		CommandMenuRow.Separator,
		selectSubmenu(emptyList()),
		CommandMenuRow.Separator,
		CommandMenuRow.Family(CommandFamily.Snap, openerId = "snap.pie"),
		CommandMenuRow.Separator,
		CommandMenuRow.Single("view.frameSelected"),
	)

/**
 * A Select submenu for a mode with no object kinds to filter by: Select All and Invert, then [extraRows].
 *
 * @param List<CommandMenuRow> extraRows The mode's own selection rows.
 * @return CommandMenuRow The submenu.
 */
private fun selectSubmenu(extraRows: List<CommandMenuRow>): CommandMenuRow =
	CommandMenuRow.Submenu(
		Res.string.menu_select,
		listOf(CommandMenuRow.Members(CommandSection.SelectEverything)) + extraRows,
	)

/**
 * The rows [mode] offers.
 *
 * @param EditorMode mode The mode.
 * @return List<CommandMenuRow> The rows, top to bottom.
 */
private fun rowsFor(mode: EditorMode): List<CommandMenuRow> =
	when (mode) {
		EditorMode.Object -> OBJECT_ROWS
		EditorMode.Edit -> EDIT_ROWS
		EditorMode.Pose -> POSE_ROWS
	}

/**
 * Returns the viewport context menu builder for the session's active mode, or null without a session.
 *
 * @param EditorSession? session Open document's session, or null.
 * @return Function? Menu builder evaluated on open, or null.
 */
@Composable
internal fun rememberViewportContextMenu(session: EditorSession?): (() -> List<MenuItem>)? {
	if (session == null) {
		return null
	}

	return rememberCommandMenu(rowsFor(session.mode.collectAsState().value))
}