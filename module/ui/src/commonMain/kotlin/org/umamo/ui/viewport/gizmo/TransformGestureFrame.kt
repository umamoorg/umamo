package org.umamo.ui.viewport.gizmo

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.DepthSurface
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.transform.MeshTransforms
import org.umamo.edit.transform.RotationAngleTracker
import org.umamo.edit.transform.RotationAxis
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.render.ViewportCamera
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.min

/**
 * One modal gesture's frozen pointer frame, shared across every mesh in the capture to convert
 * screen-space input into world-space deltas, factors, and angles.
 *
 * @property Pair<Float, Float>       anchor         The world-space anchor (X, Z) that factors and angles measure against.
 * @property Offset                   start          The pointer position at gesture start, in screen pixels.
 * @property Offset                   current        The current (wrap-continuous virtual) pointer, in screen pixels.
 * @property TransformAxisConstraint? axisConstraint The axis lock, or null when unconstrained; on Rotate, the depth rotation axis.
 * @property ViewportCamera           camera         The area camera.
 * @property IntSize                  size           The area size in pixels.
 * @property Float                    pivotDepth     The depth rotation's pivot depth along world Y, in world px (locked Rotate only).
 * @property DepthSurface             depthSurface   The point depth surface before a depth rotation (locked Rotate only).
 */
internal class TransformGestureFrame(
	val anchor: Pair<Float, Float>,
	val start: Offset,
	val current: Offset,
	val axisConstraint: TransformAxisConstraint?,
	val camera: ViewportCamera,
	val size: IntSize,
	val pivotDepth: Float = 0f,
	val depthSurface: DepthSurface = DepthSurface.Unchanged,
)

/**
 * Resolves [frame] into the transform parameters for [operator].
 * Call once per pointer frame before the per-mesh loop, since Rotate advances [rotationTracker]
 * even when axis-locked so releasing a lock resumes the in-plane angle seamlessly.
 *
 * @param MeshOperatorKind      operator        The active operator.
 * @param TransformGestureFrame frame           The gesture's pointer frame.
 * @param RotationAngleTracker  rotationTracker The gesture's angle accumulator (Rotate only).
 * @return TransformGestureParameters The resolved parameters.
 */
internal fun gestureParameters(
	operator: MeshOperatorKind,
	frame: TransformGestureFrame,
	rotationTracker: RotationAngleTracker,
): TransformGestureParameters =
	when (operator) {
		MeshOperatorKind.Grab -> {
			val (deltaX, deltaY) = gestureTranslation(frame)
			TransformGestureParameters(deltaX, deltaY, 1f, 1f, 0f)
		}

		MeshOperatorKind.Scale, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> {
			val (factorX, factorY) = gestureScaleFactors(frame)
			TransformGestureParameters(0f, 0f, factorX, factorY, 0f)
		}

		MeshOperatorKind.Rotate -> {
			val inPlaneRadians = gestureRotationRadians(frame, rotationTracker)
			val axis =
				when (frame.axisConstraint) {
					null -> RotationAxis.Y
					TransformAxisConstraint.AxisX -> RotationAxis.X
					TransformAxisConstraint.AxisZ -> RotationAxis.Z
				}
			val radians = if (axis == RotationAxis.Y) inPlaneRadians else depthRotationRadians(frame)

			// The in-plane turn carries the frame's depth and surface unread, so a strip that offers them shows where
			// the next depth rotation would start.
			TransformGestureParameters(0f, 0f, 1f, 1f, radians, axis, frame.pivotDepth, frame.depthSurface)
		}

		// Vertex Slide has its own edge projection (slideFactorAlongEdge); it never applies these.
		MeshOperatorKind.VertexSlide -> {
			TransformGestureParameters.IDENTITY
		}
	}

/**
 * Computes the world-space translation for a Grab gesture.  Shared by [gestureParameters] and the
 * placement gizmo so both agree on sign and axis locking.
 *
 * @param TransformGestureFrame frame The gesture's pointer frame.
 * @return Pair<Float, Float> The translation in world px: x, then y as world Z (up).
 */
internal fun gestureTranslation(frame: TransformGestureFrame): Pair<Float, Float> {
	val deltaX = if (frame.axisConstraint == TransformAxisConstraint.AxisZ) 0f else (frame.current.x - frame.start.x) / frame.camera.zoom
	val deltaY = if (frame.axisConstraint == TransformAxisConstraint.AxisX) 0f else -(frame.current.y - frame.start.y) / frame.camera.zoom

	return deltaX to deltaY
}

/**
 * Computes per-axis scale factors from the pointer's distance ratio relative to the gesture anchor.
 * An axis lock pins the constrained-out axis to 1.
 *
 * @param TransformGestureFrame frame The gesture's pointer frame.
 * @return Pair<Float, Float> The unitless scale factors along world X and world Z.
 */
internal fun gestureScaleFactors(frame: TransformGestureFrame): Pair<Float, Float> {
	val anchorScreen = worldToScreen(frame.anchor.first, frame.anchor.second, frame.camera, frame.size)
	val startDistance = (frame.start - anchorScreen).getDistance()
	val currentDistance = (frame.current - anchorScreen).getDistance()
	val factor = if (startDistance > 1e-3f) currentDistance / startDistance else 1f
	val factorX = if (frame.axisConstraint == TransformAxisConstraint.AxisZ) 1f else factor
	val factorY = if (frame.axisConstraint == TransformAxisConstraint.AxisX) 1f else factor

	return factorX to factorY
}

/**
 * Computes the in-plane rotation angle about the anchor using [rotationTracker], negated into
 * world-space orientation for [MeshTransforms.rotateVertices].
 *
 * @param TransformGestureFrame frame           The gesture's pointer frame.
 * @param RotationAngleTracker  rotationTracker The gesture's angle accumulator.
 * @return Float The rotation in radians.
 */
internal fun gestureRotationRadians(frame: TransformGestureFrame, rotationTracker: RotationAngleTracker): Float {
	val anchorScreen = worldToScreen(frame.anchor.first, frame.anchor.second, frame.camera, frame.size)
	val pointerAngle = atan2(frame.current.y - anchorScreen.y, frame.current.x - anchorScreen.x)

	return -rotationTracker.advance(pointerAngle)
}

/**
 * Computes the depth rotation angle about the locked axis from wrap-continuous pointer travel,
 * scaled to a quarter turn per half the area's shorter side so the rate is zoom-independent.
 *
 * @param TransformGestureFrame frame The gesture's pointer frame, holding an axis lock.
 * @return Float The turn in radians; 0 without a lock.
 */
internal fun depthRotationRadians(frame: TransformGestureFrame): Float {
	val shorterSide = min(frame.size.width, frame.size.height).toFloat()

	if (shorterSide <= 0f) {
		return 0f
	}

	val travel =
		when (frame.axisConstraint) {
			TransformAxisConstraint.AxisZ -> frame.current.x - frame.start.x
			TransformAxisConstraint.AxisX -> frame.current.y - frame.start.y
			null -> 0f
		}

	return (travel * PI / shorterSide).toFloat()
}

/**
 * Computes the clamped slide factor in [0, 1] by projecting the pointer onto the screen-space edge
 * from [vertexIndex] to [neighborIndex].  A degenerate edge yields 0.
 *
 * @param FloatArray            originalWorld The captured interleaved world positions (y world Z, up).
 * @param Int                   vertexIndex   The sliding vertex.
 * @param Int                   neighborIndex The edge's far endpoint.
 * @param TransformGestureFrame frame         The gesture's pointer frame.
 * @return Float The factor in [0, 1]: 0 keeps the vertex in place, 1 lands it on the neighbor.
 */
internal fun slideFactorAlongEdge(
	originalWorld: FloatArray,
	vertexIndex: Int,
	neighborIndex: Int,
	frame: TransformGestureFrame,
): Float {
	val vertexScreen = worldToScreen(originalWorld[vertexIndex * 2], originalWorld[vertexIndex * 2 + 1], frame.camera, frame.size)
	val neighborScreen = worldToScreen(originalWorld[neighborIndex * 2], originalWorld[neighborIndex * 2 + 1], frame.camera, frame.size)
	val axisX = neighborScreen.x - vertexScreen.x
	val axisY = neighborScreen.y - vertexScreen.y
	val lengthSquared = axisX * axisX + axisY * axisY

	if (lengthSquared <= 1e-3f) {
		return 0f
	}

	return (((frame.current.x - vertexScreen.x) * axisX + (frame.current.y - vertexScreen.y) * axisY) / lengthSquared).coerceIn(0f, 1f)
}