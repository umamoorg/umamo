package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.StringResource
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.OverlayColor
import org.umamo.settings.Settings
import org.umamo.ui.graphics.formatHexColor
import org.umamo.ui.graphics.parseHexColor
import org.umamo.ui.rememberStringSetting
import org.umamo.ui.resources.*

/*
 * The settings-backed colors the viewport and UV editor draw OVER the rigger's art - the Edit-mode
 * element palette, the placement state colors (the collision warning, the pinned highlight), the deformers' colors,
 * and the selection highlights the GL viewport tints with.  User colors (Settings > Colors), never theme
 * colors: no theme can know what reads against a given piece of art.  Each is declared once, in ViewportColorSetting,
 * which the Colors page draws its rows from; meshOverlayPaletteOf maps them onto the renderer's palette by hand.
 * A new over-art color belongs here, never in UmamoColors.
 */

/** The card or sub-panel of the Colors page a color sits in. */
internal enum class ViewportColorGroup {
	Viewport,
	Vertex,
	Edge,
	Face,
	Weight,
	Lattice,
	Bone,
}

/**
 * The state a color stands for, its label and tooltip.  The roles are shared by the mesh element groups, the warp
 * lattice, and the bone, so each description reads true for every group the role appears in.
 *
 * @property StringResource label       The row label.
 * @property StringResource description The row's tooltip.
 */
private enum class ColorRole(val label: StringResource, val description: StringResource) {
	Idle(Res.string.settings_colors_role_idle, Res.string.settings_colors_role_idle_description),
	Selected(Res.string.settings_colors_role_selected, Res.string.settings_colors_role_selected_description),
	Active(Res.string.settings_colors_role_active, Res.string.settings_colors_role_active_description),
	Unkeyed(Res.string.settings_colors_role_unkeyed, Res.string.settings_colors_role_unkeyed_description),
	Hovered(Res.string.settings_colors_role_hovered, Res.string.settings_colors_role_hovered_description),
}

/**
 * One over-art color of the user's settings, an #AARRGGBB hex string under its key.  The entries of a group are its rows
 * on the Colors page, in order.  The defaults are kept in lockstep with defaultSettings.json (the merged-settings
 * baseline); the one here is the fallback for a missing or unparseable value.
 *
 * @param OverlayColor builtIn The bundled default, the renderer's own where its palette has the color.
 *
 * @property String             key         The dotted settings key.
 * @property ViewportColorGroup group       Where the Colors page shows it.
 * @property StringResource     label       The row label.
 * @property StringResource     description What the color paints, the row's tooltip.
 */
internal enum class ViewportColorSetting(
	val key: String,
	builtIn: OverlayColor,
	val group: ViewportColorGroup,
	val label: StringResource,
	val description: StringResource,
) {
	/** The tint the GL viewport mixes over selected drawables. */
	SelectionHighlight(
		"viewport.selectionHighlightColor",
		OverlayColor.fromArgb(0xFF338CFFL),
		ViewportColorGroup.Viewport,
		Res.string.settings_colors_selection_highlight,
		Res.string.settings_colors_selection_highlight_description,
	),

	/** The tint the GL viewport mixes over the active drawable. */
	ActiveSelectionHighlight(
		"viewport.activeSelectionHighlightColor",
		OverlayColor.fromArgb(0xFF7DE400L),
		ViewportColorGroup.Viewport,
		Res.string.settings_colors_active_selection_highlight,
		Res.string.settings_colors_active_selection_highlight_description,
	),

	/**
	 * The stroke of a placement warning - a tile overlapping a neighbor or spilling off its page - on every edge role
	 * while the warning stands, and the marks on a mesh's vertices and triangles an export would take weight from.
	 */
	Warning(
		"viewport.warningColor",
		MeshOverlayPalette.Classic.warning,
		ViewportColorGroup.Viewport,
		Res.string.settings_colors_warning,
		Res.string.settings_colors_warning_description,
	),

	/** The edges of a pinned tile's islands in the UV editor, on every edge role. */
	PinnedPlacement(
		"viewport.pinnedPlacementColor",
		MeshOverlayPalette.Classic.pinnedPlacement,
		ViewportColorGroup.Viewport,
		Res.string.settings_colors_pinned_placement,
		Res.string.settings_colors_pinned_placement_description,
	),

	/** Unselected vertex dots. */
	VertexIdle("viewport.meshEdit.vertexIdle", MeshOverlayPalette.Classic.vertexIdle, ViewportColorGroup.Vertex, ColorRole.Idle),

	/** Selected vertex dots. */
	VertexSelected("viewport.meshEdit.vertexSelected", MeshOverlayPalette.Classic.vertexSelected, ViewportColorGroup.Vertex, ColorRole.Selected),

	/** The active (last-touched) vertex dot. */
	VertexActive("viewport.meshEdit.vertexActive", MeshOverlayPalette.Classic.vertexActive, ViewportColorGroup.Vertex, ColorRole.Active),

	/** Unselected wireframe edges. */
	EdgeIdle("viewport.meshEdit.edgeIdle", MeshOverlayPalette.Classic.edgeIdle, ViewportColorGroup.Edge, ColorRole.Idle),

	/** Selected (or derived-selected) edges. */
	EdgeSelected("viewport.meshEdit.edgeSelected", MeshOverlayPalette.Classic.edgeSelected, ViewportColorGroup.Edge, ColorRole.Selected),

	/** The active edge. */
	EdgeActive("viewport.meshEdit.edgeActive", MeshOverlayPalette.Classic.edgeActive, ViewportColorGroup.Edge, ColorRole.Active),

	/** Unselected face fills (face mode only). */
	FaceIdle("viewport.meshEdit.faceIdle", MeshOverlayPalette.Classic.faceIdle, ViewportColorGroup.Face, ColorRole.Idle),

	/** Selected (or derived-selected) face fills. */
	FaceSelected("viewport.meshEdit.faceSelected", MeshOverlayPalette.Classic.faceSelected, ViewportColorGroup.Face, ColorRole.Selected),

	/** The active face's centroid dot, never a fill, which would blank the art. */
	FaceActive("viewport.meshEdit.faceActive", MeshOverlayPalette.Classic.faceActive, ViewportColorGroup.Face, ColorRole.Active),

	/** The vertices of weight 0 that the vertex group weights mark, in place of their color ramp. */
	WeightZero(
		"viewport.meshEdit.weightZero",
		MeshOverlayPalette.Classic.weightZero,
		ViewportColorGroup.Weight,
		Res.string.settings_colors_weight_zero,
		Res.string.settings_colors_weight_zero_description,
	),

	/** A warp lattice shown only because its area shows every warp. */
	LatticeIdle("viewport.deformer.latticeIdle", MeshOverlayPalette.Classic.latticeIdle, ViewportColorGroup.Lattice, ColorRole.Idle),

	/** A selected warp's lattice, by default the selection highlight's color, so it reads as selected art does. */
	LatticeSelected("viewport.deformer.latticeSelected", MeshOverlayPalette.Classic.latticeSelected, ViewportColorGroup.Lattice, ColorRole.Selected),

	/** The active warp's lattice, by default the active selection highlight's color. */
	LatticeActive("viewport.deformer.latticeActive", MeshOverlayPalette.Classic.latticeActive, ViewportColorGroup.Lattice, ColorRole.Active),

	/** A warp lattice shaped in Pose mode and not yet keyed, whatever its role. */
	LatticePending("viewport.deformer.latticePending", MeshOverlayPalette.Classic.latticePending, ViewportColorGroup.Lattice, ColorRole.Unkeyed),

	/** The warp lattice under the pointer, whatever its role or mark: what a click there takes. */
	LatticeHover("viewport.deformer.latticeHover", MeshOverlayPalette.Classic.latticeHover, ViewportColorGroup.Lattice, ColorRole.Hovered),

	/** A bone shown only because its area shows every bone. */
	BoneIdle("viewport.deformer.boneIdle", MeshOverlayPalette.Classic.boneIdle, ViewportColorGroup.Bone, ColorRole.Idle),

	/** A selected bone, by default the selection highlight's color. */
	BoneSelected("viewport.deformer.boneSelected", MeshOverlayPalette.Classic.boneSelected, ViewportColorGroup.Bone, ColorRole.Selected),

	/** The active bone, by default the active selection highlight's color. */
	BoneActive("viewport.deformer.boneActive", MeshOverlayPalette.Classic.boneActive, ViewportColorGroup.Bone, ColorRole.Active),

	/** A bone posed in Pose mode and not yet keyed, whatever its role. */
	BonePending("viewport.deformer.bonePending", MeshOverlayPalette.Classic.bonePending, ViewportColorGroup.Bone, ColorRole.Unkeyed),

	/** The bone under the pointer, whatever its role: what a click there takes. */
	BoneHover("viewport.deformer.boneHover", MeshOverlayPalette.Classic.boneHover, ViewportColorGroup.Bone, ColorRole.Hovered),

	/** The envelope around a bone, one color whatever the bone's role. */
	BoneEnvelope(
		"viewport.deformer.boneEnvelope",
		MeshOverlayPalette.Classic.boneEnvelope,
		ViewportColorGroup.Bone,
		Res.string.settings_colors_bone_envelope,
		Res.string.settings_colors_bone_envelope_description,
	),
	;

	/** The bundled default. */
	val default: Color = Color(builtIn.red, builtIn.green, builtIn.blue, builtIn.alpha)

	/** The bundled default as the settings store it. */
	val defaultHex: String = formatHexColor(default)

	/**
	 * A color named by its group and the state it stands for.
	 *
	 * @param String             key     The dotted settings key.
	 * @param OverlayColor       builtIn The bundled default.
	 * @param ViewportColorGroup group   Where the Colors page shows it.
	 * @param ColorRole          role    The state, which gives the row its wording.
	 */
	constructor(key: String, builtIn: OverlayColor, group: ViewportColorGroup, role: ColorRole) : this(key, builtIn, group, role.label, role.description)

	/**
	 * The color a stored value names, or the bundled default where it is absent or no hex color.
	 *
	 * @param String? storedHex The stored text, #AARRGGBB or an opaque #RRGGBB, or null when unset.
	 * @return Color The color.
	 */
	fun colorOf(storedHex: String?): Color = storedHex?.let { hexText -> parseHexColor(hexText) } ?: default
}

/**
 * The current value of an over-art color, outside composition.
 *
 * @param ViewportColorSetting setting The color.
 * @return Color The user's color, or the bundled default.
 */
internal fun Settings.viewportColor(setting: ViewportColorSetting): Color = setting.colorOf(getString(setting.key))

/**
 * The current value of an over-art color, reactively: a color edited in the preferences window recomposes its readers
 * live.
 *
 * @param ViewportColorSetting setting The color.
 * @return Color The user's color, or the bundled default.
 */
@Composable
internal fun rememberViewportColor(setting: ViewportColorSetting): Color {
	val hexText by rememberStringSetting(setting.key, setting.defaultHex)

	return setting.colorOf(hexText)
}

/**
 * The renderer's mesh overlay palette from the user's colors, reactively (see [rememberViewportColor]).
 *
 * @return MeshOverlayPalette The current palette.
 */
@Composable
internal fun rememberMeshOverlayPalette(): MeshOverlayPalette = meshOverlayPaletteOf { setting -> rememberViewportColor(setting) }

/**
 * The renderer's mesh overlay palette over whatever gives each setting its color: the one place the settings are mapped
 * onto it.  The selection highlights are not part of it; they reach the renderer on their own.  Inline, so a
 * composable can read the colors.
 *
 * @param Function colorOf Gives a setting's color.
 * @return MeshOverlayPalette The palette, straight alpha.
 */
internal inline fun meshOverlayPaletteOf(colorOf: (ViewportColorSetting) -> Color): MeshOverlayPalette =
	MeshOverlayPalette(
		vertexIdle = colorOf(ViewportColorSetting.VertexIdle).toOverlayColor(),
		vertexSelected = colorOf(ViewportColorSetting.VertexSelected).toOverlayColor(),
		vertexActive = colorOf(ViewportColorSetting.VertexActive).toOverlayColor(),
		edgeIdle = colorOf(ViewportColorSetting.EdgeIdle).toOverlayColor(),
		edgeSelected = colorOf(ViewportColorSetting.EdgeSelected).toOverlayColor(),
		edgeActive = colorOf(ViewportColorSetting.EdgeActive).toOverlayColor(),
		faceIdle = colorOf(ViewportColorSetting.FaceIdle).toOverlayColor(),
		faceSelected = colorOf(ViewportColorSetting.FaceSelected).toOverlayColor(),
		faceActive = colorOf(ViewportColorSetting.FaceActive).toOverlayColor(),
		warning = colorOf(ViewportColorSetting.Warning).toOverlayColor(),
		pinnedPlacement = colorOf(ViewportColorSetting.PinnedPlacement).toOverlayColor(),
		latticeIdle = colorOf(ViewportColorSetting.LatticeIdle).toOverlayColor(),
		latticeSelected = colorOf(ViewportColorSetting.LatticeSelected).toOverlayColor(),
		latticeActive = colorOf(ViewportColorSetting.LatticeActive).toOverlayColor(),
		latticePending = colorOf(ViewportColorSetting.LatticePending).toOverlayColor(),
		latticeHover = colorOf(ViewportColorSetting.LatticeHover).toOverlayColor(),
		boneIdle = colorOf(ViewportColorSetting.BoneIdle).toOverlayColor(),
		boneSelected = colorOf(ViewportColorSetting.BoneSelected).toOverlayColor(),
		boneActive = colorOf(ViewportColorSetting.BoneActive).toOverlayColor(),
		bonePending = colorOf(ViewportColorSetting.BonePending).toOverlayColor(),
		boneHover = colorOf(ViewportColorSetting.BoneHover).toOverlayColor(),
		boneEnvelope = colorOf(ViewportColorSetting.BoneEnvelope).toOverlayColor(),
		weightZero = colorOf(ViewportColorSetting.WeightZero).toOverlayColor(),
	)

/**
 * One Compose color as an overlay color, straight alpha.
 *
 * @return OverlayColor The color.
 */
private fun Color.toOverlayColor(): OverlayColor = OverlayColor(red, green, blue, alpha)