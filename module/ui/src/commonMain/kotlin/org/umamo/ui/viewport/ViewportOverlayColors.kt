package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.OverlayColor
import org.umamo.ui.graphics.parseHexColor
import org.umamo.ui.rememberStringSetting

/*
 * The settings-backed colors the viewport and UV editor draw OVER the rigger's art - the Edit-mode
 * element palette, the placement state colors (the collision warning, the pinned highlight), and the
 * selection highlights the GL viewport tints with.  User colors (Settings > Colors), never theme
 * colors: no theme can know what reads against a given piece of art.  One key table, one resolved
 * palette, one reactive binding, so a color edited in the preferences window recomposes every overlay
 * live.  A new over-art color belongs here, never in UmamoColors.
 */

/**
 * The settings keys and bundled defaults for the viewport overlay colors, one #AARRGGBB hex string
 * each: the Edit-mode element palette (vertex / edge / face by idle / selected / active), the zero weight color,
 * the placement state colors, the selection highlights, the warp lattice by role, while unkeyed, and
 * under the pointer, and the bone by role, while unkeyed, and under the pointer.  A lattice's and a bone's selected
 * and active defaults are the selection highlights', so a selected deformer reads as selected art does.  The
 * defaults here are kept in lockstep with defaultSettings.json (the merged-settings baseline); these constants are
 * the Kotlin-side fallback for a missing or unparseable value, shared by the overlays, the GL viewport binding, and
 * the preferences window so none of them duplicates a key literal.
 */
internal object ViewportColorSettings {
	const val VERTEX_IDLE_KEY = "viewport.meshEdit.vertexIdle"
	const val VERTEX_SELECTED_KEY = "viewport.meshEdit.vertexSelected"
	const val VERTEX_ACTIVE_KEY = "viewport.meshEdit.vertexActive"
	const val EDGE_IDLE_KEY = "viewport.meshEdit.edgeIdle"
	const val EDGE_SELECTED_KEY = "viewport.meshEdit.edgeSelected"
	const val EDGE_ACTIVE_KEY = "viewport.meshEdit.edgeActive"
	const val FACE_IDLE_KEY = "viewport.meshEdit.faceIdle"
	const val FACE_SELECTED_KEY = "viewport.meshEdit.faceSelected"
	const val FACE_ACTIVE_KEY = "viewport.meshEdit.faceActive"
	const val WEIGHT_ZERO_KEY = "viewport.meshEdit.weightZero"
	const val WARNING_COLOR_KEY = "viewport.warningColor"
	const val PINNED_PLACEMENT_COLOR_KEY = "viewport.pinnedPlacementColor"
	const val SELECTION_HIGHLIGHT_KEY = "viewport.selectionHighlightColor"
	const val ACTIVE_SELECTION_HIGHLIGHT_KEY = "viewport.activeSelectionHighlightColor"
	const val LATTICE_IDLE_KEY = "viewport.deformer.latticeIdle"
	const val LATTICE_SELECTED_KEY = "viewport.deformer.latticeSelected"
	const val LATTICE_ACTIVE_KEY = "viewport.deformer.latticeActive"
	const val LATTICE_PENDING_KEY = "viewport.deformer.latticePending"
	const val LATTICE_HOVER_KEY = "viewport.deformer.latticeHover"
	const val BONE_IDLE_KEY = "viewport.deformer.boneIdle"
	const val BONE_SELECTED_KEY = "viewport.deformer.boneSelected"
	const val BONE_ACTIVE_KEY = "viewport.deformer.boneActive"
	const val BONE_PENDING_KEY = "viewport.deformer.bonePending"
	const val BONE_HOVER_KEY = "viewport.deformer.boneHover"

	const val VERTEX_IDLE_DEFAULT = "#FFFF00EC"
	const val VERTEX_SELECTED_DEFAULT = "#FFFF7A00"
	const val VERTEX_ACTIVE_DEFAULT = "#FF7DE400"
	const val EDGE_IDLE_DEFAULT = "#99000000"
	const val EDGE_SELECTED_DEFAULT = "#FFFF7A00"
	const val EDGE_ACTIVE_DEFAULT = "#FF7DE400"
	const val FACE_IDLE_DEFAULT = "#22000000"
	const val FACE_SELECTED_DEFAULT = "#66FF7A00"
	const val FACE_ACTIVE_DEFAULT = "#FF7DE400"
	const val WEIGHT_ZERO_DEFAULT = "#FF000000"
	const val WARNING_COLOR_DEFAULT = "#FFFF5A5A"
	const val PINNED_PLACEMENT_COLOR_DEFAULT = "#FFB266FF"
	const val SELECTION_HIGHLIGHT_DEFAULT = "#FF338CFF"
	const val ACTIVE_SELECTION_HIGHLIGHT_DEFAULT = "#FF7DE400"
	const val LATTICE_IDLE_DEFAULT = "#80FFFFFF"
	const val LATTICE_SELECTED_DEFAULT = SELECTION_HIGHLIGHT_DEFAULT
	const val LATTICE_ACTIVE_DEFAULT = ACTIVE_SELECTION_HIGHLIGHT_DEFAULT
	const val LATTICE_PENDING_DEFAULT = "#FFDF8431"
	const val LATTICE_HOVER_DEFAULT = "#FFFF00EC"
	const val BONE_IDLE_DEFAULT = "#99808080"
	const val BONE_SELECTED_DEFAULT = SELECTION_HIGHLIGHT_DEFAULT
	const val BONE_ACTIVE_DEFAULT = ACTIVE_SELECTION_HIGHLIGHT_DEFAULT
	const val BONE_PENDING_DEFAULT = LATTICE_PENDING_DEFAULT
	const val BONE_HOVER_DEFAULT = "#FFFF00EC"
}

/**
 * The resolved overlay palette: one Compose color per role, parsed from the user's settings.  Held
 * as a value so an overlay's draw pass reads plain fields, and mapped whole onto the renderer's mesh
 * overlay palette (toMeshOverlayPalette).
 *
 * @property Color vertexIdle               Unselected vertex dots.
 * @property Color vertexSelected           Selected vertex dots.
 * @property Color vertexActive             The active (last-touched) vertex dot.
 * @property Color edgeIdle                 Unselected wireframe edges.
 * @property Color edgeSelected             Selected (or derived-selected) edges.
 * @property Color edgeActive               The active edge.
 * @property Color faceIdle                 Unselected face fills (face mode only).
 * @property Color faceSelected             Selected (or derived-selected) face fills.
 * @property Color faceActive               The active face's centroid dot (never a fill - it would blank the art).
 * @property Color weightZero               The vertices of weight 0 that the vertex group weights mark, in place of their color ramp.
 * @property Color warning                  The stroke of a placement warning affordance - a tile overlapping a neighbor
 *   or spilling off its page - on every edge role while the warning stands.
 * @property Color pinnedPlacement          The edges of a pinned tile's islands in the UV editor, on every edge role.
 * @property Color selectionHighlight       The tint the GL viewport mixes over selected drawables.
 * @property Color activeSelectionHighlight The tint the GL viewport mixes over the active drawable.
 * @property Color latticeIdle              A warp lattice shown only because its area shows every deformer.
 * @property Color latticeSelected          A selected warp's lattice.
 * @property Color latticeActive            The active warp's lattice.
 * @property Color latticePending           A warp lattice shaped in Pose mode and not yet keyed, whatever its role.
 * @property Color latticeHover             The warp lattice under the pointer, whatever its role or mark: what a click there takes.
 * @property Color boneIdle                 A bone shown only because its area shows every bone.
 * @property Color boneSelected             A selected bone.
 * @property Color boneActive               The active bone.
 * @property Color bonePending              A bone posed in Pose mode and not yet keyed, whatever its role.
 * @property Color boneHover                The bone under the pointer, whatever its role: what a click there takes.
 */
internal data class ViewportOverlayColors(
	val vertexIdle: Color,
	val vertexSelected: Color,
	val vertexActive: Color,
	val edgeIdle: Color,
	val edgeSelected: Color,
	val edgeActive: Color,
	val faceIdle: Color,
	val faceSelected: Color,
	val faceActive: Color,
	val weightZero: Color,
	val warning: Color,
	val pinnedPlacement: Color,
	val selectionHighlight: Color,
	val activeSelectionHighlight: Color,
	val latticeIdle: Color,
	val latticeSelected: Color,
	val latticeActive: Color,
	val latticePending: Color,
	val latticeHover: Color,
	val boneIdle: Color,
	val boneSelected: Color,
	val boneActive: Color,
	val bonePending: Color,
	val boneHover: Color,
)

/**
 * Resolves the overlay palette from settings, reactively: each key is bound through
 * [rememberStringSetting], so a color edited in the preferences window recomposes the overlays live.
 * A missing or unparseable value falls back to the bundled default constant.
 *
 * @return ViewportOverlayColors The current palette.
 */
@Composable
internal fun rememberViewportOverlayColors(): ViewportOverlayColors =
	ViewportOverlayColors(
		vertexIdle = settingColor(ViewportColorSettings.VERTEX_IDLE_KEY, ViewportColorSettings.VERTEX_IDLE_DEFAULT),
		vertexSelected = settingColor(ViewportColorSettings.VERTEX_SELECTED_KEY, ViewportColorSettings.VERTEX_SELECTED_DEFAULT),
		vertexActive = settingColor(ViewportColorSettings.VERTEX_ACTIVE_KEY, ViewportColorSettings.VERTEX_ACTIVE_DEFAULT),
		edgeIdle = settingColor(ViewportColorSettings.EDGE_IDLE_KEY, ViewportColorSettings.EDGE_IDLE_DEFAULT),
		edgeSelected = settingColor(ViewportColorSettings.EDGE_SELECTED_KEY, ViewportColorSettings.EDGE_SELECTED_DEFAULT),
		edgeActive = settingColor(ViewportColorSettings.EDGE_ACTIVE_KEY, ViewportColorSettings.EDGE_ACTIVE_DEFAULT),
		faceIdle = settingColor(ViewportColorSettings.FACE_IDLE_KEY, ViewportColorSettings.FACE_IDLE_DEFAULT),
		faceSelected = settingColor(ViewportColorSettings.FACE_SELECTED_KEY, ViewportColorSettings.FACE_SELECTED_DEFAULT),
		faceActive = settingColor(ViewportColorSettings.FACE_ACTIVE_KEY, ViewportColorSettings.FACE_ACTIVE_DEFAULT),
		weightZero = settingColor(ViewportColorSettings.WEIGHT_ZERO_KEY, ViewportColorSettings.WEIGHT_ZERO_DEFAULT),
		warning = settingColor(ViewportColorSettings.WARNING_COLOR_KEY, ViewportColorSettings.WARNING_COLOR_DEFAULT),
		pinnedPlacement = settingColor(ViewportColorSettings.PINNED_PLACEMENT_COLOR_KEY, ViewportColorSettings.PINNED_PLACEMENT_COLOR_DEFAULT),
		selectionHighlight = settingColor(ViewportColorSettings.SELECTION_HIGHLIGHT_KEY, ViewportColorSettings.SELECTION_HIGHLIGHT_DEFAULT),
		activeSelectionHighlight = settingColor(ViewportColorSettings.ACTIVE_SELECTION_HIGHLIGHT_KEY, ViewportColorSettings.ACTIVE_SELECTION_HIGHLIGHT_DEFAULT),
		latticeIdle = settingColor(ViewportColorSettings.LATTICE_IDLE_KEY, ViewportColorSettings.LATTICE_IDLE_DEFAULT),
		latticeSelected = settingColor(ViewportColorSettings.LATTICE_SELECTED_KEY, ViewportColorSettings.LATTICE_SELECTED_DEFAULT),
		latticeActive = settingColor(ViewportColorSettings.LATTICE_ACTIVE_KEY, ViewportColorSettings.LATTICE_ACTIVE_DEFAULT),
		latticePending = settingColor(ViewportColorSettings.LATTICE_PENDING_KEY, ViewportColorSettings.LATTICE_PENDING_DEFAULT),
		latticeHover = settingColor(ViewportColorSettings.LATTICE_HOVER_KEY, ViewportColorSettings.LATTICE_HOVER_DEFAULT),
		boneIdle = settingColor(ViewportColorSettings.BONE_IDLE_KEY, ViewportColorSettings.BONE_IDLE_DEFAULT),
		boneSelected = settingColor(ViewportColorSettings.BONE_SELECTED_KEY, ViewportColorSettings.BONE_SELECTED_DEFAULT),
		boneActive = settingColor(ViewportColorSettings.BONE_ACTIVE_KEY, ViewportColorSettings.BONE_ACTIVE_DEFAULT),
		bonePending = settingColor(ViewportColorSettings.BONE_PENDING_KEY, ViewportColorSettings.BONE_PENDING_DEFAULT),
		boneHover = settingColor(ViewportColorSettings.BONE_HOVER_KEY, ViewportColorSettings.BONE_HOVER_DEFAULT),
	)

/**
 * The nine Edit-mode element colors, the zero weight color, the two placement colors, the five lattice colors, and the
 * five bone colors as the renderer's mesh overlay palette, straight alpha, each channel the color's own 0..1 component.
 *
 * @return MeshOverlayPalette The palette.
 */
internal fun ViewportOverlayColors.toMeshOverlayPalette(): MeshOverlayPalette =
	MeshOverlayPalette(
		vertexIdle = vertexIdle.toOverlayColor(),
		vertexSelected = vertexSelected.toOverlayColor(),
		vertexActive = vertexActive.toOverlayColor(),
		edgeIdle = edgeIdle.toOverlayColor(),
		edgeSelected = edgeSelected.toOverlayColor(),
		edgeActive = edgeActive.toOverlayColor(),
		faceIdle = faceIdle.toOverlayColor(),
		faceSelected = faceSelected.toOverlayColor(),
		faceActive = faceActive.toOverlayColor(),
		warning = warning.toOverlayColor(),
		pinnedPlacement = pinnedPlacement.toOverlayColor(),
		latticeIdle = latticeIdle.toOverlayColor(),
		latticeSelected = latticeSelected.toOverlayColor(),
		latticeActive = latticeActive.toOverlayColor(),
		latticePending = latticePending.toOverlayColor(),
		latticeHover = latticeHover.toOverlayColor(),
		boneIdle = boneIdle.toOverlayColor(),
		boneSelected = boneSelected.toOverlayColor(),
		boneActive = boneActive.toOverlayColor(),
		bonePending = bonePending.toOverlayColor(),
		boneHover = boneHover.toOverlayColor(),
		weightZero = weightZero.toOverlayColor(),
	)

/**
 * One Compose color as an overlay color, straight alpha.
 *
 * @return OverlayColor The color.
 */
private fun Color.toOverlayColor(): OverlayColor = OverlayColor(red, green, blue, alpha)

/**
 * Binds one color setting reactively and parses it, falling back to the bundled default when the stored
 * text is not a valid hex color (the default constants always parse).
 *
 * @param String key        The dotted settings key.
 * @param String defaultHex The bundled default #AARRGGBB string.
 * @return Color The parsed color.
 */
@Composable
private fun settingColor(key: String, defaultHex: String): Color {
	val hexText by rememberStringSetting(key, defaultHex)

	return parseHexColor(hexText) ?: parseHexColor(defaultHex)!!
}

/**
 * Parses a selection-highlight hex color (#RRGGBB or #AARRGGBB, the # optional) into its three 0..1
 * sRGB components, falling back to the built-in highlight color when the string is absent or
 * malformed.  Both digit counts are accepted because a hand-typed or older user setting may hold
 * #RRGGBB while the preferences HexColorField commits canonical #AARRGGBB; the alpha byte is
 * ignored - the GL highlight mix has no alpha term.  Not a Composable, because the viewport binding
 * reads the setting outside composition.
 *
 * @param String? hex The configured hex color, or null when unset.
 * @return Triple The (red, green, blue) components, each 0..1.
 */
internal fun parseSelectionHighlightColor(hex: String?): Triple<Float, Float, Float> {
	val cleaned = (hex ?: ViewportColorSettings.SELECTION_HIGHLIGHT_DEFAULT).trim().removePrefix("#")
	val packed =
		when (cleaned.length) {
			6 -> cleaned.toLongOrNull(16)
			8 -> cleaned.toLongOrNull(16)?.and(0xFFFFFF)
			else -> null
		} ?: ViewportColorSettings.SELECTION_HIGHLIGHT_DEFAULT.removePrefix("#").toLong(16)

	return Triple(
		((packed shr 16) and 0xFF) / 255f,
		((packed shr 8) and 0xFF) / 255f,
		(packed and 0xFF) / 255f,
	)
}