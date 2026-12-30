package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import org.jetbrains.compose.resources.stringResource
import org.umamo.runtime.model.FormChannel
import org.umamo.ui.properties.formChannelLabelRes
import org.umamo.ui.resources.*

/**
 * Localized chrome labels for the keyform sheet, resolved eagerly so Compose-free projections and
 * menu builders can consume them.  Item names are user data and stay verbatim.
 *
 * @param Map    channelNames   Short display label per channel.
 * @param Map    ownerKindNames Display label per owner kind.
 * @param String geometry       Label for a geometry track.
 * @param String blendShape     Label for a blend-shape track.
 * @param String insertKey      Lane menu entry for inserting a key.
 * @param String deleteKeys     Lane menu entry for deleting key(s).
 * @param Map    selectOwner    Group label menu entry per owner kind.
 */
@Immutable
internal data class KeyformSheetLabels(
	val channelNames: Map<FormChannel, String>,
	val ownerKindNames: Map<KeyformOwnerKind, String>,
	val geometry: String,
	val blendShape: String,
	val insertKey: String,
	val deleteKeys: String,
	val selectOwner: Map<KeyformOwnerKind, String>,
)

/**
 * Resolves the sheet's chrome in the current locale.
 *
 * @return KeyformSheetLabels The labels, which follow a live locale switch like any other string read.
 */
@Composable
internal fun keyformSheetLabels(): KeyformSheetLabels {
	val ownerKindNames = ownerKindLabels()

	return KeyformSheetLabels(
		channelNames = channelLabels(),
		ownerKindNames = ownerKindNames,
		geometry = stringResource(Res.string.track_geometry),
		blendShape = stringResource(Res.string.track_blend_shape),
		insertKey = stringResource(Res.string.cmd_keyform_insert),
		deleteKeys = stringResource(Res.string.cmd_keyform_delete_keys),
		selectOwner = ownerKindNames.mapValues { (_, kindLabel) -> stringResource(Res.string.keyform_sheet_select_owner, kindLabel) },
	)
}

/**
 * Returns the [KeyformTrackLabels] adapter for the Compose-free projection, memoized on string values.
 *
 * @param KeyformSheetLabels labels Resolved sheet labels.
 * @return KeyformTrackLabels Projection labels.
 */
@Composable
internal fun rememberKeyformTrackLabels(labels: KeyformSheetLabels): KeyformTrackLabels {
	val channelNames = labels.channelNames
	val ownerKindNames = labels.ownerKindNames

	return remember(channelNames, ownerKindNames, labels.geometry, labels.blendShape) {
		KeyformTrackLabels(
			channelName = { channel -> channelNames.getValue(channel) },
			geometry = labels.geometry,
			blendShape = labels.blendShape,
			ownerKindName = { kind -> ownerKindNames.getValue(kind) },
		)
	}
}

/**
 * Resolves short localized labels for all channels, sharing [formChannelLabelRes] with export notices.
 *
 * @return Map<FormChannel, String> Label per channel.
 */
@Composable
private fun channelLabels(): Map<FormChannel, String> =
	FormChannel.entries.associateWith { channel -> stringResource(formChannelLabelRes(channel)) }

/**
 * Every owner kind's localized label, resolved in one pass - the subtitle under a group row's name.
 *
 * @return Map<KeyformOwnerKind, String> The label per owner kind.
 */
@Composable
private fun ownerKindLabels(): Map<KeyformOwnerKind, String> =
	KeyformOwnerKind.entries.associateWith { kind ->
		when (kind) {
			KeyformOwnerKind.Drawable -> stringResource(Res.string.owner_kind_drawable)
			KeyformOwnerKind.WarpDeformer -> stringResource(Res.string.owner_kind_warp_deformer)
			KeyformOwnerKind.RotationDeformer -> stringResource(Res.string.owner_kind_rotation_deformer)
			KeyformOwnerKind.Part -> stringResource(Res.string.owner_kind_part)
			KeyformOwnerKind.Glue -> stringResource(Res.string.owner_kind_glue)
		}
	}