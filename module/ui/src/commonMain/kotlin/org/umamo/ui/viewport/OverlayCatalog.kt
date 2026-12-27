package org.umamo.ui.viewport

import org.jetbrains.compose.resources.StringResource
import org.umamo.render.FrameOverlays
import org.umamo.render.ZeroWeights
import org.umamo.ui.resources.*

/*
 * The catalog of an area's overlay settings.  Each setting is declared here once, with its saved key, its default,
 * the surfaces that offer it, and its wording, and everything that handles the settings as a set reads them from
 * here: the area's state (ViewportOverlayState), the overlays popover, the saved form (docs/format/UMA.md § 7.3),
 * the view.overlay.* commands, and the demand tracking (OverlayDemand).  What a setting draws is areaOverlaysFor's,
 * which maps each one onto the renderer's frame options by hand, all but the cursor and the informational text, which
 * Compose draws over the frame.
 *
 * Both work surfaces share the one catalog, and each leaves out what it cannot honor: a UV editor has no world axes.
 */

/** The surfaces of a setting both work surfaces offer. */
private val BOTH_SURFACES = OverlaySurface.entries.toSet()

/** The surfaces of a setting only the 2D viewport offers. */
private val VIEWPORT_ONLY = setOf(OverlaySurface.Viewport2D)

/**
 * A section of the overlays popover, in display order.  Objects holds the chrome drawn over the art's objects
 * and the deformers that move them; Weight holds how the vertex group weights of a mesh being edited draw, and Lattice
 * how the cage of a lattice being edited draws.
 *
 * @property StringResource label       The section heading.
 * @property StringResource description What the section's settings have in common, the heading's tooltip.
 */
internal enum class OverlaySection(val label: StringResource, val description: StringResource) {
	Guides(Res.string.overlay_section_guides, Res.string.overlay_section_guides_description),
	Text(Res.string.overlay_section_text, Res.string.overlay_section_text_description),
	Objects(Res.string.overlay_section_objects, Res.string.overlay_section_objects_description),
	Geometry(Res.string.overlay_section_geometry, Res.string.overlay_section_geometry_description),
	Weight(Res.string.overlay_section_weight, Res.string.overlay_section_weight_description),
	Lattice(Res.string.overlay_section_lattice, Res.string.overlay_section_lattice_description),
}

/**
 * One overlay setting of an area, read and written through [ViewportOverlayState]'s index operators.  The three kinds
 * differ in how the popover edits them and how a file spells them.
 */
internal sealed interface OverlaySetting<Value : Any> {
	/** The member of `overlays` the setting is saved under (UMA § 7.3). */
	val key: String

	/** What a fresh area holds, and what a save writes as nothing. */
	val default: Value

	/** The popover section the setting sits under. */
	val section: OverlaySection

	/** The work surfaces that offer the setting. */
	val surfaces: Set<OverlaySurface>

	/** The setting's label in the popover. */
	val label: StringResource

	/** What the setting does, the label's tooltip. */
	val description: StringResource
}

/**
 * An overlay that is shown or hidden: a checkbox row of the popover, and the command `view.overlay.<key>`.
 *
 * @property StringResource commandTitle The title of the command that flips it.
 */
internal enum class OverlayToggle(
	override val key: String,
	override val default: Boolean,
	override val section: OverlaySection,
	override val surfaces: Set<OverlaySurface>,
	override val label: StringResource,
	override val description: StringResource,
	val commandTitle: StringResource,
) : OverlaySetting<Boolean> {
	/** The backdrop grid lines. */
	Grid("grid", true, OverlaySection.Guides, BOTH_SURFACES, Res.string.overlay_row_grid, Res.string.overlay_row_grid_description, Res.string.cmd_view_overlay_grid),

	/** The world axis lines, which a UV editor's surface has none of. */
	Axes("axes", true, OverlaySection.Guides, VIEWPORT_ONLY, Res.string.overlay_row_axes, Res.string.overlay_row_axes_description, Res.string.cmd_view_overlay_axes),

	/** The 2D cursor marker, the UV cursor in a UV editor. */
	Cursor("cursor", true, OverlaySection.Guides, BOTH_SURFACES, Res.string.overlay_row_cursor, Res.string.overlay_row_cursor_description, Res.string.cmd_view_overlay_cursor),

	/** The informational text: the active-mesh label and the zoom readout. */
	Info("info", true, OverlaySection.Text, BOTH_SURFACES, Res.string.overlay_row_info, Res.string.overlay_row_info_description, Res.string.cmd_view_overlay_info),

	/** The tint over the selected and active drawables; off, the area draws the art as a capture does. */
	SelectionTint(
		"selectionTint",
		true,
		OverlaySection.Objects,
		VIEWPORT_ONLY,
		Res.string.overlay_row_selection_tint,
		Res.string.overlay_row_selection_tint_description,
		Res.string.cmd_view_overlay_selection_tint,
	),

	/**
	 * Every warp deformer's lattice, each where a click can select it.  Off by default, so the art stays clear until
	 * the rigger asks for its warps; the selected warps' lattices draw in Object and Pose mode either way.
	 */
	Warps("warps", false, OverlaySection.Objects, VIEWPORT_ONLY, Res.string.overlay_row_warps, Res.string.overlay_row_warps_description, Res.string.cmd_view_overlay_warps),

	/** Every bone, each where a click can select it, under the same rule as [Warps]. */
	Bones("bones", false, OverlaySection.Objects, VIEWPORT_ONLY, Res.string.overlay_row_bones, Res.string.overlay_row_bones_description, Res.string.cmd_view_overlay_bones),

	/**
	 * The envelope of every selected bone, and in Edit mode of the bones being edited.  Off by default; one whose sizes
	 * are being changed draws either way.
	 */
	BoneEnvelopes(
		"boneEnvelopes",
		false,
		OverlaySection.Objects,
		VIEWPORT_ONLY,
		Res.string.overlay_row_bone_envelopes,
		Res.string.overlay_row_bone_envelopes_description,
		Res.string.cmd_view_overlay_bone_envelopes,
	),

	/**
	 * The wireframe of every shown mesh, but in Edit mode only of those outside the edit, under the cage.  A UV editor
	 * offers no row for its islands, since they are what a click there selects.
	 */
	Wireframe(
		"wireframe",
		false,
		OverlaySection.Geometry,
		VIEWPORT_ONLY,
		Res.string.overlay_row_wireframe,
		Res.string.overlay_row_wireframe_description,
		Res.string.cmd_view_overlay_wireframe,
	),

	/**
	 * Whether the wireframe leaves out its wires under art drawn in front of their own drawable, so a posed model shows
	 * which mesh parts are covered.  The Edit cage is never culled.
	 */
	CullHidden(
		"wireframeCulling",
		true,
		OverlaySection.Geometry,
		VIEWPORT_ONLY,
		Res.string.overlay_row_cull_hidden,
		Res.string.overlay_row_cull_hidden_description,
		Res.string.cmd_view_overlay_wireframe_culling,
	),

	/** The weights of the active vertex group, a color ramp over the faces of the meshes being edited. */
	Weights("weights", false, OverlaySection.Weight, VIEWPORT_ONLY, Res.string.overlay_row_weights, Res.string.overlay_row_weights_description, Res.string.cmd_view_overlay_weights),

	/**
	 * The vertices and triangles of the meshes being edited that an export would take weight from, in the warning color.
	 * On by default, since it draws only where there are some, and only under a runtime target with such a limit.
	 */
	WeightWarnings(
		"weightWarnings",
		true,
		OverlaySection.Weight,
		VIEWPORT_ONLY,
		Res.string.overlay_row_weight_warnings,
		Res.string.overlay_row_weight_warnings_description,
		Res.string.cmd_view_overlay_weight_warnings,
	),

	/**
	 * Whether the cage of a lattice being edited dims the parts that face away from the viewer, a wrap's back half, and
	 * a click there takes the front over the back.
	 */
	DimBackFacing(
		"dimBackFacing",
		true,
		OverlaySection.Lattice,
		VIEWPORT_ONLY,
		Res.string.overlay_row_dim_back_facing,
		Res.string.overlay_row_dim_back_facing_description,
		Res.string.cmd_view_overlay_dim_back_facing,
	),
}

/**
 * How opaque an overlay draws, 0 to 1: a percent field of the popover.  Each scales the palette's own alpha, and at 0
 * the overlay draws nothing while the row that shows it stays as set.
 */
internal enum class OverlayOpacity(
	override val key: String,
	override val default: Float,
	override val section: OverlaySection,
	override val surfaces: Set<OverlaySurface>,
	override val label: StringResource,
	override val description: StringResource,
) : OverlaySetting<Float> {
	/**
	 * The warp lattices and the bones drawn over the art, with the bones' envelopes.  The one under the pointer keeps its
	 * hover color whole, and what is being edited keeps the palette.  At 0 none of them picks either.
	 */
	Deformers("deformerOpacity", 1f, OverlaySection.Objects, VIEWPORT_ONLY, Res.string.overlay_deformer_opacity, Res.string.overlay_deformer_opacity_description),

	/** The mesh overlay outside an edit: the wireframe on a 2D viewport, the islands on a UV editor. */
	Wireframe("wireframeOpacity", 1f, OverlaySection.Geometry, BOTH_SURFACES, Res.string.overlay_wireframe_opacity, Res.string.overlay_wireframe_opacity_description),

	/** The vertex group weights. */
	Weights(
		"weightOpacity",
		FrameOverlays.DEFAULT_WEIGHT_OPACITY,
		OverlaySection.Weight,
		VIEWPORT_ONLY,
		Res.string.overlay_weight_opacity,
		Res.string.overlay_weight_opacity_description,
	),

	/** The lattice cage's back-facing parts, while they dim.  At 0 none of them picks either. */
	BackFacing(
		"backFacingOpacity",
		FrameOverlays.DEFAULT_BACK_FACING_OPACITY,
		OverlaySection.Lattice,
		VIEWPORT_ONLY,
		Res.string.overlay_back_facing_opacity,
		Res.string.overlay_back_facing_opacity_description,
	),
}

/** Which vertices of weight 0 the weights draw in the zero weight color, apart from the ramp: a dropdown of the popover. */
internal data object OverlayZeroWeights : OverlaySetting<ZeroWeights> {
	override val key = "zeroWeights"
	override val default = ZeroWeights.Active
	override val section = OverlaySection.Weight
	override val surfaces = VIEWPORT_ONLY
	override val label = Res.string.overlay_zero_weights
	override val description = Res.string.overlay_zero_weights_description
}

/**
 * The settings a work surface offers, in catalog order: the toggles, then the values, which is also the order within a
 * section of the popover and within a saved `overlays` object.
 *
 * @param OverlaySurface surface The work surface.
 * @return List<OverlaySetting<*>> The settings offered on it.
 */
internal fun overlaySettingsFor(surface: OverlaySurface): List<OverlaySetting<*>> =
	buildList<OverlaySetting<*>> {
		addAll(OverlayToggle.entries)
		addAll(OverlayOpacity.entries)
		add(OverlayZeroWeights)
	}.filter { setting -> surface in setting.surfaces }