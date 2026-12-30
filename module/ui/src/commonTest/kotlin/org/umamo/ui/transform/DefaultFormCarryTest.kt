package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformPivotGroup
import org.umamo.edit.transform.meshBounds
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.meshOf
import org.umamo.ui.assertArrayNear
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * Tests that a drawable moved as an object takes its default form along, under every kind of parent and under a skin,
 * and that an Edit-mode reshape leaves it.
 *
 * The oracle is a twin: the same drawable already reshaped to its default form.  Going back to the default form after
 * a move must land where the same move puts the twin.
 */
class DefaultFormCarryTest {
	private val tolerance = 1e-2f

	/** The share of a mesh's own size each coordinate of its default form sits away from its base, so the two are different shapes. */
	private val offsets = floatArrayOf(0.3f, -0.2f, 0.1f, 0.4f, -0.25f, 0.15f, 0.2f, 0.35f)

	private val gestures =
		listOf(
			MeshOperatorKind.Grab to TransformGestureParameters(12f, 9f, 1f, 1f, 0f),
			MeshOperatorKind.Rotate to TransformGestureParameters(0f, 0f, 1f, 1f, 0.5f),
			MeshOperatorKind.Scale to TransformGestureParameters(0f, 0f, 1.5f, 0.75f, 0f),
		)

	/** The structure rig's drawables, at the root, in warps, and on bones, and the skinned strip, each going back to another shape. */
	private fun cases(): List<Pair<PuppetModel, DrawableId>> =
		StructureTestRig.drawableIds.map { id -> StructureTestRig.model().reshaped(DrawableId(id)) to DrawableId(id) } +
			(SkinTestRig.model().reshaped(SkinTestRig.strip) to SkinTestRig.strip)

	private fun PuppetModel.withMesh(id: DrawableId, change: (DrawableMesh) -> DrawableMesh): PuppetModel =
		copy(drawables = drawables.map { drawable -> if (drawable.id == id) drawable.copy(mesh = change(assertNotNull(drawable.mesh))) else drawable })

	/** This model with a default form on [id] that is not its base. */
	private fun PuppetModel.reshaped(id: DrawableId): PuppetModel =
		withMesh(id) { mesh ->
			val size = meshBounds(mesh.localPositions).width
			mesh.withPositions(mesh.positions, mesh.localPositions, FloatArray(mesh.localPositions.size) { component -> mesh.localPositions[component] + offsets[component] * size })
		}

	private fun PuppetModel.captured(id: DrawableId): DrawableWorldGeometry = assertNotNull(captureDrawableWorld(this, emptyMap(), id))

	/** This model with [id] back at its default form: every vertex, and every share of it, moved as far as the parent moves the base. */
	private fun PuppetModel.backAtDefault(id: DrawableId): PuppetModel {
		val geometry = captured(id)
		val default = assertNotNull(meshOf(id)).defaultPositions
		val parentShare = geometry.mapping.localToWorld(geometry.displayed)
		val defaultShare = geometry.mapping.localToWorld(FloatArray(default.size) { component -> default[component] + geometry.displayed[component] - geometry.local[component] })
		val target = FloatArray(default.size) { component -> geometry.world[component] + defaultShare[component] - parentShare[component] }

		return withMeshPositions(mapOf(id to geometry.worldToRest(target)))
	}

	/** Runs an operator over every vertex of [id] about ([pivotX], [pivotZ]), as an object ([isWhole]) or as a selection of vertices. */
	private fun PuppetModel.driven(id: DrawableId, gesture: Pair<MeshOperatorKind, TransformGestureParameters>, pivotX: Float, pivotZ: Float, isWhole: Boolean = true): PuppetModel {
		val geometry = captured(id).frozen()
		val job = MeshDriveJob(ElementOwner.Drawable(id), geometry.world.copyOf(), listOf(TransformPivotGroup(geometry.allIndices, pivotX, pivotZ)), emptyMap(), geometry.allIndices, geometry, isWhole)

		return computeMeshDrive(MeshDriveRequest(gesture.first, gesture.second, listOf(job), null, this)).folded
	}

	private fun assertCarried(id: DrawableId, moved: PuppetModel, movedTwin: PuppetModel, label: String) =
		assertArrayNear(movedTwin.captured(id).world, moved.backAtDefault(id).captured(id).world, tolerance, "${id.raw}, $label")

	@Test
	fun anObjectOperatorMovesTheDefaultFormToo() {
		for ((model, id) in cases()) {
			val twin = model.backAtDefault(id)
			assertFalse(twin.captured(id).world.contentEquals(model.captured(id).world), "probe sanity: ${id.raw} goes back to another shape")

			for (gesture in gestures) {
				assertCarried(id, model.driven(id, gesture, 150f, -120f), twin.driven(id, gesture, 150f, -120f), "${gesture.first}")
			}
		}
	}

	/** The rows measure the shape that is drawn, so the default form is moved and scaled by what that shape needed, not by its own size. */
	@Test
	fun thePositionAndSizeRowsMoveTheDefaultFormToo() {
		for ((model, id) in cases()) {
			val bounds = meshBounds(model.captured(id).world)
			val default = model.backAtDefault(id).captured(id).world

			val centered = EditorSession(model)
			assertNotNull(centered.setDrawableWorldCenter(id, bounds.centerX + 20f, bounds.centerY - 15f), "${id.raw}: the row writes")
			assertArrayNear(FloatArray(default.size) { component -> default[component] + if (component % 2 == 0) 20f else -15f }, centered.model.value.backAtDefault(id).captured(id).world, tolerance, "${id.raw}, Position")

			val sized = EditorSession(model)
			assertNotNull(sized.setDrawableWorldSize(id, bounds.width * 2f, bounds.height * 0.5f), "${id.raw}: the row writes")
			val expected = FloatArray(default.size) { component -> if (component % 2 == 0) bounds.centerX + (default[component] - bounds.centerX) * 2f else bounds.centerY + (default[component] - bounds.centerY) * 0.5f }
			assertArrayNear(expected, sized.model.value.backAtDefault(id).captured(id).world, tolerance, "${id.raw}, Size")
		}
	}

	@Test
	fun aMeshAtItsDefaultFormStaysOneArray() {
		for (id in StructureTestRig.drawableIds.map(::DrawableId)) {
			val moved = assertNotNull(StructureTestRig.model().driven(id, gestures.first(), 150f, -120f).meshOf(id))
			assertSame(moved.localPositions, moved.defaultPositions, id.raw)
		}
	}

	@Test
	fun anEditModeReshapeLeavesTheDefaultForm() {
		for ((model, id) in cases()) {
			val default = assertNotNull(model.meshOf(id)).defaultPositions

			for (gesture in gestures) {
				assertSame(default, assertNotNull(model.driven(id, gesture, 150f, -120f, isWhole = false).meshOf(id)).defaultPositions, "${id.raw}, ${gesture.first}")
			}
		}
	}
}