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
 * Finds the shape that Relax's Geometry method follows for one mesh or lattice in the 2D viewport.  Only its proportions
 * count, so it can have any size and angle.
 *
 * A mesh follows its UVs over the art they cut out, or its default form when the art's size is not known.  A lattice
 * follows its default form, as the viewport would draw it.
 *
 * @param PuppetModel        model    The model at the press.
 * @param OwnerWorldGeometry geometry The mesh or lattice as captured at the press.
 * @param ElementEditStage   stage    The stage it was captured at.
 * @param PuppetTextures?    textures The document's decoded atlas pages, or null when there are none.
 * @return FloatArray? The points, interleaved, or null when there is no shape to follow.
 */
internal fun relaxFollowedShape(model: PuppetModel, geometry: OwnerWorldGeometry, stage: ElementEditStage, textures: PuppetTextures?): FloatArray? =
	when (geometry) {
		is DrawableWorldGeometry -> uvShapeInPixels(model, geometry, textures) ?: geometry.defaultWorld()
		is LatticeWorldGeometry -> defaultLatticeWorld(model, geometry, stage)
		is BoneWorldGeometry -> null
	}

/**
 * Finds the shape that Relax's Geometry method follows for a mesh's UVs in the UV editor: the mesh itself at rest.  Only its
 * proportions count, as for [relaxFollowedShape].
 *
 * @param PuppetModel model      The model at the press.
 * @param DrawableId  drawableId The mesh's drawable.
 * @return FloatArray? The points, interleaved, or null for a drawable without a mesh.
 */
internal fun relaxFollowedMesh(model: PuppetModel, drawableId: DrawableId): FloatArray? =
	// A mesh that is not drawn, as under a hidden deformer, still has a shape of its own.
	captureDrawableWorld(model, emptyMap(), drawableId)?.world ?: model.meshOf(drawableId)?.positions

/**
 * Measures a mesh's UVs in pixels of the art they cut out.  A width and a height of 1 are rarely as many pixels, so the UVs
 * themselves have other proportions than the art.
 *
 * @param PuppetModel           model    The model.
 * @param DrawableWorldGeometry geometry The mesh.
 * @param PuppetTextures?       textures The document's decoded atlas pages.
 * @return FloatArray? The points, or null when the size of the art is not known.
 */
private fun uvShapeInPixels(model: PuppetModel, geometry: DrawableWorldGeometry, textures: PuppetTextures?): FloatArray? {
	val drawable = model.drawables.firstOrNull { candidate -> candidate.id == geometry.drawableId } ?: return null
	val uvs = drawable.mesh?.uvs ?: return null

	return (sourceLayerFrameOf(model, drawable) ?: atlasPageFrameOf(drawable, textures))?.displayPositions(uvs)
}

/**
 * Finds the frame of the layer a mesh was cut from.  It comes before the page's, since a layer can be placed on its page
 * wider or taller than it is.
 *
 * @param PuppetModel model    The model.
 * @param Drawable    drawable The drawable.
 * @return UvEditFrame? The frame, or null for a drawable without a layer, such as one from a MOC3.
 */
private fun sourceLayerFrameOf(model: PuppetModel, drawable: Drawable): UvEditFrame? {
	val tile = drawable.atlasTileId?.let { tileId -> model.atlas.tileById[tileId] }?.takeIf { tile -> tile.width > 0 && tile.height > 0 } ?: return null

	return model.atlasBindingFor(drawable)?.let { binding -> sourceLayerEditFrame(binding, tile.width, tile.height) }
}

/**
 * Finds the frame of the atlas page a mesh samples.
 *
 * @param Drawable        drawable The drawable.
 * @param PuppetTextures? textures The document's decoded atlas pages.
 * @return UvEditFrame? The frame, or null for a drawable without a page.
 */
private fun atlasPageFrameOf(drawable: Drawable, textures: PuppetTextures?): UvEditFrame? {
	val page = textures?.atlasIndexOf(drawable)?.let { pageIndex -> textures.atlases.getOrNull(pageIndex) } ?: return null

	return atlasPageEditFrame(page.width, page.height)
}

/**
 * Draws a warp's default form where the viewport would show it at [stage], with every other deformer as it is there.
 *
 * @param PuppetModel          model    The model.
 * @param LatticeWorldGeometry geometry The lattice.
 * @param ElementEditStage     stage    The stage.
 * @return FloatArray? The points, or null for a warp without a default form.
 */
private fun defaultLatticeWorld(model: PuppetModel, geometry: LatticeWorldGeometry, stage: ElementEditStage): FloatArray? {
	val default = (model.deformerById[geometry.deformerId] as? Deformer.Warp)?.defaultLattice ?: return null
	val stageAtDefault = ElementEditStage.Posed(stage.pose, stage.formOverrides + DeformerFormOverrides(lattices = mapOf(geometry.deformerId to default)))

	return captureLatticeWorld(model, geometry.deformerId, stageAtDefault)?.world
}