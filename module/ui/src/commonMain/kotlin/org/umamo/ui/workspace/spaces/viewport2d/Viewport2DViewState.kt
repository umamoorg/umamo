package org.umamo.ui.workspace.spaces.viewport2d

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.workspace.ChromeVisibility
import org.umamo.ui.workspace.PersistentSpaceState
import org.umamo.ui.workspace.editorstate.OVERLAYS_MEMBER
import org.umamo.ui.workspace.editorstate.SIDEBAR_MEMBER
import org.umamo.ui.workspace.editorstate.booleanOf
import org.umamo.ui.workspace.editorstate.overlaysJsonOrNull
import org.umamo.ui.workspace.editorstate.restoreOverlays
import org.umamo.ui.workspace.editorstate.restoreSidebar
import org.umamo.ui.workspace.editorstate.sidebarJsonOrNull
import org.umamo.ui.workspace.sidebar.SidebarState

/** The AreaScope.spaceState key the 2D viewport parks its view state under, and its member in an area block (UMA § 7.3). */
internal const val VIEWPORT_VIEW_STATE_KEY = "viewport"

/** The member of the 2D viewport's block holding whether the area shows its tool toolbar, once the rigger chose. */
private const val TOOLBAR_MEMBER = "toolbar"

/**
 * Per-area view state shared between a 2D viewport's header and body via AreaScope.spaceState, persisted
 * in the document's editor state (UMA § 7.3).  The camera is saved separately as `cameras.viewport`.
 */
internal class Viewport2DViewState : PersistentSpaceState {
	/** Which overlays this area shows. */
	val overlays = ViewportOverlayState(OverlaySurface.Viewport2D)

	/** Whether the area shows its tool toolbar, using its own choice or the application's default. */
	val toolbar = ChromeVisibility()

	/** The area's sidebar: whether it is open, its width, the tab it shows, and the panels folded in it. */
	val sidebar = SidebarState()

	/**
	 * The 2D viewport's member of its area block.
	 *
	 * @return JsonObject The member, every known key named.
	 */
	override fun toJson(): JsonObject =
		buildJsonObject {
			put(OVERLAYS_MEMBER, overlays.overlaysJsonOrNull())
			put(TOOLBAR_MEMBER, JsonPrimitive(toolbar.choice))
			put(SIDEBAR_MEMBER, sidebar.sidebarJsonOrNull())
		}

	/**
	 * Takes the 2D viewport state a document was saved with.
	 *
	 * @param JsonObject tree The member as the file held it.
	 */
	override fun restore(tree: JsonObject) {
		overlays.restoreOverlays(tree[OVERLAYS_MEMBER] as? JsonObject)
		toolbar.choice = booleanOf(tree, TOOLBAR_MEMBER)
		sidebar.restoreSidebar(tree[SIDEBAR_MEMBER] as? JsonObject)
	}
}