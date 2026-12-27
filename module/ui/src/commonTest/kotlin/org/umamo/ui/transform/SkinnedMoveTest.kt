package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformPivotGroup
import org.umamo.edit.transform.meshBounds
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.assertArrayNear
import org.umamo.ui.transform.SkinTestRig.cage
import org.umamo.ui.transform.SkinTestRig.lower
import org.umamo.ui.transform.SkinTestRig.lowerShare
import org.umamo.ui.transform.SkinTestRig.parentShare
import org.umamo.ui.transform.SkinTestRig.poses
import org.umamo.ui.transform.SkinTestRig.strip
import org.umamo.ui.transform.SkinTestRig.upper
import org.umamo.ui.transform.SkinTestRig.upperShare
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins a move of a skinned mesh's vertices: an Edit-mode drag of some, a Vertex Slide of one, and an Object-mode
 * Grab, Rotate, and Scale of all of them land the vertices where the gesture put them at rest, and at every other
 * pose the mesh is where its shares put it once each share took the same move.  The Transform rows write a skinned
 * drawable through the same path, and the sidebar's live median of a drag in flight follows it.
 *
 * The shares are the oracle ([SkinTestRig]): the strip's parent's share and each bone's members stand beside it as
 * drawables with no skin, moved here through the write-back a drawable with no skin goes through.  So a skinned move
 * is right when the strip sits on their weighted sum at the rest pose, at both ends of the turn, and between keys.
 */
class SkinnedMoveTest {
	private val rest = emptyMap<ParameterId, Float>()

	// Under a pixel's hundredth: the cage's inverse converges to 1e-5 of its span, and the sums are of points 200 apart.
	private val tolerance = 1e-2f

	/** The rig holds together: the strip is its shares' weighted sum at every pose, and its capture holds each share. */
	@Test
	fun theCaptureHoldsTheBlendAndEveryShare() {
		val model = SkinTestRig.model()

		for (pose in poses) {
			assertArrayNear(SkinTestRig.blendOfShares(model, pose), SkinTestRig.worldOf(model, strip, pose), tolerance, "the strip at $pose")
		}

		val captured = assertNotNull(captureDrawableWorld(model, rest, strip))
		val skin = assertNotNull(captured.skin, "a skinned drawable's capture holds its shares")
		val binding = assertNotNull(model.drawables.first().skin)

		assertArrayNear(SkinTestRig.worldOf(model, strip, rest), captured.world, 1e-4f, "the capture's world is the blend the viewport shows")
		assertArrayNear(SkinTestRig.worldOf(model, parentShare, rest), skin.parentWorld, 1e-4f, "its parent's share")
		assertArrayNear(SkinTestRig.worldOf(model, upperShare, rest), skin.influences[0].world, 1e-4f, "the upper bone's members")
		assertArrayNear(SkinTestRig.worldOf(model, lowerShare, rest), skin.influences[1].world, 1e-4f, "the lower bone's members")
		assertSame(binding.influences[0].restPositions, skin.influences[0].rest, "the rest positions are the stored arrays, not copies")
		assertSame(binding.influences[1].vertices, skin.influences[1].vertices)
		assertFalse(captured.world.contentEquals(skin.parentWorld), "probe sanity: the blend is not the parent's share")
		// Vertex 2 is the upper bone's third member and the lower bone's second.
		assertTrue(abs(skin.influences[0].world[4] - skin.influences[1].world[2]) > 0.5f, "probe sanity: the two bones hold vertex 2 apart at rest")
		assertNull(captureDrawableWorld(model, mapOf(SkinTestRig.turn to 3f), parentShare)?.skin, "a drawable with no skin has no shares")
	}

	/** An Edit-mode drag of two vertices lands them where it put them, and each share of them moves as far. */
	@Test
	fun anEditDragMovesEachShareOfTheDraggedVertices() {
		val model = SkinTestRig.model()

		val dragged = driven(model, MeshOperatorKind.Grab, TransformGestureParameters(7f, -4f, 1f, 1f, 0f), setOf(1, 2))

		assertMovedLikeItsShares(model, dragged, setOf(1, 2), "an Edit-mode Grab of vertices 1 and 2")
		val before = SkinTestRig.worldOf(model, strip, rest)
		val after = SkinTestRig.worldOf(dragged.model, strip, rest)
		assertArrayNear(floatArrayOf(before[2] + 7f, before[3] - 4f, before[4] + 7f, before[5] - 4f), after.copyOfRange(2, 6), tolerance, "the dragged vertices went 7 right and 4 down")
		assertArrayNear(before.copyOfRange(0, 2) + before.copyOfRange(6, 8), after.copyOfRange(0, 2) + after.copyOfRange(6, 8), 1e-4f, "the others stayed")
	}

	/** A vertex only one bone holds leaves the other bone's rest positions as the array they were. */
	@Test
	fun aDragOfAVertexLeavesTheInfluencesItIsNoMemberOfAsTheyWere() {
		val model = SkinTestRig.model()
		val binding = assertNotNull(model.drawables.first().skin)

		val dragged = driven(model, MeshOperatorKind.Grab, TransformGestureParameters(-3f, 6f, 1f, 1f, 0f), setOf(3))

		val rests = assertNotNull(dragged.rest.influenceRests)
		assertSame(binding.influences[0].restPositions, rests[0], "vertex 3 is no member of the upper bone")
		assertNotSame(binding.influences[1].restPositions, rests[1], "and is the lower bone's third")
		assertArrayNear(binding.influences[1].restPositions.copyOf(4), rests[1].copyOf(4), 0f, "whose other members rest where they did")
		assertMovedLikeItsShares(model, dragged, setOf(3), "an Edit-mode Grab of vertex 3")
	}

	/** A Vertex Slide takes the vertex part of the way along its edge, every share with it. */
	@Test
	fun aVertexSlideSlidesEveryShareAlongTheEdge() {
		val model = SkinTestRig.model()
		val slide = SlideMove(ElementOwner.Drawable(strip), 1, SlideLanding(neighborIndex = 2, factor = 0.5f))

		val slid = driven(model, MeshOperatorKind.VertexSlide, TransformGestureParameters.IDENTITY, setOf(1), slide)

		assertMovedLikeItsShares(model, slid, setOf(1), "a Vertex Slide of vertex 1")
		val before = SkinTestRig.worldOf(model, strip, rest)
		val after = SkinTestRig.worldOf(slid.model, strip, rest)
		assertArrayNear(floatArrayOf((before[2] + before[4]) / 2f, (before[3] + before[5]) / 2f), after.copyOfRange(2, 4), tolerance, "vertex 1 rests halfway to vertex 2")
	}

	/** An Object-mode Grab, Rotate, and Scale move the whole strip, every share of every vertex with it. */
	@Test
	fun anObjectTransformMovesEveryShareOfEveryVertex() {
		val model = SkinTestRig.model()
		val every = setOf(0, 1, 2, 3)
		val gestures =
			listOf(
				"Grab" to (MeshOperatorKind.Grab to TransformGestureParameters(12f, 9f, 1f, 1f, 0f)),
				"Rotate" to (MeshOperatorKind.Rotate to TransformGestureParameters(0f, 0f, 1f, 1f, 0.5f)),
				"Scale" to (MeshOperatorKind.Scale to TransformGestureParameters(0f, 0f, 1.5f, 0.75f, 0f)),
			)

		for ((label, gesture) in gestures) {
			val moved = driven(model, gesture.first, gesture.second, every)

			assertMovedLikeItsShares(model, moved, every, "an Object-mode $label")
			assertFalse(SkinTestRig.worldOf(moved.model, strip, rest).contentEquals(SkinTestRig.worldOf(model, strip, rest)), "probe sanity: the $label moves the strip")
		}
	}

	/** A move keeps the gap between two shares of one vertex that rested apart: each goes as far as the vertex. */
	@Test
	fun sharesThatRestedApartStayAsFarApart() {
		val model = SkinTestRig.model()

		val moved = driven(model, MeshOperatorKind.Grab, TransformGestureParameters(12f, 9f, 1f, 1f, 0f), setOf(0, 1, 2, 3)).model

		val gapBefore = gapAtVertexTwo(model)
		val gapAfter = gapAtVertexTwo(moved)
		assertTrue(abs(gapBefore[0]) + abs(gapBefore[1]) > 0.5f, "probe sanity: the bones hold vertex 2 apart")
		assertArrayNear(gapBefore, gapAfter, 1e-3f, "the gap between the bones' shares of vertex 2")
	}

	/** The Transform rows move a skinned drawable through the same write-back, and refuse under a pose held on one of its bones. */
	@Test
	fun theTransformRowsMoveASkinnedDrawableAndRefuseUnderAHeldPose() {
		val model = SkinTestRig.model()
		val session = EditorSession(model)
		val bounds = meshBounds(SkinTestRig.worldOf(model, strip, rest))

		assertNotNull(session.setDrawableWorldCenter(strip, bounds.centerX + 20f, bounds.centerY - 15f), "the row writes at the neutral pose")

		val landed = meshBounds(SkinTestRig.worldOf(session.model.value, strip, rest))
		assertArrayNear(floatArrayOf(bounds.centerX + 20f, bounds.centerY - 15f, bounds.width, bounds.height), floatArrayOf(landed.centerX, landed.centerY, landed.width, landed.height), tolerance, "the strip's bounds after the row")
		assertNotSame(model.drawables.first().skin, session.model.value.drawables.first().skin, "the members moved with it")

		for (boneId in listOf(upper, lower)) {
			val held = EditorSession(model)
			held.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(boneId), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(boneId to RotationPivotForm(100f, 100f, 25f, 1f))))

			assertFalse(assertNotNull(drawableWorldTransform(held.model.value, held.shownPlacement(), strip, EditorMode.Object)).editable, "a pose held on $boneId poses the strip, so its rows do not write")
			// A running gesture's own placement of the strip is measured in its place, under the same gate.
			val running = ShownPlacement(held.shownPlacement().pose, held.shownPlacement().heldForms, drawableWorld = mapOf(strip to SkinTestRig.worldOf(model, strip, rest)))
			assertFalse(assertNotNull(drawableWorldTransform(held.model.value, running, strip, EditorMode.Object)).editable, "nor while a gesture places it")
			assertNull(held.setDrawableWorldCenter(strip, 0f, 0f), "and a write is refused")
		}

		val heldOnCage = EditorSession(model)
		assertTrue(assertNotNull(drawableWorldTransform(heldOnCage.model.value, heldOnCage.shownPlacement(), strip, EditorMode.Object)).editable, "with nothing held the rows write")
		assertTrue(writesWholeObjects(model, heldOnCage.shownPlacement(), EditorMode.Object, listOf(cage, upper, lower)))
	}

	/** The sidebar's median of a drag in flight is the median the landed drag gives, for a skinned mesh too. */
	@Test
	fun theLiveMedianOfASkinnedDragIsTheLandedMedian() {
		val model = SkinTestRig.model()
		val covered = setOf(1, 2)
		val dragged = driven(model, MeshOperatorKind.Grab, TransformGestureParameters(7f, -4f, 1f, 1f, 0f), covered)
		val mesh = assertNotNull(model.drawables.first().mesh)
		val captured = assertNotNull(captureDrawableWorld(model, rest, strip))

		val live = assertNotNull(coveredMedian(listOf(CoveredVertices(captured, ElementTopology.ofMesh(mesh), covered)), mapOf(strip to dragged.rest)))
		val recaptured = assertNotNull(captureDrawableWorld(dragged.model, rest, strip))
		val landed = assertNotNull(coveredMedian(listOf(CoveredVertices(recaptured, ElementTopology.ofMesh(mesh), covered))))
		val before = assertNotNull(coveredMedian(listOf(CoveredVertices(captured, ElementTopology.ofMesh(mesh), covered))))

		assertArrayNear(floatArrayOf(landed.worldX, landed.worldZ), floatArrayOf(live.worldX, live.worldZ), tolerance, "the live median")
		assertArrayNear(floatArrayOf(before.worldX + 7f, before.worldZ - 4f), floatArrayOf(live.worldX, live.worldZ), tolerance, "which went as far as the drag")
	}

	/**
	 * A drive's outcome over the strip.
	 *
	 * @property PuppetModel       model The rig with the strip's new rest shape folded in.
	 * @property MeshRestPositions rest  The strip's new rest shape.
	 * @property FloatArray        world Where the drive put the strip's vertices in world space.
	 */
	private class Driven(val model: PuppetModel, val rest: MeshRestPositions, val world: FloatArray)

	/**
	 * Runs [operator] over the strip's vertices [moved] at rest, about their middle, as the modal drive does.
	 *
	 * @param PuppetModel                model      The rig.
	 * @param MeshOperatorKind           operator   The operator.
	 * @param TransformGestureParameters parameters The gesture.
	 * @param Set<Int>                   moved      The vertices it moves.
	 * @param SlideMove?                 slide      The slide, for a Vertex Slide.
	 * @return Driven The drive's outcome.
	 */
	private fun driven(model: PuppetModel, operator: MeshOperatorKind, parameters: TransformGestureParameters, moved: Set<Int>, slide: SlideMove? = null): Driven {
		val geometry = assertNotNull(captureDrawableWorld(model, rest, strip)).frozen()
		val pivotX = moved.map { vertexIndex -> geometry.world[vertexIndex * 2] }.average().toFloat()
		val pivotY = moved.map { vertexIndex -> geometry.world[vertexIndex * 2 + 1] }.average().toFloat()
		val job = MeshDriveJob(ElementOwner.Drawable(strip), geometry.world.copyOf(), listOf(TransformPivotGroup(moved, pivotX, pivotY)), emptyMap(), moved, geometry)
		val result = computeMeshDrive(MeshDriveRequest(operator, parameters, listOf(job), slide, model))

		return Driven(result.folded, assertNotNull(result.preview[strip]), assertNotNull(result.meshWorld[strip]))
	}

	/**
	 * Asserts a drive put the strip where it says at rest, and that at every pose the strip is where its shares put
	 * it once each share took the same move through a plain drawable's write-back.
	 *
	 * @param PuppetModel before The rig before the drive.
	 * @param Driven      driven The drive's outcome.
	 * @param Set<Int>    moved  The vertices the drive moved.
	 * @param String      label  What moved, for the failure message.
	 */
	private fun assertMovedLikeItsShares(before: PuppetModel, driven: Driven, moved: Set<Int>, label: String) {
		val stripWorld = SkinTestRig.worldOf(before, strip, rest)
		assertArrayNear(driven.world, SkinTestRig.worldOf(driven.model, strip, rest), tolerance, "$label: the strip rests where the gesture put it")

		val shareRests = HashMap<DrawableId, MeshRestPositions>()

		for ((shareId, stripVertices) in SkinTestRig.shareVertices(before)) {
			val share = assertNotNull(captureDrawableWorld(before, rest, shareId))
			val target = share.world.copyOf()
			val movedMembers = HashSet<Int>()

			for ((memberIndex, vertexIndex) in stripVertices.withIndex()) {
				if (vertexIndex in moved) {
					target[memberIndex * 2] += driven.world[vertexIndex * 2] - stripWorld[vertexIndex * 2]
					target[memberIndex * 2 + 1] += driven.world[vertexIndex * 2 + 1] - stripWorld[vertexIndex * 2 + 1]
					movedMembers.add(memberIndex)
				}
			}

			shareRests[shareId] = share.worldToRest(target, movedMembers)
		}

		val withShares = driven.model.withMeshPositions(shareRests)

		for (pose in poses) {
			assertArrayNear(SkinTestRig.blendOfShares(withShares, pose), SkinTestRig.worldOf(withShares, strip, pose), tolerance, "$label: the strip at $pose is where its moved shares put it")
		}

		assertFalse(SkinTestRig.worldOf(withShares, strip, poses[1]).contentEquals(SkinTestRig.worldOf(before, strip, poses[1])), "probe sanity: $label shows at the turn's end")
	}

	/**
	 * How far apart the two bones hold the strip's vertex 2 at rest: the lower bone's share less the upper bone's.
	 *
	 * @param PuppetModel model The rig.
	 * @return FloatArray The gap, x then z.
	 */
	private fun gapAtVertexTwo(model: PuppetModel): FloatArray {
		val skin = assertNotNull(assertNotNull(captureDrawableWorld(model, rest, strip)).skin)

		return floatArrayOf(skin.influences[1].world[2] - skin.influences[0].world[4], skin.influences[1].world[3] - skin.influences[0].world[5])
	}
}