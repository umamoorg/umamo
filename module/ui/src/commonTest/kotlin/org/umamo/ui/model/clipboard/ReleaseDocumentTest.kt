package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.umamo.edit.DocumentKey
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Verifies what the clipboard retains when its source document closes. */
class ReleaseDocumentTest {
	private val document = DocumentKey()
	private val face = AtlasTileId("face")
	private val hair = AtlasTileId("hair")
	private val pixels = mapOf(face to byteArrayOf(1, 2, 3, 4), hair to byteArrayOf(5, 6, 7, 8))
	private val copies = mapOf<SelectionTarget, SelectionTarget>(SelectionTarget.Drawable(DrawableId("face")) to SelectionTarget.Drawable(DrawableId("face_001")))

	/** Creates an object copy containing one drawable per tile id in [tileIds]. */
	private fun copyOver(tileIds: List<AtlasTileId>): ObjectCopy {
		val drawables =
			tileIds.map { tileId ->
				Drawable(
					id = DrawableId(tileId.raw),
					name = tileId.raw,
					parentDeformerId = null,
					blendMode = BlendMode.Normal,
					maskedBy = emptyList(),
					mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f), floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f), intArrayOf(0, 1, 2)),
					geometryGrid = null,
					atlasTileId = tileId,
				)
			}
		val model =
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = emptyList(),
				drawables = drawables,
				rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
				rootPartId = null,
				atlas = PuppetAtlas(pages = emptyList(), tiles = tileIds.map { tileId -> AtlasTile(tileId, tileId.raw, 1, 1, placement = null) }),
			)

		return assertNotNull(model.objectCopyOf(drawables.map { drawable -> SelectionTarget.Drawable(drawable.id) }))
	}

	/** Mock document art source that counts decode calls. */
	private inner class DocumentArt {
		var reads = 0
		val rasters =
			SourceArtRasters { tileId ->
				reads++
				pixels[tileId]?.let { rgba -> DecodedImage(rgba, 1, 1) }
			}
	}

	private val EditorClipboard.objects: ClipboardContent.Objects get() = assertIs<ClipboardContent.Objects>(content)

	@Test
	fun theArtIsReadOnceAndAnswersWithoutTheDocument() =
		runTest {
			val art = DocumentArt()
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(copyOver(listOf(face, hair)), document, art.rasters, LastPaste(document, copies)) }
			val objects = clipboard.objects.objects

			clipboard.releaseDocument(document)
			art.reads = 0

			assertContentEquals(pixels[face], clipboard.objects.art.decodeRaster(face)?.rgba)
			assertContentEquals(pixels[hair], clipboard.objects.art.decodeRaster(hair)?.rgba)
			assertEquals(0, art.reads, "the document's art is no longer asked")
			assertSame(objects, clipboard.objects.objects)
			assertEquals(copies, clipboard.objects.lastPastedIn(document))
		}

	@Test
	fun anotherDocumentClosingChangesNothing() =
		runTest {
			val held = ClipboardContent.Objects(copyOver(listOf(face)), document, DocumentArt().rasters)
			val clipboard = EditorClipboard().apply { content = held }

			clipboard.releaseDocument(DocumentKey())

			assertSame(held, clipboard.content)
		}

	@Test
	fun aTileThatCannotBeReadCostsNoOtherItsArt() =
		runTest {
			val broken = SourceArtRasters { tileId -> if (tileId == face) error("the file is damaged") else DecodedImage(pixels.getValue(tileId), 1, 1) }
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(copyOver(listOf(face, hair)), document, broken) }

			clipboard.releaseDocument(document)

			assertNull(clipboard.objects.art.decodeRaster(face))
			assertContentEquals(pixels[hair], clipboard.objects.art.decodeRaster(hair)?.rgba)
		}

	/** Running out of memory is no [Exception], and thrown on it would end every job of the window's scope. */
	@Test
	fun artThatDoesNotFitInMemoryIsGivenUpWithTheDocument() =
		runTest {
			var reads = 0
			val tooLarge =
				SourceArtRasters {
					reads++

					throw Error("the memory is full")
				}
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(copyOver(listOf(face)), document, tooLarge) }

			clipboard.releaseDocument(document)

			assertEquals(1, reads, "probe: it was read")
			assertNull(clipboard.objects.art.decodeRaster(face))
			assertEquals(1, reads, "the document's art is no longer asked")
		}

	/** Updates made while releasing the document are preserved. */
	@Test
	fun whatHappensDuringTheReadingStays() =
		runBlocking {
			val reading = CompletableDeferred<Unit>()
			val proceed = CompletableDeferred<Unit>()
			val slow =
				SourceArtRasters { tileId ->
					reading.complete(Unit)
					runBlocking { proceed.await() }
					DecodedImage(pixels.getValue(tileId), 1, 1)
				}
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(copyOver(listOf(face)), document, slow) }
			val next = DocumentKey()
			val release = launch { clipboard.releaseDocument(document) }
			reading.await()

			// Record a paste performed in the next document.
			clipboard.update(clipboard.objects.objects) { current -> current.copy(lastPaste = LastPaste(next, copies)) }
			proceed.complete(Unit)
			release.join()

			assertEquals(copies, clipboard.objects.lastPastedIn(next))
			assertContentEquals(pixels[face], clipboard.objects.art.decodeRaster(face)?.rgba)
		}

	@Test
	fun aCopyMadeDuringTheReadingStays() =
		runBlocking {
			val reading = CompletableDeferred<Unit>()
			val proceed = CompletableDeferred<Unit>()
			val slow =
				SourceArtRasters { tileId ->
					reading.complete(Unit)
					runBlocking { proceed.await() }
					DecodedImage(pixels.getValue(tileId), 1, 1)
				}
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(copyOver(listOf(face)), document, slow) }
			val newer = ClipboardContent.Objects(copyOver(listOf(hair)), DocumentKey(), DocumentArt().rasters)
			val release = launch { clipboard.releaseDocument(document) }
			reading.await()
			clipboard.content = newer
			proceed.complete(Unit)
			release.join()

			assertSame(newer, clipboard.content)
		}

	/** Last-paste mappings apply only to the document in which they were created. */
	@Test
	fun theLastPasteCountsOnlyWhereItWasMade() {
		val held = ClipboardContent.Objects(copyOver(listOf(face)), document, DocumentArt().rasters, LastPaste(document, copies))

		assertEquals(copies, held.lastPastedIn(document))
		assertEquals(emptyMap(), held.lastPastedIn(DocumentKey()))
	}
}