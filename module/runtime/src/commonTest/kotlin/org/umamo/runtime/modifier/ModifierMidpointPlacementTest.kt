package org.umamo.runtime.modifier

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * Tests when new midpoints are placed for the default pose, before and after glue, and when the places are used again.
 *
 * Two meshes of two vertices and the edge between them, glued at their first vertices, on a bone each.  A third has no
 * glue.  The made-up default pose moves a midpoint by its bone's angle, and for glue by 100.
 */
class ModifierMidpointPlacementTest {
	private val first = DrawableId("first")
	private val second = DrawableId("second")
	private val apart = DrawableId("apart")
	private val calls = mutableListOf<String>()

	/** Puts a vertex in the middle of the one edge, and then of the two halves, and so on with each more of them in a stack. */
	private val halve =
		ModifierKind(ModifierKindId("test.halve"), ModifierOwnerKind.entries.toSet()) { input ->
			calls.add("split")
			val mesh = input.geometry.mesh
			val edges = mesh.looseEdges.toList().chunked(2)
			val positions = mesh.localPositions + edges.flatMap { (low, high) -> (0..1).map { axis -> (mesh.localPositions[low * 2 + axis] + mesh.localPositions[high * 2 + axis]) / 2f } }
			val uvs = mesh.uvs + FloatArray(edges.size * 2)
			val halves = edges.withIndex().flatMap { (edge, ends) -> ends.flatMap { end -> listOf(end, mesh.vertexCount + edge) } }

			ModifierResult.Modified(input.geometry.copy(mesh = DrawableMesh(positions, positions, uvs, IntArray(0), halves.toIntArray())), mesh.looseEdges)
		}

	private val append =
		ModifierKind(ModifierKindId("test.append"), ModifierOwnerKind.entries.toSet()) { input ->
			val mesh = input.geometry.mesh
			val positions = mesh.localPositions + FloatArray(2)
			ModifierResult.Modified(input.geometry.copy(mesh = DrawableMesh(positions, positions, mesh.uvs + FloatArray(2), mesh.indices, mesh.looseEdges)))
		}

	/** This geometry with the added vertices [distance] further along both axes. */
	private fun DrawableGeometry.withAddedMoved(midpointEnds: IntArray, distance: Float): DrawableGeometry {
		if (distance == 0f) {
			return this
		}

		val moved = mesh.localPositions.copyOf()

		for (component in moved.size - midpointEnds.size until moved.size) {
			moved[component] += distance
		}

		return copy(mesh = mesh.withPositions(mesh.positions, moved, moved))
	}

	private val restPose =
		TestRestPose(
			place = { model, drawableId, split, ends ->
				calls.add("place $drawableId")
				val parent = assertNotNull(model.drawables.single { drawable -> drawable.id == drawableId }.parentDeformerId)
				split.withAddedMoved(ends, (model.deformerById.getValue(parent) as Deformer.Rotation).baseAngle)
			},
			placeGlued = { model, endsById ->
				calls.add("glue ${model.drawables.map { drawable -> drawable.id }} by ${model.glues.map { glue -> glue.pairs.size }} on ${endsById.map { (drawableId, ends) -> "$drawableId ${ends.size / 2}" }}")
				val pulled = first.takeIf { model.glues.single().intensity > 0f }

				model.drawables.filter { drawable -> drawable.id == pulled && drawable.id in endsById }.associate { drawable ->
					drawable.id to DrawableGeometry(assertNotNull(drawable.mesh), null, emptyList(), null).withAddedMoved(endsById.getValue(drawable.id), 100f)
				}
			},
		)

	private fun stack(vararg kinds: ModifierKind): List<ObjectModifier> = kinds.mapIndexed { index, kind -> ObjectModifier(ModifierId("m$index"), kind.id, "m$index") }

	private fun puppet(modifiers: List<ObjectModifier>, glue: Glue? = Glue(first, second, listOf(GluePair(0, 0, 0.5f, 0.5f), GluePair(1, 1, 0.5f, 0.5f)))): PuppetModel {
		val ids = listOf(first, second, apart)

		return PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = ids.map { id -> Deformer.Rotation(DeformerId("under ${id.raw}"), "bone", null, null, baseAngle = 1f, geometryGrid = null) },
			drawables =
				ids.map { id ->
					val positions = floatArrayOf(0f, 0f, 8f, 8f)
					Drawable(id, id.raw, DeformerId("under ${id.raw}"), BlendMode.Normal, maskedBy = emptyList(), mesh = DrawableMesh(positions, positions, positions, IntArray(0), intArrayOf(0, 1)), geometryGrid = null, modifiers = modifiers)
				},
			rootChildren = ids.map { id -> OrgChild.Drawable(id) },
			rootPartId = null,
			glues = listOfNotNull(glue),
		)
	}

	private fun PuppetModel.applied(previous: ModifiedPuppet? = null): ModifiedPuppet =
		withModifiersApplied(listOf(halve, append).associateBy { kind -> kind.id }, ModifierUse.Viewport, restPose, previous).also { result -> assertEquals(emptyList(), result.problems) }

	private fun ModifiedPuppet.meshOf(id: DrawableId): DrawableMesh = assertNotNull(model.drawables.single { drawable -> drawable.id == id }.mesh)

	private fun PuppetModel.withBone(id: DrawableId, edit: (Deformer.Rotation) -> Deformer.Rotation): PuppetModel =
		copy(deformers = deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id.raw == "under ${id.raw}") edit(deformer) else deformer })

	private fun PuppetModel.withDrawable(id: DrawableId, edit: (Drawable) -> Drawable): PuppetModel = copy(drawables = drawables.map { drawable -> if (drawable.id == id) edit(drawable) else drawable })

	private fun callsDuring(block: () -> Unit): List<String> {
		calls.clear()
		block()

		return calls.toList()
	}

	/** Each midpoint is placed as soon as it is made, so the next modifier splits the edges where they are drawn. */
	@Test
	fun theNextModifierGetsThePlacedMesh() {
		val result = puppet(stack(halve, halve), glue = null).applied()

		// The midpoint of 0 and 8 is placed at 5.  The next two are between 0 and 5 and between 8 and 5, placed 1 further.
		assertContentEquals(floatArrayOf(0f, 0f, 8f, 8f, 5f, 5f, 3.5f, 3.5f, 7.5f, 7.5f), result.meshOf(apart).localPositions)
	}

	@Test
	fun aKindThatNamesNoMidpointsHasNonePlaced() {
		assertEquals(emptyList(), callsDuring { puppet(stack(append)).applied() })
	}

	/** An edit to what carries a mesh places its midpoints again without splitting it, and when none moved, nothing else changes. */
	@Test
	fun midpointsArePlacedAgainWhenTheyCouldMove() {
		val model = puppet(stack(halve), glue = null)
		val before = model.applied()
		lateinit var after: ModifiedPuppet

		assertEquals(emptyList(), callsDuring { model.applied(before) }, "nothing changed")

		assertEquals(listOf("place $apart"), callsDuring { after = model.withBone(apart) { bone -> bone.copy(name = "renamed") }.applied(before) }, "a bone that did not move it")
		assertSame(before.meshOf(apart), after.meshOf(apart))
		assertEquals(emptyList(), callsDuring { after.authored.applied(after) }, "the new bone is the known one now")

		assertEquals(listOf("place $apart"), callsDuring { after = model.withBone(apart) { bone -> bone.copy(baseAngle = 3f) }.applied(before) }, "a bone that did")
		assertEquals(4f + 3f, after.meshOf(apart).localPositions[4])
		assertSame(before.meshOf(first), after.meshOf(first))

		assertEquals(listOf("place $apart"), callsDuring { model.withDrawable(apart) { drawable -> drawable.copy(opacity = 0.5f) }.applied(before) }, "the drawable's own opacity")
	}

	/** Once every mesh is split, each group of glued meshes is placed together, with its glue on the new midpoints. */
	@Test
	fun gluedMeshesArePlacedTogether() {
		val model = puppet(stack(halve))
		lateinit var result: ModifiedPuppet
		val made = callsDuring { result = model.applied() }

		assertEquals("glue [$first, $second] by [3] on [$first 1, $second 1]", made.last())
		assertEquals(1, made.count { call -> call.startsWith("glue") })
		assertEquals(4f + 1f + 100f, result.meshOf(first).localPositions[4], "on top of where its bone draws it")
		assertEquals(4f + 1f, result.meshOf(second).localPositions[4])
		assertEquals(3, result.model.glues.single().pairs.size)
	}

	@Test
	fun aGluedGroupIsPlacedAgainWhenOneOfItCouldMove() {
		val model = puppet(stack(halve))
		val before = model.applied()
		lateinit var after: ModifiedPuppet

		fun gluesDuring(block: () -> Unit): Int = callsDuring(block).count { call -> call.startsWith("glue") }

		assertEquals(0, gluesDuring { after = model.applied(before) }, "nothing changed")
		assertSame(before.model.drawables, after.model.drawables)
		assertEquals(0, gluesDuring { model.withBone(apart) { bone -> bone.copy(baseAngle = 3f) }.applied(before) }, "a mesh outside the group")

		assertEquals(1, gluesDuring { after = model.withBone(second) { bone -> bone.copy(baseAngle = 3f) }.applied(before) }, "the other mesh's bone")
		assertSame(before.model.drawables.first(), after.model.drawables.first(), "and this one ends up in the same place")

		assertEquals(1, gluesDuring { after = model.copy(glues = model.glues.map { glue -> glue.copy(intensity = 0f) }).applied(before) }, "the glue's strength")
		assertEquals(5f, after.meshOf(first).localPositions[4], "nothing pulls it now")

		assertEquals(1, gluesDuring { after = model.withDrawable(first) { drawable -> drawable.copy(name = "renamed") }.applied(before) }, "the drawable itself")
		assertEquals("renamed", after.model.drawables.first().name)
		assertSame(before.meshOf(first), after.meshOf(first), "a mesh that moved nowhere is not uploaded again")
	}
}