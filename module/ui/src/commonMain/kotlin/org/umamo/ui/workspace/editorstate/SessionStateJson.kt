package org.umamo.ui.workspace.editorstate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.edit.CONTROLLER_SLOT_COUNT
import org.umamo.edit.Cursor2d
import org.umamo.edit.DEFAULT_PROPORTIONAL_EDIT_STATE
import org.umamo.edit.DEFAULT_VERTEX_GROUP_WEIGHT
import org.umamo.edit.DepthSurface
import org.umamo.edit.EditorMode
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.ParameterControl
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Pose
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SessionViewState
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.UvCursor
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.VertexGroupState
import org.umamo.edit.modifier.toModifierOwner
import org.umamo.edit.modifier.toSelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.modifiersByOwner
import org.umamo.ui.viewport.falloffNamed
import org.umamo.ui.viewport.falloffWireName

/*
 * Serialization for the editor entry's session block (docs/format/UMA.md §7.4).  Read tolerantly and
 * written with every known member named (UMA §7.1, §7.5).  Ids are validated and pose values clamped
 * later when the session opens (SessionViewState.fittedTo).
 */

/** The root member holding the session block (UMA §7.2). */
const val EDITOR_STATE_SESSION: String = "session"

/** The name an active vertex group has in the session block when it is the parent's share (UMA §7.4). */
private const val PARENT_SHARE_WIRE_NAME: String = "parent"

/** The proportional configuration a session starts with, which a save leaves out while proportional editing is off. */
private val DEFAULT_PROPORTIONAL_SETTINGS: ProportionalEditState = DEFAULT_PROPORTIONAL_EDIT_STATE

/**
 * The session block for a save.
 *
 * @param SessionViewState viewState The session's state as gathered.
 * @param Pose             pose      The session's pose as gathered.
 * @param PuppetModel      model     The model being saved, whose parameter defaults decide which pose values deviate.
 * @return JsonObject The block, every known member named.
 */
fun sessionStateJson(viewState: SessionViewState, pose: Pose, model: PuppetModel): JsonObject =
	buildJsonObject {
		// UMA §7.4: `pose` lists each parameter away from its default, in the model's parameter order.
		val posed =
			model.parameters.mapNotNull { parameter ->
				val value = pose[parameter.id]?.takeIf { posedValue -> posedValue.isFinite() && posedValue != parameter.default } ?: return@mapNotNull null
				buildJsonObject {
					put("parameter", JsonPrimitive(parameter.id.raw))
					put("value", JsonPrimitive(value))
				}
			}
		put("pose", if (posed.isEmpty()) JsonNull else JsonArray(posed))
		put(
			"selection",
			if (viewState.selection.isEmpty) {
				JsonNull
			} else {
				buildJsonObject {
					put("targets", JsonArray(viewState.selection.targets.map { target -> JsonPrimitive(objectReferenceOf(target)) }))
					put("active", JsonPrimitive(viewState.selection.active?.let(::objectReferenceOf)))
				}
			},
		)
		put(
			"parameterSelection",
			if (viewState.parameterSelection.isEmpty) {
				JsonNull
			} else {
				buildJsonObject {
					put("ids", JsonArray(viewState.parameterSelection.ids.map { parameterId -> JsonPrimitive(parameterId.raw) }))
					put("active", JsonPrimitive(viewState.parameterSelection.active?.raw))
				}
			},
		)
		put("mode", if (viewState.mode == EditorMode.Object) JsonNull else JsonPrimitive(modeWireName(viewState.mode)))
		put("selectMode", if (viewState.selectMode == MeshSelectMode.Vertex) JsonNull else JsonPrimitive(selectModeWireName(viewState.selectMode)))
		put("cursor2d", viewState.cursor2d?.let { cursor -> floatPairOrNull(cursor.worldX, cursor.worldZ) } ?: JsonNull)
		put("uvCursor", viewState.uvCursor?.let { cursor -> floatPairOrNull(cursor.u, cursor.v) } ?: JsonNull)
		put("pivot", if (viewState.pivotMode == TransformPivotMode.MedianPoint) JsonNull else JsonPrimitive(pivotWireName(viewState.pivotMode)))
		put(
			"proportional",
			viewState.proportionalSettings?.takeIf { settings -> viewState.proportionalEnabled || settings != DEFAULT_PROPORTIONAL_SETTINGS }?.let { settings ->
				buildJsonObject {
					put("enabled", if (viewState.proportionalEnabled) JsonPrimitive(true) else JsonNull)
					put("falloff", JsonPrimitive(falloffWireName(settings.falloff)))
					put("radius", JsonPrimitive(settings.radiusWorld))
					put("connectedOnly", if (settings.connectedOnly) JsonPrimitive(true) else JsonNull)
				}
			} ?: JsonNull,
		)
		// UMA §7.4: `depthRotation` - the depth rotation's pivot depth and surface, left out at the defaults.
		put(
			"depthRotation",
			if (viewState.pivotDepth == 0f && viewState.depthSurface == DepthSurface.Unchanged) {
				JsonNull
			} else {
				buildJsonObject {
					put("depth", if (viewState.pivotDepth == 0f) JsonNull else JsonPrimitive(viewState.pivotDepth))
					put("surface", if (viewState.depthSurface == DepthSurface.Unchanged) JsonNull else JsonPrimitive(depthSurfaceWireName(viewState.depthSurface)))
				}
			},
		)
		// UMA §7.4: `parameterControls` lists each parameter, or pair by its horizontal member, set to a control of
		// its own, in the model's parameter order, so an entry whose parameter was deleted is not written.
		val controlled =
			model.parameters.mapNotNull { parameter ->
				val control = viewState.parameterControls[parameter.id] ?: return@mapNotNull null
				buildJsonObject {
					put("parameter", JsonPrimitive(parameter.id.raw))
					put("control", JsonPrimitive(parameterControlWireName(control)))
				}
			}
		put("parameterControls", if (controlled.isEmpty()) JsonNull else JsonArray(controlled))
		// UMA §7.4: `weights` - the weight tools' settings, left out at the defaults.  `groups` lists each drawable with
		// an active group or a lock that names a group it has, in the model's drawable order.
		val groups = model.drawables.mapNotNull { drawable -> vertexGroupsJsonOrNull(drawable, viewState.vertexGroups[drawable.id]) }
		put(
			"weights",
			if (viewState.vertexGroupWeight == DEFAULT_VERTEX_GROUP_WEIGHT && viewState.autoNormalize && groups.isEmpty()) {
				JsonNull
			} else {
				buildJsonObject {
					put("weight", if (viewState.vertexGroupWeight == DEFAULT_VERTEX_GROUP_WEIGHT) JsonNull else JsonPrimitive(viewState.vertexGroupWeight))
					put("autoNormalize", if (viewState.autoNormalize) JsonNull else JsonPrimitive(false))
					put("groups", if (groups.isEmpty()) JsonNull else JsonArray(groups))
				}
			},
		)
		// UMA §7.4: `controllerSlots` lists each parameter on a controller slot, in the model's parameter order, so an
		// entry whose parameter was deleted is not written.
		val slotted =
			model.parameters.mapNotNull { parameter ->
				val slot = viewState.controllerSlots[parameter.id] ?: return@mapNotNull null
				buildJsonObject {
					put("parameter", JsonPrimitive(parameter.id.raw))
					put("slot", JsonPrimitive(slot))
				}
			}
		put("controllerSlots", if (slotted.isEmpty()) JsonNull else JsonArray(slotted))
		// UMA §7.4: `activeModifiers` lists each object whose active modifier is not its first, which is the one an object
		// without an entry gets.
		val activeModifiers =
			model.modifiersByOwner().mapNotNull { (owner, modifiers) ->
				val active = viewState.activeModifiers[owner]?.takeIf { modifierId -> modifiers.drop(1).any { modifier -> modifier.id == modifierId } } ?: return@mapNotNull null
				buildJsonObject {
					put("object", JsonPrimitive(objectReferenceOf(owner.toSelectionTarget())))
					put("modifier", JsonPrimitive(active.raw))
				}
			}
		put("activeModifiers", if (activeModifiers.isEmpty()) JsonNull else JsonArray(activeModifiers))
	}

/**
 * Serializes a drawable's entry for `weights.groups` (UMA §7.4), or null if no remembered active group
 * or lock matches a group the drawable has.
 *
 * @param Drawable          drawable The drawable.
 * @param VertexGroupState? state    Remembered weight-tool state, or null.
 * @return JsonObject? The entry, or null.
 */
private fun vertexGroupsJsonOrNull(drawable: Drawable, state: VertexGroupState?): JsonObject? {
	if (state == null) {
		return null
	}

	val groupDeformers = drawable.skin?.influences.orEmpty().map { influence -> influence.deformerId }
	val active =
		when (val group = state.active) {
			null -> null
			VertexGroupRef.ParentShare -> PARENT_SHARE_WIRE_NAME
			is VertexGroupRef.OfDeformer -> group.deformerId.takeIf { deformerId -> deformerId in groupDeformers }?.let { deformerId -> objectReferenceOf(SelectionTarget.Deformer(deformerId)) }
		}
	val locked = groupDeformers.filter { deformerId -> deformerId in state.locked }

	if (active == null && locked.isEmpty()) {
		return null
	}

	return buildJsonObject {
		put("drawable", JsonPrimitive(drawable.id.raw))
		put("active", JsonPrimitive(active))
		put("locked", if (locked.isEmpty()) JsonNull else JsonArray(locked.map { deformerId -> JsonPrimitive(deformerId.raw) }))
	}
}

/**
 * The session state a document was saved with, or null when it saved none.
 *
 * @param JsonObject? tree The session block as the file held it, or null.
 * @return SessionViewState? The state, not yet fitted to any model.
 */
fun sessionViewStateOf(tree: JsonObject?): SessionViewState? {
	if (tree == null) {
		return null
	}

	val selection = tree["selection"] as? JsonObject
	val targets = selection?.let { block -> stringListOf(block, "targets") }.orEmpty().mapNotNullTo(LinkedHashSet(), ::selectionTargetOf)
	val parameterSelection = tree["parameterSelection"] as? JsonObject
	val parameterIds = parameterSelection?.let { block -> stringListOf(block, "ids") }.orEmpty().mapTo(LinkedHashSet(), ::ParameterId)
	val proportional = tree["proportional"] as? JsonObject
	val depthRotation = tree["depthRotation"] as? JsonObject
	val weights = tree["weights"] as? JsonObject

	return SessionViewState(
		selection = Selection(targets, selection?.let { block -> stringOf(block, "active") }?.let(::selectionTargetOf)),
		parameterSelection = ParameterSelection(parameterIds, parameterSelection?.let { block -> stringOf(block, "active") }?.let(::ParameterId)),
		mode = stringOf(tree, "mode")?.let { wireName -> EditorMode.entries.firstOrNull { mode -> modeWireName(mode) == wireName } } ?: EditorMode.Object,
		selectMode = stringOf(tree, "selectMode")?.let { wireName -> MeshSelectMode.entries.firstOrNull { mode -> selectModeWireName(mode) == wireName } } ?: MeshSelectMode.Vertex,
		cursor2d = floatListOf(tree, "cursor2d", 2)?.let { (worldX, worldZ) -> Cursor2d(worldX, worldZ) },
		uvCursor = floatListOf(tree, "uvCursor", 2)?.let { (u, v) -> UvCursor(u, v) },
		pivotMode = stringOf(tree, "pivot")?.let { wireName -> TransformPivotMode.entries.firstOrNull { mode -> pivotWireName(mode) == wireName } } ?: TransformPivotMode.MedianPoint,
		pivotDepth = depthRotation?.let { block -> finiteFloatOf(block["depth"]) } ?: 0f,
		depthSurface =
			depthRotation?.let { block -> stringOf(block, "surface") }?.let { wireName -> DepthSurface.entries.firstOrNull { surface -> depthSurfaceWireName(surface) == wireName } }
				?: DepthSurface.Unchanged,
		proportionalEnabled = proportional?.let { block -> booleanOf(block, "enabled") } ?: false,
		proportionalSettings =
			proportional?.let { block ->
				ProportionalEditState(
					falloff = stringOf(block, "falloff")?.let(::falloffNamed) ?: DEFAULT_PROPORTIONAL_SETTINGS.falloff,
					radiusWorld = finiteFloatOf(block["radius"])?.takeIf { radius -> radius > 0f } ?: DEFAULT_PROPORTIONAL_SETTINGS.radiusWorld,
					connectedOnly = booleanOf(block, "connectedOnly") ?: false,
				)
			},
		parameterControls = parameterControlsOf(tree),
		vertexGroupWeight = weights?.let { block -> finiteFloatOf(block["weight"]) } ?: DEFAULT_VERTEX_GROUP_WEIGHT,
		autoNormalize = weights?.let { block -> booleanOf(block, "autoNormalize") } ?: true,
		vertexGroups = weights?.let(::vertexGroupsOf).orEmpty(),
		controllerSlots = controllerSlotsOf(tree),
		activeModifiers = activeModifiersOf(tree),
	)
}

/**
 * Parses per-drawable weight-tool state from `weights.groups` (UMA §7.4).  Invalid entries are skipped
 * (UMA §7.1) and later entries for the same drawable win.
 *
 * @param JsonObject weights The `weights` member from the file.
 * @return Map The remembered groups, empty if none were saved.
 */
private fun vertexGroupsOf(weights: JsonObject): Map<DrawableId, VertexGroupState> {
	val entries = weights["groups"] as? JsonArray ?: return emptyMap()
	val states = LinkedHashMap<DrawableId, VertexGroupState>()

	for (entry in entries) {
		val block = entry as? JsonObject ?: continue
		val drawableId = stringOf(block, "drawable") ?: continue
		val reference = stringOf(block, "active")
		val active =
			if (reference == PARENT_SHARE_WIRE_NAME) {
				VertexGroupRef.ParentShare
			} else {
				(reference?.let(::selectionTargetOf) as? SelectionTarget.Deformer)?.let { target -> VertexGroupRef.OfDeformer(target.id) }
			}
		states[DrawableId(drawableId)] = VertexGroupState(active, stringListOf(block, "locked").orEmpty().mapTo(LinkedHashSet(), ::DeformerId))
	}

	return states
}

/**
 * Parses per-parameter control overrides.  Invalid or unknown entries are skipped (UMA §7.1) and later
 * entries for the same parameter win.
 *
 * @param JsonObject tree The session block from the file.
 * @return Map The controls, empty if none were saved.
 */
private fun parameterControlsOf(tree: JsonObject): Map<ParameterId, ParameterControl> {
	val entries = tree["parameterControls"] as? JsonArray ?: return emptyMap()
	val controls = LinkedHashMap<ParameterId, ParameterControl>()

	for (entry in entries) {
		val block = entry as? JsonObject ?: continue
		val parameterId = stringOf(block, "parameter") ?: continue
		val control = stringOf(block, "control")?.let { wireName -> ParameterControl.entries.firstOrNull { control -> parameterControlWireName(control) == wireName } } ?: continue
		controls[ParameterId(parameterId)] = control
	}

	return controls
}

/**
 * Parses per-parameter controller slot assignments in 1..[CONTROLLER_SLOT_COUNT].  Invalid entries are
 * skipped (UMA §7.1) and later entries for the same parameter win.
 *
 * @param JsonObject tree The session block from the file.
 * @return Map The slots, empty if none were saved.
 */
private fun controllerSlotsOf(tree: JsonObject): Map<ParameterId, Int> {
	val entries = tree["controllerSlots"] as? JsonArray ?: return emptyMap()
	val slots = LinkedHashMap<ParameterId, Int>()

	for (entry in entries) {
		val block = entry as? JsonObject ?: continue
		val parameterId = stringOf(block, "parameter") ?: continue
		// UMA §7.4: `controllerSlots[].slot`, an integer from 1 to 20.
		val slot = intOf(block["slot"])?.takeIf { number -> number in 1..CONTROLLER_SLOT_COUNT } ?: continue
		slots[ParameterId(parameterId)] = slot
	}

	return slots
}

/**
 * Parses each object's active modifier.  Invalid entries are skipped (UMA §7.1) and later entries for the same object
 * win.
 *
 * @param JsonObject tree The session block from the file.
 * @return Map The active modifiers, empty if none were saved.
 */
private fun activeModifiersOf(tree: JsonObject): Map<ModifierOwner, ModifierId> {
	val entries = tree["activeModifiers"] as? JsonArray ?: return emptyMap()
	val active = LinkedHashMap<ModifierOwner, ModifierId>()

	for (entry in entries) {
		val block = entry as? JsonObject ?: continue
		val owner = stringOf(block, "object")?.let(::selectionTargetOf)?.toModifierOwner() ?: continue
		val modifierId = stringOf(block, "modifier") ?: continue
		active[owner] = ModifierId(modifierId)
	}

	return active
}

/**
 * Parses the saved pose by parameter id without clamping or validating against a model.
 *
 * @param JsonObject? tree The session block from the file, or null.
 * @return Map The saved values, empty if none were saved.
 */
fun savedPoseOf(tree: JsonObject?): Map<ParameterId, Float> {
	val entries = tree?.get("pose") as? JsonArray ?: return emptyMap()
	val pose = LinkedHashMap<ParameterId, Float>()

	for (entry in entries) {
		val block = entry as? JsonObject ?: continue
		val parameterId = stringOf(block, "parameter") ?: continue
		val value = finiteFloatOf(block["value"]) ?: continue
		pose[ParameterId(parameterId)] = value
	}

	return pose
}

/**
 * Two floats as the entry's pair form, or a JSON null when either is not finite (UMA §7.1).
 *
 * @param Float first  The first component.
 * @param Float second The second component.
 * @return JsonElement The pair, or null.
 */
private fun floatPairOrNull(first: Float, second: Float): JsonElement =
	if (first.isFinite() && second.isFinite()) JsonArray(listOf(JsonPrimitive(first), JsonPrimitive(second))) else JsonNull

/**
 * A selection target as an object reference (UMA §7.1): `part:`, `drawable:`, or `deformer:` plus the model's id.
 *
 * @param SelectionTarget target The target.
 * @return String The reference.
 */
internal fun objectReferenceOf(target: SelectionTarget): String =
	when (target) {
		is SelectionTarget.Part -> "part:${target.id.raw}"
		is SelectionTarget.Drawable -> "drawable:${target.id.raw}"
		is SelectionTarget.Deformer -> "deformer:${target.id.raw}"
	}

/**
 * The selection target an object reference names, or null for a reference of no known kind.
 *
 * @param String reference The reference.
 * @return SelectionTarget? The target.
 */
internal fun selectionTargetOf(reference: String): SelectionTarget? =
	when {
		reference.startsWith("part:") -> SelectionTarget.Part(PartId(reference.removePrefix("part:")))
		reference.startsWith("drawable:") -> SelectionTarget.Drawable(DrawableId(reference.removePrefix("drawable:")))
		reference.startsWith("deformer:") -> SelectionTarget.Deformer(DeformerId(reference.removePrefix("deformer:")))
		else -> null
	}

/**
 * An editor mode's name in the editor entry.
 *
 * @param EditorMode mode The mode.
 * @return String The wire name.
 */
private fun modeWireName(mode: EditorMode): String =
	// UMA §7.4: `mode`.
	when (mode) {
		EditorMode.Object -> "object"
		EditorMode.Edit -> "edit"
		EditorMode.Pose -> "pose"
	}

/**
 * A mesh select mode's name in the editor entry.
 *
 * @param MeshSelectMode mode The mode.
 * @return String The wire name.
 */
private fun selectModeWireName(mode: MeshSelectMode): String =
	// UMA §7.4: `selectMode`.
	when (mode) {
		MeshSelectMode.Vertex -> "vertex"
		MeshSelectMode.Edge -> "edge"
		MeshSelectMode.Face -> "face"
	}

/**
 * A pivot mode's name in the editor entry.
 *
 * @param TransformPivotMode mode The mode.
 * @return String The wire name.
 */
private fun pivotWireName(mode: TransformPivotMode): String =
	// UMA §7.4: `pivot`.
	when (mode) {
		TransformPivotMode.MedianPoint -> "medianPoint"
		TransformPivotMode.IndividualOrigins -> "individualOrigins"
		TransformPivotMode.ActiveElement -> "activeElement"
		TransformPivotMode.Cursor -> "cursor"
	}

/**
 * A depth surface's name in the editor entry.
 *
 * @param DepthSurface surface The surface.
 * @return String The wire name.
 */
private fun depthSurfaceWireName(surface: DepthSurface): String =
	// UMA §7.4: `depthRotation.surface`.
	when (surface) {
		DepthSurface.Unchanged -> "unchanged"
		DepthSurface.Flat -> "flat"
		DepthSurface.Cylinder -> "cylinder"
		DepthSurface.Sphere -> "sphere"
	}

/**
 * A parameter control's name in the editor entry.
 *
 * @param ParameterControl control The control.
 * @return String The wire name.
 */
private fun parameterControlWireName(control: ParameterControl): String =
	// UMA §7.4: `parameterControls[].control`.
	when (control) {
		ParameterControl.Slider -> "slider"
		ParameterControl.Dial -> "dial"
	}