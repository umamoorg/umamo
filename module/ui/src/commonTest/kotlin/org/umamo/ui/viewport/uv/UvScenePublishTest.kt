package org.umamo.ui.viewport.uv

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.render.ContentBounds
import org.umamo.render.puppet.IslandEdgeRole
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.OverlayColor
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.viewport.UvSceneContent
import org.umamo.ui.viewport.drawableOwnerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests [publishUvScene]: surface/extent publishing with Edit wireframe or Object islands, deduplication of
 * unchanged inputs, circle-stroke previews, density updates, and Object-only placement previews.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UvScenePublishTest {
	private val sizes = MeshOverlaySizes(3.5f, 1f, 2.5f)
	private val extent = ContentBounds(100f, 100f, 60f, 20f)

	@Test
	fun objectModePublishesTheIslandsOverThePage() =
		runTest {
			val publish = publishing(uvObjectSession())

			val pushed = publish.service.pushedUvContents.single()
			assertEquals("uv", pushed.areaId)
			val content = pushed.content as UvSceneContent.AtlasPage
			assertEquals(0, content.pageIndex)
			val islands = assertNotNull(content.overlay, "the islands ride the page")
			assertEquals(MeshOverlayKind.Islands, islands.overlay.kind)
			assertEquals(setOf(UV_RIG_QUAD, UV_RIG_OTHER), islands.overlay.meshes.map { mesh -> mesh.drawableOwnerId }.toSet(), "every shown island")
			assertNull(content.placement, "and no drag preview while nothing drags")
			assertEquals(extent, pushed.islandExtent, "with the extent beside it")
		}

	@Test
	fun aPlacementDrivePublishesItsPreviewOverThePage() =
		runTest {
			val session = uvObjectSession(model = uvRigPlacedModel())
			val publish = publishing(session)
			val drag = uvRigPlacementDrag(session.model.value)

			publish.placement.value = UvPlacementScene(drag, null)
			runCurrent()

			assertEquals(2, publish.service.pushedUvContents.size, "a drive publishes")
			val content = publish.service.pushedUvContents.last().content as UvSceneContent.AtlasPage
			val preview = assertNotNull(content.placement)
			assertEquals(1, preview.crops.size, "the mover's crop rides the page")
			assertSame(drag.previewPositionsById.getValue(UV_RIG_QUAD), assertNotNull(content.overlay).positionsByOwner[ElementOwner.Drawable(UV_RIG_QUAD)], "with the island moved beside it")

			publish.placement.value = UvPlacementScene(uvRigPlacementDrag(session.model.value, deltaTexels = 20f), null)
			runCurrent()
			assertEquals(3, publish.service.pushedUvContents.size, "every drive publishes")

			publish.placement.value = UvPlacementScene(null, null)
			runCurrent()
			assertNull((publish.service.pushedUvContents.last().content as UvSceneContent.AtlasPage).placement, "the end takes it down")
		}

	@Test
	fun editModePublishesNoPlacement() =
		runTest {
			val session = uvEditSession(model = uvRigPlacedModel())
			val publish = publishing(session)
			val drag = uvRigPlacementDrag(session.model.value)

			publish.placement.value = UvPlacementScene(drag, PlacementGhost(session.model.value.atlas, UV_RIG_PAGE_SIDE, emptyList()))
			runCurrent()

			assertTrue(publish.service.pushedUvContents.all { pushed -> (pushed.content as UvSceneContent.AtlasPage).placement == null }, "Edit mode draws the wireframe alone")
			assertEquals(MeshOverlayKind.Edit, assertNotNull(publish.service.pushedUvContents.last().content.overlay).overlay.kind)
		}

	@Test
	fun editPairsTheOverlayWithTheContent() =
		runTest {
			val session = uvEditSession()
			val publish = publishing(session)

			val pushed = publish.service.pushedUvContents.single()
			val content = pushed.content as UvSceneContent.AtlasPage
			assertEquals(0, content.pageIndex)
			val overlay = assertNotNull(content.overlay, "the wireframe rides the page")
			assertEquals(listOf(UV_RIG_QUAD), overlay.overlay.meshes.map { mesh -> mesh.drawableOwnerId })
			assertSame(publish.scene.value.geometries.first().positions, overlay.positionsByOwner[ElementOwner.Drawable(UV_RIG_QUAD)], "over the shown positions")

			session.setMode(EditorMode.Object)
			runCurrent()
			assertEquals(2, publish.service.pushedUvContents.size, "leaving Edit publishes once more")
			assertEquals(MeshOverlayKind.Islands, assertNotNull(publish.service.pushedUvContents.last().content.overlay).overlay.kind, "trading the wireframe for the islands")
		}

	@Test
	fun aPageSwitchPublishesOnce() =
		runTest {
			val publish = publishing(uvEditSession())
			val overlay = publish.service.pushedUvContents.single().content.overlay

			val shown = publish.scene.value
			publish.scene.value = UvShownScene(UvSceneContent.AtlasPage(1), shown.islandExtent, shown.model, shown.geometries, shown.frontRankById, shown.scrimColor)
			runCurrent()

			assertEquals(2, publish.service.pushedUvContents.size)
			val switched = publish.service.pushedUvContents.last().content as UvSceneContent.AtlasPage
			assertEquals(1, switched.pageIndex, "the new page")
			assertSame(overlay, switched.overlay, "with the same wireframe, nothing of it having changed")
		}

	@Test
	fun aStrokePublishesOnceAndItsCommitSettles() =
		runTest {
			val session = uvEditSession()
			val publish = publishing(session)
			val stroke = MeshSelectionOps.add(session.meshSelection.value, UV_RIG_QUAD, MeshElement.Vertex(2))

			publish.stroke.value = stroke
			runCurrent()
			assertEquals(2, publish.service.pushedUvContents.size, "the live stroke publishes")
			val painted = assertNotNull(publish.service.pushedUvContents.last().content.overlay)
			assertEquals(2, painted.overlay.meshes.single().vertexFlags[2].toInt(), "showing what it painted")
			assertNull(session.meshPreviewSelection.value, "through the area alone, not the session's preview")

			// Committing the stroke clears the preview; the resulting wireframe is unchanged.
			session.setMeshSelection(stroke)
			publish.stroke.value = null
			runCurrent()
			assertEquals(2, publish.service.pushedUvContents.size, "the commit settles without another publish")
		}

	/** The islands' outline roles in the last published overlay, by drawable. */
	private fun Publishing.islandEdges(): Map<DrawableId?, IslandEdgeRole?> =
		assertNotNull(service.pushedUvContents.last().content.overlay)
			.overlay
			.meshes
			.associate { mesh -> mesh.drawableOwnerId to (mesh.style as? MeshStyle.Island)?.colors?.edge }

	@Test
	fun anObjectStrokePublishesWhatItPaintsAndItsCommitShowsTheActive() =
		runTest {
			val session = uvObjectSession()
			val publish = publishing(session)
			val other = SelectionTarget.Drawable(UV_RIG_OTHER)
			val stroke = Selection(session.selection.value.targets + other, other)

			session.setPreviewSelection(stroke)
			runCurrent()
			assertEquals(2, publish.service.pushedUvContents.size, "the live stroke publishes, whichever editor paints it")
			assertEquals(mapOf<DrawableId?, IslandEdgeRole?>(UV_RIG_QUAD to IslandEdgeRole.Selected, UV_RIG_OTHER to IslandEdgeRole.Selected), publish.islandEdges(), "with nothing active yet")

			session.setSelection(stroke)
			session.setPreviewSelection(null)
			runCurrent()
			assertEquals(3, publish.service.pushedUvContents.size, "the commit publishes once")
			assertEquals(mapOf<DrawableId?, IslandEdgeRole?>(UV_RIG_QUAD to IslandEdgeRole.Selected, UV_RIG_OTHER to IslandEdgeRole.Active), publish.islandEdges(), "for the island it made active")
		}

	@Test
	fun identicalInputsPublishNothing() =
		runTest {
			val session = uvEditSession(elements = listOf(MeshElement.Vertex(0)))
			val publish = publishing(session)

			val shown = publish.scene.value
			publish.scene.value = UvShownScene(shown.content, shown.islandExtent, shown.model, shown.geometries, shown.frontRankById, shown.scrimColor)
			session.setMeshSelection(session.meshSelection.value)
			publish.sizes.value = sizes.copy()
			runCurrent()

			assertEquals(1, publish.service.pushedUvContents.size, "a new scene value, the same selection, and equal sizes show the same")
		}

	@Test
	fun aDensityChangeRepublishes() =
		runTest {
			val publish = publishing(uvEditSession())
			val before = assertNotNull(publish.service.pushedUvContents.single().content.overlay)

			publish.sizes.value = MeshOverlaySizes(7f, 2f, 5f)
			runCurrent()

			val after = assertNotNull(publish.service.pushedUvContents.last().content.overlay)
			assertEquals(2, publish.service.pushedUvContents.size)
			assertEquals(MeshOverlaySizes(7f, 2f, 5f), after.overlay.sizes, "at the new sizes")
			assertSame(before.positionsByOwner[ElementOwner.Drawable(UV_RIG_QUAD)], after.positionsByOwner[ElementOwner.Drawable(UV_RIG_QUAD)], "over the same positions")
		}

	/**
	 * The publish's inputs a case drives, and the stub recording what it published.
	 *
	 * @property StubPuppetViewportService          service   The stub.
	 * @property MutableStateFlow<UvShownScene>     scene     What the area shows.
	 * @property MutableStateFlow<MeshSelection?>   stroke    The area's circle stroke.
	 * @property MutableStateFlow<MeshOverlaySizes> sizes     The overlay sizes.
	 * @property MutableStateFlow<UvPlacementScene> placement The area's placement scene.
	 */
	private class Publishing(
		val service: StubPuppetViewportService,
		val scene: MutableStateFlow<UvShownScene>,
		val stroke: MutableStateFlow<MeshSelection?>,
		val sizes: MutableStateFlow<MeshOverlaySizes>,
		val placement: MutableStateFlow<UvPlacementScene>,
	)

	/**
	 * Starts the publish for area "uv" over [session], showing the rig's page with the edit's meshes on it in
	 * Edit mode and both rig meshes otherwise, on the test's scheduler, and lets it settle.
	 *
	 * @param EditorSession session The session.
	 * @return Publishing The inputs and the stub.
	 */
	private fun TestScope.publishing(session: EditorSession): Publishing {
		val model = session.model.value
		val shown = if (session.mode.value == EditorMode.Edit) session.meshSelection.value.drawableIds else listOf(UV_RIG_QUAD, UV_RIG_OTHER)
		val publishing =
			Publishing(
				StubPuppetViewportService(),
				MutableStateFlow(UvShownScene(UvSceneContent.AtlasPage(0), extent, model, uvRigGeometries(model, uvRigPageFrame(), shown), emptyMap(), OverlayColor(0f, 0f, 0f, 0.5f))),
				MutableStateFlow(null),
				MutableStateFlow(sizes),
				MutableStateFlow(UvPlacementScene(null, null)),
			)
		backgroundScope.launch {
			publishUvScene(publishing.service, "uv", session, publishing.scene, publishing.stroke, publishing.sizes, publishing.placement, StandardTestDispatcher(testScheduler))
		}
		runCurrent()

		return publishing
	}
}