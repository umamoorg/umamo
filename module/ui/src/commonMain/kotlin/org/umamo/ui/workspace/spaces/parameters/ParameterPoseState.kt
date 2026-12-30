package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlinx.coroutines.flow.MutableStateFlow
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.pinsPose
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.model.LiveParamsHandle

/**
 * Pose values and lock-gated writes for the Parameters panel rows.
 *
 * @param SnapshotStateMap<ParameterId, Float> values        Displayed pose values keyed by parameter id.
 * @param ParameterPoseWriter                  writer        Lock-gated pose writer echoing into [values].
 * @param Boolean                              showsRest     Whether controls show defaults while the pose is pinned.
 * @param Function                             committedPose Reads the session's current committed pose.
 */
@Stable
internal class ParameterPoseState(
	private val values: SnapshotStateMap<ParameterId, Float>,
	private val writer: ParameterPoseWriter,
	private val showsRest: Boolean,
	private val committedPose: () -> Map<ParameterId, Float>,
) {
	/**
	 * The value a parameter's control shows.  A snapshot read, so it belongs in the scope that draws the
	 * control and nowhere wider.
	 *
	 * @param Parameter parameter The parameter to read.
	 * @return Float The value to show: the default while the rest pose is shown or when the panel holds
	 *               none, else the value the panel holds.
	 */
	fun valueOf(parameter: Parameter): Float =
		if (showsRest) {
			parameter.default
		} else {
			values[parameter.id] ?: parameter.default
		}

	/**
	 * Returns [parameter]'s displayed value as derived state so only changes to this key recompose.
	 *
	 * @param Parameter parameter The parameter to read.
	 * @return State<Float> The displayed value.
	 */
	@Composable
	fun rememberShownValue(parameter: Parameter): State<Float> = remember(this, parameter) { derivedStateOf { valueOf(parameter) } }

	/**
	 * Previews a value, recording no undo step.
	 *
	 * @param ParameterId id       The parameter to move.
	 * @param Float       newValue The value to show.
	 */
	fun preview(id: ParameterId, newValue: Float) {
		writer.preview(id, newValue)
	}

	/**
	 * Drops a gesture's previews of one parameter, putting back the value the session last committed.
	 *
	 * A preview never reaches the session's pose, so that pose is what the gesture started from.  A parameter it
	 * names no value for is at its default, as the renderer reads it.
	 *
	 * @param Parameter parameter The parameter whose previews to drop.
	 */
	fun cancelPreview(parameter: Parameter) {
		writer.preview(parameter.id, committedPose()[parameter.id] ?: parameter.default)
	}

	/**
	 * Commits the current values of [ids] as one undo step, ending a scrub gesture.
	 *
	 * @param Set<ParameterId> ids The parameters the gesture moved.
	 */
	fun commitGesture(ids: Set<ParameterId>) {
		writer.commitGesture(ids)
	}

	/**
	 * A discrete value edit, committed as one step.
	 *
	 * @param ParameterId id       The parameter to set.
	 * @param Float       newValue The value to set it to.
	 */
	fun commitValue(id: ParameterId, newValue: Float) {
		writer.commitValue(id, newValue)
	}
}

/**
 * Whether the parameters are locked, which they are for as long as the session's mode pins the pose.
 * With no session there is no mode to be in, and nothing is locked.
 *
 * @param EditorSession? session The editing session, or null with none.
 * @return Boolean True while every pose write is to be refused.
 */
@Composable
internal fun rememberParametersLocked(session: EditorSession?): Boolean {
	val editorMode by remember(session) { session?.mode ?: MutableStateFlow(EditorMode.Object) }.collectAsState()

	return editorMode.pinsPose
}

/**
 * A pose writer for a control that shows no values of its own, rebuilt when the lock changes.
 *
 * @param LiveParamsHandle? liveParams The pose seam, or null with no posable document.
 * @param EditorSession?    session    The editing session whose mode sets the lock, or null with none.
 * @return ParameterPoseWriter The writer for the lock as it stands.
 */
@Composable
internal fun rememberParameterPoseWriter(liveParams: LiveParamsHandle?, session: EditorSession?): ParameterPoseWriter {
	val parametersLocked = rememberParametersLocked(session)

	return remember(liveParams, parametersLocked) { ParameterPoseWriter(liveParams, parametersLocked) }
}

/**
 * The panel body's pose: the displayed values seeded from the live pose, the effect that keeps them
 * following it, and the writes gated on the lock.
 *
 * @param PuppetModel       puppet     The open document.
 * @param LiveParamsHandle? liveParams The pose seam, or null with no posable document.
 * @param EditorSession?    session    The editing session, or null with none.
 * @return ParameterPoseState The pose state, replaced when the parameter set, the seam, or the lock changes.
 */
@Composable
internal fun rememberParameterPoseState(puppet: PuppetModel, liveParams: LiveParamsHandle?, session: EditorSession?): ParameterPoseState {
	// Key on parameter ids rather than the model instance so unrelated document edits keep the map.
	val parameterIds = remember(puppet) { puppet.parameters.map { parameter -> parameter.id } }
	val values =
		remember(parameterIds) {
			mutableStateMapOf<ParameterId, Float>().apply { putAll(liveParams?.values.orEmpty()) }
		}
	val parametersLocked = rememberParametersLocked(session)
	// Follow one source at a time: liveParams includes active previews, while session.pose supplies
	// the rest pose when locked or when no live handle exists.
	LaunchedEffect(values, liveParams, session, parametersLocked) {
		if (liveParams == null || parametersLocked) {
			session?.pose?.collect { pose -> followPose(values, pose) }
		} else {
			// Through snapshotFlow rather than a composition read: the scrub path writes on every pointer move, and
			// reading it in composition would recompose the whole panel per frame instead of only the sliders whose
			// value actually moved.
			snapshotFlow { liveParams.observedValues }.collect { livePose ->
				// Edit mode's rest pose can arrive before this effect restarts on the lock.
				if (session?.posePinned != true) {
					followPose(values, livePose)
				}
			}
		}
	}

	// The values outlive the lock: a mode change builds a new writer around the same map, so the pose the
	// panel holds carries across it.  Locked, the panel shows the rest pose, as the viewport does.
	return remember(values, liveParams, parametersLocked, session) {
		ParameterPoseState(
			values,
			ParameterPoseWriter(liveParams, parametersLocked) { id, newValue -> values[id] = newValue },
			showsRest = parametersLocked,
			// Read when a cancel asks, not captured here: the pose moves with every commit.
			committedPose = { session?.pose?.value.orEmpty() },
		)
	}
}