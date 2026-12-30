package org.umamo.render.gl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import org.umamo.render.DecodedImage
import org.umamo.render.DrawableLayerDraw
import org.umamo.render.GridColors
import org.umamo.render.LayerDrawPlan
import org.umamo.render.LayerRasterBatch
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

// Erica's skin tone, taken from the upper-lip patch where the rim fringe showed.
private const val SKIN_RED = 255
private const val SKIN_GREEN = 244
private const val SKIN_BLUE = 233

// Rounding room for fixed-function blend and 8-bit target; the dark rim fringe runs to tens of units.
private const val RIM_TOLERANCE = 2

/**
 * Verifies that source-artwork display samples the layer image instead of the packed atlas and
 * persists across an unrelated edit.
 *
 * The renderer's diff compares UV arrays by reference identity, so a display-source switch uses a UV
 * affine uniform rather than re-uploading UV buffers.  Self-skips when no GL context is available,
 * like [UvReuploadTest].
 */
class SourceLayerDisplayRenderTest {
	private val viewportSize = 200
	private val paramA = ParameterId("A")
	private val probeId = DrawableId("LayerProbe")

	// A 120x120 quad centered at the origin; at zoom 1 it covers pixels ~40..160 in the 200x200 viewport.
	private val quadPositions = floatArrayOf(-60f, -60f, 60f, -60f, -60f, 60f, 60f, 60f)
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)

	// Sampled well inside the image so a filtered lookup never straddles an edge.
	private val quadUvs = floatArrayOf(0.05f, 0.95f, 0.95f, 0.95f, 0.05f, 0.05f, 0.95f, 0.05f)

	// Extends half the quad width past the art on each side, leaving the art over the middle 25%.
	private val overhangUvs = floatArrayOf(-0.5f, 1.5f, 1.5f, 1.5f, -0.5f, -0.5f, 1.5f, -0.5f)
	private val overhangArtAreaFraction = 0.25f

	private fun solidImage(red: Int, green: Int, size: Int = 8): DecodedImage {
		val rgba = ByteArray(size * size * 4)

		for (pixel in rgba.indices step 4) {
			rgba[pixel] = red.toByte()
			rgba[pixel + 1] = green.toByte()
			rgba[pixel + 2] = 0
			rgba[pixel + 3] = 0xFF.toByte()
		}

		return DecodedImage(rgba, size, size)
	}

	private fun probeModel(uvs: FloatArray = quadUvs): PuppetModel {
		val drawable =
			Drawable(
				id = probeId,
				name = "LayerProbe",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(quadPositions.copyOf(), uvs.copyOf(), quadIndices),
				// One zero-delta keyform so the drawable is keyed; the base mesh alone drives its shape.
				geometryGrid =
					KeyformGrid(
						listOf(KeyformAxis(paramA, floatArrayOf(0f))),
						listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(quadPositions.size)))),
					),
			)

		return PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(drawable),
			rootChildren = listOf(OrgChild.Drawable(drawable.id)),
			rootPartId = null,
		)
	}

	/** The mapping pointing the probe at its own green artwork, with an identity affine. */
	private fun artworkPlan(imageSize: Int = 8): LayerDrawPlan =
		LayerDrawPlan(
			drawsByDrawableId = mapOf(probeId.raw to DrawableLayerDraw("green", floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f))),
			layerByteCostByKey = mapOf("green" to imageSize.toLong() * imageSize.toLong() * 4L),
		)

	/** The decoded pixels answering that mapping. */
	private fun artworkBatch(imageSize: Int = 8): LayerRasterBatch =
		LayerRasterBatch(rastersByLayerKey = mapOf("green" to solidImage(red = 0x00, green = 0xFF, size = imageSize)))

	/**
	 * Pushes the mapping before its pixels, since the renderer only uploads layers requested by the plan.
	 */
	private fun PuppetRenderer.displayFromArtwork(imageSize: Int = 8) {
		setSourceLayerPlan(artworkPlan(imageSize))
		deliverSourceLayerRasters(artworkBatch(imageSize))
	}

	/**
	 * Toggles culling while keeping positions, UVs, indices, and keyforms shared by reference (a Keep edit).
	 */
	private fun compositeEditedModel(source: PuppetModel): PuppetModel {
		val drawable = source.drawables.single()

		return source.copy(drawables = listOf(drawable.copy(culling = !drawable.culling)))
	}

	@Test
	fun puppetDisplaysFromArtworkAndSurvivesAnUnrelatedEdit() {
		requireHeadlessGl("[layer-display]")
		val source = probeModel()
		val device = GlRenderDevice()
		val renderer =
			PuppetRenderer(
				source,
				PuppetTextures(listOf(solidImage(red = 0xFF, green = 0x00)), mapOf(probeId.raw to 0), premultipliedAlpha = false),
				device,
			)
		renderer.initGl()
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		// A fixed 1:1 camera centered on the origin, so the quad never moves - only its texels do.
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		fun frame(): ByteBuffer {
			renderer.setPose(emptyMap())
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
			renderer.render(target, viewportSize, viewportSize)

			return readPixels(viewportSize, viewportSize)
		}

		// Background only, so the art can be isolated by differencing against it.
		renderer.setShownDrawables(emptySet())
		val background = frame()

		// Frame A: displaying from the atlas (red).
		renderer.setShownDrawables(setOf(probeId))
		val statsAtlas = artColorStats(frame(), background, viewportSize, viewportSize)

		// Frame B: displaying from the artwork (green).
		renderer.displayFromArtwork()
		val statsArtwork = artColorStats(frame(), background, viewportSize, viewportSize)

		// Frame C: an unrelated composite edit while still displaying from the artwork.
		renderer.updateModel(compositeEditedModel(source))
		val statsAfterEdit = artColorStats(frame(), background, viewportSize, viewportSize)

		// Frame D: back to the atlas.
		renderer.setSourceLayerPlan(LayerDrawPlan.EMPTY)
		val statsBack = artColorStats(frame(), background, viewportSize, viewportSize)

		println(
			"[layer-display] atlas r=${statsAtlas.meanRed} g=${statsAtlas.meanGreen} | " +
				"artwork r=${statsArtwork.meanRed} g=${statsArtwork.meanGreen} | " +
				"afterEdit r=${statsAfterEdit.meanRed} g=${statsAfterEdit.meanGreen} | " +
				"back r=${statsBack.meanRed} g=${statsBack.meanGreen}",
		)

		assertTrue(statsAtlas.mass > 1000, "the probe did not render from the atlas (mass ${statsAtlas.mass})")
		assertTrue(
			statsAtlas.meanRed > 200f && statsAtlas.meanGreen < 60f,
			"the atlas frame should sample the red page (r=${statsAtlas.meanRed} g=${statsAtlas.meanGreen})",
		)
		assertTrue(statsArtwork.mass > 1000, "the probe did not render from its artwork (mass ${statsArtwork.mass})")
		assertTrue(
			statsArtwork.meanGreen > 200f && statsArtwork.meanRed < 60f,
			"the artwork frame should sample the green image (r=${statsArtwork.meanRed} g=${statsArtwork.meanGreen})",
		)
		// The display source moves texels, never geometry.
		assertTrue(abs(statsArtwork.centroidX - statsAtlas.centroidX) < 2f, "the art moved in x when the display source changed")
		assertTrue(abs(statsArtwork.centroidY - statsAtlas.centroidY) < 2f, "the art moved in y when the display source changed")

		// Regression: an unrelated edit must not revert the display to the atlas.
		assertTrue(
			statsAfterEdit.meanGreen > 200f && statsAfterEdit.meanRed < 60f,
			"an unrelated edit reverted the display to the atlas (r=${statsAfterEdit.meanRed} g=${statsAfterEdit.meanGreen})",
		)

		// And the switch is reversible.
		assertTrue(
			statsBack.meanRed > 200f && statsBack.meanGreen < 60f,
			"clearing the artwork should return to the atlas (r=${statsBack.meanRed} g=${statsBack.meanGreen})",
		)
	}

	/**
	 * A mesh overhanging its layer image must show nothing past the image border.
	 *
	 * Layer images lack atlas padding, so edge clamping would streak border texels across the overhang.
	 * The layer texture wraps to a transparent border to match the official Cubism Editor.
	 */
	@Test
	fun artworkDisplayShowsNothingWhereTheMeshOverhangsItsArt() {
		requireHeadlessGl("[layer-overhang]")
		val source = probeModel(overhangUvs)
		val device = GlRenderDevice()
		val renderer =
			PuppetRenderer(
				source,
				PuppetTextures(listOf(solidImage(red = 0xFF, green = 0x00)), mapOf(probeId.raw to 0), premultipliedAlpha = false),
				device,
			)
		renderer.initGl()
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		fun frame(): ByteBuffer {
			renderer.setPose(emptyMap())
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
			renderer.render(target, viewportSize, viewportSize)

			return readPixels(viewportSize, viewportSize)
		}

		renderer.setShownDrawables(emptySet())
		val background = frame()
		renderer.setShownDrawables(setOf(probeId))

		// Large enough that the border blend stays well under a pixel.
		renderer.displayFromArtwork(imageSize = 256)
		val statsArtwork = artColorStats(frame(), background, viewportSize, viewportSize)

		// The quad is 120x120 world units at zoom 1, so its full screen footprint is 120x120 pixels.
		val quadPixels = 120 * 120
		val expectedArtPixels = quadPixels * overhangArtAreaFraction
		println(
			"[layer-overhang] artwork mass ${statsArtwork.mass} px (quad $quadPixels, art ~$expectedArtPixels) " +
				"r=${statsArtwork.meanRed} g=${statsArtwork.meanGreen}",
		)

		assertTrue(statsArtwork.mass > expectedArtPixels * 0.7f, "the art did not render at all (mass ${statsArtwork.mass})")
		assertTrue(
			statsArtwork.mass < expectedArtPixels * 1.4f,
			"the mesh's overhang sampled the layer's border instead of nothing: ${statsArtwork.mass} px lit, " +
				"~$expectedArtPixels expected (a whole-quad $quadPixels means edge clamping)",
		)
		assertTrue(
			statsArtwork.meanGreen > 200f && statsArtwork.meanRed < 60f,
			"what did render is not the artwork (r=${statsArtwork.meanRed} g=${statsArtwork.meanGreen})",
		)
	}

	/**
	 * A mesh overhanging an atlas page must show nothing past the page border.
	 *
	 * A CMO3 may draw straight from an unpadded model image as the page, so pages also wrap to a
	 * transparent border.
	 */
	@Test
	fun atlasDisplayShowsNothingWhereTheMeshOverhangsItsPage() {
		requireHeadlessGl("[page-overhang]")
		val source = probeModel(overhangUvs)
		val device = GlRenderDevice()
		val renderer =
			PuppetRenderer(
				source,
				PuppetTextures(listOf(solidImage(red = 0xFF, green = 0x00, size = 256)), mapOf(probeId.raw to 0), premultipliedAlpha = false),
				device,
			)
		renderer.initGl()
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		fun frame(): ByteBuffer {
			renderer.setPose(emptyMap())
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
			renderer.render(target, viewportSize, viewportSize)

			return readPixels(viewportSize, viewportSize)
		}

		renderer.setShownDrawables(emptySet())
		val background = frame()
		renderer.setShownDrawables(setOf(probeId))
		val statsPage = artColorStats(frame(), background, viewportSize, viewportSize)

		val quadPixels = 120 * 120
		val expectedArtPixels = quadPixels * overhangArtAreaFraction
		println("[page-overhang] page mass ${statsPage.mass} px (quad $quadPixels, art ~$expectedArtPixels) r=${statsPage.meanRed} g=${statsPage.meanGreen}")

		assertTrue(statsPage.mass > expectedArtPixels * 0.7f, "the page did not render at all (mass ${statsPage.mass})")
		assertTrue(
			statsPage.mass < expectedArtPixels * 1.4f,
			"the mesh's overhang sampled the page's border instead of nothing: ${statsPage.mass} px lit, " +
				"~$expectedArtPixels expected (a whole-quad $quadPixels means edge clamping)",
		)
		assertTrue(statsPage.meanRed > 200f && statsPage.meanGreen < 60f, "what did render is not the page (r=${statsPage.meanRed} g=${statsPage.meanGreen})")
	}

	/**
	 * Artwork display engages only after every layer in the plan has been delivered, avoiding a mixed
	 * atlas-and-artwork frame.
	 */
	@Test
	fun artworkDisplayWaitsForEveryMappedLayer() {
		requireHeadlessGl("[layer-allornothing]")
		val source = probeModel()
		val device = GlRenderDevice()
		val renderer =
			PuppetRenderer(
				source,
				PuppetTextures(listOf(solidImage(red = 0xFF, green = 0x00)), mapOf(probeId.raw to 0), premultipliedAlpha = false),
				device,
			)
		renderer.initGl()
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		fun frame(): ByteBuffer {
			renderer.setPose(emptyMap())
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
			renderer.render(target, viewportSize, viewportSize)

			return readPixels(viewportSize, viewportSize)
		}

		renderer.setShownDrawables(emptySet())
		val background = frame()
		renderer.setShownDrawables(setOf(probeId))

		// The probe draws from "green", but the plan also maps a second layer some other drawable needs.
		renderer.setSourceLayerPlan(
			LayerDrawPlan(
				drawsByDrawableId = mapOf(probeId.raw to DrawableLayerDraw("green", floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f))),
				layerByteCostByKey = mapOf("green" to 256L, "absent" to 256L),
			),
		)
		renderer.deliverSourceLayerRasters(artworkBatch())
		val statsPartial = artColorStats(frame(), background, viewportSize, viewportSize)
		val (readyPartial, _, _) = renderer.sourceLayerDisplayState()

		// The straggler lands: now the whole plan is covered and the mode engages.
		renderer.deliverSourceLayerRasters(
			LayerRasterBatch(rastersByLayerKey = mapOf("absent" to solidImage(red = 0x00, green = 0xFF))),
		)
		val statsComplete = artColorStats(frame(), background, viewportSize, viewportSize)
		val (readyComplete, _, _) = renderer.sourceLayerDisplayState()

		println(
			"[layer-allornothing] partial ready=$readyPartial r=${statsPartial.meanRed} g=${statsPartial.meanGreen} | " +
				"complete ready=$readyComplete r=${statsComplete.meanRed} g=${statsComplete.meanGreen}",
		)

		assertTrue(!readyPartial, "the mode must not engage while a mapped layer is still missing")
		assertTrue(
			statsPartial.meanRed > 200f && statsPartial.meanGreen < 60f,
			"an incompletely covered plan must leave the puppet wholly on its atlas, not partly on artwork " +
				"(r=${statsPartial.meanRed} g=${statsPartial.meanGreen})",
		)
		assertTrue(readyComplete, "the mode engages once every mapped layer has landed")
		assertTrue(
			statsComplete.meanGreen > 200f && statsComplete.meanRed < 60f,
			"and then the puppet displays from its artwork (r=${statsComplete.meanRed} g=${statsComplete.meanGreen})",
		)
	}

	/**
	 * A skin-colored disc drawn over its own color shows no dark rim fringe in artwork display.
	 *
	 * Cubism writes transparent texels as black, so straight-alpha filtering would darken soft rims.
	 */
	@Test
	fun artworkRimShowsNoFringeOverItsOwnColor() {
		requireHeadlessGl("[layer-rim]")
		val deviation = rimDeviationOverOwnColor(fromArtwork = true)
		println("[layer-rim] largest deviation from the backdrop: $deviation")
		assertTrue(deviation <= RIM_TOLERANCE, "the artwork's rim darkens where it meets transparent texels (deviation $deviation)")
	}

	/**
	 * A skin-colored disc drawn over its own color shows no dark rim fringe on an atlas page.
	 */
	@Test
	fun atlasPageRimShowsNoFringeOverItsOwnColor() {
		requireHeadlessGl("[page-rim]")
		val deviation = rimDeviationOverOwnColor(fromArtwork = false)
		println("[page-rim] largest deviation from the backdrop: $deviation")
		assertTrue(deviation <= RIM_TOLERANCE, "the page's rim darkens where it meets transparent texels (deviation $deviation)")
	}

	/**
	 * Renders [skinDiscImage] over a matching backdrop and returns the largest per-channel difference.
	 *
	 * @param Boolean fromArtwork True to display the disc as source artwork, false as the drawable's atlas page.
	 * @return Int The largest per-channel difference from the backdrop, 0..255.
	 */
	private fun rimDeviationOverOwnColor(fromArtwork: Boolean): Int {
		val disc = skinDiscImage()
		val source = probeModel(overhangUvs)
		val device = GlRenderDevice()
		val page = if (fromArtwork) solidImage(red = 0xFF, green = 0x00) else disc
		val renderer = PuppetRenderer(source, PuppetTextures(listOf(page), mapOf(probeId.raw to 0), premultipliedAlpha = false), device)
		renderer.initGl()
		val skinRed = SKIN_RED / 255f
		val skinGreen = SKIN_GREEN / 255f
		val skinBlue = SKIN_BLUE / 255f
		// Lines in the backdrop's own color, so the backdrop is one flat skin tone the art should vanish into.
		renderer.setGrid(GridColors(skinRed, skinGreen, skinBlue, skinRed, skinGreen, skinBlue, skinRed, skinGreen, skinBlue), 100f, 1)
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		fun frame(): ByteBuffer {
			renderer.setPose(emptyMap())
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
			renderer.render(target, viewportSize, viewportSize)

			return readPixels(viewportSize, viewportSize)
		}

		renderer.setShownDrawables(emptySet())
		val background = frame()
		renderer.setShownDrawables(setOf(probeId))

		if (fromArtwork) {
			renderer.setSourceLayerPlan(
				LayerDrawPlan(
					drawsByDrawableId = mapOf(probeId.raw to DrawableLayerDraw("skin", floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f))),
					layerByteCostByKey = mapOf("skin" to disc.rgba.size.toLong()),
				),
			)
			renderer.deliverSourceLayerRasters(LayerRasterBatch(rastersByLayerKey = mapOf("skin" to disc)))
			val (ready, _, _) = renderer.sourceLayerDisplayState()
			assertTrue(ready, "the artwork display did not engage, so the probe would measure the atlas")
		}

		val drawn = frame()
		var largest = 0

		for (index in 0 until viewportSize * viewportSize * 4) {
			if (index % 4 == 3) {
				continue
			}

			largest = maxOf(largest, abs((drawn.get(index).toInt() and 0xFF) - (background.get(index).toInt() and 0xFF)))
		}

		return largest
	}

	/**
	 * A skin-colored disc with a one-texel soft rim and black transparent texels, matching Cubism layers.
	 *
	 * Positioned right of center so the rim meets transparent texels on three sides and the image border
	 * on the fourth.
	 *
	 * @param Int size The image's width and height in texels.
	 * @return DecodedImage The disc.
	 */
	private fun skinDiscImage(size: Int = 16): DecodedImage {
		val rgba = ByteArray(size * size * 4)
		val centerX = size * 0.7f
		val centerY = size * 0.5f
		val radius = size * 0.4f

		for (row in 0 until size) {
			for (column in 0 until size) {
				val coverage = (radius - hypot(column + 0.5f - centerX, row + 0.5f - centerY) + 0.5f).coerceIn(0f, 1f)
				val alpha = (coverage * 255f).roundToInt()

				if (alpha == 0) {
					continue
				}

				val pixel = (row * size + column) * 4
				rgba[pixel] = SKIN_RED.toByte()
				rgba[pixel + 1] = SKIN_GREEN.toByte()
				rgba[pixel + 2] = SKIN_BLUE.toByte()
				rgba[pixel + 3] = alpha.toByte()
			}
		}

		return DecodedImage(rgba, size, size)
	}

	/** The mean color and pixel centroid of the art (every pixel differing from [background]). */
	private class ArtColorStats(val mass: Int, val meanRed: Float, val meanGreen: Float, val centroidX: Float, val centroidY: Float)

	/**
	 * Isolates the art as every pixel that differs from [background] by more than a flat threshold on
	 * any channel, and returns its mean red / green plus its pixel centroid.
	 *
	 * @param ByteBuffer frame      The rendered frame's RGBA pixels.
	 * @param ByteBuffer background The art-hidden frame's RGBA pixels.
	 * @param Int        width      The frame width in pixels.
	 * @param Int        height     The frame height in pixels.
	 * @return ArtColorStats The art's mass, mean red / green, and centroid.
	 */
	private fun artColorStats(frame: ByteBuffer, background: ByteBuffer, width: Int, height: Int): ArtColorStats {
		val threshold = 20
		var sumRed = 0.0
		var sumGreen = 0.0
		var sumX = 0.0
		var sumY = 0.0
		var count = 0

		for (row in 0 until height) {
			for (col in 0 until width) {
				val pixel = (row * width + col) * 4
				val red = frame.get(pixel).toInt() and 0xFF
				val green = frame.get(pixel + 1).toInt() and 0xFF
				val blue = frame.get(pixel + 2).toInt() and 0xFF
				val deltaRed = abs(red - (background.get(pixel).toInt() and 0xFF))
				val deltaGreen = abs(green - (background.get(pixel + 1).toInt() and 0xFF))
				val deltaBlue = abs(blue - (background.get(pixel + 2).toInt() and 0xFF))

				if (maxOf(deltaRed, deltaGreen, deltaBlue) > threshold) {
					sumRed += red
					sumGreen += green
					sumX += col
					sumY += row
					count++
				}
			}
		}

		if (count == 0) {
			return ArtColorStats(0, 0f, 0f, 0f, 0f)
		}

		return ArtColorStats(count, (sumRed / count).toFloat(), (sumGreen / count).toFloat(), (sumX / count).toFloat(), (sumY / count).toFloat())
	}

	/** Reads the bound framebuffer's RGBA pixels into a fresh buffer (bottom-up rows; consistent across frames). */
	private fun readPixels(width: Int, height: Int): ByteBuffer {
		val buffer = BufferUtils.createByteBuffer(width * height * 4)
		GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer)

		return buffer
	}
}