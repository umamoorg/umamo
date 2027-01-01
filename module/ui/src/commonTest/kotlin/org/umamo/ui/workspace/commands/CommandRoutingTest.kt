package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests [CommandRouting], including intentional asymmetries such as UV editors blocking select tools in Pose
 * mode while still accepting transform targets.
 */
class CommandRoutingTest {
	private val viewportArea = "viewport-1"
	private val uvArea = "uv-1"
	private val sheetArea = "sheet-1"

	private fun routing(hovered: HoveredSurface?): CommandRouting = CommandRouting { hovered }

	/**
	 * Verifies that a hovered work surface wins strip placement, a hovered panel yields to the last work
	 * surface touched, an untouched shell yields to the workspace's first work surface, and with none of
	 * those the strip has no area (it shows nowhere).
	 */
	@Test
	fun theOperationStripGoesToAWorkSurfaceOrNowhere() {
		val lastWorkSurface = HoveredSurface(uvArea, SpaceKind.UvEditor)
		assertEquals(viewportArea, CommandRouting({ HoveredSurface(viewportArea, SpaceKind.Viewport2D) }, { lastWorkSurface }).operationStripArea())
		assertEquals(uvArea, CommandRouting({ HoveredSurface(uvArea, SpaceKind.UvEditor) }, { lastWorkSurface }).operationStripArea())
		assertEquals(uvArea, CommandRouting({ HoveredSurface(sheetArea, SpaceKind.KeyformSheet) }, { lastWorkSurface }).operationStripArea(), "a panel yields to the last work surface")
		assertEquals(uvArea, CommandRouting({ null }, { lastWorkSurface }).operationStripArea(), "no pointer at all still finds the last work surface")
		assertNull(CommandRouting({ HoveredSurface(sheetArea, SpaceKind.KeyformSheet) }, { null }).operationStripArea(), "never a panel")
		assertNull(routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)).operationStripArea(), "the default remembers no work surface and knows no workspace")

		// Fresh shell: no work surface touched yet, so the workspace default receives the strip.
		val untouched = CommandRouting({ HoveredSurface(sheetArea, SpaceKind.KeyformSheet) }, { null }, { viewportArea })
		assertEquals(viewportArea, untouched.operationStripArea(), "an untouched shell yields to the workspace's first work surface")
		assertEquals(uvArea, CommandRouting({ null }, { lastWorkSurface }, { viewportArea }).operationStripArea(), "the last touched still outranks the workspace default")
		assertEquals(uvArea, CommandRouting({ HoveredSurface(uvArea, SpaceKind.UvEditor) }, { null }, { viewportArea }).operationStripArea(), "and so does the hovered one")
		assertNull(CommandRouting({ null }, { null }, { null }).operationStripArea(), "a workspace of panels alone shows the strip nowhere")
		var workspaceDefault: String? = null
		val live = CommandRouting({ null }, { null }, { workspaceDefault })
		assertNull(live.operationStripArea())
		workspaceDefault = viewportArea
		assertEquals(viewportArea, live.operationStripArea(), "the workspace default is read per call, so a workspace switch is seen")
	}

	/**
	 * Capture framing uses the hovered viewport or falls back to the last-touched viewport, while
	 * [CommandRouting.viewportArea] keeps refusing the fallback.
	 */
	@Test
	fun aCaptureFramesTheHoveredViewportElseTheLastOneTouched() {
		val lastViewport = HoveredSurface("viewport-2", SpaceKind.Viewport2D)
		val overViewport = CommandRouting({ HoveredSurface(viewportArea, SpaceKind.Viewport2D) }, { null }, { null }, { lastViewport })
		assertEquals(viewportArea, overViewport.framedViewportArea(), "the hovered viewport wins")

		val overPanel = CommandRouting({ HoveredSurface(sheetArea, SpaceKind.KeyformSheet) }, { null }, { null }, { lastViewport })
		assertEquals("viewport-2", overPanel.framedViewportArea(), "a panel yields to the last viewport")
		assertNull(overPanel.viewportArea(), "while an acting command still finds no viewport")

		assertNull(CommandRouting({ HoveredSurface(uvArea, SpaceKind.UvEditor) }, { null }, { null }, { null }).framedViewportArea(), "no viewport touched yet")
	}

	private fun meshDrawable(): Drawable =
		Drawable(
			id = DrawableId("a"),
			name = "a",
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), intArrayOf(0, 1, 2)),
			geometryGrid = null,
		)

	/**
	 * A session in [mode], with the one mesh drawable selected so Edit mode has something to edit.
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
					deformers = emptyList(),
					drawables = listOf(meshDrawable()),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		val drawable = SelectionTarget.Drawable(DrawableId("a"))
		session.setSelection(Selection(setOf(drawable), drawable))
		session.setMode(mode)

		return session
	}

	/** areaOf names the hovered area only when that area hosts the asked-for kind. */
	@Test
	fun areaOfMatchesOnlyItsKind() {
		val overUv = routing(HoveredSurface(uvArea, SpaceKind.UvEditor))
		assertEquals(uvArea, overUv.areaOf(SpaceKind.UvEditor))
		assertNull(overUv.areaOf(SpaceKind.KeyformSheet), "a UV editor is not a sheet, even though both are hovered surfaces")
		assertNull(overUv.areaOf(SpaceKind.Viewport2D))
		assertNull(routing(null).areaOf(SpaceKind.UvEditor), "nothing hovered names no area")
	}

	/**
	 * [CommandRouting.hoveredAreaIdAnyKind] stays kind-agnostic for callers such as Select Linked that
	 * run in both viewports and UV editors.
	 */
	@Test
	fun hoveredAreaIdIsKindAgnostic() {
		assertEquals(uvArea, routing(HoveredSurface(uvArea, SpaceKind.UvEditor)).hoveredAreaIdAnyKind())
		assertEquals(sheetArea, routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)).hoveredAreaIdAnyKind())
		assertEquals("outliner-1", routing(HoveredSurface("outliner-1", SpaceKind.Outliner)).hoveredAreaIdAnyKind())
		assertNull(routing(null).hoveredAreaIdAnyKind())
	}

	/**
	 * Sweeps [SpaceKind.entries] so new kinds must define their routing behavior; only 2D viewports and
	 * UV editors return a transform target.
	 */
	@Test
	fun everySpaceKindResolves() {
		for (kind in SpaceKind.entries) {
			val areaId = "area-${kind.key}"
			val routing = routing(HoveredSurface(areaId, kind))

			assertEquals(areaId, routing.areaOf(kind), "${kind.name} names its own area")
			assertEquals(areaId, routing.hoveredAreaIdAnyKind(), "${kind.name} is reported kind-agnostically")

			for (other in SpaceKind.entries.filter { candidate -> candidate != kind }) {
				assertNull(routing.areaOf(other), "a hovered ${kind.name} must not answer as ${other.name}")
			}

			// Only 2D viewports and UV editors host transforms; other spaces return null.
			val expectedTarget =
				when (kind) {
					SpaceKind.UvEditor -> TransformTarget.Uv(areaId)
					SpaceKind.Viewport2D -> TransformTarget.Viewport(areaId)
					else -> null
				}
			assertEquals(expectedTarget, routing.transformTarget(), "${kind.name} transform target")
		}
	}

	/**
	 * A hovered panel reports its own area id, which owns no camera.
	 */
	@Test
	fun aPanelHoverNamesAnAreaThatOwnsNoCamera() {
		val overOutliner = routing(HoveredSurface("outliner-1", SpaceKind.Outliner))
		assertEquals("outliner-1", overOutliner.hovered()?.areaId)
		assertNull(overOutliner.areaOf(SpaceKind.Viewport2D), "the pointer is on a panel, not on a viewport")
		assertNull(overOutliner.areaOf(SpaceKind.KeyformSheet))
	}

	/**
	 * A hovered UV editor arms select tools in modes that edit UVs, and refuses them in Pose mode
	 * without falling back to a viewport.
	 */
	@Test
	fun selectToolArmsInAHoveredUvEditorOutsidePoseMode() {
		val routing = routing(HoveredSurface(uvArea, SpaceKind.UvEditor))
		assertEquals(uvArea, routing.selectToolArea(commandFixtureSession(EditorMode.Object)))
		assertEquals(uvArea, routing.selectToolArea(commandFixtureSession(EditorMode.Edit)))
		assertNull(routing.selectToolArea(commandFixtureSession(EditorMode.Pose)), "the UV editor is view-only in Pose mode")
		assertNull(routing.selectToolArea(null), "no document arms nothing")
	}

	/** Verifies an empty UV editor rejects select tools and transforms (hovered or explicit) without querying viewports. */
	@Test
	fun aUvEditorTakesToolsOnlyWhileItShowsSomething() {
		var shown = false
		val askedOf = ArrayList<String>()
		val routing =
			CommandRouting(
				{ HoveredSurface(uvArea, SpaceKind.UvEditor) },
				{ null },
				uvEditorShowsSurface = { areaId ->
					askedOf.add(areaId)
					shown
				},
			)

		for (mode in listOf(EditorMode.Object, EditorMode.Edit)) {
			val session = commandFixtureSession(mode)
			val aimed = routing.aimedAt(HoveredSurface("uv-2", SpaceKind.UvEditor))
			shown = false
			assertNull(routing.selectToolArea(session), "$mode mode")
			assertNull(aimed.selectToolArea(session), "$mode mode")
			assertNull(routing.transformTarget(), "$mode mode")
			assertNull(aimed.transformTarget(), "$mode mode")

			shown = true
			assertEquals(uvArea, routing.selectToolArea(session), "$mode mode")
			assertEquals("uv-2", aimed.selectToolArea(session), "$mode mode")
			assertEquals(TransformTarget.Uv(uvArea), routing.transformTarget(), "$mode mode")
			assertEquals(TransformTarget.Uv("uv-2"), aimed.transformTarget(), "$mode mode")
		}

		shown = false
		val overViewport = routing.aimedAt(HoveredSurface(viewportArea, SpaceKind.Viewport2D))
		assertEquals(viewportArea, overViewport.selectToolArea(commandFixtureSession(EditorMode.Object)))
		assertEquals(TransformTarget.Viewport(viewportArea), overViewport.transformTarget())
		assertEquals(setOf(uvArea, "uv-2"), askedOf.toSet())
	}

	/**
	 * Select tools arm only in a hovered viewport or UV editor, with no fallback.
	 */
	@Test
	fun selectToolArmsOnlyInAHoveredViewport() {
		val editing = session(EditorMode.Edit)
		assertEquals(viewportArea, routing(HoveredSurface(viewportArea, SpaceKind.Viewport2D)).selectToolArea(editing))
		assertNull(routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)).selectToolArea(editing))
		assertNull(routing(HoveredSurface("outliner-1", SpaceKind.Outliner)).selectToolArea(editing))
		assertNull(routing(null).selectToolArea(editing), "nothing hovered arms nothing")
	}

	/**
	 * Transforms over a hovered UV editor target it in every mode; beginUvOperator refuses Pose mode.
	 */
	@Test
	fun transformTargetsAHoveredUvEditorInEveryMode() {
		assertEquals(TransformTarget.Uv(uvArea), routing(HoveredSurface(uvArea, SpaceKind.UvEditor)).transformTarget())
	}

	/**
	 * Transforms run in the hovered viewport, or return null when the pointer is elsewhere.
	 */
	@Test
	fun transformRunsOnlyWhereThePointerIs() {
		val secondViewport = "viewport-2"
		assertEquals(
			TransformTarget.Viewport(secondViewport),
			routing(HoveredSurface(secondViewport, SpaceKind.Viewport2D)).transformTarget(),
			"the hovered viewport, not whichever one was touched first",
		)
		assertNull(
			routing(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)).transformTarget(),
			"a keyform sheet hosts no transform, and must not hand the gesture to a viewport",
		)
		assertNull(routing(HoveredSurface("logs-1", SpaceKind.Logs)).transformTarget())
		assertNull(routing(null).transformTarget(), "nothing hovered is nowhere to run it")
	}

	/** A toolbar button's surface overrides the hovered surface while leaving last-touched fallbacks unchanged. */
	@Test
	fun aButtonsSurfaceStandsInForTheHoveredOne() {
		val lastWorkSurface = HoveredSurface("viewport-2", SpaceKind.Viewport2D)
		val routing = CommandRouting({ HoveredSurface(viewportArea, SpaceKind.Viewport2D) }, { lastWorkSurface })

		val aimed = routing.aimedAt(HoveredSurface(uvArea, SpaceKind.UvEditor))
		assertEquals(TransformTarget.Uv(uvArea), aimed.transformTarget())
		assertEquals(uvArea, aimed.selectToolArea(session(EditorMode.Edit)))
		assertNull(aimed.viewportArea(), "a UV editor's button never reaches the viewport under the pointer")
		assertEquals("viewport-2", routing.aimedAt(HoveredSurface(sheetArea, SpaceKind.KeyformSheet)).operationStripArea())

		for (argument in listOf(null, "anything else")) {
			assertEquals(TransformTarget.Viewport(viewportArea), routing.aimedAt(argument).transformTarget(), "$argument leaves the hovered surface")
		}
	}

	/**
	 * The resolver is read on every call rather than captured once.
	 */
	@Test
	fun theResolverIsReadPerCall() {
		var hovered: HoveredSurface? = HoveredSurface(uvArea, SpaceKind.UvEditor)
		val routing = CommandRouting { hovered }
		assertEquals(TransformTarget.Uv(uvArea), routing.transformTarget())

		hovered = HoveredSurface(viewportArea, SpaceKind.Viewport2D)
		assertEquals(TransformTarget.Viewport(viewportArea), routing.transformTarget(), "the second call saw the new pointer state")
	}
}