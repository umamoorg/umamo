package org.umamo.interop.moc3.import

import org.umamo.format.moc3.model.BlendShapeKeyform
import org.umamo.format.moc3.model.Rgb
import org.umamo.interop.moc3.PointSpace
import org.umamo.runtime.eval.colorAt
import org.umamo.runtime.eval.flagAt
import org.umamo.runtime.eval.meshGridDefaultDeltas
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.eval.scalarAt
import org.umamo.runtime.eval.warpControlPointsAt
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.BlendWeightLimit
import org.umamo.runtime.model.BlendWeightLimitPoint
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartForm
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpForm
import org.umamo.format.moc3.model.BlendShape as MocBlendShape

/*
 * Blend-shape ingest (MOC3 v4+ §5.6), one builder per target kind.
 *
 * A moc stores each blend key as a delta from the owner's pose at parameter defaults, whereas the
 * runtime stores the absolute referenced value and subtracts the same reference during evaluation.
 * Each builder therefore requires an already-constructed owner whose keyform grid supplies the reference.
 */

/**
 * Maps [records] onto [drawable] as mesh blend bindings in runtime space.
 *
 * @param Moc3ImportContext   context  The import's derived state.
 * @param Drawable            drawable The constructed runtime drawable used as the reference source.
 * @param PointSpace          space    The drawable's stored point space.
 * @param List<MocBlendShape> records  The drawable's blend-shape records.
 * @return List<BlendShapeBinding<MeshForm>> The runtime bindings.
 */
internal fun meshBlendShapesOf(
	context: Moc3ImportContext,
	drawable: Drawable,
	space: PointSpace,
	records: List<MocBlendShape>,
): List<BlendShapeBinding<MeshForm>> {
	val defaultValue: (ParameterId) -> Float = context::defaultValueOf
	val referenceDeltas = meshGridDefaultDeltas(drawable, defaultValue) ?: FloatArray(0)
	// Match meshBlendState's fallback so the evaluator's reference subtraction cancels on ungridded drawables.
	val referenceDrawOrder =
		drawable.channelGrids.scalarAt(FormChannel.DRAW_ORDER, drawable.drawOrder, defaultValue)
	val referenceOpacity = drawable.channelGrids.scalarAt(FormChannel.OPACITY, drawable.opacity, defaultValue)
	val referenceMultiply =
		drawable.channelGrids.colorAt(FormChannel.MULTIPLY_COLOR, drawable.multiplyColor, defaultValue)
	val referenceScreen =
		drawable.channelGrids.colorAt(FormChannel.SCREEN_COLOR, drawable.screenColor, defaultValue)

	return records.mapNotNull { record ->
		val payloads =
			record.keyforms.map { keyform ->
				(keyform as? BlendShapeKeyform.Mesh)?.form ?: return@mapNotNull null
			}

		if (payloads.size != record.keyPositions.size) {
			return@mapNotNull null
		}

		bindingOfRecord(context, record) { keyIndex ->
			MeshForm(
				positionDeltas =
					addReference(
						referenceDeltas,
						context.convertDeltas(space, payloads[keyIndex].vertexPositions),
					),
				drawOrder = referenceDrawOrder + payloads[keyIndex].drawOrder,
				opacity = referenceOpacity + payloads[keyIndex].opacity,
				// Color delta rows are additive, so zero is the identity and missing rows contribute nothing.
				multiplyColor = addColorDelta(referenceMultiply, payloads[keyIndex].multiplyColor),
				screenColor = addColorDelta(referenceScreen, payloads[keyIndex].screenColor),
			)
		}
	}
}

/**
 * Maps [records] onto [warp] as lattice and cascading render-channel blend bindings.
 *
 * @param Moc3ImportContext   context The import's derived state.
 * @param Deformer.Warp       warp    The constructed runtime warp used as the reference source.
 * @param PointSpace          space   The warp's stored point space.
 * @param List<MocBlendShape> records The warp's blend-shape records.
 * @return List<BlendShapeBinding<WarpForm>> The runtime bindings.
 */
internal fun warpBlendShapesOf(
	context: Moc3ImportContext,
	warp: Deformer.Warp,
	space: PointSpace,
	records: List<MocBlendShape>,
): List<BlendShapeBinding<WarpForm>> {
	val defaultValue: (ParameterId) -> Float = context::defaultValueOf
	val reference = warpControlPointsAt(warp.geometryGrid, defaultValue) ?: FloatArray(0)
	val referenceOpacity = warp.channelGrids.scalarAt(FormChannel.OPACITY, warp.opacity, defaultValue)
	val referenceMultiply =
		warp.channelGrids.colorAt(FormChannel.MULTIPLY_COLOR, warp.multiplyColor, defaultValue)
	val referenceScreen = warp.channelGrids.colorAt(FormChannel.SCREEN_COLOR, warp.screenColor, defaultValue)

	return records.mapNotNull { record ->
		val payloads =
			record.keyforms.map { keyform ->
				(keyform as? BlendShapeKeyform.Warp)?.form ?: return@mapNotNull null
			}

		if (payloads.size != record.keyPositions.size) {
			return@mapNotNull null
		}

		bindingOfRecord(context, record) { keyIndex ->
			WarpForm(
				addReference(reference, context.convertDeltas(space, payloads[keyIndex].controlPoints)),
				opacity = referenceOpacity + payloads[keyIndex].opacity,
				multiplyColor = addColorDelta(referenceMultiply, payloads[keyIndex].multiplyColor),
				screenColor = addColorDelta(referenceScreen, payloads[keyIndex].screenColor),
			)
		}
	}
}

/**
 * Maps [records] onto [rotation] as affine and cascading render-channel blend bindings.
 *
 * @param Moc3ImportContext   context     The import's derived state.
 * @param Deformer.Rotation   rotation    The constructed runtime rotation used as the reference source.
 * @param PointSpace          space       The rotation's stored point space.
 * @param Float               scaleFactor The px→model seam factor (1 under a rotation ancestor, else ppu).
 * @param List<MocBlendShape> records     The rotation's blend-shape records.
 * @return List<BlendShapeBinding<RotationForm>> The runtime bindings.
 */
internal fun rotationBlendShapesOf(
	context: Moc3ImportContext,
	rotation: Deformer.Rotation,
	space: PointSpace,
	scaleFactor: Float,
	records: List<MocBlendShape>,
): List<BlendShapeBinding<RotationForm>> {
	val defaultValue: (ParameterId) -> Float = context::defaultValueOf
	// Match rotationBlendDeltas' identity fallback so subtraction cancels for unkeyed rotations.
	val reference =
		rotationFormAt(rotation.geometryGrid, defaultValue)
			?: RotationPivotForm(0f, 0f, 0f, 1f)
	val referenceOpacity = rotation.channelGrids.scalarAt(FormChannel.OPACITY, rotation.opacity, defaultValue)
	val referenceMultiply =
		rotation.channelGrids.colorAt(FormChannel.MULTIPLY_COLOR, rotation.multiplyColor, defaultValue)
	val referenceScreen =
		rotation.channelGrids.colorAt(FormChannel.SCREEN_COLOR, rotation.screenColor, defaultValue)

	return records.mapNotNull { record ->
		val payloads =
			record.keyforms.map { keyform ->
				(keyform as? BlendShapeKeyform.Rotation)?.form ?: return@mapNotNull null
			}

		if (payloads.size != record.keyPositions.size) {
			return@mapNotNull null
		}

		bindingOfRecord(context, record) { keyIndex ->
			val originDelta =
				context.convertDeltas(space, floatArrayOf(payloads[keyIndex].originX, payloads[keyIndex].originY))
			RotationForm(
				originX = reference.originX + originDelta[0],
				originY = reference.originY + originDelta[1],
				angle = reference.angle + payloads[keyIndex].angle,
				scale = reference.scale + payloads[keyIndex].scale * scaleFactor,
				// Sample flip flags from the tracks at the default pose because compaction has not yet lifted
				// constant flags onto the static fields (MOC3 stores no flip delta rows).
				flipX = rotation.channelGrids.flagAt(FormChannel.FLIP_X, rotation.flipX, defaultValue),
				flipY = rotation.channelGrids.flagAt(FormChannel.FLIP_Y, rotation.flipY, defaultValue),
				opacity = referenceOpacity + payloads[keyIndex].opacity,
				multiplyColor = addColorDelta(referenceMultiply, payloads[keyIndex].multiplyColor),
				screenColor = addColorDelta(referenceScreen, payloads[keyIndex].screenColor),
			)
		}
	}
}

/**
 * Maps [records] onto a part as draw-order blend bindings.
 *
 * @param Moc3ImportContext   context      The import's derived state.
 * @param Float               staticOrder  The part's static draw order.
 * @param ChannelGrids        channelGrids The part's keyform tracks used as the reference source.
 * @param List<MocBlendShape> records      The part's blend-shape records.
 * @return List<BlendShapeBinding<PartForm>> The runtime bindings.
 */
internal fun partBlendShapesOf(
	context: Moc3ImportContext,
	staticOrder: Float,
	channelGrids: ChannelGrids,
	records: List<MocBlendShape>,
): List<BlendShapeBinding<PartForm>> {
	val defaultValue: (ParameterId) -> Float = context::defaultValueOf
	val referenceDrawOrder = channelGrids.scalarAt(FormChannel.DRAW_ORDER, staticOrder, defaultValue)

	return records.mapNotNull { record ->
		val payloads =
			record.keyforms.map { keyform ->
				(keyform as? BlendShapeKeyform.Part)?.drawOrderDelta ?: return@mapNotNull null
			}

		if (payloads.size != record.keyPositions.size) {
			return@mapNotNull null
		}

		bindingOfRecord(context, record) { keyIndex ->
			PartForm(drawOrder = referenceDrawOrder + payloads[keyIndex])
		}
	}
}

/**
 * Assembles one runtime binding from a record: the moc keys already include the inserted
 * neutral, whose form slot imports as null (the stored neutral delta row is all-zero).
 *
 * @param Moc3ImportContext context The import's derived state, for the parameter id table.
 * @param MocBlendShape     record  The record to map.
 * @param Function          formAt  Builds the synthesized runtime form for a non-neutral key.
 * @return BlendShapeBinding<TForm> The runtime binding.
 */
private fun <TForm : Any> bindingOfRecord(
	context: Moc3ImportContext,
	record: MocBlendShape,
	formAt: (keyIndex: Int) -> TForm?,
): BlendShapeBinding<TForm> =
	BlendShapeBinding(
		parameterId = context.parameterIds.getOrElse(record.parameterIndex) { ParameterId("") },
		keys = record.keyPositions.copyOf(),
		neutralIndex = record.neutralKeyIndex,
		forms =
			record.keyPositions.indices.map { keyIndex ->
				if (keyIndex == record.neutralKeyIndex) null else formAt(keyIndex)
			},
		limits = blendLimitsOf(context, record),
	)

/**
 * Maps a record's limit curves to the runtime's min-combined [BlendWeightLimit] list.
 *
 * @param Moc3ImportContext context The import's derived state, for the parameter id table.
 * @param MocBlendShape     record  The record whose limits to map.
 * @return List<BlendWeightLimit> The runtime limit curves.
 */
private fun blendLimitsOf(
	context: Moc3ImportContext,
	record: MocBlendShape,
): List<BlendWeightLimit> =
	record.limits.map { limit ->
		BlendWeightLimit(
			parameterId = context.parameterIds.getOrElse(limit.parameterIndex) { ParameterId("") },
			points =
				limit.keyPositions.indices.map { pointIndex ->
					BlendWeightLimitPoint(limit.keyPositions[pointIndex], limit.weights[pointIndex])
				},
		)
	}

/**
 * Elementwise sum of [reference] and [deltas] (sized like [deltas]; a size-mismatched
 * reference contributes only its overlapping prefix, mirroring the evaluator's guards).
 *
 * @param FloatArray reference The grid-at-default reference components.
 * @param FloatArray deltas    The converted delta components.
 * @return FloatArray The synthesized absolute/rest-relative components.
 */
private fun addReference(
	reference: FloatArray,
	deltas: FloatArray,
): FloatArray =
	FloatArray(deltas.size) { componentIndex ->
		deltas[componentIndex] + (reference.getOrNull(componentIndex) ?: 0f)
	}

/**
 * Adds a color delta row onto its grid-at-default reference without clamping.
 *
 * Unclamped here because the evaluator subtracts the reference and clamps after summing all
 * contributions.
 *
 * @param ColorRgb reference The channel's value at the default pose.
 * @param Rgb?     delta     The stored delta row, or null when color tables are absent.
 * @return ColorRgb The referenced color for this key.
 */
private fun addColorDelta(
	reference: ColorRgb,
	delta: Rgb?,
): ColorRgb =
	if (delta == null) {
		reference
	} else {
		ColorRgb(reference.red + delta.r, reference.green + delta.g, reference.blue + delta.b)
	}