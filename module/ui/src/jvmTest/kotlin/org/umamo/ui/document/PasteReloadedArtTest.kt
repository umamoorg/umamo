package org.umamo.ui.document

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.render.deriveAtlasTextures
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.transform.deleteSelectionKeepingRest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pasting art whose artwork file was reloaded in between, over a document built from in-memory art and reloaded the way
 * the shell does it: the paste shows the art the document has now, under the coordinates the reload itself would give.
 */
class PasteReloadedArtTest {
	private val sourceId = ArtSourceId("art-0")
	private val options = SourceArtImportOptions(alphaThreshold = 1, birthMeshMargin = 2)
	private val firstTile = AtlasTileId("art-0/lyid:1")
	private val reloadedTile = AtlasTileId("art-0/lyid:1~1")
	private val unchanged = InMemoryLayer("lyid:2", "B", 1, LayerBounds(40, 40, 8, 8), solidRaster(8, 8, 2))
	private val original = InMemoryArt(listOf(InMemoryLayer("lyid:1", "A", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 1)), unchanged))
	private val repainted = InMemoryArt(listOf(InMemoryLayer("lyid:1", "A", 0, LayerBounds(7, 5, 14, 12), solidRaster(14, 12, 9)), unchanged))

	/** An open document over [original], and what the shell would drive it with. */
	private inner class Window(val session: EditorSession, private val document: ArtDocument, private val scope: CoroutineScope) {
		val pages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
		private val clipboard = EditorClipboard()
		private val host =
			AtlasRepackHost(
				session = session,
				artRasters = document.artRasters,
				sessionAtlasPages = pages,
				premultipliedAlpha = document.textures.premultipliedAlpha,
				scope = scope,
				report = { report -> error("must not refuse: ${report.refusals.joinToString { refusal -> refusal.tileName }}") },
				rememberOptions = { _, _ -> },
			)

		fun copy(target: SelectionTarget) {
			clipboard.content = ClipboardContent.Objects(assertNotNull(session.model.value.objectCopyOf(listOf(target))), session.documentKey, document.artRasters.snapshot())
		}

		suspend fun paste() {
			val launchedBefore = scope.coroutineContext.job.children.toSet()
			pasteObjectsLauncher(host, clipboard)(assertIs<ClipboardContent.Objects>(clipboard.content), null) { true }
			(scope.coroutineContext.job.children.toSet() - launchedBefore).forEach { child -> child.join() }
		}

		suspend fun reload() {
			assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, ReloadArtworkRequest(listOf(ReloadEntry(sourceId, repainted, contentHash = "v2")), options), areaId = null))
		}

		/** Asserts the pages on screen are the ones the model denotes. */
		suspend fun assertPagesFollow() {
			val model = session.model.value

			withTimeout(60_000) {
				while (pages.binding.value.atlas !== model.atlas) {
					yield()
				}
			}

			val derived = assertNotNull(deriveAtlasTextures(model, document.artRasters, premultipliedAlpha = false))
			val published = pages.binding.value.textures.atlases
			assertEquals(derived.atlases.size, published.size)
			published.forEachIndexed { pageIndex, page -> assertTrue(page.rgba.contentEquals(derived.atlases[pageIndex].rgba), "page $pageIndex") }
		}
	}

	/**
	 * Runs [block] over an open document whose first drawable has a mesh of its own, since a reload gives an untouched
	 * quad a new mesh instead of carrying it.
	 */
	private fun withWindow(block: suspend Window.() -> Unit) =
		runBlocking {
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(buildArtDocument(original, FileKind.Psd, "a.psd", "/art/a.psd", options)).document)
			val meshed =
				document.puppet.copy(
					drawables =
						document.puppet.drawables.map { drawable ->
							if (drawable.atlasTileId == firstTile) drawable.copy(mesh = drawable.mesh?.let(::nudged)) else drawable
						},
				)
			val session = EditorSession(meshed, document.liveParams.values)
			val window = Window(session, document, this)
			val follower = launch { window.pages.follow() }

			try {
				window.block()
			} finally {
				follower.cancel()
			}
		}

	private fun nudged(mesh: DrawableMesh): DrawableMesh =
		DrawableMesh.withLocalEqualToCanvas(mesh.positions.copyOf().also { positions -> positions[0] += 1f }, mesh.uvs, mesh.indices)

	private fun PuppetModel.over(tileId: AtlasTileId): List<Drawable> = drawables.filter { drawable -> drawable.atlasTileId == tileId }

	private fun assertSameCoordinates(expected: Drawable, actual: Drawable) {
		val expectedUvs = assertNotNull(expected.mesh).uvs
		val actualUvs = assertNotNull(actual.mesh).uvs
		assertEquals(expectedUvs.size, actualUvs.size)
		expectedUvs.forEachIndexed { index, value -> assertEquals(value, actualUvs[index], 1e-5f, "component $index") }
	}

	@Test
	fun aPasteMatchesTheOriginalThatWentThroughTheReload() =
		withWindow {
			val target = SelectionTarget.Drawable(session.model.value.over(firstTile).single().id)
			copy(target)
			reload()
			val tilesAfterReload = session.model.value.atlas.tiles
			paste()

			val (reloadedOriginal, pasted) = session.model.value.over(reloadedTile)
			assertEquals(target.id, reloadedOriginal.id)
			assertSameCoordinates(reloadedOriginal, pasted)
			assertEquals(tilesAfterReload, session.model.value.atlas.tiles, "no tile was added or moved")
			assertPagesFollow()
		}

	/** With nothing drawn from it a reloaded tile is on no page, so the paste packs it. */
	@Test
	fun artDeletedThenReloadedThenPastedIsBackOnAPageRepainted() =
		withWindow {
			val before = session.model.value
			val deleted = before.over(firstTile).single()
			copy(SelectionTarget.Drawable(deleted.id))
			session.setSelection(Selection(setOf(SelectionTarget.Drawable(deleted.id)), SelectionTarget.Drawable(deleted.id)))
			session.deleteSelectionKeepingRest()
			reload()
			assertNull(session.model.value.atlas.tileById.getValue(reloadedTile).placement, "probe: a reload packs only what is drawn")
			val stepsBefore = session.historyView.value.steps.size
			val otherPlacement = session.model.value.atlas.tileById.getValue(AtlasTileId("art-0/lyid:2")).placement
			paste()

			val after = session.model.value
			assertEquals(deleted.id, after.over(reloadedTile).single().id, "it has its id back")
			assertNotNull(after.atlas.tileById.getValue(reloadedTile).placement)
			assertEquals(otherPlacement, after.atlas.tileById.getValue(AtlasTileId("art-0/lyid:2")).placement, "the art beside it did not move")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
			assertPagesFollow()
			assertTrue(pages.binding.value.textures.atlases.any { page -> page.rgba.any { byte -> byte == 9.toByte() } }, "the page shows the repainted art")

			// The original, put through the same reload, is the measure of what the paste should sample.
			session.undo()
			session.undo()
			session.undo()
			assertSame(before, session.model.value, "probe: the paste, the reload, and the delete are undone")
			reload()
			val reference = session.model.value
			assertSamePixels(reference, reference.over(reloadedTile).single().id, after, deleted.id)
		}

	@Test
	fun aReloadUndoneBeforeThePasteGivesTheFirstArt() =
		withWindow {
			val before = session.model.value
			reload()
			copy(SelectionTarget.Drawable(session.model.value.over(reloadedTile).single().id))
			session.undo()
			assertSame(before, session.model.value)
			paste()

			val (first, pasted) = session.model.value.over(firstTile)
			assertSameCoordinates(first, pasted)
			assertEquals(before.atlas, session.model.value.atlas)
			assertPagesFollow()
		}

	/** Asserts two drawables, each on a page of its own document, sample the same pixels of the same art. */
	private fun assertSamePixels(expectedModel: PuppetModel, expectedId: DrawableId, actualModel: PuppetModel, actualId: DrawableId) {
		val expected = expectedModel.artCoordinatesOf(expectedId)
		val actual = actualModel.artCoordinatesOf(actualId)
		assertEquals(expected.size, actual.size)
		expected.forEachIndexed { index, value -> assertEquals(value, actual[index], 1e-4f, "component $index") }
	}

	private fun PuppetModel.artCoordinatesOf(id: DrawableId): List<Float> {
		val drawable = drawables.single { candidate -> candidate.id == id }
		val storedToArt = assertNotNull(atlas.storedToArtAffineForTile(assertNotNull(drawable.atlasTileId)))

		return applyAffine(assertNotNull(drawable.mesh).uvs, storedToArt).toList()
	}
}