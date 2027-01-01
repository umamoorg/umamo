package org.umamo.ui.workspace.commands

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.ActiveOperator
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.BrushKind
import org.umamo.edit.Cursor2d
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.PieMenuKind
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.SnapRequest
import org.umamo.edit.UvMirrorRequest
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.structure.boneCreationParameters
import org.umamo.edit.structure.toggleVisibility
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.brushArmedIn
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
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
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.viewport.CameraController
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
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
import org.umamo.ui.workspace.spaces.outliner.OutlinerFoldHub
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Exercises command handlers against a real [EditorSession] to verify routing and availability rules.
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
	 * Creates a session in [mode] with one mesh drawable selected.
	 *
	 * @param EditorMode mode The target editor mode.
	 * @return EditorSession The fixture session.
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
	 * Records marquee arming state for Box Select routing assertions.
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
	 * Key-modifying commands are disabled in Edit mode; pose-keying commands are enabled only in Pose mode;
	 * framing stays enabled in every mode.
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

	/** Hide Unselected and Unhide All are available only in Object mode. */
	@Test
	fun theHideCommandsRunInObjectModeAlone() {
		for (mode in EditorMode.entries) {
			val session = session(mode)
			assertEquals(mode, session.mode.value, "the session must really be in $mode mode")
			val availableById = objectCommands(session, null, routing(null), OutlinerFoldHub(), SessionAvailability(session)).associate { command -> command.id to command.availability.isAvailable() }

			for (id in listOf("object.hideUnselected", "object.unhideAll")) {
				assertEquals(mode == EditorMode.Object, availableById.getValue(id), "$id in $mode mode")
			}
		}

		val session = session(EditorMode.Object)
		val drawable = SelectionTarget.Drawable(session.model.value.drawables.first().id)
		session.toggleVisibility(drawable)
		assertFalse(session.model.value.drawables.first().isVisible)

		objectCommands(session, null, routing(null), OutlinerFoldHub(), SessionAvailability(session)).run("object.unhideAll")

		assertTrue(session.model.value.drawables.first().isVisible)
	}

	/** H with an active deformer toggles visibility across the full selection as one undo step. */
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

		objectCommands(session, handle, routing(null), OutlinerFoldHub(), SessionAvailability(session)).run("object.toggleVisibility")

		assertFalse(session.model.value.deformers.single().isVisible)
		assertFalse(session.model.value.drawables.single().isVisible)
		assertEquals("change.visibility.deformer", session.historyView.value.let { view -> view.steps[view.cursor].labelKey })
	}

	/** G over a UV editor in Object mode is a no-op with no viewport fallback. */
	@Test
	fun grabOverAUvEditorInObjectModeLatchesNothing() {
		val session = session(EditorMode.Object)
		val commands = transformCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertNull(session.activeUvOperator.value, "the UV operator refuses outside Edit mode")
		assertNull(session.activeMeshOperator.value)
		assertNull(session.activeObjectOperator.value, "and it must not fall back to the pointer's viewport")
	}

	/** G over a UV editor in Edit mode latches the UV operator. */
	@Test
	fun grabOverAUvEditorInEditModeLatchesTheUvOperator() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val commands = transformCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertEquals(uvArea, session.activeUvOperator.value?.areaId)
	}

	/** Box Select over a viewport ignores open keyform sheets when the pointer is not over them. */
	@Test
	fun boxSelectOverAViewportIgnoresALoneOpenSheet() {
		val session = session(EditorMode.Edit)
		val sheets = KeyformSheetViews()
		val sheet = RecordingSheet()
		sheets.register(sheetArea, sheet.surface)
		val commands =
			selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), sheets, bundledBrushSettings(), SessionAvailability(session))

		commands.run("mesh.boxSelect")

		assertFalse(sheet.armed, "the sheet is open but the pointer is not over it")
		assertEquals(viewportArea, (session.activeSelectTool.value as? ActiveSelectTool.BoxArmed)?.areaId)
	}

	/** Box Select over a keyform sheet arms that sheet's marquee only. */
	@Test
	fun boxSelectOverASheetArmsThatSheet() {
		val session = session(EditorMode.Edit)
		val sheets = KeyformSheetViews()
		val sheet = RecordingSheet()
		sheets.register(sheetArea, sheet.surface)
		val commands =
			selectCommands(session, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), sheets, bundledBrushSettings(), SessionAvailability(session))

		commands.run("mesh.boxSelect")

		assertTrue(sheet.armed)
		assertNull(session.activeSelectTool.value, "the viewport's box select stays unarmed")
	}

	/** Circle Select over a keyform sheet is a no-op with no viewport fallback. */
	@Test
	fun circleSelectOverASheetArmsNothing() {
		val session = session(EditorMode.Edit)
		val commands =
			selectCommands(session, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session))

		commands.run("mesh.circleSelect")

		assertNull(session.activeSelectTool.value, "a sheet hosts no brush and hands the gesture to no one")
	}

	/** Circle Select over a viewport arms the tool for that area. */
	@Test
	fun circleSelectOverAViewportArmsThere() {
		val session = session(EditorMode.Edit)
		val commands =
			selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session))

		commands.run("mesh.circleSelect")

		assertEquals(viewportArea, (session.activeSelectTool.value as? ActiveSelectTool.Circle)?.areaId)
	}

	/** Running a select tool again in the same area disarms it; running it in another area moves it there. */
	@Test
	fun aSelectToolRunAgainIsPutDownWhereItIsArmed() {
		val surfaces = listOf(HoveredSurface(viewportArea, SpaceKind.Viewport2D), HoveredSurface(uvArea, SpaceKind.UvEditor))

		for (id in listOf("mesh.boxSelect", "mesh.circleSelect")) {
			for (surface in surfaces) {
				val session = session(EditorMode.Edit)
				var hovered = surface
				val commands = selectCommands(session, CommandRouting { hovered }, KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session))

				commands.run(id)
				val tool = assertNotNull(session.activeSelectTool.value, "$id arms over ${surface.kind}")
				assertEquals(surface.areaId, tool.areaId)

				hovered = HoveredSurface("other-area", SpaceKind.Viewport2D)
				commands.run(id)
				assertEquals("other-area", session.activeSelectTool.value?.areaId, "$id over another area moves there")
				assertEquals(tool::class, session.activeSelectTool.value?.let { moved -> moved::class })

				commands.run(id)
				assertNull(session.activeSelectTool.value, "$id run again puts it down")
			}
		}
	}

	/** A toolbar button's tool acts in the button's own area, wherever the pointer is, and counts as on there alone. */
	@Test
	fun aToolbarButtonActsInItsOwnAreaOverTheHoveredOne() {
		val button = HoveredSurface(uvArea, SpaceKind.UvEditor)
		val elsewhere = HoveredSurface(viewportArea, SpaceKind.Viewport2D)
		val routing = CommandRouting { elsewhere }

		for (id in listOf("mesh.boxSelect", "mesh.circleSelect")) {
			val session = session(EditorMode.Edit)
			val command = selectCommands(session, routing, KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session)).single { command -> command.id == id }

			command.handler.run(button)
			assertEquals(uvArea, session.activeSelectTool.value?.areaId, id)
			assertEquals(listOf(true, false, true), listOf(button, elsewhere, null).map { argument -> command.isOn(argument) }, "$id: its own button, another area's, and a pie")

			command.handler.run(button)
			assertNull(session.activeSelectTool.value, "$id run again puts it down")
		}

		for ((id, kind) in listOf("mesh.grab" to MeshOperatorKind.Grab, "mesh.rotate" to MeshOperatorKind.Rotate, "mesh.scale" to MeshOperatorKind.Scale)) {
			val session = session(EditorMode.Edit).also { session -> session.selectAllMeshElements() }
			val command = transformCommands(session, routing, SessionAvailability(session)).single { command -> command.id == id }

			command.handler.run(button)
			assertEquals(ActiveOperator(kind, uvArea), session.activeUvOperator.value, id)
			assertNull(session.activeMeshOperator.value, "$id leaves the viewport under the pointer alone")
			assertEquals(listOf(true, false, true), listOf(button, elsewhere, null).map { argument -> command.isOn(argument) }, id)
		}

		val session = session(EditorMode.Edit)
		val brush = brushCommands(session, CommandRouting { button }, bundledBrushSettings(), SessionAvailability(session)).single { command -> command.id == "brush.push" }
		brush.handler.run(elsewhere)
		assertEquals(ArmedBrush(BrushKind.Push, viewportArea), session.armedBrush.value)
		assertEquals(listOf(false, true, true), listOf(button, elsewhere, null).map { argument -> brush.isOn(argument) })
		brush.handler.run(button)
		assertEquals(ArmedBrush(BrushKind.Push, uvArea, editsUvs = true), session.armedBrush.value)
		assertEquals(listOf(true, false, true), listOf(button, elsewhere, null).map { argument -> brush.isOn(argument) })
	}

	/** Toggles each brush in the hovered viewport or UV editor and ignores the other spaces. */
	@Test
	fun aBrushIsArmedAndPutDownInTheAreaUnderThePointer() {
		for ((commandId, brush) in listOf("brush.grab" to BrushKind.Grab, "brush.push" to BrushKind.Push, "brush.relax" to BrushKind.Relax, "brush.pinch" to BrushKind.Pinch)) {
			val session = session(EditorMode.Edit)
			var hovered = HoveredSurface(viewportArea, SpaceKind.Viewport2D)
			val command = brushCommands(session, CommandRouting { hovered }, bundledBrushSettings(), SessionAvailability(session)).single { command -> command.id == commandId }
			assertEquals(false, command.isOn(), commandId)

			command.handler.run(null)
			assertEquals(ArmedBrush(brush, viewportArea), session.armedBrush.value)
			assertEquals(true, command.isOn(), commandId)

			hovered = HoveredSurface(sheetArea, SpaceKind.KeyformSheet)
			command.handler.run(null)
			assertEquals(ArmedBrush(brush, viewportArea), session.armedBrush.value, "$commandId over the keyform sheet")

			hovered = HoveredSurface(uvArea, SpaceKind.UvEditor)
			command.handler.run(null)
			assertEquals(ArmedBrush(brush, uvArea, editsUvs = true), session.armedBrush.value, "$commandId moves to the UV editor")
			assertEquals(true, command.isOn(), commandId)
			command.handler.run(null)
			assertNull(session.armedBrush.value, "$commandId run again there puts it down")

			hovered = HoveredSurface("other-area", SpaceKind.Viewport2D)
			command.handler.run(null)
			assertEquals(ArmedBrush(brush, "other-area"), session.armedBrush.value)
			command.handler.run(null)
			assertNull(session.armedBrush.value, commandId)
		}
	}

	/** A falloff command updates the armed brush's curve regardless of pointer location, and is disabled when no brush is armed. */
	@Test
	fun aBrushFalloffIsPickedForTheArmedBrushAlone() {
		val session = session(EditorMode.Edit)
		val brushSettings = bundledBrushSettings()
		val byBrush = { BrushKind.entries.associateWith { brush -> brushSettings[brush] } }
		val atFirst = byBrush()
		val sharp =
			brushCommands(session, CommandRouting { HoveredSurface(sheetArea, SpaceKind.KeyformSheet) }, brushSettings, SessionAvailability(session))
				.single { command -> command.id == "brush.falloff.sharp" }
		assertEquals(false, sharp.isAvailable())
		sharp.handler.run(null)
		assertEquals(atFirst, byBrush())

		session.beginBrush(BrushKind.Pinch, viewportArea)
		assertEquals(true, sharp.isAvailable())
		assertEquals(false, sharp.isOn())
		sharp.handler.run(null)
		assertEquals(true, sharp.isOn())
		assertEquals(atFirst + (BrushKind.Pinch to atFirst.getValue(BrushKind.Pinch).copy(falloff = ProportionalFalloff.Sharp)), byBrush())
		assertNotEquals(ProportionalFalloff.Sharp, session.proportionalSettings.value.falloff, "proportional editing keeps its own")

		session.beginBrush(BrushKind.Grab, viewportArea)
		assertEquals(false, sharp.isOn(), "read for the brush in hand")
	}

	/** The last brush defaults to Grab; invoking it arms the last-used brush, disarms the active brush, or moves it to another area. */
	@Test
	fun theLastBrushIsArmedPutDownAndMoved() {
		val session = session(EditorMode.Edit)
		val brushSettings = bundledBrushSettings()
		var hovered = HoveredSurface(viewportArea, SpaceKind.Viewport2D)
		val last = brushCommands(session, CommandRouting { hovered }, brushSettings, SessionAvailability(session)).single { command -> command.id == "brush.last" }

		last.handler.run(null)
		assertEquals(ArmedBrush(BrushKind.Grab, viewportArea), session.armedBrush.value)
		last.handler.run(null)
		assertNull(session.armedBrush.value)

		brushSettings.noteArmed(BrushKind.Relax)
		last.handler.run(null)
		assertEquals(ArmedBrush(BrushKind.Relax, viewportArea), session.armedBrush.value)

		session.beginBrush(BrushKind.Pinch, viewportArea)
		hovered = HoveredSurface("other-area", SpaceKind.Viewport2D)
		last.handler.run(null)
		assertEquals(ArmedBrush(BrushKind.Pinch, "other-area"), session.armedBrush.value, "the brush in hand, not the one before it")
		last.handler.run(null)
		assertNull(session.armedBrush.value)

		hovered = HoveredSurface(uvArea, SpaceKind.UvEditor)
		last.handler.run(null)
		assertEquals(ArmedBrush(BrushKind.Relax, uvArea, editsUvs = true), session.armedBrush.value)
	}

	/** The brush pie opens where one of its brushes would arm: over a viewport, and over a UV editor while meshes are edited. */
	@Test
	fun theBrushPieOpensWhereABrushWouldArm() {
		val viewport = HoveredSurface(viewportArea, SpaceKind.Viewport2D)
		val uvEditor = HoveredSurface(uvArea, SpaceKind.UvEditor)
		val sheet = HoveredSurface(sheetArea, SpaceKind.KeyformSheet)

		for ((target, opensOver) in listOf(SelectionTarget.Drawable(LATTICE_RIG_ART) to setOf(viewport, uvEditor), SelectionTarget.Deformer(LATTICE_RIG_BODY) to setOf(viewport))) {
			for (hovered in listOf(viewport, uvEditor, sheet)) {
				val session = latticeRigSession(listOf(target))
				session.setMode(EditorMode.Edit)
				val commands = brushCommands(session, CommandRouting { hovered }, bundledBrushSettings(), SessionAvailability(session))

				commands.run("brush.pie")
				assertEquals(if (hovered in opensOver) PieMenuKind.Brush else null, session.activePieMenu.value, "$target over ${hovered.kind}")
				commands.run("brush.grab")
				assertEquals(hovered in opensOver, session.armedBrush.value != null, "$target over ${hovered.kind}: a brush arms just where the pie opens")
			}
		}
	}

	/** Brush commands are available for meshes and lattices, and disabled in Object mode, for bones, or with no open document. */
	@Test
	fun theBrushCommandsApplyWhereThereArePointsToBrush() {
		/** Asserts that all brush-arming commands share the same availability for [session] and returns it. */
		fun apply(session: EditorSession?): Boolean =
			brushCommands(session, routing(null), bundledBrushSettings(), SessionAvailability(session))
				.filter { command -> command.group != CommandFamily.BrushFalloff }
				.map { command -> command.isAvailable() }
				.distinct()
				.single()

		/** Whether brush-arming commands are available in [mode] with [selected] selected. */
		fun applies(mode: EditorMode, selected: SelectionTarget): Boolean {
			val session = latticeRigSession(listOf(selected))
			session.setMode(mode)
			assertEquals(mode, session.mode.value, "fixture: the mode is entered")

			return apply(session)
		}

		assertTrue(applies(EditorMode.Edit, SelectionTarget.Drawable(LATTICE_RIG_ART)))
		assertTrue(applies(EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		assertTrue(applies(EditorMode.Pose, SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		assertFalse(applies(EditorMode.Object, SelectionTarget.Drawable(LATTICE_RIG_ART)))
		assertFalse(applies(EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_TURN)))
		assertFalse(applies(EditorMode.Pose, SelectionTarget.Deformer(LATTICE_RIG_TURN)))
		assertFalse(apply(null))
	}

	/** A UV editor's brush buttons are live in Edit mode over meshes alone, where a viewport's are live over lattices as well. */
	@Test
	fun theUvEditorsBrushButtonsNeedMeshes() {
		val viewportButton = HoveredSurface(viewportArea, SpaceKind.Viewport2D)
		val uvButton = HoveredSurface(uvArea, SpaceKind.UvEditor)
		val cases =
			listOf(
				Triple(EditorMode.Edit, SelectionTarget.Drawable(LATTICE_RIG_ART), true to true),
				Triple(EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_BODY), true to false),
				Triple(EditorMode.Pose, SelectionTarget.Deformer(LATTICE_RIG_BODY), true to false),
				Triple(EditorMode.Edit, SelectionTarget.Deformer(LATTICE_RIG_TURN), false to false),
				Triple(EditorMode.Object, SelectionTarget.Drawable(LATTICE_RIG_ART), false to false),
			)

		for ((mode, selected, expected) in cases) {
			val session = latticeRigSession(listOf(selected))
			session.setMode(mode)
			assertEquals(mode, session.mode.value, "fixture: the mode is entered")

			for (command in brushCommands(session, routing(null), bundledBrushSettings(), SessionAvailability(session)).filter { command -> command.group == CommandFamily.Brush }) {
				assertEquals(expected, command.isAvailable(viewportButton) to command.isAvailable(uvButton), "${command.id} in $mode mode over $selected")
			}
		}
	}

	/** Grow and Shrink adjust the circle select radius by one step only while circle select is armed. */
	@Test
	fun growAndShrinkResizeTheCircle() {
		val session = session(EditorMode.Edit)
		val brushSettings = bundledBrushSettings()
		val starting = brushSettings.circleSelectSize
		val registry = CommandRegistry()
		registry.registerAll(selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), brushSettings, SessionAvailability(session)))

		registry.invoke("mesh.circleSelect.grow")
		assertEquals(starting, brushSettings.circleSelectSize, "with nothing armed")

		registry.invoke("mesh.circleSelect")
		registry.invoke("mesh.circleSelect.grow")
		registry.invoke("mesh.circleSelect.grow")
		registry.invoke("mesh.circleSelect.shrink")
		assertEquals(starting + ViewportSettings.BRUSH_SIZE_STEP, brushSettings.circleSelectSize)
	}

	/** Grow and Shrink resize the armed brush, or circle select when it is active over a brush. */
	@Test
	fun growAndShrinkResizeTheArmedBrush() {
		val session = session(EditorMode.Edit)
		val brushSettings = bundledBrushSettings()
		val starting = brushSettings[BrushKind.Grab].size
		val startingCircle = brushSettings.circleSelectSize
		val registry = CommandRegistry()
		registry.registerAll(selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), brushSettings, SessionAvailability(session)))

		session.beginBrush(BrushKind.Grab, viewportArea)
		registry.invoke("mesh.circleSelect.grow")
		registry.invoke("mesh.circleSelect.grow")
		registry.invoke("mesh.circleSelect.shrink")
		val grown = starting + ViewportSettings.BRUSH_SIZE_STEP
		assertEquals(grown to startingCircle, brushSettings[BrushKind.Grab].size to brushSettings.circleSelectSize)
		assertEquals(starting, brushSettings[BrushKind.Push].size, "a brush that is not armed keeps its size")

		registry.invoke("mesh.circleSelect")
		registry.invoke("mesh.circleSelect.shrink")
		assertEquals(grown to startingCircle - ViewportSettings.BRUSH_SIZE_STEP, brushSettings[BrushKind.Grab].size to brushSettings.circleSelectSize)
	}

	/** Switching select tools in the same area replaces the active tool instead of disarming it. */
	@Test
	fun oneSelectToolReplacesTheOther() {
		val session = session(EditorMode.Edit)
		val commands = selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session))

		commands.run("mesh.boxSelect")
		commands.run("mesh.circleSelect")
		assertIs<ActiveSelectTool.Circle>(session.activeSelectTool.value)

		commands.run("mesh.boxSelect")
		assertIs<ActiveSelectTool.BoxArmed>(session.activeSelectTool.value)
	}

	/** Running Box Select again over a keyform sheet disarms its marquee. */
	@Test
	fun boxSelectRunAgainOverASheetPutsItDown() {
		val session = session(EditorMode.Edit)
		val sheets = KeyformSheetViews()
		val sheet = RecordingSheet()
		sheets.register(sheetArea, sheet.surface)
		val commands = selectCommands(session, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)), sheets, bundledBrushSettings(), SessionAvailability(session))

		commands.run("mesh.boxSelect")
		assertTrue(sheet.armed)

		commands.run("mesh.boxSelect")
		assertFalse(sheet.armed)
	}

	/** Shift+D in Object mode duplicates off-viewport but skips the auto-grab. */
	@Test
	fun objectDuplicateSkipsTheAutoGrabOffAViewport() {
		val session = session(EditorMode.Object)
		val commands = topologyCommands(session, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)), SessionAvailability(session))

		commands.run("mesh.duplicate")

		assertEquals(2, session.model.value.drawables.size, "the duplicate itself still happened")
		assertNull(session.activeObjectOperator.value, "but nothing was grabbed in a viewport the pointer left")
	}

	/** Shift+D over a viewport auto-grabs in that viewport. */
	@Test
	fun objectDuplicateAutoGrabsInTheHoveredViewport() {
		val session = session(EditorMode.Object)
		val commands = topologyCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))

		commands.run("mesh.duplicate")

		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind)
		assertEquals(viewportArea, session.activeObjectOperator.value?.areaId)
	}

	/** Duplicating a part auto-grabs only when the part contains drawables. */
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

	/** Shift+D in Edit mode duplicates selected elements and grabs the copies. */
	@Test
	fun editDuplicateGrabsItsCopies() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val before = session.model.value
		val commands = topologyCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))

		commands.run("mesh.duplicate")

		assertTrue(session.model.value !== before, "the copies were made")
		assertEquals(ActiveOperator(MeshOperatorKind.Grab, viewportArea), session.activeMeshOperator.value)
		assertTrue(session.activeMeshOperatorPlacesNewVertices, "and the grab puts them in place")
	}

	/** With a brush armed in the hovered viewport, Duplicate, Rip, and transform commands are no-ops and emit no notice. */
	@Test
	fun anArmedBrushHoldsBackTheCommandsThatStartATransform() =
		runTest {
			val session = session(EditorMode.Edit).withFirstPointActive()
			session.beginBrush(BrushKind.Grab, viewportArea)
			assertTrue(session.brushArmedIn(viewportArea), "precondition: the brush is armed")
			val rips = mutableListOf<String?>()
			backgroundScope.launch { session.ripRequests.collect { areaId -> rips += areaId } }
			runCurrent()
			val before = session.model.value
			val stepCount = session.historyView.value.steps.size
			val overTheBrush = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
			val topology = topologyCommands(session, overTheBrush, SessionAvailability(session))
			val transform = transformCommands(session, overTheBrush, SessionAvailability(session))

			for ((commands, id) in listOf(topology to "mesh.duplicate", topology to "mesh.rip", topology to "mesh.vertexSlide", transform to "mesh.grab", transform to "mesh.scale", transform to "mesh.rotate")) {
				commands.run(id)
				runCurrent()

				assertSame(before, session.model.value, "$id changes no geometry")
				assertNull(session.activeMeshOperator.value, "$id starts no transform")
				assertNull(session.notice.value, "$id posts no notice")
			}

			assertEquals(stepCount, session.historyView.value.steps.size, "no step was recorded")
			assertTrue(rips.all { areaId -> areaId == null }, "no viewport was asked to rip")
			assertTrue(session.brushArmedIn(viewportArea), "and the brush is still armed")
		}

	/** A brush armed in one viewport does not block Duplicate or Rip in another viewport and remains armed. */
	@Test
	fun anArmedBrushLeavesAnotherViewportsCommandsAlone() =
		runTest {
			val otherArea = "viewport-2"
			val session = session(EditorMode.Edit).withFirstPointActive()
			session.beginBrush(BrushKind.Grab, viewportArea)
			val rips = mutableListOf<String?>()
			backgroundScope.launch { session.ripRequests.collect { areaId -> rips += areaId } }
			runCurrent()
			val commands = topologyCommands(session, routing(HoveredSurface(otherArea, SpaceKind.Viewport2D)), SessionAvailability(session))

			commands.run("mesh.rip")
			runCurrent()
			assertEquals(listOf<String?>(otherArea), rips)

			session.selectAllMeshElements()
			val before = session.model.value
			commands.run("mesh.duplicate")

			assertTrue(session.model.value !== before, "the copies were made")
			assertEquals(ActiveOperator(MeshOperatorKind.Grab, otherArea), session.activeMeshOperator.value)
			assertTrue(session.brushArmedIn(viewportArea))
		}

	/** Duplicate grabs nothing when no elements are copied; partial bone selection emits a notice. */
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

	/** Edit mode exposes only the topology commands applicable to the active element kind. */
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

	/** Outside Edit mode, Duplicate works in Object mode and Vertex Slide works on posed lattices. */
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
	 * Ids of topology and lattice commands currently available in [session].
	 *
	 * @param EditorSession session The session.
	 * @return Set<String> Available command ids.
	 */
	private fun availableTopologyCommands(session: EditorSession): Set<String> {
		val overViewport = routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		val availability = SessionAvailability(session)

		return (topologyCommands(session, overViewport, availability) + latticeCommands(session, overViewport, availability)).filter { command -> command.isAvailable() }.map { command -> command.id }.toSet()
	}

	/**
	 * Selects the first vertex of the first owner and makes it active.
	 *
	 * @return EditorSession This session.
	 */
	private fun EditorSession.withFirstPointActive(): EditorSession {
		val owner = meshSelection.value.owners.first()
		val point = MeshElement.Vertex(0)
		setMeshSelection(meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf<MeshElement>(point)), activeElement = ActiveMeshElement(owner, point)))

		return this
	}

	/** Non-gesture commands cancel a pending bone-extrude pull before running; Undo cancels only the pull. */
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

	/** Undo stays available during an active transform so it can cancel the gesture even with an empty stack. */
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

	/** In bone Edit mode, Duplicate grabs the copied bone; Extrude requires a hovered viewport. */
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

	/** Envelope radius/falloff commands latch only in bone Edit mode over a viewport. */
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

	/** G over a panel is a no-op with no fallback to a previously hovered viewport. */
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

	/** G over a viewport latches the mesh operator in that area. */
	@Test
	fun grabOverAViewportLatchesThere() {
		val session = session(EditorMode.Edit)
		session.selectAllMeshElements()
		val commands =
			transformCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), SessionAvailability(session))

		commands.run("mesh.grab")

		assertEquals(viewportArea, session.activeMeshOperator.value?.areaId)
	}

	/** Box Select over a panel arms nothing. */
	@Test
	fun boxSelectOverAPanelArmsNothing() {
		val session = session(EditorMode.Edit)
		val commands =
			selectCommands(
				session,
				routing(HoveredSurface("properties-1", SpaceKind.Properties)),
				KeyformSheetViews(),
				bundledBrushSettings(),
				SessionAvailability(session),
			)

		commands.run("mesh.boxSelect")

		assertNull(session.activeSelectTool.value)
	}

	/** A world snap over a panel emits a request with a null area id so no viewport overlay handles it. */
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

	/** Mesh-generation commands route to their respective launchers with the strip area id. */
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

	/** Mesh generation applies in Object mode and while Edit mode edits meshes, never over lattices or bones. */
	@Test
	fun meshGenerationAppliesInEditModeOnlyOverMeshes() {
		val art = SelectionTarget.Drawable(LATTICE_RIG_ART)
		val lattice = SelectionTarget.Deformer(LATTICE_RIG_BODY)
		val bone = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val model = latticeRigModelWithBoneChain().copy(atlas = PuppetAtlas(tiles = listOf(AtlasTile(AtlasTileId("t"), "Art", 4, 4))))

		fun availableIn(mode: EditorMode, vararg selected: SelectionTarget): Set<String> {
			val session = EditorSession(model)
			session.setSelection(Selection(selected.toSet(), selected.last()))
			session.setMode(mode)
			assertEquals(mode, session.mode.value, "the case must really be in $mode")

			return meshGenerationCommands(SessionAvailability(session), routing(null), {}, {}).filter { command -> command.isAvailable() }.map { command -> command.id }.toSet()
		}

		val both = setOf("mesh.generateFromArt", "mesh.generateQuad")
		assertEquals(both, availableIn(EditorMode.Object, art), "in Object mode")
		assertEquals(both, availableIn(EditorMode.Edit, art), "over a mesh")
		assertEquals(emptySet(), availableIn(EditorMode.Edit, lattice), "over a lattice")
		assertEquals(emptySet(), availableIn(EditorMode.Edit, bone), "over a bone")
		assertEquals(emptySet(), availableIn(EditorMode.Edit, art, lattice), "over a lattice with art selected beside it")
		assertEquals(emptySet(), availableIn(EditorMode.Pose, lattice), "in Pose mode")
	}

	/**
	 * Any mode that shows a mesh or a warp can set its default form, only a mode with points of one to select can reset, and
	 * only a mesh being edited has UVs to reset to.
	 */
	@Test
	fun theDefaultFormCommandsApplyWhereAFormIsShown() {
		val art = SelectionTarget.Drawable(LATTICE_RIG_ART)
		val lattice = SelectionTarget.Deformer(LATTICE_RIG_BODY)
		val bone = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		val set = "form.setDefault"
		val reset = "form.resetToDefault"
		val resetToUvs = "mesh.resetToUvShape"

		for ((mode, target, expected) in listOf(
			Triple(EditorMode.Object, art, setOf(set)),
			Triple(EditorMode.Edit, art, setOf(set, reset, resetToUvs)),
			Triple(EditorMode.Edit, lattice, setOf(set, reset)),
			Triple(EditorMode.Pose, lattice, setOf(set, reset)),
			Triple(EditorMode.Edit, bone, emptySet()),
			Triple(EditorMode.Pose, bone, emptySet()),
		)) {
			val session = EditorSession(latticeRigModelWithBoneChain())
			session.setSelection(Selection(setOf(target), target))
			session.setMode(mode)
			assertEquals(mode, session.mode.value, "the case must really be in $mode")

			val available = defaultFormCommands(session, SessionAvailability(session)).filter { command -> command.isAvailable() }.map { command -> command.id }.toSet()
			assertEquals(expected, available, "$mode over $target")
		}
	}

	/** A world snap over a viewport targets that area. */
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

	/** Cursor to Grid uses the hovered 2D viewport's grid step and is a no-op elsewhere. */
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

	/** Add pie is Object mode only; adding a bone parents the selection and enables `bone.addAngleParameter`. */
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

	/** Bone-naming commands are available whenever a bone is selected, in any mode. */
	@Test
	fun theBoneNameCommandsRenameTheSelectedBones() {
		val session = session(EditorMode.Object)
		val bones = boneCommands(session, routing(null), SessionAvailability(session))
		val names = bones.filter { command -> command.id == "bone.flipNames" || command.id == "bone.autoNameSides" }
		val nameOfBone = { session.model.value.deformers.single { deformer -> deformer is Deformer.Rotation }.name }

		assertEquals(2, names.size)
		assertTrue(names.none { command -> command.isAvailable() }, "art alone is no bone to rename")

		// Place the 2D cursor on +X so Auto-Name assigns the left side.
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

	/** Parent opens its pie only when drawables and a bone are selected together; other selections act directly. */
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

	/** Given the objects of a list row, Delete takes those in any mode and ungroups a part, whatever is selected. */
	@Test
	fun deleteTakesTheObjectsItIsGiven() {
		val session = session(EditorMode.Object)
		val delete = structureCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D))).first { command -> command.id == "object.delete" }
		val art = SelectionTarget.Drawable(DrawableId("a"))
		val warp = SelectionTarget.Deformer(DeformerId("w"))
		session.setSelection(Selection(setOf(art), art))
		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value)
		val stepsBefore = session.historyView.value.steps.size

		assertFalse(delete.isAvailable(), "the chord deletes no object in Edit mode")
		assertFalse(delete.isAvailable(Selection()), "there is nothing to delete")
		assertTrue(delete.isAvailable(Selection(setOf(warp), warp)))
		delete.handler.run(Selection(setOf(warp), warp))

		assertTrue(session.model.value.deformers.isEmpty())
		assertEquals(listOf(DrawableId("a")), session.model.value.drawables.map { drawable -> drawable.id }, "the selection is left alone")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one step")
	}

	/** Set Parent, Clear Parent, and Delete track Object-mode selection state. */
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

		// Verify Edit and Pose modes hide all structure commands for the same selections.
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

	/** Snap pie opens the UV pie over a UV editor outside Pose mode, and the world pie over a 2D viewport. */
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

	/** UV Mirror over a 2D viewport dispatches with a null area id, so no UV editor acts on it. */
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

	/** UV Mirror over a UV editor carries that area's id. */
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

	/** Camera lookup resolves by area id regardless of [SpaceKind]. */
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

	/** Overlay commands toggle only the hovered area's state; 2D-only overlays ignore UV editors. */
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

		// Axes, wireframe, tint, culling, dimming, and weights apply only to 2D viewports; UV editors must stay unchanged.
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

	/** Warp and bone overlay commands toggle independently on 2D viewports and are no-ops on UV editors. */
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
		assertTrue(uvOverlays.isAtDefaults, "a UV editor shows no deformer, so nothing flips")
		assertTrue(viewportOverlays.isAtDefaults, "and the 2D area's rows stay as they were")

		val overViewport = overlayCommands(hub, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), viewportPresent = true)
		overViewport.run("view.overlay.bones")
		assertFalse(viewportOverlays[OverlayToggle.Bones], "over the 2D viewport the bones flip off")
		assertFalse(viewportOverlays[OverlayToggle.Warps], "and the warps stay off")
		overViewport.run("view.overlay.warps")
		assertTrue(viewportOverlays[OverlayToggle.Warps], "the warps flip on")
		assertFalse(viewportOverlays[OverlayToggle.Bones], "and the bones stay off")
		overViewport.run("view.overlay.bones")
		assertTrue(viewportOverlays[OverlayToggle.Warps] && viewportOverlays[OverlayToggle.Bones], "both can be on at once")
	}

	/** Sidebar tab commands cycle the hovered area's tabs with wraparound. */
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

	/** Chrome toggles record per-area overrides that persist when application defaults change. */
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

	/** While posing bones, Select All, Invert, and by-kind bone selection act on whole bones. */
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
		val commands = selectCommands(session, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)), KeyformSheetViews(), bundledBrushSettings(), SessionAvailability(session))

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

	/** G and key-type commands adapt between whole-bone Pose mode and bone Edit mode. */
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
				selectCommands(session, overViewport, KeyformSheetViews(), bundledBrushSettings(), availability) +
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