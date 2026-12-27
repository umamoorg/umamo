package org.umamo.render.puppet

import org.umamo.render.eval.RotationWorld
import org.umamo.runtime.eval.boneTailLocal

/**
 * How far along the bone, as a share of its length, the kite is widest, and how far to either side of the axis it
 * reaches there, as the same share.  The shape of Blender's octahedral bone seen side on.
 */
private const val KITE_SHOULDER_SHARE = 0.1f

/** The kite's points: the head, the tail, and the two shoulders, in that order. */
private const val KITE_POINT_COUNT = 4

/** The kite's dotted points, from the first: the head and the tail. */
private const val KITE_DOT_COUNT = 2

/** The kite's edges: the head to each shoulder, the tail to each shoulder, and the line across the shoulders. */
private val KITE_EDGES = intArrayOf(0, 2, 0, 3, 1, 2, 1, 3, 2, 3)

/** The kite's fill: the head's half, then the tail's. */
private val KITE_TRIANGLES = intArrayOf(0, 2, 3, 2, 1, 3)

/** The edge list of a bone with no length. */
private val NO_EDGES = IntArray(0)

/**
 * One bone as the current pose draws it: a kite from its head, the rotation's pivot, to its tail, widest a tenth of
 * the way along.  Every point goes through the bone's own transform, so the kite turns, scales, and reflects with the
 * bone, and a bone scaled down to nothing shrinks to nothing.  It draws the same in every role.
 *
 * @property FloatArray world The kite's points, interleaved x, z: the head, the tail, and the two shoulders.  A
 *   bone with no length holds its head alone.
 */
class BonePoints(
	override val world: FloatArray,
) : DeformerPoints {
	/** Halfway from the head to the tail, or the head of a bone with no length. */
	override val center: FloatArray =
		if (world.size == KITE_POINT_COUNT * 2) {
			floatArrayOf((world[0] + world[2]) / 2f, (world[1] + world[3]) / 2f)
		} else {
			floatArrayOf(world[0], world[1])
		}

	// The kite: its outline, the line across its shoulders, a dot on the head and on the tail, and its two halves
	// filled.  A bone with no length is its head's dot.
	private val shape: DeformerShape =
		if (world.size == KITE_POINT_COUNT * 2) {
			DeformerShape(world, KITE_EDGES, KITE_DOT_COUNT, KITE_TRIANGLES)
		} else {
			DeformerShape(world, NO_EDGES, dotCount = 1)
		}

	override fun shapeFor(role: DeformerRole): DeformerShape = shape
}

/**
 * A bone from its baked world: the kite of a bone of [length], each point put through the rotation's transform and
 * into world space, where the cascade's y is negated.  [earlier] is handed back when its points did not move.
 *
 * @param RotationWorld world   The rotation's baked world.
 * @param Float         length  The bone's length, in its own space.
 * @param BonePoints?   earlier The bone the previous pose produced for this rotation, or null.
 * @return BonePoints The bone.
 */
internal fun bonePointsOf(world: RotationWorld, length: Float, earlier: BonePoints?): BonePoints {
	val points = FloatArray(if (length > 0f) KITE_POINT_COUNT * 2 else 2)
	world.xform.apply(0f, 0f, points, 0)

	if (length > 0f) {
		val tail = boneTailLocal(length)
		// A shoulder is a tenth of the way to the tail, and as far again to one side of the axis.
		val alongX = tail[0] * KITE_SHOULDER_SHARE
		val alongY = tail[1] * KITE_SHOULDER_SHARE
		world.xform.apply(tail[0], tail[1], points, 2)
		world.xform.apply(alongX - alongY, alongY + alongX, points, 4)
		world.xform.apply(alongX + alongY, alongY - alongX, points, 6)
	}

	// The cascade's y grows downward, so world z is its negative.
	var componentIndex = 1

	while (componentIndex < points.size) {
		points[componentIndex] = -points[componentIndex]
		componentIndex += 2
	}

	return if (earlier != null && earlier.world.contentEquals(points)) earlier else BonePoints(points)
}

/**
 * A bone drawn from a head at ([headX], [headZ]) to a tail at ([tailX], [tailZ]) in world space, x right and z up:
 * the kite [bonePointsOf] makes for a bone whose transform puts it there.  What an edit of a bone's head and tail
 * draws while the model still holds the bone where it was.
 *
 * @param Float headX The head's world x.
 * @param Float headZ The head's world z.
 * @param Float tailX The tail's world x.
 * @param Float tailZ The tail's world z.
 * @return BonePoints The bone; its head alone when the tail sits on it.
 */
fun bonePointsBetween(headX: Float, headZ: Float, tailX: Float, tailZ: Float): BonePoints {
	if (headX == tailX && headZ == tailZ) {
		return BonePoints(floatArrayOf(headX, headZ))
	}

	// A shoulder is a tenth of the way to the tail, and as far again to one side of the axis.
	val alongX = (tailX - headX) * KITE_SHOULDER_SHARE
	val alongZ = (tailZ - headZ) * KITE_SHOULDER_SHARE

	return BonePoints(
		floatArrayOf(
			headX,
			headZ,
			tailX,
			tailZ,
			headX + alongX - alongZ,
			headZ + alongZ + alongX,
			headX + alongX + alongZ,
			headZ + alongZ - alongX,
		),
	)
}