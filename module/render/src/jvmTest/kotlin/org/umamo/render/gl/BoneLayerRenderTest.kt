package org.umamo.render.gl

import org.umamo.format.raster.RasterImage
import org.umamo.render.FrameOverlays
import org.umamo.render.GridColors
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RenderTarget
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.pick.deformerHitsAt
import org.umamo.render.pick.worldToScreenX
import org.umamo.render.pick.worldToScreenY
import org.umamo.render.puppet.BONE_RIG_SPINE
import org.umamo.render.puppet.BONE_RIG_STUB
import org.umamo.render.puppet.BONE_RIG_TURN
import org.umamo.render.puppet.BoneEnvelopeRole
import org.umamo.render.puppet.BoneEnvelopeView
import org.umamo.render.puppet.DeformerOverlay
import org.umamo.render.puppet.DeformerRole
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.OverlayColor
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.render.puppet.boneRigModel
import org.umamo.render.puppet.deformerShapesDrawnIn
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.DeformerId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins a bone on the pixels: its kite lands where the bone is in world space, its lines and its head and tail dots
 * in its role's color and its body filled at a share of it, an idle bone only in a frame that shows every bone, the
 * hovered one in the hover color, all faded by the frame's deformer opacity, and a pose moves it with no new overlay.
 * The pick reads the same shape, so the pixel a bone colors is the pixel that picks it.  Its envelope fills the area of
 * full weight and lines the end of the falloff.
 *
 * The bone rig's spine at rest behind a 2:1 camera centered on the middle of its length, in a 128-pixel frame: its
 * head lands at column 64, row 114, its tail at column 64, row 14, and its shoulders at columns 54 and 74, row 104.
 * Skips without a GL context.
 */
class BoneLayerRenderTest {
	private val viewportSize = 128
	private val blackGrid = GridColors(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
	private val red = OverlayColor(1f, 0f, 0f, 1f)
	private val green = OverlayColor(0f, 1f, 0f, 1f)
	private val blue = OverlayColor(0f, 0f, 1f, 1f)
	private val white = OverlayColor(1f, 1f, 1f, 1f)
	private val cyan = OverlayColor(0f, 1f, 1f, 1f)
	private val sizes = MeshOverlaySizes(vertexDotRadiusPx = 4f, edgeWidthPx = 2f, faceDotRadiusPx = 3f)
	private val spineCamera = ViewportCamera(100f, -175f, 2f)

	@Test
	fun aBoneDrawsItsKiteWhereItIsInItsRolesColor() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)
		val bare = live.render()
		live.renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Active), sizes))

		val frame = live.render()

		assertEquals(listOf(0, 0, 255, 255), frame.at(62, 115), "the head's dot, below and left of the head, outside the kite")
		assertEquals(listOf(0, 0, 255, 255), frame.at(64, 11), "the tail's dot, past the tail")
		assertEquals(listOf(0, 0, 255, 255), frame.at(69, 59), "the line from a shoulder to the tail, halfway along")
		assertEquals(listOf(0, 0, 255, 255), frame.at(64, 104), "the line across the shoulders")

		val body = frame.at(64, 64)
		assertTrue(body[2] in 55..72 && body[0] == 0 && body[1] == 0, "the body, off every line, fills at a quarter of the color, got $body")
		assertEquals(bare.at(100, 64), frame.at(100, 64), "beside the kite, nothing draws")
		assertEquals(bare.at(84, 104), frame.at(84, 104), "nor past a shoulder, which has no dot")
	}

	@Test
	fun eachRoleDrawsInItsOwnColor() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)

		live.renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Idle), sizes))
		assertEquals(listOf(255, 0, 0, 255), live.render().at(69, 59), "idle")

		live.renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Selected), sizes))
		assertEquals(listOf(0, 255, 0, 255), live.render().at(69, 59), "selected")
	}

	@Test
	fun theIdleBoneWaitsForAFrameShowingEveryBone() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)
		val bare = live.render()
		live.renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Idle), sizes))

		assertEquals(bare.at(69, 59), live.render(FrameOverlays(allBones = false)).at(69, 59), "no idle bone")
		assertEquals(listOf(255, 0, 0, 255), live.render(FrameOverlays(allLattices = false)).at(69, 59), "the lattices' row leaves it drawn")
	}

	@Test
	fun aPoseTurnsTheBoneAndThePickFollows() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)
		val bare = live.render()
		val overlay = DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Active), sizes)
		live.renderer.setDeformerOverlay(overlay)
		live.render()

		live.renderer.setPose(mapOf(BONE_RIG_TURN to 0.2f))
		val frame = live.render()

		val spine = assertNotNull(live.renderer.deformerWorldPoints()[BONE_RIG_SPINE])
		val tailColumn = worldToScreenX(spine.world[2], spineCamera, viewportSize)
		val tailRow = worldToScreenY(spine.world[3], spineCamera, viewportSize)
		assertTrue(abs(tailColumn - 64f) > 12f, "the pose swung the tail off the upright, to column $tailColumn")
		assertEquals(listOf(0, 0, 255, 255), frame.at(tailColumn.toInt(), tailRow.toInt()), "the tail's dot is where the pose put the tail")
		assertEquals(bare.at(64, 11), frame.at(64, 11), "and no longer where it was")
		assertEquals(listOf(BONE_RIG_SPINE), pickAt(live, overlay, tailColumn, tailRow), "the pick at that pixel finds the bone")
		assertTrue(pickAt(live, overlay, 64.5f, 11.5f).isEmpty(), "and the old one finds nothing")
	}

	@Test
	fun theHoveredBoneDrawsInTheHoverColor() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)
		live.renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Idle), sizes))

		assertEquals(listOf(255, 0, 0, 255), live.render().at(69, 59))
		assertEquals(listOf(255, 255, 255, 255), live.render(FrameOverlays(hoveredDeformer = BONE_RIG_SPINE)).at(69, 59), "hovered, it draws in the hover color")
	}

	@Test
	fun theDeformerOpacityFadesTheBone() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)
		val bare = live.render()
		live.renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Idle), sizes))

		val faded = live.render(FrameOverlays(deformerOpacity = 0.5f))
		val unseen = live.render(FrameOverlays(deformerOpacity = 0f))

		assertTrue(faded.at(62, 115)[0] in 100..160, "the opaque red head dot blends at half opacity, got ${faded.at(62, 115)}")
		assertEquals(bare.at(62, 115), unseen.at(62, 115), "and at none it does not draw")
	}

	@Test
	fun aBoneWithNoLengthDrawsItsHeadsDotAlone() {
		requireHeadlessGl("[bone-render]")
		val stubCamera = ViewportCamera(-40f, 40f, 1f)
		val live = LiveBoneRenderer(stubCamera)
		val bare = live.render()
		val overlay = DeformerOverlay(mapOf(BONE_RIG_STUB to DeformerRole.Selected), sizes)
		live.renderer.setDeformerOverlay(overlay)

		val frame = live.render()

		assertEquals(listOf(0, 255, 0, 255), frame.at(64, 64), "its head's dot")
		assertEquals(bare.at(72, 64), frame.at(72, 64), "and nothing past the dot")
		assertEquals(listOf(BONE_RIG_STUB), pickAt(live, overlay, 65f, 65f))
	}

	@Test
	fun anEnvelopeFillsItsFullWeightAndLinesItsFalloff() {
		requireHeadlessGl("[bone-render]")
		val live = LiveBoneRenderer(spineCamera)
		val bare = live.render()
		// Ten units at both ends and five past them: 20 and 30 pixels either side of column 64.
		val view = BoneEnvelopeView(BoneEnvelopeRole.Shown, BoneEnvelope(10f, 10f, 5f))
		live.renderer.setDeformerOverlay(DeformerOverlay(emptyMap(), sizes, envelopes = mapOf(BONE_RIG_SPINE to view)))

		val frame = live.render()

		for (column in listOf(64, 48, 80)) {
			val inside = frame.at(column, 64)
			assertTrue(inside[0] == 0 && inside[1] in 42..60 && inside[2] in 42..60, "column $column fills at a fifth of the color, got $inside")
		}

		assertEquals(bare.at(90, 64), frame.at(90, 64), "the falloff itself is left clear")
		assertTrue((92..96).any { column -> frame.at(column, 64) == listOf(0, 255, 255, 255) }, "and its end is lined on one side")
		assertTrue((32..36).any { column -> frame.at(column, 64) == listOf(0, 255, 255, 255) }, "and the other")
		assertEquals(bare.at(110, 64), frame.at(110, 64), "with nothing past it")
		assertEquals(bare.at(64, 64), live.render(FrameOverlays(boneEnvelopes = false)).at(64, 64), "and none in a frame that shows no envelopes")
	}

	/**
	 * The deformers a click at a pixel picks, over the shapes the frame draws ([deformerShapesDrawnIn]) at the test's
	 * sizes.
	 *
	 * @param LiveBoneRenderer live     The renderer.
	 * @param DeformerOverlay  overlay  The overlay it holds.
	 * @param Float            pointerX The pointer x in pixels.
	 * @param Float            pointerY The pointer y in pixels.
	 * @return List<DeformerId> The hit deformers, best first.
	 */
	private fun pickAt(live: LiveBoneRenderer, overlay: DeformerOverlay, pointerX: Float, pointerY: Float): List<DeformerId> =
		deformerHitsAt(
			deformerShapesDrawnIn(overlay, live.renderer.deformerWorldPoints(), FrameOverlays()),
			pointerX,
			pointerY,
			sizes.vertexDotRadiusPx,
			sizes.edgeWidthPx,
			live.camera,
			viewportSize,
			viewportSize,
		)

	/**
	 * Reads one pixel of a frame as four 0..255 components.
	 *
	 * @param Int column The pixel column.
	 * @param Int row    The pixel row, top first.
	 * @return List<Int> The red, green, blue, and alpha components.
	 */
	private fun RasterImage.at(column: Int, row: Int): List<Int> {
		val offset = (row * viewportSize + column) * 4

		return (0 until 4).map { channelIndex -> rgba[offset + channelIndex].toInt() and 0xFF }
	}

	/**
	 * A GL renderer over the bone rig at rest, over a black grid, with opaque red, green, and blue bone colors by
	 * role and a white hover.
	 *
	 * @property ViewportCamera camera The camera it renders through.
	 */
	private inner class LiveBoneRenderer(val camera: ViewportCamera) {
		private val device = GlRenderDevice()
		val renderer = PuppetRenderer(boneRigModel(), PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		private val target: RenderTarget

		init {
			renderer.initGl()
			renderer.setGrid(blackGrid, 100f, 10)
			renderer.setCamera(camera)
			renderer.setMeshOverlayPalette(MeshOverlayPalette.Classic.copy(boneIdle = red, boneSelected = green, boneActive = blue, boneHover = white, boneEnvelope = cyan))
			renderer.setPose(emptyMap())
			target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		}

		/**
		 * Renders one frame and reads it back.
		 *
		 * @param FrameOverlays overlays What the frame draws beyond the backdrop; everything by default.
		 * @return RasterImage The frame, top row first.
		 */
		fun render(overlays: FrameOverlays = FrameOverlays()): RasterImage {
			renderer.render(target, viewportSize, viewportSize, overlays = overlays)

			return device.readPixels(target)
		}
	}
}