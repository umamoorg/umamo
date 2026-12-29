package org.umamo.ui.document

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.storage.OkioAppStorage
import org.umamo.testkit.skipTest
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.ClipboardFiles
import org.umamo.ui.model.clipboard.ClipboardSharing
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.releaseDocument
import org.umamo.ui.model.thumbnails.DrawableThumbnailer
import org.umamo.ui.transform.captureDrawableWorld
import org.umamo.ui.transform.copySelectedVertices
import java.io.File
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How long to keep prodding the collector before declaring a reference leaked. */
private const val GC_WAIT_MILLIS = 10_000L

/** The pause between collection prods, so the poll loop is not a busy spin. */
private const val GC_POLL_MILLIS = 50L

/**
 * A replaced document must become garbage: opening a new file drops the previous [Cmo3Document]
 * (its retained CMO3 graph with every embedded PNG, the runtime puppet, the decoded atlas pages)
 * and its [EditorSession] (the undo history) on the floor, and nothing static may keep any of it
 * reachable.  A single strongly-held reference here - a companion cache, a registry, a listener -
 * pins tens to hundreds of megabytes per document swap, so this test IS the leak detector for the
 * whole load-and-session layer.
 *
 * The shell's swap is mirrored without composition: the outgoing document gets the session, the
 * undo step, the selection, the atlas page resolver, and the no-viewport thumbnailer a real open
 * creates, then every strong reference is released while the incoming document stays held - exactly
 * what EditorApp's onOpen does.  Reads the corpus sample (`-Dcmo3.sample`, defaulted to the local
 * corpus by the build) and self-skips without it, so CI stays green on a fresh clone.
 */
class DocumentSwapRetentionTest {
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun aReplacedDocumentAndItsSessionBecomeUnreachable() {
		assertReplacedDocumentIsCollected(copied = {})
	}

	/** Everything the document has, on the clipboard: its art is kept, as PNGs of its own. */
	@Test
	fun copiedObjectsDoNotKeepAReplacedDocument() {
		val clipboard = EditorClipboard()
		assertReplacedDocumentIsCollected { (document, session) ->
			val model = session.model.value
			val targets =
				buildList {
					model.parts.forEach { part -> add(SelectionTarget.Part(part.id)) }
					model.drawables.forEach { drawable -> add(SelectionTarget.Drawable(drawable.id)) }
					model.deformers.forEach { deformer -> add(SelectionTarget.Deformer(deformer.id)) }
				}
			clipboard.content = ClipboardContent.Objects(assertNotNull(model.objectCopyOf(targets)), session.documentKey, document.artRasters)
			runBlocking { clipboard.releaseDocument(session.documentKey) }
		}

		val held = assertIs<ClipboardContent.Objects>(clipboard.content)
		assertTrue(held.objects.model.atlas.tiles.isNotEmpty(), "probe: the copy has art")

		for (tile in held.objects.model.atlas.tiles) {
			assertNotNull(held.art.decodeRaster(tile.id), "the art of tile '${tile.name}' outlives the document")
		}
	}

	/** The same with the clipboard shared: the write is done with the document when it ends. */
	@Test
	fun objectsWrittenForOtherEditorsDoNotKeepAReplacedDocument() {
		val storage = OkioAppStorage(FakeFileSystem(), "/config".toPath(), "/data".toPath(), "/cache".toPath())
		val clipboard = EditorClipboard(ClipboardSharing(ClipboardFiles(storage), CoroutineScope(Dispatchers.Default)))
		assertReplacedDocumentIsCollected { (document, session) ->
			val drawables = session.model.value.drawables.take(20).map { drawable -> SelectionTarget.Drawable(drawable.id) }

			runBlocking {
				clipboard.hold(ClipboardContent.Objects(assertNotNull(session.model.value.objectCopyOf(drawables)), session.documentKey, document.artRasters))
				assertNotNull(clipboard.sharing?.writing, "probe: the copy is being written").join()
				clipboard.releaseDocument(session.documentKey)
			}
		}

		assertEquals(1, storage.list(storage.cacheDirectory).count { path -> path.name.endsWith(".uma") }, "probe: the copy was written")
	}

	/** Every key of every shape, which shares its grids with the document's model. */
	@Test
	fun copiedKeysDoNotKeepAReplacedDocument() {
		val clipboard = EditorClipboard()
		assertReplacedDocumentIsCollected { (_, session) ->
			val model = session.model.value
			val parameterById = model.parameters.associateBy { parameter -> parameter.id }
			val keys =
				model.drawables.flatMap { drawable ->
					val track = KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawable.id))

					drawable.geometryGrid?.axes.orEmpty().flatMap { axis -> axis.keys.indices.map { keyIndex -> Triple(track, parameterById.getValue(axis.parameterId), keyIndex) } }
				}
			clipboard.content = ClipboardContent.Keys(assertNotNull(model.keyCopyOf(keys, session.shownPose, session.selection.value.targets)), session.documentKey)
			runBlocking { clipboard.releaseDocument(session.documentKey) }
		}

		assertTrue(assertIs<ClipboardContent.Keys>(clipboard.content).keys.count > 0, "probe: the copy has keys")
	}

	/** Every vertex of a mesh, whose faces are an array of the document's. */
	@Test
	fun copiedVerticesDoNotKeepAReplacedDocument() {
		val clipboard = EditorClipboard()
		assertReplacedDocumentIsCollected { (_, session) ->
			val drawable = session.model.value.drawables.first { drawable -> (drawable.mesh?.triangleCount ?: 0) > 2 && captureDrawableWorld(session.model.value, emptyMap(), drawable.id) != null }
			val owner = ElementOwner.Drawable(drawable.id)
			session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(drawable.id)))
			session.setMode(EditorMode.Edit)
			session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to List(drawable.mesh!!.vertexCount) { vertexIndex -> MeshElement.Vertex(vertexIndex) }.toSet<MeshElement>())))
			clipboard.content = ClipboardContent.Vertices(assertNotNull(session.copySelectedVertices()), session.documentKey)
			runBlocking { clipboard.releaseDocument(session.documentKey) }
		}

		assertTrue(assertIs<ClipboardContent.Vertices>(clipboard.content).vertices.triangles.isNotEmpty(), "probe: the copy has faces")
	}

	/**
	 * Opens the corpus file, runs [copied] over it, replaces it with another document, and asserts nothing of the
	 * first is left.
	 *
	 * @param Function copied What to do with the document and its session before they are replaced.
	 */
	private fun assertReplacedDocumentIsCollected(copied: (Pair<Cmo3Document, EditorSession>) -> Unit) {
		val file = sample ?: skipTest("cmo3.sample not present")
		val replacedReferences = openUseAndRelease(file, copied)
		// The incoming document is held strongly across the whole check, as the shell holds its
		// current document while the previous one is discarded.
		val currentDocument = loadCmo3Document(file)
		awaitCollection(replacedReferences)

		for ((label, reference) in replacedReferences) {
			assertNull(reference.get(), "$label is still strongly reachable after the document swap")
		}

		assertTrue(currentDocument.puppet.drawables.isNotEmpty(), "the replacement document stays live")
	}

	/**
	 * Opens the corpus file, exercises it the way an open document is exercised, and returns ONLY weak
	 * references to its pieces.  A separate method on purpose: the strong references live in this
	 * frame, which is popped on return, so the caller's GC poll observes true reachability rather than
	 * a stale stack slot.
	 *
	 * @param File     file   The corpus `.cmo3` to open.
	 * @param Function copied What to do with the document and its session once they have been used.
	 * @return List<Pair<String, WeakReference<Any>>> A labeled weak reference per document piece.
	 */
	private fun openUseAndRelease(file: File, copied: (Pair<Cmo3Document, EditorSession>) -> Unit): List<Pair<String, WeakReference<Any>>> {
		val document = loadCmo3Document(file)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val thumbnails = DrawableThumbnailer(document.puppet, document.textures)
		// The session's page resolver holds the baseline pages plus one derived page set - the largest
		// thing a repack leaves behind - so it has to go with the session it follows.
		val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
		val firstDrawable = document.puppet.drawables.first()
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(firstDrawable.id)))
		// One committed pose puts a real step on the undo history, so the history stack is part of
		// what must become unreachable.
		val firstParameter = document.puppet.parameters.first()
		session.commitPose(
			ParameterChange.SetValue(listOf(firstParameter.id)),
			mapOf(firstParameter.id to firstParameter.default + 1f),
		)
		copied(document to session)
		val references =
			mutableListOf(
				"Cmo3Document" to WeakReference<Any>(document),
				"Cmo3Model (retained graph)" to WeakReference<Any>(document.cmo3),
				"PuppetModel" to WeakReference<Any>(document.puppet),
				"PuppetTextures" to WeakReference<Any>(document.textures),
				"EditorSession" to WeakReference<Any>(session),
				"DrawableThumbnailer" to WeakReference<Any>(thumbnails),
				"SessionAtlasPages" to WeakReference<Any>(sessionAtlasPages),
			)
		// Every document builds its own raster store, so this one is always the document's to release.
		references.add("SourceArtRasters" to WeakReference<Any>(document.artRasters))

		return references
	}

	/**
	 * Loads [file] through the same byte-core path the shell uses and asserts it opens as a CMO3.
	 *
	 * @param File file The corpus `.cmo3` to load.
	 * @return Cmo3Document The loaded document.
	 */
	private fun loadCmo3Document(file: File): Cmo3Document {
		val load = loadDocument(file.readBytes(), file.name, file.path)

		return assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(load).document)
	}

	/**
	 * Prods the collector until every reference clears or the deadline passes.  Returning without all
	 * of them cleared is not itself a failure - the caller's assertions name the survivors.
	 *
	 * @param List<Pair<String, WeakReference<Any>>> references The references to wait on.
	 */
	private fun awaitCollection(references: List<Pair<String, WeakReference<Any>>>) {
		val deadlineNanos = System.nanoTime() + GC_WAIT_MILLIS * 1_000_000L

		while (System.nanoTime() < deadlineNanos) {
			System.gc()

			if (references.all { (_, reference) -> reference.get() == null }) {
				return
			}

			Thread.sleep(GC_POLL_MILLIS)
		}
	}
}