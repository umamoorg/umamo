package org.umamo.render.puppet

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * Reference layer-composite math shared by the composite fragment shader (glsl/CompositeShaders.kt)
 * and the analytic GL tests.  Derived from public standards: W3C Compositing and Blending Level 1
 * for separable and non-separable (Hue/Color) blends, Porter-Duff for Over/Atop and DST-out (the
 * source erases the destination and contributes no color), X Render for conjoint/disjoint over, and
 * KHR_blend_equation_advanced overlap weights (p0).  Checked against the official Cubism Editor on
 * Model A's authored modes (Normal/Multiply composites; Color/AdditiveGlow/HardLight/Multiply
 * drawables; Over/Atop/Out/Disjoint alphas, confirming Out is DST-out).  Combinations not yet
 * exercised by real corpus art (remaining _TSL variants and Conjoint) are unconfirmed.
 *
 * Operates on premultiplied RGBA.  Legacy Normal under Over, and the pre-5.3 AdditivePremultiplied
 * / MultiplyPremultiplied modes under any alpha mode, take the fixed-function path matching
 * GlFrameEncoder.applyBlend; all other combinations use the unpremultiply -> blend -> Porter-Duff
 * path.
 */

/**
 * Returns the composite shader's colorMode uniform for a blend mode, matching the MOC3 packed
 * encoding's color half (must agree with BlendModeMapping.colorBlendOfPacked).
 *
 * @param BlendMode blendMode The color blend mode.
 * @return Int The shader's colorMode uniform value (0-17).
 */
public fun packedColorModeOf(blendMode: BlendMode): Int =
	when (blendMode) {
		BlendMode.Normal -> 0
		BlendMode.AdditivePremultiplied -> 1
		BlendMode.MultiplyPremultiplied -> 2
		BlendMode.Additive -> 3
		BlendMode.AdditiveGlow -> 4
		BlendMode.Darken -> 5
		BlendMode.Multiply -> 6
		BlendMode.ColorBurn -> 7
		BlendMode.LinearBurn -> 8
		BlendMode.Lighten -> 9
		BlendMode.Screen -> 10
		BlendMode.ColorDodge -> 11
		BlendMode.Overlay -> 12
		BlendMode.SoftLight -> 13
		BlendMode.HardLight -> 14
		BlendMode.LinearLight -> 15
		BlendMode.Hue -> 16
		BlendMode.Color -> 17
	}

/**
 * Returns the composite shader's alphaMode uniform for an alpha blend mode, matching the MOC3 packed
 * encoding's alpha half (must agree with BlendModeMapping.alphaBlendOfPacked).
 *
 * @param AlphaBlendMode alphaBlendMode The alpha blend mode.
 * @return Int The shader's alphaMode uniform value (0-4).
 */
public fun packedAlphaModeOf(alphaBlendMode: AlphaBlendMode): Int =
	when (alphaBlendMode) {
		AlphaBlendMode.Over -> 0
		AlphaBlendMode.Atop -> 1
		AlphaBlendMode.Out -> 2
		AlphaBlendMode.Conjoint -> 3
		AlphaBlendMode.Disjoint -> 4
	}

/**
 * Composites one premultiplied source pixel over one premultiplied destination pixel.
 *
 * @param FloatArray     srcPremul      The layer pixel, premultiplied RGBA (after opacity, colors,
 *                                      and mask have been applied to it).
 * @param FloatArray     dstPremul      The destination pixel, premultiplied RGBA.
 * @param BlendMode      blendMode      The color blend mode.
 * @param AlphaBlendMode alphaBlendMode The alpha blend mode.
 * @return FloatArray The composited pixel, premultiplied RGBA, channels clamped to [0,1].
 */
public fun compositeReference(
	srcPremul: FloatArray,
	dstPremul: FloatArray,
	blendMode: BlendMode,
	alphaBlendMode: AlphaBlendMode,
): FloatArray {
	val sourceAlpha = srcPremul[3]
	val destinationAlpha = dstPremul[3]

	// Fixed-function premultiplied path for legacy Normal under Over, and pre-5.3 Add/Multiply under
	// any alpha mode (they ignore the alpha blend setting).
	if ((alphaBlendMode == AlphaBlendMode.Over && blendMode.isLegacy) || blendMode.ignoresAlphaBlend) {
		val out =
			when (blendMode) {
				// (ONE, ONE_MINUS_SRC_ALPHA) on both color and alpha - premultiplied source-over.
				BlendMode.Normal -> {
					floatArrayOf(
						srcPremul[0] + dstPremul[0] * (1f - sourceAlpha),
						srcPremul[1] + dstPremul[1] * (1f - sourceAlpha),
						srcPremul[2] + dstPremul[2] * (1f - sourceAlpha),
						sourceAlpha + destinationAlpha * (1f - sourceAlpha),
					)
				}

				// (ONE, ONE) color, (ZERO, ONE) alpha.
				BlendMode.AdditivePremultiplied -> {
					floatArrayOf(
						srcPremul[0] + dstPremul[0],
						srcPremul[1] + dstPremul[1],
						srcPremul[2] + dstPremul[2],
						destinationAlpha,
					)
				}

				// (DST_COLOR, ONE_MINUS_SRC_ALPHA) color, (ZERO, ONE) alpha.
				else -> {
					floatArrayOf(
						srcPremul[0] * dstPremul[0] + dstPremul[0] * (1f - sourceAlpha),
						srcPremul[1] * dstPremul[1] + dstPremul[1] * (1f - sourceAlpha),
						srcPremul[2] * dstPremul[2] + dstPremul[2] * (1f - sourceAlpha),
						destinationAlpha,
					)
				}
			}

		return FloatArray(4) { channelIndex -> out[channelIndex].coerceIn(0f, 1f) }
	}

	// Generic path: unpremultiply, blend, weight by the KHR overlap fraction w = p0/as (uncorrelated
	// reduces to backdrop alpha), then apply the Porter-Duff factors.
	val sourceColor = unpremultiply(srcPremul)
	val destinationColor = unpremultiply(dstPremul)
	val blended = blendColor(blendMode, destinationColor, sourceColor)
	val overlap =
		when (alphaBlendMode) {
			AlphaBlendMode.Conjoint -> min(sourceAlpha, destinationAlpha)
			AlphaBlendMode.Disjoint -> max(sourceAlpha + destinationAlpha - 1f, 0f)
			else -> sourceAlpha * destinationAlpha
		}
	val blendWeight = if (sourceAlpha > 0f) overlap / sourceAlpha else 0f
	val mixed =
		FloatArray(3) { channelIndex ->
			(1f - blendWeight) * sourceColor[channelIndex] + blendWeight * blended[channelIndex]
		}
	val sourceFactor: Float
	val destinationFactor: Float

	when (alphaBlendMode) {
		AlphaBlendMode.Over -> {
			sourceFactor = 1f
			destinationFactor = 1f - sourceAlpha
		}

		AlphaBlendMode.Atop -> {
			sourceFactor = destinationAlpha
			destinationFactor = 1f - sourceAlpha
		}

		// DST-out: the source erases the destination where it covers (ao = ab*(1-as)); Fa = 0 so
		// the source contributes no color of its own.
		AlphaBlendMode.Out -> {
			sourceFactor = 0f
			destinationFactor = 1f - sourceAlpha
		}

		// X Render conjoint over: maximal overlap - the destination shows only where it exceeds
		// the source (ao = max(as, ab)).
		AlphaBlendMode.Conjoint -> {
			sourceFactor = 1f
			destinationFactor = if (destinationAlpha <= 0f || sourceAlpha >= destinationAlpha) 0f else 1f - sourceAlpha / destinationAlpha
		}

		// X Render disjoint over: minimal overlap - the coverages pack side by side
		// (ao = min(1, as + ab)).
		AlphaBlendMode.Disjoint -> {
			sourceFactor = 1f
			destinationFactor = if (destinationAlpha <= 0f) 0f else min(1f, (1f - sourceAlpha) / destinationAlpha)
		}
	}

	val outAlpha = sourceAlpha * sourceFactor + destinationAlpha * destinationFactor

	return floatArrayOf(
		(sourceAlpha * sourceFactor * mixed[0] + destinationAlpha * destinationFactor * destinationColor[0]).coerceIn(0f, 1f),
		(sourceAlpha * sourceFactor * mixed[1] + destinationAlpha * destinationFactor * destinationColor[1]).coerceIn(0f, 1f),
		(sourceAlpha * sourceFactor * mixed[2] + destinationAlpha * destinationFactor * destinationColor[2]).coerceIn(0f, 1f),
		outAlpha.coerceIn(0f, 1f),
	)
}

/**
 * The straight-alpha color of a premultiplied pixel, clamped to [0,1] (0 where the alpha is 0).
 *
 * @param FloatArray premul The premultiplied pixel, as r, g, b, a.
 * @return FloatArray The straight r, g, b.
 */
private fun unpremultiply(premul: FloatArray): FloatArray {
	val alpha = premul[3]

	if (alpha <= 0f) {
		return floatArrayOf(0f, 0f, 0f)
	}

	return floatArrayOf(
		(premul[0] / alpha).coerceIn(0f, 1f),
		(premul[1] / alpha).coerceIn(0f, 1f),
		(premul[2] / alpha).coerceIn(0f, 1f),
	)
}

/**
 * The color blend function B(Cb, Cs) for [blendMode], on straight-alpha colors.
 *
 * @param BlendMode  blendMode The color mode.
 * @param FloatArray backdrop  Cb, straight RGB.
 * @param FloatArray source    Cs, straight RGB.
 * @return FloatArray The blended color, straight RGB.
 */
public fun blendColor(blendMode: BlendMode, backdrop: FloatArray, source: FloatArray): FloatArray =
	when (blendMode) {
		BlendMode.Normal -> {
			source.copyOf()
		}

		// Linear dodge (add) in the generic path.  Add (Glow) matches the editor on Model A; the
		// modern (_TSL) Add variant shares this formula but is unconfirmed.
		BlendMode.AdditivePremultiplied, BlendMode.Additive, BlendMode.AdditiveGlow -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> min(1f, backdropChannel + sourceChannel) }
		}

		BlendMode.MultiplyPremultiplied, BlendMode.Multiply -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> backdropChannel * sourceChannel }
		}

		BlendMode.Darken -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> min(backdropChannel, sourceChannel) }
		}

		BlendMode.Lighten -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> max(backdropChannel, sourceChannel) }
		}

		BlendMode.Screen -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel ->
				backdropChannel + sourceChannel - backdropChannel * sourceChannel
			}
		}

		BlendMode.ColorBurn -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel ->
				when {
					backdropChannel >= 1f -> 1f
					sourceChannel <= 0f -> 0f
					else -> 1f - min(1f, (1f - backdropChannel) / sourceChannel)
				}
			}
		}

		BlendMode.LinearBurn -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> max(0f, backdropChannel + sourceChannel - 1f) }
		}

		BlendMode.ColorDodge -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel ->
				when {
					backdropChannel <= 0f -> 0f
					sourceChannel >= 1f -> 1f
					else -> min(1f, backdropChannel / (1f - sourceChannel))
				}
			}
		}

		BlendMode.Overlay -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> hardLight(sourceChannel, backdropChannel) }
		}

		BlendMode.HardLight -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel -> hardLight(backdropChannel, sourceChannel) }
		}

		BlendMode.SoftLight -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel ->
				if (sourceChannel <= 0.5f) {
					backdropChannel - (1f - 2f * sourceChannel) * backdropChannel * (1f - backdropChannel)
				} else {
					backdropChannel + (2f * sourceChannel - 1f) * (softLightD(backdropChannel) - backdropChannel)
				}
			}
		}

		BlendMode.LinearLight -> {
			perChannel(backdrop, source) { backdropChannel, sourceChannel ->
				(backdropChannel + 2f * sourceChannel - 1f).coerceIn(0f, 1f)
			}
		}

		BlendMode.Hue -> {
			setLuminosity(setSaturation(source, saturation(backdrop)), luminosity(backdrop))
		}

		BlendMode.Color -> {
			setLuminosity(source, luminosity(backdrop))
		}
	}

/**
 * Applies a separable blend to each of the three color channels.
 *
 * @param FloatArray backdrop  The backdrop color, as r, g, b.
 * @param FloatArray source    The source color, as r, g, b.
 * @param Function   operation The blend for one channel, given the backdrop then the source.
 * @return FloatArray The blended color.
 */
private inline fun perChannel(backdrop: FloatArray, source: FloatArray, operation: (Float, Float) -> Float): FloatArray =
	FloatArray(3) { channelIndex -> operation(backdrop[channelIndex], source[channelIndex]) }

/**
 * W3C hard-light: multiply below the midpoint of [selector], screen above it.
 *
 * @param Float base     The channel the blend is applied to.
 * @param Float selector The channel that picks multiply or screen.
 * @return Float The blended channel.
 */
private fun hardLight(base: Float, selector: Float): Float =
	if (selector <= 0.5f) {
		2f * selector * base
	} else {
		val screened = base + (2f * selector - 1f) - base * (2f * selector - 1f)
		screened
	}

/**
 * W3C soft-light's D(x) helper.
 *
 * @param Float value The backdrop channel.
 * @return Float The value of D at that channel.
 */
private fun softLightD(value: Float): Float =
	if (value <= 0.25f) {
		((16f * value - 12f) * value + 4f) * value
	} else {
		sqrt(value)
	}

/**
 * W3C Lum(C).
 *
 * @param FloatArray color The color, as r, g, b.
 * @return Float The luminosity.
 */
private fun luminosity(color: FloatArray): Float = 0.3f * color[0] + 0.59f * color[1] + 0.11f * color[2]

/**
 * W3C Sat(C).
 *
 * @param FloatArray color The color, as r, g, b.
 * @return Float The saturation.
 */
private fun saturation(color: FloatArray): Float =
	max(color[0], max(color[1], color[2])) - min(color[0], min(color[1], color[2]))

/**
 * W3C ClipColor(C): pulls out-of-range channels back toward the luminosity.
 *
 * @param FloatArray color The color, as r, g, b, possibly out of range.
 * @return FloatArray The color with every channel in range.
 */
private fun clipColor(color: FloatArray): FloatArray {
	val lum = luminosity(color)
	val minChannel = min(color[0], min(color[1], color[2]))
	val maxChannel = max(color[0], max(color[1], color[2]))
	var result = color

	if (minChannel < 0f) {
		val below = result
		result = FloatArray(3) { channelIndex -> lum + (below[channelIndex] - lum) * lum / (lum - minChannel) }
	}

	if (maxChannel > 1f) {
		val above = result
		result = FloatArray(3) { channelIndex -> lum + (above[channelIndex] - lum) * (1f - lum) / (maxChannel - lum) }
	}

	return result
}

/**
 * W3C SetLum(C, l).
 *
 * @param FloatArray color The color, as r, g, b.
 * @param Float      lum   The luminosity to give it.
 * @return FloatArray The color at that luminosity, clipped into range.
 */
private fun setLuminosity(color: FloatArray, lum: Float): FloatArray {
	val delta = lum - luminosity(color)

	return clipColor(floatArrayOf(color[0] + delta, color[1] + delta, color[2] + delta))
}

/**
 * W3C SetSat(C, s): rescales the mid channel between min and max, on sorted channels.
 *
 * @param FloatArray color The color, as r, g, b.
 * @param Float      sat   The saturation to give it.
 * @return FloatArray The color at that saturation.
 */
private fun setSaturation(color: FloatArray, sat: Float): FloatArray {
	val result = FloatArray(3)
	val indices = intArrayOf(0, 1, 2).sortedBy { color[it] }
	val minIndex = indices[0]
	val midIndex = indices[1]
	val maxIndex = indices[2]

	if (color[maxIndex] > color[minIndex]) {
		result[midIndex] = (color[midIndex] - color[minIndex]) * sat / (color[maxIndex] - color[minIndex])
		result[maxIndex] = sat
	}

	return result
}