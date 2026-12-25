package org.umamo.ui.properties

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.edit.Pose
import org.umamo.edit.keyform.channelValueAt
import org.umamo.edit.shownPendingDeformerForms
import org.umamo.runtime.keyform.keyIndexAt
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.channelTrackOf
import org.umamo.ui.kit.field.KeyedFieldState
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.rememberShownPose

/*
 * Resolving a properties-panel row's keyed state from the session.
 *
 * Kept beside the panel rather than inside the field primitives: the kit knows how to PAINT a keyed state
 * and nothing about parameters, poses, or sessions, which is what lets the same fields serve rows that are
 * not keyable at all.
 */

/**
 * The keyed state of [channel] on [drawable] at the displayed pose.
 *
 * @param Drawable    drawable The drawable the row edits.
 * @param FormChannel channel  The channel the row edits.
 * @return KeyedFieldState The state to tint the field with.
 */
@Composable
internal fun keyedFieldStateOf(drawable: Drawable, channel: FormChannel): KeyedFieldState =
	keyedFieldStateOf(KeyformOwner.Drawable(drawable.id), channel)

/**
 * The keyed state of [channel] on any [owner] at the displayed pose.
 *
 * @param KeyformOwner owner   The entity the row edits.
 * @param FormChannel  channel The channel the row edits.
 * @return KeyedFieldState The state to tint the field with.
 */
@Composable
internal fun keyedFieldStateOf(owner: KeyformOwner, channel: FormChannel): KeyedFieldState {
	val puppet = LocalPuppet.current ?: return KeyedFieldState.None
	val session = LocalEditorSession.current ?: return KeyedFieldState.None
	val pendingEdits by remember(session) { session.pendingChannelEdits }.collectAsState()

	return keyedFieldStateOf(
		puppet = puppet,
		target = KeyableTarget(owner, channel),
		pose = rememberShownPose(session, puppet),
		pendingEdits = pendingEdits,
	)
}

/**
 * The keyed state of [warp]'s lattice at the displayed pose: pending while it holds an unkeyed Pose-mode shape the
 * viewport shows, else on or between the keys of its geometry grid.
 *
 * @param Deformer.Warp warp The warp the row describes.
 * @return KeyedFieldState The state to tint the row with.
 */
@Composable
internal fun keyedLatticeStateOf(warp: Deformer.Warp): KeyedFieldState {
	val puppet = LocalPuppet.current ?: return KeyedFieldState.None
	val session = LocalEditorSession.current ?: return KeyedFieldState.None
	val shownForms by remember(session) { session.shownPendingDeformerForms }.collectAsState(DeformerFormOverrides.Empty)

	return keyedGridStateOf(puppet, warp.geometryGrid, rememberShownPose(session, puppet), warp.id in shownForms.lattices)
}

/**
 * The keyed state of [bone]'s pivot at the displayed pose: pending while it holds an unkeyed pose the viewport
 * shows, else on or between the keys of its geometry grid.  What the rows showing the pivot's own numbers wear.
 *
 * @param Deformer.Rotation bone The bone the rows describe.
 * @return KeyedFieldState The state to tint the fields with.
 */
@Composable
internal fun keyedPivotStateOf(bone: Deformer.Rotation): KeyedFieldState {
	val puppet = LocalPuppet.current ?: return KeyedFieldState.None
	val session = LocalEditorSession.current ?: return KeyedFieldState.None
	val shownForms by remember(session) { session.shownPendingDeformerForms }.collectAsState(DeformerFormOverrides.Empty)

	return keyedGridStateOf(puppet, bone.geometryGrid, rememberShownPose(session, puppet), bone.id in shownForms.pivots)
}

/**
 * The value a keyable row should DISPLAY: the pending unkeyed edit, else the track's value at the current
 * pose, else the owner's static.
 *
 * The same resolution order the renderer uses, so the field agrees with the viewport at every pose and a
 * value typed on a keyed channel does not snap back to the static the track shadows.
 *
 * @param KeyformOwner owner   The entity the row edits.
 * @param FormChannel  channel The channel the row edits.
 * @param ChannelValue stored  The owner's static value, used when nothing overrides it.
 * @return ChannelValue The value to show.
 */
@Composable
internal fun displayedChannelValue(owner: KeyformOwner, channel: FormChannel, stored: ChannelValue): ChannelValue {
	val puppet = LocalPuppet.current ?: return stored
	val session = LocalEditorSession.current ?: return stored
	val pendingEdits by remember(session) { session.pendingChannelEdits }.collectAsState()
	val target = KeyableTarget(owner, channel)

	return pendingEdits[target] ?: puppet.channelValueAt(target, rememberShownPose(session, puppet)) ?: stored
}

/**
 * The [displayedChannelValue] of a flag channel, unwrapped.
 *
 * @param KeyformOwner owner   The entity the row edits.
 * @param FormChannel  channel The flag channel the row edits.
 * @param Boolean      stored  The owner's static value.
 * @return Boolean The value to show.
 */
@Composable
internal fun displayedChannelFlag(owner: KeyformOwner, channel: FormChannel, stored: Boolean): Boolean =
	(displayedChannelValue(owner, channel, ChannelValue.Flag(stored)) as? ChannelValue.Flag)?.flag ?: stored

/**
 * The [displayedChannelValue] of a scalar channel, unwrapped.
 *
 * @param KeyformOwner owner   The entity the row edits.
 * @param FormChannel  channel The scalar channel the row edits.
 * @param Float        stored  The owner's static value.
 * @return Float The value to show.
 */
@Composable
internal fun displayedChannelScalar(owner: KeyformOwner, channel: FormChannel, stored: Float): Float =
	(displayedChannelValue(owner, channel, ChannelValue.Scalar(stored)) as? ChannelValue.Scalar)?.value ?: stored

/**
 * The [displayedChannelValue] of a color channel, unwrapped.
 *
 * @param KeyformOwner owner   The entity the row edits.
 * @param FormChannel  channel The color channel the row edits.
 * @param ColorRgb     stored  The owner's static color.
 * @return ColorRgb The color to show.
 */
@Composable
internal fun displayedChannelColor(owner: KeyformOwner, channel: FormChannel, stored: ColorRgb): ColorRgb =
	(displayedChannelValue(owner, channel, ChannelValue.Color(stored)) as? ChannelValue.Color)?.color ?: stored

/**
 * The keyed state of [target] at [pose], read off the target's channel track by [keyedGridStateOf].
 *
 * @param PuppetModel   puppet       The rig.
 * @param KeyableTarget target       The entity and channel the field edits.
 * @param Pose          pose         The current pose.
 * @param Map           pendingEdits The session's unkeyed edits.
 * @return KeyedFieldState The state to tint with.
 */
fun keyedFieldStateOf(
	puppet: PuppetModel,
	target: KeyableTarget,
	pose: Pose,
	pendingEdits: Map<KeyableTarget, ChannelValue>,
): KeyedFieldState = keyedGridStateOf(puppet, puppet.channelTrackOf(target), pose, target in pendingEdits)

/**
 * The keyed state of a track [grid] at [pose].  Shared by a channel's field and a warp lattice's row, so the two
 * cannot read one situation differently.
 *
 * @param PuppetModel  puppet  The rig, for the parameters' defaults.
 * @param KeyformGrid? grid    The track's grid, or null when the property carries none.
 * @param Pose         pose    The current pose.
 * @param Boolean      pending Whether an edit of it is pending.
 * @return KeyedFieldState The state to tint with.
 */
internal fun keyedGridStateOf(
	puppet: PuppetModel,
	grid: KeyformGrid<*>?,
	pose: Pose,
	pending: Boolean,
): KeyedFieldState {
	// The track gates the pending check: an untracked channel's edit is a plain undoable write to its static, but a
	// scrub of any channel, tracked or not, writes the pending map, so testing that map first would tint every drag.
	val track = grid ?: return KeyedFieldState.None

	if (pending) {
		return KeyedFieldState.ModifiedUnkeyed
	}

	// A zero-axis track holds one value everywhere and keys nothing, so there is no key to be sitting on -
	// but it still shadows the static, so an edit still needs keying.  That is BetweenKeys, not OnKey.
	if (track.axes.isEmpty()) {
		return KeyedFieldState.BetweenKeys
	}

	// On-key is read on the track's own axes, never the targeted parameter, so the tint says whether the value under
	// the field is stored; a multi-axis track is on-key only where a capture overwrites a cell rather than inserting one.
	val onEveryAxis =
		track.axes.all { axis ->
			// A direct lookup, not a defaults map over every parameter: this runs per keyable row per
			// recomposition, and only this track's own parameters can ever be read.
			val poseValue =
				pose[axis.parameterId]
					?: puppet.parameters.firstOrNull { parameter -> parameter.id == axis.parameterId }?.default
					?: 0f
			track.keyIndexAt(axis.parameterId, poseValue) >= 0
		}

	return if (onEveryAxis) KeyedFieldState.OnKey else KeyedFieldState.BetweenKeys
}