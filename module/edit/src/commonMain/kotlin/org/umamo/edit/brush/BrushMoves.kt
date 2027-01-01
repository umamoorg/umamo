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

/** Share of its way to the brush's middle that one Pinch dab moves a point at full strength. */
private const val PINCH_SHARE_PER_DAB = 0.1

/**
 * Returns the piece a Connected Only stroke is held to, which its press chose.
 *
 * @param List<BrushMesh> meshes The meshes as they were at pointer press.
 * @return BrushPiece? The piece.  Null without Connected Only, and when no vertex is movable, where nothing is reached
 *                     either way.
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
 * Returns one mesh's points with those that were under the brush at the press carried along with the pointer.
 *
 * @param BrushMesh   pressed The mesh as it was at pointer press (not mutated).
 * @param BrushPiece? piece   When Connected Only is enabled, this mesh's component, or null otherwise.
 * @return FloatArray The points, which are those of [pressed] itself when the brush reached none.
 */
internal fun BrushStroke.grabbed(pressed: BrushMesh, piece: BrushPiece?): FloatArray {
	val influences = grabInfluences(listOf(pressed), piece?.onItsOwn()).single()

	return if (influences.isEmpty()) pressed.positions else applyOperator(MeshOperatorKind.Grab, pressed.positions, emptyList(), grabParameters(), influences)
}

/**
 * Returns the piece for a list that holds its mesh alone, whichever place the mesh has in the stroke's own list.
 *
 * @return BrushPiece The piece.
 */
private fun BrushPiece.onItsOwn(): BrushPiece = BrushPiece(0, contains)

/**
 * Returns the residual segment from the last dab to the current pointer position, too short to emit a dab of its own.
 * Applying it keeps the displaced art aligned with the pointer.  Only a brush that carries points along needs it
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
 * Returns one mesh after applying Pinch [dabs] in order.  Each dab draws the points under it toward its middle, or away
 * from it in an inverted stroke.  A dab goes a share of the way, so no point can overshoot the middle.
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
 * Returns one mesh after [dabs] that each move every point under them a share of the way to a place of its own.
 *
 * @param BrushMesh      before      The mesh to apply them to (not mutated).
 * @param List<BrushDab> dabs        Dabs to apply in order.
 * @param BrushPiece?    piece       When Connected Only is enabled, this mesh's component, or null otherwise.
 * @param Double         sharePerDab Share of the way that one dab moves a point at full strength.  Below zero, points move
 *                                   away from their places.
 * @param Function       writeWay    Called with the mesh, the dab, a point's index, and two zeros to put the way from the
 *                                   point to its place over.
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
		// All the new positions come first, so every point sees where the others were before this dab.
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