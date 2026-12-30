package org.umamo.render.gl

import org.umamo.render.device.CompositeUniforms
import org.umamo.render.device.DrawTextures
import org.umamo.render.device.LoadAction
import org.umamo.render.device.PipelineBlend
import org.umamo.render.device.PipelinePurpose
import org.umamo.render.device.RenderPassSpec
import org.umamo.render.device.RenderPipelineSpec
import org.umamo.render.device.RenderTarget
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.device.WorldToNdc
import org.umamo.render.puppet.compositeReference
import org.umamo.render.puppet.packedAlphaModeOf
import org.umamo.render.puppet.packedColorModeOf
import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

// Absorbs float math divergence between the shader and reference after 8-bit Rgba8 quantization.
private const val CHANNEL_TOLERANCE = 3f / 255f

/**
 * Compares the composite shader against [compositeReference] across every color and alpha mode
 * combination.  Skips without a GL context.
 */
class CompositeSweepTest {
	private val size = 8

	private fun quantize(premul: FloatArray): FloatArray =
		FloatArray(4) { channelIndex -> (premul[channelIndex] * 255f).roundToInt() / 255f }

	private fun target(device: GlRenderDevice): RenderTarget =
		device.createRenderTarget(RenderTargetSpec(size, size, TextureFormat.Rgba8, sampled = true))

	private fun fill(device: GlRenderDevice, target: RenderTarget, premul: FloatArray) {
		val frame = device.beginFrame()
		val pass =
			frame.beginRenderPass(
				RenderPassSpec(
					colorTarget = target,
					loadAction = LoadAction.Clear,
					viewportWidth = size,
					viewportHeight = size,
					clearRed = premul[0],
					clearGreen = premul[1],
					clearBlue = premul[2],
					clearAlpha = premul[3],
				),
			)
		pass.end()
		frame.endFrame()
	}

	private fun centerPixel(device: GlRenderDevice, target: RenderTarget): FloatArray {
		val image = device.readPixels(target)
		val pixelOffset = ((size / 2) * size + size / 2) * 4

		return FloatArray(4) { channelIndex -> (image.rgba[pixelOffset + channelIndex].toInt() and 0xFF) / 255f }
	}

	private fun composite(
		device: GlRenderDevice,
		out: RenderTarget,
		layer: RenderTarget,
		dest: RenderTarget,
		uniforms: CompositeUniforms,
	): FloatArray {
		val pipeline = device.createRenderPipeline(RenderPipelineSpec(PipelinePurpose.Composite, PipelineBlend.Opaque))
		val textures = DrawTextures()
		val frame = device.beginFrame()
		val pass = frame.beginRenderPass(RenderPassSpec(out, LoadAction.Clear, size, size))
		pass.setPipeline(pipeline)
		pass.setCamera(WorldToNdc(1f, 1f, 0f, 0f), size, size)
		textures.compositeLayer = layer.sampledTexture
		textures.destinationSnapshot = dest.sampledTexture
		pass.drawComposite(uniforms, textures)
		pass.end()
		frame.endFrame()

		return centerPixel(device, out)
	}

	@Test
	fun compositeShaderMatchesTheReferenceAcrossAllModes() {
		requireHeadlessGl("[composite-sweep]")
		val device = GlRenderDevice()
		val layer = target(device)
		val dest = target(device)
		val out = target(device)
		// Valid premultiplied pixels (rgb <= a), partially transparent on both sides so every
		// alpha mode's factors bite.
		val sourcePremul = quantize(floatArrayOf(0.3f, 0.2f, 0.1f, 0.5f))
		val destinationPremul = quantize(floatArrayOf(0.4f, 0.5f, 0.6f, 0.75f))
		fill(device, layer, sourcePremul)
		fill(device, dest, destinationPremul)
		val uniforms = CompositeUniforms()
		val failures = ArrayList<String>()
		var worstDelta = 0f

		for (blendMode in BlendMode.entries) {
			for (alphaBlendMode in AlphaBlendMode.entries) {
				uniforms.colorMode = packedColorModeOf(blendMode)
				uniforms.alphaMode = packedAlphaModeOf(alphaBlendMode)
				val pixel = composite(device, out, layer, dest, uniforms)
				val expected = compositeReference(sourcePremul, destinationPremul, blendMode, alphaBlendMode)

				for (channelIndex in 0 until 4) {
					val delta = abs(pixel[channelIndex] - expected[channelIndex])

					if (delta > worstDelta) {
						worstDelta = delta
					}

					if (delta > CHANNEL_TOLERANCE) {
						failures.add(
							"$blendMode/$alphaBlendMode ch$channelIndex: shader=${pixel[channelIndex]} reference=${expected[channelIndex]}",
						)
					}
				}
			}
		}

		println("[composite-sweep] ${BlendMode.entries.size * AlphaBlendMode.entries.size} combos, worst channel delta=$worstDelta")
		assertTrue(failures.isEmpty(), "shader vs reference mismatches (${failures.size}):\n" + failures.joinToString("\n"))
	}

	@Test
	fun compositeChannelsApplyToTheLayerBeforeBlending() {
		requireHeadlessGl("[composite-sweep]")
		val device = GlRenderDevice()
		val layer = target(device)
		val dest = target(device)
		val out = target(device)
		val sourcePremul = quantize(floatArrayOf(0.3f, 0.2f, 0.1f, 0.5f))
		val destinationPremul = quantize(floatArrayOf(0.4f, 0.5f, 0.6f, 0.75f))
		fill(device, layer, sourcePremul)
		fill(device, dest, destinationPremul)
		val uniforms = CompositeUniforms()
		uniforms.opacity = 0.5f
		uniforms.multiplyRed = 0f
		uniforms.multiplyGreen = 1f
		uniforms.multiplyBlue = 1f
		uniforms.screenRed = 0.2f
		uniforms.screenGreen = 0f
		uniforms.screenBlue = 0f
		val pixel = composite(device, out, layer, dest, uniforms)
		// Opacity scales premultiplied color; multiply and screen apply to straight color, matching the shader.
		val scaled = FloatArray(4) { channelIndex -> sourcePremul[channelIndex] * 0.5f }
		val alpha = scaled[3]
		val straight = floatArrayOf(scaled[0] / alpha, scaled[1] / alpha, scaled[2] / alpha)
		straight[0] *= 0f
		straight[1] *= 1f
		straight[2] *= 1f
		straight[0] = straight[0] + 0.2f - straight[0] * 0.2f
		val layerAfter = floatArrayOf(straight[0] * alpha, straight[1] * alpha, straight[2] * alpha, alpha)
		val expected = compositeReference(layerAfter, destinationPremul, BlendMode.Normal, AlphaBlendMode.Over)

		for (channelIndex in 0 until 4) {
			assertTrue(
				abs(pixel[channelIndex] - expected[channelIndex]) <= CHANNEL_TOLERANCE,
				"channel $channelIndex: shader=${pixel[channelIndex]} reference=${expected[channelIndex]}",
			)
		}
	}
}