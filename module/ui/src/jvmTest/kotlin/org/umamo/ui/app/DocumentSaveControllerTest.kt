package org.umamo.ui.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.DocumentKey
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.property.setCanvasSize
import org.umamo.render.SourceArtRasters
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.document.DocumentLoad
import org.umamo.ui.document.UmaDocument
import org.umamo.ui.document.loadDocument
import org.umamo.ui.document.newBlankDocument
import org.umamo.ui.document.umaBytesWithUnknownRequiredEntry
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.ClipboardFiles
import org.umamo.ui.model.clipboard.ClipboardSharing
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.artworkPuppet
import org.umamo.ui.model.clipboard.solidArt
import org.umamo.ui.workspace.commands.DirtyDocumentPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies unsaved-changes prompts for document replacement and exit.
 *
 * File commands and the exit guard are created once at launch with no document open, so the
 * controller must read the currently open document instead of capturing the initial one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DocumentSaveControllerTest {
	/**
	 * Replaces the document in [fixture] with a blank document and dirties it.
	 *
	 * @param AppControllerFixture fixture Fixture to update.
	 */
	private fun openADirtyDocument(fixture: AppControllerFixture) {
		fixture.context = AppControllerFixture.contextFor(newBlankDocument())
		val session = assertNotNull(fixture.context.session)
		session.setCanvasSize(session.model.value.canvasWidth + 64f, session.model.value.canvasHeight)
		assertTrue(session.dirty.value, "the edit dirtied the document")
	}

	@Test
	fun aGateMadeAtLaunchAsksAboutTheDocumentOpenNow() =
		runTest {
			val fixture = AppControllerFixture(this)
			// Created with no document open, matching launch order.
			val save = DocumentSaveController(fixture.services)
			var proceeded = 0

			openADirtyDocument(fixture)
			save.confirmIfDirty { proceeded++ }

			assertEquals(0, proceeded, "a dirty document is never replaced without asking")
			val prompt = assertIs<DirtyDocumentPrompt>(fixture.argumentsOf("document.confirmReplace").single())
			prompt.discard()
			assertEquals(1, proceeded, "choosing not to save goes on with the replace")
		}

	@Test
	fun quittingAsksAboutTheDocumentOpenNowToo() =
		runTest {
			val fixture = AppControllerFixture(this)
			val save = DocumentSaveController(fixture.services)
			var exited = 0

			openADirtyDocument(fixture)
			save.confirmExit { exited++ }

			assertEquals(0, exited, "a dirty document is never quit without asking")
			assertEquals(1, fixture.argumentsOf("document.confirmExit").size)
			assertTrue(fixture.argumentsOf("document.confirmReplace").isEmpty(), "the quit prompt is its own, worded for quitting")
		}

	@Test
	fun aCleanDocumentIsReplacedWithoutAsking() =
		runTest {
			val fixture = AppControllerFixture(this)
			val save = DocumentSaveController(fixture.services)
			fixture.context = AppControllerFixture.contextFor(newBlankDocument())
			var proceeded = 0

			save.confirmIfDirty { proceeded++ }

			assertEquals(1, proceeded)
			assertTrue(fixture.invocations.isEmpty(), "with nothing to lose, nothing is asked")
		}

	@Test
	fun thePromptOffersSaveOnlyWhenTheDocumentCanBeSaved() =
		runTest {
			val fixture = AppControllerFixture(this)
			val save = DocumentSaveController(fixture.services)

			openADirtyDocument(fixture)
			assertTrue(save.canSaveNow())
			save.confirmIfDirty {}
			assertNotNull(assertIs<DirtyDocumentPrompt>(fixture.argumentsOf("document.confirmReplace").single()).save, "a saveable document offers Save")

			// Read-only documents can be edited in memory but cannot be saved back.
			val load = loadDocument(umaBytesWithUnknownRequiredEntry(), "rig.uma", "/rigs/rig.uma")
			val readOnly = assertIs<UmaDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			fixture.context = AppControllerFixture.contextFor(readOnly)
			val session = assertNotNull(fixture.context.session)
			session.setCanvasSize(session.model.value.canvasWidth + 64f, session.model.value.canvasHeight)

			assertEquals(false, save.canSaveNow())
			save.confirmIfDirty {}
			assertNull(assertIs<DirtyDocumentPrompt>(fixture.argumentsOf("document.confirmReplace").last()).save, "a read-only document has no Save to offer")
		}

	@Test
	fun theGateWaitsForASaveStillBeingWritten() =
		runTest {
			val fixture = AppControllerFixture(this)
			val save = DocumentSaveController(fixture.services)
			fixture.context = AppControllerFixture.contextFor(newBlankDocument())
			val writing = CompletableDeferred<Boolean>()
			assertNotNull(fixture.context.file).saveJob = writing
			var exited = 0

			save.confirmExit { exited++ }
			runCurrent()
			assertEquals(0, exited, "nothing ends the process while the file is being written")

			writing.complete(true)
			runCurrent()
			assertEquals(1, exited, "the file landed, so the quit goes on")
		}

	@Test
	fun quittingWaitsForAnExportStartedWhileThePromptWasUp() =
		runTest {
			val fixture = AppControllerFixture(this)
			val save = DocumentSaveController(fixture.services)
			var exited = 0
			openADirtyDocument(fixture)
			save.confirmExit { exited++ }
			val prompt = assertIs<DirtyDocumentPrompt>(fixture.argumentsOf("document.confirmExit").single())

			// Export commands remain enabled while the prompt is open.
			val exportRelease = CompletableDeferred<Unit>()
			assertTrue(fixture.services.modelExports.tryStart(this) { exportRelease.await() })
			prompt.discard()
			runCurrent()
			assertEquals(0, exited, "Don't Save does not end the process under a running export")

			exportRelease.complete(Unit)
			runCurrent()
			assertEquals(1, exited, "the export landed, so the quit goes on")
		}

	/** Shared clipboard whose art read blocks until [release] completes. */
	private fun TestScope.clipboardWriting(release: CompletableDeferred<Unit>): EditorClipboard {
		val disk = OkioAppStorage(FakeFileSystem(), "/config".toPath(), "/data".toPath(), "/cache".toPath())
		val puppet = artworkPuppet("/there.psd", "arm")
		val objects = assertNotNull(puppet.objectCopyOf(listOf(SelectionTarget.Drawable(puppet.drawables.single().id))))
		val art =
			SourceArtRasters {
				runBlocking { release.await() }
				solidArt(1)
			}

		return EditorClipboard(ClipboardSharing(ClipboardFiles(disk), this)).apply { hold(ClipboardContent.Objects(objects, DocumentKey(), art)) }
	}

	@Test
	fun quittingWaitsForACopyThatIsBeingWritten() =
		runTest {
			val release = CompletableDeferred<Unit>()
			val clipboard = clipboardWriting(release)
			val fixture = AppControllerFixture(this, clipboard = clipboard)
			val save = DocumentSaveController(fixture.services)
			fixture.context = AppControllerFixture.contextFor(newBlankDocument())
			assertTrue(fixture.services.writesForExit, "Android's back gesture asks this")
			var exited = 0

			save.confirmExit { exited++ }
			runCurrent()
			assertEquals(0, exited, "the other editors would never get it")
			assertEquals("notice.document.waitingForCopy", fixture.context.session?.notice?.value?.messageKey)

			// Export commands remain enabled while waiting for the clipboard write.
			val exportRelease = CompletableDeferred<Unit>()
			assertTrue(fixture.services.modelExports.tryStart(this) { exportRelease.await() })
			release.complete(Unit)
			assertNotNull(clipboard.sharing?.writing).join()
			runCurrent()
			assertEquals(0, exited, "nor does it end an export started while it waited")

			exportRelease.complete(Unit)
			runCurrent()
			assertEquals(1, exited)
			assertFalse(fixture.services.writesForExit)
		}

	/** Changes the canvas of the open document in [fixture]. */
	private fun edit(fixture: AppControllerFixture) {
		val session = assertNotNull(fixture.context.session)
		session.setCanvasSize(session.model.value.canvasWidth + 64f, session.model.value.canvasHeight)
	}

	private suspend fun TestScope.letTheCopyLand(release: CompletableDeferred<Unit>, clipboard: EditorClipboard) {
		release.complete(Unit)
		assertNotNull(clipboard.sharing?.writing).join()
		runCurrent()
	}

	/** The document stays editable during the wait. */
	@Test
	fun anEditMadeWhileQuittingWaitsForACopyIsAskedAbout() =
		runTest {
			val release = CompletableDeferred<Unit>()
			val clipboard = clipboardWriting(release)
			val fixture = AppControllerFixture(this, clipboard = clipboard)
			val save = DocumentSaveController(fixture.services)
			fixture.context = AppControllerFixture.contextFor(newBlankDocument())
			var exited = 0

			save.confirmExit { exited++ }
			runCurrent()
			assertTrue(fixture.argumentsOf("document.confirmExit").isEmpty(), "probe: there was nothing to ask about yet")
			edit(fixture)
			letTheCopyLand(release, clipboard)

			assertEquals(0, exited)
			assertIs<DirtyDocumentPrompt>(fixture.argumentsOf("document.confirmExit").single()).discard()
			assertEquals(1, exited)
		}

	/** Don't Save answers for the edits there were then: asked once for them, and again for any made since. */
	@Test
	fun dontSaveIsAskedAgainOnlyForLaterEdits() =
		runTest {
			for (editsLater in listOf(false, true)) {
				val release = CompletableDeferred<Unit>()
				val clipboard = clipboardWriting(release)
				val fixture = AppControllerFixture(this, clipboard = clipboard)
				val save = DocumentSaveController(fixture.services)
				openADirtyDocument(fixture)
				var exited = 0

				save.confirmExit { exited++ }
				assertIs<DirtyDocumentPrompt>(fixture.argumentsOf("document.confirmExit").single(), "the question comes before the wait").discard()
				runCurrent()
				assertEquals(0, exited, "probe: the copy is still being written")

				if (editsLater) {
					edit(fixture)
				}

				letTheCopyLand(release, clipboard)
				assertEquals(if (editsLater) 0 to 2 else 1 to 1, exited to fixture.argumentsOf("document.confirmExit").size, "edited later: $editsLater")
			}
		}

	@Test
	fun aSaveBegunWhileQuittingWaitsForACopyIsWaitedForToo() =
		runTest {
			val release = CompletableDeferred<Unit>()
			val clipboard = clipboardWriting(release)
			val fixture = AppControllerFixture(this, clipboard = clipboard)
			val save = DocumentSaveController(fixture.services)
			fixture.context = AppControllerFixture.contextFor(newBlankDocument())
			val file = assertNotNull(fixture.context.file)
			var exited = 0

			save.confirmExit { exited++ }
			runCurrent()
			val writing = CompletableDeferred<Boolean>()
			file.saveJob = writing
			file.saving = true
			letTheCopyLand(release, clipboard)
			assertEquals(0, exited)

			file.saving = false
			writing.complete(true)
			runCurrent()
			assertEquals(1, exited)
		}

	@Test
	fun aCleanQuitWaitsForARunningExport() =
		runTest {
			val fixture = AppControllerFixture(this)
			val save = DocumentSaveController(fixture.services)
			fixture.context = AppControllerFixture.contextFor(newBlankDocument())
			val exportRelease = CompletableDeferred<Unit>()
			fixture.services.modelExports.tryStart(this) { exportRelease.await() }
			var exited = 0

			save.confirmExit { exited++ }
			runCurrent()
			assertEquals(0, exited)

			exportRelease.complete(Unit)
			runCurrent()
			assertEquals(1, exited)
		}
}