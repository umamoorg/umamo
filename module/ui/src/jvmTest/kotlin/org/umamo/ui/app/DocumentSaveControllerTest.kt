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
 * Pins the unsaved-changes gate in front of a document replace and a quit.
 *
 * The case that matters most is the first.  The file commands register once and the exit guard installs
 * once, at launch, when no document is open - so a gate that remembered the document it was made with
 * would find nothing to ask about for the rest of the run, and Ctrl+O would replace a dirty document with
 * no prompt at all while the File menu's own row asked correctly.  The controller reads the document that
 * is open NOW, and that is what these hold it to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DocumentSaveControllerTest {
	/**
	 * Opens a new document in [fixture] and edits it, so it has changes to lose.
	 *
	 * @param AppControllerFixture fixture The fixture whose open document is replaced.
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
			// Made with no document open, as the app makes it at launch.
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

			// A document that opened read-only can be edited but never saved, so its prompt is discard-or-cancel.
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

			// Nothing disables the export commands while the prompt is up.
			val exportRelease = CompletableDeferred<Unit>()
			assertTrue(fixture.services.modelExports.tryStart(this) { exportRelease.await() })
			prompt.discard()
			runCurrent()
			assertEquals(0, exited, "Don't Save does not end the process under a running export")

			exportRelease.complete(Unit)
			runCurrent()
			assertEquals(1, exited, "the export landed, so the quit goes on")
		}

	/** A copy for the other editors, whose art is read until [release] completes. */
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

			// Nothing disables the export commands meanwhile.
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