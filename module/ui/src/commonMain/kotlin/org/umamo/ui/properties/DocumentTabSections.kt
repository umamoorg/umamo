package org.umamo.ui.properties

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.property.setCanvasSize
import org.umamo.edit.property.setRuntimeTarget
import org.umamo.edit.property.setSourceLayerDisplay
import org.umamo.edit.property.setWorldOrigin
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.originFromCanvasBottom
import org.umamo.runtime.model.originFromCanvasLeft
import org.umamo.runtime.model.unsupportedFeaturesInUse
import org.umamo.runtime.model.worldOriginXFromCanvasLeft
import org.umamo.runtime.model.worldOriginZFromCanvasBottom
import org.umamo.ui.kit.field.FieldStack
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyCheckboxRow
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.kit.field.PropertyLine
import org.umamo.ui.kit.field.SelectField
import org.umamo.ui.resources.*

/*
 * Document tab sections holding properties of the document itself, shown even when nothing is selected.
 */

/** Document > Canvas: the document canvas size and world origin. */
internal val CanvasSection =
	PropertySection(
		id = "document.canvas",
		title = Res.string.properties_section_canvas,
		rows = { context ->
			val puppet = context.puppet
			val session = context.session
			listOf(
				// Width and height share one searchable stacked row.
				PropertyRow(
					terms = listOf(Res.string.properties_field_canvas_width, Res.string.properties_field_canvas_height),
				) { _ ->
					val pixels = stringResource(Res.string.unit_pixels)
					FieldStack(
						listOf(
							{ position ->
								PropertyFieldRow(
									stringResource(Res.string.properties_field_canvas_width),
									description = stringResource(Res.string.properties_field_canvas_width_description),
								) {
									NumberField(
										value = puppet.canvasWidth,
										onValueChange = { newWidth -> session?.setCanvasSize(newWidth, puppet.canvasHeight) },
										modifier = Modifier.fillMaxWidth(),
										range = POSITIVE_RANGE,
										decimals = 0,
										unitSuffix = pixels,
										stackPosition = position,
									)
								}
							},
							{ position ->
								PropertyFieldRow(
									stringResource(Res.string.properties_field_canvas_height),
									description = stringResource(Res.string.properties_field_canvas_height_description),
								) {
									NumberField(
										value = puppet.canvasHeight,
										onValueChange = { newHeight -> session?.setCanvasSize(puppet.canvasWidth, newHeight) },
										modifier = Modifier.fillMaxWidth(),
										range = POSITIVE_RANGE,
										decimals = 0,
										unitSuffix = pixels,
										stackPosition = position,
									)
								}
							},
						),
					)
				},
				// Origin is measured from the canvas bottom-left corner (Z up); each row updates only its own axis.
				PropertyRow(
					terms = listOf(Res.string.properties_field_origin_x, Res.string.properties_field_origin_z),
				) { _ ->
					FieldStack(
						listOf(
							{ position ->
								PropertyFieldRow(
									stringResource(Res.string.properties_field_origin_x),
									description = stringResource(Res.string.properties_field_origin_x_description),
								) {
									NumberField(
										value = puppet.originFromCanvasLeft(),
										onValueChange = { newX ->
											session?.setWorldOrigin(puppet.worldOriginXFromCanvasLeft(newX), puppet.worldOriginZ)
										},
										modifier = Modifier.fillMaxWidth(),
										range = UNBOUNDED_RANGE,
										decimals = 1,
										stackPosition = position,
									)
								}
							},
							{ position ->
								PropertyFieldRow(
									stringResource(Res.string.properties_field_origin_z),
									description = stringResource(Res.string.properties_field_origin_z_description),
								) {
									NumberField(
										value = puppet.originFromCanvasBottom(),
										onValueChange = { newZ ->
											session?.setWorldOrigin(puppet.worldOriginX, puppet.worldOriginZFromCanvasBottom(newZ))
										},
										modifier = Modifier.fillMaxWidth(),
										range = UNBOUNDED_RANGE,
										decimals = 1,
										stackPosition = position,
									)
								}
							},
						),
					)
				},
			)
		},
	)

/**
 * Document > Display: toggles display from source artwork versus the packed atlas.
 *
 * Stored on the model (and exported to CMO3's texture manager) as authored intent, so it stays visible
 * even when the document has no displayable source artwork.
 */
internal val DisplaySection =
	PropertySection(
		id = "document.display",
		title = Res.string.properties_section_display,
		rows = { context ->
			val puppet = context.puppet
			val session = context.session
			listOf(
				PropertyRow(terms = listOf(Res.string.properties_field_source_layer_display)) { _ ->
					PropertyCheckboxRow(
						checked = puppet.rendersFromSourceLayers,
						onCheckedChange = { enabled -> session?.setSourceLayerDisplay(enabled) },
						label = stringResource(Res.string.properties_field_source_layer_display),
						description = stringResource(Res.string.properties_field_source_layer_display_description),
					)
				},
			)
		},
	)

/**
 * Document > Runtime: the document's runtime-compatibility target and the features it restricts.
 *
 * CMO3 export writes Cubism targets verbatim, NoTarget as the SDK(N/A)/Latest sentinel, and Ayagami
 * builds at their effective Cubism level (UMA preserves the Ayagami identity natively).
 */
internal val RuntimeSection =
	PropertySection(
		id = "document.runtime",
		title = Res.string.properties_section_runtime,
		rows = { context ->
			val puppet = context.puppet
			val session = context.session
			listOf(
				PropertyRow(terms = listOf(Res.string.properties_field_runtime_target)) { _ ->
					val targetLabels = runtimeTargetLabels()
					PropertyFieldRow(
						stringResource(Res.string.properties_field_runtime_target),
						description = stringResource(Res.string.properties_field_runtime_target_description),
					) {
						SelectField(
							selected = puppet.runtimeTarget,
							modifier = Modifier.fillMaxWidth(),
							options = RuntimeTarget.entries,
							label = { target -> targetLabels[target] ?: target.displayName },
							onSelect = { target -> session?.setRuntimeTarget(target) },
						)
					}
				},
				// Keep the restricted list in one searchable row so filtering preserves the whole block.
				PropertyRow(
					terms = listOf(Res.string.properties_runtime_restricted, Res.string.properties_runtime_no_restrictions),
				) { _ ->
					val restricted = puppet.runtimeTarget.restrictedFeatures()

					if (restricted.isEmpty()) {
						PropertyLine(stringResource(Res.string.properties_runtime_no_restrictions))
					} else {
						// Keyed to the model instance because the scan walks every drawable, part, and deformer.
						val featuresInUse = remember(puppet) { puppet.unsupportedFeaturesInUse(puppet.runtimeTarget) }
						Column {
							PropertyLine(stringResource(Res.string.properties_runtime_restricted))
							restricted.forEach { feature ->
								val featureLabel = stringResource(runtimeFeatureLabelRes(feature))
								val line =
									if (feature in featuresInUse) {
										stringResource(Res.string.properties_runtime_feature_in_use, featureLabel)
									} else {
										featureLabel
									}
								Box(modifier = Modifier.padding(start = 12.dp)) {
									PropertyLine(line)
								}
							}
						}
					}
				},
			)
		},
	)