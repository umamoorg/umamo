package org.umamo.ui.document

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.umamo.edit.EditorSession
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.cmo3.import.cmo3SourceArtOf
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.repack.AtlasRepackHost
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies that CMO3 export reconciles onto a working copy from the retained archive without mutating the open document.
 *
 * Uses in-memory art exported and reopened as a CMO3 so no corpus file is required.
 */
class Cmo3ExportIsolationTest {
	private val options = SourceArtImportOptions(alphaThreshold = 1, birthMeshMargin = 2)
	private val layerA = InMemoryLayer("lyid:1", "A", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 1))
	private val layerB = InMemoryLayer("lyid:2", "B", 1, LayerBounds(40, 40, 8, 8), solidRaster(8, 8, 2))

	/** Matches guid uuid attributes in main.xml; CMO3: every *Guid element carries its value as attribute uuid. */
	private val uuidAttribute = Regex("uuid=\"([0-9a-fA-F-]{36})\"")

	/** Layer A repainted and resized under the same key. */
	private val layerARepainted = InMemoryLayer("lyid:1", "A", 0, LayerBounds(10, 10, 12, 12), solidRaster(12, 12, 9))

	/** Layer A repainted with identical bounds and dimensions so only pixel bytes change. */
	private val layerARepaintedInPlace = InMemoryLayer("lyid:1", "A", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 9))

	/**
	 * Retained document state captured at open for post-export comparison.
	 *
	 * @property CaffArchive archive         Retained archive instance.
	 * @property ByteArray   originalTilePng Layer A embedded PNG as imported.
	 * @property ByteArray   mainXml         Serialized main.xml from the retained graph.
	 */
	private class RetainedState(val archive: CaffArchive, val originalTilePng: ByteArray, val mainXml: ByteArray)

	/**
	 * Reopened CMO3 fixture with layer A superseded by a reload.
	 *
	 * @property Cmo3Document   document          CMO3-origin document.
	 * @property PuppetModel    edited            Session model after reload.
	 * @property PuppetTextures effectiveTextures Published session pages.
	 * @property AtlasTileId    originalTileId    Imported tile id for layer A.
	 * @property AtlasTileId    replacementTileId Replacement tile id minted by reload.
	 * @property ArtSourceId    sourceId          Artwork source id.
	 * @property RetainedState  opened            Retained state captured at open.
	 */
	private class ReloadedCmo3(
		val document: Cmo3Document,
		val edited: PuppetModel,
		val effectiveTextures: PuppetTextures,
		val originalTileId: AtlasTileId,
		val replacementTileId: AtlasTileId,
		val sourceId: ArtSourceId,
		val opened: RetainedState,
	)

	/**
	 * Creates a CMO3-origin document from in-memory art, reloads layer A with [repainted], and awaits published pages.
	 *
	 * @param CoroutineScope scope     Scope for the repack host and page resolver.
	 * @param InMemoryLayer  repainted Replacement layer A.
	 * @return ReloadedCmo3 Fixture ready for export.
	 */
	private suspend fun reloadedCmo3(scope: CoroutineScope, repainted: InMemoryLayer = layerARepainted): ReloadedCmo3 {
		val artLoad = buildArtDocument(InMemoryArt(listOf(layerA, layerB)), FileKind.Psd, "a.psd", "/art/a.psd", options)
		val artDocument = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(artLoad).document)
		val cmo3Bytes = renderCmo3Export(artDocument, artDocument.puppet, artDocument.textures, "isolation", nowMillis = 0L, obfuscateKey = 0).bytes
		val document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(cmo3Bytes, "a.cmo3", "/art/a.cmo3")).document)
		val before = document.puppet
		val originalTile = before.atlas.tiles.first { tile -> tile.source?.layerKey == layerA.id.raw }
		assertEquals(true, originalTile.source?.stableKey, "the reopened layer is bound by its lyid")
		val opened = retainedStateOf(document, originalTile.id)
		val sourceId = before.sources.single().id
		val session = EditorSession(before, document.liveParams.values)
		val sessionAtlasPages = SessionAtlasPages(session, before.atlas, document.textures, document.artRasters)
		val follower = scope.launch { sessionAtlasPages.follow() }
		val host =
			AtlasRepackHost(
				session = session,
				artRasters = document.artRasters,
				sessionAtlasPages = sessionAtlasPages,
				premultipliedAlpha = document.textures.premultipliedAlpha,
				scope = scope,
				report = { report -> error("the reload must not refuse: ${report.refusals.joinToString { refusal -> "${refusal.tileName}: ${refusal.reason}" }}") },
				rememberOptions = { _, _ -> },
			)
		val request = ReloadArtworkRequest(listOf(ReloadEntry(sourceId, InMemoryArt(listOf(repainted, layerB)), contentHash = "v2")), options)
		assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, request, areaId = null), "the reload lands")
		val reloaded = session.model.value
		val replacement = reloaded.atlas.tiles.first { tile -> tile.replaces == originalTile.id }
		withTimeout(120_000) {
			while (sessionAtlasPages.binding.value.atlas !== reloaded.atlas) {
				yield()
			}
		}
		val effectiveTextures = sessionAtlasPages.binding.value.textures
		assertNotSame(document.textures, effectiveTextures, "the resolver published the reload's pages")
		follower.cancel()

		return ReloadedCmo3(document, exportedModelFor(document, session), effectiveTextures, originalTile.id, replacement.id, sourceId, opened)
	}

	/**
	 * Captures retained archive state of [document] for [assertRetainedAsOpened].
	 *
	 * @param Cmo3Document document       CMO3-origin document.
	 * @param AtlasTileId  originalTileId Imported tile id for layer A.
	 * @return RetainedState Captured state.
	 */
	private fun retainedStateOf(document: Cmo3Document, originalTileId: AtlasTileId): RetainedState =
		RetainedState(
			archive = document.cmo3.archive,
			originalTilePng = assertNotNull(document.artRasters.pngOf(originalTileId), "the imported tile has an embedded PNG").copyOf(),
			mainXml = mainXmlOf(Cmo3.write(document.cmo3)),
		)

	/**
	 * Asserts [fixture]'s document retains its original PNG, decoded pixels, main.xml, and archive instance.
	 *
	 * @param ReloadedCmo3 fixture Fixture containing the opened baseline.
	 * @param String       context Label for assertion messages.
	 */
	private fun assertRetainedAsOpened(fixture: ReloadedCmo3, context: String) {
		val document = fixture.document
		assertContentEquals(fixture.opened.originalTilePng, document.artRasters.pngOf(fixture.originalTileId), "$context: the imported tile's PNG is the imported bytes")
		assertContentEquals(layerA.raster.rgba, document.artRasters.decodeRaster(fixture.originalTileId)?.rgba, "$context: the imported tile decodes to the imported pixels")
		assertContentEquals(fixture.opened.mainXml, mainXmlOf(Cmo3.write(document.cmo3)), "$context: the retained graph re-emits the main.xml it opened with")
		assertSame(fixture.opened.archive, document.cmo3.archive, "$context: the retained archive is the instance the document opened with")
	}

	/**
	 * Extracts decompressed `main.xml` from a written `.cmo3`.
	 *
	 * @param ByteArray cmo3Bytes Serialized `.cmo3` bytes.
	 * @return ByteArray Decompressed `main.xml` bytes.
	 */
	private fun mainXmlOf(cmo3Bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML), "the file has a main_xml entry").content

	/**
	 * Replaces every guid with its first-appearance ordinal so repeated exports compare equal despite random guids.
	 *
	 * @param ByteArray mainXml Decompressed `main.xml` bytes.
	 * @return String Normalized XML text.
	 */
	private fun withGuidsNumbered(mainXml: ByteArray): String {
		val ordinalByUuid = HashMap<String, Int>()

		return uuidAttribute.replace(mainXml.decodeToString()) { match -> "uuid=\"#${ordinalByUuid.getOrPut(match.groupValues[1]) { ordinalByUuid.size }}\"" }
	}

	/** Two consecutive exports use separate working copies and leave the retained document unchanged. */
	@Test
	fun repeatedExportsLeaveTheOpenDocumentAsItOpened() =
		runBlocking {
			val fixture = reloadedCmo3(this)
			val document = fixture.document
			val first = prepareCmo3Export(document, fixture.edited, fixture.effectiveTextures, "isolation", nowMillis = 0L, obfuscateKey = 0)
			assertRetainedAsOpened(fixture, "after the first export")
			assertNotSame(document.cmo3, first.model, "the first export lowers onto a working copy")
			val firstMainXml = mainXmlOf(Cmo3.write(first.model))

			val second = prepareCmo3Export(document, fixture.edited, fixture.effectiveTextures, "isolation", nowMillis = 0L, obfuscateKey = 0)
			assertRetainedAsOpened(fixture, "after the second export")
			assertNotSame(document.cmo3, second.model, "the second export lowers onto a working copy")
			assertNotSame(first.model, second.model, "each export reads a working copy of its own")
			assertEquals(withGuidsNumbered(firstMainXml), withGuidsNumbered(mainXmlOf(Cmo3.write(second.model))), "the second export writes the graph the first did")
			assertEquals(first.report, second.report, "and owes the same report")

			// The export carries the reloaded art: layer A reads back out of the written file repainted.
			val reread = Cmo3.read(Cmo3.write(first.model))
			val rereadArt = assertNotNull(cmo3SourceArtOf(reread.root as CModelSource, fixture.sourceId) { resource -> reread.extractLayerPng(resource) }, "the written file's layers read back")
			val rereadLayerA = assertNotNull(rereadArt.layers.firstOrNull { layer -> layer.id.raw == layerA.id.raw }, "layer A is listed under its key")
			assertContentEquals(layerARepainted.raster.rgba, rereadLayerA.raster.rgba, "the export writes the repainted pixels")
		}

	/** An export that throws mid-reconcile leaves the retained document unchanged for subsequent exports. */
	@Test
	fun anExportThatFailsPartWayLeavesTheOpenDocumentAsItOpened() =
		runBlocking {
			val fixture = reloadedCmo3(this)
			val document = fixture.document

			// Succeed on the first read (layer rewrite) and throw on the second (drawable icon pass).
			var replacementReads = 0
			val failingRasters =
				SourceArtRasters { tileId ->
					if (tileId == fixture.replacementTileId) {
						replacementReads++

						if (replacementReads > 1) {
							throw IllegalStateException("the raster store failed mid-export")
						}
					}

					document.artRasters.decodeRaster(tileId)
				}
			val failing = Cmo3Document(document.path, document.cmo3, document.puppet, document.textures, failingRasters, document.liveParams, document.pageSet)
			assertFailsWith<IllegalStateException> {
				prepareCmo3Export(failing, fixture.edited, fixture.effectiveTextures, "isolation", nowMillis = 0L, obfuscateKey = 0)
			}
			assertEquals(2, replacementReads, "the export failed on its second read of the reloaded tile, after the first fed the layer rewrite")
			assertRetainedAsOpened(fixture, "after the failed export")

			// Subsequent export still diffs cleanly against the unmodified baseline.
			val after = prepareCmo3Export(document, fixture.edited, fixture.effectiveTextures, "isolation", nowMillis = 0L, obfuscateKey = 0)
			assertRetainedAsOpened(fixture, "after the export that followed the failure")
			val reread = Cmo3.read(Cmo3.write(after.model))
			val rereadArt = assertNotNull(cmo3SourceArtOf(reread.root as CModelSource, fixture.sourceId) { resource -> reread.extractLayerPng(resource) }, "the written file's layers read back")
			val rereadLayerA = assertNotNull(rereadArt.layers.firstOrNull { layer -> layer.id.raw == layerA.id.raw }, "layer A is listed under its key")
			assertContentEquals(layerARepainted.raster.rgba, rereadLayerA.raster.rgba, "the export after the failure writes the repainted pixels")
		}

	/** A reload changing only pixels (same bounds and placement) still propagates to the exported CMO3. */
	@Test
	fun aRepaintThatKeepsItsSizeAndPlaceReachesTheExport() =
		runBlocking {
			val fixture = reloadedCmo3(this, repainted = layerARepaintedInPlace)
			val original = fixture.document.puppet.atlas.tiles.first { tile -> tile.id == fixture.originalTileId }
			val replacement = fixture.edited.atlas.tiles.first { tile -> tile.id == fixture.replacementTileId }
			assertEquals(original.width to original.height, replacement.width to replacement.height, "the repaint kept its size")
			assertEquals(original.placement, replacement.placement, "and its place on the page")

			val prepared = prepareCmo3Export(fixture.document, fixture.edited, fixture.effectiveTextures, "isolation", nowMillis = 0L, obfuscateKey = 0)
			assertTrue(prepared.report.notices.isEmpty(), "the repaint is written, not owed: ${prepared.report.notices}")
			assertRetainedAsOpened(fixture, "after the export")

			val reread = Cmo3.read(Cmo3.write(prepared.model))
			val rereadArt = assertNotNull(cmo3SourceArtOf(reread.root as CModelSource, fixture.sourceId) { resource -> reread.extractLayerPng(resource) }, "the written file's layers read back")
			val rereadLayerA = assertNotNull(rereadArt.layers.firstOrNull { layer -> layer.id.raw == layerA.id.raw }, "layer A is listed under its key")
			assertContentEquals(layerARepaintedInPlace.raster.rgba, rereadLayerA.raster.rgba, "the export writes the repainted pixels")
		}
}