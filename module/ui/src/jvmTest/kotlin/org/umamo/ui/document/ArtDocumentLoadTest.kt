package org.umamo.ui.document

import org.umamo.edit.seed.HumanoidParameters
import org.umamo.format.binary.contentHashOf
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.custom.CWritableImage
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CImageIcon
import org.umamo.format.cmo3.model.gen.KeyformGridSource
import org.umamo.format.png.PngCodec
import org.umamo.interop.ExportNotice
import org.umamo.interop.art.SourceArtImportNotice
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.cmo3AtlasIngest
import org.umamo.interop.cmo3.import.cmo3SourceArtOf
import org.umamo.render.deriveAtlasTextures
import org.umamo.runtime.model.ParameterNode
import org.umamo.testkit.skipTest
import org.umamo.ui.model.thumbnails.DrawableThumbnailer
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end test loading a corpus PSD via [loadDocument], verifying its packed pages match
 * [deriveAtlasTextures], and checking that CMO3 export round-trips the rig.  Skips without `psd.sample`.
 */
class ArtDocumentLoadTest {
	private val sample: File? = System.getProperty("psd.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun aCorpusPsdOpensPackedAndExportsToARigThatReimports() {
		val file = sample

		if (file == null) {
			skipTest("psd.sample not present; skipping the artwork document gate")
		}

		val load = loadDocument(file.readBytes(), file.name, file.path)
		val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
		val puppet = document.puppet

		for (notice in document.importNotices) {
			println("import note: $notice")
		}

		assertTrue(puppet.drawables.isNotEmpty(), "the PSD has layers to rig")
		assertEquals(contentHashOf(file.readBytes()), puppet.sources.single().contentHash, "the source records the whole-file hash the watcher compares against")
		assertEquals(HumanoidParameters.list, puppet.parameters, "the default template seeds the humanoid set")
		assertTrue(puppet.rendersFromSourceLayers, "a fresh import shows the layers as drawn")
		assertTrue(puppet.atlas.pages.isNotEmpty(), "the pack at open produced pages")
		assertEquals(puppet.atlas.pages.size, document.textures.atlases.size, "one composed page per model page")

		// Every bound tile is either on a page or named in the notes - never silently unpacked.
		val notedUnpacked =
			document.importNotices.mapNotNull { notice ->
				when (notice) {
					is SourceArtImportNotice.LayerLargerThanPage -> notice.layerName
					is SourceArtImportNotice.LayerNotPacked -> notice.layerName
					else -> null
				}
			}.toSet()

		for (drawable in puppet.drawables) {
			val tile = assertNotNull(puppet.atlas.tileById[assertNotNull(drawable.atlasTileId)])
			val placement = tile.placement

			if (placement == null) {
				assertTrue(tile.name in notedUnpacked, "unpacked tile '${tile.name}' is named in the import notes")
			} else {
				assertTrue(placement.pageIndex in puppet.atlas.pages.indices, "tile '${tile.name}' sits on a page the model has")
				assertEquals(placement.pageIndex, document.textures.atlasIndexByDrawableId[drawable.id.raw], "the renderer's page map agrees")
			}

			assertNotNull(document.artRasters.rasterFor(tile.id), "tile '${tile.name}' has its pixels")
		}

		// Every packed page must match deriveAtlasTextures byte for byte.
		val derived = assertNotNull(deriveAtlasTextures(puppet, document.artRasters, premultipliedAlpha = false), "the packed model derives")
		assertEquals(document.textures.atlases.size, derived.atlases.size, "derived page count")

		for ((pageIndex, page) in document.textures.atlases.withIndex()) {
			val derivedPage = derived.atlases[pageIndex]
			assertEquals(page.width, derivedPage.width, "page $pageIndex width")
			assertEquals(page.height, derivedPage.height, "page $pageIndex height")
			assertTrue(page.rgba.contentEquals(derivedPage.rgba), "page $pageIndex composed at open differs from its derivation")
		}

		// The fresh-graph export re-imports to the same rig.
		val modelThumbnail = assertNotNull(DrawableThumbnailer(puppet, document.textures).modelRasterFor(), "the outliner composite exists for the model icon")
		val prepared =
			prepareCmo3Export(
				document = document,
				edited = puppet,
				effectiveTextures = document.textures,
				modelName = "gate",
				nowMillis = 0L,
				obfuscateKey = 0,
				modelThumbnail = modelThumbnail,
			)
		assertTrue(prepared.report.notices.none { notice -> notice is ExportNotice.MissingSourceArt }, "the export writes the real source art: ${prepared.report.notices}")
		val exportedBytes = Cmo3.write(prepared.model)
		val reread = Cmo3.read(exportedBytes)
		val rereadRoot = reread.root as CModelSource

		// Cubism requires every exported art mesh to carry a keyform grid and a default keyform
		// (setKeyformGridSource rejects null; getDefaultKeyForm throws "no KeyForms").
		val artMeshes = graphElements((rereadRoot.drawableSourceSet as? CDrawableSourceSet)?._sources).filterIsInstance<CArtMeshSource>()
		assertEquals(puppet.drawables.size, artMeshes.size, "one art mesh per drawable in the written graph")

		for (artMesh in artMeshes) {
			val gridSource = assertNotNull(artMesh.keyformGridSource as? KeyformGridSource, "art mesh '${artMesh.localName}' has a keyform grid")
			assertTrue(graphElements(gridSource.keyformsOnGrid).isNotEmpty(), "art mesh '${artMesh.localName}' grid has its default cell")
			assertTrue(graphElements(artMesh.keyforms).isNotEmpty(), "art mesh '${artMesh.localName}' has a default form")
		}

		// Model icon uses the rest-pose composite rather than the layered-image frame.
		val modelIconPath = assertNotNull(((rereadRoot._icon64 as? CImageIcon)?.image as? CWritableImage)?.image?.archivePath, "the model has a 64px icon")
		val modelIcon = PngCodec.read(assertNotNull(reread.archive.byPath(modelIconPath), "the model icon is embedded").content)
		assertEquals(64 to 64, modelIcon.width to modelIcon.height)
		var iconMinX = 64
		var iconMaxX = -1
		var iconMinY = 64
		var iconMaxY = -1

		for (y in 0 until 64) {
			for (x in 0 until 64) {
				if ((modelIcon.rgba[(y * 64 + x) * 4 + 3].toInt() and 0xFF) > 0) {
					iconMinX = minOf(iconMinX, x)
					iconMaxX = maxOf(iconMaxX, x)
					iconMinY = minOf(iconMinY, y)
					iconMaxY = maxOf(iconMaxY, y)
				}
			}
		}

		assertTrue(iconMaxX >= 0, "the model icon is not blank")
		val iconAspect = (iconMaxX - iconMinX + 1).toFloat() / (iconMaxY - iconMinY + 1)
		val thumbnailAspect = modelThumbnail.width.toFloat() / modelThumbnail.height
		assertTrue(abs(iconAspect - thumbnailAspect) <= thumbnailAspect * 0.1f, "the icon is shaped like the rest-pose composite: $iconAspect vs $thumbnailAspect")
		val reimported = Cmo3Import.fromModelSource(rereadRoot)
		// Compare by id because CMO3 storage order differs from panel order.
		val rereadById = reimported.drawables.associateBy { drawable -> drawable.id }
		assertEquals(puppet.drawables.map { drawable -> drawable.id }.toSet(), rereadById.keys, "the same drawables come back")
		assertEquals(
			puppet.parts.associate { part -> part.id to part.name },
			reimported.parts.associate { part -> part.id to part.name },
			"the same parts come back, named the same",
		)
		assertEquals(puppet.rootChildren, reimported.rootChildren, "the org tree's root keeps its order")
		assertEquals(puppet.parameters.map { parameter -> parameter.id }, reimported.parameters.map { parameter -> parameter.id }, "the seeded parameters")
		// Re-import builds parameterTree from the group hierarchy; ungrouped parameters trigger editor recovery logs.
		assertEquals(
			puppet.parameters.map { parameter -> ParameterNode.Param(parameter.id) },
			reimported.parameterTree,
			"every seeded parameter is in the root parameter group, in order",
		)
		assertEquals(puppet.atlas.pages, reimported.atlas.pages, "the page inventory")

		for (drawable in puppet.drawables) {
			val expected = assertNotNull(drawable.mesh)
			val reread = assertNotNull(rereadById[drawable.id], "${drawable.name} re-imports")
			assertEquals(drawable.name, reread.name, "${drawable.id.raw} keeps its name")
			val actual = assertNotNull(reread.mesh, "${drawable.name} keeps its mesh")
			assertEquals(expected.vertexCount, actual.vertexCount, "${drawable.name} vertex count")

			for (componentIndex in expected.uvs.indices) {
				assertEquals(expected.uvs[componentIndex], actual.uvs[componentIndex], 1e-4f, "${drawable.name} uv component $componentIndex")
				assertEquals(expected.positions[componentIndex], actual.positions[componentIndex], 1e-2f, "${drawable.name} position component $componentIndex")
			}
		}

		// Verify the exported layered image, layer rects, tile placements, and pixel bytes.
		val ingest = cmo3AtlasIngest(rereadRoot)
		val source = puppet.sources.single()
		val rereadSource = ingest.sources.single()
		assertEquals(source.name, rereadSource.name, "the layered image is the file")
		assertEquals(source.path, rereadSource.path, "with its path")
		assertEquals(source.lastModified, rereadSource.lastModified, "and its modification time")
		val rowsByKey = source.layers.associateBy { row -> row.key }
		assertTrue(rereadSource.layers.isNotEmpty(), "the layers came back")

		for (row in rereadSource.layers) {
			val original = assertNotNull(rowsByKey[row.key], "layer '${row.name}' comes back under its key")
			assertEquals(listOf(original.left, original.top, original.width, original.height), listOf(row.left, row.top, row.width, row.height), "'${row.name}' keeps its canvas rect")
		}

		val rereadTileByKey = ingest.atlas.tiles.associateBy { tile -> tile.source?.layerKey }

		for (tile in puppet.atlas.tiles) {
			val key = assertNotNull(tile.source?.layerKey)
			val rereadTile = assertNotNull(rereadTileByKey[key], "tile '${tile.name}' comes back bound to its layer")
			assertEquals(tile.placement, rereadTile.placement, "'${tile.name}' keeps its placement")
			assertEquals(tile.width to tile.height, rereadTile.width to rereadTile.height, "'${tile.name}' keeps its size")
		}

		val rereadArt = assertNotNull(cmo3SourceArtOf(rereadRoot, rereadSource.id) { resource -> reread.extractLayerPng(resource) }, "the layers read back as source art")

		for (tile in puppet.atlas.tiles) {
			val layer = rereadArt.layers.first { layer -> layer.id.raw == tile.source?.layerKey }
			val original = assertNotNull(document.artRasters.rasterFor(tile.id))
			assertEquals(original.width to original.height, layer.raster.width to layer.raster.height, "'${tile.name}' pixels are the tile's")
			assertTrue(original.rgba.contentEquals(layer.raster.rgba), "'${tile.name}' pixels round-trip byte for byte")
		}

		// Export reopens as a CMO3 document whose tiles retain stable PSD keys for subsequent reloads.
		val reopened = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(exportedBytes, "gate.cmo3", "/art/gate.cmo3")).document)
		assertEquals(puppet.atlas.tiles.size, reopened.puppet.atlas.tiles.size, "one tile per layer on reopen")
		assertTrue(reopened.puppet.atlas.tiles.all { tile -> tile.source?.stableKey == true }, "every reopened binding is a stable key")
		println("artwork gate: ${puppet.drawables.size} drawables, ${puppet.parts.size} parts, ${puppet.atlas.pages.size} page(s), ${document.importNotices.size} note(s)")
	}

	/**
	 * A CMO3 collection field as its elements, whichever container shape the serializer used.
	 *
	 * @param Any? collection The raw field.
	 * @return List The elements.
	 */
	private fun graphElements(collection: Any?): List<Any?> =
		when (collection) {
			is Map<*, *> -> collection.values.toList()
			is Iterable<*> -> collection.toList()
			is Array<*> -> collection.toList()
			else -> emptyList()
		}
}