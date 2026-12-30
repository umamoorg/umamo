package org.umamo.render.gl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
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
import org.umamo.runtime.model.RotationPivotForm
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies [PuppetRenderer.updateModel] re-uploads edited base mesh positions for direct and
 * rotation-parented drawables and keeps [PuppetRenderer.pickGeometry] in sync.
 * Skips without a GL context.
 */
class GeometryReuploadTest {
	private val viewportSize = 400
	private val paramA = ParameterId("A")
	private val probeId = DrawableId("MotionProbe")

	// 120x120 quad centered at the origin so a +60 shift stays inside the 400x400 viewport.
	private val quadPositions = floatArrayOf(-60f, -60f, 60f, -60f, -60f, 60f, 60f, 60f)
	private val quadUvs = FloatArray(8)
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val shiftWorld = 60f

	private fun meshAxis() = listOf(KeyformAxis(paramA, floatArrayOf(0f)))

	private fun quadDrawable(parentDeformerId: DeformerId?): Drawable =
		Drawable(
			id = probeId,
			name = "MotionProbe",
			parentDeformerId = parentDeformerId,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(quadPositions.copyOf(), quadUvs, quadIndices),
			// Single zero-delta keyform so the probe is keyed while the base mesh alone drives its shape.
			geometryGrid = KeyformGrid(meshAxis(), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(quadPositions.size))))),
		)

	private fun model(deformers: List<Deformer>, drawable: Drawable): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = deformers,
			drawables = listOf(drawable),
			rootChildren = listOf(OrgChild.Drawable(drawable.id)),
			rootPartId = null,
		)

	/**
	 * Returns [source] with the probe's base positions translated +[shiftWorld] in x.
	 *
	 * @param PuppetModel source The original model.
	 * @return PuppetModel The shifted model.
	 */
	private fun shiftedModel(source: PuppetModel): PuppetModel {
		val drawable = source.drawables.single()
		val shifted =
			FloatArray(quadPositions.size) { coordIndex ->
				drawable.mesh!!.positions[coordIndex] + if (coordIndex % 2 == 0) shiftWorld else 0f
			}

		return source.copy(drawables = listOf(drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(shifted, quadUvs, quadIndices))))
	}

	@Test
	fun directDrawableArtFollowsBaseEdit() {
		runMotionCase(model(emptyList(), quadDrawable(null)), "direct")
	}

	@Test
	fun rotationParentedDrawableArtFollowsBaseEdit() {
		// Identity rotation exercises parentType 1 while keeping the expected delta equal to +shiftWorld.
		val deformerId = DeformerId("R")
		val rotation =
			Deformer.Rotation(
				id = deformerId,
				name = "R",
				parent = null,
				partId = null,
				baseAngle = 0f,
				geometryGrid = KeyformGrid(meshAxis(), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0f, 0f, 0f, 1f)))),
			)
		runMotionCase(model(listOf(rotation), quadDrawable(deformerId)), "rotation")
	}

	/**
	 * Renders [source] and its base-shifted variant, asserting the drawn centroid and pick geometry move
	 * by +[shiftWorld].  Skips without a GL context.
	 *
	 * @param PuppetModel source The model to test.
	 * @param String      label  Label for diagnostic output.
	 */
	private fun runMotionCase(source: PuppetModel, label: String) {
		requireHeadlessGl("[geometry-reupload]")
		val device = GlRenderDevice()
		val renderer = PuppetRenderer(source, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		renderer.initGl()
		// Device-owned target; the raw fbo id is read for this test's own bottom-up glReadPixels.
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		val framebuffer = (target as GlRenderTarget).framebuffer
		// Fixed 1:1 camera centered on the origin so one world unit equals one pixel.
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		// Background only (the drawable hidden), so the art can be isolated by differencing against it.
		renderer.setShownDrawables(emptySet())
		renderer.setPose(emptyMap())
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
		renderer.render(target, viewportSize, viewportSize)
		val background = readPixels(viewportSize, viewportSize)

		// Frame A: the art at its original base positions.
		renderer.setShownDrawables(setOf(probeId))
		renderer.setPose(emptyMap())
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
		renderer.render(target, viewportSize, viewportSize)
		val frameA = readPixels(viewportSize, viewportSize)
		val (centroidAx, centroidAy, massA) = maskCentroid(frameA, background, viewportSize, viewportSize)
		val pickAx = pickCentroidX(renderer)

		// Edit: shift the base +shiftWorld in x and push the new model (the render loop's updateModel path).
		renderer.updateModel(shiftedModel(source))
		renderer.setPose(emptyMap())
		GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
		renderer.render(target, viewportSize, viewportSize)
		val frameB = readPixels(viewportSize, viewportSize)
		val (centroidBx, centroidBy, massB) = maskCentroid(frameB, background, viewportSize, viewportSize)
		val pickBx = pickCentroidX(renderer)

		println(
			"[geometry-reupload] $label: massA=$massA massB=$massB dx=${centroidBx - centroidAx} " +
				"(expected $shiftWorld) dy=${centroidBy - centroidAy} pickDx=${pickBx - pickAx}",
		)
		assertTrue(massA > 1000, "$label: frame A drew too little art (mass $massA) - the probe did not render")
		assertTrue(massB > 1000, "$label: frame B drew too little art (mass $massB)")
		// Tolerance covers anti-aliased edge pixels near the threshold.
		assertEquals(shiftWorld, centroidBx - centroidAx, 4f, "$label: art did not move by the edited base delta")
		assertTrue(abs(centroidBy - centroidAy) < 4f, "$label: art drifted in y (${centroidBy - centroidAy})")
		// World x is unchanged by the global Y-flip.
		assertEquals(shiftWorld, pickBx - pickAx, 0.5f, "$label: pick geometry did not follow the base edit")
	}

	/**
	 * Mean world-space x of the probe's current pick geometry.
	 *
	 * @param PuppetRenderer renderer The renderer to query.
	 * @return Float Mean world x, or NaN when no geometry is available.
	 */
	private fun pickCentroidX(renderer: PuppetRenderer): Float {
		val positions = renderer.pickGeometry()?.worldPositions?.getValue(probeId) ?: return Float.NaN
		var sum = 0f
		var vertexCount = 0
		var coordIndex = 0

		while (coordIndex + 1 < positions.size) {
			sum += positions[coordIndex]
			vertexCount++
			coordIndex += 2
		}

		return sum / vertexCount
	}

	/**
	 * Pixel centroid (col, row) and pixel count of pixels differing from [background] above threshold.
	 *
	 * @param ByteBuffer frame      Rendered RGBA frame.
	 * @param ByteBuffer background Background-only RGBA frame.
	 * @param Int        width      Frame width in pixels.
	 * @param Int        height     Frame height in pixels.
	 * @return Triple<Float, Float, Int> Centroid x, centroid y, and covered pixel count.
	 */
	private fun maskCentroid(frame: ByteBuffer, background: ByteBuffer, width: Int, height: Int): Triple<Float, Float, Int> {
		val threshold = 20
		var sumX = 0.0
		var sumY = 0.0
		var count = 0

		for (row in 0 until height) {
			for (col in 0 until width) {
				val pixel = (row * width + col) * 4
				val deltaRed = abs((frame.get(pixel).toInt() and 0xFF) - (background.get(pixel).toInt() and 0xFF))
				val deltaGreen = abs((frame.get(pixel + 1).toInt() and 0xFF) - (background.get(pixel + 1).toInt() and 0xFF))
				val deltaBlue = abs((frame.get(pixel + 2).toInt() and 0xFF) - (background.get(pixel + 2).toInt() and 0xFF))

				if (maxOf(deltaRed, deltaGreen, deltaBlue) > threshold) {
					sumX += col
					sumY += row
					count++
				}
			}
		}

		if (count == 0) {
			return Triple(0f, 0f, 0)
		}

		return Triple((sumX / count).toFloat(), (sumY / count).toFloat(), count)
	}

	/**
	 * Reads the bound framebuffer's RGBA pixels (bottom-up rows).
	 *
	 * @param Int width  Framebuffer width in pixels.
	 * @param Int height Framebuffer height in pixels.
	 * @return ByteBuffer Read pixel buffer.
	 */
	private fun readPixels(width: Int, height: Int): ByteBuffer {
		val buffer = BufferUtils.createByteBuffer(width * height * 4)
		GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer)

		return buffer
	}
}