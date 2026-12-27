package org.umamo.ui.workspace.commands

import org.umamo.ui.action.CommandTable
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins which commands are scoped to a space, and to which.
 *
 * A scope is read off what a handler's routing does, which no test can derive - so the table is pinned
 * whole instead.  A command that gains or loses a scope must change this map, which is the moment to
 * check the handler really is a no-op everywhere else: a scope narrower than its handler hides a
 * command that would have run, and the palette is the only place that shows.
 */
class CommandSpacesTableTest {
	/** The scoped commands, each with the spaces its handler acts in; every other command is Everywhere. */
	@Test
	fun theScopedCommandsAreExactlyThese() {
		val viewport = setOf(SpaceKind.Viewport2D)
		val uvEditor = setOf(SpaceKind.UvEditor)
		val workSurfaces = setOf(SpaceKind.Viewport2D, SpaceKind.UvEditor)
		val workSurfacesAndSheet = setOf(SpaceKind.Viewport2D, SpaceKind.UvEditor, SpaceKind.KeyformSheet)
		val keyableSurfaces = setOf(SpaceKind.KeyformSheet, SpaceKind.Properties, SpaceKind.Viewport2D)
		val expected =
			mapOf(
				"view.fit" to workSurfaces,
				"view.zoomActualSize" to workSurfaces,
				"view.zoomIn" to workSurfaces,
				"view.zoomOut" to workSurfaces,
				"view.zoomInCoarse" to workSurfaces,
				"view.zoomOutCoarse" to workSurfaces,
				"view.zoomRegion" to workSurfaces,
				"view.frameSelected" to workSurfaces,
				"view.overlay.all" to workSurfaces,
				"view.overlay.grid" to workSurfaces,
				"view.overlay.axes" to viewport,
				"view.toggleToolbar" to viewport,
				"view.toggleSidebar" to workSurfaces,
				"view.sidebar.nextTab" to workSurfaces,
				"view.sidebar.previousTab" to workSurfaces,
				"view.overlay.cursor" to workSurfaces,
				"view.overlay.info" to workSurfaces,
				"view.overlay.selectionTint" to viewport,
				"view.overlay.warps" to viewport,
				"view.overlay.bones" to viewport,
				"view.overlay.boneEnvelopes" to viewport,
				"view.overlay.wireframe" to viewport,
				"view.overlay.wireframeCulling" to viewport,
				"view.overlay.weights" to viewport,
				"view.overlay.weightWarnings" to viewport,
				"view.overlay.dimBackFacing" to viewport,
				"frame.all" to workSurfacesAndSheet,
				"mesh.grab" to workSurfaces,
				"mesh.scale" to workSurfaces,
				"mesh.rotate" to workSurfaces,
				"bone.envelopeRadius" to viewport,
				"bone.envelopeFalloff" to viewport,
				"mesh.toShape.cylinder" to viewport,
				"mesh.toShape.sphere" to viewport,
				"mesh.boxSelect" to workSurfacesAndSheet,
				"mesh.circleSelect" to workSurfaces,
				"mesh.selectLinkedAtCursor" to workSurfaces,
				"mesh.selectLinked" to workSurfaces,
				"edit.switchObjectUnderCursor" to viewport,
				"snap.cursorToGrid" to viewport,
				"snap.cursorToSelected" to viewport,
				"snap.cursorToActive" to viewport,
				"snap.selectionToGrid" to viewport,
				"snap.selectionToCursor" to viewport,
				"snap.selectionToCursorOffset" to viewport,
				"snap.selectionToActive" to viewport,
				"uv.mirrorU" to uvEditor,
				"uv.mirrorV" to uvEditor,
				"uv.snap.selectionToPixels" to uvEditor,
				"uv.snap.selectionToCursor" to uvEditor,
				"uv.snap.selectionToCursorOffset" to uvEditor,
				"uv.snap.selectionToGrid" to uvEditor,
				"uv.snap.cursorToPixels" to uvEditor,
				"uv.snap.cursorToSelected" to uvEditor,
				"uv.snap.cursorToGrid" to uvEditor,
				"uv.page.next" to uvEditor,
				"uv.page.previous" to uvEditor,
				"uv.page.followSelection" to uvEditor,
				"uv.pinPlacement" to uvEditor,
				"uv.unpinPlacement" to uvEditor,
				"mesh.extrude" to viewport,
				"mesh.rip" to viewport,
				"mesh.vertexSlide" to viewport,
				"keyform.insert" to keyableSurfaces,
				"keyform.delete" to keyableSurfaces,
				"keyform.insertPie" to viewport,
			)
		val actual =
			everyCommandTable()
				.mapNotNull { command -> (command.spaces as? SpaceScope.Only)?.let { scoped -> command.id to scoped.kinds } }
				.toMap()
		assertEquals(expected, actual)
	}

	/**
	 * Every texture-coordinate command is scoped.  The one leak this dimension exists to close is a command
	 * of the UV table listed over a 2D viewport, so a new one that forgets its scope fails here by name rather
	 * than waiting to be noticed in the palette.
	 */
	@Test
	fun everyUvCommandIsScoped() {
		val uvCommands = everyCommandTable().filter { command -> command.table == CommandTable.Uv }
		assertTrue(uvCommands.isNotEmpty(), "the table must actually hold uv commands for this to mean anything")

		for (command in uvCommands) {
			assertEquals(SpaceScope.UvEditor, command.spaces, "${command.id} must be scoped to the UV editor")
		}
	}

	/**
	 * The keyform sheet's own commands stay Everywhere on purpose: their sheet lookup falls back to the
	 * lone open sheet, so they run from the palette over a viewport, and scoping them to the sheet would
	 * hide commands that work.
	 */
	@Test
	fun theSheetCommandsWithAFallbackStayEverywhere() {
		val byId = everyCommandTable().associateBy { command -> command.id }

		for (id in listOf("keyform.deleteSelectedKeys", "keyform.nudgeKeyLeft", "keyform.nudgeKeyRight", "keyform.frameAll")) {
			assertEquals(SpaceScope.Everywhere, byId.getValue(id).spaces, "$id reaches the lone open sheet from anywhere")
		}
	}
}