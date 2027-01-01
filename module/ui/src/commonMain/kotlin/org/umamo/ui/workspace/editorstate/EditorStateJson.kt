package org.umamo.ui.workspace.editorstate

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import org.umamo.ui.viewport.CameraSurface

/*
 * Helpers for reading and writing the editor state entry (docs/format/UMA.md §7).  Readers return null
 * for missing, mistyped, or out-of-range members so callers keep their defaults (UMA §7.1).  Writers emit
 * every member, using JSON null for default values so merge patches can revert prior overrides (UMA §7.5).
 *
 * See SessionStateJson.kt for the session block and AreaViewStates.kt for per-area blocks.
 */

/** The root member holding each area's block, keyed by area id (UMA §7.2). */
const val EDITOR_STATE_AREAS: String = "areas"

/** An area block's cameras member, holding a `[centerX, centerY, zoom]` per surface the area has shown (UMA §7.3). */
internal const val AREA_CAMERAS_MEMBER: String = "cameras"

/** The member of a work surface's block holding whether the area shows its toolbar, once the rigger chose (UMA §7.3). */
internal const val TOOLBAR_MEMBER: String = "toolbar"

/**
 * A camera surface's name in an area block's `cameras`.
 *
 * @param CameraSurface surface The surface.
 * @return String The wire name.
 */
internal fun cameraSurfaceWireName(surface: CameraSurface): String =
	// UMA §7.3: `cameras`.
	when (surface) {
		CameraSurface.Viewport -> "viewport"
		CameraSurface.Uv -> "uv"
	}

/**
 * The strings of the array at [memberName], or null when the member is absent or not an array.  An element that
 * is not a string is skipped.
 *
 * @param JsonObject tree       The object holding the member.
 * @param String     memberName The member's name.
 * @return List<String>? The strings, or null.
 */
internal fun stringListOf(tree: JsonObject, memberName: String): List<String>? =
	(tree[memberName] as? JsonArray)?.mapNotNull { element -> (element as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }

/**
 * The string at [memberName], or null when the member is absent or not a string.
 *
 * @param JsonObject tree       The object holding the member.
 * @param String     memberName The member's name.
 * @return String? The string, or null.
 */
internal fun stringOf(tree: JsonObject, memberName: String): String? = (tree[memberName] as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content

/**
 * The boolean at [memberName], or null when the member is absent or not a boolean.
 *
 * @param JsonObject tree       The object holding the member.
 * @param String     memberName The member's name.
 * @return Boolean? The boolean, or null.
 */
internal fun booleanOf(tree: JsonObject, memberName: String): Boolean? = (tree[memberName] as? JsonPrimitive)?.takeIf { primitive -> !primitive.isString }?.booleanOrNull

/**
 * The finite float [element] holds, or null when it is not a number, or is a NaN or an infinity.
 *
 * @param JsonElement? element The element.
 * @return Float? The float, or null.
 */
internal fun finiteFloatOf(element: JsonElement?): Float? = (element as? JsonPrimitive)?.takeIf { primitive -> !primitive.isString }?.floatOrNull?.takeIf { value -> value.isFinite() }

/**
 * The integer [element] holds, or null when it is not one.
 *
 * @param JsonElement? element The element.
 * @return Int? The integer, or null.
 */
internal fun intOf(element: JsonElement?): Int? = (element as? JsonPrimitive)?.takeIf { primitive -> !primitive.isString }?.intOrNull

/**
 * The array at [memberName] as exactly [size] finite floats, or null when the member is absent, not an array, of
 * another length, or holds anything that is not a finite number.
 *
 * @param JsonObject tree       The object holding the member.
 * @param String     memberName The member's name.
 * @param Int        size       The length the array must have.
 * @return List<Float>? The floats, or null.
 */
internal fun floatListOf(tree: JsonObject, memberName: String, size: Int): List<Float>? {
	val elements = tree[memberName] as? JsonArray ?: return null

	if (elements.size != size) {
		return null
	}

	val floats = elements.mapNotNull(::finiteFloatOf)

	return floats.takeIf { kept -> kept.size == size }
}

/**
 * [values] as a JSON array of strings in a stable order, or a JSON null when there are none - the form an id
 * collection takes in the entry (UMA §7.1), sorted so the same state always writes the same bytes.
 *
 * @param Collection<String> values The ids.
 * @return JsonElement The array, or null.
 */
internal fun stringArrayOrNull(values: Collection<String>): JsonElement = if (values.isEmpty()) JsonNull else JsonArray(values.sorted().map(::JsonPrimitive))

/**
 * A fold map's deviations from its default rule, as the pair of arrays the entry holds: the ids opened against
 * the default and the ids closed against it.  An id whose recorded state equals its default is no deviation and
 * is left out.
 *
 * @param Map      states      Each recorded node's open state.
 * @param Function defaultOpen Whether an id is open when nothing is recorded for it.
 * @return Pair The opened ids, then the closed ones, each as [stringArrayOrNull] writes them.
 */
internal fun foldDeviationsOf(states: Map<String, Boolean>, defaultOpen: (String) -> Boolean): Pair<JsonElement, JsonElement> {
	val opened = states.filter { (nodeId, open) -> open && !defaultOpen(nodeId) }.keys
	val closed = states.filter { (nodeId, open) -> !open && defaultOpen(nodeId) }.keys

	return stringArrayOrNull(opened) to stringArrayOrNull(closed)
}

/**
 * Writes a fold map verbatim as a pair of open and closed id arrays.  Use instead of [foldDeviationsOf]
 * when recorded entries should be preserved even if they match defaults.
 *
 * @param Map      states Each recorded node's open state.
 * @param Function idOf   Maps a node to its id in the entry.
 * @return Pair The open ids, then the closed ones, each as [stringArrayOrNull] writes them.
 */
internal fun <NodeT> recordedFoldsOf(states: Map<NodeT, Boolean>, idOf: (NodeT) -> String): Pair<JsonElement, JsonElement> =
	stringArrayOrNull(states.filterValues { open -> open }.keys.map(idOf)) to stringArrayOrNull(states.filterValues { open -> !open }.keys.map(idOf))

/**
 * Encodes a width as a JSON null when equal to [default], or its value in density-independent pixels.
 *
 * @param Dp value   The width.
 * @param Dp default The width an untouched state has.
 * @return JsonElement The member value.
 */
internal fun dpOrNull(value: Dp, default: Dp): JsonElement = if (value == default) JsonNull else JsonPrimitive(value.value)

/**
 * Returns the positive finite width [element] holds, clamped to [min]..[max], or null if invalid.
 *
 * @param JsonElement? element The element.
 * @param Dp           min     Minimum allowed width.
 * @param Dp           max     Maximum allowed width.
 * @return Dp? The clamped width, or null.
 */
internal fun positiveDpOf(element: JsonElement?, min: Dp, max: Dp): Dp? = finiteFloatOf(element)?.takeIf { value -> value > 0f }?.dp?.coerceIn(min, max)

/**
 * Lays a saved fold state into [states]: what was recorded goes, the opened ids are open, and the closed ids are
 * closed.
 *
 * @param MutableMap states     The fold map to fill.
 * @param JsonObject tree       The object holding the two arrays.
 * @param String     openedName The member naming the opened ids.
 * @param String     closedName The member naming the closed ids.
 */
internal fun restoreFoldStates(states: MutableMap<String, Boolean>, tree: JsonObject, openedName: String, closedName: String) {
	states.clear()
	stringListOf(tree, openedName)?.forEach { nodeId -> states[nodeId] = true }
	stringListOf(tree, closedName)?.forEach { nodeId -> states[nodeId] = false }
}