package org.umamo.ui.properties

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.rememberCommandMenu
import org.umamo.ui.kit.menu.ContextMenuArea
import org.umamo.ui.workspace.keyableTrack

/*
 * Keyable property row wrapper that applies hover targeting and the Insert / Remove Keyframe context menu together.
 */

/** A keyable row's context menu: the key pair, Insert Key and Delete Key. */
internal val KEYABLE_ROW_MENU: List<CommandMenuRow> = listOf(CommandMenuRow.Members(CommandFamily.KeyformKey))

/**
 * Wraps [content] as a keyable property row over one channel: it publishes [target] on hover and carries the
 * keyframe context menu.
 *
 * @param KeyableTarget target   The entity and channel this row edits.
 * @param Modifier      modifier The layout modifier for the row.
 * @param Function      content  The row itself.
 */
@Composable
internal fun KeyablePropertyRow(
	target: KeyableTarget,
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit,
) {
	KeyablePropertyRow(KeyformTrackRef.Channel(target), modifier, content)
}

/**
 * Wraps [content] as a keyable row over any keyform [track], publishing the track on hover and
 * attaching the registry's keyframe context menu.
 *
 * @param KeyformTrackRef track    The track this row keys.
 * @param Modifier        modifier The layout modifier for the row.
 * @param Function        content  The row itself.
 */
@Composable
internal fun KeyablePropertyRow(
	track: KeyformTrackRef,
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit,
) {
	ContextMenuArea(itemsOnOpen = rememberCommandMenu(KEYABLE_ROW_MENU), modifier = modifier.keyableTrack(track)) {
		content()
	}
}