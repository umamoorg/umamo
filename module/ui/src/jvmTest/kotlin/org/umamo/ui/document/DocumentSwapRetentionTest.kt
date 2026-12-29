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

/** Maximum time spent triggering GC before reporting a retained reference. */
private const val GC_WAIT_MILLIS = 10_000L

/** Delay between GC polls. */
private const val GC_POLL_MILLIS = 50L

/**
 * Verifies that replacing a [Cmo3Document] releases the outgoing document, session, and caches for garbage collection.
 *
 * Reads `-Dcmo3.sample` and skips when the corpus sample is absent.
 */
class DocumentSwapRetentionTest {
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun aReplacedDocumentAndItsSessionBecomeUnreachable() {
		assertReplacedDocumentIsCollected(copied = {})
	}

	/** Copied objects retain their own PNGs without pinning the source document. */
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

	/** Shared-clipboard object writes do not pin the source document. */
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

	/** Copied keyform grids do not pin the source document. */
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

	/** Copied mesh vertices do not pin the source document. */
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
	 * Opens the corpus sample, invokes [copied], replaces it with a fresh load, and asserts the outgoing references are collected.
	 *
	 * @param Function copied Setup run against the outgoing document and session.
	 */
	private fun assertReplacedDocumentIsCollected(copied: (Pair<Cmo3Document, EditorSession>) -> Unit) {
		val file = sample ?: skipTest("cmo3.sample not present")
		val replacedReferences = openUseAndRelease(file, copied)
		// Keep the replacement document strongly reachable while checking collection.
		val currentDocument = loadCmo3Document(file)
		awaitCollection(replacedReferences)

		for ((label, reference) in replacedReferences) {
			assertNull(reference.get(), "$label is still strongly reachable after the document swap")
		}

		assertTrue(currentDocument.puppet.drawables.isNotEmpty(), "the replacement document stays live")
	}

	/**
	 * Opens [file] in a separate stack frame so strong locals are popped before [awaitCollection] polls.
	 *
	 * @param File     file   Corpus `.cmo3` to open.
	 * @param Function copied Setup run before releasing the document.
	 * @return List<Pair<String, WeakReference<Any>>> Labeled weak references to document objects.
	 */
	private fun openUseAndRelease(file: File, copied: (Pair<Cmo3Document, EditorSession>) -> Unit): List<Pair<String, WeakReference<Any>>> {
		val document = loadCmo3Document(file)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val thumbnails = DrawableThumbnailer(document.puppet, document.textures)
		val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
		val firstDrawable = document.puppet.drawables.first()
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(firstDrawable.id)))
		// Commit one pose edit to exercise the undo stack.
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
		references.add("SourceArtRasters" to WeakReference<Any>(document.artRasters))

		return references
	}

	/**
	 * Loads [file] through [loadDocument] and asserts it opens as a [Cmo3Document].
	 *
	 * @param File file Corpus `.cmo3` to load.
	 * @return Cmo3Document Loaded document.
	 */
	private fun loadCmo3Document(file: File): Cmo3Document {
		val load = loadDocument(file.readBytes(), file.name, file.path)

		return assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(load).document)
	}

	/**
	 * Polls GC until every weak reference clears or [GC_WAIT_MILLIS] elapses.
	 *
	 * @param List<Pair<String, WeakReference<Any>>> references References to poll.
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