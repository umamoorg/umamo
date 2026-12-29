package org.umamo.ui.document

import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.AtlasPageSet
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.cmo3AtlasPages
import org.umamo.interop.skinning.RefusedChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.describeRefusedChain
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.render.UndecodablePagePolicy
import org.umamo.render.buildPuppetTextures
import org.umamo.render.withSkinsRestingAtTheDefaultPose
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.initialLiveParams

/**
 * Loaded `.cmo3` document pairing the immutable source graph with its imported runtime puppet and textures.
 *
 * The retained graph and archive remain unmodified for the document lifetime so raster reads, UMA saves,
 * and CMO3 export baselines all observe the originally imported file.
 */
class Cmo3Document(
	override val path: String,
	val cmo3: Cmo3Model,
	override val puppet: PuppetModel,
	override val textures: PuppetTextures,
	override val artRasters: SourceArtRasters,
	override val liveParams: LiveParams,
	/**
	 * Atlas pages embedded in the source CMO3, reused when saving a `.uma` at the imported baseline.
	 */
	val pageSet: AtlasPageSet = AtlasPageSet.EMPTY,
	override val refusedChains: List<RefusedChain> = emptyList(),
	/**
	 * Original skinning chains used when exporting skins back to MOC3.
	 */
	override val storedChains: StoredChains? = null,
) : PuppetDocument

/**
 * Builds a [Cmo3Document] from a parsed [Cmo3Model].
 *
 * Skinning chains are lifted into weighted drawables where supported (docs/format/CMO3.md §3);
 * unsupported chains remain as segments and glue and are recorded in [Cmo3Document.refusedChains].
 *
 * @param Cmo3Model cmo3 Parsed CMO3 model.
 * @param String    name Display file name for failure reporting.
 * @param String    path Stored path or URI recorded on the document.
 * @return DocumentLoad Loaded document, or a failure reason.
 */
internal fun buildCmo3Document(cmo3: Cmo3Model, name: String, path: String): DocumentLoad {
	val root = cmo3.root as? CModelSource

	if (root == null) {
		UmamoLog.error("failed to open $path: the CMO3 has no model source")

		return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ParseFailed, name))
	}

	val imported = Cmo3Import.importModelSource(root, liftSkinning = true)
	// Chains without an original uncut mesh rest on their canvas mesh, which may not match the default pose.
	val puppet = withSkinsRestingAtTheDefaultPose(imported.puppet, imported.liftedChains.filter { chain -> chain.originalId == null }.map { chain -> chain.drawableId })
	val storedChains = imported.storedChains?.let { chains -> StoredChains(chains.stored, puppet, chains.chains) }

	// Log individual refusal reasons because the status bar shows only the count.
	for (chain in imported.refusedChains) {
		UmamoLog.warn("import: $path: ${describeRefusedChain(chain, puppet)}")
	}

	// Skip corrupt embedded pages so the rest of the rig stays editable.
	val pageSet = cmo3AtlasPages(root, imported.atlasIngest, cmo3::extractLayerPng)
	val textures =
		buildPuppetTextures(
			pageSet.pageBytes,
			pageSet.atlasIndexByDrawableId,
			pageSet.premultipliedAlpha,
			UndecodablePagePolicy.Skip,
		)?.withTilesOf(puppet) ?: PuppetTextures(emptyList(), emptyMap(), pageSet.premultipliedAlpha)
	// Lazy PNG supplier defers decoding embedded layers until first requested.
	val tileResources = imported.atlasIngest.imageResourceByTile
	val artRasters = SourceArtRasters.fromPng { tileId -> tileResources[tileId]?.let(cmo3::extractLayerPng) }

	return DocumentLoad.Loaded(Cmo3Document(path, cmo3, puppet, textures, artRasters, initialLiveParams(puppet), pageSet, imported.refusedChains, storedChains))
}