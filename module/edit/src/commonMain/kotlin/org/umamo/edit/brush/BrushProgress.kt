package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.worksInPlace

/*
 * Evaluates a stroke incrementally, one mesh at a time.
 * Operates strictly on vertex positions, serving meshes, lattices, and UVs while the owning editor persists results.
 */

/**
 * A mesh reachable by a stroke and its accumulated vertex positions.
 *
 * @property Int       meshIndex Index of the mesh in the list passed at pointer press.
 * @property BrushMesh pressed   Vertex positions at pointer press.
 * @property BrushMesh finished  Positions after the committed dabs, or [pressed] itself before any dab reaches this mesh.
 */
class BrushedMesh internal constructor(
	val meshIndex: Int,
	val pressed: BrushMesh,
	val finished: BrushMesh = pressed,
) {
	/** Number of vertices in the mesh. */
	val pointCount: Int get() = pressed.positions.size / 2
}

/**
 * Immutable evaluation progress of a stroke, allowing a newer pass to resume while an earlier one runs.  Grab always
 * re-evaluates from the press, leaving its progress at the initial state.
 *
 * @property List<BrushedMesh> meshes   Meshes reachable by the stroke, in press order.
 * @property Int               dabCount Number of committed dabs already applied to [meshes].
 * @property BrushPiece?       piece    When Connected Only is enabled, the component chosen at press (belonging to the
 *                                      sole mesh in [meshes]).
 */
class BrushProgress internal constructor(
	val meshes: List<BrushedMesh>,
	val dabCount: Int,
	internal val piece: BrushPiece?,
) {
	companion object {
		/**
		 * Returns the initial state at pointer press, before any dab.
		 *
		 * @param BrushStroke     stroke The stroke.
		 * @param List<BrushMesh> meshes The meshes as they were at the press.
		 * @return BrushProgress Initial progress state to advance the stroke from.
		 */
		fun atPress(stroke: BrushStroke, meshes: List<BrushMesh>): BrushProgress {
			val brushed = meshes.mapIndexed { meshIndex, mesh -> BrushedMesh(meshIndex, mesh) }
			val piece = stroke.pressedPiece(meshes)

			return BrushProgress(if (piece == null) brushed else listOf(brushed[piece.meshIndex]), dabCount = 0, piece)
		}
	}
}

/**
 * One mesh after a pass.
 *
 * @property BrushedMesh mesh      Mesh state with this pass's committed dabs applied, used to seed the next pass.
 * @property FloatArray  positions Current vertex positions, including the transient residual step beyond the last
 *                                 committed dab.
 * @property Set<Int>    moved     Indices of vertices displaced from their press positions, in ascending order.
 */
class MovedMesh internal constructor(
	val mesh: BrushedMesh,
	val positions: FloatArray,
	val moved: Set<Int>,
)

/**
 * One incremental pass over a stroke beyond [progress].  Sequential passes produce the same result as a single pass
 * over the full stroke.
 *
 * @property BrushKind     brush    The brush.
 * @property BrushStroke   stroke   The whole stroke so far.
 * @property BrushProgress progress Progress reached by the previous pass.
 */
class BrushPass(
	val brush: BrushKind,
	val stroke: BrushStroke,
	val progress: BrushProgress,
) {
	/**
	 * A pass over the whole stroke.
	 *
	 * @param BrushKind       brush  The brush.
	 * @param BrushStroke     stroke The stroke.
	 * @param List<BrushMesh> meshes The meshes as they were at the press.
	 */
	constructor(brush: BrushKind, stroke: BrushStroke, meshes: List<BrushMesh>) : this(brush, stroke, BrushProgress.atPress(stroke, meshes))

	/** The stroke's dabs, computed lazily so constructing a pass is free. */
	private val dabs: List<BrushDab> by lazy { stroke.dabs() }

	/** Committed dabs not yet applied in [progress]. */
	private val addedDabs: List<BrushDab> by lazy { dabs.subList(progress.dabCount, dabs.size) }

	/**
	 * Residual segment to the current pointer position, applied for display and commit without advancing [progress].
	 * Null for in-place brushes.
	 */
	private val unfinished: BrushDab? by lazy { if (brush.worksInPlace) null else stroke.unfinishedStep(dabs) }

	/**
	 * Evaluates one mesh.  Meshes are independent and may be evaluated concurrently.
	 *
	 * @param BrushedMesh mesh One of the progress's meshes.
	 * @return MovedMesh The mesh after the pass.
	 */
	fun computed(mesh: BrushedMesh): MovedMesh =
		when (brush) {
			BrushKind.Grab -> {
				val positions = stroke.grabbed(mesh.pressed, progress.piece)

				MovedMesh(mesh, positions, movedPoints(mesh.pressed.positions, positions))
			}

			BrushKind.Push, BrushKind.Relax, BrushKind.Pinch -> {
				val finished = stroke.meshAfter(brush, mesh.finished, addedDabs, progress.piece)
				val shown = unfinished?.let { step -> stroke.meshAfter(brush, finished, listOf(step), progress.piece) } ?: finished

				MovedMesh(BrushedMesh(mesh.meshIndex, mesh.pressed, finished), shown.positions, movedPoints(mesh.pressed.positions, shown.positions))
			}
		}

	/**
	 * Returns the progress state for the next pass.
	 *
	 * @param List<MovedMesh> computed Every mesh of [progress] after this pass, in order.
	 * @return BrushProgress The progress this pass reached.
	 */
	fun progressAfter(computed: List<MovedMesh>): BrushProgress =
		when (brush) {
			BrushKind.Grab -> progress
			BrushKind.Push, BrushKind.Relax, BrushKind.Pinch -> BrushProgress(computed.map { moved -> moved.mesh }, dabs.size, progress.piece)
		}
}

/**
 * Finds the points whose position differs between two states of one mesh.
 *
 * @param FloatArray before The earlier positions.
 * @param FloatArray after  The later positions.
 * @return Set<Int> The moved point indices, in ascending order.
 */
private fun movedPoints(before: FloatArray, after: FloatArray): Set<Int> {
	if (after === before) {
		return emptySet()
	}

	/**
	 * Whether one coordinate differs.  Brushes ignore NaN positions, and NaN is never equal to itself.
	 *
	 * @param Int slot The coordinate's index.
	 * @return Boolean True when it differs.
	 */
	fun differs(slot: Int): Boolean = after[slot] != before[slot] && !after[slot].isNaN()

	return (0 until after.size / 2).filterTo(LinkedHashSet()) { pointIndex -> differs(pointIndex * 2) || differs(pointIndex * 2 + 1) }
}