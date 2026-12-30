package org.umamo.ui.properties

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.setAtlasPins
import org.umamo.edit.change.Change
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.PartChange
import org.umamo.edit.keyform.cancelChannelPreview
import org.umamo.edit.keyform.editKeyedChannel
import org.umamo.edit.keyform.previewChannelEdit
import org.umamo.edit.keyform.valueRange
import org.umamo.edit.mesh.LATTICE_DIVISION_MAX
import org.umamo.edit.property.setDeformerFlipX
import org.umamo.edit.property.setDeformerFlipY
import org.umamo.edit.property.setDeformerMultiplyColor
import org.umamo.edit.property.setDeformerOpacity
import org.umamo.edit.property.setDeformerScreenColor
import org.umamo.edit.property.setDrawableAlphaBlendMode
import org.umamo.edit.property.setDrawableBlendMode
import org.umamo.edit.property.setDrawableCulling
import org.umamo.edit.property.setDrawableDrawOrder
import org.umamo.edit.property.setDrawableInvertMask
import org.umamo.edit.property.setDrawableMultiplyColor
import org.umamo.edit.property.setDrawableOpacity
import org.umamo.edit.property.setDrawableScreenColor
import org.umamo.edit.property.setPartComposite
import org.umamo.edit.property.setPartDrawOrder
import org.umamo.edit.property.setPartGroupMode
import org.umamo.edit.property.setPartSketch
import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.displayMultiplyColor
import org.umamo.runtime.model.displayScreenColor
import org.umamo.runtime.model.multiplyColor
import org.umamo.runtime.model.opacity
import org.umamo.runtime.model.screenColor
import org.umamo.ui.action.CommandButton
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.graphics.formatHexColor
import org.umamo.ui.graphics.parseHexColor
import org.umamo.ui.graphics.toColorRgb
import org.umamo.ui.graphics.toComposeColor
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.button.Button
import org.umamo.ui.kit.field.AspectLockFieldPair
import org.umamo.ui.kit.field.HexColorField
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyCheckboxRow
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.kit.field.PropertyLine
import org.umamo.ui.kit.field.SelectField
import org.umamo.ui.kit.field.tint
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.transform.setLatticeSizeAdjustable
import org.umamo.ui.transform.setWarpQuadTransform
import org.umamo.ui.workspace.operationstrip.LocalOperationStripArea
import kotlin.math.roundToInt

/*
 * The Data tab's sections and per-type dispatch.  Its icon and sections resolve from the active item's
 * type (dataTabIcon / dataTabSections).
 */

/** Data (drawable): mesh vertex / triangle counts, and Generate Mesh from Art and Generate Quad Mesh for a drawable with a mesh. */
internal val MeshSection =
	PropertySection(
		id = "data.mesh",
		title = Res.string.properties_section_mesh,
		rows = { context ->
			val mesh = context.activeDrawable()?.mesh
			buildList {
				add(
					PropertyRow(terms = listOf(Res.string.properties_mesh)) { _ ->
						if (mesh != null) {
							PropertyLine(stringResource(Res.string.properties_mesh, mesh.vertexCount, mesh.triangleCount))
						} else {
							PropertyLine(stringResource(Res.string.properties_no_mesh))
						}
					},
				)

				if (mesh != null) {
					add(PropertyRow(terms = listOf(Res.string.cmd_mesh_generate_from_art)) { _ -> CommandButton("mesh.generateFromArt") })
					add(PropertyRow(terms = listOf(Res.string.cmd_mesh_generate_quad)) { _ -> CommandButton("mesh.generateQuad") })
				}
			}
		},
	)

/**
 * Data (drawable): the atlas texture binding, and the tile placement pin when packed on a page.
 */
internal val TextureSection =
	PropertySection(
		id = "data.texture",
		title = Res.string.properties_section_texture,
		rows = { context ->
			val drawable = context.activeDrawable()
			val source = drawable?.textureSourceId
			val tile = drawable?.atlasTileId?.let { tileId -> context.puppet.atlas.tileById[tileId] }
			val session = context.session
			buildList {
				add(
					PropertyRow(terms = listOf(Res.string.properties_texture_source)) { _ ->
						if (source != null) {
							PropertyLine(stringResource(Res.string.properties_texture_source, source.raw))
						} else {
							PropertyLine(stringResource(Res.string.properties_texture_own))
						}
					},
				)

				if (tile?.placement != null) {
					add(
						PropertyRow(terms = listOf(Res.string.properties_field_pinned)) { _ ->
							PropertyCheckboxRow(
								checked = tile.pinned,
								onCheckedChange = { checked -> session?.setAtlasPins(listOf(tile.id), checked) },
								label = stringResource(Res.string.properties_field_pinned),
								description = stringResource(Res.string.properties_field_pinned_description),
							)
						},
					)
				}
			}
		},
	)

/** Data (drawable): draw order, opacity, blend mode, alpha composition, tint colors, back-face culling, and masking. */
internal val BlendSection =
	PropertySection(
		id = "data.blend",
		title = Res.string.properties_section_blend,
		rows = { context ->
			val drawable = context.activeDrawable()

			if (drawable != null) {
				val session = context.session
				val target = context.puppet.runtimeTarget
				listOfNotNull(
					// Draw order is a float here (unlike a part's int) because it blends across poses.
					PropertyRow(terms = listOf(Res.string.properties_field_draw_order)) { _ ->
						KeyableScalarChannelRow(
							label = stringResource(Res.string.properties_field_draw_order),
							description = stringResource(Res.string.properties_field_draw_order_description),
							owner = KeyformOwner.Drawable(drawable.id),
							channel = FormChannel.DRAW_ORDER,
							stored = drawable.drawOrder,
							session = session,
							decimals = 0,
							step = 1f,
							changeFor = { order -> DrawableChange.SetDrawOrder(drawable.id, order) },
							writeStatic = { order -> session?.setDrawableDrawOrder(drawable.id, order) },
						)
					},
					PropertyRow(terms = listOf(Res.string.properties_field_opacity)) { _ ->
						KeyableScalarChannelRow(
							label = stringResource(Res.string.properties_field_opacity),
							description = stringResource(Res.string.properties_field_opacity_description),
							owner = KeyformOwner.Drawable(drawable.id),
							channel = FormChannel.OPACITY,
							stored = drawable.opacity,
							session = session,
							decimals = 3,
							step = 0.05f,
							changeFor = { opacity -> DrawableChange.SetOpacity(drawable.id, opacity) },
							writeStatic = { opacity -> session?.setDrawableOpacity(drawable.id, opacity) },
						)
					},
					PropertyRow(terms = listOf(Res.string.properties_field_blend_mode)) { _ ->
						val blendLabels = blendModeLabels()
						PropertyFieldRow(
							stringResource(Res.string.properties_field_blend_mode),
							description = stringResource(Res.string.properties_field_blend_mode_description),
						) {
							SelectField(
								selected = drawable.blendMode,
								modifier = Modifier.fillMaxWidth(),
								options = blendModeOptionsFor(target, drawable.blendMode),
								label = { mode -> blendLabels[mode] ?: mode.name },
								onSelect = { mode -> session?.setDrawableBlendMode(drawable.id, mode) },
							)
						}
					},
					if (!showsAlphaBlendRow(target, drawable.blendMode, drawable.alphaBlendMode)) {
						null
					} else {
						PropertyRow(terms = listOf(Res.string.properties_field_alpha_mode)) { _ ->
							val alphaLabels = alphaBlendModeLabels()
							PropertyFieldRow(
								stringResource(Res.string.properties_field_alpha_mode),
								description = stringResource(Res.string.properties_field_alpha_mode_description),
							) {
								SelectField(
									selected = drawable.alphaBlendMode,
									modifier = Modifier.fillMaxWidth(),
									options = alphaBlendModeOptionsFor(target, drawable.alphaBlendMode),
									label = { mode -> alphaLabels[mode] ?: mode.name },
									onSelect = { mode -> session?.setDrawableAlphaBlendMode(drawable.id, mode) },
								)
							}
						}
					},
					// Cubism 4.2+ per-art-mesh multiply/screen color channels.
					if (!target.supports(RuntimeFeature.MultiplyColor)) {
						null
					} else {
						PropertyRow(terms = listOf(Res.string.properties_field_multiply_color)) { _ ->
							KeyableColorChannelRow(
								label = stringResource(Res.string.properties_field_multiply_color),
								description = stringResource(Res.string.properties_field_multiply_color_description),
								owner = KeyformOwner.Drawable(drawable.id),
								channel = FormChannel.MULTIPLY_COLOR,
								stored = drawable.displayMultiplyColor(),
								session = session,
								changeFor = { color -> DrawableChange.SetMultiplyColor(drawable.id, color) },
								writeStatic = { color -> session?.setDrawableMultiplyColor(drawable.id, color) },
							)
						}
					},
					if (!target.supports(RuntimeFeature.ScreenColor)) {
						null
					} else {
						PropertyRow(terms = listOf(Res.string.properties_field_screen_color)) { _ ->
							KeyableColorChannelRow(
								label = stringResource(Res.string.properties_field_screen_color),
								description = stringResource(Res.string.properties_field_screen_color_description),
								owner = KeyformOwner.Drawable(drawable.id),
								channel = FormChannel.SCREEN_COLOR,
								stored = drawable.displayScreenColor(),
								session = session,
								changeFor = { color -> DrawableChange.SetScreenColor(drawable.id, color) },
								writeStatic = { color -> session?.setDrawableScreenColor(drawable.id, color) },
							)
						}
					},
					PropertyRow(terms = listOf(Res.string.properties_field_culling)) { _ ->
						PropertyCheckboxRow(
							checked = drawable.culling,
							onCheckedChange = { culling -> session?.setDrawableCulling(drawable.id, culling) },
							label = stringResource(Res.string.properties_field_culling),
							description = stringResource(Res.string.properties_field_culling_description),
						)
					},
					// Clipping sits under blend data beside its invert toggle since it controls compositing.
					PropertyRow(terms = listOf(Res.string.properties_field_masked_by, Res.string.properties_mask_count)) { _ ->
						DrawableMaskEditor(drawable, context)
					},
					// Reversed masking is a Cubism 4.0+ feature.
					if (!target.supports(RuntimeFeature.ReversedMask)) {
						null
					} else {
						PropertyRow(terms = listOf(Res.string.properties_field_invert_mask)) { _ ->
							PropertyCheckboxRow(
								checked = drawable.invertMask,
								onCheckedChange = { invert -> session?.setDrawableInvertMask(drawable.id, invert) },
								label = stringResource(Res.string.properties_field_invert_mask),
								description = stringResource(Res.string.properties_field_invert_mask_description),
							)
						}
					},
				)
			} else {
				emptyList()
			}
		},
	)

/**
 * Read-only list of the active drawable's or deformer's blend-shape bindings (parameter and key count).
 * Hidden when the item has none.
 */
internal val BlendShapesSection =
	PropertySection(
		id = "data.blendShapes",
		title = Res.string.properties_section_blend_shapes,
		rows = { context ->
			val bindings =
				context.activeDrawable()?.blendShapes?.map { binding -> binding.parameterId to binding.keys.size }
					?: when (val deformer = context.activeDeformer()) {
						is Deformer.Warp -> deformer.blendShapes.map { binding -> binding.parameterId to binding.keys.size }
						is Deformer.Rotation -> deformer.blendShapes.map { binding -> binding.parameterId to binding.keys.size }
						null -> emptyList()
					}

			bindings.map { (parameterId, keyCount) ->
				PropertyRow(terms = listOf(Res.string.properties_section_blend_shapes)) { rowContext ->
					// Parameter names are authored rig data and stay verbatim.
					val parameterName = rowContext.puppet.parameters.firstOrNull { parameter -> parameter.id == parameterId }?.name ?: parameterId.raw
					PropertyLine(pluralStringResource(Res.plurals.properties_blend_shape_binding, keyCount, parameterName, keyCount))
				}
			}
		},
	)

/**
 * Data (deformer): opacity and tint colors, plus the warp's lattice key state, its Rows / Columns, and its
 * quad-transform flag, or the bone's base angle and flip flags.
 */
internal val DeformerSection =
	PropertySection(
		id = "data.deformer",
		title = Res.string.properties_section_deformer,
		rows = { context ->
			val session = context.session
			val target = context.puppet.runtimeTarget

			when (val deformer = context.activeDeformer()) {
				is Deformer.Warp -> {
					deformerRenderChannelRows(deformer, session, target) +
						listOfNotNull(
							PropertyRow(terms = listOf(Res.string.properties_warp_lattice)) { rowContext ->
								WarpLatticeKeyRow(deformer, rowContext.puppet)
							},
							PropertyRow(terms = listOf(Res.string.properties_field_lattice_rows, Res.string.properties_field_lattice_columns)) { rowContext ->
								WarpLatticeSizeRows(deformer, rowContext)
							},
							// Bilinear mode is Cubism's "new warp deformer method" (3.3+).
							if (!target.supports(RuntimeFeature.WarpQuadTransform)) {
								null
							} else {
								PropertyRow(terms = listOf(Res.string.properties_field_quad_transform)) { rowContext ->
									PropertyCheckboxRow(
										checked = deformer.isQuadTransform,
										onCheckedChange = { quad -> session?.setWarpQuadTransform(deformer.id, quad) },
										label = stringResource(Res.string.properties_field_quad_transform),
										description = stringResource(Res.string.properties_field_quad_transform_description),
										enabled = context.session?.mode?.collectAsState()?.value == EditorMode.Edit,
									)
								}
							},
						)
				}

				is Deformer.Rotation -> {
					deformerRenderChannelRows(deformer, session, target) +
						listOf(
							PropertyRow(terms = listOf(Res.string.properties_field_base_angle)) { _ ->
								DeformerBaseAngleField(deformer, session)
							},
							PropertyRow(terms = listOf(Res.string.properties_field_flip_x)) { _ ->
								KeyableFlagChannelRow(
									label = stringResource(Res.string.properties_field_flip_x),
									description = stringResource(Res.string.properties_field_flip_x_description),
									owner = KeyformOwner.Deformer(deformer.id),
									channel = FormChannel.FLIP_X,
									stored = deformer.flipX,
									session = session,
									changeFor = { flip -> DeformerChange.SetFlipX(deformer.id, flip) },
									writeStatic = { flip -> session?.setDeformerFlipX(deformer.id, flip) },
								)
							},
							PropertyRow(terms = listOf(Res.string.properties_field_flip_y)) { _ ->
								KeyableFlagChannelRow(
									label = stringResource(Res.string.properties_field_flip_y),
									description = stringResource(Res.string.properties_field_flip_y_description),
									owner = KeyformOwner.Deformer(deformer.id),
									channel = FormChannel.FLIP_Y,
									stored = deformer.flipY,
									session = session,
									changeFor = { flip -> DeformerChange.SetFlipY(deformer.id, flip) },
									writeStatic = { flip -> session?.setDeformerFlipY(deformer.id, flip) },
								)
							},
						)
				}

				null -> {
					emptyList()
				}
			}
		},
	)

/**
 * Data (bone): the sizes of its envelope, the area a bind by envelope gives weight to.  Hidden for a warp, which has
 * none.
 */
internal val BoneEnvelopeSection =
	PropertySection(
		id = "data.envelope",
		title = Res.string.properties_section_envelope,
		rows = { context ->
			val bone = context.activeDeformer() as? Deformer.Rotation

			if (bone != null) {
				listOf(
					PropertyRow(terms = listOf(Res.string.properties_field_head_radius, Res.string.properties_field_tail_radius, Res.string.properties_field_falloff)) { rowContext ->
						BoneEnvelopeFields(bone, rowContext.session)
					},
				)
			} else {
				emptyList()
			}
		},
	)

/** Data (part): the guide-image flag, draw order, group mode, and, while isolated, the composite's render channels and masks. */
internal val PartSection =
	PropertySection(
		id = "data.part",
		title = Res.string.properties_section_part,
		rows = { context ->
			val part = context.activePart()

			if (part != null) {
				val session = context.session
				val target = context.puppet.runtimeTarget
				buildList {
					add(
						PropertyRow(terms = listOf(Res.string.properties_field_sketch)) { _ ->
							PropertyCheckboxRow(
								checked = part.isSketch,
								onCheckedChange = { sketch -> session?.setPartSketch(part.id, sketch) },
								label = stringResource(Res.string.properties_field_sketch),
								description = stringResource(Res.string.properties_field_sketch_description),
							)
						},
					)
					add(
						PropertyRow(terms = listOf(Res.string.properties_field_draw_order)) { _ ->
							KeyablePropertyRow(
								target = KeyableTarget(KeyformOwner.Part(part.id), FormChannel.DRAW_ORDER),
							) {
								PropertyFieldRow(
									stringResource(Res.string.properties_field_draw_order),
									description = stringResource(Res.string.properties_field_draw_order_part_description),
								) {
									val target = KeyableTarget(KeyformOwner.Part(part.id), FormChannel.DRAW_ORDER)
									val drawOrderRange = FormChannel.DRAW_ORDER.valueRange
									NumberField(
										keyState = keyedFieldStateOf(KeyformOwner.Part(part.id), FormChannel.DRAW_ORDER),
										// Track value shadows the Int static when keyed.
										value =
											displayedChannelScalar(
												KeyformOwner.Part(part.id),
												FormChannel.DRAW_ORDER,
												part.drawOrder.toFloat(),
											).roundToInt(),
										onValueChange = { order: Int ->
											session?.editKeyedChannel(
												target,
												ChannelValue.Scalar(order.toFloat()),
												PartChange.SetDrawOrder(part.id, order),
											) {
												session.setPartDrawOrder(part.id, order)
											}
										},
										onPreview = { order: Int ->
											session?.previewChannelEdit(target, ChannelValue.Scalar(order.toFloat()))
										},
										onScrubCancel = { session?.cancelChannelPreview(target) },
										range = drawOrderRange.start.toInt()..drawOrderRange.endInclusive.toInt(),
										modifier = Modifier.fillMaxWidth(),
									)
								}
							}
						},
					)
					add(
						PropertyRow(terms = listOf(Res.string.properties_field_group_mode)) { _ ->
							val groupLabels = partGroupModeLabels()
							PropertyFieldRow(
								stringResource(Res.string.properties_field_group_mode),
								description = stringResource(Res.string.properties_field_group_mode_description),
							) {
								SelectField(
									selected = part.groupMode.kind(),
									modifier = Modifier.fillMaxWidth(),
									options = partGroupModeOptionsFor(target, part.groupMode.kind()),
									label = { kind -> groupLabels[kind] ?: kind.name },
									onSelect = { kind -> session?.setPartGroupMode(part.id, partGroupModeOf(kind)) },
								)
							}
						},
					)
					// The composite lives latently on the part so it survives mode round-trips, and is shown only while
					// Isolated.  Gating the whole block on Cubism 5.3 offscreen support implies every lower tier.
					val composite = part.activeComposite

					if (composite != null && target.supports(RuntimeFeature.PartComposite)) {
						add(
							PropertyRow(terms = listOf(Res.string.properties_field_opacity)) { _ ->
								KeyableScalarChannelRow(
									label = stringResource(Res.string.properties_field_opacity),
									description = stringResource(Res.string.properties_field_opacity_part_description),
									owner = KeyformOwner.Part(part.id),
									channel = FormChannel.OPACITY,
									stored = composite.opacity,
									session = session,
									decimals = 3,
									step = 0.05f,
									changeFor = { opacity -> PartChange.SetComposite(part.id, composite.copy(opacity = opacity)) },
									writeStatic = { opacity ->
										session?.setPartComposite(part.id, composite.copy(opacity = opacity))
									},
								)
							},
						)
						add(
							PropertyRow(terms = listOf(Res.string.properties_field_blend_mode)) { _ ->
								val blendLabels = blendModeLabels()
								PropertyFieldRow(
									stringResource(Res.string.properties_field_blend_mode),
									description = stringResource(Res.string.properties_field_blend_mode_part_description),
								) {
									SelectField(
										selected = composite.blendMode,
										modifier = Modifier.fillMaxWidth(),
										options = blendModeDisplayOrder(),
										label = { mode -> blendLabels[mode] ?: mode.name },
										onSelect = { mode -> session?.setPartComposite(part.id, composite.copy(blendMode = mode)) },
									)
								}
							},
						)

						if (!composite.blendMode.ignoresAlphaBlend) {
							add(
								PropertyRow(terms = listOf(Res.string.properties_field_alpha_mode)) { _ ->
									val alphaLabels = alphaBlendModeLabels()
									PropertyFieldRow(
										stringResource(Res.string.properties_field_alpha_mode),
										description = stringResource(Res.string.properties_field_alpha_mode_part_description),
									) {
										SelectField(
											selected = composite.alphaBlendMode,
											modifier = Modifier.fillMaxWidth(),
											options = AlphaBlendMode.entries,
											label = { mode -> alphaLabels[mode] ?: mode.name },
											onSelect = { mode -> session?.setPartComposite(part.id, composite.copy(alphaBlendMode = mode)) },
										)
									}
								},
							)
						}

						add(
							PropertyRow(terms = listOf(Res.string.properties_field_multiply_color)) { _ ->
								KeyableColorChannelRow(
									label = stringResource(Res.string.properties_field_multiply_color),
									description = stringResource(Res.string.properties_field_multiply_color_part_description),
									owner = KeyformOwner.Part(part.id),
									channel = FormChannel.MULTIPLY_COLOR,
									stored = composite.multiplyColor,
									session = session,
									changeFor = { color -> PartChange.SetComposite(part.id, composite.copy(multiplyColor = color)) },
									writeStatic = { color ->
										session?.setPartComposite(part.id, composite.copy(multiplyColor = color))
									},
								)
							},
						)
						add(
							PropertyRow(terms = listOf(Res.string.properties_field_screen_color)) { _ ->
								KeyableColorChannelRow(
									label = stringResource(Res.string.properties_field_screen_color),
									description = stringResource(Res.string.properties_field_screen_color_part_description),
									owner = KeyformOwner.Part(part.id),
									channel = FormChannel.SCREEN_COLOR,
									stored = composite.screenColor,
									session = session,
									changeFor = { color -> PartChange.SetComposite(part.id, composite.copy(screenColor = color)) },
									writeStatic = { color ->
										session?.setPartComposite(part.id, composite.copy(screenColor = color))
									},
								)
							},
						)
						add(
							PropertyRow(terms = listOf(Res.string.properties_field_masked_by)) { rowContext ->
								PartMaskEditor(part, rowContext)
							},
						)
						add(
							PropertyRow(terms = listOf(Res.string.properties_field_invert_mask)) { _ ->
								PropertyCheckboxRow(
									checked = composite.invertMask,
									onCheckedChange = { invert -> session?.setPartComposite(part.id, composite.copy(invertMask = invert)) },
									label = stringResource(Res.string.properties_field_invert_mask),
									description = stringResource(Res.string.properties_field_invert_mask_part_description),
								)
							},
						)
					}
				}
			} else {
				emptyList()
			}
		},
	)

/**
 * The Data tab's sections for the active item's type, or empty when nothing is active.
 *
 * @param PropertyContext context The current context.
 * @return List The Data tab's sections, top to bottom.
 */
internal fun dataTabSections(context: PropertyContext): List<PropertySection> =
	when (context.activeTarget) {
		is SelectionTarget.Drawable -> listOf(MeshSection, TextureSection, BlendSection, BlendShapesSection, VertexGroupsSection)
		is SelectionTarget.Deformer -> listOf(DeformerSection, BoneEnvelopeSection, BlendShapesSection)
		is SelectionTarget.Part -> listOf(PartSection)
		null -> emptyList()
	}

/**
 * The Data tab's icon for the active item's type.
 *
 * @param PropertyContext context The current context.
 * @return UmamoIcon The Data tab's adaptive icon.
 */
internal fun dataTabIcon(context: PropertyContext): UmamoIcon =
	when (val target = context.activeTarget) {
		is SelectionTarget.Drawable -> {
			LocalUmamoIcons.mesh
		}

		// Shared helper keeps the tab icon and Relations row aligned on deformer glyphs.
		is SelectionTarget.Deformer -> {
			context.puppet.deformers.firstOrNull { it.id == target.id }
				?.let { deformer -> deformerIcon(deformer) }
				?: LocalUmamoIcons.warpDeformer
		}

		is SelectionTarget.Part -> {
			LocalUmamoIcons.part
		}

		null -> {
			LocalUmamoIcons.mesh
		}
	}

/**
 * One keyable color channel's row, routing edits through the pending buffer when keyed.
 *
 * @param String         label       The row's field label.
 * @param String         description What the channel does, as the label's tooltip.
 * @param KeyformOwner   owner       The entity the row edits.
 * @param FormChannel    channel     The color channel the row edits.
 * @param ColorRgb       stored      The owner's static color.
 * @param EditorSession? session     The open document's session, or null.
 * @param Function       changeFor   The history descriptor for a committed color.
 * @param Function       writeStatic Writes the owner's static color (unkeyed path).
 */
@Composable
private fun KeyableColorChannelRow(
	label: String,
	description: String,
	owner: KeyformOwner,
	channel: FormChannel,
	stored: ColorRgb,
	session: EditorSession?,
	changeFor: (ColorRgb) -> Change,
	writeStatic: (ColorRgb) -> Unit,
) {
	val target = KeyableTarget(owner, channel)
	KeyablePropertyRow(target = target) {
		PropertyFieldRow(label, description = description) {
			HexColorField(
				keyState = keyedFieldStateOf(owner, channel),
				// Show the effective value (pending edit or track override) over the static.
				value = formatHexColor(displayedChannelColor(owner, channel, stored).toComposeColor()),
				onValueChange = { hex ->
					parseHexColor(hex)?.let { picked ->
						val color = picked.toColorRgb()
						session?.editKeyedChannel(target, ChannelValue.Color(color), changeFor(color)) {
							writeStatic(color)
						}
					}
				},
				modifier = Modifier.fillMaxWidth(),
			)
		}
	}
}

/**
 * One keyable flag channel's checkbox row.  Flags snap to the floor cell rather than blending,
 * so they live as channels instead of pivot form fields.
 *
 * @param String         label       The checkbox's label.
 * @param String         description What the channel does, as the label's tooltip.
 * @param KeyformOwner   owner       The entity the row edits.
 * @param FormChannel    channel     The flag channel the row edits.
 * @param Boolean        stored      The owner's static value.
 * @param EditorSession? session     The open document's session, or null.
 * @param Function       changeFor   The history descriptor for a committed value.
 * @param Function       writeStatic Writes the owner's static value (unkeyed path).
 */
@Composable
private fun KeyableFlagChannelRow(
	label: String,
	description: String,
	owner: KeyformOwner,
	channel: FormChannel,
	stored: Boolean,
	session: EditorSession?,
	changeFor: (Boolean) -> Change,
	writeStatic: (Boolean) -> Unit,
) {
	val target = KeyableTarget(owner, channel)
	KeyablePropertyRow(target = target) {
		PropertyCheckboxRow(
			keyState = keyedFieldStateOf(owner, channel),
			// What is applied; a keyed channel's track shadows the static.
			checked = displayedChannelFlag(owner, channel, stored),
			onCheckedChange = { flag ->
				session?.editKeyedChannel(target, ChannelValue.Flag(flag), changeFor(flag)) { writeStatic(flag) }
			},
			label = label,
			description = description,
		)
	}
}

/**
 * A warp's lattice resolution as an aspect-lockable Rows / Columns pair, editable only in Edit mode.
 *
 * @param Deformer.Warp   warp    The warp the rows describe.
 * @param PropertyContext context The current context.
 */
@Composable
private fun WarpLatticeSizeRows(warp: Deformer.Warp, context: PropertyContext) {
	val session = context.session
	// Evaluated at commit time so the strip reflects the pointer's area on release.
	val stripArea = LocalOperationStripArea.current
	AspectLockFieldPair(
		firstLabel = stringResource(Res.string.properties_field_lattice_rows),
		firstDescription = stringResource(Res.string.properties_field_lattice_rows_description),
		firstValue = warp.rows,
		secondLabel = stringResource(Res.string.properties_field_lattice_columns),
		secondDescription = stringResource(Res.string.properties_field_lattice_columns_description),
		secondValue = warp.columns,
		range = 1..LATTICE_DIVISION_MAX,
		enabled = session != null && session.mode.collectAsState().value == EditorMode.Edit,
		onCommit = { rows, columns -> session?.setLatticeSizeAdjustable(warp.id, rows, columns, stripArea()) },
	)
}

/**
 * A warp's lattice as a keyable row showing which parameters key its geometry grid and its keyed state at
 * the displayed pose.
 *
 * @param Deformer.Warp warp   The warp the row describes.
 * @param PuppetModel   puppet The rig, whose parameters name the axes.
 */
@Composable
private fun WarpLatticeKeyRow(
	warp: Deformer.Warp,
	puppet: PuppetModel,
) {
	val state = keyedLatticeStateOf(warp)
	val colors = LocalUmamoColors.current
	val parameterNameById = remember(puppet) { puppet.parameters.associate { parameter -> parameter.id to parameter.name } }
	val keyedOn = warp.geometryGrid?.axes?.map { axis -> parameterNameById[axis.parameterId] ?: axis.parameterId.raw }.orEmpty()
	val separator = stringResource(Res.string.properties_warp_lattice_separator)
	val summary =
		if (keyedOn.isEmpty()) {
			stringResource(Res.string.properties_warp_lattice_unkeyed)
		} else {
			stringResource(Res.string.properties_warp_lattice_keyed_on, keyedOn.joinToString(separator))
		}
	KeyablePropertyRow(track = KeyformTrackRef.Geometry(KeyformOwner.Deformer(warp.id))) {
		PropertyFieldRow(stringResource(Res.string.properties_warp_lattice), description = stringResource(Res.string.properties_warp_lattice_description)) {
			Text(
				text = summary,
				style = LocalUmamoTypography.current.bodySmall,
				color = state.tint(colors) ?: colors.text,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}

/**
 * A deformer's keyable render channels (opacity, multiply color, screen color), placed ahead of
 * structural fields because riggers key them frequently.
 *
 * @param Deformer       deformer The deformer the rows edit.
 * @param EditorSession? session  The open document's session, or null.
 * @param RuntimeTarget  target   The document's runtime-compatibility target, gating the color rows.
 * @return List<PropertyRow> The opacity row, plus each supported color row.
 */
private fun deformerRenderChannelRows(
	deformer: Deformer,
	session: EditorSession?,
	target: RuntimeTarget,
): List<PropertyRow> {
	val owner = KeyformOwner.Deformer(deformer.id)

	return listOfNotNull(
		PropertyRow(terms = listOf(Res.string.properties_field_opacity)) { _ ->
			KeyableScalarChannelRow(
				label = stringResource(Res.string.properties_field_opacity),
				description = stringResource(Res.string.properties_field_opacity_deformer_description),
				owner = owner,
				channel = FormChannel.OPACITY,
				stored = deformer.opacity,
				session = session,
				decimals = 3,
				step = 0.05f,
				changeFor = { opacity -> DeformerChange.SetOpacity(deformer.id, opacity) },
				writeStatic = { opacity -> session?.setDeformerOpacity(deformer.id, opacity) },
			)
		},
		// Deformer color cascade is a Cubism 4.2+ feature.
		if (!target.supports(RuntimeFeature.MultiplyColor)) {
			null
		} else {
			PropertyRow(terms = listOf(Res.string.properties_field_multiply_color)) { _ ->
				KeyableColorChannelRow(
					label = stringResource(Res.string.properties_field_multiply_color),
					description = stringResource(Res.string.properties_field_multiply_color_deformer_description),
					owner = owner,
					channel = FormChannel.MULTIPLY_COLOR,
					stored = deformer.multiplyColor,
					session = session,
					changeFor = { color -> DeformerChange.SetMultiplyColor(deformer.id, color) },
					writeStatic = { color -> session?.setDeformerMultiplyColor(deformer.id, color) },
				)
			}
		},
		if (!target.supports(RuntimeFeature.ScreenColor)) {
			null
		} else {
			PropertyRow(terms = listOf(Res.string.properties_field_screen_color)) { _ ->
				KeyableColorChannelRow(
					label = stringResource(Res.string.properties_field_screen_color),
					description = stringResource(Res.string.properties_field_screen_color_deformer_description),
					owner = owner,
					channel = FormChannel.SCREEN_COLOR,
					stored = deformer.screenColor,
					session = session,
					changeFor = { color -> DeformerChange.SetScreenColor(deformer.id, color) },
					writeStatic = { color -> session?.setDeformerScreenColor(deformer.id, color) },
				)
			}
		},
	)
}

/**
 * One keyable scalar channel's numeric field row.
 *
 * @param String         label       The row's field label.
 * @param String         description What the channel does, as the label's tooltip.
 * @param KeyformOwner   owner       The entity the row edits.
 * @param FormChannel    channel     The scalar channel the row edits.
 * @param Float          stored      The owner's static value.
 * @param EditorSession? session     The open document's session, or null.
 * @param Int            decimals    The field's display precision.
 * @param Float          step        The field's chevron step.
 * @param Function       changeFor   The history descriptor for a committed value.
 * @param Function       writeStatic Writes the owner's static value (unkeyed path).
 */
@Composable
private fun KeyableScalarChannelRow(
	label: String,
	description: String,
	owner: KeyformOwner,
	channel: FormChannel,
	stored: Float,
	session: EditorSession?,
	decimals: Int,
	step: Float,
	changeFor: (Float) -> Change,
	writeStatic: (Float) -> Unit,
) {
	val target = KeyableTarget(owner, channel)
	KeyablePropertyRow(target = target) {
		PropertyFieldRow(label, description = description) {
			NumberField(
				keyState = keyedFieldStateOf(owner, channel),
				// Track value shadows the static when keyed.
				value = displayedChannelScalar(owner, channel, stored),
				onValueChange = { value: Float ->
					session?.editKeyedChannel(target, ChannelValue.Scalar(value), changeFor(value)) {
						writeStatic(value)
					}
				},
				modifier = Modifier.fillMaxWidth(),
				range = channel.valueRange,
				decimals = decimals,
				step = step,
				// Drag-scrubs preview in the pending buffer and commit once on release.
				onPreview = { previewed: Float ->
					session?.previewChannelEdit(target, ChannelValue.Scalar(previewed))
				},
				// Clear the preview on cancel so the viewport and field tint do not stay stuck.
				onScrubCancel = { session?.cancelChannelPreview(target) },
			)
		}
	}
}