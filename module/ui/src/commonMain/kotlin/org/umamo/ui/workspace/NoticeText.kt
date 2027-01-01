package org.umamo.ui.workspace

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.resources.*

/**
 * Maps a [org.umamo.edit.Notice.messageKey] to its localized message.  Unmapped keys fall back to a generic message.
 *
 * @param String       messageKey The notice's stable message key.
 * @param List<String> arguments  The values substituted for placeholders, in order.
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
		"notice.bone.angleParameterSkipped" -> countedText(Res.plurals.notice_bone_angle_parameter_skipped, arguments)
		"notice.bone.noSideToFlip" -> stringResource(Res.string.notice_bone_no_side_to_flip)
		"notice.bone.sidesAlreadyNamed" -> stringResource(Res.string.notice_bone_sides_already_named)
		"notice.keyform.noParameter" -> stringResource(Res.string.notice_keyform_no_parameter)
		"notice.parameter.deleteChangedRest" -> countedText(Res.plurals.notice_parameter_delete_changed_rest, arguments)
		"notice.merge.needsVertices" -> stringResource(Res.string.notice_merge_needs_vertices)
		"notice.toShape.nothing" -> stringResource(Res.string.notice_to_shape_nothing)
		"notice.defaultForm.set" -> countedText(Res.plurals.notice_default_form_set, arguments)
		"notice.defaultForm.alreadySet" -> stringResource(Res.string.notice_default_form_already_set)
		"notice.defaultForm.nothingToSet" -> stringResource(Res.string.notice_default_form_nothing_to_set)
		"notice.defaultForm.nothingSelected" -> stringResource(Res.string.notice_default_form_nothing_selected)
		"notice.defaultForm.alreadyReset" -> stringResource(Res.string.notice_default_form_already_reset)
		"notice.defaultForm.alreadyUvShape" -> stringResource(Res.string.notice_default_form_already_uv_shape)
		"notice.defaultForm.noUvShape" -> countedText(Res.plurals.notice_default_form_no_uv_shape, arguments)
		"notice.connect.needsTwoVertices" -> stringResource(Res.string.notice_connect_needs_two_vertices)
		"notice.connect.refused" -> stringResource(Res.string.notice_connect_refused)
		"notice.rip.nothing" -> stringResource(Res.string.notice_rip_nothing)
		"notice.mesh.generated" -> countedText(Res.plurals.notice_mesh_generated, arguments)
		"notice.mesh.generatedWithSkips" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_generated_with_skips, arguments)
		"notice.mesh.generatedCoarser" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_generated_coarser, arguments)
		"notice.mesh.generatedRefit" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_generated_refit, arguments)
		"notice.mesh.pinnedWithoutRoom" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_pinned_without_room, arguments)
		"notice.mesh.overBudget" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_over_budget, arguments)
		"notice.mesh.gluedThroughout" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_glued_throughout, arguments)
		"notice.mesh.skinned" -> twoCountsText(Res.plurals.notice_mesh_generated, Res.plurals.notice_mesh_skinned, arguments)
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
		"notice.edit.boneCopyNeedsWhole" -> stringResource(Res.string.notice_edit_bone_copy_needs_whole)
		"notice.edit.skinWeightsDiffer" -> stringResource(Res.string.notice_edit_skin_weights_differ)
		"notice.modifier.subdivide.tooManyVertices" -> stringResource(Res.string.notice_modifier_subdivide_too_many_vertices, arguments.firstOrNull().orEmpty())
		"notice.modifier.subdivide.tooManyVerticesTogether" -> stringResource(Res.string.notice_modifier_subdivide_too_many_vertices_together, arguments.firstOrNull().orEmpty())
		"notice.modifier.subdivide.outOfReach" -> stringResource(Res.string.notice_modifier_subdivide_out_of_reach)
		"notice.weights.groupNotDrawn" -> stringResource(Res.string.notice_weights_group_not_drawn, arguments.firstOrNull().orEmpty())
		"notice.weights.groupOutOfReach" -> stringResource(Res.string.notice_weights_group_out_of_reach, arguments.firstOrNull().orEmpty())
		"notice.bind.noMesh" -> countedText(Res.plurals.notice_bind_no_mesh, arguments)
		"notice.bind.notDrawn" -> countedText(Res.plurals.notice_bind_not_drawn, arguments)
		"notice.bind.bonesLeftOut" -> countedText(Res.plurals.notice_bind_bones_left_out, arguments)
		"notice.bind.warpsWithNoBone" -> countedText(Res.plurals.notice_bind_warps_with_no_bone, arguments)
		"notice.bind.blendShapes" -> countedText(Res.plurals.notice_bind_blend_shapes, arguments)
		"notice.bind.notes" -> stringResource(Res.string.notice_bind_notes)
		"notice.edit.boneChildrenMoved" -> countedText(Res.plurals.notice_edit_bone_children_moved, arguments)
		"notice.edit.warpHasNoLattice" -> stringResource(Res.string.notice_edit_warp_has_no_lattice)
		"notice.edit.warpHiddenAtRest" -> stringResource(Res.string.notice_edit_warp_hidden_at_rest)
		"notice.edit.latticeChildrenMoved" -> countedText(Res.plurals.notice_edit_lattice_children_moved, arguments)
		"notice.lattice.resampled" -> twoSentencesText(stringResource(Res.string.notice_lattice_resampled), stringResource(Res.string.notice_lattice_resampled_check))
		"notice.lattice.resampledChildrenMoved" -> twoSentencesText(stringResource(Res.string.notice_lattice_resampled), countedText(Res.plurals.notice_lattice_resampled_children_moved, arguments))
		"notice.display.partialSourceArtwork" -> stringResource(Res.string.notice_display_partial_source_artwork)
		"notice.display.sourceArtworkUnavailable" -> stringResource(Res.string.notice_display_source_artwork_unavailable)
		"notice.atlas.repacked" -> stringResource(Res.string.notice_atlas_repacked)
		"notice.import.artworkNotes" -> stringResource(Res.string.notice_import_artwork_notes)
		"notice.import.skinningKept" -> countedText(Res.plurals.notice_import_skinning_kept, arguments)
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
		"notice.document.waitingForCopy" -> stringResource(Res.string.notice_document_waiting_for_copy)
		"notice.document.openBusy" -> stringResource(Res.string.notice_document_open_busy)
		"notice.document.cmo3Loss" -> stringResource(Res.string.notice_document_cmo3_loss)
		"notice.document.moc3Loss" -> stringResource(Res.string.notice_document_moc3_loss)
		"notice.import.artworkSuperseded" -> stringResource(Res.string.notice_import_artwork_superseded)
		"notice.import.bakedAtlas" -> stringResource(Res.string.notice_import_baked_atlas)
		"notice.import.noArtLayers" -> stringResource(Res.string.notice_import_no_art_layers)
		"notice.reload.done" -> stringResource(Res.string.notice_reload_done, *countArguments(arguments, 3))
		"notice.reload.notes" -> stringResource(Res.string.notice_reload_notes, *countArguments(arguments, 4))
		"notice.reload.outgrown" -> twoSentencesText(stringResource(Res.string.notice_reload_notes, *countArguments(arguments, 4)), stringResource(Res.string.notice_layers_past_mesh_edges))
		"notice.watch.changed" -> countedText(Res.plurals.notice_watch_changed, arguments)
		"notice.watch.staleAtOpen" -> countedText(Res.plurals.notice_watch_stale_at_open, arguments)
		"notice.watch.missing" -> stringResource(Res.string.notice_watch_missing, arguments.firstOrNull().orEmpty())
		"notice.reload.noChanges" -> stringResource(Res.string.notice_reload_no_changes)
		"notice.reload.noFiles" -> stringResource(Res.string.notice_reload_no_files)
		"notice.relink.pulled" -> stringResource(Res.string.notice_relink_pulled)
		"notice.relink.bindingOnly" -> stringResource(Res.string.notice_relink_binding_only)
		"notice.relink.pulledFromDocument" -> stringResource(Res.string.notice_relink_pulled_from_document)
		"notice.relink.outgrown" -> twoSentencesText(stringResource(Res.string.notice_relink_done), stringResource(Res.string.notice_layers_past_mesh_edges))
		"notice.match.done" -> countedText(Res.plurals.notice_match_done, arguments, 2)
		"notice.match.outgrown" -> twoSentencesText(countedText(Res.plurals.notice_match_done, arguments, 2), stringResource(Res.string.notice_layers_past_mesh_edges))
		"notice.match.noFiles" -> stringResource(Res.string.notice_match_no_files)
		"notice.match.nothing" -> stringResource(Res.string.notice_match_nothing)
		"notice.match.noCandidates" -> stringResource(Res.string.notice_match_no_candidates)
		"notice.replace.done" -> countedText(Res.plurals.notice_replace_done, arguments, 3)
		"notice.replace.outgrown" -> twoSentencesText(countedText(Res.plurals.notice_replace_done, arguments, 3), stringResource(Res.string.notice_layers_past_mesh_edges))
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
		"notice.reparent.placesNotKept" -> countedText(Res.plurals.notice_reparent_places_not_kept, arguments)
		"notice.parent.heldBack" -> countedText(Res.plurals.notice_parent_held_back, arguments)
		"notice.clipboard.cut" -> countedText(Res.plurals.notice_clipboard_cut, arguments)
		"notice.clipboard.copied" -> countedText(Res.plurals.notice_clipboard_copied, arguments)
		"notice.clipboard.pasted" -> countedText(Res.plurals.notice_clipboard_pasted, arguments)
		"notice.clipboard.pastedWithoutLinks" -> twoCountsText(Res.plurals.notice_clipboard_pasted, Res.plurals.notice_clipboard_pasted_without_links, arguments)
		"notice.clipboard.pastedWithoutUncopied" -> twoCountsText(Res.plurals.notice_clipboard_pasted, Res.plurals.notice_clipboard_pasted_without_uncopied, arguments)
		"notice.clipboard.pastedTooLarge" -> twoCountsText(Res.plurals.notice_clipboard_pasted, Res.plurals.notice_clipboard_pasted_too_large, arguments)
		"notice.clipboard.pastedNotes" -> twoCountsText(Res.plurals.notice_clipboard_pasted, Res.plurals.notice_clipboard_pasted_notes, arguments)
		"notice.clipboard.cutKeys" -> countedText(Res.plurals.notice_clipboard_cut_keys, arguments)
		"notice.clipboard.copiedKeys" -> countedText(Res.plurals.notice_clipboard_copied_keys, arguments)
		"notice.clipboard.pastedKeys" -> countedText(Res.plurals.notice_clipboard_pasted_keys, arguments)
		"notice.clipboard.pastedKeysInRange" -> twoCountsText(Res.plurals.notice_clipboard_pasted_keys, Res.plurals.notice_clipboard_pasted_keys_in_range, arguments)
		"notice.clipboard.pastedKeysThatFit" -> twoCountsText(Res.plurals.notice_clipboard_pasted_keys, Res.plurals.notice_clipboard_pasted_keys_that_fit, arguments)
		"notice.clipboard.copiedVertices" -> countedText(Res.plurals.notice_clipboard_copied_vertices, arguments)
		"notice.clipboard.pastedVertices" -> countedText(Res.plurals.notice_clipboard_pasted_vertices, arguments)
		"notice.clipboard.pastedVerticesOutsideArt" -> twoCountsText(Res.plurals.notice_clipboard_pasted_vertices, Res.plurals.notice_clipboard_pasted_vertices_outside_art, arguments)
		"notice.clipboard.pastedVerticesGlueOffFaces" -> twoCountsText(Res.plurals.notice_clipboard_pasted_vertices, Res.plurals.notice_clipboard_pasted_vertices_glue_off_faces, arguments)
		"notice.clipboard.noFacesToPasteOnto" -> stringResource(Res.string.notice_clipboard_no_faces_to_paste_onto)
		"notice.clipboard.verticesNotDrawn" -> stringResource(Res.string.notice_clipboard_vertices_not_drawn)
		"notice.clipboard.unreadableCopy" -> stringResource(Res.string.notice_clipboard_unreadable_copy)
		"notice.clipboard.failed" -> stringResource(Res.string.notice_clipboard_failed)
		"notice.clipboard.superseded" -> stringResource(Res.string.notice_clipboard_superseded)
		"notice.clipboard.bakedAtlas" -> stringResource(Res.string.notice_clipboard_baked_atlas)
		"notice.clipboard.pageArt" -> stringResource(Res.string.notice_clipboard_page_art)
		"notice.clipboard.unreadableArt" -> countedText(Res.plurals.notice_clipboard_unreadable_art, arguments)
		"notice.relation.copySkipped" -> countedText(Res.plurals.notice_relation_copy_skipped, arguments)
		else -> stringResource(Res.string.notice_unknown)
	}

/**
 * A message about a number of things, in the form the UI language uses for its first count.
 *
 * @param PluralStringResource resource         The message.
 * @param List<String>         arguments        The notice's arguments.
 * @param Int                  placeholderCount How many counts the message shows.
 * @return String The localized message.
 */
@Composable
private fun countedText(resource: PluralStringResource, arguments: List<String>, placeholderCount: Int = 1): String {
	val counts = countArguments(arguments, placeholderCount)

	return pluralStringResource(resource, counts.first(), *counts)
}

/**
 * A message about two numbers of things, as two sentences so that each is in the form its own count needs.
 *
 * @param PluralStringResource first     The sentence about the notice's first count.
 * @param PluralStringResource second    The sentence about its second count.
 * @param List<String>         arguments The notice's arguments.
 * @return String The localized message.
 */
@Composable
private fun twoCountsText(first: PluralStringResource, second: PluralStringResource, arguments: List<String>): String =
	twoSentencesText(countedText(first, arguments), countedText(second, arguments.drop(1)))

/**
 * Joins two localized sentences with the gap the UI language puts between sentences.
 *
 * @param String first  The first sentence.
 * @param String second The sentence that follows it.
 * @return String The joined message.
 */
@Composable
private fun twoSentencesText(first: String, second: String): String = stringResource(Res.string.notice_two_sentences, first, second)

/**
 * Returns the first [count] arguments as integers, defaulting missing or non-numeric entries to zero.
 *
 * @param List<String> arguments The notice's arguments.
 * @param Int          count     The number of count placeholders to fill.
 * @return Array<Int> The values to substitute.
 */
private fun countArguments(arguments: List<String>, count: Int): Array<Int> =
	Array(count) { index -> arguments.getOrNull(index)?.toIntOrNull() ?: 0 }