package org.umamo.interop.skinning

/*
 * The rule that says which segment draws each triangle of a skinned mesh, read from the weights alone.  The
 * Skinning command's own rule is not documented; this one gave every triangle of every corpus chain to the segment
 * the editor gave it, so a skin needs no stored split to be written back as segments.
 */

/** The owner of a triangle that no influence holds all three corners of. */
const val NO_TRIANGLE_OWNER: Int = -1

/**
 * Each triangle's influence by weight.
 *
 * @property IntArray owner         Triangle t's influence, or [NO_TRIANGLE_OWNER] when none holds its three corners.
 * @property Int      tiedTriangles The triangles whose best influences tied, which went to the one nearest the root.
 */
class TrianglesByWeight(val owner: IntArray, val tiedTriangles: Int)

/**
 * Gives each triangle to an influence all three of its corners are weighted to: the one with the largest weight sum
 * over the corners, and on a tie the one listed first, which is the one nearest the root.
 *
 * @param IntArray triangles      The triangles, three vertex indices each.
 * @param Int      influenceCount The influences, listed root first.
 * @param Function weightOf       The weight a vertex (first argument) gives an influence (second), or NaN when the vertex
 *                                is not weighted to it.
 * @return TrianglesByWeight Each triangle's influence, and how many tied.
 */
fun trianglesByWeight(triangles: IntArray, influenceCount: Int, weightOf: (Int, Int) -> Float): TrianglesByWeight {
	var tiedTriangles = 0
	val owner =
		IntArray(triangles.size / 3) { triangleIndex ->
			var bestInfluence = NO_TRIANGLE_OWNER
			var bestScore = Double.NEGATIVE_INFINITY
			var isTied = false

			for (influenceIndex in 0 until influenceCount) {
				var score = 0.0
				var holdsEveryCorner = true

				for (corner in 0 until 3) {
					val weight = weightOf(triangles[triangleIndex * 3 + corner], influenceIndex)

					if (weight.isNaN()) {
						holdsEveryCorner = false

						break
					}

					score += weight.toDouble()
				}

				if (!holdsEveryCorner) {
					continue
				}

				if (score > bestScore) {
					bestInfluence = influenceIndex
					bestScore = score
					isTied = false
				} else if (score == bestScore) {
					isTied = true
				}
			}

			if (isTied) {
				tiedTriangles++
			}

			bestInfluence
		}

	return TrianglesByWeight(owner, tiedTriangles)
}