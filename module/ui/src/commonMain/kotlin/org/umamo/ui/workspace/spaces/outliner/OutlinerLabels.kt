package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.resources.*

/**
 * Localized chrome strings for the outliner.  Document names (parts, drawables, and deformers) are
 * user data and are not included here.
 *
 * @param String root            The synthetic puppet root row.
 * @param String deformers       The synthetic deformer-hierarchy row.
 * @param String expand          The accessible name of a closed branch's chevron.
 * @param String collapse        The accessible name of an open branch's chevron.
 * @param String selectHierarchy The menu entry that selects a row's whole subtree.
 * @param String visibility      The menu entry that flips a row's visibility, and the eye's accessible name.
 * @param String selectable      The menu entry that flips a row's selectability, and the pointer's accessible name.
 * @param String rename          The menu entry that opens a row's inline rename.
 * @param String delete          The menu entry that deletes a row; a part keeps its contents.
 * @param String deleteHierarchy The menu entry that deletes a part with its whole subtree.
 * @param String addBone         The menu entry that adds a bone deformer.
 * @param String addWarp         The menu entry that adds a warp deformer.
 */
@Immutable
internal data class OutlinerLabels(
	val root: String,
	val deformers: String,
	val expand: String,
	val collapse: String,
	val selectHierarchy: String,
	val visibility: String,
	val selectable: String,
	val rename: String,
	val delete: String,
	val deleteHierarchy: String,
	val addBone: String,
	val addWarp: String,
)

/**
 * Resolves the outliner's chrome in the current locale.
 *
 * @return OutlinerLabels The resolved labels.
 */
@Composable
internal fun outlinerLabels(): OutlinerLabels =
	OutlinerLabels(
		root = stringResource(Res.string.outliner_root),
		deformers = stringResource(Res.string.outliner_deformers),
		expand = stringResource(Res.string.common_expand),
		collapse = stringResource(Res.string.common_collapse),
		selectHierarchy = stringResource(Res.string.outliner_menu_select_hierarchy),
		visibility = stringResource(Res.string.outliner_menu_visibility),
		selectable = stringResource(Res.string.outliner_menu_selectable),
		rename = stringResource(Res.string.outliner_menu_rename),
		delete = stringResource(Res.string.outliner_menu_delete),
		deleteHierarchy = stringResource(Res.string.outliner_menu_delete_hierarchy),
		addBone = stringResource(Res.string.cmd_deformer_add_bone),
		addWarp = stringResource(Res.string.cmd_deformer_add_warp),
	)