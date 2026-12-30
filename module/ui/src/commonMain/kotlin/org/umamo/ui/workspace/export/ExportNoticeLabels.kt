package org.umamo.ui.workspace.export

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.interop.ChannelDemotionCause
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportFormat
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.KeyformBundleRejection
import org.umamo.runtime.model.FormChannel
import org.umamo.ui.properties.formChannelLabelRes
import org.umamo.ui.properties.runtimeFeatureLabelRes
import org.umamo.ui.resources.*

/*
 * Localized strings for export reports.  `:interop` emits structured [ExportNoticeReason] values;
 * each mapping here uses an exhaustive `when` so new reasons fail to compile until localized.
 */

/** How many affected entities an export notice spells out before counting the rest. */
private const val SUBJECTS_SHOWN: Int = 8

/**
 * A localizable sentence resource paired with its format arguments, bound in the same `when` arm so
 * parameterized reasons cannot mismatch their placeholders.
 */
sealed interface ExportNoticePhrase {
	/** The sentence template's catalog key. */
	val key: String

	/** The template's format arguments, in placeholder order. */
	val arguments: List<ExportNoticeArgument>

	/**
	 * A sentence that reads the same however many objects it is about.
	 *
	 * @property StringResource resource  The sentence template.
	 * @property List           arguments Its format arguments, in placeholder order.
	 */
	class Sentence(
		val resource: StringResource,
		override val arguments: List<ExportNoticeArgument> = emptyList(),
	) : ExportNoticePhrase {
		override val key: String get() = resource.key
	}

	/**
	 * A sentence worded for how many objects it is about.
	 *
	 * @property PluralStringResource resource  The sentence template.
	 * @property Int                  count     How many objects, which picks the form.
	 * @property List                 arguments Its format arguments, in placeholder order.
	 */
	class Counted(
		val resource: PluralStringResource,
		val count: Int,
		override val arguments: List<ExportNoticeArgument>,
	) : ExportNoticePhrase {
		override val key: String get() = resource.key
	}
}

/** One format argument of an [ExportNoticePhrase]. */
sealed interface ExportNoticeArgument {
	/**
	 * A value substituted verbatim (such as a count or document id).
	 *
	 * @property Any value The value to format.
	 */
	data class Literal(val value: Any) : ExportNoticeArgument

	/**
	 * Another phrase, resolved and substituted as text.
	 *
	 * @property ExportNoticePhrase phrase The nested sentence.
	 */
	data class Nested(val phrase: ExportNoticePhrase) : ExportNoticeArgument
}

/**
 * The [StringResource] naming an entity category, the bracketed prefix on a notice line.
 *
 * @param ExportEntityCategory category The category to label.
 * @return StringResource The localized label resource.
 */
fun exportEntityCategoryLabelRes(category: ExportEntityCategory): StringResource =
	when (category) {
		ExportEntityCategory.Parameter -> Res.string.export_category_parameter
		ExportEntityCategory.ParameterGroup -> Res.string.export_category_parameter_group
		ExportEntityCategory.Part -> Res.string.export_category_part
		ExportEntityCategory.Deformer -> Res.string.export_category_deformer
		ExportEntityCategory.Drawable -> Res.string.export_category_drawable
		ExportEntityCategory.Glue -> Res.string.export_category_glue
		ExportEntityCategory.Document -> Res.string.export_category_document
		ExportEntityCategory.Keyform -> Res.string.export_category_keyform
	}

/**
 * The sentence explaining why one export notice fired.
 *
 * @param ExportNoticeReason reason The reason to phrase.
 * @return ExportNoticePhrase The sentence and its arguments.
 */
fun exportNoticeReasonPhrase(reason: ExportNoticeReason): ExportNoticePhrase =
	when (reason) {
		// Shared by both export paths.
		ExportNoticeReason.DrawableHasNoMesh -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_drawable_has_no_mesh)
		}

		is ExportNoticeReason.LatticeDepthFlattened -> {
			namesPhrase(Res.plurals.export_reason_lattice_depth_flattened, reason.warpNames)
		}

		is ExportNoticeReason.BoneEnvelopesDropped -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_bone_envelopes_dropped, listOf(ExportNoticeArgument.Literal(reason.boneNames.joinToString())))
		}

		is ExportNoticeReason.LooseEdgesDropped -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_loose_edges_dropped, listOf(ExportNoticeArgument.Literal(reason.drawableNames.joinToString())))
		}

		is ExportNoticeReason.SkinEdgesDropped -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_skin_edges_dropped, listOf(ExportNoticeArgument.Literal(reason.drawableNames.joinToString())))
		}

		is ExportNoticeReason.SkinWeightsReduced -> {
			namesPhrase(Res.plurals.export_reason_skin_weights_reduced, reason.drawableNames)
		}

		is ExportNoticeReason.SkinGlueWeakened -> {
			namesPhrase(Res.plurals.export_reason_skin_glue_weakened, reason.drawableNames)
		}

		is ExportNoticeReason.SkinReopensInPieces -> {
			namesPhrase(Res.plurals.export_reason_skin_reopens_in_pieces, reason.drawableNames)
		}

		is ExportNoticeReason.DeformPathsDropped -> {
			namesPhrase(Res.plurals.export_reason_deform_paths_dropped, reason.drawableNames)
		}

		// MOC3 lowering.
		is ExportNoticeReason.ChannelDemotedToStatic -> {
			val sentence =
				when (reason.cause) {
					ChannelDemotionCause.ChannelCannotRefineOntoUnion -> Res.string.export_reason_channel_demoted_to_static
					ChannelDemotionCause.GeometryCannotRefineOntoChannelKeys -> Res.string.export_reason_channel_demoted_by_geometry
				}

			ExportNoticePhrase.Sentence(sentence, listOf(ExportNoticeArgument.Nested(channelPhrase(reason.channel))))
		}

		is ExportNoticeReason.KeyformsDemotedToStatic -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_keyforms_demoted_to_static,
				listOf(ExportNoticeArgument.Nested(keyformBundleRejectionPhrase(reason.rejection))),
			)
		}

		ExportNoticeReason.SketchPartIsNotRuntimeContent -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_guide_part_not_runtime_content)
		}

		ExportNoticeReason.HiddenPartOmittedByExportOption -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_hidden_part_omitted_by_option)
		}

		ExportNoticeReason.HiddenDrawableOmittedByExportOption -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_hidden_drawable_omitted_by_option)
		}

		is ExportNoticeReason.VertexCountExceedsIndexWidth -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_vertex_count_exceeds_index_width,
				listOf(
					ExportNoticeArgument.Literal(reason.vertexCount),
					ExportNoticeArgument.Literal(reason.maximumVertexCount),
				),
			)
		}

		ExportNoticeReason.NoAtlasPageBound -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_atlas_page_bound)
		}

		is ExportNoticeReason.ClippingMaskNotInExport -> {
			namesPhrase(Res.plurals.export_reason_clipping_mask_not_in_export, reason.maskDrawableIds)
		}

		ExportNoticeReason.OffscreenMaskNotInExport -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_offscreen_mask_not_in_export)
		}

		ExportNoticeReason.WarpDeformerHasNoLattice -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_warp_has_no_lattice)
		}

		ExportNoticeReason.RotationDeformerHasNoPivot -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_rotation_has_no_pivot)
		}

		ExportNoticeReason.GlueNamesAnUnknownDrawable -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_glue_names_unknown_drawable)
		}

		is ExportNoticeReason.IdTruncated -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_id_truncated,
				listOf(
					ExportNoticeArgument.Literal(reason.recordByteWidth),
					ExportNoticeArgument.Literal(reason.writtenId),
				),
			)
		}

		is ExportNoticeReason.IdTruncatedAndDisambiguated -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_id_truncated_disambiguated,
				listOf(
					ExportNoticeArgument.Literal(reason.recordByteWidth),
					ExportNoticeArgument.Literal(reason.writtenId),
				),
			)
		}

		// CMO3 reconcile.
		ExportNoticeReason.NoMatchingSourceToReconcile -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_matching_source)
		}

		ExportNoticeReason.ParameterKindChangeNotLowered -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_parameter_kind_change)
		}

		ExportNoticeReason.DeformerKindChangeNotLowered -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_deformer_kind_change)
		}

		ExportNoticeReason.DeformerEditNeedsWarpSource -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_deformer_needs_warp_source)
		}

		ExportNoticeReason.DeformerEditNeedsRotationSource -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_deformer_needs_rotation_source)
		}

		ExportNoticeReason.TextureSourceRebindingIsEditorOnly -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_texture_rebinding_editor_only)
		}

		ExportNoticeReason.BaseGeometryVertexCountMismatch -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_base_geometry_vertex_mismatch)
		}

		ExportNoticeReason.NoUvsToReconcile -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_uvs_to_reconcile)
		}

		ExportNoticeReason.DeformerHasNoPartToMoveTo -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_deformer_no_part_to_move_to)
		}

		ExportNoticeReason.StaticDrawOrderShadowedByKeyforms -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_static_draw_order_shadowed)
		}

		ExportNoticeReason.CompositeStaticsShadowedByKeyforms -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_composite_statics_shadowed)
		}

		ExportNoticeReason.PartMasksFlattenToDrawables -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_part_masks_flatten)
		}

		// CMO3 structural creation.
		ExportNoticeReason.NoSourceSetToCreateInto -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_source_set_to_create_into)
		}

		ExportNoticeReason.CreatedEntityHasNoSourceYet -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_created_entity_has_no_source)
		}

		ExportNoticeReason.CreatedGroupIsNotInTheEditedTree -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_created_group_not_in_tree)
		}

		ExportNoticeReason.CreatedDrawableHasNoTextureSource -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_created_drawable_no_texture_source)
		}

		ExportNoticeReason.GluedDrawableHasNoSource -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_glued_drawable_has_no_source)
		}

		// CMO3 mesh topology and glue re-binding.
		is ExportNoticeReason.VertexCountExceedsEdgeTable -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_vertex_count_exceeds_edge_table,
				listOf(
					ExportNoticeArgument.Literal(reason.vertexCount),
					ExportNoticeArgument.Literal(reason.maximumVertexCount),
				),
			)
		}

		ExportNoticeReason.GluedMeshHasNoUidTable -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_glued_mesh_no_uid_table)
		}

		ExportNoticeReason.GluePairIndexesPastUidTable -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_glue_pair_past_uid_table)
		}

		// CMO3 keyforms.
		is ExportNoticeReason.KeyformCannotBundle -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_keyform_cannot_bundle,
				listOf(ExportNoticeArgument.Nested(keyformBundleRejectionPhrase(reason.rejection))),
			)
		}

		is ExportNoticeReason.AxisParameterHasNoSource -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_axis_parameter_no_source,
				listOf(ExportNoticeArgument.Literal(reason.parameterId)),
			)
		}

		is ExportNoticeReason.BlendShapeParameterHasNoSource -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_blend_shape_parameter_no_source,
				listOf(ExportNoticeArgument.Literal(reason.parameterId)),
			)
		}

		is ExportNoticeReason.PhysicsNamesDeletedParameter -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_physics_names_deleted_parameter,
				listOf(ExportNoticeArgument.Literal(reason.settingNames.joinToString(", "))),
			)
		}

		is ExportNoticeReason.SidecarNamesUnwrittenParameters -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_sidecar_names_unwritten_parameters,
				listOf(ExportNoticeArgument.Literal(reason.fileName), ExportNoticeArgument.Literal(reason.parameterIds.joinToString(", "))),
			)
		}

		is ExportNoticeReason.SidecarNamesUnwrittenParts -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_sidecar_names_unwritten_parts,
				listOf(ExportNoticeArgument.Literal(reason.fileName), ExportNoticeArgument.Literal(reason.partIds.joinToString(", "))),
			)
		}

		ExportNoticeReason.KeyformsWithoutBaseMesh -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_keyforms_without_base_mesh)
		}

		ExportNoticeReason.FractionalDrawOrderNotStorable -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_fractional_draw_order)
		}

		ExportNoticeReason.StaticGlueIntensityWithoutKeyforms -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_static_glue_intensity_without_keyforms)
		}

		// CMO3 document fields.
		ExportNoticeReason.NoAuthoredWorldOrigin -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_authored_world_origin)
		}

		ExportNoticeReason.NoRootParameterGroup -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_root_parameter_group)
		}

		ExportNoticeReason.NoRootPart -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_root_part)
		}

		ExportNoticeReason.NoParameterSourceSet -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_parameter_source_set)
		}

		is ExportNoticeReason.CombinedPairReordered -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_combined_pair_reordered,
				listOf(
					ExportNoticeArgument.Literal(reason.horizontalParameterId),
					ExportNoticeArgument.Literal(reason.verticalParameterId),
				),
			)
		}

		ExportNoticeReason.NoCanvasToReconcile -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_canvas_to_reconcile)
		}

		ExportNoticeReason.FractionalCanvasSizeNotStorable -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_fractional_canvas_size)
		}

		ExportNoticeReason.NoTextureManagerToReconcile -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_texture_manager)
		}

		ExportNoticeReason.NoTextureInputForDisplayMode -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_texture_input_for_display)
		}

		ExportNoticeReason.NoAtlasEntryToReconcile -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_no_atlas_entry)
		}

		ExportNoticeReason.AtlasPageNotRecomposed -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_atlas_page_not_recomposed)
		}

		ExportNoticeReason.AtlasTileMetadataNotReconcilable -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_atlas_tile_metadata)
		}

		ExportNoticeReason.AtlasTileRebindingNotLowered -> {
			ExportNoticePhrase.Sentence(Res.string.export_reason_atlas_tile_rebinding)
		}

		is ExportNoticeReason.SourceLayerBindingNotInExport -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_reason_source_layer_binding_not_in_export,
				listOf(ExportNoticeArgument.Literal(reason.sourceName), ExportNoticeArgument.Literal(reason.layerKey)),
			)
		}
	}

/**
 * A sentence about the objects it names, worded for how many there are.
 *
 * @param PluralStringResource resource The sentence template, with the names as its one placeholder.
 * @param List                 names    The objects' names.
 * @return ExportNoticePhrase The sentence and its arguments.
 */
private fun namesPhrase(resource: PluralStringResource, names: List<String>): ExportNoticePhrase =
	ExportNoticePhrase.Counted(resource, names.size, listOf(ExportNoticeArgument.Literal(names.joinToString())))

/**
 * The sentence naming which bundling rule a keyform set broke.
 *
 * @param KeyformBundleRejection rejection The rejection to phrase.
 * @return ExportNoticePhrase The sentence and its arguments.
 */
private fun keyformBundleRejectionPhrase(rejection: KeyformBundleRejection): ExportNoticePhrase =
	when (rejection) {
		KeyformBundleRejection.KeysOutsideGeometrySpan -> {
			ExportNoticePhrase.Sentence(Res.string.export_bundle_keys_outside_geometry_span)
		}

		KeyformBundleRejection.ChannelKeysWithoutGeometry -> {
			ExportNoticePhrase.Sentence(Res.string.export_bundle_channel_keys_without_geometry)
		}

		is KeyformBundleRejection.KeysOutsideChannelSpan -> {
			ExportNoticePhrase.Sentence(
				Res.string.export_bundle_keys_outside_channel_span,
				listOf(ExportNoticeArgument.Nested(channelPhrase(rejection.channel))),
			)
		}
	}

/**
 * A channel's own label as a phrase, so it can nest as another sentence's argument.
 *
 * @param FormChannel channel The channel to name.
 * @return ExportNoticePhrase The label, argument-free.
 */
private fun channelPhrase(channel: FormChannel): ExportNoticePhrase =
	ExportNoticePhrase.Sentence(formChannelLabelRes(channel))

/**
 * Resolves a phrase and its arguments into display text (nesting bottoms out at depth two).
 *
 * @param ExportNoticePhrase phrase The phrase to resolve.
 * @return String The localized sentence.
 */
@Composable
fun exportNoticePhraseText(phrase: ExportNoticePhrase): String {
	val resolved = ArrayList<Any>(phrase.arguments.size)

	for (argument in phrase.arguments) {
		resolved.add(
			when (argument) {
				is ExportNoticeArgument.Literal -> argument.value
				is ExportNoticeArgument.Nested -> exportNoticePhraseText(argument.phrase)
			},
		)
	}

	val formatArguments = resolved.toTypedArray()

	return when (phrase) {
		is ExportNoticePhrase.Sentence -> if (formatArguments.isEmpty()) stringResource(phrase.resource) else stringResource(phrase.resource, *formatArguments)
		is ExportNoticePhrase.Counted -> pluralStringResource(phrase.resource, phrase.count, *formatArguments)
	}
}

/**
 * Builds the multiline export-report alert text with a format-specific header and one localized line
 * per notice.  Document ids stay verbatim.
 *
 * @param ExportReport report The export's advisory report.
 * @return String The multiline alert text.
 */
@Composable
internal fun exportReportMessage(report: ExportReport): String {
	val lines = ArrayList<String>(report.notices.size + 1)
	lines.add(
		stringResource(
			when (report.format) {
				ExportFormat.Cmo3 -> Res.string.export_report_message_cmo3
				ExportFormat.Moc3 -> Res.string.export_report_message_moc3
			},
		),
	)

	for (notice in report.notices) {
		when (notice) {
			is ExportNotice.UnsupportedChange -> {
				val categoryLabel = stringResource(exportEntityCategoryLabelRes(notice.category))
				val reasonText = exportNoticePhraseText(exportNoticeReasonPhrase(notice.reason))
				// A document-level finding has no entity to name; its reason names the field instead.
				lines.add(
					if (notice.subject == null) {
						"• [$categoryLabel] $reasonText"
					} else {
						"• [$categoryLabel] ${notice.subject}: $reasonText"
					},
				)
			}

			is ExportNotice.WeldDivergence -> {
				lines.add("• " + stringResource(Res.string.export_weld_divergence, notice.drawableNames.joinToString()))
			}

			is ExportNotice.MissingSourceArt -> {
				lines.add("• " + pluralStringResource(Res.plurals.export_missing_source_art, notice.pageCount, notice.pageCount))
			}

			is ExportNotice.FeatureStripped -> {
				lines.add(
					"• " +
						stringResource(
							Res.string.export_feature_stripped,
							stringResource(runtimeFeatureLabelRes(notice.feature)),
							abbreviatedSubjects(notice.subjects),
						),
				)
			}
		}
	}

	return lines.joinToString("\n")
}

/**
 * Truncates [subjects] to [SUBJECTS_SHOWN] entries for display, appending a remainder count.
 * The underlying [ExportReport] retains the full list.
 *
 * @param List subjects Affected entity names.
 * @return String The display text.
 */
@Composable
private fun abbreviatedSubjects(subjects: List<String>): String {
	val shown = subjects.take(SUBJECTS_SHOWN)

	if (shown.size == subjects.size) {
		return shown.joinToString()
	}

	val hiddenCount = subjects.size - shown.size

	return shown.joinToString() + " " + pluralStringResource(Res.plurals.export_more_subjects, hiddenCount, hiddenCount)
}