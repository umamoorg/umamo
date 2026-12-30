package org.umamo.ui.workspace.commands

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.DocumentKey
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.interop.diffPuppetModels
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.ClipboardFiles
import org.umamo.ui.model.clipboard.ClipboardIndex
import org.umamo.ui.model.clipboard.ClipboardSharing
import org.umamo.ui.model.clipboard.CopiedKind
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.PasteRunState
import org.umamo.ui.model.clipboard.artworkPuppet
import org.umamo.ui.model.clipboard.pasteHost
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.model.clipboard.readCopyLauncher
import org.umamo.ui.model.clipboard.solidArt
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.progress.ProgressTracker
import org.umamo.ui.transform.StructureTestRig
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import org.umamo.ui.workspace.spaces.keyformsheet.SheetKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies cross-window Cut, Copy, and Paste over a shared clipboard. */
class SharedClipboardCommandsTest {
	private val rig = StructureTestRig
	private val fileSystem = FakeFileSystem()
	private val hat = SelectionTarget.Drawable(DrawableId("hat"))
	private val arm = SelectionTarget.Drawable(DrawableId("arm"))

	/** Test editor window hovering a viewport. */
	private inner class Window(private val scope: TestScope, val session: EditorSession, private val art: SourceArtRasters = SourceArtRasters { null }, shares: Boolean = true) {
		private val files = ClipboardFiles(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()))
		val clipboard = EditorClipboard(if (shares) ClipboardSharing(files, scope, scope.testScheduler.timeSource, StandardTestDispatcher(scope.testScheduler)) else null)
		val progress = ProgressTracker()
		var hovered = HoveredSurface("viewport", SpaceKind.Viewport2D)
		private val runState = PasteRunState()
		val commands =
			CommandRegistry().apply {
				val routing = CommandRouting({ hovered }, { null })
				val pasteObjects = pasteObjectsLauncher(pasteHost(session, scope, art), clipboard, runState)
				val readCopy = if (shares) readCopyLauncher(session, clipboard, runState, scope, progress) else null
				registerAll(clipboardCommands(session, SessionAvailability(session), clipboard, ScrubCancelController(), routing, KeyformSheetViews(), art, pasteObjects, readCopy))
			}

		fun canPaste(argument: Any? = null): Boolean = assertNotNull(commands["edit.paste"]).isAvailable(argument)

		fun lastNotice(): String? = session.notice.value?.messageKey

		/** Advances the test scheduler and joins all launched jobs. */
		suspend fun settle() {
			scope.testScheduler.advanceUntilIdle()
			scope.coroutineContext.job.children.forEach { child -> child.join() }
		}

		suspend fun run(command: String, argument: Any? = null) {
			assertTrue(commands.invoke(command, argument), command)
			settle()
		}
	}

	private fun TestScope.artWindow(path: String, vararg drawables: String): Window = Window(this, EditorSession(artworkPuppet(path, *drawables)), artOf(path))

	/** Solid-color source art rasters keyed by [path]. */
	private fun artOf(path: String) = SourceArtRasters { tileId -> if (tileId.raw.startsWith("art-0/")) solidArt(path.hashCode().toByte()) else null }

	private fun EditorSession.select(vararg targets: SelectionTarget) = setSelection(Selection(targets.toSet(), targets.last()))

	private fun drawablesIn(model: PuppetModel): List<String> = model.drawables.map { drawable -> drawable.id.raw }

	@Test
	fun whatIsCopiedInOneWindowIsPastedInTheOther() =
		runTest {
			val there = artWindow("/there.psd", "arm", "leg")
			val here = artWindow("/here.psd", "hat")
			val before = here.session.model.value
			val stepsBefore = here.session.historyView.value.steps.size
			assertFalse(here.canPaste())

			there.session.select(arm)
			there.run("edit.copy")
			here.clipboard.lookForNewerCopy()
			assertTrue(here.canPaste())
			here.run("edit.paste")

			assertEquals(listOf("hat", "arm"), drawablesIn(here.session.model.value))
			assertEquals("notice.clipboard.pasted", here.lastNotice())
			assertEquals(stepsBefore + 1, here.session.historyView.value.steps.size)
			assertEquals(2, here.session.model.value.atlas.tiles.size, "with its art")

			here.run("edit.paste")
			assertEquals(listOf("hat", "arm", "arm_001"), drawablesIn(here.session.model.value))
			assertEquals(2, here.session.model.value.atlas.tiles.size, "which is there already")

			here.session.undo()
			here.session.undo()
			assertSame(before, here.session.model.value)
		}

	/** Cut writes to the shared clipboard before removing the objects. */
	@Test
	fun whatIsCutInOneWindowIsPastedInTheOther() =
		runTest {
			val there = artWindow("/there.psd", "arm", "leg")
			val here = artWindow("/here.psd", "hat")

			there.session.select(arm)
			there.run("edit.cut")
			assertEquals(listOf("leg"), drawablesIn(there.session.model.value))
			here.clipboard.lookForNewerCopy()
			here.run("edit.paste")

			assertEquals(listOf("hat", "arm"), drawablesIn(here.session.model.value))
		}

	/** Pasting through the shared file matches pasting from memory, including tile ids. */
	@Test
	fun aPasteThroughTheFileIsTheSameAsOneFromMemory() =
		runTest {
			val there = artWindow("/there.psd", "arm", "leg")
			val throughFile = artWindow("/here.psd", "hat")
			val fromMemory = artWindow("/here.psd", "hat")

			there.session.select(SelectionTarget.Drawable(DrawableId("leg")), arm)
			there.run("edit.copy")
			throughFile.clipboard.lookForNewerCopy()
			throughFile.run("edit.paste")
			fromMemory.clipboard.content = there.clipboard.content
			fromMemory.run("edit.paste")

			val pasted = throughFile.session.model.value
			assertTrue(diffPuppetModels(pasted, fromMemory.session.model.value).isEmpty, "${diffPuppetModels(pasted, fromMemory.session.model.value)}")
			assertEquals(fromMemory.session.model.value.atlas, pasted.atlas)
			assertEquals(fromMemory.session.selection.value, throughFile.session.selection.value)

			// Both paths share the same tile identity.
			throughFile.clipboard.content = there.clipboard.content
			throughFile.run("edit.paste")
			assertSame(pasted.atlas, throughFile.session.model.value.atlas)
		}

	/** Availability for an unread file copy matches the corresponding in-memory copy kind. */
	@Test
	fun pasteIsGrayByTheKindOfWhatWasCopied() =
		runTest {
			val rows = Selection(setOf(rig.drawable("left")), rig.drawable("left"))
			val sessions =
				mapOf(
					"objects, one selected" to EditorSession(rig.model()).apply { select(rig.drawable("left")) },
					"objects, none selected" to EditorSession(rig.model()),
					"bones" to
						EditorSession(rig.model()).apply {
							select(rig.deformer(rig.hand))
							setMode(EditorMode.Edit)
						},
					"meshes" to
						EditorSession(rig.model()).apply {
							select(rig.drawable("left"))
							setMode(EditorMode.Edit)
						},
					"poses" to
						EditorSession(rig.model()).apply {
							select(rig.deformer(rig.hand))
							setMode(EditorMode.Pose)
						},
				)

			/** Availability for [kind] with no argument and on an Outliner row. */
			fun appliesTo(kind: CopiedKind): Map<String, Pair<Boolean, Boolean>> =
				sessions.mapValues { (_, session) ->
					val window = Window(this, session)
					window.clipboard.content = ClipboardContent.InFile(ClipboardIndex("00", kind))

					window.canPaste() to window.canPaste(rows)
				}

			val nowhere = false to false
			val anywhere = true to true
			assertEquals(mapOf("objects, one selected" to anywhere, "objects, none selected" to anywhere, "bones" to nowhere, "meshes" to nowhere, "poses" to nowhere), appliesTo(CopiedKind.Objects))
			assertEquals(mapOf("objects, one selected" to anywhere, "objects, none selected" to anywhere, "bones" to (true to false), "meshes" to nowhere, "poses" to nowhere), appliesTo(CopiedKind.Bones))
			assertEquals(mapOf("objects, one selected" to anywhere, "objects, none selected" to (false to true), "bones" to nowhere, "meshes" to nowhere, "poses" to anywhere), appliesTo(CopiedKind.Keys))
			assertEquals(mapOf("objects, one selected" to nowhere, "objects, none selected" to nowhere, "bones" to nowhere, "meshes" to (true to false), "poses" to nowhere), appliesTo(CopiedKind.Vertices))
		}

	@Test
	fun bonesOfTheOtherWindowJoinTheOnesBeingEdited() =
		runTest {
			val there = Window(this, EditorSession(rig.model()).apply { select(rig.deformer(rig.hand)) })
			val here =
				Window(
					this,
					EditorSession(rig.model()).apply {
						select(rig.deformer(rig.arm))
						setMode(EditorMode.Edit)
					},
				)

			there.run("edit.copy")
			here.clipboard.lookForNewerCopy()
			here.run("edit.paste")

			assertEquals(rig.boneIds.size + 1, here.session.model.value.deformers.count { deformer -> deformer.id !in rig.warpIds })
			assertEquals(2, here.session.meshSelection.value.boneIds.size)
		}

	/** Rig window with [targets] selected in [mode]. */
	private fun TestScope.rigWindow(vararg targets: SelectionTarget, mode: EditorMode = EditorMode.Object): Window =
		Window(
			this,
			rig.sessionSelecting(*targets).apply {
				setMode(mode)
				assertEquals(mode, this.mode.value, "probe: the rig can be in $mode")
			},
		)

	/** Copies a key from the right drawable's shape track via a [SheetKeys] payload. */
	private suspend fun TestScope.copyAKeyElsewhere(): ClipboardContent {
		val there = rigWindow(rig.drawable("right"))
		there.run("edit.copy", SheetKeys(listOf(Triple(KeyformTrackRef.Geometry(KeyformOwner.Drawable(DrawableId("right"))), rig.model().parameters.single(), 1))))

		return assertIs<ClipboardContent.Keys>(there.clipboard.content)
	}

	/** Copies all vertices of the left drawable in a separate window. */
	private suspend fun TestScope.copyVerticesElsewhere(): ClipboardContent {
		val there = rigWindow(rig.drawable("left"), mode = EditorMode.Edit)
		val owner = ElementOwner.Drawable(DrawableId("left"))
		there.session.setMeshSelection(there.session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2)))))
		there.run("edit.copy")

		return assertIs<ClipboardContent.Vertices>(there.clipboard.content)
	}

	/** Asserts that pasting from the shared file matches pasting [copied] from memory. */
	private suspend fun TestScope.assertPastesTheSame(copied: ClipboardContent, argument: Any? = null, window: TestScope.() -> Window) {
		val throughFile = window().apply { clipboard.lookForNewerCopy() }
		val fromMemory = window().apply { clipboard.content = copied }
		val before = throughFile.session.model.value
		assertIs<ClipboardContent.InFile>(throughFile.clipboard.content, "probe: it has not been read")

		throughFile.run("edit.paste", argument)
		fromMemory.run("edit.paste", argument)

		val pasted = throughFile.session.model.value
		assertFalse(diffPuppetModels(before, pasted).isEmpty, "probe: something was pasted")
		assertTrue(diffPuppetModels(pasted, fromMemory.session.model.value).isEmpty, "${diffPuppetModels(pasted, fromMemory.session.model.value)}")
		assertEquals(fromMemory.lastNotice(), throughFile.lastNotice())
	}

	/** Cross-document keys paste onto the target window's selected objects. */
	@Test
	fun keysOfTheOtherWindowGoToTheSelectedObjects() =
		runTest {
			val copied = copyAKeyElsewhere()

			assertPastesTheSame(copied) { rigWindow(rig.drawable("left")) }
			assertPastesTheSame(copied) { rigWindow(rig.drawable("left"), rig.drawable("right")) }
			assertPastesTheSame(copied, Selection(setOf(rig.drawable("left")), rig.drawable("left"))) { rigWindow() }

			val nothingSelected = rigWindow().apply { clipboard.lookForNewerCopy() }
			assertFalse(nothingSelected.canPaste(), "there is nothing to put them on")
			nothingSelected.session.select(rig.drawable("left"))
			assertTrue(nothingSelected.canPaste())
		}

	@Test
	fun verticesOfTheOtherWindowGoIntoTheActiveMesh() =
		runTest {
			val copied = copyVerticesElsewhere()

			assertPastesTheSame(copied) { rigWindow(rig.drawable("left"), mode = EditorMode.Edit) }
			assertPastesTheSame(copied) { rigWindow(rig.drawable("right"), mode = EditorMode.Edit) }
		}

	/** Keys go to the objects selected when Paste was pressed, so clearing the selection during the read costs nothing. */
	@Test
	fun keysGoToWhatWasSelectedWhenPasteWasPressed() =
		runTest {
			copyAKeyElsewhere()
			val onceSelected = rigWindow(rig.drawable("left")).apply { clipboard.lookForNewerCopy() }
			val stillSelected = rigWindow(rig.drawable("left")).apply { clipboard.lookForNewerCopy() }
			val before = onceSelected.session.model.value

			onceSelected.commands.invoke("edit.paste")
			onceSelected.session.setSelection(Selection())
			onceSelected.settle()
			stillSelected.run("edit.paste")

			assertFalse(diffPuppetModels(before, stillSelected.session.model.value).isEmpty, "probe: something was pasted")
			assertTrue(diffPuppetModels(onceSelected.session.model.value, stillSelected.session.model.value).isEmpty)
			assertEquals("notice.clipboard.pastedKeys", onceSelected.lastNotice())
		}

	/** The pointer says what Paste acts on when it is pressed, and not again once the copy has been read. */
	@Test
	fun thePointerMovingOverASheetDuringTheReadDoesNotEndThePaste() =
		runTest {
			val overSheet = HoveredSurface("sheet", SpaceKind.KeyformSheet)
			val copies =
				listOf<Pair<SelectionTarget, suspend () -> Unit>>(
					rig.drawable("left") to { copyVerticesElsewhere() },
					rig.deformer(rig.arm) to { rigWindow(rig.deformer(rig.hand)).run("edit.copy") },
				)

			for ((target, copy) in copies) {
				copy()
				val window = rigWindow(target, mode = EditorMode.Edit).apply { clipboard.lookForNewerCopy() }
				val before = window.session.model.value
				window.hovered = overSheet
				assertFalse(window.canPaste(), "probe: over a sheet Paste is for keys")
				window.hovered = HoveredSurface("viewport", SpaceKind.Viewport2D)

				window.commands.invoke("edit.paste")
				window.hovered = overSheet
				window.settle()

				assertNotEquals(before, window.session.model.value, "$target: ${window.lastNotice()}")
			}
		}

	/** A mode switch during an async read aborts the paste because key and vertex paste modes differ. */
	@Test
	fun keysAndVerticesAreNotPastedInAModeThatDoesNotEditThem() =
		runTest {
			val left = rig.drawable("left")

			for ((copy, here, other) in listOf<Triple<suspend () -> ClipboardContent, EditorMode, EditorMode>>(
				Triple({ copyAKeyElsewhere() }, EditorMode.Object, EditorMode.Edit),
				Triple({ copyVerticesElsewhere() }, EditorMode.Edit, EditorMode.Object),
			)) {
				copy()
				val window = rigWindow(left, mode = here).apply { clipboard.lookForNewerCopy() }
				val before = window.session.model.value

				window.commands.invoke("edit.paste")
				window.session.setMode(other)
				window.settle()

				assertSame(before, window.session.model.value, "from $here to $other")
				assertEquals("notice.clipboard.superseded", window.lastNotice())
				window.session.setMode(here)
				window.run("edit.paste")
				assertNotEquals(before, window.session.model.value, "what was read is kept, and can still be pasted")
			}
		}

	/** Editor window that has detected a newer file copy but not read it yet. */
	private suspend fun TestScope.withACopyToRead(session: EditorSession = EditorSession(artworkPuppet("/here.psd", "hat"))): Window {
		val there = artWindow("/there.psd", "arm")
		there.session.select(arm)
		there.run("edit.copy")

		return Window(this, session, artOf("/here.psd")).apply { clipboard.lookForNewerCopy() }
	}

	/** Ignores overlapping paste requests while the first file read is in progress. */
	@Test
	fun aSecondPasteWhileTheFirstIsBeingReadIsIgnored() =
		runTest {
			val here = withACopyToRead()

			here.commands.invoke("edit.paste")
			assertEquals(listOf(ProgressLabels.CLIPBOARD_READING), here.progress.tasks.value.map { task -> task.labelKey })
			here.commands.invoke("edit.paste")
			assertEquals(1, here.progress.tasks.value.size, "nor is it read twice")
			here.settle()

			assertEquals(listOf("hat", "arm"), drawablesIn(here.session.model.value))
			assertTrue(here.progress.tasks.value.isEmpty())
			here.run("edit.paste")
			assertEquals(listOf("hat", "arm", "arm_001"), drawablesIn(here.session.model.value), "the next one is not")
		}

	@Test
	fun aModeBegunDuringTheReadEndsThePaste() =
		runTest {
			val here = withACopyToRead()
			here.session.select(hat)
			val before = here.session.model.value

			here.commands.invoke("edit.paste")
			here.session.setMode(EditorMode.Edit)
			here.settle()

			assertSame(before, here.session.model.value)
			assertEquals("notice.clipboard.superseded", here.lastNotice())

			here.session.setMode(EditorMode.Object)
			here.run("edit.paste")
			assertNotEquals(before, here.session.model.value, "what was read is kept, and can still be pasted")
		}

	/** A row-targeted paste aborts if Edit mode starts during the read, since rows represent objects. */
	@Test
	fun aPasteOnARowEndsWhenItsBonesAreEditedDuringTheRead() =
		runTest {
			val there = Window(this, EditorSession(rig.model()).apply { select(rig.deformer(rig.hand)) })
			val here = Window(this, EditorSession(rig.model()).apply { select(rig.deformer(rig.arm)) })
			there.run("edit.copy")
			here.clipboard.lookForNewerCopy()
			val before = here.session.model.value

			here.commands.invoke("edit.paste", Selection(setOf(rig.deformer(rig.spin)), rig.deformer(rig.spin)))
			here.session.setMode(EditorMode.Edit)
			here.settle()

			assertSame(before, here.session.model.value)
			assertEquals("notice.clipboard.superseded", here.lastNotice())
		}

	/** Target selection is captured when Paste is invoked, not when the read completes. */
	@Test
	fun theCopyGoesToWhatWasSelectedWhenPasteWasPressed() =
		runTest {
			val body = PartId("body")
			val puppet = artworkPuppet("/here.psd", "hat").let { model -> model.copy(parts = listOf(Part(body, "Body", children = emptyList())), rootChildren = model.rootChildren + OrgChild.Part(body)) }
			val here = withACopyToRead(EditorSession(puppet))

			here.session.select(SelectionTarget.Part(body))
			here.commands.invoke("edit.paste")
			here.session.select(hat)
			here.settle()
			assertEquals(listOf<OrgChild>(OrgChild.Drawable(DrawableId("arm"))), here.session.model.value.partById.getValue(body).children)

			val onARow = withACopyToRead(EditorSession(puppet))
			onARow.session.select(hat)
			onARow.run("edit.paste", Selection(setOf(SelectionTarget.Part(body)), SelectionTarget.Part(body)))
			assertEquals(1, onARow.session.model.value.partById.getValue(body).children.size, "and to the row it was picked on")
		}

	@Test
	fun aCopyThatCannotBeReadSaysSoAndPastesNothing() =
		runTest {
			val here = withACopyToRead()
			val before = here.session.model.value
			val document = fileSystem.list("/cache".toPath()).single { path -> path.name.endsWith(".uma") }
			val whole = fileSystem.read(document) { readByteString() }
			fileSystem.write(document) { writeUtf8("damaged") }

			here.run("edit.paste")

			assertSame(before, here.session.model.value)
			assertEquals("notice.clipboard.unreadableCopy", here.lastNotice())
			assertTrue(here.progress.tasks.value.isEmpty())

			// Simulate the file finishing its write after the failed read.
			fileSystem.write(document) { write(whole) }
			assertTrue(here.canPaste())
			here.run("edit.paste")
			assertEquals(listOf("hat", "arm"), drawablesIn(here.session.model.value))
		}

	@Test
	fun anEditorWithoutASharedClipboardCopiesAndPastesByItself() =
		runTest {
			val alone = Window(this, EditorSession(rig.model()).apply { select(rig.drawable("left")) }, shares = false)

			alone.run("edit.copy")
			alone.clipboard.lookForNewerCopy()
			alone.run("edit.paste")

			assertEquals(rig.drawableIds.size + 1, alone.session.model.value.drawables.size)
			assertFalse(fileSystem.exists("/cache".toPath()))
		}
}