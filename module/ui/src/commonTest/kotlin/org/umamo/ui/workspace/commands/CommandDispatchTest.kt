package org.umamo.ui.workspace.commands

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.ActiveOperator
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.Cursor2d
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.PieMenuKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.SnapRequest
import org.umamo.edit.UvMirrorRequest
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.structure.boneCreationParameters
import org.umamo.edit.structure.toggleVisibility
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.viewport.CameraController
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBoneChain
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.AreaCameraHub
import org.umamo.ui.workspace.AreaOverlayHub
import org.umamo.ui.workspace.AreaToolbarHub
import org.umamo.ui.workspace.ChromeVisibility
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.ViewportChromeState
import org.umamo.ui.workspace.operationstrip.OperationStripState
import org.umamo.ui.workspace.shell.endAwaitedMoveOnCommand
import org.umamo.ui.workspace.sidebar.AreaSidebarHub
import org.umamo.ui.workspace.sidebar.SidebarState
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetSurface
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Runs the command handlers themselves against a real session, one test per routing rule whose failure
 * mode is silent.
 *
 * Every case here is a rule that looks wrong on first reading and is not: a hovered UV editor that
 * refuses a transform outright rather than falling back, a duplicate that still copies over a UV editor
 * but declines to auto-grab there, a Box Select that must not reach for a keyform sheet the pointer is
 * nowhere near.  Each would break invisibly - a key that quietly does nothing, or acts in an area the
 * user is not looking at - so each is pinned rather than left to review.
 */
class CommandDispatchTest {
	private val viewportArea = "viewport-1"
	private val uvArea = "uv-1"
	private val sheetArea = "sheet-1"

	private fun meshDrawable(id: String): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), intArrayOf(0, 1, 2)),
			geometryGrid = null,
		)

	/**
	 * A session in [mode] with one mesh drawable selected.
	 *
	 * @param EditorMode mode The mode to leave the session in.
	 * @return EditorSession The session.
	 */
	private fun session(mode: EditorMode): EditorSession {
		val session =
			EditorSession(
				PuppetModel(
					parameters = emptyList(),
					parts = emptyList(),
					// One deformer, so the session can enter Pose mode (refused with nothing to pose).
					deformers = listOf(Deformer.Warp(DeformerId("w"), "w", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null)),
					drawables = listOf(meshDrawable("a")),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		val drawable = SelectionTarget.Drawable(DrawableId("a"))
		session.setSelection(Selection(setOf(drawable), drawable))
		session.setMode(mode)

		return session
	}

	private fun routing(hovered: HoveredSurface?): CommandRouting = CommandRouting { hovered }

	private fun List<Command>.run(id: String) {
		first { command -> command.id == id }.handler.run(null)
	}

	/**
	 * A sheet surface recording whether its marquee was armed, so a Box Select that reaches the wrong
	 * surface is visible rather than merely absent from the session.
	 */
	private class RecordingSheet {
		var armed = false

		val surface: KeyformSheetSurface =
			KeyformSheetSurface(
				selectedTracks = { emptyList() },
				hasSelection = { false },
				frameAll = {},
				armBoxSelect = { armed = true },
				boxSelectArmed = { armed },
				disarmBoxSelect = { armed = false },
				nudgeSelection = {},
				pointerHeld = { false },
				reveal = {},
			)
	}

	/**
	 * Edit mode changes no key, so every keyform command that inserts, removes, or moves one is off there and on in
	 * Object and Pose mode: I / Alt+I over any surface and the sheet's Delete and nudges fall through rather than
	 * reaching a key.  The key-type pie and its choices key the posed deformers, so they are on in Pose mode alone:
	 * the lattice's choice while a lattice is posed, and the bone's while none is, which is this fixture's Pose mode
	 * (its one warp has no lattice to open).  Clear Pose Edits is off with nothing held.  Framing the sheet changes
	 * nothing, so it stays on in every mode.
	 */
	@Test
	fun noKeyformCommandChangesAKeyInEditMode() {
		val keyChanging = listOf("keyform.insert", "keyform.delete", "keyform.deleteSelectedKeys", "keyform.nudgeKeyLeft", "keyform.nudgeKeyRight")
		val poseKeying = listOf("keyform.insertPie", "keyform.insert.bone", "keyform.insert.opacity", "keyform.insert.colors", "keyform.insert.all")

		for (mode in EditorMode.entries) {
			val session = session(mode)
			assertEquals(mode, session.mode.value, "the session must really be in $mode mode")
			val commands = keyformCommands(session, { null }, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), KeyformSheetViews(), SessionAvailability(session))
			val availableById = commands.associate { command -> command.id to command.availability.isAvailable() }

			for (id in keyChanging) {
				assertEquals(mode != EditorMode.Edit, availableById.getValue(id), "$id in $mode mode")
			}

			for (id in poseKeying) {
				assertEquals(mode == EditorMode.Pose, availableById.getValue(id), "$id in $mode mode")
			}

			assertFalse(availableById.getValue("keyform.insert.lattice"), "keyform.insert.lattice with no lattice posed in $mode mode")

			assertFalse(availableById.getValue("keyform.clearPoseEdits"), "keyform.clearPoseEdits with nothing held in $mode mode")
			assertTrue(availableById.getValue("keyform.frameAll"), "keyform.frameAll in $mode mode")
		}
	}

	/**
	 * Hide Unselected and Unhide All are Object mode's alone, so Shift+H and Alt+H fall through in Edit and Pose
	 * mode; in Object mode Unhide All reaches the session and turns a hidden drawable's eye back on.
	 */
	@Test
	fun theHideCommandsRunInObjectModeAlone() {
		for (mode in EditorMode.entries) {
			val session = session(mode)
			assertEquals(mode, session.mode.value, "the session must really be in $mode mode")
			val availableById = objectCommands(session, null, SessionAvailability(session)).associate { command -> command.id to command.availability.isAvailable() }

			for (id in listOf("object.hideUnselected", "object.unhideAll")) {
				assertEquals(mode == EditorMode.Object, availableById.getValue(id), "$id in $mode mode")
			}
		}

		val session = session(EditorMode.Object)
		val drawable = SelectionTarget.Drawable(session.model.value.drawables.first().id)
		session.toggleVisibility(drawable)
		assertFalse(session.model.value.drawables.first().isVisible)

		objectCommands(session, null, SessionAvailability(session)).run("object.unhideAll")

		assertTrue(session.model.value.drawables.first().isVisible)
	}

	/**
	 * H with a deformer active flips the whole selection's eyes, the deformer's and a drawable's, as one step that
	 * the history names for the deformer.
	 */
	@Test
	fun toggleVisibilityWithADeformerActiveFlipsTheWholeSelection() {
		val session = session(EditorMode.Object)
		val deformer = SelectionTarget.Deformer(DeformerId("w"))
		val drawable = SelectionTarget.Drawable(DrawableId("a"))
		session.setSelection(Selection(setOf(deformer, drawable), deformer))
		val handle =
			object : SelectionHandle {
				override val selection: Selection get() = session.selection.value

				override fun set(selection: Selection) = session.setSelection(selection)
			}

		objectCommands(session, handle, SessionAvailability(session)).run("object.toggleVisibility")

		assertFalse(session.model.value.deformers.single().isVisible)
		assertFalse(session.model.value.drawables.single().isVisible)
		assertEquals("change.visibility.deformer", session.historyView.value.let { view -> view.steps[view.cursor].labelKey })
	}

	/**
	 * G over a UV editor in Object mode latches NOTHING.  The UV operator refuses outside Edit mode and
	 * the routing deliberately offers no viewport fallback, so the press is a no-op - grabbing the
	 * pointer's last viewport instead would move geometry the user is not looking at.
	 */
	@Test
	fun grabOverAUvEditorInObjectModeLatchesNothing() {
		val session = session(EditorMode.Object)
		val commands = transformCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertNull(session.activeUvOperator.value, "the UV operator refuses outside Edit mode")
		assertNull(session.activeMeshOperator.value)
		assertNull(session.activeObjectOperator.value, "and it must not fall back to the pointer's viewport")
	}

	/** The same press in Edit mode does reach the UV operator, so the test above is not vacuous. */
	@Test
	fun grabOverAUvEditorInEditModeLatchesTheUvOperator() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val commands = transformCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertEquals(uvArea, session.activeUvOperator.value?.areaId)
	}

	/**
	 * B over a viewport arms the VIEWPORT's box select even with a keyform sheet open elsewhere.
	 *
	 * The sheet registry resolves a lone open sheet when handed no area, which is right for the sheet's
	 * own commands and catastrophic here: asking it unconditionally would hijack B in every viewport for
	 * any layout that happens to include a keyform sheet.
	 */
	@Test
	fun boxSelectOverAViewportIgnoresALoneOpenSheet() {
		val session = session(EditorMode.Edit)
		val sheets = KeyformSheetViews()
		val sheet = RecordingSheet()
		sheets.register(sheetArea, sheet.surface)
		val commands =
			selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), sheets, SessionAvailability(session))

		commands.run("mesh.boxSelect")

		assertFalse(sheet.armed, "the sheet is open but the pointer is not over it")
		assertEquals(viewportArea, (session.activeSelectTool.value as? ActiveSelectTool.BoxArmed)?.areaId)
	}

	/** B over the sheet itself arms the sheet's marquee and leaves the session's tool alone. */
	@Test
	fun boxSelectOverASheetArmsThatSheet() {
		val session = session(EditorMode.Edit)
		val sheets = KeyformSheetViews()
		val sheet = RecordingSheet()
		sheets.register(sheetArea, sheet.surface)
		val commands =
			selectCommands(session, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), sheets, SessionAvailability(session))

		commands.run("mesh.boxSelect")

		assertTrue(sheet.armed)
		assertNull(session.activeSelectTool.value, "the viewport's box select stays unarmed")
	}

	/**
	 * C over a keyform sheet arms NOTHING.  A sheet has no circle brush, and there is no longer a
	 * last-viewport to fall back to - arming one the pointer is not over is the failure the single resolver
	 * exists to remove.
	 */
	@Test
	fun circleSelectOverASheetArmsNothing() {
		val session = session(EditorMode.Edit)
		val commands =
			selectCommands(session, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), KeyformSheetViews(), SessionAvailability(session))

		commands.run("mesh.circleSelect")

		assertNull(session.activeSelectTool.value, "a sheet hosts no brush and hands the gesture to no one")
	}

	/** The same press over a viewport does arm, so the refusal above is the routing talking, not a dead command. */
	@Test
	fun circleSelectOverAViewportArmsThere() {
		val session = session(EditorMode.Edit)
		val commands =
			selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), SessionAvailability(session))

		commands.run("mesh.circleSelect")

		assertEquals(viewportArea, (session.activeSelectTool.value as? ActiveSelectTool.Circle)?.areaId)
	}

	/**
	 * Shift+D in Object mode duplicates wherever the pointer is, but only auto-grabs when the pointer is on
	 * a viewport.
	 *
	 * The duplicate itself needs no area - it is a model edit - so it still runs over a UV editor or a
	 * panel.  The auto-grab is a viewport gesture, so it is simply skipped rather than started somewhere
	 * the user is not pointing.
	 */
	@Test
	fun objectDuplicateSkipsTheAutoGrabOffAViewport() {
		val session = session(EditorMode.Object)
		val commands = topologyCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))

		commands.run("mesh.duplicate")

		assertEquals(2, session.model.value.drawables.size, "the duplicate itself still happened")
		assertNull(session.activeObjectOperator.value, "but nothing was grabbed in a viewport the pointer left")
	}

	/** Over a viewport it does auto-grab, so the skip above is the routing talking. */
	@Test
	fun objectDuplicateAutoGrabsInTheHoveredViewport() {
		val session = session(EditorMode.Object)
		val commands = topologyCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))

		commands.run("mesh.duplicate")

		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind)
		assertEquals(viewportArea, session.activeObjectOperator.value?.areaId)
	}

	/** A part is not moved itself, so its copy is grabbed by the art in it, and an empty one is copied without a word. */
	@Test
	fun aDuplicatedPartIsGrabbedOnlyWhenItHoldsArt() {
		for ((children, grab) in listOf(listOf(OrgChild.Drawable(DrawableId("a"))) to MeshOperatorKind.Grab, emptyList<OrgChild>() to null)) {
			val part = SelectionTarget.Part(PartId("p"))
			val session = EditorSession(session(EditorMode.Object).model.value.copy(parts = listOf(Part(part.id, "p", children)), rootChildren = listOf(OrgChild.Part(part.id))))
			session.setSelection(Selection(setOf(part), part))

			topologyCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session)).run("mesh.duplicate")

			assertEquals(listOf("p", "p_001"), session.model.value.parts.map { copied -> copied.id.raw })
			assertEquals(grab, session.activeObjectOperator.value?.kind)
			assertNull(session.notice.value)
		}
	}

	/** Shift+D in Edit mode copies the selected elements and grabs the copies, so they pull away under the pointer. */
	@Test
	fun editDuplicateGrabsItsCopies() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val before = session.model.value
		val commands = topologyCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))

		commands.run("mesh.duplicate")

		assertTrue(session.model.value !== before, "the copies were made")
		assertEquals(ActiveOperator(MeshOperatorKind.Grab, viewportArea), session.activeMeshOperator.value)
	}

	/**
	 * Shift+D that copies nothing grabs nothing: with no copies to pull away, a Grab there would move the points
	 * themselves.  Half a bone says why.  A lattice's points are never copied, so the command is unavailable there and,
	 * run all the same, says nothing.
	 */
	@Test
	fun aDuplicateThatCopiesNothingGrabsNothing() {
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val bones = EditorSession(latticeRigModelWithBoneChain())
		bones.setSelection(Selection(setOf(turn), turn))
		bones.setMode(EditorMode.Edit)
		assertTrue(bones.meshSelection.value.editsBones)
		val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
		bones.setMeshSelection(bones.meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(LATTICE_RIG_TURN) to setOf<MeshElement>(tail)), activeElement = ActiveMeshElement(ElementOwner.Bone(LATTICE_RIG_TURN), tail)))
		val lattices = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		lattices.setMode(EditorMode.Edit)
		assertTrue(lattices.meshSelection.value.editsLattices)
		lattices.selectAllMeshElements()

		for ((session, notice) in listOf(bones to "notice.edit.boneDuplicateNeedsWhole", lattices to null)) {
			val before = session.model.value

			topologyCommands(session, overViewport, SessionAvailability(session)).run("mesh.duplicate")

			assertEquals(notice, session.notice.value?.messageKey)
			assertSame(before, session.model.value, "nothing was copied")
			assertNull(session.activeMeshOperator.value, "so there is nothing to grab")
		}
	}

	/**
	 * An Edit session offers the topology commands its elements allow and no other, so none has to explain a refusal:
	 * a mesh's are all but Extrude and Subdivide Lattice, a lattice's are Vertex Slide and Subdivide Lattice, and a
	 * bone's are Duplicate and Extrude.
	 */
	@Test
	fun anEditSessionOffersOnlyTheTopologyCommandsItsElementsAllow() {
		val mesh = session(EditorMode.Edit).withFirstPointActive()
		val lattice = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		lattice.setMode(EditorMode.Edit)
		lattice.withFirstPointActive()
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val bone = EditorSession(latticeRigModelWithBoneChain())
		bone.setSelection(Selection(setOf(turn), turn))
		bone.setMode(EditorMode.Edit)
		bone.withFirstPointActive()
		val merge = setOf("mesh.merge", "mesh.merge.atCenter", "mesh.merge.atFirst", "mesh.merge.atLast")

		assertEquals(merge + setOf("mesh.duplicate", "mesh.rip", "mesh.connect", "mesh.vertexSlide"), availableTopologyCommands(mesh), "over a mesh")
		assertEquals(setOf("mesh.vertexSlide", "lattice.subdivide"), availableTopologyCommands(lattice), "over a lattice")
		assertEquals(setOf("mesh.duplicate", "mesh.extrude"), availableTopologyCommands(bone), "over bones")
	}

	/**
	 * Outside Edit mode the session's elements decide nothing: Duplicate copies whole objects in Object mode, and Vertex
	 * Slide still slides a posed lattice's point.
	 */
	@Test
	fun outsideEditModeDuplicateAndVertexSlideKeepTheirReach() {
		assertEquals(setOf("mesh.duplicate"), availableTopologyCommands(session(EditorMode.Object)), "in Object mode")

		val posed = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		posed.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, posed.mode.value)
		posed.withFirstPointActive()

		assertEquals(setOf("mesh.duplicate", "mesh.vertexSlide"), availableTopologyCommands(posed), "over a posed lattice")
	}

	/**
	 * The ids of the topology and lattice commands that apply to [session] now.
	 *
	 * @param EditorSession session The session.
	 * @return Set<String> The available commands' ids.
	 */
	private fun availableTopologyCommands(session: EditorSession): Set<String> {
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val availability = SessionAvailability(session)

		return (topologyCommands(session, overViewport, availability) + latticeCommands(session, overViewport, availability)).filter { command -> command.isAvailable() }.map { command -> command.id }.toSet()
	}

	/**
	 * Selects the first point of the session's first owner and makes it the active element, which Vertex Slide needs.
	 *
	 * @return EditorSession This session.
	 */
	private fun EditorSession.withFirstPointActive(): EditorSession {
		val owner = meshSelection.value.owners.first()
		val point = MeshElement.Vertex(0)
		setMeshSelection(meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf<MeshElement>(point)), activeElement = ActiveMeshElement(owner, point)))

		return this
	}

	/**
	 * A command run while an extruded bone still waits on its move ends the pull first, the bone taken back, so no
	 * step is recorded over a bone with no length.  The commands a gesture lives with leave it be: its own transform,
	 * and the window's.  Undo ends it its own way, and takes nothing else back.
	 */
	@Test
	fun aCommandRunDuringAnExtrudesPullEndsThePullFirst() {
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(setOf(turn), turn))
		session.setMode(EditorMode.Edit)
		val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(LATTICE_RIG_TURN) to setOf<MeshElement>(tail)), activeElement = ActiveMeshElement(ElementOwner.Bone(LATTICE_RIG_TURN), tail)))
		val registry = CommandRegistry().apply { everyCommandTable(session).forEach { command -> register(command) } }
		val stopObserving = endAwaitedMoveOnCommand(registry, session)
		val before = session.model.value
		val cursorBefore = session.historyView.value.cursor

		assertTrue(session.extrudeBones(viewportArea))

		for (id in listOf("palette.toggle", "mesh.grab")) {
			assertTrue(registry.invoke(id), "$id runs")
			assertTrue(session.model.value !== before, "$id leaves the pull as it is")
			assertNotNull(session.activeMeshOperator.value, "$id leaves the Grab running")
		}

		assertTrue(registry.invoke("select.all"))
		assertSame(before, session.model.value, "a selection command ends the pull first, and the bone is taken back")
		assertNull(session.activeMeshOperator.value)

		val cursorWithSelection = session.historyView.value.cursor
		assertTrue(session.extrudeBones(viewportArea))
		assertTrue(registry.invoke("edit.undo"))
		assertSame(before, session.model.value, "Undo takes the bone back")
		assertEquals(cursorWithSelection, session.historyView.value.cursor, "and nothing else")
		assertTrue(cursorWithSelection >= cursorBefore)

		stopObserving()
		assertTrue(session.extrudeBones(viewportArea))
		assertTrue(registry.invoke("select.all"))
		assertTrue(session.model.value !== before, "with nothing observing, the step is recorded over the bone")
	}

	/** Undo applies while a transform runs, even with nothing behind it to undo, since there it cancels the transform. */
	@Test
	fun undoAppliesWhileATransformRunsAndCancelsIt() {
		val session = session(EditorMode.Edit).withFirstPointActive()
		session.historyLimit = 1
		assertFalse(session.canUndo.value, "precondition: nothing to undo")
		val undo = historyCommands(session, SessionAvailability(session), OperationStripState()).first { command -> command.id == "edit.undo" }
		assertFalse(undo.isAvailable(), "with nothing to undo and nothing running")

		session.beginMeshOperator(MeshOperatorKind.Grab, viewportArea)
		assertTrue(undo.isAvailable(), "a running Grab is something for Undo to cancel")

		undo.handler.run(null)
		assertNull(session.activeMeshOperator.value, "and it cancels it")
	}

	/**
	 * In a bone Edit session Shift+D copies a bone selected whole and grabs the copy, and E extrudes from the selected
	 * points and grabs the new tail.  E needs a viewport under the pointer, since only one can drive the move that
	 * finishes it, and it applies over bones alone.
	 */
	@Test
	fun inABoneSessionDuplicateAndExtrudeGrabWhatTheyMake() {
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(setOf(turn), turn))
		session.setMode(EditorMode.Edit)
		session.selectAllMeshElements()
		val commands = topologyCommands(session, overViewport, SessionAvailability(session))
		val copyId = DeformerId("${LATTICE_RIG_TURN.raw}_001")

		commands.run("mesh.duplicate")

		assertNotNull(session.model.value.deformerById[copyId], "the bone selected whole is copied")
		assertEquals(MeshOperatorKind.Grab, session.activeMeshOperator.value?.kind, "and its copy is grabbed")
		session.clearMeshOperator()

		val extrude = commands.first { command -> command.id == "mesh.extrude" }
		assertTrue(extrude.isAvailable(), "over bones")
		topologyCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session)).run("mesh.extrude")
		assertNull(session.activeMeshOperator.value, "with no viewport under the pointer nothing is extruded")
		assertTrue(session.model.value.deformers.none { deformer -> deformer.id == DeformerId("${LATTICE_RIG_TURN.raw}_002") })

		commands.run("mesh.extrude")
		assertNotNull(session.model.value.deformerById[DeformerId("${LATTICE_RIG_TURN.raw}_002")], "over a viewport the copy's tail grows a bone")
		assertEquals(viewportArea, session.activeMeshOperator.value?.areaId)

		val onAMesh = session(EditorMode.Edit)
		assertFalse(topologyCommands(onAMesh, overViewport, SessionAvailability(onAMesh)).first { command -> command.id == "mesh.extrude" }.isAvailable(), "a mesh session has no extrude")
	}

	/**
	 * The envelope commands latch their own operator over a viewport in a bone Edit session, and apply nowhere else: a
	 * mesh session has no envelope, and off a viewport nothing could drive the drag.
	 */
	@Test
	fun theEnvelopeCommandsLatchOverBonesInAViewport() {
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(setOf(turn), turn))
		val commands = boneCommands(session, overViewport, SessionAvailability(session))
		val operatorById = mapOf("bone.envelopeRadius" to MeshOperatorKind.EnvelopeRadius, "bone.envelopeFalloff" to MeshOperatorKind.EnvelopeFalloff)

		for (id in operatorById.keys) {
			assertFalse(commands.first { command -> command.id == id }.isAvailable(), "$id in Object mode")
		}

		session.setMode(EditorMode.Edit)
		session.selectAllMeshElements()

		for ((id, kind) in operatorById) {
			assertTrue(commands.first { command -> command.id == id }.isAvailable(), "$id over bones")
			boneCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session)).run(id)
			assertNull(session.activeOperator, "$id off a viewport")

			commands.run(id)
			assertEquals(kind, session.activeMeshOperator.value?.kind, id)
			assertEquals(viewportArea, session.activeMeshOperator.value?.areaId)
			session.clearMeshOperator()
		}

		val onAMesh = session(EditorMode.Edit)
		onAMesh.selectAllMeshElements()
		val meshCommands = boneCommands(onAMesh, overViewport, SessionAvailability(onAMesh))

		for (id in operatorById.keys) {
			assertFalse(meshCommands.first { command -> command.id == id }.isAvailable(), "$id over a mesh")
			meshCommands.run(id)
			assertNull(onAMesh.activeMeshOperator.value, "$id over a mesh latches nothing")
		}
	}

	/**
	 * G with the pointer on a PANEL latches nothing at all.
	 *
	 * The routing has one resolver, the hovered surface, and no "last viewport touched" fallback: with
	 * one, a transform would start in a viewport the user had walked away from.  The fixture has a live
	 * mesh selection, so the refusal is the routing talking and not an ineligible session.
	 */
	@Test
	fun grabOverAPanelLatchesNothing() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val commands =
			transformCommands(session, routing(HoveredSurface("outliner-1", SpaceKind.Outliner)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertNull(session.activeMeshOperator.value, "no viewport is hovered, so there is nowhere to grab")
		assertNull(session.activeObjectOperator.value)
		assertNull(session.activeUvOperator.value)
	}

	/** The same press over a viewport does latch, so the refusal above is not a dead command. */
	@Test
	fun grabOverAViewportLatchesThere() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val commands =
			transformCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertEquals(viewportArea, session.activeMeshOperator.value?.areaId)
	}

	/** Box Select over a panel arms nothing either - same rule, different tool. */
	@Test
	fun boxSelectOverAPanelArmsNothing() {
		val session = session(EditorMode.Edit)
		val commands =
			selectCommands(
				session,
				routing(HoveredSurface("properties-1", SpaceKind.Properties)),
				KeyformSheetViews(),
				SessionAvailability(session),
			)

		commands.run("mesh.boxSelect")

		assertNull(session.activeSelectTool.value)
	}

	/**
	 * A world snap fired over a panel reaches no overlay.
	 *
	 * The request still goes out - the session has no idea where the pointer is - but it carries a null
	 * area, and every collector gates on its own id, so nothing executes.  Pinned at the payload because
	 * the collectors themselves live in composables this test cannot reach.
	 */
	@Test
	fun aWorldSnapOverAPanelCarriesNoArea() =
		runTest {
			val session = session(EditorMode.Edit)
			val commands =
				snapCommands(session, routing(HoveredSurface("logs-1", SpaceKind.Logs)), SessionAvailability(session), AreaOverlayHub())
			val received = mutableListOf<SnapRequest>()
			val collector = launch { session.snapRequests.collect { request -> received += request } }
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			commands.run("snap.selectionToCursor")
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()
			collector.cancel()

			assertEquals(1, received.size, "the request is still emitted")
			assertNull(received.single().areaId, "but it names no area, so no overlay collector matches")
			assertEquals(SnapKind.SelectionToCursor, received.single().kind)
		}

	/**
	 * Generate Mesh from Art and Generate Quad Mesh each run their own launcher, handed the area their
	 * strip shows in - two lambdas of one shape, so a crossed pair would type-check and run the wrong
	 * operation.
	 */
	@Test
	fun eachMeshGenerationCommandRunsItsOwnLauncherOverTheStripArea() {
		val session = session(EditorMode.Object)
		val launched = mutableListOf<Pair<String, String?>>()
		val commands =
			meshGenerationCommands(
				SessionAvailability(session),
				routing(HoveredSurface(uvArea, SpaceKind.UvEditor)),
				generate = { areaId -> launched += "fromArt" to areaId },
				generateQuad = { areaId -> launched += "quad" to areaId },
			)

		commands.run("mesh.generateQuad")
		commands.run("mesh.generateFromArt")

		assertEquals(listOf<Pair<String, String?>>("quad" to uvArea, "fromArt" to uvArea), launched)
	}

	/** Over a viewport the same snap carries that viewport, electing exactly one overlay. */
	@Test
	fun aWorldSnapOverAViewportCarriesIt() =
		runTest {
			val session = session(EditorMode.Edit)
			val commands =
				snapCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session), AreaOverlayHub())
			val received = mutableListOf<SnapRequest>()
			val collector = launch { session.snapRequests.collect { request -> received += request } }
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			commands.run("snap.selectionToCursor")
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()
			collector.cancel()

			assertEquals(viewportArea, received.single().areaId)
		}

	/**
	 * Cursor to Grid rounds to the grid of the 2D viewport under the pointer - the lines that area draws - and
	 * does nothing over anything else: a panel, or a UV editor, whose grid is not a world grid.
	 */
	@Test
	fun cursorToGridRoundsToTheHoveredViewportsGridAndNothingElsewhere() {
		val session = session(EditorMode.Object)
		val hub = AreaOverlayHub()
		hub.register(viewportArea, ViewportOverlayState(OverlaySurface.Viewport2D).apply { gridGeometry = GridConfig(50f, 4) })
		hub.register(uvArea, ViewportOverlayState(OverlaySurface.UvEditor))
		session.setCursor2d(32f, 32f)

		snapCommands(session, routing(HoveredSurface("logs-1", SpaceKind.Logs)), SessionAvailability(session), hub).run("snap.cursorToGrid")
		assertEquals(Cursor2d(32f, 32f), session.cursor2d.value, "over a panel the cursor stays")
		snapCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session), hub).run("snap.cursorToGrid")
		assertEquals(Cursor2d(32f, 32f), session.cursor2d.value, "and over a UV editor")

		snapCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session), hub).run("snap.cursorToGrid")

		assertEquals(Cursor2d(37.5f, 37.5f), session.cursor2d.value, "over the viewport the cursor rounds to its own 12.5 step")
	}

	/**
	 * Add opens its pie in Object mode alone.  A pick from it makes a bone over the selection, closes the pie, and puts
	 * the operation strip in the area the pointer is over; Add Angle Parameter then applies to that bone and to no
	 * drawable.
	 */
	@Test
	fun addOpensItsPieAndCreateBoneMakesABoneOverTheSelection() {
		val session = session(EditorMode.Object)
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val add = addCommands(session, overViewport, SessionAvailability(session))
		val bones = boneCommands(session, overViewport, SessionAvailability(session))
		val angle = bones.first { command -> command.id == "bone.addAngleParameter" }

		assertFalse(angle.isAvailable(), "a drawable takes no angle parameter")
		add.run("object.add")
		assertEquals(PieMenuKind.Add, session.activePieMenu.value)
		add.run("deformer.addBone")

		val boneId = DeformerId("Bone")
		assertNull(session.activePieMenu.value, "the pick closes the pie")
		assertEquals(boneId, session.model.value.drawables.single().parentDeformerId, "the selected art goes under the new bone")
		assertEquals(SelectionTarget.Deformer(boneId), session.selection.value.active, "which is what is selected now")
		assertEquals(viewportArea, session.adjustableOperation.value?.areaId, "its strip shows where the pointer is")

		assertTrue(angle.isAvailable(), "the bone can take one")
		bones.run("bone.addAngleParameter")
		assertEquals(listOf(ParameterId("ParamAngleBone")), session.model.value.parameters.map { parameter -> parameter.id })

		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			val elsewhere = session(mode)
			assertEquals(mode, elsewhere.mode.value, "the case must really be in $mode")
			val commands = addCommands(elsewhere, overViewport, SessionAvailability(elsewhere))
			assertTrue(commands.none { command -> command.isAvailable() }, "nothing is added in $mode")
		}
	}

	/**
	 * The Bone Names commands are offered while the selection holds a bone, in any mode.  Auto-Name names the bone for
	 * the side it rests on, Flip swaps that side, and each is one history step.
	 */
	@Test
	fun theBoneNameCommandsRenameTheSelectedBones() {
		val session = session(EditorMode.Object)
		val bones = boneCommands(session, routing(null), SessionAvailability(session))
		val names = bones.filter { command -> command.id == "bone.flipNames" || command.id == "bone.autoNameSides" }
		val nameOfBone = { session.model.value.deformers.single { deformer -> deformer is Deformer.Rotation }.name }

		assertEquals(2, names.size)
		assertTrue(names.none { command -> command.isAvailable() }, "art alone is no bone to rename")

		// The bone is born on the 2D cursor, put well to +X of the origin so the bone has a side.
		session.setCursor2d(40f, 0f)
		session.keepAdjustedRows(AdjustableOperationKind.AddBone, boneCreationParameters(BoneBirth(BoneHeadAt.Cursor)))
		addCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session)).run("deformer.addBone")
		assertEquals("Bone", nameOfBone(), "the fixture's bone, selected")
		assertTrue(names.all { command -> command.isAvailable() })
		val stepsBefore = session.historyView.value.steps.size

		bones.run("bone.flipNames")
		assertEquals("Bone", nameOfBone(), "a name with no side has nothing to flip")
		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertEquals("notice.bone.noSideToFlip", session.notice.value?.messageKey)

		bones.run("bone.autoNameSides")
		assertEquals("Bone.L", nameOfBone(), "+X is the character's left")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one step")

		bones.run("bone.flipNames")
		assertEquals("Bone.R", nameOfBone())
		assertEquals(stepsBefore + 2, session.historyView.value.steps.size, "one step")

		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(names.all { command -> command.isAvailable() }, "the posed bone is still the selection's")
		bones.run("bone.flipNames")
		assertEquals("Bone.L", nameOfBone(), "a rename runs in any mode")
	}

	/**
	 * Art selected with a bone may be meant to go under it or to be bound to it, so Parent opens its pie to ask,
	 * whichever of them is active, and each pick closes it.  Every other selection has one answer, which Parent gives at
	 * once.
	 */
	@Test
	fun parentOpensItsPieOnlyForArtSelectedWithABone() {
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val art = SelectionTarget.Drawable(DrawableId("a"))
		val warp = SelectionTarget.Deformer(DeformerId("w"))
		val bone = SelectionTarget.Deformer(DeformerId("Bone"))

		/**
		 * A session with a bone beside the art, which has no parent, and its structure commands.
		 */
		fun besideABone(): Pair<EditorSession, List<Command>> {
			val session = session(EditorMode.Object)
			addCommands(session, overViewport, SessionAvailability(session)).run("deformer.addBone")
			val commands = structureCommands(session, overViewport)
			session.setSelection(Selection(setOf(art), art))
			commands.run("object.clearParent")
			assertNull(session.model.value.drawables.single().parentDeformerId, "the case starts with the art under nothing")

			return session to commands
		}

		val (asked, askedCommands) = besideABone()
		val parent = askedCommands.first { command -> command.id == "object.parent" }
		assertFalse(parent.isAvailable(), "art alone has nothing to go under")

		for (active in listOf(art, bone)) {
			asked.setSelection(Selection(setOf(art, bone), active))
			assertTrue(parent.isAvailable())
			askedCommands.run("object.parent")
			assertEquals(PieMenuKind.Parent, asked.activePieMenu.value, "with $active active")
			assertNull(asked.model.value.drawables.single().parentDeformerId, "and nothing is done yet")
			asked.closePieMenu()
		}

		for ((pick, method) in listOf("object.setParent" to null, "object.bindAutomatic" to BindMethod.Automatic, "object.bindEnvelope" to BindMethod.Envelope, "object.bindEmpty" to BindMethod.EmptyGroups)) {
			val (session, commands) = besideABone()
			session.setSelection(Selection(setOf(art, bone), bone))
			val stepsBefore = session.historyView.value.steps.size
			commands.run("object.parent")
			commands.run(pick)
			val drawable = session.model.value.drawables.single()

			assertNull(session.activePieMenu.value, "$pick closes the pie")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "$pick is one step")
			assertEquals(viewportArea, session.adjustableOperation.value?.areaId, "$pick shows its strip where the pointer is")
			assertEquals(if (pick == "object.setParent") bone.id else null, drawable.parentDeformerId, pick)
			assertEquals(if (pick == "object.setParent") null else listOf(bone.id), drawable.skin?.influences?.map { influence -> influence.deformerId }, pick)
			assertEquals(method?.parameterKey, session.adjustableOperation.value?.parameters?.filterIsInstance<OperatorParameter.ChoiceParameter>()?.singleOrNull { row -> row.key == WeightParameterKeys.BIND_METHOD }?.value, "$pick works the weights out its own way")
		}

		val (besideAWarp, warpCommands) = besideABone()
		besideAWarp.setSelection(Selection(setOf(art, warp), warp))
		warpCommands.run("object.parent")

		assertNull(besideAWarp.activePieMenu.value, "a warp alone asks nothing")
		assertEquals(warp.id, besideAWarp.model.value.drawables.single().parentDeformerId)

		val (deformersAlone, deformerCommands) = besideABone()
		deformersAlone.setSelection(Selection(setOf(warp, bone), bone))
		deformerCommands.run("object.parent")

		assertNull(deformersAlone.activePieMenu.value, "with no art there is nothing to bind")
		assertEquals(bone.id, deformersAlone.model.value.deformers.first { deformer -> deformer.id == warp.id }.parent)
	}

	/**
	 * Set Parent needs a deformer as the active item with something else selected to go under it, Clear Parent a
	 * selected item that has a parent, and Delete an Object-mode selection.  Each is one history step, and a re-parent
	 * puts its strip in the area the pointer is over.
	 */
	@Test
	fun theStructureCommandsFollowTheObjectSelection() {
		val session = session(EditorMode.Object)
		val commands = structureCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)))
		val setParent = commands.first { command -> command.id == "object.setParent" }
		val clearParent = commands.first { command -> command.id == "object.clearParent" }
		val delete = commands.first { command -> command.id == "object.delete" }
		val art = SelectionTarget.Drawable(DrawableId("a"))
		val warp = SelectionTarget.Deformer(DeformerId("w"))

		assertFalse(setParent.isAvailable(), "a drawable is no parent, and nothing else is selected")
		assertFalse(clearParent.isAvailable(), "the art has no parent to leave")
		assertTrue(delete.isAvailable())

		session.setSelection(Selection(setOf(art, warp), art))
		assertFalse(setParent.isAvailable(), "the active item is the parent, and the active item is the art")

		session.setSelection(Selection(setOf(art, warp), warp))
		assertTrue(setParent.isAvailable())
		val stepsBefore = session.historyView.value.steps.size
		commands.run("object.setParent")

		assertEquals(DeformerId("w"), session.model.value.drawables.single().parentDeformerId)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one step")
		assertEquals(viewportArea, session.adjustableOperation.value?.areaId, "its strip shows where the pointer is")
		assertFalse(setParent.isAvailable(), "the art is already there, so there is nothing left to move")

		assertTrue(clearParent.isAvailable(), "the art has a parent now")
		commands.run("object.clearParent")

		assertNull(session.model.value.drawables.single().parentDeformerId)
		assertEquals(stepsBefore + 2, session.historyView.value.steps.size, "one step")
		assertFalse(clearParent.isAvailable(), "and nothing selected has one any more")

		commands.run("object.delete")

		assertTrue(session.model.value.drawables.isEmpty() && session.model.value.deformers.isEmpty(), "Delete takes the whole selection")
		assertEquals(stepsBefore + 3, session.historyView.value.steps.size, "in one step")
		assertTrue(session.selection.value.isEmpty, "and nothing deleted stays selected")
		assertFalse(delete.isAvailable(), "with nothing selected there is nothing to delete")

		// The other modes offer none of them, over a selection Object mode offers each of them for: the art beside the
		// warp, and then the art under it.
		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			for (parented in listOf(false, true)) {
				val elsewhere = session(EditorMode.Object)
				val elsewhereCommands = structureCommands(elsewhere, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)))
				elsewhere.setSelection(Selection(setOf(art, warp), warp))

				if (parented) {
					elsewhereCommands.run("object.setParent")
				}

				val offered = elsewhereCommands.filter { command -> command.isAvailable() }.map { command -> command.id }
				val binds = listOf("object.bindAutomatic", "object.bindEnvelope", "object.bindEmpty")
				val expected = if (parented) listOf("object.delete") + binds + "object.clearParent" else listOf("object.delete", "object.parent", "object.setParent") + binds
				assertEquals(expected, offered, "Object mode offers them")
				elsewhere.setSelection(Selection(setOf(art, warp), art))
				elsewhere.setMode(mode)
				assertEquals(mode, elsewhere.mode.value, "the case must really be in $mode")
				elsewhere.setSelection(Selection(setOf(art, warp), warp))

				assertTrue(elsewhereCommands.none { command -> command.isAvailable() }, "the structure commands are Object mode's, not $mode's")
			}
		}
	}

	/**
	 * Shift+S over a UV editor opens the UV snap pie in Object and Edit mode - its snaps move texture coordinates
	 * in Edit mode and placed art tiles in Object mode - and no pie in Pose mode, where the UV editor is view-only.
	 * Over a 2D viewport it opens the world snap pie in every mode.
	 */
	@Test
	fun theSnapPieOverAUvEditorIsTheUvPieOutsidePoseMode() {
		for (mode in EditorMode.entries) {
			val session = session(mode)
			assertEquals(mode, session.mode.value, "the case must really be in $mode")

			snapCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session), AreaOverlayHub()).run("snap.pie")
			val expectedOverUv = if (mode == EditorMode.Pose) null else PieMenuKind.UvSnap
			assertEquals(expectedOverUv, session.activePieMenu.value, "over a UV editor in $mode")
			session.closePieMenu()
			snapCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session), AreaOverlayHub()).run("snap.pie")
			assertEquals(PieMenuKind.Snap, session.activePieMenu.value, "over a viewport in $mode")
		}
	}

	/**
	 * Mirror UVs fired over a 2D viewport still runs its handler - a command's spaces hide it from the
	 * palette there, they do not gate the dispatch - and the request it emits names no area, so no UV
	 * editor's collector matches.  That no-op is what makes hiding it safe: nothing that worked is lost.
	 */
	@Test
	fun aUvMirrorOverAViewportStillDispatchesAndCarriesNoArea() =
		runTest {
			val session = session(EditorMode.Edit)
			val commands =
				uvCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))
			val received = mutableListOf<UvMirrorRequest>()
			val collector = launch { session.uvMirrorRequests.collect { request -> received += request } }
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			commands.run("uv.mirrorU")
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()
			collector.cancel()

			assertEquals(1, received.size, "the handler ran: spaces are not a dispatch guard")
			assertNull(received.single().areaId, "but it names no area, so no UV editor acts on it")
		}

	/** Over a UV editor the same mirror carries that editor, electing exactly one overlay. */
	@Test
	fun aUvMirrorOverAUvEditorCarriesIt() =
		runTest {
			val session = session(EditorMode.Edit)
			val commands =
				uvCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))
			val received = mutableListOf<UvMirrorRequest>()
			val collector = launch { session.uvMirrorRequests.collect { request -> received += request } }
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			commands.run("uv.mirrorU")
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()
			collector.cancel()

			assertEquals(uvArea, received.single().areaId)
		}

	/**
	 * The camera lookup is kind-agnostic: it resolves whatever controller the hovered area registered,
	 * with no per-space branch.  Pinned against a rewrite that "tidies" it into a Viewport2D/UvEditor
	 * check, which would silently lock out any camera-bearing space added later.
	 */
	@Test
	fun viewCommandsResolveWhicheverAreaRegisteredACamera() {
		var fitCount = 0
		val camera =
			object : CameraController {
				override fun fit() {
					fitCount++
				}

				override fun actualSize() = Unit

				override fun zoomIn(coarse: Boolean) = Unit

				override fun zoomOut(coarse: Boolean) = Unit

				override fun armZoomRegion() = Unit

				override fun frameSelected() = Unit
			}
		val cameras = AreaCameraHub()
		cameras.register(sheetArea, camera)
		val commands = viewCommands(cameras, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), viewportPresent = true)

		commands.run("view.fit")

		assertEquals(1, fitCount, "the hovered area's controller resolved on its area id alone")
	}

	/**
	 * The overlay lookup is kind-agnostic too: a command flips whatever state the hovered area registered,
	 * and only that one - a UV editor's toggles never reach a 2D viewport's, and no hovered area flips nothing.
	 */
	@Test
	fun overlayCommandsFlipTheHoveredAreasStateAndNoOther() {
		val hub = AreaOverlayHub()
		val viewportOverlays = ViewportOverlayState(OverlaySurface.Viewport2D)
		val uvOverlays = ViewportOverlayState(OverlaySurface.UvEditor)
		hub.register(viewportArea, viewportOverlays)
		hub.register(uvArea, uvOverlays)
		val overUv = overlayCommands(hub, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), viewportPresent = true)

		overUv.run("view.overlay.all")
		overUv.run("view.overlay.grid")
		overUv.run("view.overlay.cursor")
		overUv.run("view.overlay.info")

		assertFalse(uvOverlays.showOverlays, "the master flipped on the hovered UV editor")
		assertFalse(uvOverlays[OverlayToggle.Grid])
		assertFalse(uvOverlays[OverlayToggle.Cursor])
		assertFalse(uvOverlays[OverlayToggle.Info])
		assertTrue(viewportOverlays.showOverlays && viewportOverlays[OverlayToggle.Grid] && viewportOverlays[OverlayToggle.Cursor] && viewportOverlays[OverlayToggle.Info], "the other area is untouched")

		// The axes, selection tint, and wireframe commands are scoped to the 2D viewport, and their handlers route
		// the same way: over a UV editor, whose surface has none of the three, each leaves that area's flag as it
		// was (a flipped flag would make a save write the UV block as edited) and the 2D area alone; over the 2D
		// viewport each flips it.
		overUv.run("view.overlay.axes")
		assertTrue(uvOverlays[OverlayToggle.Axes], "a UV editor has no axes, so nothing flips")
		assertTrue(viewportOverlays[OverlayToggle.Axes], "the 2D area's axes stay")
		overUv.run("view.overlay.wireframe")
		assertFalse(uvOverlays[OverlayToggle.Wireframe], "nor a wireframe")
		assertFalse(viewportOverlays[OverlayToggle.Wireframe], "the 2D area's wireframe stays off")
		overUv.run("view.overlay.selectionTint")
		assertTrue(uvOverlays[OverlayToggle.SelectionTint], "nor a selection tint")
		assertTrue(viewportOverlays[OverlayToggle.SelectionTint], "the 2D area's tint stays on")
		overUv.run("view.overlay.wireframeCulling")
		assertTrue(uvOverlays[OverlayToggle.CullHidden], "nor the wireframe's culling")
		assertTrue(viewportOverlays[OverlayToggle.CullHidden], "the 2D area's culling stays on")
		overUv.run("view.overlay.dimBackFacing")
		assertTrue(uvOverlays[OverlayToggle.DimBackFacing], "nor a lattice cage to dim")
		assertTrue(viewportOverlays[OverlayToggle.DimBackFacing], "the 2D area's dimming stays on")
		overUv.run("view.overlay.weights")
		assertFalse(uvOverlays[OverlayToggle.Weights], "nor any weights")
		assertFalse(viewportOverlays[OverlayToggle.Weights], "the 2D area's weights stay off")
		val overViewport = overlayCommands(hub, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), viewportPresent = true)
		overViewport.run("view.overlay.axes")
		overViewport.run("view.overlay.wireframe")
		overViewport.run("view.overlay.selectionTint")
		overViewport.run("view.overlay.wireframeCulling")
		overViewport.run("view.overlay.dimBackFacing")
		overViewport.run("view.overlay.weights")
		assertFalse(viewportOverlays[OverlayToggle.Axes], "over the 2D viewport the axes flip")
		assertTrue(viewportOverlays[OverlayToggle.Wireframe], "and so does the wireframe")
		assertFalse(viewportOverlays[OverlayToggle.SelectionTint], "and the selection tint")
		assertFalse(viewportOverlays[OverlayToggle.CullHidden], "and the wireframe's culling")
		assertFalse(viewportOverlays[OverlayToggle.DimBackFacing], "and the lattice cage's back-facing dimming")
		assertTrue(viewportOverlays[OverlayToggle.Weights], "and the vertex group weights")

		overlayCommands(hub, routing(null), viewportPresent = true).run("view.overlay.all")

		assertFalse(uvOverlays.showOverlays, "with no hovered area nothing flips")
		assertTrue(viewportOverlays.showOverlays)
	}

	/**
	 * The warp deformers and bones commands each flip their own flag on a hovered 2D viewport and leave the other's,
	 * and over a UV editor, which shows no deformer, neither flips anything.
	 */
	@Test
	fun theWarpsAndBonesOverlayCommandsFlipTheirOwnFlags() {
		val hub = AreaOverlayHub()
		val viewportOverlays = ViewportOverlayState(OverlaySurface.Viewport2D)
		val uvOverlays = ViewportOverlayState(OverlaySurface.UvEditor)
		hub.register(viewportArea, viewportOverlays)
		hub.register(uvArea, uvOverlays)
		val overUv = overlayCommands(hub, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), viewportPresent = true)

		overUv.run("view.overlay.warps")
		overUv.run("view.overlay.bones")
		assertFalse(uvOverlays[OverlayToggle.Warps] || uvOverlays[OverlayToggle.Bones], "a UV editor shows no deformer, so nothing flips")
		assertFalse(viewportOverlays[OverlayToggle.Warps] || viewportOverlays[OverlayToggle.Bones], "and the 2D area's rows stay off")

		val overViewport = overlayCommands(hub, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), viewportPresent = true)
		overViewport.run("view.overlay.bones")
		assertTrue(viewportOverlays[OverlayToggle.Bones], "over the 2D viewport the bones flip on")
		assertFalse(viewportOverlays[OverlayToggle.Warps], "and the warps stay off")
		overViewport.run("view.overlay.warps")
		assertTrue(viewportOverlays[OverlayToggle.Warps] && viewportOverlays[OverlayToggle.Bones], "the warps flip on beside them")
		overViewport.run("view.overlay.bones")
		assertFalse(viewportOverlays[OverlayToggle.Bones])
		assertTrue(viewportOverlays[OverlayToggle.Warps], "and each flips off alone")
	}

	/**
	 * The sidebar tab commands step the hovered area's sidebar along its rail, wrapping past either end, and
	 * leave every other area's sidebar alone; with no hovered area, or the hovered sidebar closed, they do
	 * nothing.
	 */
	@Test
	fun sidebarCommandsStepTheHoveredAreasTabsAndNoOther() {
		val hub = AreaSidebarHub()
		val hoveredSidebar = SidebarState()
		val otherSidebar = SidebarState()
		val shown = listOf("umamo.item", "umamo.tool", "umamo.view")
		hoveredSidebar.shownTabIds = shown
		otherSidebar.shownTabIds = shown
		hub.register("area-hovered", hoveredSidebar)
		hub.register("area-other", otherSidebar)
		val overHovered = sidebarCommands(hub, routing(HoveredSurface("area-hovered", SpaceKind.Viewport2D)))

		overHovered.run("view.sidebar.nextTab")

		assertEquals("umamo.tool", hoveredSidebar.activeTabId, "the first tab steps to the second")
		assertNull(otherSidebar.activeTabId, "the other area's sidebar is untouched")

		overHovered.run("view.sidebar.previousTab")
		overHovered.run("view.sidebar.previousTab")

		assertEquals("umamo.view", hoveredSidebar.activeTabId, "stepping back past the first tab wraps to the last")

		sidebarCommands(hub, routing(null)).run("view.sidebar.nextTab")

		assertEquals("umamo.view", hoveredSidebar.activeTabId, "with no hovered area nothing steps")

		hoveredSidebar.shownTabIds = emptyList()
		overHovered.run("view.sidebar.nextTab")

		assertEquals("umamo.view", hoveredSidebar.activeTabId, "a closed sidebar has no tab to step to")
	}

	/**
	 * The chrome toggles flip the hovered viewport's own toolbar and sidebar and no other area's: the first
	 * toggle flips the application's default into the area's own choice, and that choice stays the area's when
	 * the default later changes.  With no hovered area nothing toggles.
	 */
	@Test
	fun chromeTogglesFlipOnlyTheHoveredViewport() {
		val toolbars = AreaToolbarHub()
		val sidebars = AreaSidebarHub()
		val hoveredToolbar = ChromeVisibility()
		val otherToolbar = ChromeVisibility()
		val hoveredSidebar = SidebarState()
		val otherSidebar = SidebarState()
		toolbars.register("area-hovered", hoveredToolbar)
		toolbars.register("area-other", otherToolbar)
		sidebars.register("area-hovered", hoveredSidebar)
		sidebars.register("area-other", otherSidebar)
		var defaults = ViewportChromeState(showToolbar = true, showSidebar = false)
		val overHovered = viewportChromeCommands(toolbars, sidebars, routing(HoveredSurface("area-hovered", SpaceKind.Viewport2D))) { defaults }

		overHovered.run("view.toggleToolbar")
		overHovered.run("view.toggleSidebar")

		assertEquals(false, hoveredToolbar.choice, "the shown-by-default toolbar is hidden in the hovered area")
		assertEquals(true, hoveredSidebar.visibility.choice, "the closed-by-default sidebar opens in the hovered area")
		assertNull(otherToolbar.choice, "the other area's toolbar still follows the default")
		assertNull(otherSidebar.visibility.choice, "and so does its sidebar")

		defaults = ViewportChromeState(showToolbar = false, showSidebar = true)

		assertFalse(hoveredToolbar.isShown(defaults.showToolbar), "the hovered area keeps its own choice")
		assertTrue(hoveredSidebar.visibility.isShown(defaults.showSidebar))
		assertTrue(otherSidebar.visibility.isShown(defaults.showSidebar), "the other area follows the new default")

		viewportChromeCommands(toolbars, sidebars, routing(null)) { defaults }.run("view.toggleSidebar")

		assertEquals(true, hoveredSidebar.visibility.choice, "with no hovered area nothing toggles")
		assertNull(otherSidebar.visibility.choice)
	}

	/**
	 * While bones are posed there are no points to select, so A and Ctrl+I take whole bones: the bound pair dispatches
	 * on what the session selects, and of the by-kind pairs only the bones' applies.  In Object mode every pair
	 * applies.
	 */
	@Test
	fun selectAllAndInvertTakeBonesWhileBonesArePosed() {
		val spine = SelectionTarget.Deformer(DeformerId("spine"))
		val arm = SelectionTarget.Deformer(DeformerId("arm"))
		val session =
			EditorSession(
				PuppetModel(
					parameters = emptyList(),
					parts = emptyList(),
					deformers =
						listOf(
							Deformer.Warp(DeformerId("w"), "w", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null),
							Deformer.Rotation(spine.id, "spine", parent = null, partId = null, baseAngle = 0f, geometryGrid = null),
							Deformer.Rotation(arm.id, "arm", parent = spine.id, partId = null, baseAngle = 0f, geometryGrid = null),
						),
					drawables = listOf(meshDrawable("a")),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		val commands = selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), SessionAvailability(session))

		fun applies(id: String): Boolean = commands.first { command -> command.id == id }.availability.isAvailable()

		assertTrue(listOf("select.all.parts", "select.all.drawables", "select.all.warps", "select.all.rotations", "select.invert.rotations").all(::applies), "Object mode selects every kind")

		session.setSelection(Selection(setOf(spine), spine))
		session.setMode(EditorMode.Pose)
		assertTrue(session.meshSelection.value.owners.isEmpty(), "a bone active poses bones")

		commands.run("select.all")
		assertEquals(setOf<SelectionTarget>(spine, arm), session.selection.value.targets, "every bone, and neither the warp nor the art")

		commands.run("select.invert")
		assertTrue(session.selection.value.isEmpty)

		assertTrue(applies("select.all.rotations") && applies("select.invert.rotations"), "the bones' pair applies")
		assertFalse(listOf("select.all.parts", "select.all.drawables", "select.all.warps", "select.invert.warps").any(::applies), "the kinds Pose mode does not select whole do not")

		commands.run("select.all.rotations")
		assertEquals(setOf<SelectionTarget>(spine, arm), session.selection.value.targets)
	}

	/**
	 * While bones are posed, G reaches the whole-object operator and latches over the selected bone, the commands
	 * that act on elements do not apply, and of the key-type choices the bone's applies where the lattice's does not.
	 * Switching the item being edited still applies: it is how a lattice is reached from there.  While a bone is
	 * edited, G reaches the element operator over its points, and the select modes and proportional editing do not
	 * apply.
	 */
	@Test
	fun transformsAndKeyTypesFollowWhatIsPosed() {
		val spine = SelectionTarget.Deformer(DeformerId("spine"))
		val parameter = ParameterId("P")
		val pivots = KeyformGrid(listOf(KeyformAxis(parameter, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0f, 0f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0f, 0f, 0f, 1f))))
		val session =
			EditorSession(
				PuppetModel(
					parameters = listOf(Parameter(parameter, "P", -1f, 1f, 0f)),
					parts = emptyList(),
					deformers = listOf(Deformer.Rotation(spine.id, "spine", parent = null, partId = null, baseAngle = 0f, geometryGrid = pivots)),
					drawables = listOf(meshDrawable("a")),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		session.setSelection(Selection(setOf(spine), spine))
		session.setMode(EditorMode.Pose)
		assertTrue(session.meshSelection.value.owners.isEmpty(), "a bone active poses bones")
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val availability = SessionAvailability(session)
		val commands =
			transformCommands(session, overViewport, availability) +
				selectCommands(session, overViewport, KeyformSheetViews(), availability) +
				proportionalCommands(session, availability) +
				keyformCommands(session, { null }, overViewport, KeyformSheetViews(), availability)

		fun applies(id: String): Boolean = commands.first { command -> command.id == id }.availability.isAvailable()

		commands.run("mesh.grab")
		assertEquals(ActiveOperator(MeshOperatorKind.Grab, viewportArea), session.activeObjectOperator.value, "G poses the selected bone")
		assertNull(session.activeMeshOperator.value)
		session.clearObjectOperator()

		assertFalse(
			listOf("mesh.selectMode.vertex", "mesh.selectMode.edge", "mesh.selectMode.face", "mesh.selectLinked", "mesh.proportional.toggle", "mesh.toShape.cylinder", "keyform.insert.lattice").any(::applies),
			"nothing that acts on points applies while whole bones are posed",
		)
		assertTrue(listOf("keyform.insert.bone", "keyform.insert.all", "keyform.insertPie", "edit.switchObjectUnderCursor").all(::applies))

		session.setMode(EditorMode.Object)
		assertFalse(applies("keyform.insert.bone"), "outside Pose mode no bone is posed")

		session.setMode(EditorMode.Edit)
		assertTrue(session.meshSelection.value.editsBones, "Tab on the bone edits its head and its tail")
		assertFalse(
			listOf("mesh.selectMode.vertex", "mesh.selectMode.edge", "mesh.selectMode.face", "mesh.proportional.toggle").any(::applies),
			"a bone selects by its points alone and takes no halo",
		)
		assertTrue(applies("mesh.selectLinked"), "its two points are linked by the bone")
		session.selectAllMeshElements()
		commands.run("mesh.grab")
		assertEquals(ActiveOperator(MeshOperatorKind.Grab, viewportArea), session.activeMeshOperator.value, "G moves its points")
		assertNull(session.activeObjectOperator.value)
	}
}