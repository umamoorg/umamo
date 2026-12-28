package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.rename
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.help.ProjectInfo
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.workspace.AreaCameraHub
import org.umamo.ui.workspace.AreaOverlayHub
import org.umamo.ui.workspace.AreaToolbarHub
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.ViewportChromeState
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.SplitterDragCancelController
import org.umamo.ui.workspace.layout.WorkspaceLayoutController
import org.umamo.ui.workspace.layout.defaultLayout
import org.umamo.ui.workspace.operationstrip.OperationStripState
import org.umamo.ui.workspace.rowdrag.RowDragCancelController
import org.umamo.ui.workspace.sidebar.AreaSidebarHub
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins every command table's contents AND the order the shell registers them in.
 *
 * Two things ride on this.  A command silently dropped by a refactor is otherwise invisible until a user
 * reaches for it - a menu row, a palette entry, or a chord that does nothing at all - because nothing else
 * in the tree enumerates the tables.  And [CommandRegistry] is insertion-ordered, which the command palette
 * shows verbatim for a blank query, so the order here IS the order the user reads; a regrouping that
 * shuffles it should be a deliberate edit to these lists, not a surprise.
 *
 * Every builder takes its collaborators as plain values and resolves the rest at dispatch time, so a
 * table builds with no document, no renderer, and no composition - which is what makes this test
 * possible at all.
 */
class CommandTableOrderTest {
	private fun overlays(): ShellOverlayState = ShellOverlayState()

	private fun workspaces(): WorkspaceLayoutController = WorkspaceLayoutController(defaultLayout()) {}

	private fun routing(): CommandRouting = CommandRouting { null }

	/** The shell-chrome table: overlay toggles, the project links, the drag cancels, workspace tab navigation. */
	@Test
	fun chromeTableIsComplete() {
		val commands =
			chromeCommands(
				overlays(),
				AreaDragController(),
				SplitterDragCancelController(),
				RowDragCancelController(),
				workspaces(),
			) {}
		assertEquals(
			listOf(
				"palette.toggle",
				"area.dragCancel",
				"row.dragCancel",
				"edit.preferences",
				"help.credits",
				"help.about",
				"help.quickSetup",
				"help.sourceCode",
				"help.webSite",
				"help.documentation",
				"workspace.prev",
				"workspace.next",
			),
			commands.map { command -> command.id },
		)
	}

	/** The workspace-management and document-report tables, in the order the shell concatenates them. */
	@Test
	fun workspaceAndDocumentTablesAreComplete() {
		val commands = workspaceCommands(workspaces(), overlays()) { fixtureWorkspaceNames() } + documentCommands(overlays())
		assertEquals(
			listOf(
				"workspace.new",
				"workspace.reset",
				"workspace.rename",
				"workspace.duplicate",
				"workspace.delete",
				"workspace.applyLayout",
				"workspace.appendWorkspace",
				"document.openFailed",
				"document.confirmReplace",
				"document.confirmExit",
				"document.exportReport",
				"document.repackReport",
				"document.exportOptions",
				"document.confirm",
				"document.alert",
			),
			commands.map { command -> command.id },
		)
	}

	/**
	 * The viewport navigation table, the context-aware frame command, and the overlay toggles.  Built with no
	 * render service, which only flips the availability gate - the tables themselves are the same either way.
	 */
	@Test
	fun viewTablesAreComplete() {
		val commands = viewCommands(AreaCameraHub(), routing(), viewportPresent = false)
		assertEquals(
			listOf(
				"view.fit",
				"view.zoomActualSize",
				"view.zoomIn",
				"view.zoomOut",
				"view.zoomInCoarse",
				"view.zoomOutCoarse",
				"view.zoomRegion",
				"view.frameSelected",
			),
			commands.map { command -> command.id },
		)
		assertEquals(listOf("frame.all"), frameCommands(CommandRegistry(), routing()).map { command -> command.id })
		assertEquals(
			listOf(
				"view.overlay.all",
				"view.overlay.grid",
				"view.overlay.axes",
				"view.overlay.cursor",
				"view.overlay.info",
				"view.overlay.selectionTint",
				"view.overlay.warps",
				"view.overlay.bones",
				"view.overlay.boneEnvelopes",
				"view.overlay.wireframe",
				"view.overlay.wireframeCulling",
				"view.overlay.weights",
				"view.overlay.weightWarnings",
				"view.overlay.dimBackFacing",
			),
			overlayCommands(AreaOverlayHub(), routing(), viewportPresent = false).map { command -> command.id },
		)
	}

	/** The selection-clear and editor-mode table. */
	@Test
	fun modeTableIsComplete() {
		assertEquals(
			listOf("select.clear", "mode.toggleEdit", "mode.togglePose", "mode.object", "mode.edit", "mode.pose"),
			modeCommands(null, null).map { command -> command.id },
		)
	}

	/**
	 * The document-scoped groups in the order the shell concatenates them - by far the largest set, and
	 * the one a split most easily loses a command from.  The eight proportional-falloff commands are
	 * appended by a loop over the enum, so they trail their group's hand-written pair.
	 */
	@Test
	fun sessionTablesAreComplete() {
		val availability = SessionAvailability(null)
		val routing = routing()
		val sheets = KeyformSheetViews()
		val commands =
			historyCommands(null, availability, OperationStripState()) +
				clipboardCommands(null, availability, EditorClipboard(), ScrubCancelController(), routing, sheets, null, null) +
				objectCommands(null, null, availability) +
				transformCommands(null, routing, availability) +
				selectCommands(null, routing, sheets, availability) +
				snapCommands(null, routing, availability, AreaOverlayHub()) +
				uvCommands(null, routing, availability) +
				topologyCommands(null, routing, availability) +
				meshGenerationCommands(availability, routing, null, null) +
				latticeCommands(null, routing, availability) +
				addCommands(null, routing, availability) +
				boneCommands(null, routing, availability) +
				structureCommands(null, routing) +
				vertexGroupCommands(null, routing) +
				proportionalCommands(null, availability) +
				displayCommands(null, availability) +
				atlasCommands(availability, routing, null)
		assertEquals(
			listOf(
				"edit.undo",
				"edit.redo",
				"edit.adjustLastOperation",
				"edit.cut",
				"edit.copy",
				"edit.paste",
				"object.toggleVisibility",
				"object.hideUnselected",
				"object.unhideAll",
				"outliner.selectHierarchy",
				"mesh.grab",
				"mesh.rotate",
				"mesh.scale",
				"mesh.modalCancel",
				"mesh.toShape.cylinder",
				"mesh.toShape.sphere",
				"mesh.selectMode.vertex",
				"mesh.selectMode.edge",
				"mesh.selectMode.face",
				"select.all",
				"select.invert",
				"select.all.parts",
				"select.all.drawables",
				"select.all.warps",
				"select.all.rotations",
				"select.invert.parts",
				"select.invert.drawables",
				"select.invert.warps",
				"select.invert.rotations",
				"mesh.boxSelect",
				"mesh.circleSelect",
				"mesh.circleSelect.grow",
				"mesh.circleSelect.shrink",
				"mesh.selectLinkedAtCursor",
				"mesh.selectLinked",
				"edit.switchObjectUnderCursor",
				"transform.pivotPie",
				"transform.pivot.median",
				"transform.pivot.individual",
				"transform.pivot.active",
				"transform.pivot.cursor",
				"snap.pie",
				"snap.cursorToWorldOrigin",
				"snap.cursorToGrid",
				"snap.cursorToSelected",
				"snap.cursorToActive",
				"snap.selectionToGrid",
				"snap.selectionToCursor",
				"snap.selectionToCursorOffset",
				"snap.selectionToActive",
				"uv.mirrorU",
				"uv.mirrorV",
				"uv.snap.selectionToPixels",
				"uv.snap.selectionToCursor",
				"uv.snap.selectionToCursorOffset",
				"uv.snap.selectionToGrid",
				"uv.snap.cursorToPixels",
				"uv.snap.cursorToSelected",
				"uv.snap.cursorToGrid",
				"uv.page.next",
				"uv.page.previous",
				"uv.page.followSelection",
				"uv.pinPlacement",
				"uv.unpinPlacement",
				"mesh.duplicate",
				"mesh.extrude",
				"mesh.merge",
				"mesh.merge.atCenter",
				"mesh.merge.atFirst",
				"mesh.merge.atLast",
				"mesh.rip",
				"mesh.connect",
				"mesh.vertexSlide",
				"mesh.generateFromArt",
				"mesh.generateQuad",
				"lattice.subdivide",
				"object.add",
				"deformer.addBone",
				"deformer.addWarp",
				"bone.addAngleParameter",
				"bone.flipNames",
				"bone.autoNameSides",
				"bone.envelopeRadius",
				"bone.envelopeFalloff",
				"object.delete",
				"object.parent",
				"object.setParent",
				"object.bindAutomatic",
				"object.bindEnvelope",
				"object.bindEmpty",
				"object.clearParent",
				"vertexGroup.pie",
				"vertexGroup.assign",
				"vertexGroup.removeFrom",
				"vertexGroup.select",
				"vertexGroup.deselect",
				"vertexGroup.removeFromAll",
				"weights.automatic",
				"weights.normalizeAll",
				"weights.normalize",
				"weights.invert",
				"weights.clean",
				"weights.quantize",
				"weights.levels",
				"weights.smooth",
				"weights.limitTotal",
				"weights.selectOverLimit",
				"vertexGroup.lockAll",
				"vertexGroup.unlockAll",
				"vertexGroup.invertLocks",
				"vertexGroup.removeAll",
				"weights.normalizeVertex",
				"weights.copyVertex",
				"mesh.proportional.toggle",
				"mesh.proportional.connectedToggle",
				"mesh.proportional.falloff.smooth",
				"mesh.proportional.falloff.sphere",
				"mesh.proportional.falloff.root",
				"mesh.proportional.falloff.inverseSquare",
				"mesh.proportional.falloff.sharp",
				"mesh.proportional.falloff.linear",
				"mesh.proportional.falloff.constant",
				"mesh.proportional.falloff.random",
				"document.toggleSourceArtworkDisplay",
				"document.repackAtlas",
			),
			commands.map { command -> command.id },
		)
	}

	/**
	 * The workspace layout's file table and the log table, in the order the settings-backed shell
	 * concatenates them.  Their actions are plain lambdas, so the tables build with no picker and no settings.
	 */
	@Test
	fun workspaceFileAndLogTablesAreComplete() {
		val commands = workspaceFileCommands({}, {}, {}) + logCommands {}
		assertEquals(listOf("workspace.import", "workspace.exportThis", "workspace.exportAll", "logs.export"), commands.map { command -> command.id })
	}

	/**
	 * Open Log Folder is a table of its own, registered by the app only when its host can show a folder, and its handler
	 * is the host's call and nothing else.
	 */
	@Test
	fun theLogFolderTableRunsTheHostsOpener() {
		var opened = 0
		val commands = logFolderCommands { opened++ }

		assertEquals(listOf("help.openLogFolder"), commands.map { command -> command.id })
		commands.single().handler.run(null)

		assertEquals(1, opened)
	}

	@Test
	fun theUpdateTableRunsTheCheck() {
		var checks = 0
		val commands = updateCommands { checks++ }

		assertEquals(listOf("help.checkForUpdates"), commands.map { command -> command.id })
		commands.single().handler.run(null)

		assertEquals(1, checks)
	}

	/** The sidebar tab commands, which step the hovered area's sidebar. */
	@Test
	fun sidebarTableIsComplete() {
		assertEquals(
			listOf("view.sidebar.nextTab", "view.sidebar.previousTab"),
			sidebarCommands(AreaSidebarHub(), routing()).map { command -> command.id },
		)
	}

	/** The viewport chrome toggles, which flip the hovered viewport's own toolbar and sidebar. */
	@Test
	fun viewportChromeTableIsComplete() {
		assertEquals(
			listOf("view.toggleToolbar", "view.toggleSidebar"),
			viewportChromeCommands(AreaToolbarHub(), AreaSidebarHub(), routing()) { ViewportChromeState() }.map { command -> command.id },
		)
	}

	/**
	 * The app-registered file tables.  Their actions are plain lambdas, which is what lets a commonMain test
	 * build them at all - the document layer they actually call into is jvmAndroidMain.
	 */
	@Test
	fun fileTablesAreComplete() {
		val commands = fileCommands({}, {}, {}, {}, { true }, {}, {}, {}, { emptyList() }, {})
		assertEquals(
			listOf("file.new", "file.open", "file.openPath", "file.save", "file.saveAs", "file.importCmo3", "file.importMoc3", "file.exit"),
			commands.map { command -> command.id },
		)
		assertEquals(
			listOf("file.exportCmo3", "file.exportMoc3"),
			fileExportCommands({ true }, {}, {}).map { command -> command.id },
		)
		assertEquals(
			listOf("file.importArtwork", "document.reloadArtwork", "sources.relink", "sources.matchAutomatically", "sources.replaceArtwork", "sources.deleteArt", "sources.ignoreLayer"),
			fileArtworkCommands(routing()) { null }.map { command -> command.id },
		)
		assertEquals(listOf("file.exportImage"), fileImageExportCommands(routing()) { null }.map { command -> command.id })
	}

	/**
	 * Export Image hides itself while nothing can be captured (the collaborator is null) and asks LIVE; fired, it
	 * hands the export the 2D viewport the pointer last touched, and no area at all when that surface was
	 * anything else - never a viewport the pointer has left.
	 */
	@Test
	fun imageExportFollowsTheCollaboratorAndTheHoveredViewport() {
		var exportImage: ((String?) -> Unit)? = null
		var hovered = HoveredSurface("viewport-3", SpaceKind.Viewport2D)
		val command = fileImageExportCommands(CommandRouting { hovered }) { exportImage }.single()
		assertFalse(command.availability.isAvailable(), "nothing to capture with no renderer or document")

		val framedAreas = ArrayList<String?>()
		exportImage = { areaId -> framedAreas.add(areaId) }
		assertTrue(command.availability.isAvailable(), "the collaborator is queried per call, not sampled at registration")
		command.handler.run(null)
		hovered = HoveredSurface("outliner-1", SpaceKind.Outliner)
		command.handler.run(null)

		assertEquals(listOf("viewport-3", null), framedAreas)
	}

	/**
	 * Export hides itself when no puppet document is open, and asks LIVE rather than at registration - the
	 * palette must not offer an export that would no-op.
	 */
	@Test
	fun exportAvailabilityFollowsTheOpenDocument() {
		var exportable = false
		val export = fileExportCommands({ exportable }, {}, {}).first()
		assertFalse(export.availability.isAvailable(), "nothing to export with no document open")
		exportable = true
		assertTrue(export.availability.isAvailable(), "the tier is queried per call, not sampled at registration")
	}

	/**
	 * Opening a file by its path is argument-only: a recent file's row supplies the path, so the command
	 * has no title for the palette, passes a path through untouched, and ignores anything that is not one
	 * rather than opening a file nobody named.
	 */
	@Test
	fun openingByPathTakesThePathAsItsArgument() {
		val openedPaths = ArrayList<String>()
		val openPath = fileCommands({}, {}, {}, {}, { true }, {}, {}, { path -> openedPaths.add(path) }, { emptyList() }, {}).first { command -> command.id == "file.openPath" }

		assertNull(openPath.title, "nothing for the palette to offer without a path")
		openPath.handler.run("/rigs/hero.uma")
		openPath.handler.run(null)
		openPath.handler.run(42)

		assertEquals(listOf("/rigs/hero.uma"), openedPaths)
	}

	/**
	 * Open Recent's rows are the recent files, each under its file name and carrying its whole path, read each time
	 * they are asked for: the list changes with every open and save, and the table is registered once.
	 */
	@Test
	fun openRecentOffersTheRecentFilesByNameReadLive() {
		val recentFiles = ArrayList<String>()
		val openPath = fileCommands({}, {}, {}, {}, { true }, {}, {}, {}, { recentFiles }, {}).first { command -> command.id == "file.openPath" }
		val choices = checkNotNull(openPath.choices) { "file.openPath offers no choices" }

		assertEquals(emptyList(), choices.list())

		recentFiles.add("/rigs/hero.uma")
		recentFiles.add("C:\\rigs\\villain.cmo3")

		assertEquals(listOf("hero.uma" to "/rigs/hero.uma", "villain.cmo3" to "C:\\rigs\\villain.cmo3"), choices.list().map { choice -> choice.label to choice.argument })
	}

	/**
	 * Undo and Redo apply only while the stack has a step for them, read live - which is what grays their menu rows
	 * and keeps them out of the palette with nothing to undo.
	 */
	@Test
	fun undoAndRedoApplyOnlyWhileTheStackHasAStep() {
		// A session of its own over the fixture's model: the fixture's own session already holds the steps that set it up.
		val session = EditorSession(commandFixtureSession(EditorMode.Object).model.value)
		val history = historyCommands(session, SessionAvailability(session), OperationStripState()).associateBy { command -> command.id }
		val undo = history.getValue("edit.undo")
		val redo = history.getValue("edit.redo")

		assertFalse(undo.availability.isAvailable(), "a fresh document has nothing to take back")
		assertFalse(redo.availability.isAvailable())

		session.rename(SelectionTarget.Drawable(DrawableId("a")), "renamed")

		assertTrue(undo.availability.isAvailable())
		assertFalse(redo.availability.isAvailable())

		undo.handler.run(null)

		assertFalse(undo.availability.isAvailable())
		assertTrue(redo.availability.isAvailable())

		val closed = historyCommands(null, SessionAvailability(null), OperationStripState())
		assertTrue(closed.filter { command -> command.id != "edit.adjustLastOperation" }.none { command -> command.availability.isAvailable() }, "and neither applies with no document")
	}

	/** Each Help link command opens its own project URL, and nothing else, through the shell's opener. */
	@Test
	fun theHelpLinksOpenTheProjectUrls() {
		val openedUrls = ArrayList<String>()
		val commands =
			chromeCommands(overlays(), AreaDragController(), SplitterDragCancelController(), RowDragCancelController(), workspaces()) { url -> openedUrls.add(url) }

		for (commandId in listOf("help.sourceCode", "help.webSite", "help.documentation")) {
			commands.first { command -> command.id == commandId }.handler.run(null)
		}

		assertEquals(listOf(ProjectInfo.SOURCE_CODE_URL, ProjectInfo.WEB_SITE_URL, ProjectInfo.DOCUMENTATION_URL), openedUrls)
	}

	/**
	 * The artwork commands hide themselves while no document can take artwork (the collaborator is
	 * null), ask LIVE, and hand the handler the area its operation strip shows in - fired over the
	 * Sources panel, that is the last work surface the pointer touched, never the panel.  Reload also
	 * asks the collaborator whether any file can be read; relink, delete, and ignore carry their requests
	 * through, and ignore is argument-only, so it has no title for the palette.
	 *
	 * The import carries an optional one: with no payload it means "ask for a file", and with one it means
	 * "add these" - the way a drop reaches the same id.
	 */
	@Test
	fun artworkCommandsFollowTheCollaboratorAndTheStripArea() {
		var operations: ArtworkOperations? = null
		val routing = CommandRouting({ HoveredSurface("sources-1", SpaceKind.Sources) }, { HoveredSurface("area-7", SpaceKind.UvEditor) })
		val commands = fileArtworkCommands(routing) { operations }
		val add = commands.first { command -> command.id == "file.importArtwork" }
		val reload = commands.first { command -> command.id == "document.reloadArtwork" }
		val relink = commands.first { command -> command.id == "sources.relink" }
		val match = commands.first { command -> command.id == "sources.matchAutomatically" }
		val replace = commands.first { command -> command.id == "sources.replaceArtwork" }
		assertFalse(add.availability.isAvailable(), "no document to import artwork into")
		assertFalse(reload.availability.isAvailable())
		assertFalse(relink.availability.isAvailable())
		assertFalse(match.availability.isAvailable())
		assertFalse(replace.availability.isAvailable())
		var landedArea: String? = "untouched"
		var landedImport: ImportArtworkRequest? = null
		var landedRequest: RelinkRequest? = null
		var landedScope: ReloadScope? = null
		var landedReplace: ReplaceRequest? = null
		var deleted: DeleteArtRequest? = null
		var ignored: IgnoreLayerRequest? = null
		var matched = 0
		var canReload = false
		var canAddArtwork = true
		operations =
			ArtworkOperations(
				importArtwork = { request, areaId ->
					landedImport = request
					landedArea = areaId
				},
				reloadArtwork = { areaId, reloadScope ->
					landedArea = areaId
					landedScope = reloadScope
				},
				relinkArtwork = { request, areaId ->
					landedRequest = request
					landedArea = areaId
				},
				matchArtwork = { areaId ->
					matched++
					landedArea = areaId
				},
				replaceArtwork = { request, areaId ->
					landedReplace = request
					landedArea = areaId
				},
				deleteArt = { request -> deleted = request },
				ignoreLayer = { request -> ignored = request },
				canReload = { canReload },
				canAddArtwork = { canAddArtwork },
			)
		assertTrue(add.availability.isAvailable(), "the collaborator is queried per call")
		canAddArtwork = false
		assertFalse(add.availability.isAvailable(), "a document that cannot take artwork turns the add away, which grays its menu row")
		assertTrue(relink.availability.isAvailable(), "and the add alone: the art it already has can still be rebound")
		canAddArtwork = true
		assertFalse(reload.availability.isAvailable(), "a reload needs a file it can read")
		canReload = true
		assertTrue(reload.availability.isAvailable())
		add.handler.run(null)
		assertEquals("area-7", landedArea, "the strip area reaches the orchestration")
		assertEquals(null, landedImport, "no payload means ask for a file")
		val dropped = ImportArtworkRequest(listOf("/art/face.psd", "/art/hair.psd"))
		add.handler.run(dropped)
		assertSame(dropped, landedImport, "the dropped files reach the orchestration")
		assertEquals("area-7", landedArea)
		add.handler.run("not a request")
		assertEquals(null, landedImport, "a payload of the wrong shape asks for a file rather than adding nothing")
		landedArea = "untouched"
		reload.handler.run(null)
		assertEquals("area-7", landedArea)
		assertEquals(null, landedScope, "a plain Reload covers every file")
		val scoped = ReloadScope(setOf(ArtSourceId("art-0")))
		reload.handler.run(scoped)
		assertSame(scoped, landedScope, "the watcher's scope reaches the operation")
		val request = RelinkRequest(AtlasTileId("t1"), null)
		relink.handler.run(request)
		assertSame(request, landedRequest, "the relink carries its request")
		assertEquals("area-7", landedArea)
		landedArea = "untouched"
		match.handler.run(null)
		assertEquals(1, matched)
		assertEquals("area-7", landedArea, "the match lands its strip in the work surface too")
		val replaceRequest = ReplaceRequest(ArtSourceId("art-0"))
		replace.handler.run(replaceRequest)
		assertSame(replaceRequest, landedReplace, "the replace carries its file")
		replace.handler.run("not a request")
		assertSame(replaceRequest, landedReplace, "a payload of the wrong shape is ignored")
		val deleteRequest = DeleteArtRequest(AtlasTileId("t9"))
		commands.first { command -> command.id == "sources.deleteArt" }.handler.run(deleteRequest)
		assertSame(deleteRequest, deleted, "the delete carries its tile")
		val ignore = commands.first { command -> command.id == "sources.ignoreLayer" }
		val ignoreRequest = IgnoreLayerRequest(SourceLayerRef(ArtSourceId("art-0"), "lyid:1", stableKey = true), ignored = true)
		ignore.handler.run(ignoreRequest)
		assertSame(ignoreRequest, ignored, "the ignore carries its layer")
		assertNull(ignore.title, "argument-only, so not a palette entry")
	}

	/** The keyform-authoring table. */
	@Test
	fun keyformTableIsComplete() {
		val commands = keyformCommands(null, { null }, routing(), KeyformSheetViews(), SessionAvailability(null))
		assertEquals(
			listOf(
				"keyform.insert",
				"keyform.delete",
				"keyform.insertPie",
				"keyform.insert.lattice",
				"keyform.insert.bone",
				"keyform.insert.opacity",
				"keyform.insert.colors",
				"keyform.insert.all",
				"keyform.clearPoseEdits",
				"keyform.deleteSelectedKeys",
				"keyform.nudgeKeyLeft",
				"keyform.nudgeKeyRight",
				"keyform.frameAll",
			),
			commands.map { command -> command.id },
		)
	}

	/** The relation-menu table. */
	@Test
	fun relationTableIsComplete() {
		val commands = relationCommands(null, RelationPickController(), routing(), SessionAvailability(null))
		assertEquals(
			listOf(
				"relation.select",
				"relation.clear",
				"relation.pick",
				"relation.remove",
				"relation.copyToSelected",
			),
			commands.map { command -> command.id },
		)
	}
}