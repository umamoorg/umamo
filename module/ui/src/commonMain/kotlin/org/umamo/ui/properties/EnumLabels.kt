package org.umamo.ui.properties

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.alpha_blend_atop
import org.umamo.ui.resources.alpha_blend_conjoint
import org.umamo.ui.resources.alpha_blend_disjoint
import org.umamo.ui.resources.alpha_blend_out
import org.umamo.ui.resources.alpha_blend_over
import org.umamo.ui.resources.blend_mode_additive
import org.umamo.ui.resources.blend_mode_additive_glow
import org.umamo.ui.resources.blend_mode_additive_premultiplied
import org.umamo.ui.resources.blend_mode_color
import org.umamo.ui.resources.blend_mode_color_burn
import org.umamo.ui.resources.blend_mode_color_dodge
import org.umamo.ui.resources.blend_mode_darken
import org.umamo.ui.resources.blend_mode_hard_light
import org.umamo.ui.resources.blend_mode_hue
import org.umamo.ui.resources.blend_mode_lighten
import org.umamo.ui.resources.blend_mode_linear_burn
import org.umamo.ui.resources.blend_mode_linear_light
import org.umamo.ui.resources.blend_mode_multiply
import org.umamo.ui.resources.blend_mode_multiply_premultiplied
import org.umamo.ui.resources.blend_mode_normal
import org.umamo.ui.resources.blend_mode_overlay
import org.umamo.ui.resources.blend_mode_screen
import org.umamo.ui.resources.blend_mode_soft_light
import org.umamo.ui.resources.channel_draw_order
import org.umamo.ui.resources.channel_flip_x
import org.umamo.ui.resources.channel_flip_y
import org.umamo.ui.resources.channel_glue_intensity
import org.umamo.ui.resources.channel_multiply_color
import org.umamo.ui.resources.channel_opacity
import org.umamo.ui.resources.channel_screen_color
import org.umamo.ui.resources.part_group_grouped
import org.umamo.ui.resources.part_group_isolated
import org.umamo.ui.resources.part_group_pass_through
import org.umamo.ui.resources.runtime_feature_art_path
import org.umamo.ui.resources.runtime_feature_blend_shape_parameters
import org.umamo.ui.resources.runtime_feature_extended_blend_modes
import org.umamo.ui.resources.runtime_feature_extended_blend_shapes
import org.umamo.ui.resources.runtime_feature_mesh_warp_blend_shapes
import org.umamo.ui.resources.runtime_feature_motion_sync
import org.umamo.ui.resources.runtime_feature_multiply_color
import org.umamo.ui.resources.runtime_feature_part_composite
import org.umamo.ui.resources.runtime_feature_reversed_mask
import org.umamo.ui.resources.runtime_feature_screen_color
import org.umamo.ui.resources.runtime_feature_unlimited_vertex_weights
import org.umamo.ui.resources.runtime_feature_warp_quad_transform
import org.umamo.ui.resources.runtime_target_ayagami
import org.umamo.ui.resources.runtime_target_no_target

/*
 * Localized display names for the format-level enums edited in Properties dropdowns.
 * Exhaustive `when` mappings ensure new enum entries fail to compile until labeled.
 */

/** The three part group-mode choices for a dropdown, mirroring [PartGroupMode]. */
enum class PartGroupModeKind {
	PassThrough,
	Grouped,
	Isolated,
}

/**
 * The [PartGroupModeKind] matching this mode.
 *
 * @return PartGroupModeKind The mode's kind.
 */
fun PartGroupMode.kind(): PartGroupModeKind =
	when (this) {
		PartGroupMode.PassThrough -> PartGroupModeKind.PassThrough
		PartGroupMode.Grouped -> PartGroupModeKind.Grouped
		is PartGroupMode.Isolated -> PartGroupModeKind.Isolated
	}

/**
 * Converts a [kind] back to its [PartGroupMode].
 *
 * @param PartGroupModeKind kind The chosen kind.
 * @return PartGroupMode The mode for that kind.
 */
fun partGroupModeOf(kind: PartGroupModeKind): PartGroupMode =
	when (kind) {
		PartGroupModeKind.PassThrough -> PartGroupMode.PassThrough
		PartGroupModeKind.Grouped -> PartGroupMode.Grouped
		PartGroupModeKind.Isolated -> PartGroupMode.Isolated
	}

/**
 * The [StringResource] naming a blend mode in the UI.
 *
 * @param BlendMode mode The blend mode.
 * @return StringResource The localized label resource.
 */
fun blendModeLabelRes(mode: BlendMode): StringResource =
	when (mode) {
		BlendMode.Normal -> Res.string.blend_mode_normal
		BlendMode.Additive -> Res.string.blend_mode_additive
		BlendMode.Multiply -> Res.string.blend_mode_multiply
		BlendMode.AdditivePremultiplied -> Res.string.blend_mode_additive_premultiplied
		BlendMode.AdditiveGlow -> Res.string.blend_mode_additive_glow
		BlendMode.Darken -> Res.string.blend_mode_darken
		BlendMode.MultiplyPremultiplied -> Res.string.blend_mode_multiply_premultiplied
		BlendMode.ColorBurn -> Res.string.blend_mode_color_burn
		BlendMode.LinearBurn -> Res.string.blend_mode_linear_burn
		BlendMode.Lighten -> Res.string.blend_mode_lighten
		BlendMode.Screen -> Res.string.blend_mode_screen
		BlendMode.ColorDodge -> Res.string.blend_mode_color_dodge
		BlendMode.Overlay -> Res.string.blend_mode_overlay
		BlendMode.SoftLight -> Res.string.blend_mode_soft_light
		BlendMode.HardLight -> Res.string.blend_mode_hard_light
		BlendMode.LinearLight -> Res.string.blend_mode_linear_light
		BlendMode.Hue -> Res.string.blend_mode_hue
		BlendMode.Color -> Res.string.blend_mode_color
	}

/**
 * The [StringResource] naming an alpha blend mode in the UI.
 *
 * @param AlphaBlendMode mode The alpha blend mode.
 * @return StringResource The localized label resource.
 */
fun alphaBlendModeLabelRes(mode: AlphaBlendMode): StringResource =
	when (mode) {
		AlphaBlendMode.Over -> Res.string.alpha_blend_over
		AlphaBlendMode.Atop -> Res.string.alpha_blend_atop
		AlphaBlendMode.Out -> Res.string.alpha_blend_out
		AlphaBlendMode.Conjoint -> Res.string.alpha_blend_conjoint
		AlphaBlendMode.Disjoint -> Res.string.alpha_blend_disjoint
	}

/**
 * The [StringResource] naming a part group-mode choice in the UI.
 *
 * @param PartGroupModeKind kind The group-mode kind.
 * @return StringResource The localized label resource.
 */
fun partGroupModeLabelRes(kind: PartGroupModeKind): StringResource =
	when (kind) {
		PartGroupModeKind.PassThrough -> Res.string.part_group_pass_through
		PartGroupModeKind.Grouped -> Res.string.part_group_grouped
		PartGroupModeKind.Isolated -> Res.string.part_group_isolated
	}

/**
 * Resolves every blend-mode label once for a dropdown.
 *
 * @return Map Each blend mode to its localized label.
 */
@Composable
fun blendModeLabels(): Map<BlendMode, String> = BlendMode.entries.associateWith { mode -> stringResource(blendModeLabelRes(mode)) }

/**
 * Blend modes in dropdown display order: 5.3 modes in canonical MOC3 colorMode order first, then
 * legacy pre-5.3 premultiplied modes.  [BlendMode.entries] retains the format order for packed ints.
 *
 * @return List The blend modes in picker order.
 */
fun blendModeDisplayOrder(): List<BlendMode> =
	BlendMode.entries.filterNot { it.ignoresAlphaBlend } + BlendMode.entries.filter { it.ignoresAlphaBlend }

/**
 * Resolves every alpha-blend-mode label once, as an option-to-string map for a dropdown.
 *
 * @return Map Each alpha blend mode to its localized label.
 */
@Composable
fun alphaBlendModeLabels(): Map<AlphaBlendMode, String> =
	AlphaBlendMode.entries.associateWith { mode -> stringResource(alphaBlendModeLabelRes(mode)) }

/**
 * Resolves every part group-mode label once, as a kind-to-string map for a dropdown.
 *
 * @return Map Each group-mode kind to its localized label.
 */
@Composable
fun partGroupModeLabels(): Map<PartGroupModeKind, String> =
	PartGroupModeKind.entries.associateWith { kind -> stringResource(partGroupModeLabelRes(kind)) }

/**
 * The [StringResource] naming a restricted runtime feature, matching the official Cubism editor's
 * "Model target version selection" dialog.
 *
 * @param RuntimeFeature feature The restricted feature.
 * @return StringResource The localized label resource.
 */
fun runtimeFeatureLabelRes(feature: RuntimeFeature): StringResource =
	when (feature) {
		RuntimeFeature.WarpQuadTransform -> Res.string.runtime_feature_warp_quad_transform
		RuntimeFeature.ReversedMask -> Res.string.runtime_feature_reversed_mask
		RuntimeFeature.MeshWarpBlendShapes -> Res.string.runtime_feature_mesh_warp_blend_shapes
		RuntimeFeature.BlendShapeParameters -> Res.string.runtime_feature_blend_shape_parameters
		RuntimeFeature.MultiplyColor -> Res.string.runtime_feature_multiply_color
		RuntimeFeature.ScreenColor -> Res.string.runtime_feature_screen_color
		RuntimeFeature.ExtendedBlendShapes -> Res.string.runtime_feature_extended_blend_shapes
		RuntimeFeature.MotionSync -> Res.string.runtime_feature_motion_sync
		RuntimeFeature.ExtendedBlendModes -> Res.string.runtime_feature_extended_blend_modes
		RuntimeFeature.PartComposite -> Res.string.runtime_feature_part_composite
		RuntimeFeature.ArtPath -> Res.string.runtime_feature_art_path
		RuntimeFeature.UnlimitedVertexWeights -> Res.string.runtime_feature_unlimited_vertex_weights
	}

/**
 * The [StringResource] naming a keyform channel, shared by the keyform sheet and export report.
 *
 * @param FormChannel channel The channel to label.
 * @return StringResource The localized label resource.
 */
fun formChannelLabelRes(channel: FormChannel): StringResource =
	when (channel) {
		FormChannel.DRAW_ORDER -> Res.string.channel_draw_order
		FormChannel.OPACITY -> Res.string.channel_opacity
		FormChannel.MULTIPLY_COLOR -> Res.string.channel_multiply_color
		FormChannel.SCREEN_COLOR -> Res.string.channel_screen_color
		FormChannel.FLIP_X -> Res.string.channel_flip_x
		FormChannel.FLIP_Y -> Res.string.channel_flip_y
		FormChannel.GLUE_INTENSITY -> Res.string.channel_glue_intensity
	}

/**
 * The display label for a runtime target.  Cubism entries keep [RuntimeTarget.displayName] verbatim;
 * NoTarget and Ayagami builds resolve through the string catalog.
 *
 * @param RuntimeTarget target The target to label.
 * @return String The dropdown label.
 */
@Composable
fun runtimeTargetLabel(target: RuntimeTarget): String =
	when (target) {
		RuntimeTarget.NoTarget -> stringResource(Res.string.runtime_target_no_target)

		RuntimeTarget.Ayagami50,
		RuntimeTarget.Ayagami53,
		-> stringResource(Res.string.runtime_target_ayagami, target.cubismLevelText().orEmpty())

		RuntimeTarget.Cubism30,
		RuntimeTarget.Cubism33,
		RuntimeTarget.Cubism40,
		RuntimeTarget.Cubism42,
		RuntimeTarget.Cubism50,
		RuntimeTarget.Cubism53,
		-> target.displayName
	}

/**
 * Resolves every runtime-target label once, as a target-to-string map for the dropdown.
 *
 * @return Map Each runtime target to its display label.
 */
@Composable
fun runtimeTargetLabels(): Map<RuntimeTarget, String> = RuntimeTarget.entries.associateWith { target -> runtimeTargetLabel(target) }