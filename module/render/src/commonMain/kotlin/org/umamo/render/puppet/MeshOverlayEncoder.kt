package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.ZeroWeights
import org.umamo.render.device.DeformUniforms
import org.umamo.render.device.DeformedPositionStore
import org.umamo.render.device.DrawTextures
import org.umamo.render.device.FrameEncoder
import org.umamo.render.device.GpuTexture
import org.umamo.render.device.OverlayDrawUniforms
import org.umamo.render.device.RenderPassEncoder
import org.umamo.render.device.RenderPipeline
import org.umamo.render.device.WorldToNdc
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.drawableId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The largest share of a mesh's point spacing on screen ([OverlayDrawEntry.dotSpacing]) its dot radius draws at, so the
 * dots of a dense mesh or lattice at low zoom shrink before they touch and its lines stay readable between them.
 */
internal const val OVERLAY_DOT_SPACING_SHARE = 0.3f

/** The radius, in display pixels, under which a mesh's shrunken dots are left out: its lines alone read better. */
internal const val OVERLAY_DOT_MIN_RADIUS_PX = 1f

/** The share of the warning color's alpha a triangle marked with a warning fills at, so the art and the weights show through it. */
internal const val WARNING_FILL_ALPHA_SHARE = 0.75f

/**
 * How wide a warning's ring is, as a share of the radius of the vertex dot it goes around, and how wide the gap between
 * the two.  The gap is what sets them apart, since a vertex color can be close to the warning color.  With
 * [OVERLAY_DOT_SPACING_SHARE] this keeps a ring off the dots beside it.
 */
internal const val WARNING_RING_WIDTH_SHARE = 0.6f

/** The least the ring and its gap narrow to, in display pixels, where the mesh's dots shrink. */
internal const val WARNING_RING_MIN_WIDTH_PX = 1f

/**
 * What an overlay draw needs from the frame it lands in, whichever scene that is.
 *
 * @property WorldToNdc           affine          The camera affine.
 * @property Int                  viewportWidth   The pass viewport width in framebuffer pixels.
 * @property Int                  viewportHeight  The pass viewport height in framebuffer pixels.
 * @property Float                pixelScale      Framebuffer pixels per display pixel, which scales the overlay's sizes.
 * @property MeshOverlayPalette   palette         The overlay colors.
 * @property Int                  screenTexWidth  The screen-texture divisor's width the camera call takes.
 * @property Int                  screenTexHeight The screen-texture divisor's height.
 * @property FrameOverlays        overlays        The frame's overlay options, whole: each kind of overlay reads the ones that
 *   are its own, so a new option needs no field here.
 * @property GpuTexture?          orderTexture    The draw-order target the frame's order pass wrote, which the wireframe
 *   edges cull by, or null when nothing culls (a UV scene, a frame with culling off).
 * @property Map<DrawableId, Int> drawOrderOf     Each drawn drawable's back-to-front index, as the order pass
 *   wrote it; a wireframe entry absent from it draws unculled.
 */
internal class OverlayFrame(
	val affine: WorldToNdc,
	val viewportWidth: Int,
	val viewportHeight: Int,
	val pixelScale: Float,
	val palette: MeshOverlayPalette,
	val screenTexWidth: Int,
	val screenTexHeight: Int,
	val overlays: FrameOverlays,
	val orderTexture: GpuTexture? = null,
	val drawOrderOf: Map<DrawableId, Int> = emptyMap(),
) {
	/** The roles a deformer overlay draws lattices in this frame. */
	val latticeRoles: Set<DeformerRole> = latticeRolesDrawnIn(overlays)

	/** The roles a deformer overlay draws bones in this frame. */
	val boneRoles: Set<DeformerRole> = boneRolesDrawnIn(overlays)

	/** The envelopes this frame draws. */
	val envelopeRoles: Set<BoneEnvelopeRole> = envelopeRolesDrawnIn(overlays)
}

/**
 * Records the mesh overlay's frame work: the capture of the overlay meshes' deformed positions into the
 * overlay store, and the overlay draws over the finished art - the 2D scene's from that captured store, a
 * UV scene's from the positions its area uploaded, the 2D scene's deformer layer from the lattices and bones
 * the renderer read off the pose and uploaded, and the 2D scene's direct Edit cage from the positions its
 * value holds.
 *
 * The capture mirrors the puppet store's: its own pass outside any render pass, once per frame whose store
 * is stale, followed by a barrier.  The draws go domain-major, so each domain binds its pipeline once
 * rather than once per mesh and the actives land on top of every batch; an islands overlay
 * ([drawIslands]) and a deformer overlay ([drawDeformers]) order their draws by stacking instead.
 *
 * @param DrawPipelines        pipelines        The capture and overlay pipelines.
 * @param SideTargetPool       sideTargets      The side targets, whose capacity names the screen-space divisor.
 * @param MeshOverlayResidency overlayResidency The overlay's store and buffers.
 */
internal class MeshOverlayEncoder(
	private val pipelines: DrawPipelines,
	private val sideTargets: SideTargetPool,
	private val overlayResidency: MeshOverlayResidency,
) {
	// Reused per-draw scratch, refilled each draw rather than allocated.  Render-thread only.
	private val deformScratch = DeformUniforms()
	private val texturesScratch = DrawTextures()
	private val uniformsScratch = OverlayDrawUniforms()

	/**
	 * Records the overlay capture when the store is behind the positions, and nothing otherwise.
	 *
	 * @param FrameEncoder frame The frame being recorded.
	 * @pre The regions the CPU supplies are already filled ([MeshOverlayResidency.fillCpuPositions]): this clears
	 *   the store's stale flag for the whole store.
	 */
	fun encodeCapture(frame: FrameEncoder) {
		val store = overlayResidency.store ?: return

		// An entry the current pose leaves unposed (a hidden ancestor, a grid out of range, or no pose yet) has
		// nothing to capture: its corners may be a stale earlier pose's, so the pose's own flag decides.  With
		// none posed the store stays stale for the pose that follows, rather than an empty pass clearing it.
		if (!overlayResidency.storeStale || overlayResidency.entries.none { entry -> entry.gpuDrawable.visible }) {
			return
		}

		// A region the CPU supplies was filled before the frame began, so an overlay of such meshes alone has
		// nothing to capture or to order a read after.
		if (overlayResidency.entries.any { entry -> isCaptured(entry) }) {
			val capture = frame.beginDeformCapturePass(pipelines.capture, store)

			for (entry in overlayResidency.entries) {
				if (!isCaptured(entry)) {
					continue
				}

				val gpuDrawable = entry.gpuDrawable
				fillDeform(deformScratch, gpuDrawable)
				texturesScratch.atlas = null
				texturesScratch.maskCoverage = null
				texturesScratch.deltaTexture = gpuDrawable.deltaTexture
				texturesScratch.warpControlPoints = gpuDrawable.cpTexture
				capture.captureDeformedPositions(gpuDrawable.mesh, deformScratch, texturesScratch, entry.baseOffset, gpuDrawable.vertexCount)
			}

			capture.end()
			frame.barrier(store)
		}

		overlayResidency.storeStale = false
	}

	/**
	 * Whether the overlay capture deforms an overlay mesh this pose: one the pose shows whose positions the CPU
	 * does not supply.
	 *
	 * @param OverlayResident entry The overlay mesh.
	 * @return Boolean True when the capture writes its region.
	 */
	private fun isCaptured(entry: OverlayResident): Boolean = entry.gpuDrawable.visible && !entry.filledFromCpu

	/**
	 * Records the 2D overlay draws into the open pass over the finished art, per the frame's overlay value,
	 * options, and palette; nothing when the frame carries no overlay or nothing of it is posed.
	 *
	 * @param RenderPassEncoder pass   The open, unscissored pass on the frame's target.
	 * @param FrameInputs       inputs The frame's inputs.
	 */
	fun encodeDraws(pass: RenderPassEncoder, inputs: FrameInputs) {
		val overlay = inputs.overlay ?: return
		val store = overlayResidency.store ?: return
		val entries = overlayResidency.entries.filter { resident -> resident.gpuDrawable.visible }.map { resident -> resident.entry }
		drawEntries(pass, overlay, entries, store, overlayFrameOf(inputs))
	}

	/**
	 * Records an overlay that carries its own positions into the open pass over the finished art and the mesh overlay,
	 * from the positions its residency uploaded: the deformer layer, the bones' envelopes, or the direct Edit cage of a
	 * lattice or a bone.
	 * Nothing when it holds nothing.
	 *
	 * @param RenderPassEncoder      pass      The open, unscissored pass on the frame's target.
	 * @param DirectOverlayResidency residency The overlay's residency, already brought to its value.
	 * @param FrameInputs            inputs    The frame's inputs.
	 */
	fun encodeDirectDraws(pass: RenderPassEncoder, residency: DirectOverlayResidency, inputs: FrameInputs) {
		encodeDirectDraws(pass, residency, overlayFrameOf(inputs))
	}

	/**
	 * The overlay frame a 2D frame's overlay draws land in.
	 *
	 * @param FrameInputs inputs The frame's inputs.
	 * @return OverlayFrame The frame.
	 */
	private fun overlayFrameOf(inputs: FrameInputs): OverlayFrame =
		OverlayFrame(
			inputs.affine,
			inputs.viewportWidth,
			inputs.viewportHeight,
			inputs.pixelScale,
			inputs.overlayPalette,
			sideTargets.capacityWidth,
			sideTargets.capacityHeight,
			inputs.overlays,
			inputs.drawOrderTarget?.sampledTexture,
			inputs.drawOrderOf,
		)

	/**
	 * Records a direct overlay's draws into an open pass, from the positions its residency uploaded: a UV area's
	 * overlay over its surface, or the 2D viewport's deformer layer or direct Edit cage over the art.  Nothing when
	 * there is no overlay or nothing of it paired.
	 *
	 * @param RenderPassEncoder      pass      The open pass on the target.
	 * @param DirectOverlayResidency residency The overlay's residency, already brought to its value.
	 * @param OverlayFrame           frame     The pass's camera, viewport, scale, and palette.
	 */
	fun encodeDirectDraws(pass: RenderPassEncoder, residency: DirectOverlayResidency, frame: OverlayFrame) {
		val direct = residency.applied ?: return
		val store = residency.store ?: return
		drawEntries(pass, direct.overlay, residency.residents.map { resident -> resident.entry }, store, frame)
	}

	/**
	 * Records an overlay's draws, domain-major: every entry's weight fill, its marked triangles, its face fills, then its edges,
	 * then the active edges, then the rings of its marked vertices, then the dots and the active dots, each domain binding
	 * its pipeline once.  An Edit overlay's
	 * plain wireframe meshes sit ahead of the cage in store order and contribute their edges alone, so the
	 * cage's edges land on top.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param MeshOverlay            overlay The overlay value (kind, select mode, sizes).
	 * @param List<OverlayDrawEntry> entries The entries to draw, in store order.
	 * @param DeformedPositionStore  store   The store the entries' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, scale, palette, and overlay options.
	 */
	private fun drawEntries(pass: RenderPassEncoder, overlay: MeshOverlay, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		if (entries.isEmpty()) {
			return
		}

		uniformsScratch.backAlpha = frame.overlays.backFacingAlpha

		if (overlay.kind == MeshOverlayKind.Islands) {
			drawIslands(pass, overlay, entries, store, frame)

			return
		}

		if (overlay.kind == MeshOverlayKind.Deformers) {
			drawDeformers(pass, overlay, entries, store, frame)

			return
		}

		if (overlay.kind == MeshOverlayKind.BoneEnvelopes) {
			drawEnvelopes(pass, overlay, entries, store, frame)

			return
		}

		val palette = frame.palette
		val sizes = overlay.sizes
		val editing = overlay.kind == MeshOverlayKind.Edit
		// The wireframe entries - an object wireframe's whole content, an Edit overlay's plain meshes - wait for
		// a frame that draws the wireframe and fade in it, by the one rule the renderer culls them by too.
		val wireframeHidden = !frame.overlays.drawsWireframe
		uniformsScratch.viewportWidth = frame.viewportWidth.toFloat()
		uniformsScratch.viewportHeight = frame.viewportHeight.toFloat()

		// Under the rest of the cage, so a selected face, the edges, and the dots read over the ramp.
		if (editing && frame.overlays.weightFillAlpha > 0f) {
			drawWeights(pass, entries, store, frame)
		}

		if (editing && frame.overlays.weightWarnings) {
			drawWarningFills(pass, entries, store, frame)
		}

		if (editing) {
			// Face fills: every face in Face mode, only the selected ones otherwise; the active face fills
			// as selected, since the active face color belongs to its dot.
			bind(pass, pipelines.overlayFaceFill, frame)
			setColors(palette.faceIdle, palette.faceSelected, palette.faceSelected, opaque = false)
			uniformsScratch.sizePx = 0f
			uniformsScratch.fillIdle = overlay.selectMode == MeshOverlaySelectMode.Face
			forEachCageEntry(entries) { entry ->
				batch(entry)
				pass.drawOverlayFaceFill(entry.buffers, store, uniformsScratch)
			}
		}

		bind(pass, pipelines.overlayEdge, frame)
		uniformsScratch.sizePx = sizes.edgeWidthPx * frame.pixelScale / 2f
		uniformsScratch.fillIdle = true
		// The colors are written per entry, since a wireframe entry's are the palette's scaled by the opacity
		// and a cage entry's the palette's as they are, and the scratch holds one set at a time.  The cull
		// order is the wireframe entry's too: its drawable's place in the frame's draw order when the frame
		// wrote one, so its edges leave out what a drawable in front covers; the cage is never culled, and a
		// wireframe entry the order does not know (its drawable not drawn this frame) draws whole.
		val orderTexture = frame.orderTexture

		for (entry in entries) {
			val faded = overlay.kind.drawsAsWireframe(entry.style)

			if (faded && wireframeHidden) {
				continue
			}

			setColors(idleEdgeColorOf(entry, palette), palette.edgeSelected, palette.edgeActive, opaque = false, alphaScale = if (faded) frame.overlays.wireframeOpacity else 1f)
			batch(entry)
			val cullOrder = if (faded && orderTexture != null) entry.owner.drawableId?.let { drawableId -> frame.drawOrderOf[drawableId] } ?: -1 else -1
			uniformsScratch.cullOrder = cullOrder
			pass.drawOverlayEdges(entry.buffers, store, uniformsScratch, if (cullOrder >= 0) orderTexture else null)
		}

		uniformsScratch.cullOrder = -1

		if (editing) {
			setColors(palette.edgeIdle, palette.edgeSelected, palette.edgeActive, opaque = false)
			forEachCageEntry(entries) { entry ->
				if (entry.activeEdgeA >= 0) {
					active(entry, entry.activeEdgeA, entry.activeEdgeB, -1)
					writeColor(uniformsScratch.activeColor, palette.edgeActive, opaque = false, alphaScale = backScaleOf(entry.activeEdgeBack, frame))
					pass.drawOverlayEdges(entry.buffers, store, uniformsScratch)
				}
			}
		}

		// Over the edges, which would cut a ring this thin into pieces, and under the dots.
		if (editing && frame.overlays.weightWarnings) {
			drawWarningRings(pass, sizes, entries, store, frame)
		}

		if (editing && overlay.selectMode == MeshOverlaySelectMode.Vertex) {
			bind(pass, pipelines.overlayVertexDot, frame)
			setColors(palette.vertexIdle, palette.vertexSelected, palette.vertexActive, opaque = false)
			forEachDottedCageEntry(entries, sizes.vertexDotRadiusPx, frame) { entry ->
				batch(entry)
				pass.drawOverlayVertexDots(entry.buffers, store, uniformsScratch)
			}
			forEachDottedCageEntry(entries, sizes.vertexDotRadiusPx, frame) { entry ->
				if (entry.activeVertex >= 0) {
					active(entry, entry.activeVertex, -1, -1)
					writeColor(uniformsScratch.activeColor, palette.vertexActive, opaque = false, alphaScale = backScaleOf(entry.activeVertexBack, frame))
					pass.drawOverlayVertexDots(entry.buffers, store, uniformsScratch)
				}
			}
		}

		if (editing && overlay.selectMode == MeshOverlaySelectMode.Face) {
			// The face colors carry the fill alpha; the dots are the click affordance and render opaque.
			bind(pass, pipelines.overlayFaceDot, frame)
			setColors(palette.faceIdle, palette.faceSelected, palette.faceActive, opaque = true)
			forEachDottedCageEntry(entries, sizes.faceDotRadiusPx, frame, faceDots = true) { entry ->
				batch(entry)
				pass.drawOverlayFaceDots(entry.buffers, store, uniformsScratch)
			}
			forEachDottedCageEntry(entries, sizes.faceDotRadiusPx, frame, faceDots = true) { entry ->
				if (entry.activeFaceA >= 0) {
					active(entry, entry.activeFaceA, entry.activeFaceB, entry.activeFaceC)
					writeColor(uniformsScratch.activeColor, palette.faceActive, opaque = true, alphaScale = backScaleOf(entry.activeFaceBack, frame))
					pass.drawOverlayFaceDots(entry.buffers, store, uniformsScratch)
				}
			}
		}
	}

	/**
	 * Records the weight fill of every cage entry that carries weights; nothing, and no pipeline bound, when no mesh of
	 * the overlay does.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param List<OverlayDrawEntry> entries The overlay's entries, in store order.
	 * @param DeformedPositionStore  store   The store the entries' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, palette, and overlay options.
	 */
	private fun drawWeights(pass: RenderPassEncoder, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		if (entries.none { entry -> entry.weighted }) {
			return
		}

		bind(pass, pipelines.overlayWeightFill, frame)
		uniformsScratch.weightOpacity = frame.overlays.weightFillAlpha
		uniformsScratch.zeroWeightCeiling = zeroWeightCeilingOf(frame.overlays.zeroWeights)
		writeColor(uniformsScratch.zeroWeightColor, frame.palette.weightZero, opaque = false, alphaScale = 1f)
		forEachCageEntry(entries) { entry ->
			if (entry.weighted) {
				batch(entry)
				pass.drawOverlayWeightFill(entry.buffers, store, uniformsScratch)
			}
		}
	}

	/**
	 * Records a fill in the warning color over the marked triangles of every cage entry, in every select mode.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param List<OverlayDrawEntry> entries The overlay's entries, in store order.
	 * @param DeformedPositionStore  store   The store the entries' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, scale, and palette.
	 */
	private fun drawWarningFills(pass: RenderPassEncoder, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		if (entries.none { entry -> entry.warned }) {
			return
		}

		val color = frame.palette.warning
		uniformsScratch.warningDraw = true

		bind(pass, pipelines.overlayFaceFill, frame)
		setColors(color, color, color, opaque = false, alphaScale = WARNING_FILL_ALPHA_SHARE)
		uniformsScratch.sizePx = 0f
		forEachCageEntry(entries) { entry ->
			if (entry.warned) {
				batch(entry)
				pass.drawOverlayFaceFill(entry.buffers, store, uniformsScratch)
			}
		}

		uniformsScratch.warningDraw = false
	}

	/**
	 * Records a ring in the warning color around each marked vertex of every cage entry, in every select mode, with a gap
	 * between it and the vertex dot.  The ring and the gap narrow with the entry's dots, so that on a dense mesh a ring
	 * stays off its neighbors' dots.  Where the dots drop out the rings still draw, since a warning is looked for over the
	 * whole mesh.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param MeshOverlaySizes       sizes   The overlay's sizes in display pixels.
	 * @param List<OverlayDrawEntry> entries The overlay's entries, in store order.
	 * @param DeformedPositionStore  store   The store the entries' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, scale, and palette.
	 */
	private fun drawWarningRings(pass: RenderPassEncoder, sizes: MeshOverlaySizes, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		if (entries.none { entry -> entry.warned }) {
			return
		}

		val color = frame.palette.warning
		uniformsScratch.warningDraw = true

		bind(pass, pipelines.overlayVertexDot, frame)
		setColors(color, color, color, opaque = false)
		forEachCageEntry(entries) { entry ->
			if (entry.warned) {
				val dotRadius = max(fittedDotRadiusOf(entry.dotSpacing, sizes.vertexDotRadiusPx, frame), OVERLAY_DOT_MIN_RADIUS_PX * frame.pixelScale)
				val ringWidth = max(dotRadius * WARNING_RING_WIDTH_SHARE, WARNING_RING_MIN_WIDTH_PX * frame.pixelScale)
				uniformsScratch.holeRadiusPx = dotRadius + ringWidth
				uniformsScratch.sizePx = uniformsScratch.holeRadiusPx + ringWidth
				batch(entry)
				pass.drawOverlayVertexDots(entry.buffers, store, uniformsScratch)
			}
		}

		uniformsScratch.holeRadiusPx = 0f
		uniformsScratch.warningDraw = false
	}

	/**
	 * The weight at or under which the weight fill marks a vertex as a zero.
	 *
	 * @param ZeroWeights zeroWeights The zeros the frame marks.
	 * @return Float 0 for every vertex the shown group gives no weight, [OVERLAY_WEIGHT_UNHELD] for the ones no group holds,
	 *   or a value under both for none: a finite one, since GLSL promises nothing of how an infinity compares.
	 */
	private fun zeroWeightCeilingOf(zeroWeights: ZeroWeights): Float =
		when (zeroWeights) {
			ZeroWeights.None -> OVERLAY_WEIGHT_UNHELD - 1f
			ZeroWeights.Active -> 0f
			ZeroWeights.All -> OVERLAY_WEIGHT_UNHELD
		}

	/**
	 * Runs [draw] over an Edit overlay's cage entries - every entry but its plain wireframe meshes - in store
	 * order, reading the split off each entry rather than building a list for it.
	 *
	 * @param List<OverlayDrawEntry> entries The overlay's entries, in store order.
	 * @param Function               draw    What to record for one cage entry.
	 */
	private inline fun forEachCageEntry(entries: List<OverlayDrawEntry>, draw: (OverlayDrawEntry) -> Unit) {
		for (entry in entries) {
			if (entry.style != MeshStyle.Wireframe) {
				draw(entry)
			}
		}
	}

	/**
	 * Runs [draw] over an Edit overlay's cage entries whose dots draw in this frame, with the scratch uniforms sized
	 * to each entry's dots ([dotRadiusOf]).
	 *
	 * @param List<OverlayDrawEntry> entries  The overlay's entries, in store order.
	 * @param Float                  radiusPx The overlay's dot radius for the domain, in display pixels.
	 * @param OverlayFrame           frame    The pass's camera, viewport, and scale.
	 * @param Boolean                faceDots True for the face dots, which sit as far apart as [OverlayDrawEntry.faceDotSpacing]
	 *   says; false for the vertex dots.
	 * @param Function               draw     What to record for one cage entry.
	 */
	private inline fun forEachDottedCageEntry(entries: List<OverlayDrawEntry>, radiusPx: Float, frame: OverlayFrame, faceDots: Boolean = false, draw: (OverlayDrawEntry) -> Unit) {
		forEachCageEntry(entries) { entry ->
			val radius = dotRadiusOf(if (faceDots) entry.faceDotSpacing else entry.dotSpacing, radiusPx, frame)

			if (radius > 0f) {
				uniformsScratch.sizePx = radius
				draw(entry)
			}
		}
	}

	/**
	 * The radius, in framebuffer pixels, an entry's dots draw at in this frame: the overlay's at the frame's scale, and
	 * for dots that stay apart (a mesh's or a lattice's) no more than [OVERLAY_DOT_SPACING_SHARE] of their spacing on
	 * screen.  0 when that shrinks them under [OVERLAY_DOT_MIN_RADIUS_PX], and the entry draws none.
	 *
	 * @param Float?       spacing  How far apart the entry's dots sit, in world units, or null for dots that keep their size.
	 * @param Float        radiusPx The overlay's dot radius, in display pixels.
	 * @param OverlayFrame frame    The pass's camera, viewport, and scale.
	 * @return Float The radius, or 0 for no dots.
	 */
	private fun dotRadiusOf(spacing: Float?, radiusPx: Float, frame: OverlayFrame): Float {
		val fitted = fittedDotRadiusOf(spacing, radiusPx, frame)

		return if (fitted < radiusPx * frame.pixelScale && fitted < OVERLAY_DOT_MIN_RADIUS_PX * frame.pixelScale) 0f else fitted
	}

	/**
	 * The radius [dotRadiusOf] gives, before dots grown too small are left out.
	 *
	 * @param Float?       spacing  How far apart the entry's dots sit, in world units, or null for dots that keep their size.
	 * @param Float        radiusPx The overlay's dot radius, in display pixels.
	 * @param OverlayFrame frame    The pass's camera, viewport, and scale.
	 * @return Float The radius, in framebuffer pixels.
	 */
	private fun fittedDotRadiusOf(spacing: Float?, radiusPx: Float, frame: OverlayFrame): Float {
		val radius = radiusPx * frame.pixelScale

		if (spacing == null) {
			return radius
		}

		// NDC spans two units across the viewport's width, so the affine's x scale times half the width is the
		// framebuffer pixels one world unit covers.
		val pixelsPerWorldUnit = abs(frame.affine.scaleX) * frame.viewportWidth / 2f

		return min(radius, spacing * pixelsPerWorldUnit * OVERLAY_DOT_SPACING_SHARE)
	}

	/**
	 * Records an islands overlay island-major, in the entries' order, which the producer makes back to front,
	 * so a nearer island's fill covers the outlines of the islands behind it, the way the islands stack for
	 * the pick.  The roles resolve against the palette here, so a palette or role change re-colors without a
	 * new overlay or an upload.  The islands fade by the frame's wireframe opacity, since they are the UV
	 * scene's overlay outside an edit, as the wireframe is the 2D viewport's.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param MeshOverlay            overlay The islands overlay (its sizes).
	 * @param List<OverlayDrawEntry> entries The islands, back to front.
	 * @param DeformedPositionStore  store   The store the islands' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, scale, and palette.
	 */
	private fun drawIslands(pass: RenderPassEncoder, overlay: MeshOverlay, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		if (frame.overlays.wireframeOpacity <= 0f) {
			return
		}

		val palette = frame.palette
		val alphaScale = frame.overlays.wireframeOpacity
		val edgeHalfWidth = overlay.sizes.edgeWidthPx * frame.pixelScale / 2f
		uniformsScratch.viewportWidth = frame.viewportWidth.toFloat()
		uniformsScratch.viewportHeight = frame.viewportHeight.toFloat()
		uniformsScratch.fillIdle = true

		for (entry in entries) {
			val style = (entry.style as? MeshStyle.Island)?.colors
			val fill =
				when (style?.fill ?: IslandFillRole.Idle) {
					IslandFillRole.Idle -> palette.faceIdle
					IslandFillRole.Selected -> palette.faceSelected
				}
			val edge =
				when (style?.edge ?: IslandEdgeRole.Idle) {
					IslandEdgeRole.Idle -> palette.edgeIdle
					IslandEdgeRole.Selected -> palette.edgeSelected
					IslandEdgeRole.Active -> palette.edgeActive
					IslandEdgeRole.Warning -> palette.warning
					IslandEdgeRole.Pinned -> palette.pinnedPlacement
				}
			bind(pass, pipelines.overlayFaceFill, frame)
			setColors(fill, fill, fill, opaque = false, alphaScale = alphaScale)
			uniformsScratch.sizePx = 0f
			batch(entry)
			pass.drawOverlayFaceFill(entry.buffers, store, uniformsScratch)
			bind(pass, pipelines.overlayEdge, frame)
			setColors(edge, edge, edge, opaque = false, alphaScale = alphaScale)
			uniformsScratch.sizePx = edgeHalfWidth
			batch(entry)
			uniformsScratch.cullOrder = -1
			pass.drawOverlayEdges(entry.buffers, store, uniformsScratch)
		}
	}

	/**
	 * Records a deformer overlay role-major, so a deformer in a stronger role lands over a weaker one wherever they
	 * cross, the lattices of a role under its bones.  The deformer the pointer hovers ([FrameOverlays.hoveredDeformer])
	 * leaves its role's batch and draws after it in the palette's hover color at that color's own alpha, so it stands
	 * out over the deformers crossing it whatever its role, its mark, or the opacity.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param MeshOverlay            overlay The deformer overlay (its sizes).
	 * @param List<OverlayDrawEntry> entries The deformers, in store order.
	 * @param DeformedPositionStore  store   The store the deformers' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, scale, palette, drawn roles of each kind, hovered
	 *   deformer, and deformer opacity.
	 */
	private fun drawDeformers(pass: RenderPassEncoder, overlay: MeshOverlay, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		val palette = frame.palette
		uniformsScratch.viewportWidth = frame.viewportWidth.toFloat()
		uniformsScratch.viewportHeight = frame.viewportHeight.toFloat()
		uniformsScratch.fillIdle = true
		uniformsScratch.cullOrder = -1

		for (role in DeformerRole.entries) {
			val drawsLattices = role in frame.latticeRoles && entries.any { entry -> (entry.style as? MeshStyle.Lattice)?.role == role }
			val drawsBones = role in frame.boneRoles && entries.any { entry -> (entry.style as? MeshStyle.Bone)?.role == role }

			if (!drawsLattices && !drawsBones) {
				continue
			}

			val hovered =
				frame.overlays.hoveredDeformer?.let { hoveredId ->
					entries.firstOrNull { entry -> entry.owner.deformerId == hoveredId && drawnRoleOf(entry, frame) == role }
				}

			if (drawsLattices) {
				val roleColor =
					when (role) {
						DeformerRole.Idle -> palette.latticeIdle
						DeformerRole.Selected -> palette.latticeSelected
						DeformerRole.Active -> palette.latticeActive
					}
				drawLatticeBatch(pass, overlay, entries, store, frame, roleColor, alphaScale = frame.overlays.deformerOpacity) { entry ->
					entry !== hovered && (entry.style as? MeshStyle.Lattice)?.role == role
				}
			}

			if (drawsBones) {
				val roleColor =
					when (role) {
						DeformerRole.Idle -> palette.boneIdle
						DeformerRole.Selected -> palette.boneSelected
						DeformerRole.Active -> palette.boneActive
					}
				drawBoneBatch(pass, overlay, entries, store, frame, roleColor, alphaScale = frame.overlays.deformerOpacity) { entry ->
					entry !== hovered && (entry.style as? MeshStyle.Bone)?.role == role
				}
			}

			when (hovered?.style) {
				is MeshStyle.Lattice -> {
					drawLatticeBatch(pass, overlay, entries, store, frame, palette.latticeHover, alphaScale = 1f, overridesMark = true) { entry -> entry === hovered }
				}

				is MeshStyle.Bone -> {
					drawBoneBatch(pass, overlay, entries, store, frame, palette.boneHover, alphaScale = 1f, overridesMark = true) { entry -> entry === hovered }
				}

				else -> {}
			}
		}
	}

	/**
	 * The role a deformer entry draws in this frame, or null when the frame does not draw its kind in its role.
	 *
	 * @param OverlayDrawEntry entry The entry.
	 * @param OverlayFrame     frame The pass's frame.
	 * @return DeformerRole? The role, or null.
	 */
	private fun drawnRoleOf(entry: OverlayDrawEntry, frame: OverlayFrame): DeformerRole? =
		when (val style = entry.style) {
			is MeshStyle.Lattice -> style.role.takeIf { role -> role in frame.latticeRoles }
			is MeshStyle.Bone -> style.role.takeIf { role -> role in frame.boneRoles }
			else -> null
		}

	/**
	 * Records one batch of lattice entries: every included entry's lines, then every included entry's dots, each in
	 * [color] or, for an entry holding an unkeyed Pose-mode shape, the palette's pending color unless [overridesMark]
	 * holds, all at their alpha times [alphaScale].  Each entry's dots draw at its own radius ([dotRadiusOf]).
	 *
	 * @param RenderPassEncoder      pass          The open pass.
	 * @param MeshOverlay            overlay       The deformer overlay (its sizes).
	 * @param List<OverlayDrawEntry> entries       The deformers, in store order.
	 * @param DeformedPositionStore  store         The store the deformers' positions are in.
	 * @param OverlayFrame           frame         The pass's camera, viewport, scale, and palette.
	 * @param OverlayColor           color         The batch's color: its role's, or the hover color.
	 * @param Float                  alphaScale    What each color's alpha is multiplied by (the frame's deformer opacity, or 1).
	 * @param Boolean                overridesMark True when [color] wins over the pending mark (the hovered lattice).
	 * @param Function               includes      Whether an entry belongs to the batch.
	 */
	private inline fun drawLatticeBatch(
		pass: RenderPassEncoder,
		overlay: MeshOverlay,
		entries: List<OverlayDrawEntry>,
		store: DeformedPositionStore,
		frame: OverlayFrame,
		color: OverlayColor,
		alphaScale: Float,
		overridesMark: Boolean = false,
		includes: (OverlayDrawEntry) -> Boolean,
	) {
		val palette = frame.palette
		bind(pass, pipelines.overlayEdge, frame)
		uniformsScratch.sizePx = overlay.sizes.edgeWidthPx * frame.pixelScale / 2f

		for (entry in entries) {
			val lattice = entry.style as? MeshStyle.Lattice ?: continue

			if (includes(entry)) {
				val entryColor = if (lattice.pending && !overridesMark) palette.latticePending else color
				setColors(entryColor, entryColor, entryColor, opaque = false, alphaScale = alphaScale)
				batch(entry)
				pass.drawOverlayEdges(entry.buffers, store, uniformsScratch)
			}
		}

		bind(pass, pipelines.overlayVertexDot, frame)

		for (entry in entries) {
			val lattice = entry.style as? MeshStyle.Lattice ?: continue
			val radius = dotRadiusOf(entry.dotSpacing, overlay.sizes.vertexDotRadiusPx, frame)

			if (includes(entry) && radius > 0f) {
				val entryColor = if (lattice.pending && !overridesMark) palette.latticePending else color
				setColors(entryColor, entryColor, entryColor, opaque = false, alphaScale = alphaScale)
				uniformsScratch.sizePx = radius
				batch(entry)
				pass.drawOverlayVertexDots(entry.buffers, store, uniformsScratch)
			}
		}
	}

	/**
	 * Records one batch of bone entries: every included entry's fill at [BONE_FILL_ALPHA_SHARE] of the color's
	 * alpha, then every included entry's lines, then their dots, each in [color] or, for a bone holding an unkeyed
	 * Pose-mode pose, the palette's bone pending color unless [overridesMark], at its alpha times [alphaScale].
	 *
	 * @param RenderPassEncoder      pass          The open pass.
	 * @param MeshOverlay            overlay       The deformer overlay (its sizes).
	 * @param List<OverlayDrawEntry> entries       The deformers, in store order.
	 * @param DeformedPositionStore  store         The store the deformers' positions are in.
	 * @param OverlayFrame           frame         The pass's camera, viewport, scale, and palette.
	 * @param OverlayColor           color         The batch's color: its role's, or the hover color.
	 * @param Float                  alphaScale    What the color's alpha is multiplied by (the frame's deformer opacity, or 1).
	 * @param Boolean                overridesMark True when [color] wins over the pending mark (the hovered bone).
	 * @param Function               includes      Whether an entry belongs to the batch.
	 */
	private inline fun drawBoneBatch(
		pass: RenderPassEncoder,
		overlay: MeshOverlay,
		entries: List<OverlayDrawEntry>,
		store: DeformedPositionStore,
		frame: OverlayFrame,
		color: OverlayColor,
		alphaScale: Float,
		overridesMark: Boolean = false,
		includes: (OverlayDrawEntry) -> Boolean,
	) {
		val palette = frame.palette
		bind(pass, pipelines.overlayFaceFill, frame)
		uniformsScratch.sizePx = 0f

		for (entry in entries) {
			val bone = entry.style as? MeshStyle.Bone ?: continue

			if (includes(entry)) {
				val entryColor = if (bone.pending && !overridesMark) palette.bonePending else color
				setColors(entryColor, entryColor, entryColor, opaque = false, alphaScale = alphaScale * BONE_FILL_ALPHA_SHARE)
				batch(entry)
				pass.drawOverlayFaceFill(entry.buffers, store, uniformsScratch)
			}
		}

		bind(pass, pipelines.overlayEdge, frame)
		uniformsScratch.sizePx = overlay.sizes.edgeWidthPx * frame.pixelScale / 2f

		for (entry in entries) {
			val bone = entry.style as? MeshStyle.Bone ?: continue

			if (includes(entry)) {
				val entryColor = if (bone.pending && !overridesMark) palette.bonePending else color
				setColors(entryColor, entryColor, entryColor, opaque = false, alphaScale = alphaScale)
				batch(entry)
				pass.drawOverlayEdges(entry.buffers, store, uniformsScratch)
			}
		}

		bind(pass, pipelines.overlayVertexDot, frame)
		uniformsScratch.sizePx = overlay.sizes.vertexDotRadiusPx * frame.pixelScale

		for (entry in entries) {
			val bone = entry.style as? MeshStyle.Bone ?: continue

			if (includes(entry)) {
				val entryColor = if (bone.pending && !overridesMark) palette.bonePending else color
				setColors(entryColor, entryColor, entryColor, opaque = false, alphaScale = alphaScale)
				batch(entry)
				pass.drawOverlayVertexDots(entry.buffers, store, uniformsScratch)
			}
		}
	}

	/**
	 * Records the envelopes the frame draws: every one's area at [ENVELOPE_FILL_ALPHA_SHARE] of the envelope color's alpha,
	 * then every one's outline.
	 *
	 * @param RenderPassEncoder      pass    The open pass.
	 * @param MeshOverlay            overlay The envelope overlay (its sizes).
	 * @param List<OverlayDrawEntry> entries The envelopes, in store order.
	 * @param DeformedPositionStore  store   The store the envelopes' positions are in.
	 * @param OverlayFrame           frame   The pass's camera, viewport, scale, palette, drawn envelopes, and deformer opacity.
	 */
	private fun drawEnvelopes(pass: RenderPassEncoder, overlay: MeshOverlay, entries: List<OverlayDrawEntry>, store: DeformedPositionStore, frame: OverlayFrame) {
		uniformsScratch.viewportWidth = frame.viewportWidth.toFloat()
		uniformsScratch.viewportHeight = frame.viewportHeight.toFloat()
		uniformsScratch.fillIdle = true
		uniformsScratch.cullOrder = -1

		bind(pass, pipelines.overlayFaceFill, frame)
		uniformsScratch.sizePx = 0f
		forEachDrawnEnvelope(entries, frame, alphaShare = ENVELOPE_FILL_ALPHA_SHARE) { entry -> pass.drawOverlayFaceFill(entry.buffers, store, uniformsScratch) }

		bind(pass, pipelines.overlayEdge, frame)
		uniformsScratch.sizePx = overlay.sizes.edgeWidthPx * frame.pixelScale / 2f
		forEachDrawnEnvelope(entries, frame, alphaShare = 1f) { entry -> pass.drawOverlayEdges(entry.buffers, store, uniformsScratch) }
	}

	/**
	 * Runs [draw] over the envelopes the frame draws, with the scratch uniforms set to each one and its color.
	 *
	 * @param List<OverlayDrawEntry> entries    The envelopes, in store order.
	 * @param OverlayFrame           frame      The pass's palette, drawn envelopes, and deformer opacity.
	 * @param Float                  alphaShare What the draw takes of the color's alpha.
	 * @param Function               draw       What to record for one envelope.
	 */
	private inline fun forEachDrawnEnvelope(entries: List<OverlayDrawEntry>, frame: OverlayFrame, alphaShare: Float, draw: (OverlayDrawEntry) -> Unit) {
		val color = frame.palette.boneEnvelope

		for (entry in entries) {
			val role = (entry.style as? MeshStyle.Envelope)?.role

			if (role != null && role in frame.envelopeRoles) {
				val fade = if (role == BoneEnvelopeRole.Shown) frame.overlays.deformerOpacity else 1f
				setColors(color, color, color, opaque = false, alphaScale = fade * alphaShare)
				batch(entry)
				draw(entry)
			}
		}
	}

	/**
	 * Binds one overlay domain's pipeline and the frame's camera.
	 *
	 * @param RenderPassEncoder pass     The open pass.
	 * @param RenderPipeline    pipeline The domain's pipeline.
	 * @param OverlayFrame      frame    The frame's camera and divisor.
	 */
	private fun bind(pass: RenderPassEncoder, pipeline: RenderPipeline, frame: OverlayFrame) {
		pass.setPipeline(pipeline)
		pass.setCamera(frame.affine, frame.screenTexWidth, frame.screenTexHeight)
	}

	/**
	 * Points the scratch uniforms at one mesh's batch: its store offset, no active primitive.
	 *
	 * @param OverlayDrawEntry entry The mesh.
	 */
	private fun batch(entry: OverlayDrawEntry) {
		uniformsScratch.baseOffset = entry.baseOffset
		uniformsScratch.activeDraw = false
		uniformsScratch.activeIndexA = -1
		uniformsScratch.activeIndexB = -1
		uniformsScratch.activeIndexC = -1
	}

	/**
	 * Points the scratch uniforms at one mesh's active primitive.
	 *
	 * @param OverlayDrawEntry entry  The mesh.
	 * @param Int              indexA The primitive's first local index.
	 * @param Int              indexB Its second, or -1.
	 * @param Int              indexC Its third, or -1.
	 */
	private fun active(entry: OverlayDrawEntry, indexA: Int, indexB: Int, indexC: Int) {
		uniformsScratch.baseOffset = entry.baseOffset
		uniformsScratch.activeDraw = true
		uniformsScratch.activeIndexA = indexA
		uniformsScratch.activeIndexB = indexB
		uniformsScratch.activeIndexC = indexC
	}

	/**
	 * The color an Edit overlay entry's unselected edges draw in: an unkeyed Pose-mode lattice's pending color, so the
	 * cage shows what a key would capture, and every other entry's idle edge color.
	 *
	 * @param OverlayDrawEntry   entry   The entry.
	 * @param MeshOverlayPalette palette The palette.
	 * @return OverlayColor The color.
	 */
	private fun idleEdgeColorOf(entry: OverlayDrawEntry, palette: MeshOverlayPalette): OverlayColor = if (entry.style == MeshStyle.PendingCage) palette.latticePending else palette.edgeIdle

	/**
	 * The alpha scale of an active primitive, which its own draw paints without reading its flag: the frame's back
	 * alpha when it faces away, else 1.
	 *
	 * @param Boolean      back  Whether the active primitive faces away.
	 * @param OverlayFrame frame The pass's frame.
	 * @return Float The scale.
	 */
	private fun backScaleOf(back: Boolean, frame: OverlayFrame): Float = if (back) frame.overlays.backFacingAlpha else 1f

	/**
	 * Writes one domain's three colors into the scratch uniforms.
	 *
	 * @param OverlayColor idle       The idle color.
	 * @param OverlayColor selected   The selected color.
	 * @param OverlayColor active     The active color.
	 * @param Boolean      opaque     True to start every alpha from 1 instead of the color's (the face dots).
	 * @param Float        alphaScale What each color's alpha is multiplied by (the wireframe's or the deformers' opacity); 1
	 *   writes it as is.
	 */
	private fun setColors(idle: OverlayColor, selected: OverlayColor, active: OverlayColor, opaque: Boolean, alphaScale: Float = 1f) {
		writeColor(uniformsScratch.idleColor, idle, opaque, alphaScale)
		writeColor(uniformsScratch.selectedColor, selected, opaque, alphaScale)
		writeColor(uniformsScratch.activeColor, active, opaque, alphaScale)
	}

	/**
	 * Writes one color's components into a four-float slot.
	 *
	 * @param FloatArray   slot       The slot.
	 * @param OverlayColor color      The color.
	 * @param Boolean      opaque     True to start from alpha 1 instead of the color's.
	 * @param Float        alphaScale What the alpha is multiplied by when it is written.
	 */
	private fun writeColor(slot: FloatArray, color: OverlayColor, opaque: Boolean, alphaScale: Float) {
		slot[0] = color.red
		slot[1] = color.green
		slot[2] = color.blue
		slot[3] = (if (opaque) 1f else color.alpha) * alphaScale
	}
}