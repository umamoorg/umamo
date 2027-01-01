package org.umamo.ui.transform

import org.umamo.edit.transform.UvEditFrame
import org.umamo.edit.transform.atlasPageEditFrame
import org.umamo.edit.transform.sourceLayerEditFrame
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.atlasBindingFor
import org.umamo.runtime.model.meshOf

/**
 * Returns the reference shape for the Relax brush's Geometry method in the 2D viewport (scale- and
 * rotation-invariant).  Meshes use pixel-space UVs when the art dimensions are known, falling back
 * to their default form; lattices use their default form.
 *
 * @param PuppetModel        model    The model captured at pointer press.
 * @param OwnerWorldGeometry geometry The mesh or lattice captured at pointer press.
 * @param ElementEditStage   stage    The stage at which [geometry] was captured.
 * @param PuppetTextures?    textures The document's decoded atlas pages, or null if unavailable.
 * @return FloatArray? Interleaved reference positions, or null if the owner has no reference shape.
 */
internal fun relaxFollowedShape(model: PuppetModel, geometry: OwnerWorldGeometry, stage: ElementEditStage, textures: PuppetTextures?): FloatArray? =
	when (geometry) {
		is DrawableWorldGeometry -> uvShapeInPixels(model, geometry, textures) ?: geometry.defaultWorld()
		is LatticeWorldGeometry -> defaultLatticeWorld(model, geometry, stage)
		is BoneWorldGeometry -> null
	}

/**
 * Returns the reference shape for the Relax brush's Geometry method in the UV editor: the mesh at rest
 * (scale- and rotation-invariant).
 *
 * @param PuppetModel model      The model captured at pointer press.
 * @param DrawableId  drawableId The mesh's drawable id.
 * @return FloatArray? Interleaved reference positions, or null if the drawable has no mesh.
 */
internal fun relaxFollowedMesh(model: PuppetModel, drawableId: DrawableId): FloatArray? =
	// Fall back to rest positions for meshes that are not currently drawn (e.g., under a hidden deformer).
	captureDrawableWorld(model, emptyMap(), drawableId)?.world ?: model.meshOf(drawableId)?.positions

/**
 * Projects a mesh's UVs into pixel coordinates so the shape preserves the art's aspect ratio.
 *
 * @param PuppetModel           model    The model.
 * @param DrawableWorldGeometry geometry The mesh geometry.
 * @param PuppetTextures?       textures The document's decoded atlas pages, or null if unavailable.
 * @return FloatArray? Interleaved pixel-space positions, or null if the art dimensions are unknown.
 */
private fun uvShapeInPixels(model: PuppetModel, geometry: DrawableWorldGeometry, textures: PuppetTextures?): FloatArray? {
	val drawable = model.drawables.firstOrNull { candidate -> candidate.id == geometry.drawableId } ?: return null
	val uvs = drawable.mesh?.uvs ?: return null

	return (sourceLayerFrameOf(model, drawable) ?: atlasPageFrameOf(drawable, textures))?.displayPositions(uvs)
}

/**
 * Returns the source-layer edit frame for [drawable].  Preferred over the atlas page frame because a
 * layer may be non-uniformly scaled when packed onto its page.
 *
 * @param PuppetModel model    The model.
 * @param Drawable    drawable The drawable.
 * @return UvEditFrame? The frame, or null if the drawable has no source layer (e.g., MOC3 import).
 */
private fun sourceLayerFrameOf(model: PuppetModel, drawable: Drawable): UvEditFrame? {
	val tile = drawable.atlasTileId?.let { tileId -> model.atlas.tileById[tileId] }?.takeIf { tile -> tile.width > 0 && tile.height > 0 } ?: return null

	return model.atlasBindingFor(drawable)?.let { binding -> sourceLayerEditFrame(binding, tile.width, tile.height) }
}

/**
 * Returns the edit frame of the atlas page sampled by [drawable].
 *
 * @param Drawable        drawable The drawable.
 * @param PuppetTextures? textures The document's decoded atlas pages, or null if unavailable.
 * @return UvEditFrame? The frame, or null if the drawable has no atlas page.
 */
private fun atlasPageFrameOf(drawable: Drawable, textures: PuppetTextures?): UvEditFrame? {
	val page = textures?.atlasIndexOf(drawable)?.let { pageIndex -> textures.atlases.getOrNull(pageIndex) } ?: return null

	return atlasPageEditFrame(page.width, page.height)
}

/**
 * Evaluates a warp's default lattice in world space at [stage], leaving all other deformers unchanged.
 *
 * @param PuppetModel          model    The model.
 * @param LatticeWorldGeometry geometry The lattice geometry.
 * @param ElementEditStage     stage    The stage at which to evaluate.
 * @return FloatArray? Interleaved world positions, or null if the warp has no default lattice.
 */
private fun defaultLatticeWorld(model: PuppetModel, geometry: LatticeWorldGeometry, stage: ElementEditStage): FloatArray? {
	val default = (model.deformerById[geometry.deformerId] as? Deformer.Warp)?.defaultLattice ?: return null
	val stageAtDefault = ElementEditStage.Posed(stage.pose, stage.formOverrides + DeformerFormOverrides(lattices = mapOf(geometry.deformerId to default)))

	return captureLatticeWorld(model, geometry.deformerId, stageAtDefault)?.world
}