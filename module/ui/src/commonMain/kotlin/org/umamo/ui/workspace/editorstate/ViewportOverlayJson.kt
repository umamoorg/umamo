package org.umamo.ui.workspace.editorstate

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.render.ZeroWeights
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.OverlayOpacity
import org.umamo.ui.viewport.OverlaySetting
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.OverlayZeroWeights
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.overlaySettingsFor

/*
 * The `overlays` member of a work surface's block, the `viewport` or `uv` member of an area block
 * (docs/format/UMA.md § 7.3): how an area's ViewportOverlayState is written into the editor state and read
 * back, beside the other editor-state serializers.  Both hosts - the 2D viewport's block and the UV
 * editor's - write the one shape, so the two surfaces stay one format.  Extension functions rather than
 * members of the state, since the viewport root does not import this package.
 */

/** The member name a work surface's block (an area block's `viewport` or `uv` member) holds its overlay settings under (UMA § 7.3). */
internal const val OVERLAYS_MEMBER = "overlays"

/**
 * This state as its surface block's `overlays` member: a JSON null while every setting sits at its default and
 * the grid follows the application, else an object naming EVERY key the surface uses - the setting's value where
 * it deviates, a JSON null where it does not, and the area's own grid under `gridGeometry` or a null while it
 * follows.  Naming every key is what lets a setting go back to its default in the file: the entry is saved as a
 * merge patch (UMA § 7.5), which keeps a member the writer does not name.  Keys the surface has no overlay for
 * (the axes under a UV editor) are never written; the area's own grid is written whole on both surfaces, a UV
 * editor's scale in texels.
 *
 * @return JsonElement The member value.
 */
internal fun ViewportOverlayState.overlaysJsonOrNull(): JsonElement {
	if (isAtDefaults) {
		return JsonNull
	}

	return buildJsonObject {
		// UMA § 7.3 `all`: the Show Overlays master, true by default.
		put("all", if (showOverlays) JsonNull else JsonPrimitive(false))

		// UMA § 7.3 `overlays`: one member per setting, under the key its catalog entry names.
		for (setting in overlaySettingsFor(surface)) {
			put(setting.key, settingJsonOrNull(setting))
		}

		// UMA § 7.3 `gridGeometry`: the area's own grid, the one shape under both surfaces.
		put(
			"gridGeometry",
			gridGeometry?.let { own ->
				buildJsonObject {
					put("scale", JsonPrimitive(own.scale))
					put("subdivisions", JsonPrimitive(own.subdivisions))
				}
			} ?: JsonNull,
		)
	}
}

/**
 * One setting as its member value: a flag, an opacity from 0 to 1, or a Zero Weights choice by name, and a JSON null
 * where the setting sits at its default.
 *
 * @param OverlaySetting<*> setting The setting.
 * @return JsonElement The member value.
 */
private fun ViewportOverlayState.settingJsonOrNull(setting: OverlaySetting<*>): JsonElement {
	if (this[setting] == setting.default) {
		return JsonNull
	}

	return when (setting) {
		is OverlayToggle -> JsonPrimitive(this[setting])
		is OverlayOpacity -> JsonPrimitive(this[setting])
		is OverlayZeroWeights -> JsonPrimitive(zeroWeightsWireName(this[setting]))
	}
}

/**
 * Takes the `overlays` member a document was saved with, resetting every setting first so an absent key means
 * its default (UMA § 7.1).  A member that fails its check - the wrong type, an opacity outside 0 to 1, an unknown
 * `zeroWeights` - reads as the default too, a key the surface has no overlay for is ignored, and a `gridGeometry`
 * that fails its checks leaves the area following the application's grid.
 *
 * @param JsonObject? tree The member as the file held it, or null when the block has none.
 */
internal fun ViewportOverlayState.restoreOverlays(tree: JsonObject?) {
	reset()

	if (tree == null) {
		return
	}

	showOverlays = booleanOf(tree, "all") ?: true

	for (setting in overlaySettingsFor(surface)) {
		when (setting) {
			is OverlayToggle -> this[setting] = booleanOf(tree, setting.key) ?: setting.default
			is OverlayOpacity -> this[setting] = finiteFloatOf(tree[setting.key])?.takeIf { value -> value in 0f..1f } ?: setting.default
			is OverlayZeroWeights -> this[setting] = zeroWeightsNamed(stringOf(tree, setting.key)) ?: setting.default
		}
	}

	gridGeometry = gridGeometryOf(tree["gridGeometry"] as? JsonObject)
}

/**
 * The own grid a saved `gridGeometry` member names, or null when it is absent or fails its checks - subdivisions
 * of at least 1 and a scale above 0, on both surfaces (UMA § 7.3) - in which case the area follows the
 * application's grid.  A member with no scale fails too, so a UV grid saved as subdivisions alone follows.
 *
 * @param JsonObject? block The member as the file held it, or null when absent.
 * @return GridConfig? The area's own grid, or null to follow.
 */
private fun gridGeometryOf(block: JsonObject?): GridConfig? {
	if (block == null) {
		return null
	}

	val subdivisions = intOf(block["subdivisions"])?.takeIf { value -> value >= 1 } ?: return null
	val scale = finiteFloatOf(block["scale"])?.takeIf { value -> value > 0f } ?: return null

	return GridConfig(scale, subdivisions)
}

/**
 * The name a Zero Weights choice is saved under (UMA § 7.3 `zeroWeights`).
 *
 * @param ZeroWeights choice The choice.
 * @return String Its name in the file.
 */
private fun zeroWeightsWireName(choice: ZeroWeights): String =
	when (choice) {
		ZeroWeights.None -> "none"
		ZeroWeights.Active -> "active"
		ZeroWeights.All -> "all"
	}

/**
 * The Zero Weights choice saved under a name (UMA § 7.3 `zeroWeights`).
 *
 * @param String? wireName The name in the file, or null when the member is absent or no string.
 * @return ZeroWeights? The choice, or null for a name that is none of them.
 */
private fun zeroWeightsNamed(wireName: String?): ZeroWeights? = ZeroWeights.entries.firstOrNull { choice -> zeroWeightsWireName(choice) == wireName }