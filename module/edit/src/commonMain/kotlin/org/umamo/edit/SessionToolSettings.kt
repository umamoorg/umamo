package org.umamo.edit

import kotlinx.coroutines.flow.StateFlow
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierOwner

/**
 * Persistent, un-snapshotted tool settings carried across mode switches and saved sessions: cursors,
 * pivot mode, proportional editing, parameter controls, controller slots, and weight-tool settings.
 * Seeded from [SessionViewState] at open; [EditorSession] exposes this surface by delegation.
 */
interface SessionToolSettings {
	/**
	 * The 2D cursor's world position, or null when unplaced.  Callers that need a point default to the
	 * world origin via [EditorSession.cursor2dOrWorldOrigin].
	 */
	val cursor2d: StateFlow<Cursor2d?>

	/**
	 * Places (or moves) the 2D cursor.
	 *
	 * @param Float worldX The cursor's new world-space x.
	 * @param Float worldZ The cursor's new world-space z (up).
	 */
	fun setCursor2d(worldX: Float, worldZ: Float)

	/** Clears the 2D cursor back to unplaced. */
	fun clearCursor2d()

	/**
	 * The UV editor's cursor in normalized atlas coordinates, or null when unplaced.  Used as the UV
	 * transform pivot in [TransformPivotMode.Cursor].
	 */
	val uvCursor: StateFlow<UvCursor?>

	/**
	 * Places (or moves) the UV editor's cursor.
	 *
	 * @param Float u The cursor's new normalized atlas u coordinate.
	 * @param Float v The cursor's new normalized atlas v coordinate.
	 */
	fun setUvCursor(u: Float, v: Float)

	/** Clears the UV editor's cursor back to unplaced. */
	fun clearUvCursor()

	/**
	 * Pivot anchor for modal Scale and Rotate operations.  Defaults to Median Point.
	 */
	val pivotMode: StateFlow<TransformPivotMode>

	/**
	 * Selects the transform pivot mode.
	 *
	 * @param TransformPivotMode mode The pivot mode the next transforms anchor on.
	 */
	fun setPivotMode(mode: TransformPivotMode)

	/**
	 * Pivot depth for depth rotations along world Y, in world px (positive into the screen).
	 * Remembered across gestures and updated by the Depth row or To Shape.
	 */
	val pivotDepth: StateFlow<Float>

	/**
	 * Sets the depth rotation's pivot depth, clamped to the Depth row's range.
	 *
	 * @param Float depthWorld The depth along world Y, in world px, positive into the screen.
	 */
	fun setPivotDepth(depthWorld: Float)

	/**
	 * Adjusted strip rows stored for [kind] when its [RowMemory] is [RowMemory.Session].  Not saved
	 * with the document.
	 *
	 * @param AdjustableOperationKind kind The operation.
	 * @return List<OperatorParameter> The stored rows, empty before the first adjustment.
	 */
	fun adjustedRows(kind: AdjustableOperationKind): List<OperatorParameter>

	/**
	 * Merges [rows] into the stored adjusted rows for [kind].
	 *
	 * @param AdjustableOperationKind kind The operation.
	 * @param List<OperatorParameter> rows The rows.
	 */
	fun keepAdjustedRows(kind: AdjustableOperationKind, rows: List<OperatorParameter>)

	/**
	 * Starting depth surface for rotations about X or Z (see [DepthSurface]).  Updated by cycling with
	 * T, the strip's Surface row, or To Shape (which resets it to Unchanged).
	 */
	val depthSurface: StateFlow<DepthSurface>

	/**
	 * Sets the depth surface outright, silently.
	 *
	 * @param DepthSurface surface The surface the next depth rotation lays the points over.
	 */
	fun setDepthSurface(surface: DepthSurface)

	/**
	 * Advances the depth surface through Unchanged, Flat, Cylinder, and Sphere, optionally posting a
	 * near-cursor notice.
	 *
	 * @param Boolean announce True to post the notice.
	 */
	fun cycleDepthSurface(announce: Boolean)

	/**
	 * Proportional editing state (falloff, radius, and connected flag), or null when disabled.
	 */
	val proportionalEdit: StateFlow<ProportionalEditState?>

	/**
	 * Active proportional configuration when enabled, or the remembered configuration that the next
	 * toggle restores.
	 */
	val proportionalSettings: StateFlow<ProportionalEditState>

	/**
	 * Toggles proportional editing on or off, restoring the remembered settings and posting a
	 * near-cursor notice.
	 */
	fun toggleProportionalEdit()

	/**
	 * Toggles Connected Only for proportional editing without enabling or disabling the tool itself,
	 * posting a near-cursor notice.
	 */
	fun toggleProportionalConnected()

	/**
	 * Sets Connected Only silently without enabling or disabling proportional editing.
	 *
	 * @param Boolean connectedOnly Whether influence spreads only along mesh edges.
	 */
	fun setProportionalConnected(connectedOnly: Boolean)

	/**
	 * Selects the proportional falloff curve without enabling or disabling proportional editing.
	 *
	 * @param ProportionalFalloff falloff The falloff curve the influence weights follow.
	 */
	fun setProportionalFalloff(falloff: ProportionalFalloff)

	/**
	 * Sets the clamped proportional influence radius without enabling or disabling proportional editing.
	 *
	 * @param Float radiusWorld The influence radius in world units (canvas px).
	 */
	fun setProportionalRadius(radiusWorld: Float)

	/**
	 * Sets proportional editing outright and silently (used for operation-strip write-back).
	 *
	 * @param ProportionalEditState? state The state to set, or null to turn proportional editing off.
	 */
	fun setProportionalEdit(state: ProportionalEditState?)

	/**
	 * Per-parameter control override (or keyed by the horizontal member for linked pairs).  Entries
	 * outlive deleted parameters so undo finds them, and their ids stay reserved in
	 * [claimedParameterIds].
	 */
	val parameterControls: StateFlow<Map<ParameterId, ParameterControl>>

	/**
	 * Sets the control [parameterId] shows, or puts it back on the preference.
	 *
	 * @param ParameterId       parameterId The parameter, or a pair's horizontal member.
	 * @param ParameterControl? control     The control to show, or null to follow the preference.
	 */
	fun setParameterControl(parameterId: ParameterId, control: ParameterControl?)

	/**
	 * Weight given by Assign (0 to 1), shared between the Vertex Groups panel and the operation strip.
	 */
	val vertexGroupWeight: StateFlow<Float>

	/**
	 * Sets the weight Assign gives, held to 0 through 1.  A value that is not a number is ignored.
	 *
	 * @param Float weight The weight.
	 */
	fun setVertexGroupWeight(weight: Float)

	/**
	 * Whether weight edits scale other unlocked bone weights to sum to 1 (defaults to true).  When false, weights are
	 * only scaled down if the sum would exceed 1, and the parent absorbs the difference.
	 */
	val autoNormalize: StateFlow<Boolean>

	/**
	 * Turns Auto Normalize on or off, silently.
	 *
	 * @param Boolean autoNormalize Whether weight edits keep bone weights summing to 1.
	 */
	fun setAutoNormalize(autoNormalize: Boolean)

	/**
	 * Per-drawable active and locked vertex groups (see [VertexGroupState]).  Not snapshotted or marked dirty.
	 */
	val vertexGroups: StateFlow<Map<DrawableId, VertexGroupState>>

	/**
	 * Makes [group] the vertex group the weight tools act on for [drawableId]; a write that changes nothing publishes
	 * nothing.
	 *
	 * @param DrawableId     drawableId The drawable.
	 * @param VertexGroupRef group      The group to make active.
	 */
	fun setActiveVertexGroup(drawableId: DrawableId, group: VertexGroupRef)

	/**
	 * Sets which of [drawableId]'s vertex groups are locked, by their deformers; a write that changes nothing
	 * publishes nothing.
	 *
	 * @param DrawableId      drawableId The drawable.
	 * @param Set<DeformerId> locked     The deformers whose groups are locked.
	 */
	fun setLockedVertexGroups(drawableId: DrawableId, locked: Set<DeformerId>)

	/**
	 * The modifier last made active on each object.  Entries outlive removed modifiers so undo finds them, and a reader
	 * checks that the object still has the modifier.  Not snapshotted or marked dirty.
	 */
	val activeModifiers: StateFlow<Map<ModifierOwner, ModifierId>>

	/**
	 * Makes a modifier its object's active one; a write that changes nothing publishes nothing.
	 *
	 * @param ModifierOwner owner      The object that holds it.
	 * @param ModifierId    modifierId The modifier.
	 */
	fun setActiveModifier(owner: ModifierOwner, modifierId: ModifierId)

	/**
	 * Controller slot per parameter (1 to [CONTROLLER_SLOT_COUNT]).  Entries outlive deleted parameters
	 * so undo finds them, and their ids stay reserved in [claimedParameterIds].
	 */
	val controllerSlots: StateFlow<Map<ParameterId, Int>>

	/**
	 * Puts [parameterId] on a controller slot, or takes it off the one it follows.
	 *
	 * @param ParameterId parameterId The parameter.
	 * @param Int?        slot        The slot, 1 to [CONTROLLER_SLOT_COUNT], or null for none.
	 */
	fun setControllerSlot(parameterId: ParameterId, slot: Int?)

	/**
	 * Parameter ids reserved because they hold a control override or controller slot entry.  New
	 * parameters skip these ids so they do not inherit entries waiting for an undo.
	 */
	val claimedParameterIds: Set<ParameterId>
}