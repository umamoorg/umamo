package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.flow.merge
import org.umamo.edit.EditorSession
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.shownPending
import org.umamo.edit.shownPendingChannelEdits
import org.umamo.runtime.eval.wrapOrClamp
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.model.LiveParamsHandle
import kotlin.concurrent.Volatile

/**
 * Thread-safe hand-off of parameter values from the Compose UI thread to the render thread.  The
 * value is an immutable map swapped wholesale, so a volatile reference is a safe publish; the render
 * thread compares identity to detect a change.
 */
class LiveParams(
	initialValues: Map<ParameterId, Float>,
	initialChannelOverrides: Map<KeyableTarget, ChannelValue> = emptyMap(),
) {
	@Volatile
	private var publishedValues: Map<ParameterId, Float> = initialValues

	/**
	 * A Compose-snapshot mirror of the pose, so UI that DISPLAYS it (the keyform sheet's playhead) sees it
	 * move.  The volatile stays the render thread's read: the renderer must never take a Compose
	 * dependency, and a per-frame snapshot read on the GL thread would be one.
	 */
	private val observedValues: MutableState<Map<ParameterId, Float>> = mutableStateOf(initialValues)

	/** The current pose.  Every write also publishes to the snapshot mirror behind [observed]. */
	var values: Map<ParameterId, Float>
		get() = publishedValues
		set(value) {
			publishedValues = value
			observedValues.value = value
		}

	/** The same pose, read as Compose state - a read inside a composition recomposes when it moves. */
	val observed: Map<ParameterId, Float> get() = observedValues.value

	/**
	 * What the running gestures preview over the session's pose, by parameter: part of [values] already, and kept apart
	 * so that one gesture's commit, or an undo, leaves alone what another is still moving.  A knob and a slider can both
	 * be moving at once.  The render thread never reads it.
	 */
	internal var previews: Map<ParameterId, Float> = emptyMap()

	/**
	 * Pending unkeyed channel edits, published the same way as [values].
	 *
	 * These are session state rather than document state, so they cannot ride the model to the renderer -
	 * they travel beside the pose, exactly as the pose itself travels beside the model.
	 */
	@Volatile
	var channelOverrides: Map<KeyableTarget, ChannelValue> = initialChannelOverrides

	/**
	 * The session's pending Pose-mode forms, a warp's lattice or a bone's pivot, each standing in for its deformer's
	 * grid blend at the pose, published the same way as [values].  Session state, so it rides beside the pose as
	 * [channelOverrides] does - and is suppressed while the pose is pinned for the same reason; empty for none.
	 */
	@Volatile
	var formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty

	@Volatile
	private var publishedFormPreview: DeformerFormOverrides = DeformerFormOverrides.Empty

	/** A Compose-snapshot mirror of [formPreview], for UI that displays where a running gesture has a deformer. */
	private val observedFormPreviewState: MutableState<DeformerFormOverrides> = mutableStateOf(DeformerFormOverrides.Empty)

	/**
	 * A gesture's per-frame forms, published the same way as [values]: what an Object-mode warp drag, a Pose-mode
	 * lattice drag, or a move of a bone previews, moving the art under the deformer without pushing a model.  Laid
	 * over [formOverrides]; empty for none.  Every write also publishes to the snapshot mirror behind
	 * [observedFormPreview].
	 */
	var formPreview: DeformerFormOverrides
		get() = publishedFormPreview
		set(value) {
			publishedFormPreview = value
			observedFormPreviewState.value = value
		}

	/** The same forms, read as Compose state - a read inside a composition recomposes with each frame of the gesture. */
	val observedFormPreview: DeformerFormOverrides get() = observedFormPreviewState.value

	private val drawablePreviewState: MutableState<Map<DrawableId, FloatArray>> = mutableStateOf(emptyMap())

	/**
	 * Where a running Object-mode gesture has each drawable it moves whole: the drawable's points in world space,
	 * interleaved x, z.  Display code alone reads it, since the renderer previews the art from a pushed model, so it is
	 * Compose state and nothing more: a read inside a composition recomposes with each frame of the gesture.  Empty
	 * for none.
	 */
	var drawablePreview: Map<DrawableId, FloatArray>
		get() = drawablePreviewState.value
		set(value) {
			drawablePreviewState.value = value
		}
}

/**
 * Mirrors what the session shows into [liveParams], the hand-off the renderer and every display reader take the
 * pose from: its pose, so an undo, a redo, or a committed scrub re-poses them, and its pending unkeyed channel
 * edits, which are session state and so can never reach the renderer inside the model.  A scrub's own frames take
 * the direct path (LiveParamsAdapter.preview), so this fires at gesture boundaries and on undo, not per frame, and
 * leaves alone what a running gesture previews.
 *
 * While Edit mode pins the pose it publishes an empty one, which every reader resolves to each parameter's default,
 * and no channel edits: Edit mode edits the neutral state, so the whole puppet shows at rest for its duration.  The
 * session's own pose is never touched, so leaving Edit mode restores it with no stash.
 *
 * Composed once per open document by the host, with or without a viewport, since the panels read the hand-off too.
 *
 * @param LiveParams    liveParams The document's hand-off.
 * @param EditorSession session    The document's session.
 */
@Composable
fun MirrorSessionIntoLiveParams(liveParams: LiveParams, session: EditorSession) {
	LaunchedEffect(liveParams, session) {
		// The steps as well as the pose: a commit undone before this next runs leaves the pose equal to the one last
		// collected, which a state flow never reports, while the hand-off still holds what was undone.
		merge(session.pose, session.mode, session.changes).collect { liveParams.followSession(session) }
	}
	LaunchedEffect(liveParams, session) {
		session.shownPendingChannelEdits.collect { effectiveOverrides -> liveParams.channelOverrides = effectiveOverrides }
	}
}

/**
 * Brings the hand-off to the session's pose as it stands, with what running gestures preview still laid over it.  While
 * the pose is pinned it is the empty pose, and the previews are dropped: nothing will commit them.
 *
 * @param EditorSession session The document's session.
 */
internal fun LiveParams.followSession(session: EditorSession) {
	previews =
		if (session.posePinned) {
			emptyMap()
		} else {
			previews.filter { (id, value) ->
				val committed = committedValueOf(session, id)

				committed != null && committed != value
			}
		}

	val shown = if (session.posePinned) emptyMap() else session.pose.value + previews

	if (values != shown) {
		values = shown
	}
}

/**
 * The value a parameter has in the session's committed pose: the one the pose names, else the parameter's default, as
 * the renderer reads it.
 *
 * @param EditorSession session The document's session.
 * @param ParameterId   id      The parameter.
 * @return Float? The value, or null for a parameter the document does not hold.
 */
private fun committedValueOf(session: EditorSession, id: ParameterId): Float? = session.pose.value[id] ?: session.model.value.parameters.firstOrNull { parameter -> parameter.id == id }?.default

/**
 * Writes the session's pending forms, as [mode][EditorSession.mode] shows them, to [service] now - what a pose
 * gesture's end does before it clears its preview, so the frame after already shows what the gesture committed rather
 * than waiting for the viewport binding to catch up.
 *
 * @param EditorSession session The session.
 */
private fun PuppetViewportService.publishPendingForms(session: EditorSession) {
	setPoseOverrides(session.mode.value.shownPending(session.pendingDeformerForms.value))
}

/**
 * Puts the renderer back on what the session committed after an element gesture ends: the model, then the pending
 * forms, then no pose preview - in that order, so no frame shows the art back where the gesture started.  The panels'
 * drawable preview goes with them, so the rows measure the committed model again.
 *
 * @param EditorSession session The session.
 */
fun PuppetViewportService.resyncAfterElementGesture(session: EditorSession) {
	setModel(session.model.value)
	publishPendingForms(session)
	setPosePreview(DeformerFormOverrides.Empty)
	setDrawablePreview(emptyMap())
}

/**
 * Builds the initial [LiveParams] from each parameter's default, with the pose the document was saved with laid
 * over them (docs/format/UMA.md § 7.4).  Hosts with a headless-dump flow (the desktop `UMAMO_DUMP_PARAMS`
 * override) rewrite the values afterwards — environment reads are a desktop dev affordance, not common code.
 *
 * @param PuppetModel puppet    The rig (for parameter defaults and ranges).
 * @param Map         savedPose The pose the document was saved with, by parameter id; empty for a plain open.
 * @return LiveParams The starting parameter values.
 */
fun initialLiveParams(puppet: PuppetModel, savedPose: Map<ParameterId, Float> = emptyMap()): LiveParams =
	LiveParams(
		puppet.parameters.associate { parameter ->
			// Brought into range as the evaluator reads it, since a range can have been narrowed since the pose was saved.
			parameter.id to (savedPose[parameter.id]?.let { saved -> parameter.wrapOrClamp(saved) } ?: parameter.default)
		},
	)

/**
 * Adapts the [LiveParams] volatile hand-off to the platform-neutral [LiveParamsHandle] the common
 * Parameters panel writes through: [preview] is the fast per-frame scrub path that touches no undo, and
 * [commit] records a whole drag as one undo step.  The host mirrors the session's pose back into the same
 * hand-off ([followSession]), so an undo / redo re-poses the viewport.
 *
 * Both are refused while the session's pose is pinned (Edit mode).  This is the one way a pose write
 * reaches the renderer, so refusing here holds for every control that scrubs, with none of them having
 * to remember to.
 *
 * @property LiveParams    liveParams The underlying render-thread hand-off (the live pose mirror).
 * @property EditorSession session    The session that records the committed pose as an undo step.
 */
class LiveParamsAdapter(private val liveParams: LiveParams, private val session: EditorSession) : LiveParamsHandle {
	override val values: Map<ParameterId, Float> get() = liveParams.values

	override val observedValues: Map<ParameterId, Float> get() = liveParams.observed

	override val observedFormPreview: DeformerFormOverrides get() = liveParams.observedFormPreview

	override val observedDrawablePreview: Map<DrawableId, FloatArray> get() = liveParams.drawablePreview

	override val isPreviewing: Boolean get() = liveParams.previews.isNotEmpty()

	/**
	 * Previews one parameter's value toward the render thread without recording an undo step (the fast
	 * per-frame scrub path).  Every pending unkeyed edit is retired on the first frame that moves the pose
	 * ([EditorSession.discardPendingEditsForPose]), not at the gesture's end, since carrying one across a
	 * scrub would apply it at every pose on the way.
	 *
	 * @param ParameterId id    The parameter to set.
	 * @param Float       value The new value.
	 */
	override fun preview(id: ParameterId, value: Float) {
		// While pinned the hand-off holds the rest pose Edit mode shows, and a preview written into it would pose
		// the rig under an edit of its neutral state.
		if (session.posePinned) {
			return
		}

		// A value back at the committed one previews nothing, which is how a cancelled scrub ends.
		liveParams.previews = if (committedValueOf(session, id) == value) liveParams.previews - id else liveParams.previews + (id to value)

		val current = liveParams.values

		if (current[id] == value) {
			return
		}

		liveParams.values = current + (id to value)
		session.discardPendingEditsForPose()
	}

	/**
	 * Records the live values of the parameters a scrub gesture moved as one undo step, ending it.
	 *
	 * @param Set<ParameterId> changedIds The parameters this gesture moved.
	 */
	override fun commit(changedIds: Set<ParameterId>) {
		// The session would refuse this too; it stops here because while pinned the hand-off's pose is not the rig's.
		if (session.posePinned) {
			return
		}

		// Only this gesture's parameters: the live pose also holds what any other gesture is part way through, and
		// recording that would leave a step at a value nobody chose.
		val settled = changedIds.mapNotNull { id -> liveParams.values[id]?.let { value -> id to value } }
		liveParams.previews -= changedIds
		session.commitPose(ParameterChange.SetValue(changedIds.toList()), session.pose.value + settled)
	}
}