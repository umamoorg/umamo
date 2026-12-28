package org.umamo.ui.model.clipboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.edit.SelectionTarget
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
 * Pasting objects into the document they were copied from.  Nearly every paste lands at once.  One whose art has left
 * the atlas since, because its tile was deleted or was reloaded with nothing drawn from it, first has that art packed
 * around the rest, off the UI thread like every other pack.
 */

/**
 * The paste command's action for one document: it pastes what it is given over [host]'s session, and records in
 * [clipboard] what that made, which is where the next paste of the same objects goes.
 *
 * @param AtlasRepackHost host      The session, and what a pack of its atlas needs.
 * @param EditorClipboard clipboard The clipboard the objects came from.
 * @return Function The action, handed the objects, the Outliner row Paste was picked on or null to go by the active
 *   object, and whether objects can be edited at the moment it is called.
 */
internal fun pasteObjectsLauncher(host: AtlasRepackHost, clipboard: EditorClipboard): (held: ClipboardContent.Objects, clickedRow: SelectionTarget?, editsObjects: () -> Boolean) -> Unit {
	/**
	 * Records what a paste made, unless something else has been copied since.
	 *
	 * @param ClipboardContent.Objects              held   What was pasted.
	 * @param Map<SelectionTarget, SelectionTarget> copies What the paste made of each object.
	 */
	fun remember(held: ClipboardContent.Objects, copies: Map<SelectionTarget, SelectionTarget>) {
		clipboard.update(held.objects) { current -> current.copy(lastPaste = LastPaste(host.session.documentKey, copies)) }
	}

	return { held, clickedRow, editsObjects ->
		val prepared = host.session.preparedPaste(held.objects, held.lastPastedIn(host.session.documentKey), clickedRow ?: host.session.selection.value.active)

		if (prepared.objects.tilesToPack.isEmpty()) {
			remember(held, host.session.commitPaste(prepared))
		} else {
			host.scope.launch { runPackedPaste(host, prepared, editsObjects)?.let { copies -> remember(held, copies) } }
		}
	}
}

/**
 * Packs the art [prepared] needs around the art already on the pages, then records the paste as one undo step.  Runs on
 * the UI thread; the pack hops to the default dispatcher.  Nothing is pasted when the document changed meanwhile, when
 * its own art could not stay where it is, or when some of its drawables have no art but the pages a pack would replace.
 *
 * @param AtlasRepackHost host         The session, art, resolver, and shell callbacks.
 * @param PreparedPaste   prepared     The paste.
 * @param Function        editsObjects Whether objects can be edited, asked again when the pack is done.
 * @return Map<SelectionTarget, SelectionTarget>? What the paste made of each object, or null when nothing was pasted.
 */
internal suspend fun runPackedPaste(host: AtlasRepackHost, prepared: PreparedPaste, editsObjects: () -> Boolean): Map<SelectionTarget, SelectionTarget>? {
	val session = host.session
	val pasted = prepared.objects

	if (!canTakeArtwork(pasted.model)) {
		UmamoLog.warn("paste: the copied art is no longer on an atlas page, and packing it would replace pages some drawables have no other art than; nothing was pasted")
		session.emitNotice("notice.clipboard.bakedAtlas")

		return null
	}

	val outcome =
		host.progress.track(ProgressLabels.ATLAS_PACKING) {
			withContext(Dispatchers.Default) {
				packNewTilesAround(pasted.model, pasted.tilesToPack.toSet(), { tileId -> host.artRasters.decodeRaster(tileId) }, host.premultipliedAlpha, emptyList())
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
				UmamoLog.warn("paste: the document was being edited while the copied art was packed; nothing was pasted")
				session.emitNotice("notice.clipboard.superseded")

				return null
			}

			val copies = session.commitPaste(prepared, outcome.model)
			host.sessionAtlasPages?.prewarm(outcome.model.atlas, outcome.textures)
			outcome.notices.forEach { notice -> UmamoLog.warn("paste: ${describeImportNotice(notice)}") }

			copies
		}
	}
}