package org.umamo.edit.transform

import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.envelopeOrDefault

/**
 * This bone's envelope with the sizes [operator] scales scaled by [factor]: the radius at each of [pointIndices], or the
 * falloff, which is the whole bone's.  The other sizes stay.
 *
 * @param MeshOperatorKind operator     The operator, one that scales an envelope; any other changes nothing.
 * @param Set<Int>         pointIndices The bone's selected points, its head and its tail by their vertex.
 * @param Float            factor       The factor, 1 for no change.
 * @return BoneEnvelope The sizes, in the bone's own space.
 */
fun Deformer.Rotation.scaledEnvelope(operator: MeshOperatorKind, pointIndices: Set<Int>, factor: Float): BoneEnvelope {
	val sizes = envelopeOrDefault
	val defaults = copy(envelope = null).envelopeOrDefault

	return when (operator) {
		MeshOperatorKind.EnvelopeRadius -> {
			sizes.copy(
				headRadius = if (BONE_HEAD_VERTEX in pointIndices) scaledSize(sizes.headRadius, defaults.headRadius, factor) else sizes.headRadius,
				tailRadius = if (BONE_TAIL_VERTEX in pointIndices) scaledSize(sizes.tailRadius, defaults.tailRadius, factor) else sizes.tailRadius,
			)
		}

		MeshOperatorKind.EnvelopeFalloff -> {
			sizes.copy(falloff = scaledSize(sizes.falloff, defaults.falloff, factor))
		}

		MeshOperatorKind.Grab, MeshOperatorKind.Scale, MeshOperatorKind.Rotate, MeshOperatorKind.VertexSlide -> {
			sizes
		}
	}
}

/**
 * One size by a factor.  A size of none has nothing to scale, so it grows from none by the default size instead, or a
 * drag that once took it there could never bring it back.
 *
 * @param Float size        The size.
 * @param Float defaultSize The size it has by default.
 * @param Float factor      The factor.
 * @return Float The scaled size.
 */
private fun scaledSize(size: Float, defaultSize: Float, factor: Float): Float = if (size > 0f) size * factor else defaultSize * (factor - 1f).coerceAtLeast(0f)