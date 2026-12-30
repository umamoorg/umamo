package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.DocumentKey
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.vertexCopyFrom
import org.umamo.interop.diffPuppetModels
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.OkioAppStorage
import org.umamo.storage.UmamoLog
import org.umamo.ui.transform.StructureTestRig
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * Verifies cross-editor clipboard sharing through a shared directory.
 * Two clipboards over one directory model two running editors; a new one models a later launch.
 */
class ClipboardSharingTest {
	private val fileSystem = FakeFileSystem()
	private val cache = "/cache".toPath()
	private val indexPath = cache / "clipboard.json"
	private val clock = TestTimeSource()
	private val firstTile = AtlasTileId("art-0/lyid:1")
	private val art = SourceArtRasters { tileId -> solidArt(if (tileId == firstTile) 1 else 2) }
	private val there = artworkPuppet("/there.psd", "arm", "leg")

	private fun filesOver(disk: FileSystem = fileSystem) = ClipboardFiles(OkioAppStorage(disk, "/config".toPath(), "/data".toPath(), cache))

	private fun TestScope.editor(disk: FileSystem = fileSystem, background: CoroutineDispatcher = StandardTestDispatcher(testScheduler)) = EditorClipboard(ClipboardSharing(filesOver(disk), this, clock, background))

	private fun copyOf(vararg names: String, model: PuppetModel = there, pixels: SourceArtRasters = art): ClipboardContent.Objects {
		val targets = model.drawables.filter { drawable -> drawable.name in names }.map { drawable -> SelectionTarget.Drawable(drawable.id) }

		return ClipboardContent.Objects(assertNotNull(model.objectCopyOf(targets)), DocumentKey(), pixels)
	}

	private suspend fun EditorClipboard.awaitWrite() = sharing?.writing?.join()

	private suspend fun EditorClipboard.copy(copied: ClipboardContent) {
		hold(copied)
		awaitWrite()
	}

	/** Returns the held objects, reading from disk first if needed. */
	private suspend fun EditorClipboard.pasted(): ClipboardContent.Objects? = (content as? ClipboardContent.InFile)?.let { held -> read(held) }?.let { copied -> assertIs<ClipboardContent.Objects>(copied) } ?: content as? ClipboardContent.Objects

	private fun namesIn(copied: ClipboardContent.Objects?): List<String> = copied?.objects?.model?.drawables.orEmpty().map { drawable -> drawable.name }

	private fun documentsInCache(): List<Path> = fileSystem.list(cache).filter { path -> path.name.endsWith(".uma") || ".tmp-" in path.name }

	/** Returns error messages logged while running [block]. */
	private suspend fun errorsLoggedBy(block: suspend () -> Unit): List<String> {
		val before = UmamoLog.entries.value.size
		block()

		return UmamoLog.entries.value.drop(before).map { entry -> entry.message }
	}

	// Reaching the other editor.

	@Test
	fun aCopyReachesTheOtherEditorWithItsArt() =
		runTest {
			val here = editor()
			val other = editor()
			val copied = copyOf("arm", "leg")

			here.copy(copied)
			other.lookForNewerCopy()

			val held = assertIs<ClipboardContent.InFile>(other.content)
			assertEquals(CopiedKind.Objects, held.kind)
			val read = assertNotNull(other.pasted())
			assertTrue(diffPuppetModels(copied.objects.model, read.objects.model).isEmpty)
			assertEquals(copied.objects.model.sources, read.objects.model.sources)
			assertEquals(copied.objects.targets to copied.objects.active, read.objects.targets to read.objects.active)
			assertEquals(copied.objects.model.atlas, read.objects.model.atlas)

			for (tile in copied.objects.model.atlas.tiles) {
				assertContentEquals(assertNotNull(art.decodeRaster(tile.id)).rgba, assertNotNull(read.art.decodeRaster(tile.id)).rgba)
			}

			assertSame(read, other.content, "it is read once")
		}

	/** Preserves selected deformer ids, order, and active target stored in the index sidecar. */
	@Test
	fun copiedDeformersKeepWhatTheirDocumentDoesNotSay() =
		runTest {
			val here = editor()
			val other = editor()
			val rig = StructureTestRig
			val objects = assertNotNull(rig.model().objectCopyOf(listOf(rig.deformer(rig.hand), rig.deformer(rig.spin)), rig.deformer(rig.hand)))

			here.copy(ClipboardContent.Objects(objects, DocumentKey(), art))
			other.lookForNewerCopy()

			assertEquals(CopiedKind.Bones, other.content?.kind)
			val read = assertNotNull(other.pasted())
			assertEquals(CopiedKind.Bones, read.kind)
			assertEquals(objects.deformerIds, read.objects.deformerIds)
			assertEquals(listOf(rig.spin, rig.hand), read.objects.deformerOrder, "in the order of the document, not of the copy")
			assertEquals(objects.active, read.objects.active)
			assertEquals(objects.targets.toList(), read.objects.targets.toList())
			assertEquals(objects.model.deformers.map { deformer -> deformer.id }, read.objects.model.deformers.map { deformer -> deformer.id }, "with the parents above them")
		}

	private fun copyOfKeys(): ClipboardContent.Keys {
		val parameter = StructureTestRig.model().parameters.single()
		val keys = StructureTestRig.model().keyCopyOf(listOf(Triple(KeyformTrackRef.Geometry(KeyformOwner.Drawable(DrawableId("right"))), parameter, 1)), emptyMap(), emptySet())

		return ClipboardContent.Keys(assertNotNull(keys), DocumentKey())
	}

	private fun copyOfVertices(): ClipboardContent.Vertices = ClipboardContent.Vertices(assertNotNull(vertexCopyFrom(floatArrayOf(0f, 0f, 4f, 0f, 4f, 4f), intArrayOf(0, 1, 2), intArrayOf(), 0f, 0f)), DocumentKey())

	@Test
	fun copiedKeysReachTheOtherEditorWithADocument() =
		runTest {
			val here = editor()
			val other = editor()

			here.copy(copyOfKeys())
			other.lookForNewerCopy()

			assertEquals(1, documentsInCache().size)
			val held = assertIs<ClipboardContent.InFile>(other.content)
			assertEquals(CopiedKind.Keys, held.kind)
			val read = assertIs<ClipboardContent.Keys>(other.read(held))
			assertEquals(1, read.keys.count)
			assertSame<ClipboardContent?>(read, other.content)
		}

	/** Vertices live inline in the index, so writing them drops the previous copy's document file. */
	@Test
	fun copiedVerticesReachTheOtherEditorWithoutADocument() =
		runTest {
			val here = editor()
			val other = editor()
			here.copy(copyOf("arm"))
			assertEquals(1, documentsInCache().size, "probe")

			here.copy(copyOfVertices())
			other.lookForNewerCopy()

			assertTrue(documentsInCache().isEmpty())
			val held = assertIs<ClipboardContent.InFile>(other.content)
			assertEquals(CopiedKind.Vertices, held.kind)
			assertContentEquals(intArrayOf(0, 1, 2), assertIs<ClipboardContent.Vertices>(other.read(held)).vertices.triangles)
		}

	/** Copies read from disk are always tagged as originating from another document. */
	@Test
	fun whatComesFromTheFileIsAlwaysFromAnotherDocument() =
		runTest {
			val here = editor()
			val other = editor()
			val copied = copyOf("arm")

			here.copy(copied)
			other.lookForNewerCopy()
			val key = assertNotNull(other.content).document
			assertNotSame(copied.document, key)
			assertSame(key, assertNotNull(other.pasted()).document)
		}

	@Test
	fun aCopyOutlastsTheEditorItWasMadeIn() =
		runTest {
			editor().copy(copyOf("arm"))

			val later = editor()
			later.lookForNewerCopy()
			assertEquals(listOf("arm"), namesIn(later.pasted()))
		}

	@Test
	fun theNewestCopyIsPastedWhicheverEditorMadeIt() =
		runTest {
			val here = editor()
			val other = editor()

			here.copy(copyOf("arm"))
			other.lookForNewerCopy()
			other.copy(copyOf("leg"))
			here.lookForNewerCopy()
			assertEquals(listOf("leg"), namesIn(here.pasted()))

			here.copy(copyOf("arm", "leg"))
			other.lookForNewerCopy()
			assertEquals(listOf("arm", "leg"), namesIn(other.pasted()))
		}

	/** Reading back an editor's own copy would downgrade it to a cross-document copy. */
	@Test
	fun anEditorNeverTakesBackItsOwnCopy() =
		runTest {
			val here = editor()
			val copied = copyOf("arm")

			here.copy(copied)
			here.lookForNewerCopy()
			assertSame(copied, here.content)

			// An in-flight index write must not be read back either.
			val next = copyOf("leg")
			here.hold(next)
			here.lookForNewerCopy()
			assertSame(next, here.content)
			here.awaitWrite()
			here.lookForNewerCopy()
			assertSame(next, here.content)
		}

	@Test
	fun withNothingOnTheSharedClipboardNothingChanges() =
		runTest {
			val here = editor()
			here.lookForNewerCopy()
			assertNull(here.content)

			val copied = copyOf("arm")
			here.copy(copied)
			fileSystem.deleteRecursively(cache)
			here.lookForNewerCopy()
			assertSame(copied, here.content, "the system may empty the cache, which this editor's copy does not need")
		}

	@Test
	fun aCopyMadeDuringTheLookIsNotReplacedByWhatItFinds() =
		runTest {
			val here = editor()
			editor().copy(copyOf("arm"))
			val look = launch(start = CoroutineStart.UNDISPATCHED) { here.lookForNewerCopy() }
			val copied = copyOf("leg")

			here.hold(copied)
			look.join()
			assertSame(copied, here.content)

			here.awaitWrite()
			here.lookForNewerCopy()
			assertSame(copied, here.content)
		}

	// Writing.

	@Test
	fun ofTwoQuickCopiesOnlyTheSecondIsLeft() =
		runTest {
			val here = editor()
			here.hold(copyOf("arm"))
			here.copy(copyOf("leg"))

			assertEquals(1, documentsInCache().size)
			val other = editor()
			other.lookForNewerCopy()
			assertEquals(listOf("leg"), namesIn(other.pasted()))
		}

	/** Spins until [ended] returns true, capped at 10 s so failing tests terminate. */
	private fun blockUntil(ended: () -> Boolean) {
		val started = TimeSource.Monotonic.markNow()

		while (!ended() && started.elapsedNow() < 10.seconds) {
			// Working.
		}
	}

	/** Art source that blocks each decode until [ends] is set while recording requested tile ids. */
	private inner class SlowArt {
		@Volatile
		var started = false

		@Volatile
		var ends = false
		val read = MutableStateFlow<Set<AtlasTileId>>(emptySet())
		val rasters =
			SourceArtRasters { tileId ->
				read.update { before -> before + tileId }
				started = true
				blockUntil { ends }
				solidArt(1)
			}
	}

	/** A new copy's index is published before an earlier slow art write finishes. */
	@Test
	fun aNewCopyIsAnnouncedWhileTheOneBeforeIsStillBeingWritten() =
		runTest {
			val here = editor()
			val slow = SlowArt()
			here.hold(copyOf("arm", pixels = slow.rasters))

			while (!slow.started) {
				yield()
			}

			here.hold(copyOf("leg"))
			repeat(20) { yield() }
			val announced = assertIs<FoundCopy.Readable>(filesOver().newest())
			val other = editor()
			other.lookForNewerCopy()
			val paste = async { other.pasted() }
			repeat(20) { yield() }
			assertFalse(paste.isCompleted, "its document waits for the other write to end")

			slow.ends = true
			assertEquals(listOf("leg"), namesIn(paste.await()))
			here.awaitWrite()
			assertEquals(listOf("clipboard-${announced.index.id}.uma"), documentsInCache().map { path -> path.name })
		}

	/** Superseding a copy cancels remaining art reads so the next copy is not delayed. */
	@Test
	fun aCopyThatIsReplacedStopsReadingItsArt() =
		runTest {
			val here = editor()
			val names = Array(40) { index -> "layer$index" }
			val slow = SlowArt()
			here.hold(copyOf(*names, model = artworkPuppet("/there.psd", *names), pixels = slow.rasters))

			while (!slow.started) {
				yield()
			}

			here.hold(copyOf("leg"))
			slow.ends = true
			here.awaitWrite()

			assertTrue(slow.read.value.size < names.size, "${slow.read.value.size} of ${names.size} tiles were read")
		}

	/** The active write handle tracks the latest copy until its own write finishes. */
	@Test
	fun aCopyIsBeingWrittenUntilItsOwnWriteEnds() =
		runTest {
			val here = editor()
			val slow = SlowArt()
			here.hold(copyOf("arm"))
			val first = assertNotNull(here.sharing?.writing)
			here.hold(copyOf("leg", pixels = slow.rasters))

			while (!slow.started) {
				yield()
			}

			assertTrue(first.isCompleted, "probe: the first has ended")
			assertNotNull(here.sharing.writing)
			slow.ends = true
			here.awaitWrite()
			assertNull(here.sharing.writing)
		}

	/** File system that blocks opening the first document sink until [ends] is set. */
	private inner class SlowDisk(disk: FileSystem) : ForwardingFileSystem(disk) {
		@Volatile
		var started = false

		@Volatile
		var ends = false

		override fun sink(file: Path, mustCreate: Boolean): Sink {
			if (".uma" in file.name && !started) {
				started = true
				blockUntil { ends }
			}

			return super.sink(file, mustCreate)
		}
	}

	/** Waits for an in-flight older document write so cleanup deletes it rather than leaving it orphaned. */
	@Test
	fun aDocumentWhoseLastBytesAreBeingWrittenIsWaitedForAndDeleted() =
		runTest {
			val disk = SlowDisk(fileSystem)
			val here = editor(disk, Dispatchers.Default)
			here.hold(copyOf("arm"))

			while (!disk.started) {
				yield()
			}

			here.hold(copyOf("leg"))
			// Ensure the second write waits for the first instead of completing earlier.
			withContext(Dispatchers.Default) { withTimeoutOrNull(300) { here.awaitWrite() } }
			disk.ends = true
			here.awaitWrite()
			coroutineContext.job.children.forEach { child -> child.join() }

			val newest = assertIs<FoundCopy.Readable>(filesOver().newest())
			assertEquals(listOf("clipboard-${newest.index.id}.uma"), documentsInCache().map { path -> path.name })
		}

	/** Aborts writing a stale copy superseded by a newer copy from another editor. */
	@Test
	fun aCopyThatIsNoLongerTheNewestIsNotWritten() =
		runTest {
			val here = editor()
			val slow = SlowArt()
			here.hold(copyOf("arm", pixels = slow.rasters))

			while (!slow.started) {
				yield()
			}

			val other = editor()
			other.copy(copyOf("leg"))
			slow.ends = true
			here.awaitWrite()

			val newest = assertIs<FoundCopy.Readable>(filesOver().newest())
			assertEquals(listOf("clipboard-${newest.index.id}.uma"), documentsInCache().map { path -> path.name })
			here.lookForNewerCopy()
			assertEquals(listOf("leg"), namesIn(here.pasted()))
		}

	/** A copy that waited for the one before it leaves alone what another editor has copied meanwhile. */
	@Test
	fun aCopyThatWaitedDoesNotDeleteTheNewerOneOfAnotherEditor() =
		runTest {
			val here = editor()
			val slow = SlowArt()
			here.hold(copyOf("arm", pixels = slow.rasters))

			while (!slow.started) {
				yield()
			}

			val first = assertIs<FoundCopy.Readable>(filesOver().newest())
			here.hold(copyOf("leg"))
			repeat(20) { yield() }
			assertNotEquals(first.key, assertNotNull(filesOver().newest()).key, "probe: the second is announced before the other editor copies")

			editor().copy(copyOf("arm", "leg"))
			val newest = assertIs<FoundCopy.Readable>(filesOver().newest())
			val document = listOf("clipboard-${newest.index.id}.uma")
			assertTrue(documentsInCache().map { path -> path.name }.containsAll(document), "probe: and is written before the second goes on")
			slow.ends = true
			here.awaitWrite()

			assertEquals(document, documentsInCache().map { path -> path.name })
			here.lookForNewerCopy()
			assertEquals(listOf("arm", "leg"), namesIn(here.pasted()))
		}

	@Test
	fun pastingAndClosingTheDocumentDoNotWriteAgain() =
		runTest {
			val here = editor()
			val copied = copyOf("arm")
			here.copy(copied)
			val written = fileSystem.list(cache).associateWith { path -> fileSystem.read(path) { readByteString() } }

			here.update(copied.objects) { held -> held.copy(lastPaste = LastPaste(DocumentKey(), emptyMap())) }
			here.releaseDocument(copied.document)
			assertNull(here.sharing?.writing)

			val other = editor()
			other.lookForNewerCopy()
			assertNotNull(other.pasted())
			assertNull(other.sharing?.writing, "what was read is not a copy made there")
			assertEquals(written, fileSystem.list(cache).associateWith { path -> fileSystem.read(path) { readByteString() } })
		}

	/** Cleanup removes only clipboard-owned and leftover temp files, leaving unrelated files intact. */
	@Test
	fun onlyTheClipboardsOwnFilesAreCleanedUp() =
		runTest {
			val id = "0123456789abcdef0123456789abcdef"
			val foreign = listOf("clipboard-notes.uma", "thumbnail.png", "clipboard-$id.uma.bak", "my-clipboard-$id.uma")
			val leftover = listOf("clipboard-$id.uma", ".clipboard-$id.uma.tmp-1f2e")
			fileSystem.createDirectories(cache)
			(foreign + leftover).forEach { name -> fileSystem.write(cache / name) { writeUtf8(name) } }

			editor().copy(copyOf("arm"))

			val left = fileSystem.list(cache).map { path -> path.name }
			assertTrue(left.containsAll(foreign), "$left")
			assertTrue(left.none(leftover::contains), "$left")
		}

	/** File system that throws [IOException] on every sink open while [full] is true. */
	private class FullDisk(disk: FileSystem) : ForwardingFileSystem(disk) {
		var full = true

		override fun sink(file: Path, mustCreate: Boolean): Sink = if (full) throw IOException("no space left") else super.sink(file, mustCreate)
	}

	/** A failed write leaves the local copy active instead of restoring the older shared file. */
	@Test
	fun aCopyThatCannotBeWrittenIsStillPastedInItsOwnEditor() =
		runTest {
			val disk = FullDisk(fileSystem)
			val here = editor(disk)
			editor().copy(copyOf("leg"))
			here.lookForNewerCopy()
			val copied = copyOf("arm")

			val logged = errorsLoggedBy { here.copy(copied) }

			assertTrue(logged.any { message -> "no space left" in message }, "$logged")
			assertNull(here.sharing?.writing)
			here.lookForNewerCopy()
			assertSame(copied, here.content)

			disk.full = false
			here.copy(copyOf("leg"))
			disk.full = true
			here.copy(copied)
			here.lookForNewerCopy()
			assertSame(copied, here.content)
		}

	/** Errors during document serialization abort the write without crashing the editor. */
	@Test
	fun runningOutOfMemoryEndsTheWriteAndNothingElse() =
		runTest {
			val here = editor()
			val copied = copyOf("arm", pixels = SourceArtRasters { throw Error("the memory is full") })

			val logged = errorsLoggedBy { here.copy(copied) }

			assertTrue(logged.any { message -> "the memory is full" in message }, "$logged")
			assertSame(copied, here.content)
			assertTrue(documentsInCache().isEmpty())
		}

	/** Unreadable tiles are omitted from the shared document so pasting reports the same missing-art notice. */
	@Test
	fun artThatCannotBeReadIsMissingInTheOtherEditorToo() =
		runTest {
			val here = editor()
			val other = editor()
			here.copy(copyOf("arm", "leg", pixels = SourceArtRasters { tileId -> if (tileId == firstTile) null else solidArt(2) }))
			other.lookForNewerCopy()
			val session = EditorSession(artworkPuppet("/here.psd", "hat"))

			assertNull(runPasteFromAnotherDocument(pasteHost(session, this), assertNotNull(other.pasted()), null, areaId = null) { true })
			assertEquals("notice.clipboard.unreadableArt" to listOf("1"), session.notice.value?.let { notice -> notice.messageKey to notice.arguments })
		}

	// Reading.

	private suspend fun TestScope.announced(): Pair<ClipboardIndex, ByteArray> {
		val copied = copyOf("arm")
		val index = ClipboardIndex("00112233445566778899aabbccddeeff", copied.kind, copiedObjectsOf(copied.objects))
		filesOver().writeIndex(index)

		return index to documentOf(copied.objects, copied.art)
	}

	@Test
	fun aPasteWaitsForACopyThatIsStillBeingWritten() =
		runTest {
			val (index, document) = announced()
			val other = editor()
			other.lookForNewerCopy()

			val paste = async { other.pasted() }
			delay(5_000)
			assertFalse(paste.isCompleted)

			filesOver().writeDocument(index.id, document)
			assertEquals(listOf("arm"), namesIn(paste.await()))
		}

	/** The five-second timeout counts wait time during paste, not the copy's age. */
	@Test
	fun aPasteGivesUpAfterFiveSeconds() =
		runTest {
			val (index, document) = announced()
			val other = editor()
			other.lookForNewerCopy()
			val held = assertIs<ClipboardContent.InFile>(other.content)

			clock += 60.seconds
			val paste = async { other.read(held) }
			delay(1_000)
			clock += 4.9.seconds
			delay(1_000)
			assertFalse(paste.isCompleted)
			clock += 0.1.seconds
			assertNull(paste.await())
			assertSame<ClipboardContent?>(held, other.content, "an older copy does not take its place")

			filesOver().writeDocument(index.id, document)
			assertEquals(listOf("arm"), namesIn(other.pasted()), "and it can be pasted once it has come")
		}

	@Test
	fun aCopyReplacedWhileItIsWaitedForIsGivenUpAtOnce() =
		runTest {
			announced()
			val other = editor()
			other.lookForNewerCopy()
			val held = assertIs<ClipboardContent.InFile>(other.content)
			val paste = async { other.read(held) }
			delay(1_000)

			editor().copy(copyOf("leg"))

			assertNull(paste.await())
			other.lookForNewerCopy()
			assertEquals(listOf("leg"), namesIn(other.pasted()))
		}

	/** A local copy made while reading from disk remains the active clipboard content. */
	@Test
	fun aCopyMadeDuringTheReadIsKept() =
		runTest {
			val (index, document) = announced()
			val other = editor()
			other.lookForNewerCopy()
			val held = assertIs<ClipboardContent.InFile>(other.content)
			val paste = async { other.read(held) }
			delay(1_000)
			val copied = copyOf("leg")
			other.content = copied

			filesOver().writeDocument(index.id, document)

			assertEquals(listOf("arm"), namesIn(assertIs(paste.await())), "the paste gets what was there when it was asked for")
			assertSame(copied, other.content)
		}

	@Test
	fun aDamagedDocumentIsNotPasted() =
		runTest {
			val (index, document) = announced()
			filesOver().writeDocument(index.id, document.copyOf(document.size / 2))
			val other = editor()
			other.lookForNewerCopy()

			val logged = errorsLoggedBy { assertNull(other.read(assertIs(other.content))) }

			assertTrue(logged.any { message -> "could not be read" in message }, "$logged")
		}

	/** File system that throws an [Error] when opening `.uma` sources. */
	private class HugeDocuments(disk: FileSystem) : ForwardingFileSystem(disk) {
		override fun source(file: Path) = if (file.name.endsWith(".uma")) throw Error("the memory is full") else super.source(file)
	}

	@Test
	fun runningOutOfMemoryEndsTheReadAndNothingElse() =
		runTest {
			editor().copy(copyOf("arm"))
			val other = editor(HugeDocuments(fileSystem))
			other.lookForNewerCopy()

			val logged = errorsLoggedBy { assertNull(other.read(assertIs(other.content))) }

			assertTrue(logged.any { message -> "the memory is full" in message }, "$logged")
		}

	/** Rejects an index referencing objects missing from its accompanying document. */
	@Test
	fun anIndexThatDoesNotGoWithItsDocumentIsNotPasted() =
		runTest {
			val (index, document) = announced()
			filesOver().writeDocument(index.id, document)
			val objects = assertNotNull(index.objects)

			for (wrong in listOf(null, objects.copy(active = "drawable:nobody"), objects.copy(active = "nobody"), objects.copy(deformers = listOf("nobody"), deformerOrder = listOf("nobody")), objects.copy(deformerOrder = listOf("nobody")))) {
				val copied = index.copy(id = "ffeeddccbbaa99887766554433221100", objects = wrong)
				filesOver().writeIndex(copied)
				filesOver().writeDocument(copied.id, document)
				val other = editor()
				other.lookForNewerCopy()
				assertNull(other.read(assertIs(other.content)), "$wrong")
			}
		}

	/** An unreadable index clears the clipboard so an older copy cannot be pasted. */
	@Test
	fun anIndexThisEditorCannotReadLeavesNothingToPaste() =
		runTest {
			val (index, _) = announced()
			val json = fileSystem.read(indexPath) { readUtf8() }
			assertTrue("\"version\":1" in json, "probe: $json")
			val unreadable =
				listOf(
					json.replace("\"version\":1", "\"version\":2"),
					json.replace(",\"version\":1", ""),
					json.replace("\"objects\",", "\"poses\","),
					json.replace(index.id, "../../data/other"),
					json.dropLast(3),
					"[]",
					"",
				)

			for (text in unreadable) {
				assertTrue(text != json, "probe: this one is broken")
				val other = editor()
				other.content = copyOf("leg")
				fileSystem.write(indexPath) { writeUtf8(text) }

				val logged = errorsLoggedBy { other.lookForNewerCopy() }

				assertNull(other.content, text)
				assertEquals(1, logged.count { message -> "cannot be read" in message }, "$logged")
				assertTrue(errorsLoggedBy { other.lookForNewerCopy() }.none { message -> "cannot be read" in message }, "it is said once")

				val copied = copyOf("arm")
				other.content = copied
				other.lookForNewerCopy()
				assertSame(copied, other.content, "and takes nothing away again")
			}
		}

	/** Unknown JSON fields in the index are ignored for forward compatibility. */
	@Test
	fun membersThisEditorDoesNotKnowAreIgnored() =
		runTest {
			announced()
			val json = fileSystem.read(indexPath) { readUtf8() }
			fileSystem.write(indexPath) { writeUtf8(json.dropLast(1) + ",\"flavor\":\"mint\"}") }

			val other = editor()
			other.lookForNewerCopy()
			assertIs<ClipboardContent.InFile>(other.content)
		}

	/** File system that fails to open `clipboard.json` while [locked] is true. */
	private class LockedIndex(disk: FileSystem) : ForwardingFileSystem(disk) {
		var locked = true

		override fun source(file: Path) = if (locked && file.name == "clipboard.json") throw IOException("in use") else super.source(file)
	}

	@Test
	fun anIndexThatCannotBeOpenedIsLookedForAgain() =
		runTest {
			editor().copy(copyOf("arm"))
			val disk = LockedIndex(fileSystem)
			val other = editor(disk)
			val copied = copyOf("leg")
			other.content = copied

			other.lookForNewerCopy()
			assertSame(copied, other.content)

			disk.locked = false
			other.lookForNewerCopy()
			assertEquals(listOf("arm"), namesIn(other.pasted()))
		}
}