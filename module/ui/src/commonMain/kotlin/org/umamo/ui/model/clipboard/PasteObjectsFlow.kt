package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.CopiedFrom
import org.umamo.render.DecodedImage
import org.umamo.runtime.model.AtlasTileId
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.artwork.PackAroundOutcome
import org.umamo.ui.model.artwork.canTakeArtwork
import org.umamo.ui.model.artwork.describeImportNotice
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
 * The paste command's action for one document: it pastes what it is given over [host]'s session, and records in
 * [clipboard] what that made, which is where the next paste of the same objects goes.  A call while an earlier paste is
 * still packing its art is ignored, since that one's landing would only end this one.
 *
 * @param AtlasRepackHost host      The session, and what a pack of its atlas needs.
 * @param EditorClipboard clipboard The clipboard the objects came from.
 * @param PasteRunState   runState  The window's record of a paste in flight.
 * @return Function The action, handed the objects, the Outliner row Paste was picked on or null to go by the active
 *   object, and whether objects can be edited at the moment it is called.
 */
internal fun pasteObjectsLauncher(
	host: AtlasRepackHost,
	clipboard: EditorClipboard,
	runState: PasteRunState = PasteRunState(),
): (held: ClipboardContent.Objects, clickedRow: SelectionTarget?, editsObjects: () -> Boolean) -> Unit {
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
	 * @param Function                 paste Pastes it, and gives what that made of each object, or null for nothing.
	 */
	fun launchPaste(held: ClipboardContent.Objects, paste: suspend () -> Map<SelectionTarget, SelectionTarget>?) {
		runState.running = true

		host.scope.launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				paste()?.let { copies -> remember(held, copies) }
			} finally {
				runState.running = false
			}
		}
	}

	return launcher@{ held, clickedRow, editsObjects ->
		if (runState.running) {
			return@launcher
		}

		val active = clickedRow ?: host.session.selection.value.active

		if (held.document !== host.session.documentKey) {
			launchPaste(held) { runPasteFromAnotherDocument(host, held, active, editsObjects) }
		} else {
			val prepared = host.session.preparedPaste(held.objects, held.lastPastedIn(host.session.documentKey), active)

			if (prepared.objects.tilesToPack.isEmpty()) {
				remember(held, host.session.commitPaste(prepared))
			} else {
				launchPaste(held) { runPackedPaste(host, prepared, editsObjects = editsObjects) }
			}
		}
	}
}

/**
 * Pastes objects copied in another document, with their art, as one undo step.  Runs on the UI thread; the reading and
 * the pack hop off it.
 *
 * Nothing is pasted when some of the art cannot be taken along: a drawable without a tile has its art only on the pages
 * of the document it was copied in, and a tile may have no usable pixels.
 *
 * @param AtlasRepackHost          host         The session, art, resolver, and shell callbacks.
 * @param ClipboardContent.Objects held         What was copied.
 * @param SelectionTarget?         active       The object that says where the paste goes, or null for none.
 * @param Function                 editsObjects Whether objects can be edited, asked again when the art is read and packed.
 * @return Map<SelectionTarget, SelectionTarget>? What the paste made of each object, or null when nothing was pasted.
 */
internal suspend fun runPasteFromAnotherDocument(
	host: AtlasRepackHost,
	held: ClipboardContent.Objects,
	active: SelectionTarget?,
	editsObjects: () -> Boolean,
): Map<SelectionTarget, SelectionTarget>? {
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

	val from = CopiedFrom.AnotherDocument(session.baselineModel, art.tiles, session.claimedParameterIds)
	val prepared = session.preparedPaste(held.objects, held.lastPastedIn(session.documentKey), active, from)

	return if (prepared.objects.tilesToPack.isEmpty()) session.commitPaste(prepared) else runPackedPaste(host, prepared, art.rasters, editsObjects)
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
 * @return Map<SelectionTarget, SelectionTarget>? What the paste made of each object, or null when nothing was pasted.
 */
internal suspend fun runPackedPaste(
	host: AtlasRepackHost,
	prepared: PreparedPaste,
	rasters: Map<AtlasTileId, DecodedImage> = emptyMap(),
	editsObjects: () -> Boolean,
): Map<SelectionTarget, SelectionTarget>? {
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
			val copies = session.commitPaste(prepared, outcome.model)
			host.sessionAtlasPages?.prewarm(outcome.model.atlas, outcome.textures)
			outcome.notices.forEach { notice -> UmamoLog.warn("paste: ${describeImportNotice(notice)}") }

			copies
		}
	}
}