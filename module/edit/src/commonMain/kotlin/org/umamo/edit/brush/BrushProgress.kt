package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.worksInPlace

/*
 * Computes a stroke one mesh at a time, going on from what was finished before.
 * It knows points alone, so meshes, lattices, and texture coordinates are all computed here, and the editor that owns
 * them stores the result.
 */

/**
 * One mesh a stroke can reach, and its points so far.
 *
 * @property Int       meshIndex The mesh's index in the list the stroke was pressed over.
 * @property BrushMesh pressed   Its points at the press.
 * @property BrushMesh finished  Its points after the finished dabs, which is [pressed] itself while none has reached it.
 */
class BrushedMesh internal constructor(
	val meshIndex: Int,
	val pressed: BrushMesh,
	val finished: BrushMesh = pressed,
) {
	/** How many points the mesh has. */
	val pointCount: Int get() = pressed.positions.size / 2
}

/**
 * How far a stroke has been built up.  Never changes, so a later pass can start from it while an older one is still
 * being computed.  A Grab stroke always starts over from the press, so its progress stays where it began.
 *
 * @property List<BrushedMesh> meshes   The meshes the stroke can reach, in the order they were pressed in.
 * @property Int               dabCount How many of the stroke's dabs the meshes hold.
 * @property BrushPiece?       piece    With Connected Only, the piece the press chose, which belongs to the only mesh.
 */
class BrushProgress internal constructor(
	val meshes: List<BrushedMesh>,
	val dabCount: Int,
	internal val piece: BrushPiece?,
) {
	companion object {
		/**
		 * Returns the state at the press, before any dab.
		 *
		 * @param BrushStroke     stroke The stroke.
		 * @param List<BrushMesh> meshes The meshes as they were at the press.
		 * @return BrushProgress The state to build the stroke up from.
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
 * @property BrushedMesh mesh      The mesh with the pass's finished dabs in it, for the next pass to go on from.
 * @property FloatArray  positions Where its points are now, including the part of the way no dab has finished.
 * @property Set<Int>    moved     Points that are somewhere else than at the press, in ascending order.
 */
class MovedMesh internal constructor(
	val mesh: BrushedMesh,
	val positions: FloatArray,
	val moved: Set<Int>,
)

/**
 * One pass over a stroke: everything it does beyond what [progress] already holds.  Passes that go on from one another
 * give the same result as one pass over the whole stroke.
 *
 * @property BrushKind     brush    The brush.
 * @property BrushStroke   stroke   The whole stroke so far.
 * @property BrushProgress progress How far an earlier pass took the stroke.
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

	/** The stroke's dabs.  Worked out on first use, so that making a pass costs its caller nothing. */
	private val dabs: List<BrushDab> by lazy { stroke.dabs() }

	/** The finished dabs that [progress] does not hold. */
	private val addedDabs: List<BrushDab> by lazy { dabs.subList(progress.dabCount, dabs.size) }

	/**
	 * The rest of the way to the pointer, which shows and lands but is never carried over to the next pass.  Null for a
	 * brush that works in place, whose dabs say all there is to do.
	 */
	private val unfinished: BrushDab? by lazy { if (brush.worksInPlace) null else stroke.unfinishedStep(dabs) }

	/**
	 * Computes one mesh.  Meshes do not affect each other, so they can be computed at the same time.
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
	 * Returns where the next pass can go on from.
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
	 * Whether one coordinate differs.  No brush reaches a point without a place, and NaN is never equal to itself.
	 *
	 * @param Int slot The coordinate's index.
	 * @return Boolean True when it differs.
	 */
	fun differs(slot: Int): Boolean = after[slot] != before[slot] && !after[slot].isNaN()

	return (0 until after.size / 2).filterTo(LinkedHashSet()) { pointIndex -> differs(pointIndex * 2) || differs(pointIndex * 2 + 1) }
}