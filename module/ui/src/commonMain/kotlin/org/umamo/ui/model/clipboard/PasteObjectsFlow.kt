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

/*
 * Pasting objects.  Nearly every paste into the document they were copied from lands at once.  One whose art has left the
 * atlas since, because its tile was deleted or was reloaded with nothing drawn from it, first has that art packed around
 * the rest, off the UI thread like every other pack.
 *
 * Into another document the art goes with the objects, so it is read first, also off the UI thread, and what the document
 * lacks is packed the same way.
 */

/**
 * Whether a paste is still reading or packing its art.  Held for as long as the window and not in the launcher, which is
 * made anew whenever the command table is.
 */
internal class PasteRunState {
	/** True from the launch of such a paste until it has landed or given up. */
	var running: Boolean = false
}

/**
 * A paste that has been recorded.
 *
 * @property Map<SelectionTarget, SelectionTarget> copies      What it made of each copied object.
 * @property List<SourceArtImportNotice>           packNotices What the pack of its art could not do.
 */
internal class LandedPaste(
	val copies: Map<SelectionTarget, SelectionTarget>,
	val packNotices: List<SourceArtImportNotice> = emptyList(),
)

/**
 * The paste command's action for one document: it pastes what it is given over [host]'s session, and records in
 * [clipboard] what that made, which is where the next paste of the same objects goes.  A call while an earlier paste is
 * still packing its art is ignored, since that one's landing would only end this one.
 *
 * @param AtlasRepackHost host      The session, and what a pack of its atlas needs.
 * @param EditorClipboard clipboard The clipboard the objects came from.
 * @param PasteRunState   runState  The window's record of a paste in flight.
 * @return Function The action, handed the objects, the Outliner row Paste was picked on or null to go by the active
 *   object, the area the paste shows its settings in or null for none, and whether objects can be edited at the moment it
 *   is called.
 */
internal fun pasteObjectsLauncher(
	host: AtlasRepackHost,
	clipboard: EditorClipboard,
	runState: PasteRunState = PasteRunState(),
): (held: ClipboardContent.Objects, clickedRow: SelectionTarget?, areaId: String?, editsObjects: () -> Boolean) -> Unit {
	/**
	 * Records what a paste made, unless something else has been copied since.
	 *
	 * @param ClipboardContent.Objects              held   What was pasted.
	 * @param Map<SelectionTarget, SelectionTarget> copies What the paste made of each object.
	 */
	fun remember(held: ClipboardContent.Objects, copies: Map<SelectionTarget, SelectionTarget>) {
		clipboard.update(held.objects) { current -> current.copy(lastPaste = LastPaste(host.session.documentKey, copies)) }
	}

	/**
	 * Launches a paste that may take a while.  One with nothing to read or pack is done when this returns.
	 *
	 * @param ClipboardContent.Objects held  What is pasted.
	 * @param Function                 paste Pastes it, and gives what landed, or null for nothing.
	 */
	fun launchPaste(held: ClipboardContent.Objects, paste: suspend () -> LandedPaste?) {
		runState.running = true

		host.scope.launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				paste()?.let { landed -> remember(held, landed.copies) }
			} finally {
				runState.running = false
			}
		}
	}

	return launcher@{ held, clickedRow, areaId, editsObjects ->
		if (runState.running) {
			return@launcher
		}

		val active = clickedRow ?: host.session.selection.value.active

		if (held.document !== host.session.documentKey) {
			launchPaste(held) { runPasteFromAnotherDocument(host, held, active, areaId, editsObjects) }
		} else {
			val prepared = host.session.preparedPaste(held.objects, held.lastPastedIn(host.session.documentKey), active)

			if (prepared.objects.tilesToPack.isEmpty()) {
				remember(held, landPaste(host.session, prepared).copies)
			} else {
				launchPaste(held) { runPackedPaste(host, prepared, editsObjects = editsObjects) }
			}
		}
	}
}

/**
 * Records a paste as one undo step, and says what it did.
 *
 * @param EditorSession session     The document's session.
 * @param PreparedPaste prepared    The paste.
 * @param PuppetModel   newModel    The model to record: the paste's own, or that one with its art packed.
 * @param List          packNotices What the pack could not do.
 * @return LandedPaste The paste as it landed.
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
 * Pastes objects copied in another document, with their art, as one undo step.  Runs on the UI thread; the reading and
 * the pack hop off it.
 *
 * Nothing is pasted when some of the art cannot be taken along: a drawable without a tile has its art only on the pages
 * of the document it was copied in, and a tile may have no usable pixels.
 *
 * When both documents have a parameter the objects are keyed on, the operation strip offers which of the two they use.
 *
 * @param AtlasRepackHost          host         The session, art, resolver, and shell callbacks.
 * @param ClipboardContent.Objects held         What was copied.
 * @param SelectionTarget?         active       The object that says where the paste goes, or null for none.
 * @param String?                  areaId       The area the strip shows in, or null for none.
 * @param Function                 editsObjects Whether objects can be edited, asked again when the art is read and packed.
 * @return LandedPaste? The paste, or null when nothing was pasted.
 */
internal suspend fun runPasteFromAnotherDocument(
	host: AtlasRepackHost,
	held: ClipboardContent.Objects,
	active: SelectionTarget?,
	areaId: String?,
	editsObjects: () -> Boolean,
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

	if (session.model.value !== base || !editsObjects()) {
		reportSuperseded(session)

		return null
	}

	val source = PasteFromElsewhere(session, held.objects, art.tiles, held.lastPastedIn(session.documentKey), active)
	val matching = session.adjustedRows(AdjustableOperationKind.PasteObjects).matchingParameters()
	val prepared = source.prepared(base, matching)
	val landed = (if (prepared.objects.tilesToPack.isEmpty()) landPaste(session, prepared) else runPackedPaste(host, prepared, art.rasters, editsObjects)) ?: return null

	if (prepared.objects.hasMatchingParameters) {
		offerMatchingParameters(source, matching, landed.packNotices, areaId)
	}

	return landed
}

/**
 * A paste from another document that can be worked out again.  The strip holds it for as long as it offers the paste's
 * settings, so it has what is known of the art and none of the pixels.
 *
 * @property EditorSession                         session The session of the document pasted into.
 * @property ObjectCopy                            objects What was copied.
 * @property Map<AtlasTileId, CopiedTile>          tiles   What is known of its art, by the id each tile was copied with.
 * @property Map<SelectionTarget, SelectionTarget> last    What the paste before this one made in the document.
 * @property SelectionTarget?                      active  The object that says where the paste goes, or null for none.
 */
private class PasteFromElsewhere(
	val session: EditorSession,
	private val objects: ObjectCopy,
	private val tiles: Map<AtlasTileId, CopiedTile>,
	private val last: Map<SelectionTarget, SelectionTarget>,
	private val active: SelectionTarget?,
) {
	/**
	 * Works the paste out.
	 *
	 * @param PuppetModel        base     The model to paste into.
	 * @param MatchingParameters matching What happens with a parameter both documents have.
	 * @return PreparedPaste The paste.
	 */
	fun prepared(base: PuppetModel, matching: MatchingParameters): PreparedPaste =
		session.preparedPaste(objects, last, active, CopiedFrom.AnotherDocument(session.baselineModel, tiles, session.claimedParameterIds, matching), base)
}

/**
 * Offers on the operation strip what the paste that just landed does with a parameter both documents have.
 *
 * A changed row works the paste out again and leaves its art where the first run packed it, since the pack does not depend
 * on what the objects are keyed on.
 *
 * @param PasteFromElsewhere source      The paste.
 * @param MatchingParameters matching    What it did with such a parameter.
 * @param List               packNotices What the pack of its art could not do, which every run has to say.
 * @param String?            areaId      The area the strip shows in, or null for none.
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
 * Says that nothing was pasted because the document was being edited meanwhile.
 *
 * @param EditorSession session The document's session.
 */
private fun reportSuperseded(session: EditorSession) {
	UmamoLog.warn("paste: the document was being edited while the copied art was packed; nothing was pasted")
	session.emitNotice("notice.clipboard.superseded")
}

/**
 * Packs the art [prepared] needs around the art already on the pages, then records the paste as one undo step.  Runs on
 * the UI thread; the pack hops to the default dispatcher.  Nothing is pasted when the document changed meanwhile, when
 * its own art could not stay where it is, or when some of its drawables have no art but the pages a pack would replace.
 *
 * @param AtlasRepackHost host         The session, art, resolver, and shell callbacks.
 * @param PreparedPaste   prepared     The paste.
 * @param Map             rasters      The pixels of art the document has never had, by the id it is pasted under.
 * @param Function        editsObjects Whether objects can be edited, asked again when the pack is done.
 * @return LandedPaste? The paste, or null when nothing was pasted.
 */
internal suspend fun runPackedPaste(
	host: AtlasRepackHost,
	prepared: PreparedPaste,
	rasters: Map<AtlasTileId, DecodedImage> = emptyMap(),
	editsObjects: () -> Boolean,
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
			// A gesture or a mode begun during the pack holds the objects as they are, as much as an edit changes them.
			if (session.model.value !== prepared.base || !editsObjects()) {
				reportSuperseded(session)

				return null
			}

			// Only the art the document gained: what it had already keeps the pixels the renderer knows it by.
			host.artRasters.addDecoded(rasters.filterKeys { tileId -> tileId in outcome.model.atlas.tileById && tileId !in prepared.base.atlas.tileById })
			val landed = landPaste(session, prepared, outcome.model, outcome.notices)
			host.sessionAtlasPages?.prewarm(outcome.model.atlas, outcome.textures)

			landed
		}
	}
}