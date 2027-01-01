package org.umamo.runtime.modifier

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

/**
 * Tests a kind that judges all the meshes of one modifier at once: what it is shown, what a refusal stops, and when it is
 * asked again.
 *
 * The front mesh has three vertices, is in the inner part, and is on a bone under another.  The back mesh has four and is
 * in the outer part that holds the inner one.
 */
class ModifierRefusalTest {
	private val outer = PartId("outer")
	private val inner = PartId("inner")
	private val rootBone = DeformerId("rootBone")
	private val bone = DeformerId("bone")
	private val front = DrawableId("front")
	private val back = DrawableId("back")

	private val limit = ModifierSetting.Whole("limit", default = 100)

	/** The vertex counts of each call, in order. */
	private val judged = mutableListOf<List<Int>>()

	/** Doubles a mesh's vertices, unless all of its meshes together would have more than the limit. */
	private val double =
		ModifierKind(
			ModifierKindId("test.double"),
			ModifierOwnerKind.entries.toSet(),
			listOf(limit),
			refusal = { meshes, settings ->
				judged.add(meshes.map { mesh -> mesh.vertexCount })

				if (meshes.sumOf { mesh -> mesh.vertexCount * 2 } > limit.readFrom(settings)) ModifierResult.Refused("test.tooMany", listOf("${limit.readFrom(settings)}")) else null
			},
			modify = { input -> ModifierResult.Modified(grown(input.geometry, input.geometry.mesh.vertexCount)) },
		)

	/** Adds one vertex and judges nothing. */
	private val append = ModifierKind(ModifierKindId("test.append"), ModifierOwnerKind.entries.toSet()) { input -> ModifierResult.Modified(grown(input.geometry, 1)) }

	private fun grown(geometry: DrawableGeometry, added: Int): DrawableGeometry {
		val positions = geometry.mesh.positions + FloatArray(added * 2)

		return geometry.copy(mesh = DrawableMesh.withLocalEqualToCanvas(positions, geometry.mesh.uvs + FloatArray(added * 2), geometry.mesh.indices, geometry.mesh.looseEdges))
	}

	private fun doubling(limitedTo: Int = 100): List<ObjectModifier> = listOf(ObjectModifier(ModifierId("double"), double.id, "double", settings = mapOf(limit.name to ModifierValue.Number(limitedTo.toDouble()))))

	private val appending = listOf(ObjectModifier(ModifierId("append"), append.id, "append"))

	private fun drawable(id: DrawableId, vertexCount: Int, parent: DeformerId?): Drawable {
		val positions = FloatArray(vertexCount * 2) { component -> component.toFloat() }

		return Drawable(id, id.raw, parent, BlendMode.Normal, maskedBy = emptyList(), mesh = DrawableMesh.withLocalEqualToCanvas(positions, positions, intArrayOf(0, 1, 2)), geometryGrid = null)
	}

	private fun puppet(onOuter: List<ObjectModifier> = emptyList(), onInner: List<ObjectModifier> = emptyList(), onBone: List<ObjectModifier> = emptyList(), onRootBone: List<ObjectModifier> = emptyList()): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts =
				listOf(
					Part(outer, "outer", listOf(OrgChild.Part(inner), OrgChild.Drawable(back)), modifiers = onOuter),
					Part(inner, "inner", listOf(OrgChild.Drawable(front)), modifiers = onInner),
				),
			deformers =
				listOf(
					Deformer.Rotation(rootBone, "rootBone", null, null, baseAngle = 0f, geometryGrid = null, modifiers = onRootBone),
					Deformer.Rotation(bone, "bone", rootBone, null, baseAngle = 0f, geometryGrid = null, modifiers = onBone),
				),
			drawables = listOf(drawable(front, 3, bone), drawable(back, 4, null)),
			rootChildren = listOf(OrgChild.Part(outer)),
			rootPartId = null,
		)

	private fun PuppetModel.applied(previous: ModifiedPuppet? = null): ModifiedPuppet = withModifiersApplied(listOf(double, append).associateBy { kind -> kind.id }, ModifierUse.Viewport, TestRestPose(), previous)

	private fun ModifiedPuppet.counts(): List<Int> = model.drawables.map { drawable -> drawable.mesh?.vertexCount ?: 0 }

	private fun judgedDuring(block: () -> Unit): List<List<Int>> {
		judged.clear()
		block()

		return judged.toList()
	}

	@Test
	fun aRefusedModifierChangesNoMeshAndIsReportedOnce() {
		val model = puppet(onOuter = doubling(limitedTo = 13) + appending)
		val result = model.applied()

		assertEquals(listOf(4, 5), result.counts(), "the modifier after it still runs")
		assertEquals(listOf(ModifierProblem(ModifierOwner.Part(outer), ModifierId("double"), drawableId = null, ModifierProblemReason.Refused("test.tooMany", listOf("13")))), result.problems)
		assertEquals(listOf(6 + 1, 8 + 1), puppet(onOuter = doubling(limitedTo = 14) + appending).applied().counts(), "within the limit")
	}

	/** Each modifier is judged alone: two within their limits both run, however much they make together. */
	@Test
	fun oneModifiersMeshesDoNotCountForAnother() {
		val result = puppet(onInner = doubling(limitedTo = 6), onBone = appending).let { model -> model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == back) drawable.copy(modifiers = doubling(limitedTo = 8)) else drawable }) }.applied()

		assertEquals(listOf(4, 8), result.counts(), "the front mesh has one vertex too many by then, and the back one is not held up by it")
		assertEquals(listOf(ModifierOwner.Part(inner)), result.problems.map { problem -> problem.owner })
	}

	/** What a modifier is asked about is what those before it left, on every mesh it reaches. */
	@Test
	fun theMeshesAreAsTheModifiersBeforeLeftThem() {
		assertEquals(listOf(listOf(3), listOf(6, 4)), judgedDuring { puppet(onOuter = doubling(), onInner = doubling()).applied() }, "the inner part first")
		assertEquals(listOf(listOf(3), listOf(6)), judgedDuring { puppet(onBone = doubling(), onRootBone = doubling()).applied() }, "the bone closest to the mesh first")
		assertEquals(listOf(listOf(4)), judgedDuring { puppet(onInner = doubling(), onBone = appending).applied() }, "deformers before parts")
	}

	@Test
	fun theAnswerIsKeptWhileTheMeshesAreConnectedTheSame() {
		for (limitedTo in listOf(100, 1)) {
			val model = puppet(onOuter = doubling(limitedTo))
			val before = model.applied()

			fun withFront(mesh: (DrawableMesh) -> DrawableMesh): PuppetModel = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == front) drawable.copy(mesh = drawable.mesh?.let(mesh)) else drawable })

			val moved = withFront { mesh -> mesh.withPositions(FloatArray(6) { 9f }, FloatArray(6) { 9f }, mesh.defaultPositions) }
			lateinit var after: ModifiedPuppet

			assertEquals(emptyList(), judgedDuring { after = moved.applied(before) }, "a vertex moved")
			assertEquals(before.problems, after.problems, "a refusal that is kept is reported again")
			assertEquals(1, judgedDuring { withFront { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 2, 1)) }.applied(after) }.size, "other triangles")
			assertEquals(1, judgedDuring { puppet(onOuter = doubling(limitedTo + 1)).applied(after) }.size, "another setting")
		}
	}

	@Test
	fun aFaultInTheCheckStopsTheModifierAlone() {
		val faulty = ModifierKind(ModifierKindId("test.faulty"), ModifierOwnerKind.entries.toSet(), refusal = { _, _ -> error("broken") }, modify = { input -> ModifierResult.Modified(grown(input.geometry, 50)) })
		val model = puppet(onOuter = listOf(ObjectModifier(ModifierId("faulty"), faulty.id, "faulty")) + appending)
		val result = model.withModifiersApplied(listOf(faulty, append).associateBy { kind -> kind.id }, ModifierUse.Viewport, TestRestPose())

		assertEquals(listOf(4, 5), result.counts())
		assertIs<ModifierProblemReason.Failed>(result.problems.single().reason)
	}

	@Test
	fun aModifierWithNoMeshesIsNotAsked() {
		val model = puppet(onInner = doubling()).let { model -> model.copy(drawables = model.drawables.map { drawable -> drawable.copy(mesh = null) }) }

		assertEquals(emptyList(), judgedDuring { assertSame(null, model.applied().model.drawables.first().mesh) })
	}
}