package org.umamo.ui.document

import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.render.PuppetTextures
import org.umamo.render.encodeAtlasPng
import org.umamo.render.withTexturePagesFrom
import org.umamo.runtime.model.PuppetModel

/*
 * Decides what a MOC3 export writes; Moc3DocumentWriter writes the bytes.
 *
 * Kept pure so page naming, verbatim-vs-re-encode selection, and bundle layout can be tested
 * without a file picker or filesystem.
 */

/**
 * Builds the exported MOC3 family for [document] at the picked file name.
 *
 * @param PuppetDocument    document          The document being exported (including source manifest
 *                                            and page bytes for MOC3-origin documents).
 * @param PuppetModel       edited            The model to write; see [exportedModelFor].
 * @param PuppetTextures    effectiveTextures The session's page set, matching what the viewport shows.
 * @param String            destinationName   The picked file name used to name the family.
 * @param Moc3ExportOptions options           What to include in the export.
 * @return Bundle The named byte arrays to write plus the report of unrepresentable items.
 */
fun prepareMoc3Export(
	document: PuppetDocument,
	edited: PuppetModel,
	effectiveTextures: PuppetTextures,
	destinationName: String,
	options: Moc3ExportOptions = Moc3ExportOptions.Default,
): Moc3Sidecars.Bundle {
	// Bind page indices from the decoded atlas set because CMO3-origin models carry none.
	val bound = withTexturePagesFrom(edited, effectiveTextures)
	// FileKit appends the extension, so derive the family base name from the picked file name.
	val basename = Moc3Sidecars.basenameFor(destinationName)
	val moc3Document = document as? Moc3Document

	return Moc3Sidecars.bundle(
		puppet = bound,
		basename = basename,
		pages = atlasPagesFor(effectiveTextures, moc3Document, basename),
		sidecars = exportedSidecarsFor(passThroughSidecars(moc3Document), options),
		source = moc3Document?.manifest,
		options = options,
		// Preserve baked skins as stored in the file they were merged from.
		storedChains = document.storedChains,
	)
}

/**
 * Filters retained pass-through sidecars according to [options].
 *
 * Applied before bundling so the manifest omits references to dropped sidecars.
 *
 * @param List              sidecars The retained pass-through sidecars.
 * @param Moc3ExportOptions options  What to include in the export.
 * @return List The sidecars to bundle.
 */
internal fun exportedSidecarsFor(
	sidecars: List<Moc3Sidecars.PassThroughSidecar>,
	options: Moc3ExportOptions,
): List<Moc3Sidecars.PassThroughSidecar> =
	sidecars.filter { sidecar ->
		when (sidecar.kind) {
			Moc3Sidecars.SidecarKind.Physics -> options.includePhysics

			Moc3Sidecars.SidecarKind.UserData -> options.includeUserData

			Moc3Sidecars.SidecarKind.Pose,
			Moc3Sidecars.SidecarKind.Expression,
			Moc3Sidecars.SidecarKind.Motion,
			-> true
		}
	}

/**
 * Builds the exported atlas pages in the decoded set's page order.
 *
 * Preserves manifest names and source PNG bytes when available.  Other origins use the official
 * Cubism layout (`Basename.Resolution/texture_NN.png`) and re-encode decoded pixels.  Iterates
 * the decoded set so every page referenced by a model index is emitted.
 *
 * @param PuppetTextures textures     The decoded atlas set driving the page list.
 * @param Moc3Document?  moc3Document The source MOC3 document, or null for other origins.
 * @param String         basename     The family base name for synthesized page names.
 * @return List The pages to write.
 */
internal fun atlasPagesFor(
	textures: PuppetTextures,
	moc3Document: Moc3Document?,
	basename: String,
): List<Moc3Sidecars.AtlasPage> {
	val textureFolder = "$basename.${atlasResolutionFor(textures)}"

	return textures.atlases.mapIndexed { pageIndex, atlas ->
		val sourceName = moc3Document?.manifest?.fileReferences?.textures?.getOrNull(pageIndex)
		Moc3Sidecars.AtlasPage(
			fileName = sourceName ?: "$textureFolder/texture_${paddedPageIndex(pageIndex)}.png",
			// Safe because MOC3-origin pages are never recomposed (repack requires atlas tiles and
			// Import Artwork rejects documents without them).
			bytes = moc3Document?.atlasPages?.getOrNull(pageIndex) ?: encodeAtlasPng(atlas),
		)
	}
}

/**
 * Returns the single resolution suffix for the texture subfolder (`Basename.Resolution/`).
 *
 * Uses the largest dimension across all pages to match the official single-folder layout.
 *
 * @param PuppetTextures textures The decoded atlas set.
 * @return Int The largest page dimension, or 0 when there are no pages.
 */
private fun atlasResolutionFor(textures: PuppetTextures): Int =
	textures.atlases.maxOfOrNull { atlas -> maxOf(atlas.width, atlas.height) } ?: 0

/**
 * Formats a page index with at least two digits (for example, `03` or `100`).
 *
 * @param Int pageIndex The page's index in the decoded set.
 * @return String The padded index string.
 */
private fun paddedPageIndex(pageIndex: Int): String = pageIndex.toString().padStart(2, '0')