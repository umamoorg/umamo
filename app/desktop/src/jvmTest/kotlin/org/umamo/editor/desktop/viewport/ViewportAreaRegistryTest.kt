package org.umamo.editor.desktop.viewport

import org.umamo.render.ContentBounds
import org.umamo.render.DecodedImage
import org.umamo.render.FrameOverlays
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.DeformerId
import org.umamo.ui.viewport.AreaCameraKey
import org.umamo.ui.viewport.AreaOverlays
import org.umamo.ui.viewport.CameraSurface
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.UvSceneContent
import org.umamo.ui.viewport.withHoveredDeformer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins how area scene routing is published for the render loop and camera fitting.
 */
class ViewportAreaRegistryTest {
	private fun image(width: Int = 4, height: Int = 4): DecodedImage =
		DecodedImage(ByteArray(width * height * 4), width, height)

	/**
	 * A registered UV area reads as a UV scene, not as a puppet.
	 *
	 * Regression: when kind and content were collapsed into one value, the kind write was dropped,
	 * leaving UV areas classified as Puppet2D and fitting them to puppet bounds instead of the page.
	 */
	@Test
	fun registeringAUvSceneMarksTheAreaAsUv() {
		val registry = ViewportAreaRegistry()
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
		val slot = registry.areas.getValue("uv")
		assertEquals(RenderScene.UvScene, slot.scene, "a UV area must not read as a puppet area")
		assertEquals(UvSceneContent.AtlasPage(0), slot.uvContent, "and it carries the content it registered with")
	}

	/** A puppet area stays a puppet area, and carries no UV surface. */
	@Test
	fun registeringAPuppetAreaLeavesItAPuppet() {
		val registry = ViewportAreaRegistry()
		registry.register("puppet")
		val slot = registry.areas.getValue("puppet")
		assertEquals(RenderScene.Puppet2D, slot.scene, "the puppet area keeps the puppet scene")
		assertNull(slot.uvContent, "and has no UV surface to draw")
	}

	/** Retargeting a UV area replaces both kind and payload. */
	@Test
	fun retargetingReplacesTheWholeSurface() {
		val registry = ViewportAreaRegistry()
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
		val slot = registry.areas.getValue("uv")

		val layer = image()
		registry.setUvSceneContent("uv", UvSceneContent.SourceLayer("layer", layer), null)
		assertEquals(UvSceneContent.SourceLayer("layer", layer), slot.uvContent, "the layer view replaces the page view whole")
		assertEquals(RenderScene.UvScene, slot.scene, "and it is still a UV area")

		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(2), null)
		assertEquals(UvSceneContent.AtlasPage(2), slot.uvContent, "and switching back replaces it whole again")
	}

	/** Retargeting never turns a puppet area into a UV area; that split is fixed at registration. */
	@Test
	fun retargetingIgnoresAPuppetArea() {
		val registry = ViewportAreaRegistry()
		registry.register("puppet")
		registry.setUvSceneContent("puppet", UvSceneContent.AtlasPage(1), null)
		val slot = registry.areas.getValue("puppet")
		assertEquals(RenderScene.Puppet2D, slot.scene, "a puppet area is not retargetable into a UV scene")
		assertNull(slot.uvContent, "and takes on no UV surface")
	}

	/** An unregistered area is a no-op since requests can outlive their area. */
	@Test
	fun retargetingAnUnknownAreaDoesNothing() {
		val registry = ViewportAreaRegistry()
		registry.setUvSceneContent("gone", UvSceneContent.AtlasPage(0), null)
		assertTrue(registry.areas.isEmpty(), "no slot is conjured for an area that never registered")
	}

	/**
	 * Closing a split sibling registers the surviving area before releasing the old leaf; the slot
	 * must remain a UV area afterwards.
	 */
	@Test
	fun aReRegisteredUvAreaSurvivesTheOverlap() {
		val registry = ViewportAreaRegistry()
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(1), null)
		registry.unregister("uv")
		val slot = registry.areas.getValue("uv")
		assertEquals(RenderScene.UvScene, slot.scene, "the surviving hold keeps the area a UV scene")
		assertEquals(UvSceneContent.AtlasPage(1), slot.uvContent, "with the content the rebuilt leaf registered")
	}

	/**
	 * Switching an area's editor type in place retargets the slot, clearing the old surface, camera,
	 * and cached frame so the new space does not draw the old space's content.
	 */
	@Test
	fun switchingAUvEditorToAViewportInPlaceRetargetsTheSlot() {
		val registry = ViewportAreaRegistry()
		val pageBounds = ContentBounds(0f, 0f, 4096f, 4096f)
		val puppetBounds = ContentBounds(-600f, -900f, 1200f, 1800f)
		registry.registerUvScene("area", UvSceneContent.AtlasPage(0), null)
		val slot = registry.areas.getValue("area")
		val pageCamera = registry.establishCamera(slot, "area", 800, 600) { _, _ -> pageBounds }

		// During a space switch, the viewport registers while the UV editor still holds the area, then the editor lets go.
		registry.register("area")
		registry.unregister("area")

		assertEquals(slot, registry.areas["area"], "the slot survives the switch - the area never went unheld")
		assertEquals(RenderScene.Puppet2D, slot.scene, "and now reads as a puppet area")
		assertNull(slot.uvContent, "with no UV surface left to draw")
		assertNull(slot.camera, "and no camera, so the engine establishes the puppet's view")
		assertNull(slot.imageState.value, "and no last frame of the page to show under the viewport's overlays")
		val puppetCamera = registry.establishCamera(slot, "area", 800, 600) { _, _ -> puppetBounds }
		assertEquals(ViewportCamera.fit(puppetBounds, 800, 600), puppetCamera, "the puppet is fitted, not framed by the page's camera")

		// Switching back restores each surface's own view for the area.
		registry.registerUvScene("area", UvSceneContent.AtlasPage(0), null)
		registry.unregister("area")
		assertEquals(RenderScene.UvScene, slot.scene)
		assertEquals(pageCamera, registry.establishCamera(slot, "area", 800, 600) { _, _ -> error("the page's view is remembered, not refitted") })
	}

	/** Re-registering the same space keeps its camera and frame. */
	@Test
	fun reRegisteringTheSameSpaceKeepsTheView() {
		val registry = ViewportAreaRegistry()
		registry.register("area")
		val slot = registry.areas.getValue("area")
		val camera = registry.establishCamera(slot, "area", 800, 600) { _, _ -> ContentBounds(0f, -100f, 100f, 100f) }

		registry.register("area")
		registry.unregister("area")

		assertEquals(camera, slot.camera)
		assertEquals(camera, slot.cameraState.value)
	}

	/**
	 * A camera seeded before an area registers opens that surface directly instead of fitting
	 * (docs/format/UMA.md § 7.3).  A seed applies only to its own surface kind.
	 */
	@Test
	fun aSeededCameraIsWhatTheAreaOpensOn() {
		val registry = ViewportAreaRegistry()
		val saved = ViewportCamera(120f, -340f, 2.5f)
		registry.seedCameras(
			mapOf(
				AreaCameraKey("viewport", CameraSurface.Viewport) to saved,
				AreaCameraKey("never-shown", CameraSurface.Viewport) to ViewportCamera(1f, 1f, 1f),
				AreaCameraKey("now-a-uv-editor", CameraSurface.Viewport) to ViewportCamera(2f, 2f, 2f),
			),
		)
		registry.register("viewport")
		registry.register("fresh")
		registry.registerUvScene("now-a-uv-editor", UvSceneContent.AtlasPage(0), null)
		val fitBounds = ContentBounds(0f, -100f, 100f, 100f)

		val restored = registry.establishCamera(registry.areas.getValue("viewport"), "viewport", 800, 600) { _, _ -> error("a seeded area must not fit") }
		val fitted = registry.establishCamera(registry.areas.getValue("fresh"), "fresh", 800, 600) { _, _ -> fitBounds }
		val otherSurface = registry.establishCamera(registry.areas.getValue("now-a-uv-editor"), "now-a-uv-editor", 800, 600) { _, _ -> fitBounds }

		assertEquals(saved, restored)
		assertEquals(ViewportCamera.fit(fitBounds, 800, 600), fitted, "an area with nothing saved fits its content, as before")
		assertEquals(ViewportCamera.fit(fitBounds, 800, 600), otherSurface, "a view saved for the puppet is not applied to a texture")
		assertEquals(ViewportCamera(2f, 2f, 2f), registry.cameras()[AreaCameraKey("now-a-uv-editor", CameraSurface.Viewport)], "and stays remembered for the day the area shows a viewport again")
		assertTrue(AreaCameraKey("never-shown", CameraSurface.Viewport) in registry.cameras(), "every remembered camera is readable for the next save")
	}

	/**
	 * Refitting the puppet's views reaches the areas showing it now and the views remembered for later, and leaves
	 * every UV view alone.
	 */
	@Test
	fun refittingThePuppetViewsReachesShownAndPutAwayAreas() {
		val registry = ViewportAreaRegistry()
		val oldBounds = ContentBounds(0f, -1200f, 1200f, 1200f)
		val newBounds = ContentBounds(0f, -6000f, 4000f, 6000f)
		val pageBounds = ContentBounds(0f, 0f, 4096f, 4096f)

		// One area shows the puppet, one a workspace switch put away, and one went on to the UV editor.
		registry.register("shown")
		registry.register("put-away")
		registry.register("uv-now")

		for (areaId in listOf("shown", "put-away", "uv-now")) {
			registry.establishCamera(registry.areas.getValue(areaId), areaId, 800, 600) { _, _ -> oldBounds }
		}

		registry.unregister("put-away")
		registry.registerUvScene("uv-now", UvSceneContent.AtlasPage(0), null)
		registry.unregister("uv-now")
		val uvSlot = registry.areas.getValue("uv-now")
		registry.establishCamera(uvSlot, "uv-now", 800, 600) { _, _ -> pageBounds }
		registry.pan("uv-now", 40f, 20f)
		val pageView = uvSlot.camera

		registry.refitPuppetViews()

		val refitted = ViewportCamera.fit(newBounds, 800, 600)
		assertEquals(pageView, registry.establishCamera(uvSlot, "uv-now", 800, 600) { _, _ -> error("a UV view is not refitted") })
		assertEquals(refitted, registry.establishCamera(registry.areas.getValue("shown"), "shown", 800, 600) { _, _ -> newBounds }, "the area on screen refits")
		assertEquals(refitted, registry.establishCamera(registry.areas.getValue("shown"), "shown", 800, 600) { _, _ -> error("one refit is enough") })

		registry.register("put-away")
		registry.register("uv-now")
		registry.unregister("uv-now")
		assertEquals(refitted, registry.establishCamera(registry.areas.getValue("put-away"), "put-away", 800, 600) { _, _ -> newBounds }, "the other workspace's area fits when it comes back")
		assertEquals(refitted, registry.establishCamera(uvSlot, "uv-now", 800, 600) { _, _ -> newBounds }, "and so does an area that returns from the UV editor")
	}

	/** Seeding never moves an area that already has a camera: it is for the moment the engine is built. */
	@Test
	fun seedingLeavesAnEstablishedCameraAlone() {
		val registry = ViewportAreaRegistry()
		registry.register("viewport")
		val established = registry.establishCamera(registry.areas.getValue("viewport"), "viewport", 800, 600) { _, _ -> ContentBounds(0f, -100f, 100f, 100f) }

		registry.seedCameras(mapOf(AreaCameraKey("viewport", CameraSurface.Viewport) to ViewportCamera(9f, 9f, 9f)))

		assertEquals(established, registry.cameras()[AreaCameraKey("viewport", CameraSurface.Viewport)])
	}

	/**
	 * Each UV surface keeps its own view per area: unseen surfaces fit instead of inheriting the
	 * previous surface's pan and zoom.
	 */
	@Test
	fun eachSurfaceKeepsItsOwnView() {
		val registry = ViewportAreaRegistry()
		val pageBounds = ContentBounds(0f, 0f, 4096f, 4096f)
		val layerBounds = ContentBounds(0f, 0f, 300f, 200f)
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
		val slot = registry.areas.getValue("uv")
		registry.establishCamera(slot, "uv", 800, 600) { _, _ -> pageBounds }
		registry.pan("uv", 40f, -25f)
		val pannedPage = slot.camera

		val layerContent = UvSceneContent.SourceLayer("layer-1", image(300, 200))
		registry.setUvSceneContent("uv", layerContent, null)
		assertEquals(pannedPage, slot.camera, "a retarget moves no camera by itself - the render thread swaps it with the next frame")
		val layerView =
			registry.establishCamera(slot, "uv", 800, 600) { _, content ->
				assertEquals(layerContent, content, "the fit is of the content the swap files the view under")
				layerBounds
			}
		assertEquals(ViewportCamera.fit(layerBounds, 800, 600), layerView, "a layer the area has never shown is fitted")

		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(0), null)
		assertEquals(pannedPage, registry.establishCamera(slot, "uv", 800, 600) { _, _ -> error("the page's view is remembered, not refitted") })

		registry.setUvSceneContent("uv", UvSceneContent.SourceLayer("layer-1", image(300, 200)), null)
		assertEquals(layerView, registry.establishCamera(slot, "uv", 800, 600) { _, _ -> error("a layer is known by its key, not its pixels") })
	}

	/** Two UV editors keep their own views: one's view of a page is not what the other opens that page on. */
	@Test
	fun twoAreasKeepSeparateViewsOfOnePage() {
		val registry = ViewportAreaRegistry()
		val pageBounds = ContentBounds(0f, 0f, 1024f, 1024f)
		registry.registerUvScene("top", UvSceneContent.AtlasPage(1), null)
		registry.registerUvScene("bottom", UvSceneContent.AtlasPage(0), null)
		val top = registry.areas.getValue("top")
		val bottom = registry.areas.getValue("bottom")
		registry.establishCamera(top, "top", 800, 300) { _, _ -> pageBounds }
		registry.zoomCentered("top", zoomIn = true, coarse = true)
		registry.establishCamera(bottom, "bottom", 800, 300) { _, _ -> pageBounds }

		registry.setUvSceneContent("bottom", UvSceneContent.AtlasPage(1), null)

		assertEquals(ViewportCamera.fit(pageBounds, 800, 300), registry.establishCamera(bottom, "bottom", 800, 300) { _, _ -> pageBounds })
		assertNotEquals(top.camera, bottom.camera, "and the top area's zoom stays its own")
	}

	/** The wheel and the keyboard both step by the scaled step while the setting is on, and by the flat one while it is off. */
	@Test
	fun bothZoomGesturesFollowTheScalingSetting() {
		for ((scales, expectedPercents) in listOf(true to listOf(104f, 108f, 120f), false to listOf(101f, 102f, 105f))) {
			val registry = ViewportAreaRegistry()
			registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
			registry.establishCamera(registry.areas.getValue("uv"), "uv", 800, 600) { _, _ -> ContentBounds(0f, 0f, 1024f, 1024f) }
			registry.actualSize("uv")
			registry.zoomStepScales = scales
			val percents = ArrayList<Float>()

			registry.zoomCentered("uv", zoomIn = true, coarse = false)
			percents.add(registry.areas.getValue("uv").camera!!.zoom * 100f)
			registry.zoomAtCursor("uv", zoomIn = true, coarse = false, cursorXpx = 10f, cursorYpx = 10f)
			percents.add(registry.areas.getValue("uv").camera!!.zoom * 100f)
			registry.actualSize("uv")
			registry.zoomCentered("uv", zoomIn = true, coarse = true)
			percents.add(registry.areas.getValue("uv").camera!!.zoom * 100f)

			expectedPercents.zip(percents).forEach { (expected, actual) -> assertEquals(expected, actual, 0.01f, "scaling $scales: $percents") }
		}
	}

	/**
	 * An area returning from a workspace tab switch showing another surface opens on that surface's
	 * view or a fit, never on the previous surface's view.
	 */
	@Test
	fun aReturningAreaOnAnotherSurfaceTakesThatSurfacesView() {
		val registry = ViewportAreaRegistry()
		val pageBounds = ContentBounds(0f, 0f, 2048f, 2048f)
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
		registry.establishCamera(registry.areas.getValue("uv"), "uv", 800, 600) { _, _ -> pageBounds }
		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(1), null)
		registry.establishCamera(registry.areas.getValue("uv"), "uv", 800, 600) { _, _ -> pageBounds }
		registry.zoomCentered("uv", zoomIn = true, coarse = true)
		val secondPageView = registry.areas.getValue("uv").camera
		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(0), null)
		registry.establishCamera(registry.areas.getValue("uv"), "uv", 800, 600) { _, _ -> error("the first page's view is remembered") }
		registry.pan("uv", 120f, 0f)

		// The tab switch drops the slot; the area comes back following a selection now on the second page.
		registry.unregister("uv")
		assertNull(registry.areas["uv"], "the slot is gone while its workspace is away")
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(1), null)
		val returned = registry.establishCamera(registry.areas.getValue("uv"), "uv", 800, 600) { _, _ -> error("the second page's view is remembered") }

		assertEquals(secondPageView, returned)
		assertEquals(secondPageView, registry.cameras()[AreaCameraKey("uv", CameraSurface.Uv)], "and it is the view a save now writes")

		registry.unregister("uv")
		registry.registerUvScene("uv", UvSceneContent.SourceLayer("never-shown", image(64, 64)), null)
		val layerBounds = ContentBounds(0f, 0f, 64f, 64f)
		assertEquals(ViewportCamera.fit(layerBounds, 800, 600), registry.establishCamera(registry.areas.getValue("uv"), "uv", 800, 600) { _, _ -> layerBounds })
	}

	/**
	 * A saved document's UV view belongs to the surface the area opens on.  Once the area has shown a surface this
	 * session, a surface it has not shown fits instead of inheriting the saved view.
	 */
	@Test
	fun aSeededUvViewBelongsToTheFirstSurfaceShown() {
		val registry = ViewportAreaRegistry()
		val saved = ViewportCamera(300f, 200f, 0.5f)
		val pageBounds = ContentBounds(0f, 0f, 1024f, 1024f)
		registry.seedCameras(mapOf(AreaCameraKey("uv", CameraSurface.Uv) to saved))
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(3), null)
		val slot = registry.areas.getValue("uv")

		assertEquals(saved, registry.establishCamera(slot, "uv", 800, 600) { _, _ -> error("the saved view is what the area opens on") })

		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(0), null)
		assertEquals(ViewportCamera.fit(pageBounds, 800, 600), registry.establishCamera(slot, "uv", 800, 600) { _, _ -> pageBounds })

		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(3), null)
		assertEquals(saved, registry.establishCamera(slot, "uv", 800, 600) { _, _ -> error("and the opening page keeps it") })
	}

	/** A save sees one UV view per area, the shown surface's: the views kept for the other surfaces are session state. */
	@Test
	fun aSaveSeesOnlyTheShownSurfacesView() {
		val registry = ViewportAreaRegistry()
		val layerBounds = ContentBounds(0f, 0f, 300f, 200f)
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), null)
		val slot = registry.areas.getValue("uv")
		registry.establishCamera(slot, "uv", 800, 600) { _, _ -> ContentBounds(0f, 0f, 4096f, 4096f) }
		registry.pan("uv", 10f, 10f)

		registry.setUvSceneContent("uv", UvSceneContent.SourceLayer("layer-1", image(300, 200)), null)
		val layerView = registry.establishCamera(slot, "uv", 800, 600) { _, _ -> layerBounds }

		assertEquals(mapOf(AreaCameraKey("uv", CameraSurface.Uv) to layerView), registry.cameras())
	}

	/**
	 * A UV editor's fit widens the page bounds to include any shown mesh extending past the page.
	 */
	@Test
	fun aFitTakesInMeshesPastThePageEdge() {
		val pageBounds = ContentBounds(0f, 0f, 1024f, 1024f)
		val spilled = ContentBounds(900f, -300f, 600f, 400f)
		val widened = ContentBounds(0f, -300f, 1500f, 1324f)
		assertEquals(widened, uvFitBounds(pageBounds, spilled))
		assertEquals(pageBounds, uvFitBounds(pageBounds, ContentBounds(10f, 10f, 20f, 20f)), "meshes inside the page leave the page fit alone")
		assertEquals(pageBounds, uvFitBounds(pageBounds, null), "as does a surface with no meshes")

		val registry = ViewportAreaRegistry()
		registry.registerUvScene("uv", UvSceneContent.AtlasPage(0), spilled)
		val slot = registry.areas.getValue("uv")
		assertEquals(ViewportCamera.fit(widened, 800, 600), registry.establishCamera(slot, "uv", 800, 600) { _, _ -> pageBounds }, "the first fit takes the spill in")

		registry.setUvSceneContent("uv", UvSceneContent.AtlasPage(0), ContentBounds(10f, 10f, 20f, 20f))
		registry.fit("uv")
		assertEquals(ViewportCamera.fit(pageBounds, 800, 600), registry.establishCamera(slot, "uv", 800, 600) { _, _ -> pageBounds }, "and Fit View follows the meshes back inside")
	}

	/** An area's render options land on its slot and read back; an unregistered id takes none and answers none. */
	@Test
	fun areaOverlaysLandOnTheSlotAndAnUnknownAreaTakesNone() {
		val registry = ViewportAreaRegistry()
		val options = AreaOverlays(GridConfig(50f, 4), FrameOverlays(gridLines = false, axes = true, meshOverlay = true))
		registry.setAreaOverlays("missing", options)
		assertNull(registry.areaOverlays("missing"), "an unregistered area has no options")

		registry.register("puppet")
		assertEquals(AreaOverlays.Default, registry.areaOverlays("puppet"), "a fresh slot answers the editor's defaults")
		registry.setAreaOverlays("puppet", options)
		assertEquals(options, registry.areas.getValue("puppet").overlays, "the options land on the slot")
		assertEquals(options, registry.areaOverlays("puppet"), "and read back")
	}

	/** Lattice hover rides the area's overlays, so freshness sees it by value and pushes preserve it. */
	@Test
	fun theLatticeHoverRidesTheAreasOverlaysAndOutlivesAPush() {
		val registry = ViewportAreaRegistry()
		val warp = DeformerId("warp")
		registry.register("left")
		registry.register("right")

		registry.setDeformerHover("left", warp)
		val hovered = registry.areas.getValue("left").overlays
		assertEquals(warp, hovered.frame.hoveredDeformer, "the hover lands on the pointer's area")
		assertNull(registry.areas.getValue("right").overlays.frame.hoveredDeformer, "and not on the other")

		registry.setDeformerHover("left", warp)
		assertSame(hovered, registry.areas.getValue("left").overlays, "the same warp again stores nothing new")

		val options = AreaOverlays(GridConfig(50f, 4), FrameOverlays(gridLines = false, axes = true, meshOverlay = true))
		registry.setAreaOverlays("left", options)
		assertEquals(options.withHoveredDeformer(warp), registry.areas.getValue("left").overlays, "a push of the area's options keeps the hover")

		registry.setDeformerHover("left", null)
		assertEquals(options, registry.areas.getValue("left").overlays, "until it clears")
		registry.setDeformerHover("missing", warp)
		assertNull(registry.areaOverlays("missing"), "an unregistered area takes none")
	}
}