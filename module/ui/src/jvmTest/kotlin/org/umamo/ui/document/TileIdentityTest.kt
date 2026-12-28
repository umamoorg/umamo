package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.deleteTile
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.uma.UmaModel
import org.umamo.interop.art.ArtSourceDescriptor
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.render.deriveAtlasTextures
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.lineageRoot
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.artwork.AddArtworkRequest
import org.umamo.ui.model.artwork.RelinkArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.adjustReloadArtwork
import org.umamo.ui.model.artwork.runAddArtwork
import org.umamo.ui.model.artwork.runRelinkArtwork
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.transform.deleteSelectionKeepingRest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tile id stands for one set of pixels for as long as the document is open, whatever is undone, deleted, or dropped in
 * between: a save keeps the art its file holds under an id, so an id that came to mean other art would reopen as the old.
 */
class TileIdentityTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val sourceId = ArtSourceId("art-0")
	private val options = SourceArtImportOptions(alphaThreshold = 1, birthMeshMargin = 2)
	private val firstTile = AtlasTileId("art-0/lyid:1")
	private val unchanged = layer("lyid:2", "B", 2, left = 40)
	private val original = art(layer("lyid:1", "A", 1), unchanged)

	private fun layer(key: String, name: String, value: Byte, size: Int = 8, left: Int = 10): InMemoryLayer =
		InMemoryLayer(key, name, 0, LayerBounds(left, 10, size, size), solidRaster(size, size, value))

	private fun art(vararg layers: InMemoryLayer): InMemoryArt = InMemoryArt(layers.toList())

	/** The artwork file with its first layer repainted. */
	private fun repainted(value: Byte, size: Int = 8): InMemoryArt = art(layer("lyid:1", "A", value, size), unchanged)

	/** An open document, and what the shell would drive it with. */
	private inner class Window(val document: PuppetDocument, val scope: CoroutineScope) {
		val session = EditorSession(document.puppet, document.liveParams.values)
		val rasters: SourceArtRasters = assertNotNull(document.artRasters)
		val pages = SessionAtlasPages(session, document.puppet.atlas, document.textures, rasters)
		val host =
			AtlasRepackHost(
				session = session,
				artRasters = rasters,
				sessionAtlasPages = pages,
				premultipliedAlpha = document.textures.premultipliedAlpha,
				scope = scope,
				report = { report -> error("must not refuse: ${report.refusals.joinToString { refusal -> refusal.tileName }}") },
				rememberOptions = { _, _ -> },
			)
		private var base: UmaModel = (document as? UmaDocument)?.uma ?: UmaModel.create(umamoWriterInfo())

		/** The one color of a tile's art. */
		fun valueOf(tileId: AtlasTileId): Int? = valueIn(rasters, tileId)

		fun reloadRequest(art: InMemoryArt, source: ArtSourceId = sourceId): ReloadArtworkRequest =
			ReloadArtworkRequest(listOf(ReloadEntry(source, art, contentHash = "0".repeat(64))), options)

		suspend fun reload(art: InMemoryArt, source: ArtSourceId = sourceId) {
			assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, reloadRequest(art, source), areaId = null))
		}

		suspend fun relink(tileId: AtlasTileId, layerKey: String, file: InMemoryArt, source: ArtSourceId = sourceId) {
			assertTrue(runRelinkArtwork(host, RelinkArtworkRequest(tileId, SourceLayerRef(source, layerKey, true), file, options), areaId = null))
		}

		suspend fun add(name: String, value: Byte): Boolean =
			runAddArtwork(host, AddArtworkRequest(art(layer("lyid:1", name, value)), ArtSourceDescriptor("$name.psd", "/art/$name.psd", "psd"), options), areaId = null)

		fun deleteFirstArt() {
			val drawable = SelectionTarget.Drawable(session.model.value.drawables.single { candidate -> candidate.atlasTileId == firstTile }.id)
			session.setSelection(Selection(setOf(drawable), drawable))
			session.deleteSelectionKeepingRest()
			session.deleteTile(firstTile)
			assertNull(session.model.value.atlas.tileById[firstTile], "probe: the art is gone")
		}

		/** Waits for the pages on screen to be the ones of the model. */
		suspend fun awaitPages() {
			withTimeout(60_000) {
				while (pages.binding.value.atlas !== session.model.value.atlas) {
					yield()
				}
			}
		}

		suspend fun save(): File {
			awaitPages()
			val target = File(temporaryFolder.root, "saved.uma")
			val outcome = writeUmaDocument(document, base, session.model.value, pages.binding.value, JsonObject(emptyMap()), PlatformFile(target))
			base = assertIs<UmaWriteOutcome.Written>(outcome, "the save succeeds: ${(outcome as? UmaWriteOutcome.Failed)?.reason}").uma

			return target
		}

		/** Saves, and asserts the screen and the reopened file both show the art the session's tiles hold. */
		suspend fun assertSaveShowsTheSameArt(expectedValue: Int) {
			val model = session.model.value
			val reopened = open(save())
			val reopenedRasters = assertNotNull(reopened.artRasters)
			assertTrue(model.drawables.any { drawable -> valueOf(assertNotNull(drawable.atlasTileId)) == expectedValue }, "probe: the newest art is drawn")
			assertEquals(model.atlas.tiles.map { tile -> tile.id }, reopened.puppet.atlas.tiles.map { tile -> tile.id })

			for (tile in model.atlas.tiles) {
				assertEquals(valueOf(tile.id), valueIn(reopenedRasters, tile.id), tile.id.raw)
			}

			val derived = assertNotNull(deriveAtlasTextures(model, rasters, premultipliedAlpha = false)).atlases
			derived.forEachIndexed { pageIndex, page ->
				assertContentEquals(page.rgba, pages.binding.value.textures.atlases[pageIndex].rgba, "page $pageIndex on screen")
				assertContentEquals(page.rgba, reopened.textures.atlases[pageIndex].rgba, "page $pageIndex reopened")
			}
		}
	}

	private fun valueIn(rasters: SourceArtRasters, tileId: AtlasTileId): Int? = rasters.decodeRaster(tileId)?.let { image: DecodedImage -> image.rgba[0].toInt() }

	private suspend fun open(file: File): PuppetDocument = opened(file.readBytes(), file.name, file.path)

	private suspend fun opened(bytes: ByteArray, name: String, path: String): PuppetDocument = assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(loadDocument(bytes, name, path)).document)

	private suspend fun documentOf(art: InMemoryArt): PuppetDocument =
		assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(buildArtDocument(art, FileKind.Psd, "a.psd", "/art/a.psd", options)).document)

	private suspend fun CoroutineScope.withWindow(document: PuppetDocument, block: suspend Window.() -> Unit) {
		val window = Window(document, this)
		val follower = launch { window.pages.follow() }

		try {
			window.block()
		} finally {
			follower.cancel()
		}
	}

	private fun withNewDocument(block: suspend Window.() -> Unit) = runBlocking { withWindow(documentOf(original), block) }

	@Test
	fun aReloadAfterAnUndoneOneIsSavedWithItsOwnArt() =
		withNewDocument {
			reload(repainted(5))
			save()
			session.undo()
			reload(repainted(9))
			assertSaveShowsTheSameArt(expectedValue = 9)
		}

	/** The size is in the file's index, which the writer checks against the art it keeps. */
	@Test
	fun aReloadOfAnotherSizeAfterAnUndoneOneCanBeSaved() =
		withNewDocument {
			reload(repainted(5, size = 12))
			save()
			session.undo()
			reload(repainted(9, size = 20))
			assertSaveShowsTheSameArt(expectedValue = 9)
		}

	@Test
	fun theSameArtReloadedAfterAnUndoKeepsItsId() =
		withNewDocument {
			reload(repainted(5))
			val ids = session.model.value.atlas.tiles.map { tile -> tile.id }
			session.undo()
			reload(repainted(5))
			assertEquals(ids, session.model.value.atlas.tiles.map { tile -> tile.id })
		}

	@Test
	fun aRelinkAfterAnUndoneOneIsSavedWithItsOwnArt() =
		withNewDocument {
			val file = art(layer("lyid:1", "A", 1), unchanged, layer("lyid:7", "wrong", 5), layer("lyid:8", "right", 9))
			relink(firstTile, "lyid:7", file)
			save()
			session.undo()
			relink(firstTile, "lyid:8", file)
			assertSaveShowsTheSameArt(expectedValue = 9)
		}

	@Test
	fun artworkAddedAfterAnUndoneAddIsSavedWithItsOwnArt() =
		withNewDocument {
			assertTrue(add("first", 5))
			save()
			session.undo()
			assertTrue(add("second", 9))
			assertSaveShowsTheSameArt(expectedValue = 9)
		}

	@Test
	fun deletedArtAReloadBringsBackIsSavedRepainted() =
		withNewDocument {
			save()
			deleteFirstArt()
			reload(repainted(9))
			assertSaveShowsTheSameArt(expectedValue = 9)
		}

	/** With one tile, the reload packs it where it was, so only its id tells the atlas from the opened one. */
	@Test
	fun deletedArtAReloadBringsBackIsShownRepaintedInAnOpenedFile() =
		runBlocking {
			var file: File? = null
			withWindow(documentOf(art(layer("lyid:1", "A", 1)))) { file = save() }
			withWindow(open(assertNotNull(file))) {
				deleteFirstArt()
				reload(art(layer("lyid:1", "A", 9)))
				assertSaveShowsTheSameArt(expectedValue = 9)
			}
		}

	@Test
	fun anAddDroppedForARedoLeavesTheRedoneArtAlone() =
		withNewDocument {
			assertTrue(add("first", 5))
			val added = session.model.value.atlas.tiles.last().id
			session.undo()
			var landed: Boolean? = null
			val second = scope.launch(start = CoroutineStart.UNDISPATCHED) { landed = add("second", 9) }
			session.redo()
			second.join()

			assertEquals(false, landed, "probe: the document changed while the second was being added")
			assertEquals(5, valueOf(added))
			assertNull(valueOf(AtlasTileId("${added.raw}~1")), "the dropped add handed over no pixels")
			assertEquals(listOf(1, 2, 5), session.model.value.atlas.tiles.mapNotNull { tile -> valueOf(tile.id) }.sorted())
		}

	@Test
	fun anAdjustmentDroppedForAnUndoHandsOverNoPixels() =
		withNewDocument {
			reload(repainted(5))
			val record = assertNotNull(session.adjustableOperation.value)
			val adjustment = scope.launch(start = CoroutineStart.UNDISPATCHED) { adjustReloadArtwork(host, record, reloadRequest(repainted(9))) }
			session.undo()
			adjustment.join()

			assertEquals(5, valueOf(AtlasTileId("art-0/lyid:1~1")))
			assertNull(valueOf(AtlasTileId("art-0/lyid:1~2")), "the id the adjustment planned is still free")
		}

	/** The export of an opened CMO3 places a tile's art by its lineage. */
	@Test
	fun aLayerThatComesBackAfterARelinkIsExportedWithItsOwnArt() =
		runBlocking {
			var bytes: ByteArray? = null
			withWindow(documentOf(original)) {
				awaitPages()
				bytes = export()
			}
			withWindow(opened(assertNotNull(bytes), "a.cmo3", "/a.cmo3")) {
				assertTrue(add("second", 5))
				val source = session.model.value.sources.last().id
				val file = art(layer("lyid:1", "second", 5), layer("lyid:7", "other", 7, left = 25))
				relink(session.model.value.atlas.tiles.last().id, "lyid:7", file, source)
				reload(file, source)
				awaitPages()

				val model = session.model.value
				assertEquals(model.atlas.tiles.size, model.atlas.tiles.distinctBy { tile -> tile.id.lineageRoot }.size, "no two tiles share a lineage")
				val reopened = opened(export(), "b.cmo3", "/b.cmo3")
				val expected = model.drawables.associate { drawable -> drawable.id to valueOf(assertNotNull(drawable.atlasTileId)) }
				val actual = reopened.puppet.drawables.associate { drawable -> drawable.id to valueIn(assertNotNull(reopened.artRasters), assertNotNull(drawable.atlasTileId)) }
				assertEquals(setOf(1, 2, 5, 7), expected.values.toSet(), "probe: every drawable has art of its own")
				assertEquals(expected, actual)
			}
		}

	private fun Window.export(): ByteArray {
		val prepared = prepareCmo3Export(document, exportedModelFor(document, session), pages.binding.value.textures, "tiles", nowMillis = 0L, obfuscateKey = 0)
		assertFalse(prepared.report.notices.any(), "${prepared.report.notices}")

		return Cmo3.write(prepared.model)
	}
}