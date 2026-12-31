package org.umamo.edit.brush

import org.umamo.edit.transform.ProportionalInfluence
import org.umamo.edit.transform.TransformGestureParameters

/*
 * What the brushes that move points do with a stroke.
 *
 * The Grab brush carries what was under it at the press, so only where the stroke began and where it is now count.  The
 * Push brush moves whatever it passes over, so its result depends on the whole path and is built up dab by dab.
 */

/**
 * How strongly the Grab brush carries each point: its reach at the press, measured with the size the brush has now.
 *
 * @param List<BrushMesh> meshes The meshes the stroke can reach, as they were at the press.
 * @return List<Map<Int, ProportionalInfluence>> Per mesh, point index to influence about the press, parallel to
 *                                               [meshes].  Empty for a mesh the brush does not reach.
 */
fun BrushStroke.grabInfluences(meshes: List<BrushMesh>): List<Map<Int, ProportionalInfluence>> {
	val press = samples.first()
	// No piece means no point may move, and then there is nothing to reach either way.
	val piece = if (connectedOnly) nearestPiece(meshes, press.x, press.y) else null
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
 * The move the Grab brush makes: from the press to where the pointer is now.
 *
 * @return TransformGestureParameters The move, in the stroke's space.
 */
fun BrushStroke.grabParameters(): TransformGestureParameters {
	val press = samples.first()
	val now = samples.last()

	return TransformGestureParameters(now.x - press.x, now.y - press.y, 1f, 1f, 0f)
}

/**
 * The part of the path after the last dab, which is too short for one of its own.  Pushing by it as well ends the art
 * where the pointer is.
 *
 * It goes on top of the finished dabs and is never kept: the next pointer position gives another one, or a dab.
 *
 * @param List<BrushDab> dabs The stroke's dabs ([BrushStroke.dabs]).
 * @return BrushDab? The shorter step, or null when the last dab is where the pointer is.
 */
fun BrushStroke.unfinishedStep(dabs: List<BrushDab>): BrushDab? {
	val last = dabs.last()
	val now = samples.last()

	return if (last.x == now.x && last.y == now.y) null else BrushDab(now.x, now.y, now.radius, now.pressure, last.x, last.y)
}

/**
 * The meshes after the Push brush has gone over them with some dabs: each step moves what was under the brush when it
 * began, so a point at the middle is carried along and one near the edge falls behind.
 *
 * Pushing by some dabs and then by the next ones is exactly the same as pushing by all of them at once, so a caller
 * following a stroke can go on from any result it still has.  No mesh affects another, so they can also be pushed apart
 * from each other, in parallel.
 *
 * @param List<BrushMesh> before The meshes before these dabs, which stay as they are.
 * @param List<BrushDab>  dabs   The dabs to push by, in order.
 * @param BrushPiece?     piece  With Connected Only, the piece found at the press ([nearestPiece]), or null for none.
 * @return List<BrushMesh> The meshes after them, parallel to [before].  One no dab moved is the same instance.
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
				after[coverage.meshIndex] = before[coverage.meshIndex].let { mesh -> BrushMesh(mesh.positions.copyOf(), mesh.topology, mesh.canMove) }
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