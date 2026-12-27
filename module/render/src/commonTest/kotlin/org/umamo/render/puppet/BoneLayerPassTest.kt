package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.OverlayBuffersCreated
import org.umamo.render.device.PipelinePurpose
import org.umamo.render.device.RecordedOverlayDraw
import org.umamo.render.device.RecordedTarget
import org.umamo.render.device.RecordingRenderDevice
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.StorePositionsUpdated
import org.umamo.render.device.TextureFormat
import org.umamo.runtime.model.DeformerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins what the renderer records for the bones of its deformer layer, on a [RecordingRenderDevice]: within a role
 * the lattices first and then the bones, each bone batch as its fill at a share of the color's alpha, then its lines,
 * then its dots; the hovered bone in the bone hover color after the rest of its role; idle bones only in a frame that
 * shows every bone, whatever it shows of the lattices; and an upload only for a bone the pose moved.  The bones'
 * envelopes go in before all of it.
 */
class BoneLayerPassTest {
	private val viewportSize = 64
	private val sizes = MeshOverlaySizes(2.5f, 1f, 2.5f)

	// Bone colors of their own, so a draw in a lattice's color of the same role is told apart.
	private val palette =
		MeshOverlayPalette.Classic.copy(
			boneIdle = OverlayColor(0.1f, 0.2f, 0.3f, 0.8f),
			boneSelected = OverlayColor(0.4f, 0.5f, 0.6f, 1f),
			boneActive = OverlayColor(0.7f, 0.8f, 0.9f, 1f),
			bonePending = OverlayColor(0.9f, 0.6f, 0.1f, 1f),
			boneHover = OverlayColor(1f, 0f, 0.5f, 0.6f),
			boneEnvelope = OverlayColor(0.2f, 0.9f, 0.8f, 0.9f),
		)
	private val roles = mapOf(BONE_RIG_CAGE to DeformerRole.Idle, BONE_RIG_SPINE to DeformerRole.Active, BONE_RIG_ARM to DeformerRole.Idle, BONE_RIG_HELD to DeformerRole.Selected)

	/**
	 * A renderer over the bone rig, posed at rest behind a 1:1 camera, holding [held].
	 *
	 * @param RecordingRenderDevice         device The device to record on.
	 * @param Map<DeformerId, DeformerRole> held   The deformers to draw and their roles.
	 * @return PuppetRenderer The renderer.
	 */
	private fun boneRenderer(device: RecordingRenderDevice, held: Map<DeformerId, DeformerRole> = roles): PuppetRenderer {
		val renderer = PuppetRenderer(boneRigModel(), PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		renderer.initGl()
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))
		renderer.setPose(emptyMap())
		renderer.setMeshOverlayPalette(palette)
		renderer.setDeformerOverlay(DeformerOverlay(held, sizes))

		return renderer
	}

	/**
	 * The surface a test renders into.
	 *
	 * @param RecordingRenderDevice device The device to allocate on.
	 * @return RecordedTarget The target.
	 */
	private fun mainTarget(device: RecordingRenderDevice): RecordedTarget =
		device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true)) as RecordedTarget

	/**
	 * A palette color as the recorded uniform holds it, its alpha scaled by [alphaScale].
	 *
	 * @param OverlayColor color      The color.
	 * @param Float        alphaScale What its alpha is multiplied by.
	 * @return List<Float> Its four components.
	 */
	private fun components(color: OverlayColor, alphaScale: Float = 1f): List<Float> = listOf(color.red, color.green, color.blue, color.alpha * alphaScale)

	/**
	 * One bone batch as recorded in [color]: its fill at the fill's share of the alpha, its lines, and its dots.
	 *
	 * @param OverlayColor color      The batch's color.
	 * @param Float        alphaScale What the color's alpha is multiplied by before the fill's share.
	 * @return List<Pair<PipelinePurpose, List<Float>>> The three draws.
	 */
	private fun boneBatch(color: OverlayColor, alphaScale: Float = 1f): List<Pair<PipelinePurpose, List<Float>>> =
		listOf(
			PipelinePurpose.OverlayFaceFill to components(color, alphaScale * BONE_FILL_ALPHA_SHARE),
			PipelinePurpose.OverlayEdge to components(color, alphaScale),
			PipelinePurpose.OverlayVertexDot to components(color, alphaScale),
		)

	/**
	 * Each recorded overlay draw as its pipeline and color, in recording order.
	 *
	 * @param List<RecordedOverlayDraw> draws The draws.
	 * @return List<Pair<PipelinePurpose, List<Float>>> The pipeline and idle-slot color of each.
	 */
	private fun describe(draws: List<RecordedOverlayDraw>): List<Pair<PipelinePurpose, List<Float>>> = draws.map { draw -> draw.purpose to draw.idleColor }

	@Test
	fun aBonePosedAndNotKeyedDrawsInThePendingColorWhateverItsRoleAndTheHoverWinsOverIt() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Active, BONE_RIG_ARM to DeformerRole.Selected), sizes, pendingIds = setOf(BONE_RIG_SPINE)))
		val target = mainTarget(device)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize)

		assertEquals(boneBatch(palette.boneSelected) + boneBatch(palette.bonePending), describe(device.overlayDraws()), "the selected bone in its role's color, the posed one in the pending color")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(hoveredDeformer = BONE_RIG_SPINE))

		assertEquals(boneBatch(palette.boneSelected) + boneBatch(palette.boneHover), describe(device.overlayDraws()), "under the pointer it takes the hover color")
	}

	@Test
	fun eachRoleDrawsItsLatticesThenItsBonesAsFillLinesAndDots() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		val target = mainTarget(device)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize)

		val draws = device.overlayDraws()
		assertEquals(
			listOf(PipelinePurpose.OverlayEdge to components(palette.latticeIdle), PipelinePurpose.OverlayVertexDot to components(palette.latticeIdle)) +
				boneBatch(palette.boneIdle) + boneBatch(palette.boneSelected) + boneBatch(palette.boneActive),
			describe(draws),
			"idle first and active last, the idle lattice under the idle bone",
		)
		assertTrue(draws.all { draw -> draw.selectedColor == draw.idleColor && draw.activeColor == draw.idleColor }, "a deformer draws whole in its role's color")
		assertEquals(0f, draws[2].sizePx, "the fill has no size")
		assertEquals(sizes.edgeWidthPx / 2f, draws[3].sizePx, "the kite's lines at the line width")
		assertEquals(sizes.vertexDotRadiusPx, draws[4].sizePx, "the dots at the dot radius")

		val boneBuffers = device.resourceEvents.filterIsInstance<OverlayBuffersCreated>().filter { created -> created.buffers.spec.faceCorners.isNotEmpty() }
		assertEquals(3, boneBuffers.size, "one buffer set per bone, each with its fill")
		assertTrue(boneBuffers.all { created -> created.buffers.spec.faceCorners.size == 6 && created.buffers.spec.edgeEndpoints.size == 10 && created.buffers.spec.vertexDotCount == 2 }, "two triangles, five lines, two dots")
	}

	@Test
	fun theHoveredBoneDrawsInTheHoverColorAfterTheRestOfItsRole() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device, mapOf(BONE_RIG_SPINE to DeformerRole.Idle, BONE_RIG_ARM to DeformerRole.Idle, BONE_RIG_HELD to DeformerRole.Idle))
		val target = mainTarget(device)
		renderer.render(target, viewportSize, viewportSize)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(hoveredDeformer = BONE_RIG_ARM, deformerOpacity = 0.5f))

		val idle = boneBatch(palette.boneIdle, alphaScale = 0.5f)
		assertEquals(
			listOf(idle[0], idle[0], idle[1], idle[1], idle[2], idle[2]) + boneBatch(palette.boneHover),
			describe(device.overlayDraws()),
			"the other idle bones fade with the opacity, then the hovered one in the hover color whole",
		)
		assertTrue(device.resourceEvents.none { event -> event is OverlayBuffersCreated }, "and the hover uploads nothing")
	}

	@Test
	fun idleBonesWaitForAFrameThatShowsEveryBone() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		val target = mainTarget(device)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(allBones = false))

		assertEquals(
			listOf(PipelinePurpose.OverlayEdge to components(palette.latticeIdle), PipelinePurpose.OverlayVertexDot to components(palette.latticeIdle)) +
				boneBatch(palette.boneSelected) + boneBatch(palette.boneActive),
			describe(device.overlayDraws()),
			"the idle lattice, on its own row, and the selected and active bones still draw",
		)

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(allLattices = false))

		assertEquals(
			boneBatch(palette.boneIdle) + boneBatch(palette.boneSelected) + boneBatch(palette.boneActive),
			describe(device.overlayDraws()),
			"and the lattices' row hides the idle lattice alone",
		)
	}

	@Test
	fun aFrameDrawsExactlyTheBonesAClickInItCanPick() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		val target = mainTarget(device)
		val roleColors =
			mapOf(
				BONE_RIG_CAGE to components(palette.latticeIdle),
				BONE_RIG_ARM to components(palette.boneIdle),
				BONE_RIG_HELD to components(palette.boneSelected),
				BONE_RIG_SPINE to components(palette.boneActive),
			)

		for (overlays in listOf(FrameOverlays(), FrameOverlays(allBones = false), FrameOverlays(allLattices = false), FrameOverlays(meshOverlay = false), FrameOverlays(deformerOpacity = 0f))) {
			device.clearLog()
			renderer.render(target, viewportSize, viewportSize, overlays = overlays)

			val pickable = deformersDrawnIn(DeformerOverlay(roles, sizes), renderer.deformerWorldPoints(), overlays).keys
			assertEquals(
				pickable.mapTo(HashSet()) { deformerId -> roleColors.getValue(deformerId) },
				device.overlayDraws().filter { draw -> draw.purpose != PipelinePurpose.OverlayFaceFill }.mapTo(HashSet()) { draw -> draw.idleColor },
				"the drawn deformers are the pickable ones under $overlays",
			)
		}
	}

	@Test
	fun theEnvelopesDrawUnderEveryDeformerAsTheirAreasThenTheirOutlines() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		val envelopes =
			mapOf(
				BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Shown),
				BONE_RIG_ARM to BoneEnvelopeView(BoneEnvelopeRole.Edited),
				BONE_RIG_HELD to BoneEnvelopeView(BoneEnvelopeRole.Dragged),
			)
		renderer.setDeformerOverlay(DeformerOverlay(mapOf(BONE_RIG_SPINE to DeformerRole.Active), sizes, envelopes = envelopes))
		val target = mainTarget(device)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(deformerOpacity = 0.5f))

		val draws = device.overlayDraws()
		assertEquals(
			listOf(0.5f, 1f, 1f).map { fade -> PipelinePurpose.OverlayFaceFill to components(palette.boneEnvelope, fade * ENVELOPE_FILL_ALPHA_SHARE) } +
				listOf(0.5f, 1f, 1f).map { fade -> PipelinePurpose.OverlayEdge to components(palette.boneEnvelope, fade) } +
				boneBatch(palette.boneActive, alphaScale = 0.5f),
			describe(draws),
			"the deformers' opacity fades the one over the art alone, and the bone draws last",
		)
		assertEquals(sizes.edgeWidthPx / 2f, draws[3].sizePx, "the outlines at the line width")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(boneEnvelopes = false))

		assertEquals(
			listOf(PipelinePurpose.OverlayFaceFill to components(palette.boneEnvelope, ENVELOPE_FILL_ALPHA_SHARE), PipelinePurpose.OverlayEdge to components(palette.boneEnvelope)) +
				boneBatch(palette.boneActive),
			describe(device.overlayDraws()),
			"with the row off, the one being changed still draws",
		)

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize, overlays = FrameOverlays(meshOverlay = false))
		assertTrue(device.overlayDraws().isEmpty(), "and the overlays' master hides them with the rest")
	}

	@Test
	fun anEnvelopeDrawsWithNoDeformerListedAndUploadsOnlyWhenItMoves() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		renderer.setDeformerOverlay(DeformerOverlay(emptyMap(), sizes, envelopes = mapOf(BONE_RIG_SPINE to BoneEnvelopeView(BoneEnvelopeRole.Edited))))
		val target = mainTarget(device)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize)
		assertEquals(listOf(PipelinePurpose.OverlayFaceFill, PipelinePurpose.OverlayEdge), device.overlayDraws().map { draw -> draw.purpose }, "as Edit mode draws one, beside a cage of its own")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)
		assertTrue(device.resourceEvents.isEmpty(), "a still frame uploads nothing")

		renderer.setPose(mapOf(BONE_RIG_TURN to 1f))
		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)
		assertEquals(ENVELOPE_POINT_COUNT * 2, device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions.size, "a posed bone takes its envelope along")
		assertTrue(device.resourceEvents.none { event -> event is OverlayBuffersCreated }, "over the buffers it had")

		renderer.setDeformerOverlay(DeformerOverlay(emptyMap(), sizes))
		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)
		assertTrue(device.overlayDraws().isEmpty(), "and one no longer listed is gone")
	}

	@Test
	fun aBoneWithNoLengthUploadsOnePointAndNoKite() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device, mapOf(BONE_RIG_STUB to DeformerRole.Selected))
		val target = mainTarget(device)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize)

		val created = device.resourceEvents.filterIsInstance<OverlayBuffersCreated>().single()
		assertEquals(0, created.buffers.spec.edgeEndpoints.size, "no line")
		assertEquals(0, created.buffers.spec.faceCorners.size, "no fill")
		assertEquals(1, created.buffers.spec.vertexDotCount, "its head's dot")
		assertEquals(2, device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions.size, "one point")
	}

	@Test
	fun onlyABoneThePoseMovedUploads() {
		val device = RecordingRenderDevice()
		val renderer = boneRenderer(device)
		val target = mainTarget(device)
		renderer.render(target, viewportSize, viewportSize)
		device.clearLog()

		renderer.render(target, viewportSize, viewportSize)
		assertTrue(device.resourceEvents.isEmpty(), "a still frame uploads nothing")

		renderer.setPose(mapOf(BONE_RIG_TURN to 1f))
		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		val uploads = device.resourceEvents.filterIsInstance<StorePositionsUpdated>()
		assertEquals(2, uploads.size, "the spine and the arm riding it upload; the cage and the bone inside it did not move")
		assertTrue(device.resourceEvents.filterIsInstance<OverlayBuffersCreated>().isEmpty(), "over the buffers they had")
		val spine = assertNotNull(renderer.deformerWorldPoints()[BONE_RIG_SPINE])
		assertTrue(uploads.any { upload -> upload.positions.contentEquals(spine.world) }, "the spine uploads its moved kite")
	}
}