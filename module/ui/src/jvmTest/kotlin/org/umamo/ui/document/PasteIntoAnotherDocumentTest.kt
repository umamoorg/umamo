package org.umamo.ui.document

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.DocumentKey
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.commitAtlasRepack
import org.umamo.edit.atlas.deleteTile
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.objectPasteParameters
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.format.atlas.AtlasPackOptions
import org.umamo.interop.ExportNotice
import org.umamo.interop.art.ArtSourceDescriptor
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.placedFor
import org.umamo.interop.diffPuppetModels
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.ui.model.artwork.AddArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.runAddArtwork
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.releaseDocument
import org.umamo.ui.model.repack.runAtlasRepack
import org.umamo.ui.transform.deleteSelectionKeepingRest
import org.umamo.ui.viewport.uv.atlasPageIndexFor
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests pasting art across documents with colliding default source/tile ids (`art-0`) and verifying save, reload, and export.
 *
 * Each layer uses a distinct solid color byte to identify its artwork.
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

	/** Copies the named drawables from [document]. */
	private fun copyOf(document: PuppetDocument, vararg names: String): EditorClipboard = copyOf(document, document.puppet, *names)

	private fun copyOf(document: PuppetDocument, model: PuppetModel, vararg names: String): EditorClipboard {
		val targets = model.drawables.filter { drawable -> drawable.name in names }.map { drawable -> SelectionTarget.Drawable(drawable.id) }
		assertEquals(names.size, targets.size, "probe: every name is found")

		return EditorClipboard().apply { content = ClipboardContent.Objects(assertNotNull(model.objectCopyOf(targets)), DocumentKey(), document.artRasters) }
	}

	private fun inDocument(document: suspend () -> PuppetDocument, block: suspend OpenDocumentWindow.() -> Unit) =
		runBlocking { OpenDocumentWindow(document(), this, temporaryFolder.root).whileOpen(block) }

	private fun inDocument(block: suspend OpenDocumentWindow.() -> Unit) = inDocument({ documentOf(here, "/here/here.psd") }, block)

	/** Saves the document and reopens it as a `.uma`. */
	private suspend fun OpenDocumentWindow.reopenedUma(): PuppetDocument = save().let { file -> opened(file.readBytes(), file.name, file.path) }

	private suspend fun OpenDocumentWindow.reopenedCmo3(expected: (ExportNotice) -> Boolean = { false }): PuppetDocument = opened(export(expected), "exported.cmo3", "/exported.cmo3")

	private suspend fun OpenDocumentWindow.reopenedMoc3(): PuppetDocument {
		awaitPages()
		val bundle = prepareMoc3Export(document, exportedModelFor(document, session), pages.binding.value.textures, "pasted.moc3")
		assertTrue(bundle.report.isEmpty, "${bundle.report.notices}")
		val byName = bundle.files.associate { file -> file.name to file.bytes }

		return assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(buildMoc3Document("pasted.moc3", "pasted.moc3", byName.getValue("pasted.moc3")) { name -> byName[name] }).document)
	}

	private fun drawable(model: PuppetModel, name: String): Drawable = model.drawables.single { candidate -> candidate.name == name }

	private fun OpenDocumentWindow.pastedTileOf(name: String): AtlasTileId = assertNotNull(drawable(session.model.value, name).atlasTileId)

	/** Returns each drawable's solid color byte read from its tile raster. */
	private fun colorsIn(document: PuppetDocument, model: PuppetModel = document.puppet): Map<String, Int?> =
		model.drawables.associate { drawable -> drawable.name to valueIn(document.artRasters, assertNotNull(drawable.atlasTileId, drawable.name)) }

	/** Returns each drawable's color byte sampled at the midpoint of its atlas page UVs, or null if unbound. */
	private fun colorsOnPages(model: PuppetModel, textures: PuppetTextures): Map<String, Int?> =
		model.drawables.associate { drawable ->
			val page = atlasPageIndexFor(drawable, textures)?.let(textures.atlases::get) ?: return@associate drawable.name to null
			val uvs = assertNotNull(drawable.mesh).uvs
			val pixelX = (uvs.filterIndexed { component, _ -> component % 2 == 0 }.average() * page.width).toInt()
			val pixelY = (uvs.filterIndexed { component, _ -> component % 2 == 1 }.average() * page.height).toInt()

			drawable.name to page.rgba[(pixelY * page.width + pixelX) * 4].toInt()
		}

	@Test
	fun pastedArtIsSavedOverAFileThatHasItsOldId() =
		inDocument {
			// Seed the file on disk with the target document's own art-0/lyid:1 before pasting.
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

	/** Released documents replace their raster stores with standalone PNGs. */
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

	/** Reloading a source with pasted subset layers updates only the pasted layers without adding unrelated layers. */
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

	private fun OpenDocumentWindow.colorsOnScreen(): Map<String, Int?> = colorsOnPages(session.model.value, pages.binding.value.textures)

	private fun OpenDocumentWindow.deleteWithName(name: String) {
		val target = SelectionTarget.Drawable(drawable(session.model.value, name).id)
		session.setSelection(Selection(setOf(target), target))
		session.deleteSelectionKeepingRest()
	}

	private val smile = Parameter(ParameterId("Smile"), "Smile", 0f, 1f, 0f)

	/** Returns a copy of this model with the named drawable keyed on [smile]. */
	private fun PuppetModel.withSmileOn(name: String): PuppetModel =
		copy(
			parameters = parameters + smile,
			drawables =
				drawables.map { drawable ->
					if (drawable.name == name) {
						val components = assertNotNull(drawable.mesh).positions.size
						drawable.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(smile.id, floatArrayOf(0f, 1f))), listOf(0, 1).map { key -> KeyformCell(intArrayOf(key), MeshDeltaForm(FloatArray(components) { key * 3f })) }))
					} else {
						drawable
					}
				},
		)

	/** Remapping pasted parameters preserves existing atlas page bindings across save and export. */
	@Test
	fun aPasteKeyedAnewKeepsItsArtOnThePages() =
		inDocument {
			session.mutate(ParameterChange.Create(smile.id)) { model -> model.withSmileOn("Hat") }
			val before = session.model.value
			val source = documentOf(there, "/there/there.psd")
			paste(copyOf(source, source.puppet.withSmileOn("Arm"), "Arm", "Head"))
			awaitPages()
			val pagesBefore = pages.binding.value

			session.adjustLastOperation(objectPasteParameters(MatchingParameters.AddAsNew))
			awaitPages()

			assertSame(pagesBefore, pages.binding.value, "no page was made anew")
			val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Head" to 3)
			assertEquals(expected, colorsOnScreen())
			val parameterOf = { model: PuppetModel, name: String -> assertNotNull(drawable(model, name).geometryGrid).axes.single().parameterId }

			for (reopened in listOf(reopenedUma(), reopenedCmo3(), reopenedMoc3())) {
				val format = "${reopened::class.simpleName}"
				assertEquals(expected, colorsOnPages(reopened.puppet, reopened.textures), format)
				assertEquals(listOf("Smile", "Smile_001"), reopened.puppet.parameters.map { parameter -> parameter.id.raw }, format)
				assertEquals(ParameterId("Smile"), parameterOf(reopened.puppet, "Hat"), format)
				assertEquals(ParameterId("Smile_001"), parameterOf(reopened.puppet, "Arm"), format)
			}

			session.undo()
			assertSame(before, session.model.value)
		}

	/** Pasting identical art a second time reuses existing atlas pages. */
	@Test
	fun aSecondPasteShowsItsArt() =
		inDocument {
			val clipboard = copyOf(documentOf(there, "/there/there.psd"), "Arm", "Head")
			paste(clipboard)
			awaitPages()
			val pagesBefore = pages.binding.value
			paste(clipboard)
			awaitPages()

			assertSame(pagesBefore, pages.binding.value, "probe: no page was made anew")
			val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Head" to 3, "Arm.001" to 1, "Head.001" to 3)
			assertEquals(expected, colorsOnScreen())
			assertEquals(expected, reopenedUma().let { reopened -> colorsOnPages(reopened.puppet, reopened.textures) })
			assertEquals(expected, reopenedCmo3().let { reopened -> colorsOnPages(reopened.puppet, reopened.textures) })
			assertEquals(expected, reopenedMoc3().let { reopened -> colorsOnPages(reopened.puppet, reopened.textures) })
		}

	@Test
	fun aSecondPasteIntoAnOpenedCmo3IsExported() =
		runBlocking {
			var opened: PuppetDocument? = null
			OpenDocumentWindow(documentOf(here, "/here/here.psd"), this, temporaryFolder.root).whileOpen { opened = reopenedCmo3() }

			OpenDocumentWindow(assertNotNull(opened), this, temporaryFolder.root).whileOpen {
				val clipboard = copyOf(documentOf(there, "/there/there.psd"), "Arm")
				paste(clipboard)
				paste(clipboard)

				val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Arm.001" to 1)
				assertEquals(expected, reopenedCmo3().let { reopened -> colorsOnPages(reopened.puppet, reopened.textures) })
				assertEquals(expected, reopenedUma().let { reopened -> colorsOnPages(reopened.puppet, reopened.textures) })
			}
		}

	/** Builds a CMO3 whose art was never packed, so each drawable's texture coordinates address its own layer. */
	private suspend fun neverPacked(): PuppetDocument =
		coroutineScope {
			var opened: PuppetDocument? = null
			OpenDocumentWindow(documentOf(here, "/here/here.psd"), this, temporaryFolder.root).whileOpen {
				session.commitAtlasRepack(
					emptyList(),
					session.model.value.atlas.tiles
						.associate { tile -> tile.id to null },
				)
				opened = reopenedCmo3()
			}
			val document = assertNotNull(opened)
			assertFalse(document.puppet.atlas.storedUvsAddressPages, "probe: its coordinates address the art")
			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8), colorsOnPages(document.puppet, document.textures), "probe: and it is shown from there")

			document
		}

	/** The art that arrives is packed, and packs what is there already with it. */
	@Test
	fun artPastedIntoADocumentThatWasNeverPackedIsShownWithTheRest() =
		inDocument({ neverPacked() }) {
			val before = session.model.value
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))
			awaitPages()

			val expected = mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1)
			assertTrue(session.model.value.atlas.tiles.all { tile -> tile.placement != null }, "probe: all of it is packed")
			assertEquals(expected, colorsOnScreen())

			// The export says which drawables of the file have new texture coordinates, as it does after any repack.
			for (reopened in listOf(reopenedUma(), reopenedCmo3 { notice -> notice is ExportNotice.WeldDivergence && notice.drawableNames.toSet() == setOf("Hat", "Shoe") }, reopenedMoc3())) {
				assertEquals(expected, colorsOnPages(reopened.puppet, reopened.textures), "${reopened::class.simpleName}")
			}

			session.undo()
			awaitPages()
			assertSame(before, session.model.value)
			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8), colorsOnScreen())
		}

	/** Importing artwork packs it beside the art there, as a paste does. */
	@Test
	fun artworkImportedIntoADocumentThatWasNeverPackedIsShownWithTheRest() =
		inDocument({ neverPacked() }) {
			assertTrue(runAddArtwork(host, AddArtworkRequest(there, ArtSourceDescriptor("there.psd", "/there/there.psd", "psd"), options), areaId = null))
			awaitPages()

			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Leg" to 2, "Head" to 3), colorsOnScreen())
		}

	/** Art a puppet has already is not packed again, and a paste adjusted afterwards leaves the rest alone. */
	@Test
	fun aPasteOfArtANeverPackedDocumentHasPacksNothing() =
		inDocument({ neverPacked() }) {
			session.mutate(ParameterChange.Create(smile.id)) { model -> model.withSmileOn("Hat") }
			val atlasBefore = session.model.value.atlas
			val hat = drawable(session.model.value, "Hat")
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(assertNotNull(session.model.value.objectCopyOf(listOf(SelectionTarget.Drawable(hat.id)))), DocumentKey(), rasters) }

			paste(clipboard)
			session.adjustLastOperation(objectPasteParameters(MatchingParameters.AddAsNew))
			awaitPages()

			assertEquals(listOf("Smile", "Smile_001"), session.model.value.parameters.map { parameter -> parameter.id.raw }, "probe: the paste was adjusted")
			assertSame(atlasBefore, session.model.value.atlas)
			assertContentEquals(assertNotNull(hat.mesh).uvs, assertNotNull(drawable(session.model.value, "Hat").mesh).uvs)
			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8), colorsOnScreen().filterKeys { name -> name in setOf("Hat", "Shoe") })
		}

	@Test
	fun artOfAFileBothDocumentsHaveIsShown() =
		inDocument({ documentOf(there, "/there/there.psd") }) {
			paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))

			assertEquals(mapOf<String, Int?>("Arm" to 1, "Leg" to 2, "Head" to 3, "Arm.001" to 1), colorsOnScreen())
		}

	/** Verifies art remains visible when reopening a file saved after deleting its drawable. */
	@Test
	fun artNoDrawableOfTheDocumentShowsIsShownAgain() =
		runBlocking {
			var files: List<PuppetDocument> = emptyList()

			OpenDocumentWindow(documentOf(there, "/there/there.psd"), this, temporaryFolder.root).whileOpen {
				deleteWithName("Arm")
				files = listOf(reopenedUma(), reopenedCmo3())
			}

			// Re-saving an opened CMO3 retains its stored pages; other documents derive pages on open.
			OpenDocumentWindow(files.last(), this, temporaryFolder.root).whileOpen { files += reopenedUma() }
			assertEquals(listOf(false, true), files.filterIsInstance<UmaDocument>().map { file -> file.storedPages != null }, "probe: one of each")

			for (file in files) {
				OpenDocumentWindow(file, this, temporaryFolder.root).whileOpen {
					paste(copyOf(documentOf(there, "/there/there.psd"), "Arm"))

					assertSame(file.puppet.atlas, session.model.value.atlas, "probe: the art is still there")
					assertEquals(1, colorsOnScreen()["Arm"], "${file::class.simpleName}")
				}
			}
		}

	/** Verifies art pasted back after a repack while deleted is visible. */
	@Test
	fun artPastedBackAfterARepackIsShown() =
		inDocument({ documentOf(there, "/there/there.psd") }) {
			val arm = SelectionTarget.Drawable(drawable(session.model.value, "Arm").id)
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(assertNotNull(session.model.value.objectCopyOf(listOf(arm))), session.documentKey, rasters) }
			deleteWithName("Arm")
			val atlasBefore = session.model.value.atlas
			runAtlasRepack(host, AtlasPackOptions(gutter = 9), areaId = null)
			awaitPages()
			assertNotSame(atlasBefore, session.model.value.atlas, "probe: the atlas was packed again")

			paste(clipboard)

			assertEquals(mapOf<String, Int?>("Arm" to 1, "Leg" to 2, "Head" to 3), colorsOnScreen())
		}

	private fun positionsOf(model: PuppetModel, name: String): FloatArray = assertNotNull(drawable(model, name).mesh).positions

	/** Reloading preserves the pasted canvas offset. */
	@Test
	fun aReloadLeavesPastedArtWhereItWasPasted() =
		runBlocking {
			val path = "/there/there.psd"
			val wide = InMemoryArt(here.layers, widthPx = 164, heightPx = 104)
			val reloads = listOf("in place" to layer("lyid:1", "Arm", 9), "moved" to layer("lyid:1", "Arm", 9, left = 13))

			for ((case, reloaded) in reloads) {
				val request = { model: PuppetModel ->
					val file = model.sources.single { source -> source.path == path }
					ReloadArtworkRequest(listOf(ReloadEntry(file.id, InMemoryArt(listOf(reloaded, leg, head)).placedFor(file), contentHash = "0".repeat(64))), options)
				}
				var original: PuppetModel? = null

				OpenDocumentWindow(documentOf(there, path), this, temporaryFolder.root).whileOpen {
					assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, request(session.model.value), areaId = null))
					original = session.model.value
				}

				OpenDocumentWindow(documentOf(wide, "/here/here.psd"), this, temporaryFolder.root).whileOpen {
					paste(copyOf(documentOf(there, path), "Arm"))
					assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, request(session.model.value), areaId = null))

					val model = session.model.value
					val inItsOwn = assertNotNull(original)
					val expected = positionsOf(inItsOwn, "Arm")
					// Offset between centers of the 164x104 and 64x64 canvases.
					assertContentEquals(FloatArray(expected.size) { component -> expected[component] + if (component % 2 == 0) 50f else 20f }, positionsOf(model, "Arm"), case)
					assertContentEquals(artCoordinatesOf(inItsOwn, "Arm"), artCoordinatesOf(model, "Arm"), case)
					assertEquals(9, valueOf(pastedTileOf("Arm")), case)
					val row = model.sources.single { source -> source.path == path }.layers.single { layer -> layer.key == "lyid:1" }
					assertEquals(reloaded.bounds.left + 50 to reloaded.bounds.top + 20, row.left to row.top, case)
				}
			}
		}

	@Test
	fun aNewDocumentTakesTheCanvasAndSavesAndExportsIt() =
		inDocument({ newBlankDocument() }) {
			val empty = session.model.value
			val source = documentOf(there, "/there/there.psd")
			assertTrue(empty.canvasWidth != source.puppet.canvasWidth, "probe: the canvases differ")
			paste(copyOf(source, "Arm", "Head"))

			val model = session.model.value
			val expected = mapOf<String, Int?>("Arm" to 1, "Head" to 3)
			val canvasOf = { puppet: PuppetModel -> listOf(puppet.canvasWidth, puppet.canvasHeight, puppet.worldOriginX, puppet.worldOriginZ) }

			for (reopened in listOf(reopenedUma(), reopenedCmo3())) {
				assertEquals(canvasOf(source.puppet), canvasOf(reopened.puppet))
				assertEquals(expected, colorsIn(reopened))
				assertEquals(expected, colorsOnPages(reopened.puppet, reopened.textures))
				expected.keys.forEach { name -> assertContentEquals(positionsOf(source.puppet, name), positionsOf(reopened.puppet, name), name) }
			}

			session.undo()
			assertSame(empty, session.model.value, "one undo gives the canvas back as well")
			session.redo()
			assertSame(model, session.model.value)
		}

	/** Detaches source provenance from the named drawable's tile to simulate composite art. */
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

	/** Repainted art pasted for a layer still listed without a hash in an opened CMO3 exports the pasted pixels. */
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
			val reopened = reopenedMoc3()

			assertEquals(mapOf<String, Int?>("Hat" to 7, "Shoe" to 8, "Arm" to 1, "Head" to 3), colorsOnPages(reopened.puppet, reopened.textures))
		}

	/** When both documents reference the same source file, pasting shares the existing tile without duplicating art. */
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