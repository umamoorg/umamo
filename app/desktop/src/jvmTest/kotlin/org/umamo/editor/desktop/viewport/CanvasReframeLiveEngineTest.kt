package org.umamo.editor.desktop.viewport

import kotlinx.coroutines.flow.StateFlow
import org.umamo.render.ContentBounds
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import org.umamo.ui.viewport.AtlasPageBinding
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.RenderedFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that a running [OffscreenPuppetService] refits its 2D areas when the canvas changes considerably, on
 * the new content rather than the old.  Skips when no GL context is available.
 */
class CanvasReframeLiveEngineTest {
	private val artId = DrawableId("CanvasReframeArt")

	/**
	 * A first artwork import into a new document, pushed in the order the editor pushes it: the model and its shown
	 * set, then the pages composed for it.  The view waits for the pages with the model, so it never spends the
	 * refit on the empty canvas.
	 */
	@Test
	fun aFirstImportAndItsUndoReframeTheView() {
		val blank = blankModel(1200f, 1200f)
		val blankTextures = PuppetTextures(emptyList(), emptyMap(), false)
		val blankView = ViewportCamera.fit(ContentBounds(0f, -1200f, 1200f, 1200f), AREA_SIZE, AREA_SIZE)
		val service = OffscreenPuppetService(blank, blankTextures, LiveParams(emptyMap()))
		service.start()

		try {
			val frames = service.register("area")
			service.resize("area", AREA_SIZE, AREA_SIZE)

			if (!awaitFrame(frames) { frame -> frame.camera == blankView }) {
				skipTest("[canvas-reframe-live] no GL frame arrived; skipping (context unavailable)")
			}

			service.pan("area", 15f, -10f)
			val pannedView = blankView.panByScreen(15f, -10f)
			assertTrue(awaitFrame(frames) { frame -> frame.camera == pannedView }, "the rigger's own view")

			val beforeSmallChange = frames.value
			service.setModel(blankModel(1210f, 1200f))
			assertTrue(awaitFrame(frames) { frame -> frame !== beforeSmallChange }, "the small canvas change is drawn")
			assertEquals(pannedView, service.cameraFlow("area").value, "and leaves the view alone")

			val art = artModel()
			val beforeImport = frames.value
			service.setModel(art)
			service.setShownDrawables(setOf(artId))
			assertTrue(awaitFrame(frames) { frame -> frame !== beforeImport }, "a frame is drawn while the pages are on their way")
			assertEquals(pannedView, service.cameraFlow("area").value, "with the view still where it was")

			service.setAtlasPages(AtlasPageBinding(art.atlas, PuppetTextures(listOf(opaqueImage()), mapOf(artId.raw to 0), false)))
			val artView = ViewportCamera.fit(ContentBounds(500f, -2500f, 3000f, 2000f), AREA_SIZE, AREA_SIZE)
			assertTrue(awaitFrame(frames) { frame -> frame.camera == artView }, "the imported art is framed; the view is ${service.cameraFlow("area").value}")

			service.setModel(blank)
			service.setShownDrawables(emptySet())
			service.setAtlasPages(AtlasPageBinding(blank.atlas, blankTextures))
			assertTrue(awaitFrame(frames) { frame -> frame.camera == blankView }, "the undo frames the empty canvas again; the view is ${service.cameraFlow("area").value}")
		} finally {
			service.dispose()
		}
	}

	/**
	 * Waits until the area publishes a frame [accept] takes.
	 *
	 * @param StateFlow<RenderedFrame?> frames The area's frame flow.
	 * @param Function                  accept The test on the frame.
	 * @return Boolean True when such a frame arrived before the deadline.
	 */
	private fun awaitFrame(frames: StateFlow<RenderedFrame?>, accept: (RenderedFrame) -> Boolean): Boolean {
		val start = System.currentTimeMillis()

		while (System.currentTimeMillis() - start < 5_000) {
			val frame = frames.value

			if (frame != null && accept(frame)) {
				return true
			}

			Thread.sleep(20)
		}

		return false
	}

	/** A 16x16 opaque white page. */
	private fun opaqueImage(): DecodedImage = DecodedImage(ByteArray(16 * 16 * 4) { 0xFF.toByte() }, 16, 16)

	/** A model with a canvas and nothing on it. */
	private fun blankModel(width: Float, height: Float): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			canvasWidth = width,
			canvasHeight = height,
		)

	/** A 4000 x 3000 canvas with one quad over (500, 500) to (3500, 2500), on a page of its own. */
	private fun artModel(): PuppetModel {
		val art =
			Drawable(
				id = artId,
				name = artId.raw,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh =
					DrawableMesh.withLocalEqualToCanvas(
						floatArrayOf(500f, 500f, 3500f, 500f, 500f, 2500f, 3500f, 2500f),
						floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f),
						intArrayOf(0, 1, 2, 1, 3, 2),
					),
				geometryGrid = null,
			)

		return blankModel(4000f, 3000f).copy(
			drawables = listOf(art),
			rootChildren = listOf(OrgChild.Drawable(artId)),
			atlas = PuppetAtlas(pages = listOf(AtlasPage(16, 16))),
		)
	}

	private companion object {
		const val AREA_SIZE = 100
	}
}