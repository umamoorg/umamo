package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.json.Model3Json
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.interop.moc3.import.moc3AtlasPages
import org.umamo.interop.skinning.RefusedChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.describeRefusedChain
import org.umamo.interop.skinning.liftMocSkinning
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.render.UndecodablePagePolicy
import org.umamo.render.buildPuppetTextures
import org.umamo.render.encodeAtlasPng
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.initialLiveParams

/**
 * A `.moc3` imported with its JSON sidecars and external atlas pages.  Export bakes every section fresh
 * from the model (docs/format/MOC3.md § 8), so only the original atlas page PNGs ([atlasPages], in
 * model3 texture order) are kept verbatim for re-export.
 */
class Moc3Document(
	override val path: String,
	override val puppet: PuppetModel,
	override val textures: PuppetTextures,
	override val liveParams: LiveParams,
	val atlasPages: List<ByteArray>,
	/** The parsed manifest, whose texture names and non-file sections a MOC3 export re-emits. */
	val manifest: Model3Json,
	/**
	 * Sidecars referenced by the manifest, kept as raw text with their manifest section kind so a MOC3
	 * export can re-emit them verbatim.
	 */
	val sidecars: List<Moc3Sidecars.PassThroughSidecar>,
	override val refusedChains: List<RefusedChain> = emptyList(),
	override val storedChains: StoredChains? = null,
) : PuppetDocument {
	/** Per-document store, empty on open; newly added artwork decodes into it. */
	override val artRasters: SourceArtRasters = SourceArtRasters { null }

	/**
	 * Returns one PNG per decoded page in decoded page order, preferring the original retained bytes
	 * and falling back to re-encoding the decoded page so later page indices stay valid.
	 *
	 * @return List<ByteArray> One PNG per decoded page.
	 */
	fun pagePngs(): List<ByteArray> = textures.atlases.mapIndexed { pageIndex, decoded -> atlasPages.getOrNull(pageIndex) ?: encodeAtlasPng(decoded) }
}

/**
 * Loads a `.moc3` and its sibling manifest, textures, and sidecars into a [Moc3Document] on [Dispatchers.IO].
 * Android SAF `content://` handles have no resolvable parent directory and fail as MissingManifest.
 *
 * @param PlatformFile file     The picked or reconstructed `.moc3` handle.
 * @param ByteArray    mocBytes The moc's already-read contents.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
suspend fun loadMoc3Document(file: PlatformFile, mocBytes: ByteArray): DocumentLoad =
	withContext(Dispatchers.IO) {
		val path = file.absolutePath()
		val directory = runCatching { path.toPath().parent }.getOrNull()
		buildMoc3Document(
			path = path,
			name = file.name,
			mocBytes = mocBytes,
			readRelative = { reference ->
				directory?.let { baseDirectory ->
					runCatching { FileSystem.SYSTEM.read(baseDirectory / reference) { readByteArray() } }.getOrNull()
				}
			},
		)
	}

/**
 * Builds a [Moc3Document] from moc bytes and sibling files supplied through [readRelative].
 * The manifest and listed textures are required; display info and pass-through sidecars are optional.
 * Skinning chains are merged into bone-weighted drawables (docs/format/MOC3.md §5.6); refused chains
 * are kept with their reasons.
 *
 * @param String    path         The stored path recorded on the document (the recent-files key).
 * @param String    name         The moc file name (`Erica.moc3`; sidecars derive from its basename).
 * @param ByteArray mocBytes     The moc's contents.
 * @param Function  readRelative Reads a manifest-directory-relative reference, or null when missing.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
internal fun buildMoc3Document(
	path: String,
	name: String,
	mocBytes: ByteArray,
	readRelative: (String) -> ByteArray?,
): DocumentLoad {
	// Shared with the export so import and re-export agree on the family's shape.
	val basename = Moc3Sidecars.basenameFor(name)

	// model3.json: the manifest that joins the family together.  Hard requirement; a manifest that
	// exists but does not parse is a ParseFailed, not a MissingManifest - the alert must not claim
	// a file is absent when it is sitting right there.
	val manifestName = "$basename.model3.json"
	val manifestBytes = readRelative(manifestName)

	if (manifestBytes == null) {
		UmamoLog.warn("cannot import $path: no $manifestName next to it")

		return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.MissingManifest, name))
	}

	val manifest =
		runCatching { Moc3.readModel3(manifestBytes.decodeToString()) }.getOrElse { failure ->
			UmamoLog.error("cannot import $path: $manifestName failed to parse", failure)

			return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ParseFailed, name))
		}

	if (manifest.fileReferences.moc.substringAfterLast('/') != name) {
		// The manifest names a different moc (a renamed file); the picked bytes stay authoritative.
		UmamoLog.warn("$manifestName references ${manifest.fileReferences.moc}, not $name; importing the picked file")
	}

	val mocDocument =
		runCatching { Moc3.read(mocBytes) }.getOrElse { failure ->
			UmamoLog.error("failed to decode $path", failure)

			return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ParseFailed, name))
		}

	// Atlas pages, in manifest order (a mesh's textureIndex indexes this list).  Hard requirement.
	// model3: FileReferences.Textures - the ordered atlas page paths, manifest-relative.
	val textureReferences = manifest.fileReferences.textures

	if (textureReferences.isEmpty()) {
		UmamoLog.warn("cannot import $path: $manifestName lists no textures")

		return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.MissingTexture, name))
	}

	// Check page indices before decoding PNGs so a mismatched manifest fails fast with a specific warning.
	for ((id, textureIndex) in mocDocument.artMeshes) {
		if (textureIndex !in textureReferences.indices) {
			UmamoLog.warn(
				"cannot import $path: $id references texture page $textureIndex, " +
					"but $manifestName lists ${textureReferences.size} page(s)",
			)

			return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.MissingTexture, name))
		}
	}

	val pageBytes =
		textureReferences.map { textureReference ->
			readRelative(textureReference) ?: run {
				UmamoLog.warn("cannot import $path: texture $textureReference is missing")

				return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.MissingTexture, name))
			}
		}
	// Undecodable sibling pages fail the load, unlike CMO3 where missing pages are skipped.
	val pageSet = moc3AtlasPages(mocDocument, pageBytes)
	val textures =
		buildPuppetTextures(
			pageSet.pageBytes,
			pageSet.atlasIndexByDrawableId,
			pageSet.premultipliedAlpha,
			UndecodablePagePolicy.Fail,
		)
			?: run {
				UmamoLog.warn("cannot import $path: an atlas page failed to decode")

				return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.MissingTexture, name))
			}

	// Pass-through sidecars are read now and re-emitted verbatim by a MOC3 export.  Every one is optional -
	// an unreadable physics file degrades the export's fidelity, never the open.
	val sidecars = readPassThroughSidecars(manifest, readRelative)

	// cdi3: optional display info; a parse failure degrades (cosmetics never block a working model).
	val displayInfo =
		Moc3Sidecars.readDisplayInfo(manifest.fileReferences.displayInfo, basename, readRelative) { reference, failure ->
			UmamoLog.warn("ignoring unparseable $reference: ${failure.message}")
		}

	// The import leaves warp/rotation-parented rest meshes in parent-deformer space (all a moc stores);
	// the post-pass evaluates the default pose to rewrite them into the editor's canvas-space convention.
	// Guarded like the byte-level CMO3 loader's whole body: a malformed-but-decodable moc that throws
	// inside the import or the evaluator must surface the ParseFailed alert, not crash the app.
	return runCatching {
		val imported = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(mocDocument, displayInfo))
		// A bake's chains are found by where their copies rest on the canvas, so the lift runs on the canvas-space
		// meshes and not inside the import.
		val lift = liftMocSkinning(imported)
		val puppet = lift.puppet
		val refusedChains = lift.refused

		// The shell only says that some chains were left as they are, so the log has each one's reasons.
		for (chain in refusedChains) {
			UmamoLog.warn("import: $path: ${describeRefusedChain(chain, puppet)}")
		}

		DocumentLoad.Loaded(
			Moc3Document(
				path = path,
				puppet = puppet,
				textures = textures,
				liveParams = initialLiveParams(puppet),
				atlasPages = pageBytes,
				manifest = manifest,
				sidecars = sidecars,
				refusedChains = refusedChains,
				storedChains = if (lift.lifted.isEmpty()) null else StoredChains(imported, puppet, lift.lifted),
			),
		)
	}.getOrElse { failure ->
		UmamoLog.error("failed to import $path", failure)
		DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ParseFailed, name))
	}
}

/**
 * Reads every manifest-referenced sidecar as raw text, tagged with its manifest field's [Moc3Sidecars.SidecarKind].
 * Excludes cdi3, which export regenerates from the model's current display names.
 *
 * @param Model3Json manifest     The parsed manifest.
 * @param Function   readRelative Reads a manifest-directory-relative reference, or null when missing.
 * @return List Each readable sidecar, with its kind and relative name.
 */
private fun readPassThroughSidecars(
	manifest: Model3Json,
	readRelative: (String) -> ByteArray?,
): List<Moc3Sidecars.PassThroughSidecar> {
	val references = LinkedHashMap<String, Moc3Sidecars.SidecarKind>()
	manifest.fileReferences.physics?.let { reference ->
		references[reference] = Moc3Sidecars.SidecarKind.Physics
	}
	manifest.fileReferences.pose?.let { reference -> references[reference] = Moc3Sidecars.SidecarKind.Pose }
	manifest.fileReferences.userData?.let { reference ->
		references[reference] = Moc3Sidecars.SidecarKind.UserData
	}
	manifest.fileReferences.expressions?.forEach { expression ->
		references[expression.file] = Moc3Sidecars.SidecarKind.Expression
	}
	manifest.fileReferences.motions?.values?.forEach { motions ->
		motions.forEach { motion -> references[motion.file] = Moc3Sidecars.SidecarKind.Motion }
	}
	val sidecars = ArrayList<Moc3Sidecars.PassThroughSidecar>(references.size)

	for ((reference, kind) in references) {
		val bytes = readRelative(reference)

		if (bytes == null) {
			UmamoLog.warn("sidecar $reference is missing; a MOC3 export will not carry it")

			continue
		}

		sidecars.add(Moc3Sidecars.PassThroughSidecar(kind, reference, bytes.decodeToString()))
	}

	return sidecars
}