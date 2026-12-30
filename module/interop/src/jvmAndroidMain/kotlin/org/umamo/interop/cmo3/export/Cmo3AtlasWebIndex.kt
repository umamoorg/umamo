package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.model.custom.CModelImage
import org.umamo.format.cmo3.model.gen.CModelImageGroup
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.cmo3.model.gen.ModelImageEntry
import org.umamo.format.cmo3.model.type.CAffine
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3.uuidOf

/*
 * Indexes the retained graph's atlas web by tile id (model image guid).  Shared by the web
 * reconcile and per-tile placement lowering so both apply the same guid filtering and full canvas
 * affine capture.
 */

/**
 * One tracked entry: the element, the atlas that currently holds it, and that atlas's index.
 *
 * @property ModelImageEntry entry      The packed entry.
 * @property CTextureAtlas   atlas      The atlas element holding it.
 * @property Int             atlasIndex That atlas's index in the texture manager's list.
 */
internal class AtlasEntrySite(
	val entry: ModelImageEntry,
	val atlas: CTextureAtlas,
	val atlasIndex: Int,
)

/**
 * A texture manager's atlas web, keyed by tile id.
 *
 * @property Map  siteByTileId           Each tracked entry by the tile it packs.
 * @property List strayEntryAtlasIndices The atlas index of every entry that cannot be tracked (no
 *                                       guid, or a guid already seen), one element per such entry.
 * @property Map  modelImageByTileId     Each pooled model image by its guid.
 * @property Map  canvasAffineByTileId   Each model image's canvas placement as a six-float affine.
 */
internal class Cmo3AtlasWebIndex(
	val siteByTileId: Map<String, AtlasEntrySite>,
	val strayEntryAtlasIndices: List<Int>,
	val modelImageByTileId: Map<String, CModelImage>,
	val canvasAffineByTileId: Map<String, FloatArray>,
)

/**
 * Indexes [textureManager]'s atlas web.
 *
 * Built fresh by every pass that reads it rather than shared between them: the web reconcile moves
 * entries between atlases, so an index taken before it is stale for the placement lowering that runs
 * after.
 *
 * @param CTextureManager textureManager The retained graph's texture manager.
 * @return Cmo3AtlasWebIndex The web as it stands now.
 */
internal fun indexAtlasWeb(textureManager: CTextureManager): Cmo3AtlasWebIndex {
	// CMO3: CTextureManager field _textureAtlases -> CTextureAtlas field modelImages -> ModelImageEntry
	// field modelImageGuid.  Entry containment defines page membership; indices are raw list
	// positions.  Guid-less or duplicate entries stay put and only constrain page deletion.
	val siteByTileId = HashMap<String, AtlasEntrySite>()
	val strayEntryAtlasIndices = ArrayList<Int>()

	for ((atlasIndex, member) in elementsOf(textureManager._textureAtlases).withIndex()) {
		val atlas = member as? CTextureAtlas ?: continue

		for (entry in elementsOf(atlas.modelImages).filterIsInstance<ModelImageEntry>()) {
			val uuid = uuidOf(entry.modelImageGuid)

			if (uuid == null || siteByTileId.containsKey(uuid)) {
				strayEntryAtlasIndices.add(atlasIndex)
			} else {
				siteByTileId[uuid] = AtlasEntrySite(entry, atlas, atlasIndex)
			}
		}
	}

	// CMO3: CTextureManager field _modelImageGroups -> CModelImageGroup field _modelImages -> CModelImage
	// fields guid / _materialLocalToCanvasTransform.  Keep the full affine (not just translation) so
	// converted graphs preserve their linear part when recomposing transforms.
	val modelImageByTileId = HashMap<String, CModelImage>()
	val canvasAffineByTileId = HashMap<String, FloatArray>()

	for (group in elementsOf(textureManager._modelImageGroups).filterIsInstance<CModelImageGroup>()) {
		for (modelImage in elementsOf(group._modelImages).filterIsInstance<CModelImage>()) {
			val uuid = uuidOf(modelImage.guid) ?: continue
			modelImageByTileId[uuid] = modelImage
			val canvas = modelImage._materialLocalToCanvasTransform as? CAffine ?: continue
			canvasAffineByTileId[uuid] = canvas.toAffineArray()
		}
	}

	return Cmo3AtlasWebIndex(siteByTileId, strayEntryAtlasIndices, modelImageByTileId, canvasAffineByTileId)
}