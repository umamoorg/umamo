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
 * Thread-safe hand-off of parameter values from the UI thread to the render thread.  The value is an
 * immutable map swapped wholesale, so a volatile reference publishes safely and identity comparison
 * detects changes.
 */
class LiveParams(
	initialValues: Map<ParameterId, Float>,
	initialChannelOverrides: Map<KeyableTarget, ChannelValue> = emptyMap(),
) {
	@Volatile
	private var publishedValues: Map<ParameterId, Float> = initialValues

	/**
	 * Compose-snapshot mirror of the pose for UI that displays it (such as the keyform sheet playhead).
	 * The volatile field stays the render thread's read so the renderer keeps no Compose dependency.
	 */
	private val observedValues: MutableState<Map<ParameterId, Float>> = mutableStateOf(initialValues)

	/** The current pose.  Every write also publishes to the snapshot mirror behind [observed]. */
	var values: Map<ParameterId, Float>
		get() = publishedValues
		set(value) {
			publishedValues = value
			observedValues.value = value
		}

	/** The same pose as Compose state; reading it inside a composition recomposes when it changes. */
	val observed: Map<ParameterId, Float> get() = observedValues.value

	/**
	 * Per-parameter preview values from active gestures, already merged into [values].  Tracked separately
	 * so committing one gesture or undoing leaves other active gestures intact.  UI-thread only.
	 */
	internal var previews: Map<ParameterId, Float> = emptyMap()

	/** Pending unkeyed channel edits, published alongside [values] because they are session state. */
	@Volatile
	var channelOverrides: Map<KeyableTarget, ChannelValue> = initialChannelOverrides

	/**
	 * Pending Pose-mode deformer forms (warp lattice or bone pivot), standing in for each deformer's grid
	 * blend at the current pose.  Session state published beside [values]; empty for none.
	 */
	@Volatile
	var formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty

	@Volatile
	private var publishedFormPreview: DeformerFormOverrides = DeformerFormOverrides.Empty

	/** A Compose-snapshot mirror of [formPreview], for UI that displays where a running gesture has a deformer. */
	private val observedFormPreviewState: MutableState<DeformerFormOverrides> = mutableStateOf(DeformerFormOverrides.Empty)

	/**
	 * Per-frame gesture forms layered over [formOverrides] without pushing a new model; empty for none.
	 * Every write also updates [observedFormPreview].
	 */
	var formPreview: DeformerFormOverrides
		get() = publishedFormPreview
		set(value) {
			publishedFormPreview = value
			observedFormPreviewState.value = value
		}

	/** The same forms as Compose state; reading it recomposes on each gesture frame. */
	val observedFormPreview: DeformerFormOverrides get() = observedFormPreviewState.value

	private val drawablePreviewState: MutableState<Map<DrawableId, FloatArray>> = mutableStateOf(emptyMap())

	/**
	 * World-space positions (interleaved x, z) of drawables moved whole by an active Object-mode gesture.
	 * Read by display code only; empty for none.
	 */
	var drawablePreview: Map<DrawableId, FloatArray>
		get() = drawablePreviewState.value
		set(value) {
			drawablePreviewState.value = value
		}
}

/**
 * Mirrors the session's pose and pending unkeyed channel edits into [liveParams] at gesture boundaries
 * and on undo/redo.  Per-frame scrubs take the direct [LiveParamsAdapter.preview] path.  While Edit mode
 * pins the pose, publishes an empty pose and no channel edits so the puppet displays at rest without
 * mutating the session's saved pose.
 *
 * Composed once per open document by the host, with or without a viewport.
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
 * Syncs the hand-off to the session's pose while preserving active gesture previews.  While pinned,
 * publishes an empty pose and drops previews.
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
 * Returns the parameter's value in the session's committed pose, falling back to its default.
 *
 * @param EditorSession session The document's session.
 * @param ParameterId   id      The parameter.
 * @return Float? The value, or null if the document does not hold the parameter.
 */
private fun committedValueOf(session: EditorSession, id: ParameterId): Float? = session.pose.value[id] ?: session.model.value.parameters.firstOrNull { parameter -> parameter.id == id }?.default

/**
 * Writes the session's visible pending forms to the viewport service immediately, before a pose gesture
 * clears its preview.
 *
 * @param EditorSession session The session.
 */
private fun PuppetViewportService.publishPendingForms(session: EditorSession) {
	setPoseOverrides(session.mode.value.shownPending(session.pendingDeformerForms.value))
}

/**
 * Resyncs the renderer to the committed session state after an element gesture ends, in order so no
 * frame flashes back to the pre-gesture position.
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
 * Builds the initial [LiveParams] from each parameter's default, overlaid with the saved pose
 * (docs/format/UMA.md § 7.4).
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
 * Adapts [LiveParams] to the platform-neutral [LiveParamsHandle] used by the Parameters panel.
 * [preview] writes per-frame scrubs without undo; [commit] records a drag as one undo step.  Both are
 * ignored while the session's pose is pinned in Edit mode.
 *
 * @property LiveParams    liveParams The underlying render-thread hand-off.
 * @property EditorSession session    The session that records committed poses as undo steps.
 */
class LiveParamsAdapter(private val liveParams: LiveParams, private val session: EditorSession) : LiveParamsHandle {
	override val values: Map<ParameterId, Float> get() = liveParams.values

	override val observedValues: Map<ParameterId, Float> get() = liveParams.observed

	override val observedFormPreview: DeformerFormOverrides get() = liveParams.observedFormPreview

	override val observedDrawablePreview: Map<DrawableId, FloatArray> get() = liveParams.drawablePreview

	override val isPreviewing: Boolean get() = liveParams.previews.isNotEmpty()

	/**
	 * Previews one parameter value without recording an undo step.  Pending unkeyed edits are discarded
	 * on the first frame that moves the pose ([EditorSession.discardPendingEditsForPose]).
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