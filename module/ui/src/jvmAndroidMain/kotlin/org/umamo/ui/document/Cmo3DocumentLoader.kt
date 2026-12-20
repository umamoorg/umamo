package org.umamo.ui.document

import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.AtlasPageSet
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.cmo3AtlasPages
import org.umamo.interop.skinning.RefusedChain
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.render.UndecodablePagePolicy
import org.umamo.render.buildPuppetTextures
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.initialLiveParams

/**
 * A loaded `.cmo3`: the format model (the retained graph whose archive Export CMO3 reads a working copy
 * from, to reconcile the session's edits onto - Cmo3Export.apply), the runtime puppet + atlas textures +
 * source artwork (for render), live params.
 *
 * The retained graph and its archive stay exactly as the file was opened for the document's life: no
 * export writes into them, so everything that reads them - the raster store, [tilePng], a source read's
 * decomposed layers, a UMA save, and each export's working copy - sees the imported art, and none of
 * those reads, on whichever thread, races a write.
 */
class Cmo3Document(
	override val path: String,
	val cmo3: Cmo3Model,
	override val puppet: PuppetModel,
	override val textures: PuppetTextures,
	override val artRasters: SourceArtRasters,
	override val liveParams: LiveParams,
	/**
	 * The atlas pages as the CMO3 embedded them, kept from the open so a save can store those exact bytes
	 * while the atlas sits at its imported baseline.  A document assembled by hand (a test probe) has none,
	 * and a save of it derives its pages instead.
	 */
	val pageSet: AtlasPageSet = AtlasPageSet.EMPTY,
	/**
	 * A tile's layer PNG as the CMO3 embedded it when opened, or null for a tile the graph has no image for -
	 * the same lookup the raster store decodes through, exposed so a save can copy the bytes without a
	 * decode.  An imported tile's bytes never change: a reload supersedes the tile with a new id rather than
	 * rewriting this one, and an export rewrites the layer only in its own working copy.
	 */
	val tilePng: (AtlasTileId) -> ByteArray? = { null },
	/**
	 * Whether the import merged the file's skinning chains.  An export imports the retained graph again as its
	 * baseline, and has to import it the way [puppet] was.
	 */
	val liftsSkinning: Boolean = false,
	override val refusedChains: List<RefusedChain> = emptyList(),
) : PuppetDocument

/**
 * Assembles a [Cmo3Document] from an already-parsed CMO3.  Unlike the MOC3 loader this needs no
 * sibling files at all: a `.cmo3` carries its own pixels, so the whole document comes out of the one
 * parsed graph.
 *
 * Throws nothing of its own - the byte-level [loadDocument] wraps this call, so a malformed-but-
 * parseable graph that trips the import or the atlas walk surfaces as ParseFailed there.
 *
 * @param Cmo3Model cmo3         The parsed CMO3.
 * @param String    name         The file name (the failure display name).
 * @param String    path         The stored path or URI string recorded on the document.
 * @param Boolean   liftSkinning Whether to merge each skinning chain into one drawable with bone weights.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
internal fun buildCmo3Document(cmo3: Cmo3Model, name: String, path: String, liftSkinning: Boolean = false): DocumentLoad {
	val root = cmo3.root as? CModelSource

	if (root == null) {
		UmamoLog.error("failed to open $path: the CMO3 has no model source")

		return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ParseFailed, name))
	}

	val imported = Cmo3Import.importModelSource(root, liftSkinning = liftSkinning)
	val puppet = imported.puppet
	logRefusedChains(path, puppet, imported.refusedChains)
	// The atlas walk takes the root plus a pixel lookup rather than the Cmo3Model itself, which is what
	// keeps it in :interop's commonMain; the archive-backed lookup is the only JVM-bound half and it is
	// supplied from here.  Decoding is the renderer's, and a CMO3 skips a page that will not decode
	// rather than refusing the document: its pixels are embedded in the model file, so one corrupt
	// resource inside an otherwise editable rig must not cost the rigger everything else.  Skip never
	// returns null, so the fallback is unreachable - the shared builder's return type is nullable only
	// to serve the Fail policy.
	val pageSet = cmo3AtlasPages(root, imported.atlasIngest, cmo3::extractLayerPng)
	val textures =
		buildPuppetTextures(
			pageSet.pageBytes,
			pageSet.atlasIndexByDrawableId,
			pageSet.premultipliedAlpha,
			UndecodablePagePolicy.Skip,
		) ?: PuppetTextures(emptyList(), emptyMap(), pageSet.premultipliedAlpha)
	// The source artwork's PIXELS.  Its inventory and placements are model state, read by the import
	// above (whose one atlas walk also yields the per-tile resources); this is only the lazy byte
	// supplier, which defers every raster to first request so opening a model with hundreds of layers
	// costs no more than opening one without.
	val tileResources = imported.atlasIngest.imageResourceByTile
	val tilePng: (AtlasTileId) -> ByteArray? = { tileId -> tileResources[tileId]?.let(cmo3::extractLayerPng) }
	val artRasters = SourceArtRasters.fromPng(tilePng)

	return DocumentLoad.Loaded(Cmo3Document(path, cmo3, puppet, textures, artRasters, initialLiveParams(puppet), pageSet, tilePng, liftSkinning, imported.refusedChains))
}