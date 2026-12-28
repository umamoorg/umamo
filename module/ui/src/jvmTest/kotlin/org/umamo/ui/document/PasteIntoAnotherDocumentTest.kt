package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.DocumentKey
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.deleteTile
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.diffPuppetModels
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.releaseDocument
import org.umamo.ui.transform.deleteSelectionKeepingRest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pasting art of one document into another, and what the other then saves, reloads, and exports.  Every document of
 * imported artwork calls its first file art-0, so the two have the same tile and file ids for different art.
 *
 * Each layer is of one color, which is what tells the art apart.
 */
class PasteIntoAnotherDocumentTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val options = SourceArtImportOptions(alphaThreshold = 1, birthMeshMargin = 2)
	private val firstTile = AtlasTileId("art-0/lyid:1")
	private val arm = layer("lyid:1", "Arm", 1)
	private val leg = layer("lyid:2", "Leg", 2, left = 40)
	private val head = layer("lyid:3", "Head", 3, left = 25)
	private val there = InMemoryArt(listOf(arm, leg, head))
	private val here = InMemoryArt(listOf(layer("lyid:1", "Hat", 7), layer("lyid:2", "Shoe", 8, left = 40)))

	private fun layer(key: String, name: String, value: Byte, left: Int = 10): InMemoryLayer = InMemoryLayer(key, name, 0, LayerBounds(left, 10, 8, 8), solidRaster(8, 8, value))

	private suspend fun documentOf(art: InMemoryArt, path: String): PuppetDocument =
		assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(buildArtDocument(art, FileKind.Psd, path.substringAfterLast('/'), path, options)).document)

	/** What Copy keeps of [document]'s drawables of these names. */
	private fun copyOf(document: PuppetDocument, vararg names: String): EditorClipboard = copyOf(document, document.puppet, *names)

	private fun copyOf(document: PuppetDocument, model: PuppetModel, vararg names: String): EditorClipboard {
		val targets = model.drawables.filter { drawable -> drawable.name in names }.map { drawable -> SelectionTarget.Drawable(drawable.id) }
		assertEquals(names.size, targets.size, "probe: every name is found")

		return EditorClipboard().apply { content = ClipboardContent.Objects(assertNotNull(model.objectCopyOf(targets)), DocumentKey(), document.artRasters) }
	}

	private fun inDocument(document: suspend () -> PuppetDocument, block: suspend OpenDocumentWindow.() -> Unit) =
		runBlocking { OpenDocumentWindow(document(), this, temporaryFolder.root).whileOpen(block) }

	private fun inDocument(block: suspend OpenDocumentWindow.() -> Unit) = inDocument({ documentOf(here, "/here/here.psd") }, block)

	/** This document as a file of its own, opened. */
	private suspend fun OpenDocumentWindow.reopenedUma(): PuppetDocument = save().let { file -> opened(file.readBytes(), file.name, file.path) }

	private suspend fun OpenDocumentWindow.reopenedCmo3(): PuppetDocument = opened(export(), "exported.cmo3", "/exported.cmo3")

	private fun drawable(model: PuppetModel, name: String): Drawable = model.drawables.single { candidate -> candidate.name == name }

	private fun OpenDocumentWindow.pastedTileOf(name: String): AtlasTileId = assertNotNull(drawable(session.model.value, name).atlasTileId)

	/** The color each drawable shows, by its name, from the tiles. */
	private fun colorsIn(document: PuppetDocument, model: PuppetModel = document.puppet): Map<String, Int?> =
		model.drawables.associate { drawable -> drawable.name to valueIn(document.artRasters, assertNotNull(drawable.atlasTileId, drawable.name)) }

	/** The color each drawable shows, by its name, from the page pixel in the middle of its art. */
	private fun colorsOnPages(model: PuppetModel, textures: PuppetTextures): Map<String, Int?> =
		model.drawables.associate { drawable ->
			val pageIndex = drawable.atlasTileId?.let { tileId -> model.atlas.tileById.getValue(tileId).placement?.pageIndex } ?: drawable.texturePage
			val page = textures.atlases[pageIndex]
			val uvs = assertNotNull(drawable.mesh).uvs
			val pixelX = (uvs.filterIndexed { component, _ -> component % 2 == 0 }.average() * page.width).toInt()
			val pixelY = (uvs.filterIndexed { component, _ -> component % 2 == 1 }.average() * page.height).toInt()

			drawable.name to page.rgba[(pixelY * page.width + pixelX) * 4].toInt()
		}

	@Test
	fun pastedArtIsSavedOverAFileThatHasItsOldId() =
		inDocument {
			// The file holds the document's own art-0/lyid:1 before the paste.
			save()
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm", "Head"))

			val model = session.model.value
			val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Head" to 3)
			val reopened = reopenedUma()
			assertEquals(expected, colorsIn(document, model))
			assertEquals(expected, colorsOnPages(model, pages.binding.value.textures))
			assertEquals(expected, colorsIn(reopened))
			assertEquals(expected, colorsOnPages(reopened.puppet, reopened.textures))
			assertTrue(diffPuppetModels(reopened.puppet, model).isEmpty, "the file has the model as it was: ${diffPuppetModels(reopened.puppet, model)}")
			assertEquals(model.sources, reopened.puppet.sources)
		}

	/** An art store that outlives its document has PNGs in place of the document's own rasters. */
	@Test
	fun artIsPastedAfterItsDocumentClosed() =
		inDocument {
			val clipboard = copyOf(documentOf(there, "/there/there.psd"), "Arm")
			val before = assertIs<ClipboardContent.Objects>(clipboard.content)
			clipboard.releaseDocument(before.document)
			assertTrue(assertIs<ClipboardContent.Objects>(clipboard.content).art !== before.art, "probe: the document let go of the art")

			paste(clipboard)

			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1), colorsIn(reopenedUma()))
		}

	@Test
	fun oneUndoTakesTheArtOutAgain() =
		inDocument {
			val before = session.model.value
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))
			val pastedTile = pastedTileOf("Arm")
			assertEquals(1, valueOf(pastedTile))

			session.undo()
			awaitPages()

			assertSame(before, session.model.value)
			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8), colorsOnPages(before, pages.binding.value.textures))
			assertNull(reopenedUma().puppet.atlas.tileById[pastedTile])

			session.redo()
			assertEquals(1, colorsIn(reopenedUma())["Arm"], "the pixels are still here for a redo")
		}

	/** Reload adds every new layer of a file, and to this document nearly the whole file is new. */
	@Test
	fun aReloadRefreshesThePastedArtAndAddsNoOtherLayer() =
		inDocument {
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))
			val file = session.model.value.sources.single { source -> source.path == "/there/there.psd" }
			val names = session.model.value.drawables.map { drawable -> drawable.name }
			val repainted = InMemoryArt(listOf(layer("lyid:1", "Arm", 9), leg, head))

			assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, ReloadArtworkRequest(listOf(ReloadEntry(file.id, repainted, contentHash = "0".repeat(64))), options), areaId = null))

			assertEquals(names, session.model.value.drawables.map { drawable -> drawable.name })
			val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 9)
			assertEquals(expected, colorsIn(document, session.model.value))
			assertEquals(expected, colorsIn(reopenedUma()))

			// The copy still has the old art, and pasting it again shows what the document has now.
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))
			assertEquals(listOf<Int?>(9, 9), session.model.value.drawables.filter { drawable -> drawable.name.startsWith("Arm") }.map { drawable -> valueOf(assertNotNull(drawable.atlasTileId)) })
		}

	/** The copied model with one drawable's art from no file, as art put together from several layers is. */
	private fun PuppetModel.withoutFileFor(name: String): PuppetModel {
		val tileId = drawable(this, name).atlasTileId

		return copy(atlas = atlas.copy(tiles = atlas.tiles.map { tile -> if (tile.id == tileId) tile.copy(source = null) else tile }))
	}

	private suspend fun OpenDocumentWindow.assertExportsWithPastedArt() {
		val source = documentOf(there, "/there/there.psd")
		paste(copyOf(source, source.puppet.withoutFileFor("Head"), "Arm", "Head"))
		val model = session.model.value
		val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Head" to 3)
		assertEquals(expected, colorsIn(document, model), "probe: the art landed")

		val reopened = reopenedCmo3()
		assertEquals(expected, colorsIn(reopened))
		assertEquals(expected, colorsOnPages(reopened.puppet, reopened.textures))

		for (name in expected.keys) {
			val positions = assertNotNull(drawable(model, name).mesh).positions
			val exported = assertNotNull(drawable(reopened.puppet, name).mesh).positions
			positions.forEachIndexed { index, value -> assertEquals(value, exported[index], 1e-3f, "$name component $index") }
			val pasted = artCoordinatesOf(model, name)
			artCoordinatesOf(reopened.puppet, name).forEachIndexed { index, value -> assertEquals(pasted[index], value, 1e-4f, "$name art component $index") }
		}

		assertEquals(listOf("Head", "here.psd", "there.psd"), reopened.puppet.sources.map { file -> file.name }.sorted())
	}

	private fun artCoordinatesOf(model: PuppetModel, name: String): FloatArray {
		val drawable = drawable(model, name)

		return applyAffine(assertNotNull(drawable.mesh).uvs, assertNotNull(model.atlas.storedToArtAffineForTile(assertNotNull(drawable.atlasTileId))))
	}

	@Test
	fun aNewDocumentExportsPastedArtToCmo3() = inDocument { assertExportsWithPastedArt() }

	@Test
	fun anOpenedCmo3ExportsPastedArt() =
		runBlocking {
			var bytes: ByteArray? = null
			OpenDocumentWindow(documentOf(here, "/here/here.psd"), this, temporaryFolder.root).whileOpen { bytes = export() }
			OpenDocumentWindow(opened(assertNotNull(bytes), "here.cmo3", "/here.cmo3"), this, temporaryFolder.root).whileOpen { assertExportsWithPastedArt() }
		}

	/**
	 * The file still lists the layer, and an export writes the pixels it has for a listed layer.  The document has no
	 * other word on them, so art pasted over that layer must not be taken for it.
	 */
	@Test
	fun repaintedArtOfALayerAnOpenedCmo3StillListsIsExportedRepainted() =
		runBlocking {
			var bytes: ByteArray? = null
			OpenDocumentWindow(documentOf(here, "/here/here.psd"), this, temporaryFolder.root).whileOpen { bytes = export() }
			val repainted = documentOf(InMemoryArt(listOf(layer("lyid:1", "Hat", 9))), "/here/here.psd")

			OpenDocumentWindow(opened(assertNotNull(bytes), "here.cmo3", "/here.cmo3"), this, temporaryFolder.root).whileOpen {
				val hat = drawable(session.model.value, "Hat")
				val target = SelectionTarget.Drawable(hat.id)
				val hatTile = assertNotNull(hat.atlasTileId)
				session.setSelection(Selection(setOf(target), target))
				session.deleteSelectionKeepingRest()
				session.deleteTile(hatTile)
				assertNull(session.model.value.atlas.tileById[hatTile], "probe: the art is gone")
				assertTrue(session.model.value.sources.single().layers.any { row -> row.key == "lyid:1" && row.contentHash == null }, "probe: its layer is listed without its pixels' hash")

				paste(copyOf(repainted, "Hat"))

				assertEquals(mapOf<String, Int?>("Shoe" to 8, "Hat" to 9), colorsIn(reopenedCmo3()))
			}
		}

	@Test
	fun pastedArtIsOnThePagesOfAMoc3() =
		inDocument {
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm", "Head"))
			awaitPages()

			val bundle = prepareMoc3Export(document, exportedModelFor(document, session), pages.binding.value.textures, "pasted.moc3")
			assertTrue(bundle.report.isEmpty, "${bundle.report.notices}")
			val byName = bundle.files.associate { file -> file.name to file.bytes }
			val reopened = assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(buildMoc3Document("pasted.moc3", "pasted.moc3", byName.getValue("pasted.moc3")) { name -> byName[name] }).document)

			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Head" to 3), colorsOnPages(reopened.puppet, reopened.textures))
		}

	/** Both documents imported one file, so the paste brings no art. */
	@Test
	fun artOfAFileBothDocumentsHaveIsSharedAndExported() =
		inDocument({ documentOf(there, "/there/there.psd") }) {
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))

			val model = session.model.value
			assertSame(document.puppet.atlas, model.atlas)
			assertSame(document.puppet.sources, model.sources)
			val copied = model.drawables.last()
			assertEquals(firstTile, copied.atlasTileId)
			assertEquals(1, colorsIn(reopenedCmo3())[copied.name])
			assertContentEquals(assertNotNull(drawable(model, "Arm").mesh).uvs, assertNotNull(copied.mesh).uvs)
		}
}