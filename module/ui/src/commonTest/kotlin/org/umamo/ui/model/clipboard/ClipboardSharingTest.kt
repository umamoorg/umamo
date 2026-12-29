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
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * Pins how what is copied in one editor gets to the others.  Two clipboards over one folder stand for two running editors,
 * and a new one over it for an editor started later.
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

	/** What this editor would paste, read if it has to be. */
	private suspend fun EditorClipboard.pasted(): ClipboardContent.Objects? = (content as? ClipboardContent.InFile)?.let { held -> read(held) }?.let { copied -> assertIs<ClipboardContent.Objects>(copied) } ?: content as? ClipboardContent.Objects

	private fun namesIn(copied: ClipboardContent.Objects?): List<String> = copied?.objects?.model?.drawables.orEmpty().map { drawable -> drawable.name }

	private fun documentsInCache(): List<Path> = fileSystem.list(cache).filter { path -> path.name.endsWith(".uma") || ".tmp-" in path.name }

	/** How many errors have been logged since [block] started. */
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

	/** Which deformers were copied, their order, and the active one are not in the document. */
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

	/** They are all in the index, so nothing is waited for, and the art of the copy before is not left lying about. */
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

	/** Both windows may have the same file open, and nothing says what either changed since. */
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

	/** Read back, its own copy would become one from another document and lose its place among its originals. */
	@Test
	fun anEditorNeverTakesBackItsOwnCopy() =
		runTest {
			val here = editor()
			val copied = copyOf("arm")

			here.copy(copied)
			here.lookForNewerCopy()
			assertSame(copied, here.content)

			// The index still being written is no reason either.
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

	/** Blocks its thread until [ended], and not for good, so that a test that fails meanwhile still ends. */
	private fun blockUntil(ended: () -> Boolean) {
		val started = TimeSource.Monotonic.markNow()

		while (!ended() && started.elapsedNow() < 10.seconds) {
			// Working.
		}
	}

	/** An art that is read until it is told to end, and says when that has started and which tiles were asked for. */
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

	/** Large art takes seconds, in which the other editor must neither paste the copy before nor wait for this one. */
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

	/** The rest of a large copy's art is not read for nothing, which the next copy would have to wait for. */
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

	/** The end of the first write must not be taken for the end of the second, which a quit waits for. */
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

	/** A disk that takes as long as it is told to over the first document. */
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

	/** Its document would appear after the older ones were deleted, and stay. */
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
			// The second write gets the time to end before the first, which it must not.
			withContext(Dispatchers.Default) { withTimeoutOrNull(300) { here.awaitWrite() } }
			disk.ends = true
			here.awaitWrite()
			coroutineContext.job.children.forEach { child -> child.join() }

			val newest = assertIs<FoundCopy.Readable>(filesOver().newest())
			assertEquals(listOf("clipboard-${newest.index.id}.uma"), documentsInCache().map { path -> path.name })
		}

	/** The write of a large copy may end after something else was copied in another window. */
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

	/** The folder also has files that are not the clipboard's, and what a process that was killed left behind. */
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

	/** A disk that takes no more bytes. */
	private class FullDisk(disk: FileSystem) : ForwardingFileSystem(disk) {
		var full = true

		override fun sink(file: Path, mustCreate: Boolean): Sink = if (full) throw IOException("no space left") else super.sink(file, mustCreate)
	}

	/** What was copied before, there or here, is still in the file then, and must not come back over it. */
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

	/** Whatever goes wrong while the document is made, the editor goes on. */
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

	/** Left out of the document, so that a paste says which objects have no art, as it does in the editor it was copied in. */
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

	/** However long ago it was copied: what counts is how long the rigger has waited. */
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

	/** What was copied here meanwhile stays what the next paste pastes. */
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

	/** A disk whose documents fill the memory. */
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

	/** An index that goes with another document names what that does not have. */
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

	/** Nothing an older copy could be pasted from is left, and the paste is gray. */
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

	/** What a later version adds to the same layout is left alone. */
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

	/** A disk whose index cannot be opened, as while Windows replaces it. */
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