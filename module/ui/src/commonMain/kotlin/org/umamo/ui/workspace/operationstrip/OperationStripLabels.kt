package org.umamo.ui.workspace.operationstrip

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.ParameterUnit
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.TargetShape
import org.umamo.edit.brush.BrushParameterKeys
import org.umamo.edit.brush.relaxMethodOf
import org.umamo.edit.clipboard.ExistingMesh
import org.umamo.edit.clipboard.KeyPasteMerge
import org.umamo.edit.clipboard.KeyPasteParameterKeys
import org.umamo.edit.clipboard.KeyPastePosition
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.ObjectPasteParameterKeys
import org.umamo.edit.clipboard.VertexPasteParameterKeys
import org.umamo.edit.mesh.LatticeResizeParameterKeys
import org.umamo.edit.mesh.MergeParameterKeys
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.parameterKey
import org.umamo.edit.structure.BoneCreationParameterKeys
import org.umamo.edit.structure.RehomeParameterKeys
import org.umamo.edit.structure.WarpCreationParameterKeys
import org.umamo.edit.transform.CylinderAxis
import org.umamo.edit.transform.RotationAxis
import org.umamo.edit.transform.ShapeStart
import org.umamo.edit.transform.ToShapeParameterKeys
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.transform.cylinderAxisOf
import org.umamo.edit.transform.depthSurfaceOf
import org.umamo.edit.transform.rotationAxisOf
import org.umamo.edit.transform.shapeStartOf
import org.umamo.edit.transform.targetShapeOf
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.edit.weight.WeightSubset
import org.umamo.interop.art.ArtworkAnchor
import org.umamo.interop.art.mesh.ArtMeshPreset
import org.umamo.ui.model.artwork.ImportParameterKeys
import org.umamo.ui.model.artwork.MatchParameterKeys
import org.umamo.ui.model.mesh.MeshGenerationParameterKeys
import org.umamo.ui.model.mesh.QuadMeshParameterKeys
import org.umamo.ui.model.repack.RepackParameterKeys
import org.umamo.ui.resources.*
import org.umamo.ui.viewport.depthSurfaceLabel
import org.umamo.ui.viewport.falloffLabel
import org.umamo.ui.viewport.relaxMethodLabel
import org.umamo.ui.viewport.uv.PlacementParameterKeys

/**
 * Maps an [org.umamo.edit.OperatorParameter.labelKey] to its localized row label.
 * Choice keys are resolved via [choiceLabel]; unmapped keys are returned verbatim.
 *
 * @param String labelKey Stable parameter label key.
 * @return String The localized label.
 */
@Composable
internal fun operatorParameterLabel(labelKey: String): String =
	when (labelKey) {
		RepackParameterKeys.PAGE_SIZE -> stringResource(Res.string.repack_options_page_size)

		RepackParameterKeys.GUTTER -> stringResource(Res.string.repack_options_gutter)

		RepackParameterKeys.EXTRUDE -> stringResource(Res.string.repack_options_extrude)

		RepackParameterKeys.ALLOW_ROTATION -> stringResource(Res.string.repack_options_allow_rotation)

		RepackParameterKeys.KEEP_PINNED -> stringResource(Res.string.repack_options_keep_pinned)

		RepackParameterKeys.POWER_OF_TWO -> stringResource(Res.string.repack_options_power_of_two)

		RepackParameterKeys.SQUARE_PAGES -> stringResource(Res.string.repack_options_square_pages)

		RepackParameterKeys.SHRINK_PAGES -> stringResource(Res.string.repack_options_shrink_pages)

		RepackParameterKeys.ALPHA_THRESHOLD -> stringResource(Res.string.repack_options_alpha_threshold)

		PlacementParameterKeys.DELTA_X -> stringResource(Res.string.placement_options_move_x)

		PlacementParameterKeys.DELTA_Y -> stringResource(Res.string.placement_options_move_y)

		PlacementParameterKeys.ANGLE -> stringResource(Res.string.placement_options_angle)

		PlacementParameterKeys.SCALE_X -> stringResource(Res.string.placement_options_scale_x)

		PlacementParameterKeys.SCALE_Y -> stringResource(Res.string.placement_options_scale_y)

		ImportParameterKeys.ALIGN -> stringResource(Res.string.import_options_align)

		ImportParameterKeys.OFFSET_X -> stringResource(Res.string.import_options_offset_x)

		ImportParameterKeys.OFFSET_Z -> stringResource(Res.string.import_options_offset_z)

		ImportParameterKeys.ALPHA_THRESHOLD -> stringResource(Res.string.import_options_alpha_threshold)

		ImportParameterKeys.MARGIN -> stringResource(Res.string.import_options_margin)

		MatchParameterKeys.THRESHOLD -> stringResource(Res.string.match_options_threshold)

		// Reuses placement Move / Angle / Scale labels where the text matches; vertical axis is Z (Z up, Y into screen).
		TransformParameterKeys.MOVE_X -> stringResource(Res.string.placement_options_move_x)

		TransformParameterKeys.MOVE_Y -> stringResource(Res.string.placement_options_move_y)

		TransformParameterKeys.MOVE_Z -> stringResource(Res.string.transform_options_move_z)

		TransformParameterKeys.MOVE_DEPTH -> stringResource(Res.string.transform_options_move_depth)

		TransformParameterKeys.ANGLE -> stringResource(Res.string.placement_options_angle)

		TransformParameterKeys.SCALE_X -> stringResource(Res.string.placement_options_scale_x)

		TransformParameterKeys.SCALE_Y -> stringResource(Res.string.placement_options_scale_y)

		TransformParameterKeys.SCALE_Z -> stringResource(Res.string.transform_options_scale_z)

		TransformParameterKeys.PROPORTIONAL -> stringResource(Res.string.transform_options_proportional)

		TransformParameterKeys.FALLOFF -> stringResource(Res.string.transform_options_falloff)

		TransformParameterKeys.PROPORTIONAL_SIZE -> stringResource(Res.string.transform_options_proportional_size)

		TransformParameterKeys.CONNECTED_ONLY -> stringResource(Res.string.transform_options_connected)

		BrushParameterKeys.SIZE -> stringResource(Res.string.brush_options_size)

		BrushParameterKeys.STRENGTH -> stringResource(Res.string.brush_options_strength)

		BrushParameterKeys.FALLOFF -> stringResource(Res.string.transform_options_falloff)

		BrushParameterKeys.CONNECTED_ONLY -> stringResource(Res.string.transform_options_connected)

		BrushParameterKeys.LOCK_BORDERS -> stringResource(Res.string.brush_options_lock_borders)

		BrushParameterKeys.RELAX_METHOD -> stringResource(Res.string.brush_options_method)

		TransformParameterKeys.SLIDE_FACTOR -> stringResource(Res.string.transform_options_slide_factor)

		TransformParameterKeys.ENVELOPE_FACTOR -> stringResource(Res.string.transform_options_slide_factor)

		TransformParameterKeys.AXIS -> stringResource(Res.string.transform_options_axis)

		TransformParameterKeys.PIVOT_DEPTH -> stringResource(Res.string.transform_options_pivot_depth)

		TransformParameterKeys.DEPTH_SURFACE -> stringResource(Res.string.transform_options_depth_surface)

		MergeParameterKeys.TARGET -> stringResource(Res.string.merge_options_target)

		WeightParameterKeys.WEIGHT -> stringResource(Res.string.weights_options_weight)

		WeightParameterKeys.LIMIT -> stringResource(Res.string.weights_options_limit)

		WeightParameterKeys.BIND_METHOD -> stringResource(Res.string.weights_options_bind_method)

		WeightParameterKeys.LOCK_ACTIVE -> stringResource(Res.string.weights_options_lock_active)

		WeightParameterKeys.SUBSET -> stringResource(Res.string.weights_options_subset)

		WeightParameterKeys.ADD_WEIGHTS -> stringResource(Res.string.weights_options_add_weights)

		WeightParameterKeys.REMOVE_WEIGHTS -> stringResource(Res.string.weights_options_remove_weights)

		// Clean's Limit and Smooth's Factor reuse the existing Limit and Factor labels.
		WeightParameterKeys.CLEAN_LIMIT -> stringResource(Res.string.weights_options_limit)

		WeightParameterKeys.KEEP_SINGLE -> stringResource(Res.string.weights_options_keep_single)

		WeightParameterKeys.STEPS -> stringResource(Res.string.weights_options_steps)

		WeightParameterKeys.OFFSET -> stringResource(Res.string.weights_options_offset)

		WeightParameterKeys.GAIN -> stringResource(Res.string.weights_options_gain)

		WeightParameterKeys.FACTOR -> stringResource(Res.string.transform_options_slide_factor)

		WeightParameterKeys.ITERATIONS -> stringResource(Res.string.weights_options_iterations)

		WeightParameterKeys.EXPAND -> stringResource(Res.string.weights_options_expand)

		// To Shape's Axis and Factor reuse the existing Axis and Factor labels.
		ToShapeParameterKeys.START_FROM -> stringResource(Res.string.to_shape_options_start_from)

		ToShapeParameterKeys.SHAPE -> stringResource(Res.string.to_shape_options_shape)

		ToShapeParameterKeys.AXIS -> stringResource(Res.string.transform_options_axis)

		ToShapeParameterKeys.DEGREES -> stringResource(Res.string.to_shape_options_degrees)

		ToShapeParameterKeys.FACTOR -> stringResource(Res.string.transform_options_slide_factor)

		LatticeResizeParameterKeys.ROWS -> stringResource(Res.string.lattice_options_rows)

		RehomeParameterKeys.KEEP_IN_PLACE -> stringResource(Res.string.rehome_options_keep_in_place)

		WarpCreationParameterKeys.ROWS -> stringResource(Res.string.lattice_options_rows)

		WarpCreationParameterKeys.COLUMNS -> stringResource(Res.string.lattice_options_columns)

		WarpCreationParameterKeys.MARGIN -> stringResource(Res.string.create_warp_options_margin)

		WarpCreationParameterKeys.QUAD -> stringResource(Res.string.properties_field_quad_transform)

		BoneCreationParameterKeys.HEAD_AT -> stringResource(Res.string.create_bone_options_head_at)

		BoneCreationParameterKeys.ADD_PARAMETER -> stringResource(Res.string.create_bone_options_parameter)

		KeyPasteParameterKeys.POSITION -> stringResource(Res.string.paste_keys_options_position)

		KeyPasteParameterKeys.MERGE -> stringResource(Res.string.paste_keys_options_merge)

		ObjectPasteParameterKeys.MATCHING -> stringResource(Res.string.paste_objects_options_matching)

		VertexPasteParameterKeys.EXISTING_MESH -> stringResource(Res.string.paste_vertices_options_existing)

		LatticeResizeParameterKeys.COLUMNS -> stringResource(Res.string.lattice_options_columns)

		LatticeResizeParameterKeys.ROW_SPLITS -> stringResource(Res.string.lattice_options_row_splits)

		LatticeResizeParameterKeys.COLUMN_SPLITS -> stringResource(Res.string.lattice_options_column_splits)

		MeshGenerationParameterKeys.PRESET -> stringResource(Res.string.mesh_options_preset)

		MeshGenerationParameterKeys.ALPHA_THRESHOLD -> stringResource(Res.string.mesh_options_alpha_threshold)

		MeshGenerationParameterKeys.OUTLINE_SPACING -> stringResource(Res.string.mesh_options_outline_spacing)

		MeshGenerationParameterKeys.INTERIOR_SPACING -> stringResource(Res.string.mesh_options_interior_spacing)

		MeshGenerationParameterKeys.OUTER_MARGIN -> stringResource(Res.string.mesh_options_outer_margin)

		MeshGenerationParameterKeys.INNER_MARGIN -> stringResource(Res.string.mesh_options_inner_margin)

		MeshGenerationParameterKeys.MINIMUM_MARGIN -> stringResource(Res.string.mesh_options_minimum_margin)

		MeshGenerationParameterKeys.MINIMUM_OUTLINE_POINTS -> stringResource(Res.string.mesh_options_minimum_outline_points)

		MeshGenerationParameterKeys.MINIMUM_ANGLE -> stringResource(Res.string.mesh_options_minimum_angle)

		MeshGenerationParameterKeys.VERTEX_BUDGET -> stringResource(Res.string.mesh_options_vertex_budget)

		MeshGenerationParameterKeys.FILL_HOLES -> stringResource(Res.string.mesh_options_fill_holes)

		MeshGenerationParameterKeys.STRAND_RUNGS -> stringResource(Res.string.mesh_options_strand_rungs)

		MeshGenerationParameterKeys.STRAND_WIDTH -> stringResource(Res.string.mesh_options_strand_width)

		MeshGenerationParameterKeys.DEFORMATION_TOLERANCE -> stringResource(Res.string.mesh_options_deformation_tolerance)

		MeshGenerationParameterKeys.INTERIOR_THINNING_LIMIT -> stringResource(Res.string.mesh_options_interior_thinning_limit)

		QuadMeshParameterKeys.MARGIN -> stringResource(Res.string.mesh_options_quad_margin)

		else -> choiceLabel(labelKey) ?: labelKey
	}

/**
 * Maps an [org.umamo.edit.OperatorParameter.labelKey] to its tooltip description resource.
 * Keyed by parameter key because shared display labels can have distinct meanings across operations.
 *
 * @param String labelKey Stable parameter label key.
 * @return StringResource? The description resource, or null for choice entries and unmapped keys.
 */
internal fun operatorParameterDescriptionRes(labelKey: String): StringResource? =
	when (labelKey) {
		RepackParameterKeys.PAGE_SIZE -> Res.string.repack_options_page_size_description
		RepackParameterKeys.GUTTER -> Res.string.repack_options_gutter_description
		RepackParameterKeys.EXTRUDE -> Res.string.repack_options_extrude_description
		RepackParameterKeys.ALLOW_ROTATION -> Res.string.repack_options_allow_rotation_description
		RepackParameterKeys.KEEP_PINNED -> Res.string.repack_options_keep_pinned_description
		RepackParameterKeys.POWER_OF_TWO -> Res.string.repack_options_power_of_two_description
		RepackParameterKeys.SQUARE_PAGES -> Res.string.repack_options_square_pages_description
		RepackParameterKeys.SHRINK_PAGES -> Res.string.repack_options_shrink_pages_description
		RepackParameterKeys.ALPHA_THRESHOLD -> Res.string.repack_options_alpha_threshold_description
		PlacementParameterKeys.DELTA_X -> Res.string.placement_options_move_x_description
		PlacementParameterKeys.DELTA_Y -> Res.string.placement_options_move_y_description
		PlacementParameterKeys.ANGLE -> Res.string.placement_options_angle_description
		PlacementParameterKeys.SCALE_X -> Res.string.placement_options_scale_x_description
		PlacementParameterKeys.SCALE_Y -> Res.string.placement_options_scale_y_description
		ImportParameterKeys.ALIGN -> Res.string.import_options_align_description
		ImportParameterKeys.OFFSET_X -> Res.string.import_options_offset_x_description
		ImportParameterKeys.OFFSET_Z -> Res.string.import_options_offset_z_description
		ImportParameterKeys.ALPHA_THRESHOLD -> Res.string.import_options_alpha_threshold_description
		ImportParameterKeys.MARGIN -> Res.string.import_options_margin_description
		MatchParameterKeys.THRESHOLD -> Res.string.match_options_threshold_description
		TransformParameterKeys.MOVE_X -> Res.string.transform_options_move_x_description
		TransformParameterKeys.MOVE_Y -> Res.string.transform_options_move_y_description
		TransformParameterKeys.MOVE_Z -> Res.string.transform_options_move_z_description
		TransformParameterKeys.MOVE_DEPTH -> Res.string.transform_options_move_depth_description
		TransformParameterKeys.ANGLE -> Res.string.transform_options_angle_description
		TransformParameterKeys.SCALE_X -> Res.string.transform_options_scale_x_description
		TransformParameterKeys.SCALE_Y -> Res.string.transform_options_scale_y_description
		TransformParameterKeys.SCALE_Z -> Res.string.transform_options_scale_z_description
		TransformParameterKeys.PROPORTIONAL -> Res.string.transform_options_proportional_description
		TransformParameterKeys.FALLOFF -> Res.string.transform_options_falloff_description
		TransformParameterKeys.PROPORTIONAL_SIZE -> Res.string.transform_options_proportional_size_description
		TransformParameterKeys.CONNECTED_ONLY -> Res.string.transform_options_connected_description
		BrushParameterKeys.SIZE -> Res.string.brush_options_size_description
		BrushParameterKeys.STRENGTH -> Res.string.brush_options_strength_description
		BrushParameterKeys.FALLOFF -> Res.string.brush_options_falloff_description
		BrushParameterKeys.CONNECTED_ONLY -> Res.string.brush_options_connected_description
		BrushParameterKeys.LOCK_BORDERS -> Res.string.brush_options_lock_borders_description
		BrushParameterKeys.RELAX_METHOD -> Res.string.brush_options_method_description
		TransformParameterKeys.SLIDE_FACTOR -> Res.string.transform_options_slide_factor_description
		TransformParameterKeys.ENVELOPE_FACTOR -> Res.string.transform_options_envelope_factor_description
		TransformParameterKeys.AXIS -> Res.string.transform_options_axis_description
		TransformParameterKeys.PIVOT_DEPTH -> Res.string.transform_options_pivot_depth_description
		TransformParameterKeys.DEPTH_SURFACE -> Res.string.transform_options_depth_surface_description
		MergeParameterKeys.TARGET -> Res.string.merge_options_target_description
		WeightParameterKeys.WEIGHT -> Res.string.weights_options_weight_description
		WeightParameterKeys.LIMIT -> Res.string.weights_options_limit_description
		WeightParameterKeys.BIND_METHOD -> Res.string.weights_options_bind_method_description
		WeightParameterKeys.LOCK_ACTIVE -> Res.string.weights_options_lock_active_description
		WeightParameterKeys.SUBSET -> Res.string.weights_options_subset_description
		WeightParameterKeys.ADD_WEIGHTS -> Res.string.weights_options_add_weights_description
		WeightParameterKeys.REMOVE_WEIGHTS -> Res.string.weights_options_remove_weights_description
		WeightParameterKeys.CLEAN_LIMIT -> Res.string.weights_options_clean_limit_description
		WeightParameterKeys.KEEP_SINGLE -> Res.string.weights_options_keep_single_description
		WeightParameterKeys.STEPS -> Res.string.weights_options_steps_description
		WeightParameterKeys.OFFSET -> Res.string.weights_options_offset_description
		WeightParameterKeys.GAIN -> Res.string.weights_options_gain_description
		WeightParameterKeys.FACTOR -> Res.string.weights_options_factor_description
		WeightParameterKeys.ITERATIONS -> Res.string.weights_options_iterations_description
		WeightParameterKeys.EXPAND -> Res.string.weights_options_expand_description
		ToShapeParameterKeys.START_FROM -> Res.string.to_shape_options_start_from_description
		ToShapeParameterKeys.SHAPE -> Res.string.to_shape_options_shape_description
		ToShapeParameterKeys.AXIS -> Res.string.to_shape_options_axis_description
		ToShapeParameterKeys.DEGREES -> Res.string.to_shape_options_degrees_description
		ToShapeParameterKeys.FACTOR -> Res.string.to_shape_options_factor_description
		LatticeResizeParameterKeys.ROWS -> Res.string.lattice_options_rows_description
		RehomeParameterKeys.KEEP_IN_PLACE -> Res.string.rehome_options_keep_in_place_description
		WarpCreationParameterKeys.ROWS -> Res.string.create_warp_options_rows_description
		WarpCreationParameterKeys.COLUMNS -> Res.string.create_warp_options_columns_description
		WarpCreationParameterKeys.MARGIN -> Res.string.create_warp_options_margin_description
		WarpCreationParameterKeys.QUAD -> Res.string.create_warp_options_quad_description
		BoneCreationParameterKeys.HEAD_AT -> Res.string.create_bone_options_head_at_description
		BoneCreationParameterKeys.ADD_PARAMETER -> Res.string.create_bone_options_parameter_description
		KeyPasteParameterKeys.POSITION -> Res.string.paste_keys_options_position_description
		KeyPasteParameterKeys.MERGE -> Res.string.paste_keys_options_merge_description
		ObjectPasteParameterKeys.MATCHING -> Res.string.paste_objects_options_matching_description
		VertexPasteParameterKeys.EXISTING_MESH -> Res.string.paste_vertices_options_existing_description
		LatticeResizeParameterKeys.COLUMNS -> Res.string.lattice_options_columns_description
		LatticeResizeParameterKeys.ROW_SPLITS -> Res.string.lattice_options_row_splits_description
		LatticeResizeParameterKeys.COLUMN_SPLITS -> Res.string.lattice_options_column_splits_description
		MeshGenerationParameterKeys.PRESET -> Res.string.mesh_options_preset_description
		MeshGenerationParameterKeys.ALPHA_THRESHOLD -> Res.string.mesh_options_alpha_threshold_description
		MeshGenerationParameterKeys.OUTLINE_SPACING -> Res.string.mesh_options_outline_spacing_description
		MeshGenerationParameterKeys.INTERIOR_SPACING -> Res.string.mesh_options_interior_spacing_description
		MeshGenerationParameterKeys.OUTER_MARGIN -> Res.string.mesh_options_outer_margin_description
		MeshGenerationParameterKeys.INNER_MARGIN -> Res.string.mesh_options_inner_margin_description
		MeshGenerationParameterKeys.MINIMUM_MARGIN -> Res.string.mesh_options_minimum_margin_description
		MeshGenerationParameterKeys.MINIMUM_OUTLINE_POINTS -> Res.string.mesh_options_minimum_outline_points_description
		MeshGenerationParameterKeys.MINIMUM_ANGLE -> Res.string.mesh_options_minimum_angle_description
		MeshGenerationParameterKeys.VERTEX_BUDGET -> Res.string.mesh_options_vertex_budget_description
		MeshGenerationParameterKeys.FILL_HOLES -> Res.string.mesh_options_fill_holes_description
		MeshGenerationParameterKeys.STRAND_RUNGS -> Res.string.mesh_options_strand_rungs_description
		MeshGenerationParameterKeys.STRAND_WIDTH -> Res.string.mesh_options_strand_width_description
		MeshGenerationParameterKeys.DEFORMATION_TOLERANCE -> Res.string.mesh_options_deformation_tolerance_description
		MeshGenerationParameterKeys.INTERIOR_THINNING_LIMIT -> Res.string.mesh_options_interior_thinning_limit_description
		QuadMeshParameterKeys.MARGIN -> Res.string.mesh_options_quad_margin_description
		else -> null
	}

/**
 * Returns the localized tooltip description for a parameter row, or an empty string when none is defined.
 *
 * @param String labelKey The parameter's stable label key.
 * @return String The localized description, or an empty string.
 */
@Composable
internal fun operatorParameterDescription(labelKey: String): String = operatorParameterDescriptionRes(labelKey)?.let { resource -> stringResource(resource) } ?: ""

/**
 * Resolves the localized label for a prefixed choice entry key.
 *
 * @param String labelKey Choice entry label key.
 * @return String? The localized label, or null when the prefix is unknown.
 */
@Composable
private fun choiceLabel(labelKey: String): String? {
	if (labelKey.startsWith(TransformParameterKeys.FALLOFF_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(TransformParameterKeys.FALLOFF_CHOICE_PREFIX)

		return ProportionalFalloff.entries.firstOrNull { falloff -> falloff.choiceKey == key }?.let { falloff -> falloffLabel(falloff) }
	}

	if (labelKey.startsWith(BrushParameterKeys.RELAX_METHOD_CHOICE_PREFIX)) {
		return relaxMethodOf(labelKey.removePrefix(BrushParameterKeys.RELAX_METHOD_CHOICE_PREFIX))?.let { method -> relaxMethodLabel(method) }
	}

	if (labelKey.startsWith(TransformParameterKeys.AXIS_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(TransformParameterKeys.AXIS_CHOICE_PREFIX)

		return when (rotationAxisOf(key).takeIf { axis -> axis.choiceKey == key }) {
			RotationAxis.Y -> stringResource(Res.string.transform_axis_y)
			RotationAxis.X -> stringResource(Res.string.transform_axis_x)
			RotationAxis.Z -> stringResource(Res.string.transform_axis_z)
			null -> null
		}
	}

	if (labelKey.startsWith(TransformParameterKeys.DEPTH_SURFACE_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(TransformParameterKeys.DEPTH_SURFACE_CHOICE_PREFIX)

		return depthSurfaceOf(key).takeIf { surface -> surface.choiceKey == key }?.let { surface -> depthSurfaceLabel(surface) }
	}

	if (labelKey.startsWith(BoneCreationParameterKeys.HEAD_AT_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(BoneCreationParameterKeys.HEAD_AT_CHOICE_PREFIX)

		return when (BoneHeadAt.entries.firstOrNull { headAt -> headAt.choiceKey == key }) {
			BoneHeadAt.SelectionCenter -> stringResource(Res.string.create_bone_head_at_selection_center)
			BoneHeadAt.Cursor -> stringResource(Res.string.cmd_transform_pivot_cursor)
			null -> null
		}
	}

	if (labelKey.startsWith(KeyPasteParameterKeys.POSITION_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(KeyPasteParameterKeys.POSITION_CHOICE_PREFIX)

		return when (KeyPastePosition.entries.firstOrNull { position -> position.choiceKey == key }) {
			KeyPastePosition.AtPlayhead -> stringResource(Res.string.paste_keys_position_playhead)
			KeyPastePosition.OriginalValues -> stringResource(Res.string.paste_keys_position_original)
			KeyPastePosition.ScaleToRange -> stringResource(Res.string.paste_keys_position_scaled)
			null -> null
		}
	}

	if (labelKey.startsWith(KeyPasteParameterKeys.MERGE_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(KeyPasteParameterKeys.MERGE_CHOICE_PREFIX)

		return when (KeyPasteMerge.entries.firstOrNull { merge -> merge.choiceKey == key }) {
			KeyPasteMerge.Mix -> stringResource(Res.string.paste_keys_merge_mix)
			KeyPasteMerge.ReplaceRange -> stringResource(Res.string.paste_keys_merge_replace)
			null -> null
		}
	}

	if (labelKey.startsWith(ObjectPasteParameterKeys.MATCHING_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(ObjectPasteParameterKeys.MATCHING_CHOICE_PREFIX)

		return when (MatchingParameters.entries.firstOrNull { matching -> matching.choiceKey == key }) {
			MatchingParameters.UseDocuments -> stringResource(Res.string.paste_objects_matching_use_own)
			MatchingParameters.AddAsNew -> stringResource(Res.string.paste_objects_matching_add)
			null -> null
		}
	}

	if (labelKey.startsWith(VertexPasteParameterKeys.EXISTING_MESH_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(VertexPasteParameterKeys.EXISTING_MESH_CHOICE_PREFIX)

		return when (ExistingMesh.entries.firstOrNull { choice -> choice.choiceKey == key }) {
			ExistingMesh.Keep -> stringResource(Res.string.paste_vertices_existing_keep)
			ExistingMesh.Replace -> stringResource(Res.string.paste_vertices_existing_replace)
			null -> null
		}
	}

	if (labelKey.startsWith(ToShapeParameterKeys.START_FROM_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(ToShapeParameterKeys.START_FROM_CHOICE_PREFIX)

		return when (shapeStartOf(key).takeIf { start -> start.choiceKey == key }) {
			ShapeStart.CurrentShape -> stringResource(Res.string.to_shape_start_from_current)
			ShapeStart.DefaultForm -> stringResource(Res.string.menu_default_form)
			null -> null
		}
	}

	// To Shape reuses the depth rotation labels (Cylinder, Sphere, X, Z).
	if (labelKey.startsWith(ToShapeParameterKeys.SHAPE_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(ToShapeParameterKeys.SHAPE_CHOICE_PREFIX)

		return when (targetShapeOf(key).takeIf { shape -> shape.choiceKey == key }) {
			TargetShape.Cylinder -> stringResource(Res.string.transform_depth_surface_cylinder)
			TargetShape.Sphere -> stringResource(Res.string.transform_depth_surface_sphere)
			null -> null
		}
	}

	if (labelKey.startsWith(ToShapeParameterKeys.AXIS_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(ToShapeParameterKeys.AXIS_CHOICE_PREFIX)

		return when (cylinderAxisOf(key).takeIf { axis -> axis.choiceKey == key }) {
			CylinderAxis.X -> stringResource(Res.string.transform_axis_x)
			CylinderAxis.Z -> stringResource(Res.string.transform_axis_z)
			null -> null
		}
	}

	if (labelKey.startsWith(ImportParameterKeys.ANCHOR_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(ImportParameterKeys.ANCHOR_CHOICE_PREFIX)

		return ArtworkAnchor.entries.firstOrNull { anchor -> anchor.key == key }?.let { anchor -> artworkAnchorLabel(anchor) }
	}

	if (labelKey.startsWith(MergeParameterKeys.TARGET_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(MergeParameterKeys.TARGET_CHOICE_PREFIX)

		return when (MergeTarget.entries.firstOrNull { target -> target.parameterKey == key }) {
			MergeTarget.AtCenter -> stringResource(Res.string.merge_target_center)
			MergeTarget.AtFirst -> stringResource(Res.string.merge_target_first)
			MergeTarget.AtLast -> stringResource(Res.string.merge_target_last)
			null -> null
		}
	}

	if (labelKey.startsWith(WeightParameterKeys.SUBSET_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(WeightParameterKeys.SUBSET_CHOICE_PREFIX)

		return when (WeightSubset.entries.firstOrNull { subset -> subset.parameterKey == key }) {
			WeightSubset.ActiveGroup -> stringResource(Res.string.weights_subset_active_group)
			WeightSubset.AllGroups -> stringResource(Res.string.weights_subset_all_groups)
			null -> null
		}
	}

	if (labelKey.startsWith(WeightParameterKeys.BIND_METHOD_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(WeightParameterKeys.BIND_METHOD_CHOICE_PREFIX)

		return when (BindMethod.entries.firstOrNull { method -> method.parameterKey == key }) {
			BindMethod.Automatic -> stringResource(Res.string.weights_bind_method_automatic)
			BindMethod.Envelope -> stringResource(Res.string.weights_bind_method_envelope)
			BindMethod.EmptyGroups -> stringResource(Res.string.weights_bind_method_empty)
			null -> null
		}
	}

	if (labelKey.startsWith(MeshGenerationParameterKeys.PRESET_CHOICE_PREFIX)) {
		val key = labelKey.removePrefix(MeshGenerationParameterKeys.PRESET_CHOICE_PREFIX)

		return when (ArtMeshPreset.entries.firstOrNull { preset -> preset.key == key }) {
			ArtMeshPreset.Standard -> stringResource(Res.string.mesh_preset_standard)
			ArtMeshPreset.Fine -> stringResource(Res.string.mesh_preset_fine)
			ArtMeshPreset.Coarse -> stringResource(Res.string.mesh_preset_coarse)
			null -> null
		}
	}

	return null
}

/**
 * Returns the localized name of an import anchor, shared between the operation strip's Align row and
 * the Import settings row.
 *
 * @param ArtworkAnchor anchor The anchor position.
 * @return String The localized label.
 */
@Composable
internal fun artworkAnchorLabel(anchor: ArtworkAnchor): String =
	when (anchor) {
		ArtworkAnchor.TopLeft -> stringResource(Res.string.import_anchor_top_left)
		ArtworkAnchor.Top -> stringResource(Res.string.import_anchor_top)
		ArtworkAnchor.TopRight -> stringResource(Res.string.import_anchor_top_right)
		ArtworkAnchor.Left -> stringResource(Res.string.import_anchor_left)
		ArtworkAnchor.Center -> stringResource(Res.string.import_anchor_center)
		ArtworkAnchor.Right -> stringResource(Res.string.import_anchor_right)
		ArtworkAnchor.BottomLeft -> stringResource(Res.string.import_anchor_bottom_left)
		ArtworkAnchor.Bottom -> stringResource(Res.string.import_anchor_bottom)
		ArtworkAnchor.BottomRight -> stringResource(Res.string.import_anchor_bottom_right)
	}

/**
 * Returns the localized suffix displayed after a numeric parameter's value for [unit], or null if unitless.
 *
 * @param ParameterUnit unit The parameter's display unit.
 * @return String? The localized unit suffix, or null.
 */
@Composable
internal fun parameterUnitSuffix(unit: ParameterUnit): String? =
	when (unit) {
		ParameterUnit.None -> null
		ParameterUnit.Pixels -> stringResource(Res.string.unit_pixels)
		ParameterUnit.Degrees -> stringResource(Res.string.unit_degrees)
		ParameterUnit.Percent -> stringResource(Res.string.unit_percent)
	}