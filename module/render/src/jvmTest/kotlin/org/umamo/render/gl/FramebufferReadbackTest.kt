package org.umamo.render.gl

import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies [GlRenderDevice.readPixels] returns rows top-first and preserves that orientation
 * through a [PngCodec] round trip.
 */
class FramebufferReadbackTest {
	private val size = 16

	/**
	 * Reads an RGB pixel from a top-first [RasterImage] (row 0 is the top row).
	 *
	 * @param RasterImage image  The image to sample.
	 * @param Int         column Column in pixels.
	 * @param Int         row    Row from the top in pixels.
	 * @return Triple<Int, Int, Int> Red, green, and blue in 0..255.
	 */
	private fun pixelAt(image: RasterImage, column: Int, row: Int): Triple<Int, Int, Int> {
		val at = (row * image.width + column) * 4

		return Triple(
			image.rgba[at].toInt() and 0xFF,
			image.rgba[at + 1].toInt() and 0xFF,
			image.rgba[at + 2].toInt() and 0xFF,
		)
	}

	@Test
	fun readPixelsReturnsTopRowFirstAndSurvivesThePngRoundTrip() {
		requireHeadlessGl("[framebuffer-readback]")
		val device = GlRenderDevice()
		val target = device.createRenderTarget(RenderTargetSpec(size, size, TextureFormat.Rgba8, sampled = true))
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, (target as GlRenderTarget).framebuffer)
		GL11.glViewport(0, 0, size, size)

		// Scissor uses GL's bottom-left coordinates, so y = 0 is the bottom half.
		GL11.glEnable(GL11.GL_SCISSOR_TEST)
		GL11.glScissor(0, 0, size, size / 2)
		GL11.glClearColor(0f, 1f, 0f, 1f)
		GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
		GL11.glScissor(0, size / 2, size, size / 2)
		GL11.glClearColor(1f, 0f, 0f, 1f)
		GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
		GL11.glDisable(GL11.GL_SCISSOR_TEST)

		val image = device.readPixels(target)
		assertEquals(size, image.width)
		assertEquals(size, image.height)
		// GL's top half is red; a top-first read-back starts with red.
		assertEquals(Triple(255, 0, 0), pixelAt(image, 0, 0), "row 0 is the framebuffer's TOP row (red)")
		assertEquals(Triple(0, 255, 0), pixelAt(image, 0, size - 1), "the last row is the BOTTOM row (green)")

		// Re-decode through PngCodec to verify encoding keeps the same orientation.
		val decoded = PngCodec.read(PngCodec.write(image))
		assertEquals(size, decoded.width)
		assertEquals(size, decoded.height)
		assertEquals(Triple(255, 0, 0), pixelAt(decoded, 0, 0), "the encoded PNG still leads with the top row")
		assertEquals(Triple(0, 255, 0), pixelAt(decoded, 0, size - 1))
	}
}