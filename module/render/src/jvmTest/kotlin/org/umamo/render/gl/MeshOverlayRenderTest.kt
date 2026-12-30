package org.umamo.render.gl

import org.umamo.format.raster.RasterImage
import org.umamo.render.FrameOverlays
import org.umamo.render.GridColors
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.ZeroWeights
import org.umamo.render.device.RenderTarget
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlayMesh
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.MeshOverlaySelectMode
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.OVERLAY_WEIGHT_UNHELD
import org.umamo.render.puppet.OverlayColor
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.render.puppet.WARNING_FILL_ALPHA_SHARE
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the mesh overlay on the pixels through the renderer's public API: the dots, edges, and fills land
 * where the art's vertices are, in the palette's colors, by the select mode's rules, blended
 * premultiplied over the art; the sizes follow the render scale; and clearing the overlay leaves a frame
 * byte for byte identical to a renderer that never had one.
 *
 * One untextured band quad over a black grid behind the 1:1 camera, so mesh (x, y) lands at column 32 + x
 * and row 32 + y of the 64-pixel frame: the corners sit at (16, 40), (48, 40), (16, 62), (48, 62), with
 * triangle 0 above the diagonal from (48, 40) to (16, 62) and triangle 1 below it.  Skips without a GL
 * context.
 */
class MeshOverlayRenderTest {
	private val viewportSize = 64
	private val paramA = ParameterId("A")
	private val quadId = DrawableId("band")
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val quadEdges = intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3)
	private val sizes = MeshOverlaySizes(vertexDotRadiusPx = 4f, edgeWidthPx = 2f, faceDotRadiusPx = 3f)
	private val blackGrid = GridColors(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
	private val red = OverlayColor(1f, 0f, 0f, 1f)
	private val green = OverlayColor(0f, 1f, 0f, 1f)
	private val blue = OverlayColor(0f, 0f, 1f, 1f)
	private val magenta = OverlayColor(1f, 0f, 1f, 1f)
	private val halfGray = OverlayColor(0.5f, 0.5f, 0.5f, 0.5f)
	private val halfYellow = OverlayColor(1f, 1f, 0f, 0.5f)

	// Opaque dot and edge colors so a covered pixel reads the color itself; translucent face fills so the
	// fill test pins the premultiplied blend over the art.
	private val palette =
		MeshOverlayPalette.Classic.copy(
			vertexIdle = red,
			vertexSelected = green,
			vertexActive = blue,
			edgeIdle = magenta,
			edgeSelected = green,
			edgeActive = blue,
			faceIdle = halfGray,
			faceSelected = halfYellow,
			faceActive = blue,
			weightZero = halfYellow,
		)

	@Test
	fun vertexModeDrawsDotsAndEdgesOverTheArt() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()
		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, vertexFlags = byteArrayOf(0, 0, 0, 2), activeVertex = 3))

		val frame = live.render()

		assertEquals(listOf(0, 0, 255, 255), frame.at(48, 62), "the active vertex's dot, in the active color")
		assertEquals(listOf(255, 0, 0, 255), frame.at(16, 40), "an idle vertex's dot")
		assertEquals(listOf(255, 0, 255, 255), frame.at(32, 40), "the band of an idle edge, at its midpoint")
		assertEquals(reference.at(22, 44), frame.at(22, 44), "triangle 0's interior keeps the art: outside Face mode an idle face has no fill")
		assertEquals(reference.at(42, 58), frame.at(42, 58), "triangle 1's interior keeps the art")
	}

	@Test
	fun faceModeFillsEveryFaceAndDotsTheCentroids() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()
		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Face, faceFlags = byteArrayOf(0, 2), activeFace = 1))

		val frame = live.render()

		assertClose(blend(reference.at(22, 44), halfGray), frame.at(22, 44), 2, "the idle triangle fills in the idle color over the art")
		assertClose(blend(reference.at(42, 58), halfYellow), frame.at(42, 58), 2, "the active triangle fills as selected, since the active color belongs to its dot")
		assertClose(listOf(128, 128, 128, 255), frame.at(26, 47), 2, "triangle 0's centroid dot is the idle color made opaque")
		assertEquals(listOf(0, 0, 255, 255), frame.at(37, 54), "triangle 1's centroid dot is the active color")
	}

	/**
	 * A weight fills in its color of the ramp: dark blue at 0, green at a half, red at 1, and between them the cyan and the
	 * yellow, at the frame's opacity over the art.
	 */
	@Test
	fun aWeightFillsInItsColorOfTheRamp() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()
		val ramp =
			listOf(
				0f to OverlayColor(0f, 0f, 0.5f, 1f),
				0.25f to OverlayColor(0f, 0.625f, 0.625f, 1f),
				0.5f to OverlayColor(0f, 0.75f, 0f, 1f),
				0.75f to OverlayColor(0.875f, 0.875f, 0f, 1f),
				1f to OverlayColor(1f, 0f, 0f, 1f),
			)

		for ((weight, color) in ramp) {
			live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, vertexWeights = FloatArray(4) { weight }))

			val opaque = live.render(overlays = FrameOverlays(weightOpacity = 1f, zeroWeights = ZeroWeights.None))
			val faded = live.render(overlays = FrameOverlays(weightOpacity = 0.25f, zeroWeights = ZeroWeights.None))

			assertClose(blend(reference.at(22, 44), color), opaque.at(22, 44), 2, "triangle 0 at weight $weight")
			assertClose(blend(reference.at(42, 58), color), opaque.at(42, 58), 2, "triangle 1 at weight $weight")
			assertClose(blend(reference.at(22, 44), color.copy(alpha = 0.25f)), faded.at(22, 44), 2, "weight $weight at a quarter of the opacity")
		}

		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex))
		assertEquals(reference.at(22, 44), live.render().at(22, 44), "a mesh that shows no weights keeps its art")
	}

	/** Each corner of each triangle takes its own vertex's weight, and the ramp is read at the weight between them. */
	@Test
	fun theWeightRunsBetweenTheVertices() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val unmarked = FrameOverlays(weightOpacity = 1f, zeroWeights = ZeroWeights.None)

		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, vertexWeights = floatArrayOf(0f, 1f, 0f, 1f)))
		val across = live.render(overlays = unmarked)
		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, vertexWeights = floatArrayOf(0f, 0f, 1f, 1f)))
		val down = live.render(overlays = unmarked)

		for ((column, row) in listOf(22 to 44, 42 to 58)) {
			assertClose(channelsOf(rampAt(weightAcross(column))), across.at(column, row), 3, "the weight grows to the right at ($column, $row)")
			assertClose(channelsOf(rampAt((row + 0.5f - 40f) / 22f)), down.at(column, row), 3, "the weight grows downward at ($column, $row)")
		}
	}

	/**
	 * A marked zero draws in the palette's zero color at that color's own alpha, and the choice of zeros decides which
	 * vertices are marked: none, every one at 0, or only the ones no group holds.
	 */
	@Test
	fun theZeroColorMarksTheZerosTheFrameAsksFor() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()
		val lowest = blend(reference.at(22, 44), OverlayColor(0f, 0f, 0.5f, 0.5f))
		val zeroColor = blend(reference.at(22, 44), halfYellow.copy(alpha = 0.25f))
		val expected =
			listOf(
				Triple(0f, ZeroWeights.None, lowest),
				Triple(0f, ZeroWeights.Active, zeroColor),
				Triple(0f, ZeroWeights.All, lowest),
				Triple(OVERLAY_WEIGHT_UNHELD, ZeroWeights.None, lowest),
				Triple(OVERLAY_WEIGHT_UNHELD, ZeroWeights.Active, zeroColor),
				Triple(OVERLAY_WEIGHT_UNHELD, ZeroWeights.All, zeroColor),
			)

		for ((weight, zeroWeights, pixel) in expected) {
			live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, vertexWeights = FloatArray(4) { weight }))
			val frame = live.render(overlays = FrameOverlays(weightOpacity = 0.5f, zeroWeights = zeroWeights))
			assertClose(pixel, frame.at(22, 44), 2, "a weight of $weight with $zeroWeights marked")
		}
	}

	/**
	 * Between a marked vertex and one that holds weight, the zero color fades by the square of how near the marked one is,
	 * over the ramp of a weight that runs from 0: a vertex no group holds does not pull the weight beside it under 0.
	 */
	@Test
	fun theZeroColorFadesIntoTheRamp() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()

		for (leftWeight in listOf(0f, OVERLAY_WEIGHT_UNHELD)) {
			live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, vertexWeights = floatArrayOf(leftWeight, 1f, leftWeight, 1f)))
			val frame = live.render(overlays = FrameOverlays(weightOpacity = 1f, zeroWeights = ZeroWeights.Active))

			for ((column, row) in listOf(22 to 44, 42 to 58)) {
				val weight = weightAcross(column)
				val share = (1f - weight) * (1f - weight)
				val ramp = rampAt(weight)
				val color =
					OverlayColor(
						ramp.red + (halfYellow.red - ramp.red) * share,
						ramp.green + (halfYellow.green - ramp.green) * share,
						ramp.blue + (halfYellow.blue - ramp.blue) * share,
						1f + (halfYellow.alpha - 1f) * share,
					)
				assertClose(blend(reference.at(column, row), color), frame.at(column, row), 3, "$leftWeight on the left, at ($column, $row)")
			}
		}
	}

	/** The cage reads over the fill: a selected face's fill blends over the ramp, and the edges and dots cover it. */
	@Test
	fun theCageDrawsOverTheWeights() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, faceFlags = byteArrayOf(1, 0), vertexWeights = FloatArray(4) { 0.5f }))

		val frame = live.render(overlays = FrameOverlays(weightOpacity = 1f))

		assertClose(blend(listOf(0, 191, 0, 255), halfYellow), frame.at(22, 44), 2, "the selected face fills over the ramp's green")
		assertClose(listOf(0, 191, 0, 255), frame.at(42, 58), 2, "the other shows the ramp alone")
		assertEquals(listOf(255, 0, 0, 255), frame.at(16, 40), "a dot covers it")
		assertEquals(listOf(255, 0, 255, 255), frame.at(32, 40), "and an edge")
	}

	/**
	 * A marked triangle fills and a marked vertex is ringed in the warning color, whatever the vertex's own role and in
	 * Vertex and Edge mode alike, and the ones that are not marked draw as they did.  Between a vertex dot and its ring the
	 * frame is what it is with no mark, and the ring covers the edges it crosses.
	 */
	@Test
	fun theMarkedVerticesAndTrianglesDrawInTheWarningColor() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()
		val warning = MeshOverlayPalette.Classic.warning

		for (selectMode in listOf(MeshOverlaySelectMode.Vertex, MeshOverlaySelectMode.Edge)) {
			for (role in listOf<Byte>(0, 1, 2)) {
				val unmarked = overlay(selectMode, vertexFlags = byteArrayOf(role, 0, 0, 0), activeVertex = if (role.toInt() == 2) 0 else null)
				val marked = MeshOverlay(unmarked.kind, unmarked.selectMode, listOf(unmarked.meshes.single().withWarnings(intArrayOf(0), intArrayOf(0), faceCount = 2)), unmarked.sizes)
				live.renderer.setMeshOverlay(marked)
				val frame = live.render()
				live.renderer.setMeshOverlay(unmarked)
				val plain = live.render()

				// Left of the art's corner, the dot reaches 4 pixels out and the ring goes from 6.4 to 8.8.
				assertEquals(plain.at(13, 40), frame.at(13, 40), "$selectMode: a marked vertex of role $role keeps its dot")
				assertEquals(reference.at(10, 40), frame.at(10, 40), "$selectMode: the gap around it shows what is behind")
				assertClose(channelsOf(warning), frame.at(8, 40), 2, "$selectMode: the ring around the gap")
				assertClose(channelsOf(warning), frame.at(23, 40), 2, "$selectMode: the ring over the edge it crosses")
				assertEquals(reference.at(55, 61), frame.at(55, 61), "$selectMode: no ring around the last vertex")
				assertClose(blend(reference.at(24, 48), warning.copy(alpha = warning.alpha * WARNING_FILL_ALPHA_SHARE)), frame.at(24, 48), 2, "$selectMode: the marked triangle")
				assertEquals(reference.at(42, 58), frame.at(42, 58), "$selectMode: the other keeps its art")

				live.renderer.setMeshOverlay(marked)
				val hidden = live.render(overlays = FrameOverlays(weightWarnings = false))
				assertContentEquals(plain.rgba, hidden.rgba, "$selectMode: a frame that does not ask is the one with no marks")
			}
		}
	}

	/**
	 * The weight at a column's middle when the band's left corners weigh 0 and its right ones 1.
	 *
	 * @param Int column The column, from 16 to 48.
	 * @return Float The weight.
	 */
	private fun weightAcross(column: Int): Float = (column + 0.5f - 16f) / 32f

	/**
	 * The ramp's color at a weight, straight from its definition: the hue from blue down to red, full saturation, and the
	 * brightness from a half to full raised to 1.5, with each channel then raised to 1 / 1.5.
	 *
	 * @param Float weight The weight, above 0 and up to 1.
	 * @return OverlayColor The opaque color.
	 */
	private fun rampAt(weight: Float): OverlayColor {
		val sixths = (1f - weight) * 4f
		val value = (0.5f + 0.5f * weight).pow(1.5f)
		val rising = value * (sixths % 1f)
		val falling = value - rising
		val (red, green, blue) =
			when (sixths.toInt()) {
				0 -> Triple(value, rising, 0f)
				1 -> Triple(falling, value, 0f)
				2 -> Triple(0f, value, rising)
				else -> Triple(0f, falling, value)
			}

		return OverlayColor(red.pow(1f / 1.5f), green.pow(1f / 1.5f), blue.pow(1f / 1.5f), 1f)
	}

	/**
	 * An opaque color as a frame pixel.
	 *
	 * @param OverlayColor color The color.
	 * @return List<Int> Its channels in 0..255.
	 */
	private fun channelsOf(color: OverlayColor): List<Int> = blend(listOf(0, 0, 0, 255), color)

	/**
	 * An Object-mode wireframe's edge band draws in the opaque edge color at full opacity, at half alpha
	 * over the art at half opacity, and not at all at zero.
	 */
	@Test
	fun theWireframeFadesWithTheFramesOpacity() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val reference = live.render()
		live.renderer.setMeshOverlay(overlay(MeshOverlaySelectMode.Vertex, kind = MeshOverlayKind.ObjectWireframe))

		val full = live.render()
		val faded = live.render(overlays = FrameOverlays(wireframeOpacity = 0.5f))
		val gone = live.render(overlays = FrameOverlays(wireframeOpacity = 0f))

		assertEquals(listOf(255, 0, 255, 255), full.at(32, 40), "at full opacity the edge band is the opaque idle edge color")
		assertClose(blend(reference.at(32, 40), magenta.copy(alpha = 0.5f)), faded.at(32, 40), 2, "at half opacity the band is the edge color at half alpha over the art")
		assertEquals(reference.at(32, 40), gone.at(32, 40), "at zero the art shows through untouched")
	}

	@Test
	fun theDotsFollowTheRenderScaleAndAClearedOverlayLeavesNoTrace() {
		requireHeadlessGl("[overlay-render]")
		val live = LiveOverlayRenderer()
		val vertexOverlay = overlay(MeshOverlaySelectMode.Vertex)

		// Vertex 0 sits at (16, 40); the dot's four-pixel radius reaches three pixels above it, not six.
		val reference = live.render()
		live.renderer.setMeshOverlay(vertexOverlay)
		val atScaleOne = live.render()
		assertEquals(listOf(255, 0, 0, 255), atScaleOne.at(16, 37), "three pixels above the corner is inside the dot")
		assertEquals(reference.at(16, 34), atScaleOne.at(16, 34), "six pixels above it is past the dot and its fade")

		// A supersampled frame has twice the pixels through a camera at twice the zoom, as the engine renders
		// it, so the corner lands at (32, 80) and the dot must reach eight framebuffer pixels to keep its
		// on-screen size: six pixels above the corner is now inside it.
		val doubled = viewportSize * 2
		live.renderer.setRenderScale(2f)
		live.renderer.setCamera(ViewportCamera(0f, 0f, 2f))
		live.renderer.setMeshOverlay(null)
		val referenceDoubled = live.render(size = doubled)
		live.renderer.setMeshOverlay(vertexOverlay)
		val atScaleTwo = live.render(size = doubled)
		assertEquals(listOf(255, 0, 0, 255), atScaleTwo.at(32, 74, width = doubled), "six framebuffer pixels above the corner is inside the doubled dot")
		assertEquals(referenceDoubled.at(32, 68, width = doubled), atScaleTwo.at(32, 68, width = doubled), "twelve is past it")

		live.renderer.setRenderScale(1f)
		live.renderer.setCamera(ViewportCamera(0f, 0f, 1f))
		live.renderer.setMeshOverlay(null)
		val cleared = live.render()
		val fresh = LiveOverlayRenderer().render()
		assertContentEquals(fresh.rgba, cleared.rgba, "with the overlay cleared the frame is the frame of a renderer that never had one")
	}

	/**
	 * An Edit overlay over the quad with the given flags and actives.
	 *
	 * @param MeshOverlaySelectMode selectMode    The select mode.
	 * @param ByteArray             vertexFlags   The vertex flags.
	 * @param ByteArray             faceFlags     The face flags.
	 * @param Int?                  activeVertex  The active vertex, or null.
	 * @param Int?                  activeFace    The active triangle, or null.
	 * @param MeshOverlayKind       kind          The overlay kind; the Edit cage by default.
	 * @param FloatArray?           vertexWeights The vertex weights the quad shows, or null for none.
	 * @return MeshOverlay The overlay.
	 */
	private fun overlay(
		selectMode: MeshOverlaySelectMode,
		vertexFlags: ByteArray = ByteArray(4),
		faceFlags: ByteArray = ByteArray(2),
		activeVertex: Int? = null,
		activeFace: Int? = null,
		kind: MeshOverlayKind = MeshOverlayKind.Edit,
		vertexWeights: FloatArray? = null,
	): MeshOverlay =
		MeshOverlay(
			kind,
			selectMode,
			listOf(MeshOverlayMesh(ElementOwner.Drawable(quadId), 4, quadEdges, vertexFlags, ByteArray(5), faceFlags, activeVertex, null, activeFace, vertexWeights = vertexWeights)),
			sizes,
		)

	/**
	 * One pixel's channels, top row first.
	 *
	 * @param Int column The column.
	 * @param Int row    The row from the top.
	 * @param Int width  The frame width in pixels.
	 * @return List<Int> Red, green, blue, alpha in 0..255.
	 */
	private fun RasterImage.at(column: Int, row: Int, width: Int = viewportSize): List<Int> {
		val offset = (row * width + column) * 4

		return (0 until 4).map { channelIndex -> rgba[offset + channelIndex].toInt() and 0xFF }
	}

	/**
	 * The premultiplied frame pixel a straight-alpha color leaves over [under]: ONE / ONE_MINUS_SRC_ALPHA
	 * with the color premultiplied in the shader.
	 *
	 * @param List<Int>    under The frame pixel beneath, as read back.
	 * @param OverlayColor color The straight-alpha color drawn over it.
	 * @return List<Int> The expected pixel.
	 */
	private fun blend(under: List<Int>, color: OverlayColor): List<Int> {
		val keep = 1f - color.alpha

		return listOf(
			(color.red * color.alpha * 255f + under[0] * keep).roundToInt(),
			(color.green * color.alpha * 255f + under[1] * keep).roundToInt(),
			(color.blue * color.alpha * 255f + under[2] * keep).roundToInt(),
			(color.alpha * 255f + under[3] * keep).roundToInt(),
		)
	}

	/**
	 * Asserts every channel of [actual] is within [tolerance] of [expected].
	 *
	 * @param List<Int> expected  The expected channels.
	 * @param List<Int> actual    The channels read back.
	 * @param Int       tolerance The largest channel difference allowed.
	 * @param String    label     What the pixel is, for the failure message.
	 */
	private fun assertClose(expected: List<Int>, actual: List<Int>, tolerance: Int, label: String) {
		val worst = expected.zip(actual).maxOf { (want, got) -> abs(want - got) }
		assertTrue(worst <= tolerance, "$label: expected $expected, read $actual")
	}

	/**
	 * A renderer over the band quad behind a black grid and the 1:1 camera, posed at rest, with the test
	 * palette, rendering into a target of the frame's size on demand.
	 */
	private inner class LiveOverlayRenderer {
		private val device = GlRenderDevice()
		val renderer = PuppetRenderer(bandModel(), PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		private var target: RenderTarget? = null
		private var targetSize = 0

		init {
			renderer.initGl()
			renderer.setGrid(blackGrid, 100f, 10)
			renderer.setCamera(ViewportCamera(0f, 0f, 1f))
			renderer.setMeshOverlayPalette(palette)
			renderer.setPose(emptyMap())
		}

		/**
		 * Renders one frame at the given square size and reads it back.
		 *
		 * @param Int           size     The frame's edge in pixels.
		 * @param FrameOverlays overlays What the frame draws beyond the backdrop; everything by default.
		 * @return RasterImage The frame, top row first.
		 */
		fun render(size: Int = viewportSize, overlays: FrameOverlays = FrameOverlays()): RasterImage {
			val frameTarget = targetOf(size)
			renderer.render(frameTarget, size, size, overlays = overlays)

			return device.readPixels(frameTarget)
		}

		/**
		 * The target of the given size, allocated on the first ask and replaced when the size changes.
		 *
		 * @param Int size The edge in pixels.
		 * @return RenderTarget The target.
		 */
		private fun targetOf(size: Int): RenderTarget {
			val current = target

			if (current != null && targetSize == size) {
				return current
			}

			current?.let { stale -> device.destroyRenderTarget(stale) }
			val fresh = device.createRenderTarget(RenderTargetSpec(size, size, TextureFormat.Rgba8, sampled = true))
			target = fresh
			targetSize = size

			return fresh
		}
	}

	/**
	 * Builds a one-quad model with an untextured band keyed with a zero-delta cell, so it draws its fallback color.
	 *
	 * @return PuppetModel The model.
	 */
	private fun bandModel(): PuppetModel {
		val positions = floatArrayOf(-16f, 8f, 16f, 8f, -16f, 30f, 16f, 30f)
		val band =
			Drawable(
				id = quadId,
				name = quadId.raw,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), quadIndices),
				geometryGrid = KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size))))),
			)

		return PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(band),
			rootChildren = listOf(OrgChild.Drawable(quadId)),
			rootPartId = null,
		)
	}
}