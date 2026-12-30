package org.umamo.runtime.eval

import kotlin.math.abs

/** The share of a shape's largest coordinate under which two shapes are one, since a blend of keys rounds. */
private const val SAME_SHAPE_TOLERANCE = 1e-5f

/**
 * Whether two shapes agree to within what evaluating one of them rounds by: how a default form is told from the
 * shape an object already has.
 *
 * @param FloatArray stored    One shape's components.
 * @param FloatArray shown     The other's.
 * @param Float      tolerance How far a component may be off; by default a share of [stored]'s largest one.
 * @return Boolean True when both hold as many components and every one agrees.
 */
fun isSameShape(
	stored: FloatArray,
	shown: FloatArray,
	tolerance: Float = (stored.maxOfOrNull { value -> abs(value) } ?: 0f) * SAME_SHAPE_TOLERANCE,
): Boolean =
	stored.size == shown.size && stored.indices.all { componentIndex -> abs(stored[componentIndex] - shown[componentIndex]) <= tolerance }