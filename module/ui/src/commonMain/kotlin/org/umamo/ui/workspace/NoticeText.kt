package org.umamo.ui.workspace

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.resources.*

/**
 * Maps a [org.umamo.edit.Notice.messageKey] to its localized message.  The keys mirror those emitted by
 * :edit (which stays presentation-free, so it cannot hold display strings itself - the same pattern as
 * the history labels); an unmapped key falls back to a generic message so a newly added notice never
 * renders blank.
 *
 * @param String       messageKey The notice's stable message key.
 * @param List<String> arguments  The values a formatting message substitutes, in placeholder order.
 * @return String The localized notice message.
 */
@Composable
fun noticeText(messageKey: String, arguments: List<String> = emptyList()): String =
	when (messageKey) {
		"notice.transform.onlyDrawables" -> stringResource(Res.string.notice_transform_only_drawables)
		"notice.transform.deformed" -> stringResource(Res.string.notice_transform_deformed)
		"notice.transform.underUnkeyedPose" -> stringResource(Res.string.notice_transform_under_unkeyed_pose)
		"notice.mode.poseNeedsDeformer" -> stringResource(Res.string.notice_mode_pose_needs_deformer)
		"notice.keyform.noTarget" -> stringResource(Res.string.notice_keyform_no_target)
		"notice.pose.noBone" -> stringResource(Res.string.notice_pose_no_bone)
		"notice.bone.angleParameterSkipped" -> stringResource(Res.string.notice_bone_angle_parameter_skipped, *countArguments(arguments, 1))
		"notice.bone.noSideToFlip" -> stringResource(Res.string.notice_bone_no_side_to_flip)
		"notice.bone.sidesAlreadyNamed" -> stringResource(Res.string.notice_bone_sides_already_named)
		"notice.keyform.noParameter" -> stringResource(Res.string.notice_keyform_no_parameter)
		"notice.parameter.deleteChangedRest" -> stringResource(Res.string.notice_parameter_delete_changed_rest, *countArguments(arguments, 1))
		"notice.merge.needsVertices" -> stringResource(Res.string.notice_merge_needs_vertices)
		"notice.toShape.nothing" -> stringResource(Res.string.notice_to_shape_nothing)
		"notice.connect.needsTwoVertices" -> stringResource(Res.string.notice_connect_needs_two_vertices)
		"notice.connect.refused" -> stringResource(Res.string.notice_connect_refused)
		"notice.rip.nothing" -> stringResource(Res.string.notice_rip_nothing)
		"notice.mesh.generated" -> stringResource(Res.string.notice_mesh_generated, *countArguments(arguments, 1))
		"notice.mesh.generatedWithSkips" -> stringResource(Res.string.notice_mesh_generated_with_skips, *countArguments(arguments, 2))
		"notice.mesh.generatedCoarser" -> stringResource(Res.string.notice_mesh_generated_coarser, *countArguments(arguments, 2))
		"notice.mesh.generatedRefit" -> stringResource(Res.string.notice_mesh_generated_refit, *countArguments(arguments, 2))
		"notice.mesh.pinnedWithoutRoom" -> stringResource(Res.string.notice_mesh_pinned_without_room, *countArguments(arguments, 2))
		"notice.mesh.overBudget" -> stringResource(Res.string.notice_mesh_over_budget, *countArguments(arguments, 2))
		"notice.mesh.gluedThroughout" -> stringResource(Res.string.notice_mesh_glued_throughout, *countArguments(arguments, 2))
		"notice.mesh.skinned" -> stringResource(Res.string.notice_mesh_skinned, *countArguments(arguments, 2))
		"notice.mesh.noneGenerated" -> stringResource(Res.string.notice_mesh_none_generated)
		"notice.mesh.packRefused" -> stringResource(Res.string.notice_mesh_pack_refused)
		"notice.mesh.superseded" -> stringResource(Res.string.notice_mesh_superseded)
		"notice.mesh.noTargets" -> stringResource(Res.string.notice_mesh_no_targets)
		"notice.uv.noUvs" -> stringResource(Res.string.notice_uv_no_uvs)
		"notice.uv.noSelection" -> stringResource(Res.string.notice_uv_no_selection)
		"notice.uv.noEditableGeometry" -> stringResource(Res.string.notice_uv_no_editable_geometry)
		"notice.uv.placement.layerAddressed" -> stringResource(Res.string.notice_uv_placement_layer_addressed)
		"notice.uv.placement.noPlacedArt" -> stringResource(Res.string.notice_uv_placement_no_placed_art)
		"notice.uv.placement.pageViewOnly" -> stringResource(Res.string.notice_uv_placement_page_view_only)
		"notice.uv.placement.notOnPage" -> stringResource(Res.string.notice_uv_placement_not_on_page)
		"notice.uv.placement.notDerivable" -> stringResource(Res.string.notice_uv_placement_not_derivable)
		"notice.uv.placement.overlap" -> stringResource(Res.string.notice_uv_placement_overlap)
		"notice.uv.placement.offPage" -> stringResource(Res.string.notice_uv_placement_off_page)
		"notice.uv.placement.pinned" -> stringResource(Res.string.notice_uv_placement_pinned)
		"notice.edit.noEditableGeometry" -> stringResource(Res.string.notice_edit_no_editable_geometry)
		"notice.edit.boneHasNoPivot" -> stringResource(Res.string.notice_edit_bone_has_no_pivot)
		"notice.edit.boneHiddenAtRest" -> stringResource(Res.string.notice_edit_bone_hidden_at_rest)
		"notice.edit.boneDuplicateNeedsWhole" -> stringResource(Res.string.notice_edit_bone_duplicate_needs_whole)
		"notice.edit.skinWeightsDiffer" -> stringResource(Res.string.notice_edit_skin_weights_differ)
		"notice.weights.groupNotDrawn" -> stringResource(Res.string.notice_weights_group_not_drawn, arguments.firstOrNull().orEmpty())
		"notice.weights.groupOutOfReach" -> stringResource(Res.string.notice_weights_group_out_of_reach, arguments.firstOrNull().orEmpty())
		"notice.bind.noMesh" -> stringResource(Res.string.notice_bind_no_mesh, *countArguments(arguments, 1))
		"notice.bind.notDrawn" -> stringResource(Res.string.notice_bind_not_drawn, *countArguments(arguments, 1))
		"notice.bind.bonesLeftOut" -> stringResource(Res.string.notice_bind_bones_left_out, *countArguments(arguments, 1))
		"notice.bind.warpsWithNoBone" -> stringResource(Res.string.notice_bind_warps_with_no_bone, *countArguments(arguments, 1))
		"notice.bind.blendShapes" -> stringResource(Res.string.notice_bind_blend_shapes, *countArguments(arguments, 1))
		"notice.bind.notes" -> stringResource(Res.string.notice_bind_notes)
		"notice.edit.boneChildrenMoved" -> stringResource(Res.string.notice_edit_bone_children_moved, *countArguments(arguments, 1))
		"notice.edit.warpHasNoLattice" -> stringResource(Res.string.notice_edit_warp_has_no_lattice)
		"notice.edit.warpHiddenAtRest" -> stringResource(Res.string.notice_edit_warp_hidden_at_rest)
		"notice.edit.latticeChildrenMoved" -> stringResource(Res.string.notice_edit_lattice_children_moved, *countArguments(arguments, 1))
		"notice.lattice.resampled" -> stringResource(Res.string.notice_lattice_resampled)
		"notice.lattice.resampledChildrenMoved" -> stringResource(Res.string.notice_lattice_resampled_children_moved, *countArguments(arguments, 1))
		"notice.display.partialSourceArtwork" -> stringResource(Res.string.notice_display_partial_source_artwork)
		"notice.display.sourceArtworkUnavailable" -> stringResource(Res.string.notice_display_source_artwork_unavailable)
		"notice.atlas.repacked" -> stringResource(Res.string.notice_atlas_repacked)
		"notice.import.artworkNotes" -> stringResource(Res.string.notice_import_artwork_notes)
		"notice.import.skinningKept" -> stringResource(Res.string.notice_import_skinning_kept, *countArguments(arguments, 1))
		"notice.import.artworkAdded" -> stringResource(Res.string.notice_import_artwork_added)
		"notice.document.saving" -> stringResource(Res.string.notice_document_saving)
		"notice.document.saved" -> stringResource(Res.string.notice_document_saved, arguments.firstOrNull().orEmpty())
		"notice.document.saveBusy" -> stringResource(Res.string.notice_document_save_busy)
		"notice.document.exportingImage" -> stringResource(Res.string.notice_document_exporting_image)
		"notice.document.exportedImage" -> stringResource(Res.string.notice_document_exported_image, arguments.firstOrNull().orEmpty())
		"notice.document.waitingForSave" -> stringResource(Res.string.notice_document_waiting_for_save)
		"notice.document.exportedModel" -> stringResource(Res.string.notice_document_exported_model, arguments.firstOrNull().orEmpty())
		"notice.document.exportBusy" -> stringResource(Res.string.notice_document_export_busy)
		"notice.document.waitingForExport" -> stringResource(Res.string.notice_document_waiting_for_export)
		"notice.document.openBusy" -> stringResource(Res.string.notice_document_open_busy)
		"notice.document.cmo3Loss" -> stringResource(Res.string.notice_document_cmo3_loss)
		"notice.document.moc3Loss" -> stringResource(Res.string.notice_document_moc3_loss)
		"notice.import.artworkSuperseded" -> stringResource(Res.string.notice_import_artwork_superseded)
		"notice.import.bakedAtlas" -> stringResource(Res.string.notice_import_baked_atlas)
		"notice.import.noArtLayers" -> stringResource(Res.string.notice_import_no_art_layers)
		"notice.reload.done" -> stringResource(Res.string.notice_reload_done, *countArguments(arguments, 3))
		"notice.reload.notes" -> stringResource(Res.string.notice_reload_notes, *countArguments(arguments, 4))
		"notice.reload.outgrown" -> stringResource(Res.string.notice_reload_outgrown, *countArguments(arguments, 4))
		"notice.watch.changed" -> stringResource(Res.string.notice_watch_changed, *countArguments(arguments, 1))
		"notice.watch.staleAtOpen" -> stringResource(Res.string.notice_watch_stale_at_open, *countArguments(arguments, 1))
		"notice.watch.missing" -> stringResource(Res.string.notice_watch_missing, arguments.firstOrNull().orEmpty())
		"notice.reload.noChanges" -> stringResource(Res.string.notice_reload_no_changes)
		"notice.reload.noFiles" -> stringResource(Res.string.notice_reload_no_files)
		"notice.relink.pulled" -> stringResource(Res.string.notice_relink_pulled)
		"notice.relink.bindingOnly" -> stringResource(Res.string.notice_relink_binding_only)
		"notice.relink.pulledFromDocument" -> stringResource(Res.string.notice_relink_pulled_from_document)
		"notice.relink.outgrown" -> stringResource(Res.string.notice_relink_outgrown)
		"notice.match.done" -> stringResource(Res.string.notice_match_done, *countArguments(arguments, 2))
		"notice.match.outgrown" -> stringResource(Res.string.notice_match_outgrown, *countArguments(arguments, 2))
		"notice.match.noFiles" -> stringResource(Res.string.notice_match_no_files)
		"notice.match.nothing" -> stringResource(Res.string.notice_match_nothing)
		"notice.match.noCandidates" -> stringResource(Res.string.notice_match_no_candidates)
		"notice.replace.done" -> stringResource(Res.string.notice_replace_done, *countArguments(arguments, 3))
		"notice.replace.outgrown" -> stringResource(Res.string.notice_replace_outgrown, *countArguments(arguments, 3))
		"notice.atlas.repackSuperseded" -> stringResource(Res.string.notice_atlas_repack_superseded)
		"notice.atlas.repackUnchanged" -> stringResource(Res.string.notice_atlas_repack_unchanged)
		"notice.proportional.on" -> stringResource(Res.string.notice_proportional_on)
		"notice.proportional.off" -> stringResource(Res.string.notice_proportional_off)
		"notice.proportional.connected.on" -> stringResource(Res.string.notice_proportional_connected_on)
		"notice.proportional.connected.off" -> stringResource(Res.string.notice_proportional_connected_off)
		"notice.depthSurface.unchanged" -> stringResource(Res.string.notice_depth_surface_unchanged)
		"notice.depthSurface.flat" -> stringResource(Res.string.notice_depth_surface_flat)
		"notice.depthSurface.cylinder" -> stringResource(Res.string.notice_depth_surface_cylinder)
		"notice.depthSurface.sphere" -> stringResource(Res.string.notice_depth_surface_sphere)
		"notice.reparent.placeNotKept" -> stringResource(Res.string.notice_reparent_place_not_kept, arguments.firstOrNull().orEmpty())
		"notice.reparent.placesNotKept" -> stringResource(Res.string.notice_reparent_places_not_kept, *countArguments(arguments, 1))
		"notice.parent.heldBack" -> stringResource(Res.string.notice_parent_held_back, *countArguments(arguments, 1))
		"notice.clipboard.cut" -> stringResource(Res.string.notice_clipboard_cut, *countArguments(arguments, 1))
		"notice.clipboard.copied" -> stringResource(Res.string.notice_clipboard_copied, *countArguments(arguments, 1))
		"notice.clipboard.pasted" -> stringResource(Res.string.notice_clipboard_pasted, *countArguments(arguments, 1))
		"notice.clipboard.pastedWithoutLinks" -> stringResource(Res.string.notice_clipboard_pasted_without_links, *countArguments(arguments, 2))
		"notice.clipboard.cutKeys" -> stringResource(Res.string.notice_clipboard_cut_keys, *countArguments(arguments, 1))
		"notice.clipboard.copiedKeys" -> stringResource(Res.string.notice_clipboard_copied_keys, *countArguments(arguments, 1))
		"notice.clipboard.pastedKeys" -> stringResource(Res.string.notice_clipboard_pasted_keys, *countArguments(arguments, 1))
		"notice.clipboard.pastedKeysInRange" -> stringResource(Res.string.notice_clipboard_pasted_keys_in_range, *countArguments(arguments, 2))
		"notice.clipboard.pastedKeysThatFit" -> stringResource(Res.string.notice_clipboard_pasted_keys_that_fit, *countArguments(arguments, 2))
		"notice.clipboard.superseded" -> stringResource(Res.string.notice_clipboard_superseded)
		"notice.clipboard.bakedAtlas" -> stringResource(Res.string.notice_clipboard_baked_atlas)
		"notice.clipboard.pageArt" -> stringResource(Res.string.notice_clipboard_page_art)
		"notice.clipboard.unreadableArt" -> stringResource(Res.string.notice_clipboard_unreadable_art, *countArguments(arguments, 1))
		"notice.relation.copySkipped" -> stringResource(Res.string.notice_relation_copy_skipped, *countArguments(arguments, 1))
		else -> stringResource(Res.string.notice_unknown)
	}

/**
 * The first [count] arguments as integers for a message that formats counts, zero for any the notice
 * did not carry - a placeholder must never go unfilled.
 *
 * @param List<String> arguments The notice's arguments.
 * @param Int          count     How many the message formats.
 * @return Array<Any> The values to substitute.
 */
private fun countArguments(arguments: List<String>, count: Int): Array<Any> =
	Array(count) { index -> arguments.getOrNull(index)?.toIntOrNull() ?: 0 }