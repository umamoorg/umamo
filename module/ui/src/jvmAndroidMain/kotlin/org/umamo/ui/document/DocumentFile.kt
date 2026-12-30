package org.umamo.ui.document

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.umamo.format.uma.UmaModel

/**
 * Mutable save state held alongside an open [Document], so saving updates the target `.uma` path and overlay
 * base without replacing the document identity (preserving retained graphs such as a CMO3 origin).
 */
class DocumentFile(origin: Document) {
	/** Target `.uma` path for plain Save, or null until the first Save As. */
	var umaPath: String? by mutableStateOf((origin as? UmaDocument)?.path)

	/** Base [UmaModel] the next save lays over so unknown entries and existing tiles survive; null until first save. */
	var base: UmaModel? = (origin as? UmaDocument)?.uma

	/** Whether the document opened read-only - it holds a required entry this version cannot interpret. */
	val readOnly: Boolean = (origin as? UmaDocument)?.isReadOnly == true

	/** Whether a save can be written at all (true for a puppet document that did not open read-only). */
	val canSave: Boolean = origin is PuppetDocument && !readOnly

	/** True while a save is running; a second save asked meanwhile is refused with a notice. */
	var saving: Boolean by mutableStateOf(false)

	/**
	 * In-flight save completing true on success and false on cancel or failure; null before the first save.
	 */
	var saveJob: Deferred<Boolean>? = null

	/**
	 * Runs [action] immediately if no save is in flight, or after the active save succeeds.  If the active save
	 * fails, [action] is skipped so callers such as quit do not discard a document whose write did not land.
	 *
	 * @param CoroutineScope scope     The scope the wait runs in.
	 * @param Function       onWaiting Called when there is a save to wait for, before the wait.
	 * @param Function       action    What to do once nothing is being written.
	 */
	fun afterPendingSave(scope: CoroutineScope, onWaiting: () -> Unit = {}, action: () -> Unit) {
		val pending = saveJob

		if (pending == null || pending.isCompleted) {
			action()

			return
		}

		onWaiting()
		scope.launch {
			if (pending.await()) {
				action()
			}
		}
	}

	/** Whether the once-per-document loss notice of a CMO3- or MOC3-origin document has been posted. */
	var lossNoticeShown: Boolean = false

	/**
	 * The name a Save As suggests, taking the origin's file name minus its extension so `Erica.cmo3` suggests
	 * `Erica`; null for a document with no file, which the caller names the localized untitled name.
	 */
	val suggestedBaseName: String? = origin.path?.let { saveSuggestedName(origin.displayName) }

	/**
	 * Base file name suggested for exports, following [umaPath] after a Save As or the origin file name without
	 * its extension; null when neither exists.
	 */
	val exportBaseName: String?
		get() = umaPath?.let { path -> saveSuggestedName(fileDisplayName(path)) } ?: suggestedBaseName
}