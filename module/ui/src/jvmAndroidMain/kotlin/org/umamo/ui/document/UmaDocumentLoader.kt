package org.umamo.ui.document

import kotlinx.serialization.json.JsonObject
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaEntryKind
import org.umamo.format.uma.UmaFormatException
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaReadFailure
import org.umamo.format.uma.UmaReadOnlyReason
import org.umamo.interop.AtlasPageSet
import org.umamo.interop.uma.UmaDocumentBridge
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.render.UndecodablePagePolicy
import org.umamo.render.buildPuppetTextures
import org.umamo.render.deriveAtlasTextures
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.initialLiveParams
import org.umamo.ui.workspace.editorstate.EDITOR_STATE_SESSION
import org.umamo.ui.workspace.editorstate.savedPoseOf

/**
 * Rig document opened from Umamo's native `.uma` format.
 *
 * Retains [uma] as read so subsequent saves overlay the model while preserving unknown keys and unchanged
 * tile bytes (docs/format/UMA.md §3.3).  Files containing unreadable required entries open read-only.
 *
 * @property UmaModel      uma         Parsed `.uma` base retained for incremental saves.
 * @property AtlasPageSet? storedPages Stored render pages in page order, or null to derive from tiles on open.
 */
class UmaDocument(
	override val path: String,
	val uma: UmaModel,
	override val puppet: PuppetModel,
	override val textures: PuppetTextures,
	override val artRasters: SourceArtRasters,
	override val liveParams: LiveParams,
	val storedPages: AtlasPageSet?,
) : PuppetDocument {
	/** Required entries this version cannot interpret; empty when writable. */
	val readOnlyReasons: List<UmaReadOnlyReason>
		get() = uma.readOnlyReasons

	/** True when the file contains entries this version must not overwrite. */
	val isReadOnly: Boolean
		get() = uma.isReadOnly
}

/**
 * Parses a [UmaDocument] from raw file bytes, mapping codec errors to [DocumentOpenError].
 *
 * Unreadable required entries other than the puppet open the document read-only.
 *
 * @param ByteArray bytes File contents.
 * @param String    name  Display file name for failure alerts.
 * @param String    path  Stored path or URI recorded on the document.
 * @return DocumentLoad Loaded document, or a failure reason.
 */
internal fun buildUmaDocument(bytes: ByteArray, name: String, path: String): DocumentLoad {
	val uma =
		try {
			Uma.read(bytes)
		} catch (failure: UmaFormatException) {
			UmamoLog.error("failed to open $path: ${failure.message}", failure)

			return DocumentLoad.Failed(DocumentOpenFailure(openErrorOf(failure.failure), name))
		}

	// Report a newer puppet entry as NewerFormat so healthy files from newer versions are not flagged as corrupt.
	if (uma.holdsTooNewEntry(UmaEntryKind.Puppet)) {
		UmamoLog.warn("cannot open $path: its puppet entry needs a newer version of Umamo")

		return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.NewerFormat, name))
	}

	// Missing puppet entry is reported as ParseFailed by the caller.
	val puppet = UmaDocumentBridge.modelOf(uma)
	val pages = UmaDocumentBridge.pagesOf(uma)
	val artRasters = SourceArtRasters.fromPng { tileId -> pages.tilePng(tileId) }
	val stored = pages.pageSet
	// Skip corrupt stored pages so the rest of the rig stays editable.
	val textures =
		stored?.let { pageSet -> buildPuppetTextures(pageSet.pageBytes, pageSet.atlasIndexByDrawableId, pageSet.premultipliedAlpha, UndecodablePagePolicy.Skip)?.withTilesOf(puppet) }
			?: deriveAtlasTextures(puppet, artRasters, premultipliedAlpha = false)
			?: PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false)

	if (uma.isReadOnly) {
		UmamoLog.warn("opened $path read-only: " + uma.readOnlyReasons.joinToString { reason -> "'${reason.path}' (${reason.kind}): ${reason.cause}" })
	}

	// Saved pose is editor state and does not affect the model (UMA §7.4).
	val savedPose = savedPoseOf(uma.editorState?.get(EDITOR_STATE_SESSION) as? JsonObject)

	return DocumentLoad.Loaded(UmaDocument(path, uma, puppet, textures, artRasters, initialLiveParams(puppet, savedPose), stored))
}

/**
 * Maps a `.uma` codec read failure to a [DocumentOpenError].
 *
 * @param UmaReadFailure failure Codec failure reason.
 * @return DocumentOpenError Corresponding shell error.
 */
private fun openErrorOf(failure: UmaReadFailure): DocumentOpenError =
	when (failure) {
		is UmaReadFailure.NotUma -> DocumentOpenError.Unrecognized

		is UmaReadFailure.UnsupportedContainerVersion -> DocumentOpenError.NewerFormat

		is UmaReadFailure.CorruptContainer,
		is UmaReadFailure.MalformedManifest,
		is UmaReadFailure.MissingEntry,
		is UmaReadFailure.MalformedEntry,
		-> DocumentOpenError.ParseFailed
	}