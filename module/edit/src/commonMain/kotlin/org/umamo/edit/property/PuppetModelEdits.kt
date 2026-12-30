package org.umamo.edit.property

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.envelopeOrDefault
import org.umamo.runtime.model.multiplyColor
import org.umamo.runtime.model.opacity
import org.umamo.runtime.model.screenColor
import org.umamo.runtime.model.withDerivedRenderRoot

/*
 * Pure copy-on-write property transforms for drawables, deformers, parts, and document fields.
 * Session wrappers with undo/change events live in SessionPropertyEdits.
 */

/**
 * Sets drawable [id]'s color blend mode to [mode].
 *
 * @param DrawableId id   The drawable id.
 * @param BlendMode  mode The new blend mode.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableBlendMode(id: DrawableId, mode: BlendMode): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].blendMode == mode) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(blendMode = mode)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s alpha blend mode to [mode].
 *
 * @param DrawableId     id   The drawable id.
 * @param AlphaBlendMode mode The new alpha blend mode.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableAlphaBlendMode(id: DrawableId, mode: AlphaBlendMode): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].alphaBlendMode == mode) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(alphaBlendMode = mode)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s back-face culling flag to [culling].
 *
 * @param DrawableId id      The drawable id.
 * @param Boolean    culling The new culling state.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableCulling(id: DrawableId, culling: Boolean): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].culling == culling) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(culling = culling)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s static opacity to [opacity].  Keyed opacity tracks shadow this value.
 *
 * @param DrawableId id      The drawable id.
 * @param Float      opacity The new opacity.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableOpacity(id: DrawableId, opacity: Float): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].opacity == opacity) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(opacity = opacity)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s static draw order to [drawOrder].  Does not re-derive renderRoot because
 * drawable draw order is resolved per pose at render time.
 *
 * @param DrawableId id        The drawable id.
 * @param Float      drawOrder The new draw order.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableDrawOrder(id: DrawableId, drawOrder: Float): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].drawOrder == drawOrder) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(drawOrder = drawOrder)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s static multiply color without touching keyform cells.
 *
 * @param DrawableId id    The drawable id.
 * @param ColorRgb   color The new multiply color.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableMultiplyColor(id: DrawableId, color: ColorRgb): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].multiplyColor == color) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(multiplyColor = color)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s static screen color without touching keyform cells.
 *
 * @param DrawableId id    The drawable id.
 * @param ColorRgb   color The new screen color.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableScreenColor(id: DrawableId, color: ColorRgb): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].screenColor == color) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(screenColor = color)

	return copy(drawables = updated)
}

/**
 * Sets drawable [id]'s mask-inversion flag to [invert].
 *
 * @param DrawableId id     The drawable id.
 * @param Boolean    invert The new mask-inversion state.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableInvertMask(id: DrawableId, invert: Boolean): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].invertMask == invert) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(invertMask = invert)

	return copy(drawables = updated)
}

/**
 * Rebinds drawable [id] to [parentDeformerId] (null unbinds).  Pass [localPositions] re-expressed in
 * the new parent's space to preserve rest placement, or null to keep the existing base.
 *
 * @param DrawableId  id               The drawable id.
 * @param DeformerId? parentDeformerId The parent deformer, or null to unbind.
 * @param FloatArray? localPositions   Optional replacement base in the new parent's space.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableParentDeformer(id: DrawableId, parentDeformerId: DeformerId?, localPositions: FloatArray?): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].parentDeformerId == parentDeformerId) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].rebound(parentDeformerId, localPositions)

	return copy(drawables = updated)
}

/**
 * Rebinds this drawable to [parentDeformerId], dropping any skin influence for the new parent and
 * replacing the base and the default form with [localPositions] when its length matches the mesh.
 *
 * @param DeformerId? parentDeformerId The new parent deformer, or null.
 * @param FloatArray? localPositions   Optional replacement base in the new parent's space.
 * @return Drawable The updated drawable.
 */
internal fun Drawable.rebound(parentDeformerId: DeformerId?, localPositions: FloatArray?): Drawable {
	val mesh = mesh
	val bound = withoutInfluencesOf(setOfNotNull(parentDeformerId))

	if (mesh == null || localPositions == null || localPositions.size != mesh.localPositions.size) {
		return bound.copy(parentDeformerId = parentDeformerId)
	}

	return bound.copy(parentDeformerId = parentDeformerId, mesh = mesh.withPositions(mesh.positions, localPositions, localPositions))
}

/**
 * Drops skin influences for [deformerIds], returning their weight to the parent and clearing the skin
 * if no influences remain.
 *
 * @param Set<DeformerId> deformerIds Deformers whose influences are removed.
 * @return Drawable The updated drawable, or [this] if unchanged.
 */
internal fun Drawable.withoutInfluencesOf(deformerIds: Set<DeformerId>): Drawable {
	val binding = skin ?: return this
	val kept = binding.influences.filterNot { influence -> influence.deformerId in deformerIds }

	if (kept.size == binding.influences.size) {
		return this
	}

	return copy(skin = if (kept.isEmpty()) null else SkinBinding(kept))
}

/**
 * Replaces drawable [id]'s clip-mask list with [maskedBy].
 *
 * @param DrawableId id       The drawable id.
 * @param List       maskedBy Drawables whose alpha clips this drawable.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDrawableMaskedBy(id: DrawableId, maskedBy: List<DrawableId>): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == id }

	if (index < 0 || drawables[index].maskedBy == maskedBy) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(maskedBy = maskedBy)

	return copy(drawables = updated)
}

/**
 * Sets deformer [id]'s organizational part binding to [partId] (null clears it).
 *
 * @param DeformerId id     The deformer id.
 * @param PartId?    partId The owning part id, or null.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDeformerPart(id: DeformerId, partId: PartId?): PuppetModel {
	val index = deformers.indexOfFirst { deformer -> deformer.id == id }

	if (index < 0 || deformers[index].partId == partId) {
		return this
	}

	val updated = deformers.toMutableList()
	updated[index] =
		when (val deformer = updated[index]) {
			is Deformer.Warp -> deformer.copy(partId = partId)
			is Deformer.Rotation -> deformer.copy(partId = partId)
		}

	return copy(deformers = updated)
}

/**
 * Sets deformer [id]'s static opacity (cascading multiplicatively to descendants at render time).
 *
 * @param DeformerId id      The deformer id.
 * @param Float      opacity The new opacity.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDeformerOpacity(id: DeformerId, opacity: Float): PuppetModel =
	withDeformerRewritten(id, { deformer -> deformer.opacity == opacity }) { deformer ->
		when (deformer) {
			is Deformer.Warp -> deformer.copy(opacity = opacity)
			is Deformer.Rotation -> deformer.copy(opacity = opacity)
		}
	}

/**
 * Sets deformer [id]'s static multiply color.
 *
 * @param DeformerId id    The deformer id.
 * @param ColorRgb   color The new multiply color.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDeformerMultiplyColor(id: DeformerId, color: ColorRgb): PuppetModel =
	withDeformerRewritten(id, { deformer -> deformer.multiplyColor == color }) { deformer ->
		when (deformer) {
			is Deformer.Warp -> deformer.copy(multiplyColor = color)
			is Deformer.Rotation -> deformer.copy(multiplyColor = color)
		}
	}

/**
 * Sets deformer [id]'s static screen color.
 *
 * @param DeformerId id    The deformer id.
 * @param ColorRgb   color The new screen color.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withDeformerScreenColor(id: DeformerId, color: ColorRgb): PuppetModel =
	withDeformerRewritten(id, { deformer -> deformer.screenColor == color }) { deformer ->
		when (deformer) {
			is Deformer.Warp -> deformer.copy(screenColor = color)
			is Deformer.Rotation -> deformer.copy(screenColor = color)
		}
	}

/**
 * Sets rotation deformer [id]'s static horizontal flip flag.
 *
 * @param DeformerId id   The deformer id.
 * @param Boolean    flip The new flip state.
 * @return PuppetModel The updated model, or [this] if missing, a warp, or unchanged.
 */
fun PuppetModel.withDeformerFlipX(id: DeformerId, flip: Boolean): PuppetModel =
	withDeformerRewritten(id, { deformer -> deformer !is Deformer.Rotation || deformer.flipX == flip }) { deformer ->
		(deformer as Deformer.Rotation).copy(flipX = flip)
	}

/**
 * Sets rotation deformer [id]'s static vertical flip flag.
 *
 * @param DeformerId id   The deformer id.
 * @param Boolean    flip The new flip state.
 * @return PuppetModel The updated model, or [this] if missing, a warp, or unchanged.
 */
fun PuppetModel.withDeformerFlipY(id: DeformerId, flip: Boolean): PuppetModel =
	withDeformerRewritten(id, { deformer -> deformer !is Deformer.Rotation || deformer.flipY == flip }) { deformer ->
		(deformer as Deformer.Rotation).copy(flipY = flip)
	}

/**
 * Shared copy-on-write helper for updating a single deformer.
 *
 * @param DeformerId id      The deformer id.
 * @param Function   isNoOp  Returns true if the edit does not apply or changes nothing.
 * @param Function   rewrite Produces the updated deformer.
 * @return PuppetModel The updated model, or [this] on a no-op.
 */
private inline fun PuppetModel.withDeformerRewritten(
	id: DeformerId,
	isNoOp: (Deformer) -> Boolean,
	rewrite: (Deformer) -> Deformer,
): PuppetModel {
	val index = deformers.indexOfFirst { deformer -> deformer.id == id }

	if (index < 0 || isNoOp(deformers[index])) {
		return this
	}

	val updated = deformers.toMutableList()
	updated[index] = rewrite(updated[index])

	return copy(deformers = updated)
}

/**
 * Sets rotation deformer [id]'s base angle in degrees.
 *
 * @param DeformerId id    The deformer id.
 * @param Float      angle The new base angle in degrees.
 * @return PuppetModel The updated model, or [this] if missing, a warp, or unchanged.
 */
fun PuppetModel.withDeformerBaseAngle(id: DeformerId, angle: Float): PuppetModel {
	val index = deformers.indexOfFirst { deformer -> deformer.id == id }

	if (index < 0) {
		return this
	}

	val deformer = deformers[index]

	if (deformer !is Deformer.Rotation || deformer.baseAngle == angle) {
		return this
	}

	val updated = deformers.toMutableList()
	updated[index] = deformer.copy(baseAngle = angle)

	return copy(deformers = updated)
}

/**
 * Sets bone [id]'s length and scales any custom envelope proportionally via [withLength].
 *
 * @param DeformerId id     The bone id.
 * @param Float      length New length in the bone's own space (clamped to >= 0).
 * @return PuppetModel The updated model, or [this] if missing, a warp, or unchanged.
 */
fun PuppetModel.withBoneLength(id: DeformerId, length: Float): PuppetModel {
	val index = deformers.indexOfFirst { deformer -> deformer.id == id }

	if (index < 0) {
		return this
	}

	val deformer = deformers[index] as? Deformer.Rotation ?: return this
	val lengthened = deformer.withLength(length)

	if (lengthened === deformer) {
		return this
	}

	val updated = deformers.toMutableList()
	updated[index] = lengthened

	return copy(deformers = updated)
}

/**
 * Returns a copy with [length] (clamped to >= 0) and any custom envelope scaled proportionally.
 * Resets the envelope to default when scaling from or to zero length.
 *
 * @param Float length New length in the bone's own space.
 * @return Deformer.Rotation The updated bone, or [this] if unchanged.
 */
fun Deformer.Rotation.withLength(length: Float): Deformer.Rotation {
	val clamped = length.coerceAtLeast(0f)

	if (clamped == this.length) {
		return this
	}

	// Scaling from zero length produces an infinite factor.
	val factor = clamped / this.length
	val scaled =
		envelope?.takeIf { factor > 0f && factor.isFinite() }?.let { own ->
			BoneEnvelope(own.headRadius * factor, own.tailRadius * factor, own.falloff * factor)
		}

	return copy(length = clamped, envelope = scaled)
}

/**
 * Updates bone envelopes for the given bone ids, leaving bones whose effective envelope matches unchanged.
 *
 * @param Map<DeformerId, BoneEnvelope> envelopeByBone New envelope sizes per bone (dimensions clamped to >= 0).
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withBoneEnvelopes(envelopeByBone: Map<DeformerId, BoneEnvelope>): PuppetModel {
	val resized = LinkedHashMap<DeformerId, Deformer.Rotation>()

	for ((boneId, envelope) in envelopeByBone) {
		val bone = deformerById[boneId] as? Deformer.Rotation ?: continue
		val clamped = BoneEnvelope(envelope.headRadius.coerceAtLeast(0f), envelope.tailRadius.coerceAtLeast(0f), envelope.falloff.coerceAtLeast(0f))

		if (clamped != bone.envelopeOrDefault) {
			resized[boneId] = bone.copy(envelope = clamped)
		}
	}

	return if (resized.isEmpty()) this else copy(deformers = deformers.map { deformer -> resized[deformer.id] ?: deformer })
}

/**
 * Sets warp deformer [id]'s quad-transform interpolation flag.
 *
 * @param DeformerId id   The deformer id.
 * @param Boolean    quad The new quad-transform state.
 * @return PuppetModel The updated model, or [this] if missing, a rotation deformer, or unchanged.
 */
fun PuppetModel.withDeformerQuadTransform(id: DeformerId, quad: Boolean): PuppetModel {
	val index = deformers.indexOfFirst { deformer -> deformer.id == id }

	if (index < 0) {
		return this
	}

	val deformer = deformers[index]

	if (deformer !is Deformer.Warp || deformer.isQuadTransform == quad) {
		return this
	}

	val updated = deformers.toMutableList()
	updated[index] = deformer.copy(isQuadTransform = quad)

	return copy(deformers = updated)
}

/**
 * Sets part [id]'s guide-image (sketch) flag.
 *
 * @param PartId  id     The part id.
 * @param Boolean sketch The new sketch state.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withPartSketch(id: PartId, sketch: Boolean): PuppetModel {
	val index = parts.indexOfFirst { part -> part.id == id }

	if (index < 0 || parts[index].isSketch == sketch) {
		return this
	}

	val updated = parts.toMutableList()
	updated[index] = updated[index].copy(isSketch = sketch)

	return copy(parts = updated)
}

/**
 * Sets part [id]'s draw order and re-derives renderRoot.
 *
 * @param PartId id    The part id.
 * @param Int    order The new draw order.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withPartDrawOrder(id: PartId, order: Int): PuppetModel {
	val index = parts.indexOfFirst { part -> part.id == id }

	if (index < 0 || parts[index].drawOrder == order) {
		return this
	}

	val updated = parts.toMutableList()
	updated[index] = updated[index].copy(drawOrder = order)

	// Part draw order feeds the derived render tree.
	return copy(parts = updated).withDerivedRenderRoot()
}

/**
 * Sets part [id]'s rendering group mode and re-derives renderRoot.
 *
 * @param PartId        id   The part id.
 * @param PartGroupMode mode The new group mode.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withPartGroupMode(id: PartId, mode: PartGroupMode): PuppetModel {
	val index = parts.indexOfFirst { part -> part.id == id }

	if (index < 0 || parts[index].groupMode == mode) {
		return this
	}

	val updated = parts.toMutableList()
	updated[index] = updated[index].copy(groupMode = mode)

	// Group mode determines whether the part is a render-tree boundary or pass-through.
	return copy(parts = updated).withDerivedRenderRoot()
}

/**
 * Sets part [id]'s compositing settings (applied while Isolated) and re-derives renderRoot.
 *
 * @param PartId        id        The part id.
 * @param PartComposite composite The new composite settings.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withPartComposite(id: PartId, composite: PartComposite): PuppetModel {
	val index = parts.indexOfFirst { part -> part.id == id }

	if (index < 0 || parts[index].composite == composite) {
		return this
	}

	val updated = parts.toMutableList()
	updated[index] = updated[index].copy(composite = composite)

	// Composite settings are baked into RenderGroup.composite during derive.
	return copy(parts = updated).withDerivedRenderRoot()
}

/**
 * Sets the document canvas dimensions in world units.
 *
 * @param Float width  The new canvas width.
 * @param Float height The new canvas height.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withCanvasSize(width: Float, height: Float): PuppetModel {
	if (canvasWidth == width && canvasHeight == height) {
		return this
	}

	return copy(canvasWidth = width, canvasHeight = height)
}

/**
 * Sets the world origin in world space.
 *
 * @param Float x The new world-origin x.
 * @param Float z The new world-origin z (up).
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withWorldOrigin(x: Float, z: Float): PuppetModel {
	if (worldOriginX == x && worldOriginZ == z) {
		return this
	}

	return copy(worldOriginX = x, worldOriginZ = z)
}

/**
 * Sets the runtime-compatibility target.
 *
 * @param RuntimeTarget target The new runtime target.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withRuntimeTarget(target: RuntimeTarget): PuppetModel {
	if (runtimeTarget == target) {
		return this
	}

	return copy(runtimeTarget = target)
}

/**
 * Toggles whether the model renders from source artwork or from the packed atlas.
 *
 * @param Boolean fromSourceLayers True to render from source artwork, false from the atlas.
 * @return PuppetModel The updated model, or [this] if unchanged.
 */
fun PuppetModel.withSourceLayerDisplay(fromSourceLayers: Boolean): PuppetModel {
	if (rendersFromSourceLayers == fromSourceLayers) {
		return this
	}

	return copy(rendersFromSourceLayers = fromSourceLayers)
}