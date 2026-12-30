package org.umamo.render.gl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import org.umamo.render.ContentBounds
import org.umamo.render.DecodedImage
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
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Tests [PuppetRenderer.renderAtlasPage] for upright UV orientation using a four-quadrant color page,
 * and verifies that a null page renders only the neutral grid.  Self-skips without a GL context.
 */
class AtlasPageRenderTest {
	private val viewportSize = 64
	private val paramA = ParameterId("A")

	// A minimal keyed quad so the renderer's CPU content-bounds eval (used only for the camera fit) is
	// finite; renderAtlasPage itself ignores the model entirely.
	private fun model(): PuppetModel {
		val positions = floatArrayOf(0f, 0f, 64f, 0f, 0f, 64f, 64f, 64f)
		val drawable =
			Drawable(
				id = DrawableId("probe"),
				name = "probe",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), intArrayOf(0, 1, 2, 1, 3, 2)),
				geometryGrid = KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size))))),
			)

		return PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(drawable),
			rootChildren = listOf(OrgChild.Drawable(drawable.id)),
			rootPartId = null,
			canvasWidth = 0f,
			canvasHeight = 0f,
			worldOriginX = 0f,
			worldOriginZ = 0f,
		)
	}

	/**
	 * Builds a top-row-first RGBA page with four colored quadrants: top-left red, top-right green,
	 * bottom-left blue, and bottom-right white.
	 *
	 * @param Int size The width and height in pixels.
	 * @return DecodedImage The generated page.
	 */
	private fun quadrantPage(size: Int): DecodedImage {
		val rgba = ByteArray(size * size * 4)

		for (rowIndex in 0 until size) {
			for (columnIndex in 0 until size) {
				val top = rowIndex < size / 2 // row 0 is the atlas TOP row (top-row-first)
				val left = columnIndex < size / 2
				val red: Int
				val green: Int
				val blue: Int

				when {
					top && left -> {
						red = 255
						green = 0
						blue = 0
					}

					top && !left -> {
						red = 0
						green = 255
						blue = 0
					}

					!top && left -> {
						red = 0
						green = 0
						blue = 255
					}

					else -> {
						red = 255
						green = 255
						blue = 255
					}
				}

				val pixel = (rowIndex * size + columnIndex) * 4
				rgba[pixel] = red.toByte()
				rgba[pixel + 1] = green.toByte()
				rgba[pixel + 2] = blue.toByte()
				rgba[pixel + 3] = 255.toByte()
			}
		}

		return DecodedImage(rgba, size, size)
	}

	@Test
	fun atlasPageRendersUprightWithCorrectUvOrientation() {
		requireHeadlessGl("[atlas-page]")
		val page = quadrantPage(viewportSize)
		val device = GlRenderDevice()
		val renderer = PuppetRenderer(model(), PuppetTextures(listOf(page), emptyMap(), premultipliedAlpha = false), device)
		renderer.initGl()
		// Device-owned target; the raw fbo id is read for this test's own bottom-up glReadPixels.
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		// Fit the page rectangle 1:1 so the whole page fills the frame.
		renderer.setCamera(ViewportCamera.fit(ContentBounds(0f, 0f, viewportSize.toFloat(), viewportSize.toFloat()), viewportSize, viewportSize))
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
		renderer.renderAtlasPage(target, 0, viewportSize, viewportSize)
		val frame = readPixels(viewportSize, viewportSize) // bottom-up rows: displayed TOP = high row index

		val near = viewportSize / 8
		val far = viewportSize - near - 1
		// The V-flip acceptance check: atlas top-left (red) must land at the displayed top-left.
		assertChannel(frame, near, far, "red", "displayed top-left is the atlas top-left (red)")
		// U orientation: atlas top-right (green) at the displayed top-right.
		assertChannel(frame, far, far, "green", "displayed top-right is the atlas top-right (green)")
		// atlas bottom-left (blue) at the displayed bottom-left.
		assertChannel(frame, near, near, "blue", "displayed bottom-left is the atlas bottom-left (blue)")
	}

	@Test
	fun nullPageRendersGridOnly() {
		requireHeadlessGl("[atlas-page]")
		val device = GlRenderDevice()
		val renderer = PuppetRenderer(model(), PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		renderer.initGl()
		// Device-owned target; the raw fbo id is read for this test's own bottom-up glReadPixels.
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		renderer.setCamera(ViewportCamera.fit(ContentBounds(0f, 0f, viewportSize.toFloat(), viewportSize.toFloat()), viewportSize, viewportSize))
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
		renderer.renderAtlasPage(target, null, viewportSize, viewportSize)
		val frame = readPixels(viewportSize, viewportSize)

		// Neutral grid pixels should have low RGB spread (no saturated art color).
		val pixel = (viewportSize / 2 * viewportSize + viewportSize / 2) * 4
		val red = frame.get(pixel).toInt() and 0xFF
		val green = frame.get(pixel + 1).toInt() and 0xFF
		val blue = frame.get(pixel + 2).toInt() and 0xFF
		val spread = maxOf(red, green, blue) - minOf(red, green, blue)
		println("[atlas-page] null-page center rgb=($red,$green,$blue) spread=$spread")
		assertTrue(spread < 40, "null page paints the neutral grid, not colored art (rgb spread $spread)")
	}

	/** Asserts the given channel dominates the pixel at (col, row), i.e. the expected quadrant color lands there. */
	private fun assertChannel(frame: ByteBuffer, column: Int, row: Int, channel: String, message: String) {
		val pixel = (row * viewportSize + column) * 4
		val red = frame.get(pixel).toInt() and 0xFF
		val green = frame.get(pixel + 1).toInt() and 0xFF
		val blue = frame.get(pixel + 2).toInt() and 0xFF
		val dominant =
			when (channel) {
				"red" -> red > green + 60 && red > blue + 60
				"green" -> green > red + 60 && green > blue + 60
				"blue" -> blue > red + 60 && blue > green + 60
				else -> false
			}
		assertTrue(dominant, "$message - got rgb=($red,$green,$blue)")
	}

	/** Reads the bound framebuffer's RGBA pixels into a fresh buffer (bottom-up rows). */
	private fun readPixels(width: Int, height: Int): ByteBuffer {
		val buffer = BufferUtils.createByteBuffer(width * height * 4)
		GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer)

		return buffer
	}
}