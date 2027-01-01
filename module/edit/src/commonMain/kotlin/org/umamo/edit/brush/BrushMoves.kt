package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.transform.ProportionalInfluence
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.applyOperator

/*
 * Evaluates sculpting brushes that displace vertices from a [BrushStroke].
 *
 * Grab carries the vertices inside the brush at pointer press, so only the first and last samples matter.  Every other
 * brush works on the vertices it passes over, so its result depends on the full path and is accumulated dab by dab.
 */

/** Fraction of the distance to the brush center that one Pinch dab moves a vertex at full strength. */
private const val PINCH_SHARE_PER_DAB = 0.1

/**
 * Returns the connected component chosen at pointer press for a Connected Only stroke.
 *
 * @param List<BrushMesh> meshes The meshes as they were at pointer press.
 * @return BrushPiece? The component, or null when Connected Only is disabled or no vertex is movable.
 */
internal fun BrushStroke.pressedPiece(meshes: List<BrushMesh>): BrushPiece? = if (connectedOnly) samples.first().let { press -> nearestPiece(meshes, press.x, press.y) } else null

/**
 * Computes per-vertex Grab influences measured at the press position using the current brush radius.
 *
 * @param List<BrushMesh> meshes The meshes as they were at pointer press.
 * @param BrushPiece?     piece  When Connected Only is enabled, the component the press chose, or null otherwise.
 * @return List<Map<Int, ProportionalInfluence>> Parallel to [meshes], mapping vertex index to influence about the
 *                                               press point.  Empty for unreached meshes.
 */
fun BrushStroke.grabInfluences(meshes: List<BrushMesh>, piece: BrushPiece? = pressedPiece(meshes)): List<Map<Int, ProportionalInfluence>> {
	val press = samples.first()
	val influences = MutableList<Map<Int, ProportionalInfluence>>(meshes.size) { emptyMap() }

	for (coverage in brushCoverage(meshes, press.x, press.y, samples.last().radius, falloff, piece)) {
		val ofMesh = LinkedHashMap<Int, ProportionalInfluence>()

		for ((slot, vertexIndex) in coverage.vertexIndices.withIndex()) {
			ofMesh[vertexIndex] = ProportionalInfluence(coverage.strengths[slot] * strength, press.x, press.y)
		}

		influences[coverage.meshIndex] = ofMesh
	}

	return influences
}

/**
 * Returns the Grab translation from the press position to the current pointer position.
 *
 * @return TransformGestureParameters The translation in stroke space.
 */
fun BrushStroke.grabParameters(): TransformGestureParameters {
	val press = samples.first()
	val now = samples.last()

	return TransformGestureParameters(now.x - press.x, now.y - press.y, 1f, 1f, 0f)
}

/**
 * Returns one mesh's positions with vertices under the press displaced by the stroke.
 *
 * @param BrushMesh   pressed The mesh as it was at pointer press (not mutated).
 * @param BrushPiece? piece   When Connected Only is enabled, this mesh's component, or null otherwise.
 * @return FloatArray Resulting positions, or [pressed]'s array itself when nothing is reached.
 */
internal fun BrushStroke.grabbed(pressed: BrushMesh, piece: BrushPiece?): FloatArray {
	val influences = grabInfluences(listOf(pressed), piece?.onItsOwn()).single()

	return if (influences.isEmpty()) pressed.positions else applyOperator(MeshOperatorKind.Grab, pressed.positions, emptyList(), grabParameters(), influences)
}

/**
 * Re-indexes this component to mesh index 0 for single-mesh evaluation.
 *
 * @return BrushPiece The re-indexed component.
 */
private fun BrushPiece.onItsOwn(): BrushPiece = BrushPiece(0, contains)

/**
 * Returns the residual segment from the last dab to the current pointer position, too short to emit a dab of its own.
 * Applying it keeps the displaced art aligned with the pointer.  Only moving brushes need it
 * ([BrushKind.worksInPlace]).
 *
 * It is applied transiently on top of finished dabs and never stored; subsequent samples replace it or promote it to a
 * dab.
 *
 * @param List<BrushDab> dabs Finished dabs from [BrushStroke.dabs].
 * @return BrushDab? The residual dab, or null when the last dab coincides with the current sample.
 */
fun BrushStroke.unfinishedStep(dabs: List<BrushDab>): BrushDab? {
	val last = dabs.last()
	val now = samples.last()

	return if (last.x == now.x && last.y == now.y) null else BrushDab(now.x, now.y, now.radius, now.pressure, last.x, last.y)
}

/**
 * Returns one mesh after applying [brush]'s [dabs] in order, for brushes whose strokes build up dab by dab.
 *
 * Applying dabs incrementally produces the exact same result as applying them all at once.
 *
 * @param BrushKind      brush  The brush.
 * @param BrushMesh      before The mesh to apply them to (not mutated).
 * @param List<BrushDab> dabs   Dabs to apply in order.
 * @param BrushPiece?    piece  When Connected Only is enabled, this mesh's component from [nearestPiece], or null otherwise.
 * @return BrushMesh The mesh afterward, which is [before] itself when no dab reached it.
 */
fun BrushStroke.meshAfter(brush: BrushKind, before: BrushMesh, dabs: List<BrushDab>, piece: BrushPiece? = null): BrushMesh {
	val ownPiece = piece?.onItsOwn()

	return when (brush) {
		BrushKind.Push -> pushed(listOf(before), dabs, ownPiece).single()
		BrushKind.Relax -> relaxed(before, dabs, ownPiece)
		BrushKind.Pinch -> pinched(before, dabs, ownPiece)
		BrushKind.Grab -> error("$brush does not build up dab by dab")
	}
}

/**
 * Returns the meshes after applying Push [dabs] in order.  Each dab displaces the vertices inside the brush at its
 * start point, so vertices near the center track the stroke while vertices near the edge lag behind.
 *
 * Applying dabs incrementally produces the exact same result as applying them all at once, so callers can resume from
 * any intermediate result.  Meshes are independent and can be evaluated in parallel.
 *
 * @param List<BrushMesh> before Input meshes (not mutated).
 * @param List<BrushDab>  dabs   Dabs to apply in order.
 * @param BrushPiece?     piece  When Connected Only is enabled, the component from [nearestPiece], or null otherwise.
 * @return List<BrushMesh> Output meshes parallel to [before].  Unmodified meshes reuse the input instance.
 */
fun BrushStroke.pushed(before: List<BrushMesh>, dabs: List<BrushDab>, piece: BrushPiece? = null): List<BrushMesh> {
	val after = before.toMutableList()

	for ((x, y, radius, _, fromX, fromY) in dabs) {
		val stepX = x - fromX
		val stepY = y - fromY

		if (stepX == 0f && stepY == 0f) {
			continue
		}

		for (coverage in brushCoverage(after, fromX, fromY, radius, falloff, piece)) {
			if (after[coverage.meshIndex] === before[coverage.meshIndex]) {
				after[coverage.meshIndex] = before[coverage.meshIndex].copy()
			}

			val moving = after[coverage.meshIndex]

			for ((slot, vertexIndex) in coverage.vertexIndices.withIndex()) {
				val share = coverage.strengths[slot] * strength
				moving.positions[vertexIndex * 2] += stepX * share
				moving.positions[vertexIndex * 2 + 1] += stepY * share
				moving.bounds.include(moving.positions[vertexIndex * 2], moving.positions[vertexIndex * 2 + 1])
			}
		}
	}

	return after
}

/**
 * Returns one mesh after applying Pinch [dabs] in order.  Each dab pulls vertices toward its center (or pushes away
 * when inverted) by a fraction of the distance, preventing overshoot.
 *
 * Applying dabs incrementally produces the exact same result as applying them all at once.
 *
 * @param BrushMesh      before The mesh to apply them to (not mutated).
 * @param List<BrushDab> dabs   Dabs to apply in order.
 * @param BrushPiece?    piece  When Connected Only is enabled, this mesh's component, or null otherwise.
 * @return BrushMesh The mesh afterward, which is [before] itself when nothing moved.
 */
private fun BrushStroke.pinched(before: BrushMesh, dabs: List<BrushDab>, piece: BrushPiece?): BrushMesh =
	drawnToward(before, dabs, piece, if (isInverted) -PINCH_SHARE_PER_DAB else PINCH_SHARE_PER_DAB) { mesh, dab, pointIndex, way ->
		way[0] = dab.x.toDouble() - mesh.positions[pointIndex * 2]
		way[1] = dab.y.toDouble() - mesh.positions[pointIndex * 2 + 1]
	}

/**
 * Returns one mesh after applying [dabs], moving each covered vertex a fraction of the way toward a callback-provided
 * target.
 *
 * @param BrushMesh      before      The mesh to apply them to (not mutated).
 * @param List<BrushDab> dabs        Dabs to apply in order.
 * @param BrushPiece?    piece       When Connected Only is enabled, this mesh's component, or null otherwise.
 * @param Double         sharePerDab Fraction of the step applied per dab at full strength; negative values push away
 *                                   from the target.
 * @param Function       writeWay    Invoked with the mesh, dab, vertex index, and a zeroed 2-element output vector for
 *                                   the (dx, dy) step.
 * @return BrushMesh The mesh afterward, which is [before] itself when nothing moved.
 */
internal inline fun BrushStroke.drawnToward(
	before: BrushMesh,
	dabs: List<BrushDab>,
	piece: BrushPiece?,
	sharePerDab: Double,
	writeWay: (BrushMesh, BrushDab, Int, DoubleArray) -> Unit,
): BrushMesh {
	var after = before
	val way = DoubleArray(2)

	for (dab in dabs) {
		val coverage = brushCoverage(listOf(after), dab.x, dab.y, dab.radius, falloff, piece).singleOrNull() ?: continue
		// Compute all target positions before mutating so every vertex sees the pre-dab state.
		val drawn = FloatArray(coverage.vertexIndices.size * 2)
		var hasMoved = false

		for ((slot, pointIndex) in coverage.vertexIndices.withIndex()) {
			val x = after.positions[pointIndex * 2]
			val y = after.positions[pointIndex * 2 + 1]
			val share = coverage.strengths[slot].toDouble() * strength * sharePerDab
			way.fill(0.0)
			writeWay(after, dab, pointIndex, way)
			drawn[slot * 2] = (x + way[0] * share).toFloat()
			drawn[slot * 2 + 1] = (y + way[1] * share).toFloat()
			hasMoved = hasMoved || drawn[slot * 2] != x || drawn[slot * 2 + 1] != y
		}

		if (!hasMoved) {
			continue
		}

		if (after === before) {
			after = before.copy()
		}

		for ((slot, pointIndex) in coverage.vertexIndices.withIndex()) {
			after.positions[pointIndex * 2] = drawn[slot * 2]
			after.positions[pointIndex * 2 + 1] = drawn[slot * 2 + 1]
			after.bounds.include(drawn[slot * 2], drawn[slot * 2 + 1])
		}
	}

	return after
}