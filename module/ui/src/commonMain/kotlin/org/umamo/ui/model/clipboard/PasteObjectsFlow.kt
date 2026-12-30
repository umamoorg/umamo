package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.withPlacementsOf
import org.umamo.edit.clipboard.CopiedFrom
import org.umamo.edit.clipboard.CopiedTile
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.matchingParameters
import org.umamo.edit.clipboard.objectPasteParameters
import org.umamo.interop.art.SourceArtImportNotice
import org.umamo.render.DecodedImage
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.artwork.PackAroundOutcome
import org.umamo.ui.model.artwork.canTakeArtwork
import org.umamo.ui.model.artwork.packNewTilesAround
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.progress.track
import org.umamo.ui.transform.PreparedPaste
import org.umamo.ui.transform.commitPaste
import org.umamo.ui.transform.preparedPaste
import kotlin.coroutines.cancellation.CancellationException

/*
 * Asynchronous object paste pipeline.  Same-document pastes with intact atlas tiles commit synchronously;
 * missing tiles and cross-document pastes decode and pack off the UI thread first.
 */

/**
 * Tracks whether an async paste is currently running.  Scoped to the window rather than the launcher, which is
 * recreated whenever the command table rebuilds.
 */
internal class PasteRunState {
	/** True while a paste is loading or packing. */
	var running: Boolean = false
}

/**
 * Result of a committed paste operation.
 *
 * @property Map<SelectionTarget, SelectionTarget> copies      Mapping from copied objects to pasted objects.
 * @property List<SourceArtImportNotice>           packNotices Notices emitted during atlas packing.
 */
internal class LandedPaste(
	val copies: Map<SelectionTarget, SelectionTarget>,
	val packNotices: List<SourceArtImportNotice> = emptyList(),
)

/**
 * Returns a paste launcher for [host]'s session that records the resulting mapping in [clipboard] and ignores
 * overlapping calls while another paste is running.
 *
 * @param AtlasRepackHost host      Session and atlas packing dependencies.
 * @param EditorClipboard clipboard Source clipboard.
 * @param PasteRunState   runState  Window-scoped guard for in-flight pastes.
 * @return Function Action taking the copied objects, optional clicked Outliner row, optional area id, and a validity check.
 */
internal fun pasteObjectsLauncher(
	host: AtlasRepackHost,
	clipboard: EditorClipboard,
	runState: PasteRunState = PasteRunState(),
): (held: ClipboardContent.Objects, clickedRow: SelectionTarget?, areaId: String?, canPaste: () -> Boolean) -> Unit {
	/**
	 * Records the latest paste mapping on [clipboard] if [held] is still current.
	 *
	 * @param ClipboardContent.Objects              held   The pasted clipboard entry.
	 * @param Map<SelectionTarget, SelectionTarget> copies Mapping from copied objects to pasted objects.
	 */
	fun remember(held: ClipboardContent.Objects, copies: Map<SelectionTarget, SelectionTarget>) {
		clipboard.update(held.objects) { current -> current.copy(lastPaste = LastPaste(host.session.documentKey, copies)) }
	}

	/**
	 * Runs [paste] while holding [runState], starting synchronously until the first suspension point.  A paste that
	 * fails, running out of memory included, ends with a notice and stops nothing else in the window.
	 *
	 * @param ClipboardContent.Objects held  The clipboard entry being pasted.
	 * @param Function                 paste Async paste operation returning the landed result, or null.
	 */
	fun launchPaste(held: ClipboardContent.Objects, paste: suspend () -> LandedPaste?) {
		runState.running = true

		host.scope.launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				paste()?.let { landed -> remember(held, landed.copies) }
			} catch (failure: CancellationException) {
				throw failure
			} catch (failure: Throwable) {
				UmamoLog.error("paste: the copied art could not be read or packed", failure)
				host.session.emitNotice("notice.clipboard.failed")
			} finally {
				runState.running = false
			}
		}
	}

	return launcher@{ held, clickedRow, areaId, canPaste ->
		if (runState.running) {
			return@launcher
		}

		val active = clickedRow ?: host.session.selection.value.active

		if (held.document !== host.session.documentKey) {
			launchPaste(held) { runPasteFromAnotherDocument(host, held, active, areaId, canPaste) }
		} else {
			val prepared = host.session.preparedPaste(held.objects, held.lastPastedIn(host.session.documentKey), active)

			if (prepared.objects.tilesToPack.isEmpty()) {
				remember(held, landPaste(host.session, prepared).copies)
			} else {
				launchPaste(held) { runPackedPaste(host, prepared, canPaste = canPaste) }
			}
		}
	}
}

/**
 * Commits [prepared] as one undo step and emits notices/logs for the result.
 *
 * @param EditorSession session     Target document session.
 * @param PreparedPaste prepared    The prepared paste.
 * @param PuppetModel   newModel    Model to commit (with packed placements when applicable).
 * @param List          packNotices Atlas packing notices.
 * @return LandedPaste The committed paste result.
 */
private fun landPaste(
	session: EditorSession,
	prepared: PreparedPaste,
	newModel: PuppetModel = prepared.objects.model,
	packNotices: List<SourceArtImportNotice> = emptyList(),
): LandedPaste {
	val copies = session.commitPaste(prepared, newModel)
	reportObjectsPasted(session, prepared, newModel, packNotices)

	return LandedPaste(copies, packNotices)
}

/**
 * Pastes objects from another document along with their tile artwork as one undo step.
 * Aborts if any drawable lacks portable tile art or readable pixels; offers parameter matching when both documents
 * share keyed parameter ids.
 *
 * @param AtlasRepackHost          host     Session, raster store, resolver, and callbacks.
 * @param ClipboardContent.Objects held     Copied objects and source art.
 * @param SelectionTarget?         active   Target object controlling placement, or null.
 * @param String?                  areaId   Area hosting the operation strip, or null.
 * @param Function                 canPaste Validity check re-evaluated after async reading and packing.
 * @return LandedPaste? The committed paste, or null if aborted.
 */
internal suspend fun runPasteFromAnotherDocument(
	host: AtlasRepackHost,
	held: ClipboardContent.Objects,
	active: SelectionTarget?,
	areaId: String?,
	canPaste: () -> Boolean,
): LandedPaste? {
	val session = host.session
	val base = session.model.value
	val copied = held.objects.model

	if (!canTakeArtwork(copied)) {
		for (drawable in copied.drawables.filter { drawable -> drawable.atlasTileId == null }) {
			UmamoLog.warn("paste: the art of drawable '${drawable.id.raw}' is only on the atlas pages of the puppet it was copied from; nothing was pasted")
		}

		session.emitNotice("notice.clipboard.pageArt")

		return null
	}

	val art = if (copied.atlas.tiles.isEmpty()) CopiedArt(emptyMap(), emptyMap()) else host.progress.track(ProgressLabels.ATLAS_PACKING) { copiedArtOf(copied, held.art) }
	val withoutArt = copied.drawables.filter { drawable -> drawable.atlasTileId !in art.tiles }

	if (withoutArt.isNotEmpty()) {
		for (drawable in withoutArt) {
			UmamoLog.warn("paste: the art of drawable '${drawable.id.raw}', tile '${drawable.atlasTileId?.raw}', cannot be read; nothing was pasted")
		}

		session.emitNotice("notice.clipboard.unreadableArt", arguments = listOf(withoutArt.size.toString()))

		return null
	}

	if (session.model.value !== base || !canPaste()) {
		reportSuperseded(session)

		return null
	}

	val source = PasteFromElsewhere(session, held.objects, art.tiles, held.lastPastedIn(session.documentKey), active)
	val matching = session.adjustedRows(AdjustableOperationKind.PasteObjects).matchingParameters()
	val prepared = source.prepared(base, matching)
	val landed = (if (prepared.objects.tilesToPack.isEmpty()) landPaste(session, prepared) else runPackedPaste(host, prepared, art.rasters, canPaste)) ?: return null

	if (prepared.objects.hasMatchingParameters) {
		offerMatchingParameters(source, matching, landed.packNotices, areaId)
	}

	return landed
}

/**
 * Pixel-free cross-document paste context retained by the operation strip for parameter-matching adjustments.
 *
 * @property EditorSession                         session Target document session.
 * @property ObjectCopy                            objects Copied objects.
 * @property Map<AtlasTileId, CopiedTile>          tiles   Tile metadata keyed by source tile id.
 * @property Map<SelectionTarget, SelectionTarget> last    Mapping from the prior paste in this document.
 * @property SelectionTarget?                      active  Target object controlling placement, or null.
 */
private class PasteFromElsewhere(
	val session: EditorSession,
	private val objects: ObjectCopy,
	private val tiles: Map<AtlasTileId, CopiedTile>,
	private val last: Map<SelectionTarget, SelectionTarget>,
	private val active: SelectionTarget?,
) {
	/**
	 * Recomputes the paste against [base] using [matching].
	 *
	 * @param PuppetModel        base     Model to paste into.
	 * @param MatchingParameters matching Matching-parameter resolution mode.
	 * @return PreparedPaste The prepared paste.
	 */
	fun prepared(base: PuppetModel, matching: MatchingParameters): PreparedPaste =
		session.preparedPaste(objects, last, active, CopiedFrom.AnotherDocument(session.baselineModel, tiles, session.claimedParameterIds, matching), base)
}

/**
 * Registers an adjustable operation for matching parameter ids, reusing the initial atlas packing on re-evaluation.
 *
 * @param PasteFromElsewhere source      Retained cross-document paste context.
 * @param MatchingParameters matching    Initial parameter-matching mode.
 * @param List               packNotices Atlas packing notices replayed on each adjustment.
 * @param String?            areaId      Area hosting the operation strip, or null.
 */
private fun offerMatchingParameters(source: PasteFromElsewhere, matching: MatchingParameters, packNotices: List<SourceArtImportNotice>, areaId: String?) {
	val session = source.session

	session.registerAdjustableOperation(AdjustableOperationKind.PasteObjects, session.model.value, areaId, objectPasteParameters(matching)) { record ->
		val again = source.prepared(record.baseSnapshot.model, record.parameters.matchingParameters())
		val model = again.objects.model.withPlacementsOf(session.model.value.atlas)

		if (session.amendLastCommit(record, model)) {
			reportObjectsPasted(session, again, model, packNotices)
		}
	}
}

/**
 * Logs and emits a notice indicating the paste was aborted due to concurrent edits.
 *
 * @param EditorSession session Target document session.
 */
private fun reportSuperseded(session: EditorSession) {
	UmamoLog.warn("paste: the document was being edited while the copied art was packed; nothing was pasted")
	session.emitNotice("notice.clipboard.superseded")
}

/**
 * Packs tiles required by [prepared] around existing atlas placements off the UI thread, then commits as one undo step.
 * Aborts if the document changes mid-pack, existing tiles cannot stay in place, or drawables rely on baked atlas pages.
 *
 * @param AtlasRepackHost host     Session, raster store, resolver, and callbacks.
 * @param PreparedPaste   prepared The prepared paste.
 * @param Map             rasters  New tile pixels keyed by destination tile id.
 * @param Function        canPaste Validity check re-evaluated after packing.
 * @return LandedPaste? The committed paste, or null if aborted.
 */
internal suspend fun runPackedPaste(
	host: AtlasRepackHost,
	prepared: PreparedPaste,
	rasters: Map<AtlasTileId, DecodedImage> = emptyMap(),
	canPaste: () -> Boolean,
): LandedPaste? {
	val session = host.session
	val pasted = prepared.objects

	if (!canTakeArtwork(pasted.model)) {
		UmamoLog.warn("paste: the copied art is not on an atlas page here, and packing it would replace pages some drawables have no other art than; nothing was pasted")
		session.emitNotice(if (prepared.from is CopiedFrom.AnotherDocument) "notice.import.bakedAtlas" else "notice.clipboard.bakedAtlas")

		return null
	}

	val outcome =
		host.progress.track(ProgressLabels.ATLAS_PACKING) {
			withContext(Dispatchers.Default) {
				packNewTilesAround(pasted.model, pasted.tilesToPack.toSet(), { tileId -> rasters[tileId] ?: host.artRasters.decodeRaster(tileId) }, host.premultipliedAlpha, emptyList())
			}
		}

	return when (outcome) {
		is PackAroundOutcome.Refused -> {
			for (refusal in outcome.refusals) {
				UmamoLog.warn("paste: the document's tile '${refusal.tileName}' could not be kept in place (${refusal.reason}); nothing was pasted")
			}

			host.report(AtlasRepackReport(outcome.refusals))

			null
		}

		is PackAroundOutcome.Packed -> {
			// A gesture or mode change started mid-pack invalidates the prepared paste just like a model edit.
			if (session.model.value !== prepared.base || !canPaste()) {
				reportSuperseded(session)

				return null
			}

			// Store only newly added tiles so existing tiles keep their cached rasters.
			host.artRasters.addDecoded(rasters.filterKeys { tileId -> tileId in outcome.model.atlas.tileById && tileId !in prepared.base.atlas.tileById })
			val landed = landPaste(session, prepared, outcome.model, outcome.notices)
			host.sessionAtlasPages?.prewarm(outcome.model.atlas, outcome.textures)

			landed
		}
	}
}