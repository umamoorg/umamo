package org.umamo.ui.workspace.commands

import org.umamo.ui.action.CommandTable
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins which commands are scoped to specific spaces so palette filtering matches handler routing.
 *
 * Adding or removing a scope requires updating this map after verifying the handler is a no-op elsewhere.
 */
class CommandSpacesTableTest {
	/** The scoped commands, each with the spaces its handler acts in; every other command is Everywhere. */
	@Test
	fun theScopedCommandsAreExactlyThese() {
		val viewport = setOf(SpaceKind.Viewport2D)
		val uvEditor = setOf(SpaceKind.UvEditor)
		val outliner = setOf(SpaceKind.Outliner)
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
				"view.toggleToolbar" to workSurfaces,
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
				"brush.last" to workSurfaces,
				"brush.pie" to workSurfaces,
				"brush.grab" to workSurfaces,
				"brush.push" to workSurfaces,
				"brush.relax" to workSurfaces,
				"brush.pinch" to workSurfaces,
				"brush.falloff.smooth" to workSurfaces,
				"brush.falloff.sphere" to workSurfaces,
				"brush.falloff.root" to workSurfaces,
				"brush.falloff.inverseSquare" to workSurfaces,
				"brush.falloff.sharp" to workSurfaces,
				"brush.falloff.linear" to workSurfaces,
				"brush.falloff.constant" to workSurfaces,
				"brush.falloff.random" to workSurfaces,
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
				"outliner.expandHierarchy" to outliner,
				"outliner.collapseHierarchy" to outliner,
			)
		val actual =
			everyCommandTable()
				.mapNotNull { command -> (command.spaces as? SpaceScope.Only)?.let { scoped -> command.id to scoped.kinds } }
				.toMap()
		assertEquals(expected, actual)
	}

	/** Every UV command is scoped to the UV editor so it never leaks into a 2D viewport palette. */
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