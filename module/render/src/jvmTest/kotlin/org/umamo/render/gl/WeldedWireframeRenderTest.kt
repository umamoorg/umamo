package org.umamo.render.gl

import org.umamo.format.raster.RasterImage
import org.umamo.render.GridColors
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlayMesh
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.MeshOverlaySelectMode
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.OverlayColor
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins on the pixels where the mesh overlay draws over a glued mesh: a wireframe's lines sit on the edge of the
 * art the weld moved, at full and at part intensity, and an Edit cage's stay on the mesh's own unwelded edge.
 *
 * The probe is the glue validation's: an index-less anchor and a quad across a gap from it, whose left edge
 * the glue pulls fully onto the anchor's right edge, so a weld moves that edge 30 pixels and a wire that
 * missed it is unmissable.  Behind the 1:1 camera of a 128-pixel frame, mesh x lands at column 64 + x: the
 * quad's left edge rests at column 74 and welds to column 44.  Each frame is read along one row through the
 * quad, between its vertices and clear of its diagonal's near end.  Skips without a GL context.
 */
class WeldedWireframeRenderTest {
	private val viewportSize = 128
	private val probeRow = 66
	private val paramA = ParameterId("A")
	private val anchorId = DrawableId("anchor")
	private val weldedId = DrawableId("welded")
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val quadEdges = intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3)
	private val blackGrid = GridColors(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
	private val magenta = OverlayColor(1f, 0f, 1f, 1f)

	/** At full intensity and at half, the wireframe's left line is on the art's welded left edge. */
	@Test
	fun aWireframeSitsOnTheWeldedArt() {
		requireHeadlessGl("[welded-wireframe]")
		val live = LiveRenderer(pairModel(intensity = 1f))

		for ((intensity, expectedColumn) in listOf(1f to 44, 0.5f to 59)) {
			live.show(pairModel(intensity), overlay = null)
			val artEdge = assertNotNull(firstColumn(live.render()) { pixel -> pixel.take(3).any { channel -> channel != 0 } }, "the quad draws")
			assertTrue(abs(artEdge - expectedColumn) <= 1, "probe sanity at intensity $intensity: the weld puts the art's left edge at column $expectedColumn, read $artEdge")

			live.show(pairModel(intensity), overlayOver(MeshOverlayKind.ObjectWireframe))
			val wireEdge = assertNotNull(firstColumn(live.render(), ::isWire), "the wireframe draws at intensity $intensity")

			// The line is two pixels wide, centered on the edge, so it starts a pixel before the art does.
			assertTrue(abs(wireEdge - artEdge) <= 2, "at intensity $intensity the wire's left line is on the art's left edge: art at $artEdge, wire at $wireEdge")
		}
	}

	/** An Edit cage's left line stays where the quad's own left edge rests, 30 pixels from the welded art's. */
	@Test
	fun aCageStaysOnTheMeshsOwnVertices() {
		requireHeadlessGl("[welded-wireframe]")
		val live = LiveRenderer(pairModel(intensity = 1f))
		live.show(pairModel(intensity = 1f), overlayOver(MeshOverlayKind.Edit))

		val cageEdge = assertNotNull(firstColumn(live.render(), ::isWire), "the cage draws")

		assertTrue(abs(cageEdge - 74) <= 2, "the cage's left line is on the quad's own left edge at column 74, read $cageEdge")
	}

	/**
	 * Whether a pixel is the overlay's line color.
	 *
	 * @param List<Int> pixel Red, green, blue, alpha in 0..255.
	 * @return Boolean True for opaque magenta.
	 */
	private fun isWire(pixel: List<Int>): Boolean = pixel == listOf(255, 0, 255, 255)

	/**
	 * The first column of the probe row whose pixel [matches], scanning from the left.
	 *
	 * @param RasterImage frame   The frame, top row first.
	 * @param Function    matches Whether a pixel counts.
	 * @return Int? The column, or null when no pixel of the row matches.
	 */
	private fun firstColumn(frame: RasterImage, matches: (List<Int>) -> Boolean): Int? =
		(0 until viewportSize).firstOrNull { column ->
			val offset = (probeRow * viewportSize + column) * 4

			matches((0 until 4).map { channelIndex -> frame.rgba[offset + channelIndex].toInt() and 0xFF })
		}

	/**
	 * An overlay of the given kind over the welded quad, every flag idle.
	 *
	 * @param MeshOverlayKind kind The overlay's kind.
	 * @return MeshOverlay The overlay.
	 */
	private fun overlayOver(kind: MeshOverlayKind): MeshOverlay =
		MeshOverlay(
			kind,
			MeshOverlaySelectMode.Vertex,
			listOf(MeshOverlayMesh(ElementOwner.Drawable(weldedId), 4, quadEdges, ByteArray(4), ByteArray(5), ByteArray(2), null, null, null)),
			MeshOverlaySizes(vertexDotRadiusPx = 3f, edgeWidthPx = 2f, faceDotRadiusPx = 3f),
		)

	/**
	 * A flat quad over [positions] that rests at them.
	 *
	 * @param DrawableId id        The drawable.
	 * @param FloatArray positions The rest positions.
	 * @param IntArray   indices   The triangle indices; empty for a weld anchor.
	 * @return Drawable The drawable.
	 */
	private fun quad(id: DrawableId, positions: FloatArray, indices: IntArray): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), indices),
			geometryGrid = KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size))))),
		)

	/**
	 * The anchor (x from -40 to -20; vertices 1 and 3 are its right edge) and the welded quad (x from 10 to 30;
	 * vertices 0 and 2 are its left edge), glued so that the quad's whole left edge moves toward the anchor's
	 * right.
	 *
	 * @param Float intensity The glue's intensity.
	 * @return PuppetModel The model.
	 */
	private fun pairModel(intensity: Float): PuppetModel {
		val drawables =
			listOf(
				quad(anchorId, floatArrayOf(-40f, -10f, -20f, -10f, -40f, 10f, -20f, 10f), IntArray(0)),
				quad(weldedId, floatArrayOf(10f, -10f, 30f, -10f, 10f, 10f, 30f, 10f), quadIndices),
			)

		return PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			glues = listOf(Glue(anchorId, weldedId, listOf(GluePair(1, 0, 0f, 1f), GluePair(3, 2, 0f, 1f)), intensity = intensity)),
		)
	}

	/**
	 * A renderer behind a black grid and the 1:1 camera, with the overlay's idle line in opaque magenta, drawing
	 * into one target.
	 *
	 * @param PuppetModel model The first model it shows.
	 */
	private inner class LiveRenderer(
		model: PuppetModel,
	) {
		private val device = GlRenderDevice()
		private val renderer = PuppetRenderer(model, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		private val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))

		init {
			renderer.initGl()
			renderer.setGrid(blackGrid, 100f, 10)
			renderer.setCamera(ViewportCamera(0f, 0f, 1f))
			renderer.setMeshOverlayPalette(MeshOverlayPalette.Classic.copy(edgeIdle = magenta))
		}

		/**
		 * Brings the renderer to a model and an overlay, posed at rest.
		 *
		 * @param PuppetModel  model   The model to show.
		 * @param MeshOverlay? overlay The overlay to draw over it, or null for none.
		 */
		fun show(model: PuppetModel, overlay: MeshOverlay?) {
			renderer.updateModel(model)
			renderer.setMeshOverlay(overlay)
			renderer.setPose(emptyMap())
		}

		/**
		 * Renders one frame and reads it back.
		 *
		 * @return RasterImage The frame, top row first.
		 */
		fun render(): RasterImage {
			renderer.render(target, viewportSize, viewportSize)

			return device.readPixels(target)
		}
	}
}