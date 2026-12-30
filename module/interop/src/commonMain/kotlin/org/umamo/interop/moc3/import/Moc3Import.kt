package org.umamo.interop.moc3.import

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.json.Cdi3Json
import org.umamo.interop.runtimeTargetOfMocVersion
import org.umamo.runtime.eval.withDefaultBoneLengths
import org.umamo.runtime.eval.withDefaultLattices
import org.umamo.runtime.keyform.withChannelsCompacted
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deriveRenderRoot
import org.umamo.runtime.model.partByDrawable

/**
 * Converts a decoded [MocDocument] and optional cdi3 display info into a [PuppetModel].
 *
 * Orchestrates the per-concern producers over a shared [Moc3ImportContext].  Root-space coordinates
 * map from model units to canvas pixels via CanvasInfo; warp-lattice and rotation-local spaces match
 * the runtime convention verbatim.  Deformer display names are absent from MOC3 and fall back to the
 * id (with the sole affected drawable appended when unambiguous).  Blend-shape deltas are converted
 * into absolute referenced forms using the default-pose grid reference.  Offscreens ingest into their
 * owner part's [org.umamo.runtime.model.PartComposite] as an Isolated part.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5</a>
 */
object Moc3Import {
	/**
	 * Builds a [PuppetModel] from a decoded [MocDocument] (e.g. from `Moc3.read(bytes)`).
	 *
	 * @param MocDocument mocDocument     The decoded semantic model.
	 * @param Cdi3Json?   displayInfo     The sibling cdi3.json (display names, parameter groups, combined
	 *                                    parameters), or null to fall back to raw format ids everywhere.
	 * @param Boolean     compactChannels Whether to run the post-import channel compaction (on by default);
	 *                                    see Cmo3Import.fromModelSource.
	 * @return PuppetModel The concrete runtime puppet.
	 */
	fun fromMocDocument(
		mocDocument: MocDocument,
		displayInfo: Cdi3Json?,
		compactChannels: Boolean = true,
	): PuppetModel {
		val context = Moc3ImportContext(mocDocument, displayInfo)

		val parameters = importParameters(context)
		val parameterLinks = importParameterLinks(context)
		val parameterTree = importParameterTree(context)
		val deformers = importDeformers(context)
		val drawables = importDrawables(context)
		val glues = importGlues(context)

		// Build the render tree before parts so panel order can be reconstructed from it.
		val renderRoot = importRenderRoot(context)
		val panelIndexByDrawable = panelIndexesFrom(renderRoot)
		val importedParts = importParts(context, panelIndexByDrawable)

		// Keep the flat drawables list back-to-front; unplaced drawables trail at the back in file order.
		val orderedDrawables =
			drawables.sortedByDescending { drawable -> panelIndexByDrawable[drawable.id] ?: Int.MAX_VALUE }

		val model =
			PuppetModel(
				parameters = parameters,
				parts = importedParts.records,
				deformers = deformers,
				drawables = orderedDrawables,
				rootChildren = importedParts.rootChildren,
				// MOC3 has no synthetic root part; entities at the root simply carry parentPartIndex -1.
				rootPartId = null,
				glues = glues,
				parameterLinks = parameterLinks,
				parameterTree = parameterTree,
				// MOC3 §5.3 CanvasInfo: width/height are the canvas size in pixels; the world origin is the
				// canvas-space origin with Y negated into world space (same convention as Cmo3Import).
				canvasWidth = context.canvas?.width ?: 0f,
				canvasHeight = context.canvas?.height ?: 0f,
				worldOriginX = context.canvasOriginX,
				worldOriginZ = -context.canvasOriginY,
				// Keep the raw canvas ppu (or null when absent) so export can distinguish an authored 1f from no canvas.
				pixelsPerUnit = context.canvas?.pixelsPerUnit,
				// MOC3 §3 Version Gating: start at the matching Cubism target.
				runtimeTarget = runtimeTargetOfMocVersion(mocDocument.version),
			)
		// Compaction must run last because deriveRenderRoot reads the channel tracks compaction lifts.
		// Fall back to inferring deformer parts only when MOC3 §5.6 s15 assigned none.
		val withDeformerParts =
			if (deformers.isNotEmpty() && deformers.all { deformer -> deformer.partId == null }) {
				model.copy(deformers = inferDeformerParts(deformers, orderedDrawables, model.partByDrawable()))
			} else {
				model
			}
		// MOC3 §5.6 stores no bone lengths, so synthesize defaults from the model geometry.
		val withBoneLengths = withDeformerParts.withDefaultBoneLengths().withDefaultLattices()
		val withRenderRoot =
			if (renderRoot != null) {
				withBoneLengths.copy(renderRoot = renderRoot)
			} else {
				withBoneLengths.copy(renderRoot = withBoneLengths.deriveRenderRoot())
			}

		return if (compactChannels) withRenderRoot.withChannelsCompacted() else withRenderRoot
	}
}