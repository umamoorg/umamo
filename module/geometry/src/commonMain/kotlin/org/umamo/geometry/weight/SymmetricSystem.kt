package org.umamo.geometry.weight

import org.umamo.geometry.pairFirst
import org.umamo.geometry.pairSecond
import kotlin.math.abs

/**
 * How small the largest remaining correction has to be for a solution to count as found, in the solution's own units.
 * The error left can be some thousands of times this, which is still under a Float's step near 1.
 */
private const val SOLVED_CORRECTION = 1e-11

/**
 * A sparse symmetric positive definite linear system, solved by conjugate gradients.
 *
 * @property DoubleArray diagonal    The diagonal, every entry above 0.
 * @property IntArray    rowStart    Where each row's entries start in [columns], with the total at the end.
 * @property IntArray    columns     The column of each entry off the diagonal.
 * @property DoubleArray offDiagonal The value of each entry off the diagonal.
 */
internal class SymmetricSystem private constructor(
	private val diagonal: DoubleArray,
	private val rowStart: IntArray,
	private val columns: IntArray,
	private val offDiagonal: DoubleArray,
) {
	/**
	 * Solves the system for one right side.
	 *
	 * @param DoubleArray rightSide         The right side.
	 * @param DoubleArray solution          A first guess, which the solution replaces.
	 * @param Int         maximumIterations The most steps to take.
	 * @return Boolean True when the solution was found; false leaves [solution] as far as it came.
	 */
	fun solve(rightSide: DoubleArray, solution: DoubleArray, maximumIterations: Int): Boolean {
		val size = diagonal.size
		val residual = DoubleArray(size)
		multiply(solution, residual)
		var largestCorrection = 0.0

		for (row in 0 until size) {
			residual[row] = rightSide[row] - residual[row]
			largestCorrection = maxOf(largestCorrection, abs(residual[row] / diagonal[row]))
		}

		val direction = DoubleArray(size) { row -> residual[row] / diagonal[row] }
		val product = DoubleArray(size)
		var energy = 0.0

		for (row in 0 until size) {
			energy += residual[row] * direction[row]
		}

		var iteration = 0

		while (largestCorrection > SOLVED_CORRECTION && iteration < maximumIterations) {
			multiply(direction, product)
			var curvature = 0.0

			for (row in 0 until size) {
				curvature += direction[row] * product[row]
			}

			val step = energy / curvature
			largestCorrection = 0.0
			var nextEnergy = 0.0

			for (row in 0 until size) {
				solution[row] += step * direction[row]
				residual[row] -= step * product[row]
				val correction = residual[row] / diagonal[row]
				largestCorrection = maxOf(largestCorrection, abs(correction))
				nextEnergy += residual[row] * correction
			}

			val carried = nextEnergy / energy
			energy = nextEnergy

			for (row in 0 until size) {
				direction[row] = residual[row] / diagonal[row] + carried * direction[row]
			}

			iteration++
		}

		// A system that holds something that is not a number fails this comparison too.
		return largestCorrection <= SOLVED_CORRECTION
	}

	/**
	 * Multiplies the matrix by a vector.
	 *
	 * @param DoubleArray vector  The vector.
	 * @param DoubleArray product Receives the product.
	 */
	private fun multiply(vector: DoubleArray, product: DoubleArray) {
		for (row in diagonal.indices) {
			var sum = diagonal[row] * vector[row]

			for (entry in rowStart[row] until rowStart[row + 1]) {
				sum += offDiagonal[entry] * vector[columns[entry]]
			}

			product[row] = sum
		}
	}

	companion object {
		/**
		 * A system from its diagonal and one value for each pair of rows that touch.
		 *
		 * @param DoubleArray       diagonal The diagonal, every entry above 0.
		 * @param Map<Long, Double> pairs    The value off the diagonal per undirected pair of rows, keyed by
		 *                                   `packUndirectedPair`.
		 * @return SymmetricSystem The system.
		 */
		fun of(diagonal: DoubleArray, pairs: Map<Long, Double>): SymmetricSystem {
			val rowStart = IntArray(diagonal.size + 1)

			for (pair in pairs.keys) {
				rowStart[pairFirst(pair) + 1]++
				rowStart[pairSecond(pair) + 1]++
			}

			for (row in diagonal.indices) {
				rowStart[row + 1] += rowStart[row]
			}

			val filled = rowStart.copyOf()
			val columns = IntArray(rowStart.last())
			val offDiagonal = DoubleArray(rowStart.last())

			for ((pair, value) in pairs) {
				val first = pairFirst(pair)
				val second = pairSecond(pair)
				columns[filled[first]] = second
				offDiagonal[filled[first]++] = value
				columns[filled[second]] = first
				offDiagonal[filled[second]++] = value
			}

			return SymmetricSystem(diagonal, rowStart, columns, offDiagonal)
		}
	}
}