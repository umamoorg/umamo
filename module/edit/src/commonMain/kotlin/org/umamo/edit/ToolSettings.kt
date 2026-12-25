package org.umamo.edit

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId

/**
 * The tool settings a session carries between gestures and a saved document carries between sessions: the
 * 2D and UV cursors, the transform pivot mode, proportional editing with the configuration it
 * re-enables with, the control each parameter shows, and the weight tools' settings.  Apart from the transient
 * latches ([ToolLatches]) because these are what [seed] lays in from a saved [SessionViewState] and what the
 * session's viewState() gathers back; the public face is [SessionToolSettings], which [EditorSession] delegates to
 * this one instance.
 *
 * @param Function notify Emits a transient user notice (the proportional toggles confirm through it).
 */
internal class ToolSettings(private val notify: (String, NoticePlacement) -> Unit) : SessionToolSettings {
	private val mutableCursor2d = MutableStateFlow<Cursor2d?>(null)

	/** The 2D cursor's world position, or null while unplaced (see [SessionToolSettings.cursor2d]). */
	override val cursor2d: StateFlow<Cursor2d?> = mutableCursor2d.asStateFlow()

	private val mutableUvCursor = MutableStateFlow<UvCursor?>(null)

	/** The UV editor's cursor in atlas coordinates, or null before any placement (see [SessionToolSettings.uvCursor]). */
	override val uvCursor: StateFlow<UvCursor?> = mutableUvCursor.asStateFlow()

	private val mutablePivotMode = MutableStateFlow(TransformPivotMode.MedianPoint)

	/** What a modal Scale / Rotate turns the selection about (see [SessionToolSettings.pivotMode]). */
	override val pivotMode: StateFlow<TransformPivotMode> = mutablePivotMode.asStateFlow()

	private val mutablePivotDepth = MutableStateFlow(0f)

	/** The depth rotation's pivot depth along world Y (see [SessionToolSettings.pivotDepth]). */
	override val pivotDepth: StateFlow<Float> = mutablePivotDepth.asStateFlow()

	// The rows each operation's next run starts from, by row key.  A plain map, since only a run reads it.
	private val adjustedRowsByKind = HashMap<AdjustableOperationKind, Map<String, OperatorParameter>>()

	private val mutableDepthSurface = MutableStateFlow(DepthSurface.Unchanged)

	/** How deep the points sit before a depth rotation (see [SessionToolSettings.depthSurface]). */
	override val depthSurface: StateFlow<DepthSurface> = mutableDepthSurface.asStateFlow()

	private val mutableProportionalEdit = MutableStateFlow<ProportionalEditState?>(null)

	/** Proportional editing, non-null while enabled (see [SessionToolSettings.proportionalEdit]). */
	override val proportionalEdit: StateFlow<ProportionalEditState?> = mutableProportionalEdit.asStateFlow()

	// The configuration proportional editing applies with, kept while it is off: the falloff, radius, and
	// connected flag survive an off/on toggle (the circle-select radius pattern), so O comes back the way it
	// was left.  Equal to the live state whenever proportional editing is on.
	private val mutableProportionalSettings = MutableStateFlow(DEFAULT_PROPORTIONAL_EDIT_STATE)

	/** The proportional configuration, live or remembered (see [SessionToolSettings.proportionalSettings]). */
	override val proportionalSettings: StateFlow<ProportionalEditState> = mutableProportionalSettings.asStateFlow()

	private val mutableParameterControls = MutableStateFlow<Map<ParameterId, ParameterControl>>(emptyMap())

	/** The control each parameter was set to show (see [SessionToolSettings.parameterControls]). */
	override val parameterControls: StateFlow<Map<ParameterId, ParameterControl>> = mutableParameterControls.asStateFlow()

	private val mutableVertexGroupWeight = MutableStateFlow(DEFAULT_VERTEX_GROUP_WEIGHT)

	/** The weight Assign gives (see [SessionToolSettings.vertexGroupWeight]). */
	override val vertexGroupWeight: StateFlow<Float> = mutableVertexGroupWeight.asStateFlow()

	private val mutableAutoNormalize = MutableStateFlow(true)

	/** Whether weight edits keep bone weights summing to 1 (see [SessionToolSettings.autoNormalize]). */
	override val autoNormalize: StateFlow<Boolean> = mutableAutoNormalize.asStateFlow()

	private val mutableVertexGroups = MutableStateFlow<Map<DrawableId, VertexGroupState>>(emptyMap())

	/** The active and locked vertex groups per drawable (see [SessionToolSettings.vertexGroups]). */
	override val vertexGroups: StateFlow<Map<DrawableId, VertexGroupState>> = mutableVertexGroups.asStateFlow()

	private val mutableControllerSlots = MutableStateFlow<Map<ParameterId, Int>>(emptyMap())

	/** The controller slot each parameter follows (see [SessionToolSettings.controllerSlots]). */
	override val controllerSlots: StateFlow<Map<ParameterId, Int>> = mutableControllerSlots.asStateFlow()

	/** Every id a control pick or a controller slot holds (see [SessionToolSettings.claimedParameterIds]). */
	override val claimedParameterIds: Set<ParameterId>
		get() = mutableParameterControls.value.keys + mutableControllerSlots.value.keys

	/**
	 * Places (or moves) the 2D cursor.
	 *
	 * @param Float worldX The cursor's new world-space x.
	 * @param Float worldZ The cursor's new world-space z (up).
	 */
	override fun setCursor2d(worldX: Float, worldZ: Float) {
		mutableCursor2d.value = Cursor2d(worldX, worldZ)
	}

	/**
	 * Takes the 2D cursor off the canvas again, back to never placed.
	 */
	override fun clearCursor2d() {
		mutableCursor2d.value = null
	}

	/**
	 * Places (or moves) the UV editor's cursor.
	 *
	 * @param Float u The cursor's new normalized atlas u coordinate.
	 * @param Float v The cursor's new normalized atlas v coordinate.
	 */
	override fun setUvCursor(u: Float, v: Float) {
		mutableUvCursor.value = UvCursor(u, v)
	}

	/**
	 * Takes the UV editor's cursor off the surface again, back to never placed.
	 */
	override fun clearUvCursor() {
		mutableUvCursor.value = null
	}

	/**
	 * Selects the transform pivot mode.
	 *
	 * @param TransformPivotMode mode The pivot mode the next transforms anchor on.
	 */
	override fun setPivotMode(mode: TransformPivotMode) {
		mutablePivotMode.value = mode
	}

	/**
	 * Sets the depth rotation's pivot depth, clamped to the Depth row's range.
	 *
	 * @param Float depthWorld The depth along world Y, in world px, positive into the screen.
	 */
	override fun setPivotDepth(depthWorld: Float) {
		mutablePivotDepth.value = clampPivotDepth(depthWorld)
	}

	/**
	 * The rows kept for an operation's next run (see [SessionToolSettings.adjustedRows]).
	 *
	 * @param AdjustableOperationKind kind The operation.
	 * @return List<OperatorParameter> The rows.
	 */
	override fun adjustedRows(kind: AdjustableOperationKind): List<OperatorParameter> = adjustedRowsByKind[kind]?.values?.toList().orEmpty()

	/**
	 * Keeps rows for an operation's next run (see [SessionToolSettings.keepAdjustedRows]).
	 *
	 * @param AdjustableOperationKind kind The operation.
	 * @param List<OperatorParameter> rows The rows.
	 */
	override fun keepAdjustedRows(kind: AdjustableOperationKind, rows: List<OperatorParameter>) {
		adjustedRowsByKind[kind] = adjustedRowsByKind[kind].orEmpty() + rows.associateBy { row -> row.key }
	}

	/**
	 * Sets the depth surface the next depth rotation lays the points over.
	 *
	 * @param DepthSurface surface The surface.
	 */
	override fun setDepthSurface(surface: DepthSurface) {
		mutableDepthSurface.value = surface
	}

	/**
	 * Moves the depth surface to the next one in T's cycle, naming it in a near-cursor notice when [announce] (see
	 * [SessionToolSettings.cycleDepthSurface]).
	 *
	 * @param Boolean announce True to post the notice.
	 */
	override fun cycleDepthSurface(announce: Boolean) {
		val surface = mutableDepthSurface.value.next()
		mutableDepthSurface.value = surface

		if (announce) {
			notify(depthSurfaceNoticeKey(surface), NoticePlacement.NearCursor)
		}
	}

	/**
	 * Toggles proportional editing on or off (Blender's O), restoring the last falloff and radius on
	 * re-enable and confirming either way with a near-cursor notice (an idle toggle has no other
	 * visible effect - the influence circle only shows during a modal transform).
	 */
	override fun toggleProportionalEdit() {
		if (mutableProportionalEdit.value != null) {
			mutableProportionalEdit.value = null
			notify("notice.proportional.off", NoticePlacement.NearCursor)
		} else {
			mutableProportionalEdit.value = mutableProportionalSettings.value
			notify("notice.proportional.on", NoticePlacement.NearCursor)
		}
	}

	/**
	 * Toggles Connected Only for proportional editing (influence measured along mesh edges instead of
	 * straight-line, so the halo never leaps to unconnected geometry).  Proportional editing itself stays
	 * as it is: while it is off the flag is what the next toggle brings back (Blender's rule - changing a
	 * setting never switches the tool on).  Confirms either way with a near-cursor notice.
	 */
	override fun toggleProportionalConnected() {
		val updated = mutableProportionalSettings.value.let { settings -> settings.copy(connectedOnly = !settings.connectedOnly) }
		applyProportionalSettings(updated)
		notify(
			if (updated.connectedOnly) "notice.proportional.connected.on" else "notice.proportional.connected.off",
			NoticePlacement.NearCursor,
		)
	}

	/**
	 * Sets Connected Only outright, silently: the control that calls this shows the flag itself.
	 * Proportional editing itself stays as it is.
	 *
	 * @param Boolean connectedOnly Whether influence spreads only along mesh edges.
	 */
	override fun setProportionalConnected(connectedOnly: Boolean) {
		applyProportionalSettings(mutableProportionalSettings.value.copy(connectedOnly = connectedOnly))
	}

	/**
	 * Selects the proportional falloff curve.  Proportional editing itself stays as it is: while it is off
	 * the curve is what the next toggle brings back, and the header chip's curve glyph shows it.
	 *
	 * @param ProportionalFalloff falloff The falloff curve the influence weights follow.
	 */
	override fun setProportionalFalloff(falloff: ProportionalFalloff) {
		applyProportionalSettings(mutableProportionalSettings.value.copy(falloff = falloff))
	}

	/**
	 * Sets the proportional influence radius, clamped to the allowed range.  Proportional editing itself
	 * stays as it is: while it is off the radius is what the next toggle brings back.
	 *
	 * @param Float radiusWorld The influence radius in world units (canvas px).
	 */
	override fun setProportionalRadius(radiusWorld: Float) {
		applyProportionalSettings(mutableProportionalSettings.value.copy(radiusWorld = clampProportionalRadius(radiusWorld)))
	}

	/**
	 * Stores a changed proportional configuration, and makes it the live state only while proportional
	 * editing is on - the one rule every setting write follows, so no setter can switch the tool on.
	 *
	 * @param ProportionalEditState settings The configuration to store.
	 */
	private fun applyProportionalSettings(settings: ProportionalEditState) {
		mutableProportionalSettings.value = settings

		if (mutableProportionalEdit.value != null) {
			mutableProportionalEdit.value = settings
		}
	}

	/**
	 * Sets proportional editing outright - on with [state] (its radius clamped), or off with null -
	 * silently, and remembering the configuration a later toggle restores.  The operation settings
	 * strip's write-back: the proportional rows of an adjusted transform become the state the next
	 * gesture starts from, and the strip's rows are their own confirmation, so no notice fires.
	 *
	 * @param ProportionalEditState? state The state to set, or null to turn proportional editing off.
	 */
	override fun setProportionalEdit(state: ProportionalEditState?) {
		if (state == null) {
			mutableProportionalEdit.value = null

			return
		}

		val clamped = state.copy(radiusWorld = clampProportionalRadius(state.radiusWorld))
		mutableProportionalSettings.value = clamped
		mutableProportionalEdit.value = clamped
	}

	/**
	 * Sets the control [parameterId] shows, or puts it back on the preference; a write that changes nothing publishes
	 * nothing.
	 *
	 * @param ParameterId       parameterId The parameter, or a pair's horizontal member.
	 * @param ParameterControl? control     The control to show, or null to follow the preference.
	 */
	override fun setParameterControl(parameterId: ParameterId, control: ParameterControl?) {
		val controls = mutableParameterControls.value

		if (controls[parameterId] == control) {
			return
		}

		mutableParameterControls.value = if (control == null) controls - parameterId else controls + (parameterId to control)
	}

	/**
	 * Sets the weight Assign gives, held to 0 through 1.
	 *
	 * @param Float weight The weight.
	 */
	override fun setVertexGroupWeight(weight: Float) {
		if (weight.isNaN()) {
			return
		}

		mutableVertexGroupWeight.value = weight.coerceIn(0f, 1f)
	}

	/**
	 * Turns Auto Normalize on or off.
	 *
	 * @param Boolean autoNormalize Whether weight edits keep bone weights summing to 1.
	 */
	override fun setAutoNormalize(autoNormalize: Boolean) {
		mutableAutoNormalize.value = autoNormalize
	}

	/**
	 * Makes [group] the active vertex group of [drawableId].
	 *
	 * @param DrawableId     drawableId The drawable.
	 * @param VertexGroupRef group      The group to make active.
	 */
	override fun setActiveVertexGroup(drawableId: DrawableId, group: VertexGroupRef) {
		setVertexGroupState(drawableId) { state -> state.copy(active = group) }
	}

	/**
	 * Sets which of [drawableId]'s vertex groups are locked.
	 *
	 * @param DrawableId      drawableId The drawable.
	 * @param Set<DeformerId> locked     The deformers whose groups are locked.
	 */
	override fun setLockedVertexGroups(drawableId: DrawableId, locked: Set<DeformerId>) {
		setVertexGroupState(drawableId) { state -> state.copy(locked = locked) }
	}

	/**
	 * Rewrites what is remembered for one drawable's vertex groups.  A rewrite that changes nothing gives a map equal
	 * to the one held, which the flow drops.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @param Function   rewrite    Gives the new state from the one remembered, or from an empty one.
	 */
	private fun setVertexGroupState(drawableId: DrawableId, rewrite: (VertexGroupState) -> VertexGroupState) {
		val states = mutableVertexGroups.value

		mutableVertexGroups.value = states + (drawableId to rewrite(states[drawableId] ?: VertexGroupState()))
	}

	/**
	 * Puts [parameterId] on a controller slot, or takes it off; a write that changes nothing publishes nothing.
	 *
	 * @param ParameterId parameterId The parameter.
	 * @param Int?        slot        The slot, 1 to [CONTROLLER_SLOT_COUNT], or null for none.
	 */
	override fun setControllerSlot(parameterId: ParameterId, slot: Int?) {
		require(slot == null || slot in 1..CONTROLLER_SLOT_COUNT) { "No controller slot $slot" }

		val slots = mutableControllerSlots.value

		if (slots[parameterId] == slot) {
			return
		}

		mutableControllerSlots.value = if (slot == null) slots - parameterId else slots + (parameterId to slot)
	}

	/**
	 * Lays a saved session's tool state in, silently: the cursors, the pivot mode, the depth rotation's pivot depth and
	 * surface, proportional editing with the configuration it would re-enable with, the parameters' controls and
	 * controller slots, and the weight tools' settings.  Called once, as the session is built, so nothing here is a
	 * gesture and nothing here posts a notice.
	 *
	 * @param SessionViewState viewState The saved state, already fitted to the model.
	 */
	fun seed(viewState: SessionViewState) {
		mutableCursor2d.value = viewState.cursor2d
		mutableUvCursor.value = viewState.uvCursor
		mutablePivotMode.value = viewState.pivotMode
		mutablePivotDepth.value = clampPivotDepth(viewState.pivotDepth)
		mutableDepthSurface.value = viewState.depthSurface
		viewState.proportionalSettings?.let { settings ->
			mutableProportionalSettings.value = settings.copy(radiusWorld = clampProportionalRadius(settings.radiusWorld))
		}
		mutableProportionalEdit.value = mutableProportionalSettings.value.takeIf { viewState.proportionalEnabled }
		mutableParameterControls.value = viewState.parameterControls
		setVertexGroupWeight(viewState.vertexGroupWeight)
		mutableAutoNormalize.value = viewState.autoNormalize
		mutableVertexGroups.value = viewState.vertexGroups
		mutableControllerSlots.value = viewState.controllerSlots
	}
}

/**
 * The message key of the notice naming [surface] as T's cycle lands on it.
 *
 * @param DepthSurface surface The surface the cycle landed on.
 * @return String The notice's message key.
 */
private fun depthSurfaceNoticeKey(surface: DepthSurface): String =
	when (surface) {
		DepthSurface.Unchanged -> "notice.depthSurface.unchanged"
		DepthSurface.Flat -> "notice.depthSurface.flat"
		DepthSurface.Cylinder -> "notice.depthSurface.cylinder"
		DepthSurface.Sphere -> "notice.depthSurface.sphere"
	}