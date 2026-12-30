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
import org.umamo.runtime.eval.withDefaultLattices
import org.umamo.runtime.keyform.withChannelsCompacted
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.canvasCenterWorldOriginX
import org.umamo.runtime.model.canvasCenterWorldOriginZ
import org.umamo.runtime.model.deriveRenderRoot

/**
 * Orchestrates conversion of a parsed CMO3 model graph (`:format`) into a runtime [PuppetModel].
 *
 * Pass 1 ([Cmo3ImportContext]) indexes every source by GUID uuid to runtime id.  Pass 2 runs the
 * per-category importers ([importParameters], [importParameterLinks], [importParameterTree],
 * [importParts], [importDeformers], [importDrawables], [importGlues], [importRootChildren]) against
 * that context.  When requested, [liftSkinningChains] runs on the finished puppet.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Model object graph</a>
 */
object Cmo3Import {
	/**
	 * Builds a [PuppetModel] from a CMO3 `CModelSource` root (e.g. from `Cmo3.read(file).root`).
	 *
	 * @param CModelSource modelSource     The parsed model root.
	 * @param Boolean      compactChannels Whether to run the post-import channel compaction (on by default).
	 *                                     Off imports the fanned-out tracks verbatim, which is the reference an equivalence test diffs
	 *                                     against and the switch to flip when bisecting a suspected compaction fault.
	 * @param Boolean      liftSkinning    Whether to merge each skinning chain into one drawable with bone weights; see
	 *                                     [importModelSource].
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
	 *                                     welded by glue, docs/format/CMO3.md §3 Skinning Chains) into one drawable with bone weights.  Off imports the
	 *                                     segments and their glue as the file stores them, which the result holds either way, beside the records of
	 *                                     what was merged: an export writes a session's skins back onto them.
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

		// CMO3: CModelSource.canvas -> CImageCanvas fields pixelWidth / pixelHeight.  Drawable meshes
		// live in canvas pixel space (Y down); deform eval negates Y into world space.
		val canvas = modelSource.canvas as? CImageCanvas
		val canvasWidth = (canvas?.pixelWidth ?: 0).toFloat()
		val canvasHeight = (canvas?.pixelHeight ?: 0).toFloat()

		// World origin is the canvas center, matching MOC3 CanvasInfo (§5.3).  CModelInfo.originInPixels
		// stays at (0, 0) in corpus models and is ignored.  Draw order derives from the org tree and
		// part draw-order groups.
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
		val withBoneLengths = model.withBoneLengthsFromCanvas().withDefaultLattices()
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