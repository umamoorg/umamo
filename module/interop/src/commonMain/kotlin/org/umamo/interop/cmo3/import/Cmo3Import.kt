package org.umamo.interop.cmo3.import

import org.umamo.format.cmo3.Cmo3TargetVersion
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CImageCanvas
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.interop.cmo3.Cmo3TextureFrames
import org.umamo.interop.runtimeTargetOfCmo3Target
import org.umamo.interop.skinning.LiftedChain
import org.umamo.interop.skinning.RefusedChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.liftSkinningChains
import org.umamo.interop.skinning.segmentChainsOf
import org.umamo.interop.skinning.surveySkinning
import org.umamo.runtime.eval.withBoneLengthsFromCanvas
import org.umamo.runtime.keyform.withChannelsCompacted
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.canvasCenterWorldOriginX
import org.umamo.runtime.model.canvasCenterWorldOriginZ
import org.umamo.runtime.model.deriveRenderRoot

/**
 * Maps a parsed CMO3 model graph (`:format`) into the concrete [PuppetModel] (`:runtime`).
 *
 * This is the boundary that keeps CMO3's serialization quirks out of the deformation core.  The
 * raw graph is loosely typed (object fields are `Any?` holding already-resolved instances) and its
 * structure is encoded as GUID strings (`targetDeformerGuid`, `parentGuid`, `clipGuidList`), not
 * object links.  So mapping is two passes: (1) index every source by its GUID uuid → runtime id;
 * (2) build the runtime entities, resolving each cross-reference through those indices.
 *
 * This object is only the orchestrator.  The first pass is [Cmo3ImportContext]; the second sits in
 * per-concern producers beside it - [importParameters], [importParameterLinks], [importParameterTree],
 * [importParts], [importDeformers], [importDrawables], [importGlues], and [importRootChildren] - each
 * reading that one immutable context.  The skinning lift ([liftSkinningChains]) runs over the finished puppet
 * when a caller asks for it.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Model object graph</a>
 */
object Cmo3Import {
	/**
	 * Builds a [PuppetModel] from a CMO3 `CModelSource` root (e.g. from `Cmo3.read(file).root`).
	 *
	 * @param CModelSource modelSource     The parsed model root.
	 * @param Boolean      compactChannels Whether to run the post-import channel compaction (on by default).
	 *   Off imports the fanned-out tracks verbatim, which is the reference an equivalence test diffs
	 *   against and the switch to flip when bisecting a suspected compaction fault.
	 * @param Boolean      liftSkinning    Whether to merge each skinning chain into one drawable with bone weights; see
	 *   [importModelSource].
	 * @return PuppetModel The concrete runtime puppet.
	 */
	fun fromModelSource(modelSource: CModelSource, compactChannels: Boolean = true, liftSkinning: Boolean = false): PuppetModel =
		importModelSource(modelSource, compactChannels, liftSkinning).puppet

	/**
	 * Builds a [PuppetModel] from a CMO3 `CModelSource` root together with the atlas ingest the model was
	 * read from, for a caller that also needs the ingest's per-tile pixel resources (the document loader's
	 * byte supplier).  One walk of the layered-art web serves both, so the model's tile ids and the
	 * supplier's keys cannot come from two runs that disagree.
	 *
	 * @param CModelSource modelSource     The parsed model root.
	 * @param Boolean      compactChannels Whether to run the post-import channel compaction; see [fromModelSource].
	 * @param Boolean      liftSkinning    Whether to merge each chain the editor's Skinning command left (segment meshes
	 *   welded by glue, docs/format/CMO3.md §3 Skinning Chains) into one drawable with bone weights.  Off imports the
	 *   segments and their glue as the file stores them, which the result holds either way, beside the records of
	 *   what was merged: an export writes a session's skins back onto them.
	 * @return Cmo3ImportedDocument The puppet plus the atlas ingest it carries, and what the lift did when asked.
	 */
	fun importModelSource(modelSource: CModelSource, compactChannels: Boolean = true, liftSkinning: Boolean = false): Cmo3ImportedDocument {
		// Pass 1 - GUID uuid → runtime id, per category: the context's indexes.
		val context = Cmo3ImportContext(modelSource)

		// Pass 2 - build runtime entities, resolving references through the indexes above.
		val parameters = importParameters(context)
		val parameterLinks = importParameterLinks(context)
		val parameterTree = importParameterTree(context)
		val parts = importParts(context)
		val deformers = importDeformers(context)

		// The layered-art web, read once as model state: the atlas pages, the tiles, and which tile each
		// drawable samples.  Metadata only - no pixel is decoded here.
		val atlasIngest = cmo3AtlasIngest(modelSource)
		// Which image each drawable is shown from and which frame its stored coordinates are in.
		val textureFrames = Cmo3TextureFrames(modelSource)
		val drawables = importDrawables(context, parameters, atlasIngest, textureFrames)
		val glues = importGlues(context)
		val rootChildren = importRootChildren(context, parts, drawables)

		// CMO3: CModelSource.canvas -> CImageCanvas fields pixelWidth / pixelHeight - the document canvas
		// size.  A drawable's canvas mesh (DrawableMesh.positions) lives in this canvas px space (Y down, the
		// canvas rect spanning [0, width] x [0, height]; art may overhang it); the deform eval NEGATES Y into
		// world space.
		// A model without a canvas keeps the (0, 0) defaults.
		val canvas = modelSource.canvas as? CImageCanvas
		val canvasWidth = (canvas?.pixelWidth ?: 0).toFloat()
		val canvasHeight = (canvas?.pixelHeight ?: 0).toFloat()

		// The world origin is the CANVAS CENTER - the same origin a MOC3 export computes for CanvasInfo
		// (MOC3 §5.3 originX/originY = canvasWidth/2, canvasHeight/2 across the whole corpus).  It is NOT
		// CModelSource.modelInfo's CModelInfo.originInPixels: that CPoint sits at its (0, 0) default in
		// every corpus model, so reading it collapses both axis lines onto the canvas corner.  The center
		// is canvas-space, so its y negates into world space like every vertex (a positive canvas y stored
		// raw would float a full canvas above the art - the "X axis above the head" bug).  The viewport
		// axes cross here and snap.cursorToWorldOrigin lands here.  canvasCenterWorldOriginX / Z are the one
		// definition of that center, shared with the CMO3 export's check for an origin it cannot store.

		// Draw order is a pure derivation of the org tree + the parts' draw-order group flags / values, so
		// the renderer's render-order tree is computed, never a parallel source of truth that can drift.
		val model =
			PuppetModel(
				parameters = parameters,
				parts = parts,
				deformers = deformers,
				drawables = drawables,
				rootChildren = rootChildren,
				rootPartId = importRootPartId(context),
				glues = glues,
				parameterLinks = parameterLinks,
				parameterTree = parameterTree,
				canvasWidth = canvasWidth,
				canvasHeight = canvasHeight,
				worldOriginX = canvasCenterWorldOriginX(canvasWidth),
				worldOriginZ = canvasCenterWorldOriginZ(canvasHeight),
				// CMO3: CModelSource field targetVersionNo - the authored SDK target.  The SDK(N/A)/Latest
				// sentinel, unknown values, and an absent field all map to NoTarget, so nothing is
				// restricted.
				runtimeTarget = runtimeTargetOfCmo3Target(Cmo3TargetVersion.fromVersionNo(modelSource.targetVersionNo as? Int)),
				// CMO3: CTextureManager field isTextureInputModelImageMode - true displays the combined
				// layer images, false the packed atlas.  The texture manager is mandatory even when empty
				// (docs/format/CMO3.md §3), so an absent one falls back to the atlas default.
				rendersFromSourceLayers = (modelSource.textureManager as? CTextureManager)?.isTextureInputModelImageMode ?: false,
				atlas = atlasIngest.atlas,
				sources = atlasIngest.sources,
			)
		// The editor draws a handle at its stored length whatever scale its deformer stands at (docs/format/CMO3.md §3,
		// Rotation Deformer Handle), while a bone's length is in the bone's own space and is scaled with it.
		val withBoneLengths = model.withBoneLengthsFromCanvas()
		val withRenderRoot = withBoneLengths.copy(renderRoot = withBoneLengths.deriveRenderRoot())
		val puppet = if (compactChannels) withRenderRoot.withChannelsCompacted() else withRenderRoot

		if (!liftSkinning) {
			return Cmo3ImportedDocument(puppet, atlasIngest)
		}

		// The lift reads the finished puppet: the segments' agreement is judged on what was imported, compacted
		// channels included, and the survey finds the chains in the graph through this import's own reads.
		val lift = liftSkinningChains(puppet, segmentChainsOf(surveySkinning(context), puppet))

		return Cmo3ImportedDocument(lift.puppet, atlasIngest, lift.lifted, lift.refused, stored = puppet)
	}
}

/**
 * A CMO3 import's products: the runtime puppet, the atlas ingest it was built from, and what the skinning lift did.
 *
 * @property PuppetModel        puppet        The concrete runtime puppet.
 * @property Cmo3AtlasIngest    atlasIngest   The layered-art web the puppet's atlas came from, carrying the
 *                                            per-tile pixel resources the model deliberately does not hold.
 * @property List<LiftedChain>  liftedChains  The skinning chains merged into skinned drawables; empty when the
 *                                            import was not asked to lift, or the file holds none.
 * @property List<RefusedChain> refusedChains The skinning chains left as segments and glue, each with its reasons;
 *                                            empty when the import was not asked to lift.
 * @property PuppetModel        stored        The puppet as the file stores it, before any chain was lifted; the
 *                                            same instance as [puppet] when none was.
 */
class Cmo3ImportedDocument(
	val puppet: PuppetModel,
	val atlasIngest: Cmo3AtlasIngest,
	val liftedChains: List<LiftedChain> = emptyList(),
	val refusedChains: List<RefusedChain> = emptyList(),
	val stored: PuppetModel = puppet,
) {
	/** The file's own chains for a lowering to write the puppet's skins back onto, or null when none was lifted. */
	val storedChains: StoredChains? get() = if (liftedChains.isEmpty()) null else StoredChains(stored, puppet, liftedChains)
}