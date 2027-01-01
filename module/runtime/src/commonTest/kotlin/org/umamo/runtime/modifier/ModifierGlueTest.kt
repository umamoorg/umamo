package org.umamo.runtime.modifier

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests that midpoints along a glued seam are glued too, when a seam counts as uneven, and when a glue is used again.
 *
 * The meshes are chains of loose edges, which the test kind splits in half.  The seam is the line x = 8 from y = 0 to
 * y = 8 with a vertex in the middle.  The left mesh counts its three seam vertices down and the right one up, so a
 * vertex's partner never has its index.  Each has a fourth vertex away from the seam, joined to the first.
 */
class ModifierGlueTest {
	private val left = DrawableId("left")
	private val right = DrawableId("right")
	private val leftPositions = floatArrayOf(8f, 0f, 8f, 4f, 8f, 8f, 0f, 0f)
	private val rightPositions = floatArrayOf(8f, 8f, 8f, 4f, 8f, 0f, 16f, 8f)
	private val chain = intArrayOf(0, 1, 1, 2, 0, 3)
	private val seam = Glue(left, right, listOf(GluePair(0, 2, 0.25f, 0.75f), GluePair(1, 1, 0.5f, 0.5f), GluePair(2, 0, 1f, 0f)), intensity = 0.5f, id = "Seam")

	private val times = ModifierSetting.Whole("times", default = 1)

	/** Puts a vertex in the middle of every loose edge, as many times as set. */
	private val halve =
		ModifierKind(ModifierKindId("test.halve"), ModifierOwnerKind.entries.toSet(), listOf(times)) { input ->
			var mesh = input.geometry.mesh
			val ends = ArrayList<Int>()

			repeat(times.readFrom(input.settings)) {
				val edges = mesh.looseEdges.toList().chunked(2)
				val positions = mesh.positions + edges.flatMap { (first, second) -> (0..1).map { axis -> (mesh.positions[first * 2 + axis] + mesh.positions[second * 2 + axis]) / 2f } }
				val halves = edges.withIndex().flatMap { (edge, pair) -> pair.flatMap { end -> listOf(end, mesh.vertexCount + edge) } }
				ends.addAll(edges.flatten())
				mesh = DrawableMesh(positions, positions, positions, mesh.indices, halves.toIntArray())
			}

			ModifierResult.Modified(DrawableGeometry(mesh, null, emptyList(), null), ends.toIntArray())
		}

	/** Adds one vertex that is no midpoint, and says nothing about it. */
	private val append =
		ModifierKind(ModifierKindId("test.append"), ModifierOwnerKind.entries.toSet()) { input ->
			val positions = input.geometry.mesh.positions + floatArrayOf(50f, 50f)
			ModifierResult.Modified(DrawableGeometry(DrawableMesh(positions, positions, positions, input.geometry.mesh.indices, input.geometry.mesh.looseEdges), null, emptyList(), null))
		}

	private fun halving(count: Int): ObjectModifier = ObjectModifier(ModifierId("halve$count"), halve.id, "halve", settings = mapOf(times.name to ModifierValue.Number(count.toDouble())))

	private val appending = ObjectModifier(ModifierId("append"), append.id, "append")

	private fun drawable(id: DrawableId, positions: FloatArray, edges: IntArray, modifiers: List<ObjectModifier>, indices: IntArray = IntArray(0)): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(positions, positions, positions, indices, edges),
			geometryGrid = null,
			modifiers = modifiers,
		)

	private fun puppet(
		leftModifiers: List<ObjectModifier>,
		rightModifiers: List<ObjectModifier>,
		leftEdges: IntArray = chain,
		rightEdges: IntArray = chain,
		rightIndices: IntArray = IntArray(0),
		glue: Glue = seam,
	): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(drawable(left, leftPositions, leftEdges, leftModifiers), drawable(right, rightPositions, rightEdges, rightModifiers, rightIndices)),
			rootChildren = listOf(OrgChild.Drawable(left), OrgChild.Drawable(right)),
			rootPartId = null,
			glues = listOf(glue),
		)

	private fun PuppetModel.applied(previous: ModifiedPuppet? = null): ModifiedPuppet =
		withModifiersApplied(listOf(halve, append).associateBy { kind -> kind.id }, ModifierUse.Viewport, restsOf = { _, _, _ -> null }, previous).also { result ->
			assertEquals(emptyList(), result.problems)
		}

	private fun Glue.described(): List<List<Number>> = pairs.map { pair -> listOf(pair.indexA, pair.indexB, pair.weightA, pair.weightB) }

	/** Asserts that every pair of the result's one glue joins two vertices in the same place, and no vertex twice. */
	private fun assertPairsMeet(result: ModifiedPuppet) {
		val (leftMesh, rightMesh) = result.model.drawables.map { drawable -> assertNotNull(drawable.mesh).positions }
		val pairs = result.model.glues.single().pairs

		for (pair in pairs) {
			assertEquals(leftMesh[pair.indexA * 2] to leftMesh[pair.indexA * 2 + 1], rightMesh[pair.indexB * 2] to rightMesh[pair.indexB * 2 + 1], "${pair.indexA} and ${pair.indexB}")
		}

		assertEquals(pairs.size, pairs.distinctBy { pair -> pair.indexA }.size)
		assertEquals(pairs.size, pairs.distinctBy { pair -> pair.indexB }.size)
	}

	/** Each midpoint between two glued vertices is glued to the one on the same edge, at the average of the weights. */
	@Test
	fun midpointsOfASeamAreGlued() {
		val result = puppet(listOf(halving(1)), listOf(halving(1))).applied()
		val glue = result.model.glues.single()

		assertEquals(seam.described() + listOf(listOf(4, 5, 0.375f, 0.625f), listOf(5, 4, 0.75f, 0.25f)), glue.described(), "the authored pairs first, and nothing off the seam")
		assertEquals("Seam" to 0.5f, glue.id to glue.intensity, "the rest of the glue is kept")
		assertPairsMeet(result)
		assertEquals(emptyList(), result.unevenSeams)
	}

	/** Later levels lie between the midpoints of earlier ones, in one modifier, in two, or with other vertices in between. */
	@Test
	fun midpointsOfMidpointsAreGlued() {
		val stacks = listOf(listOf(halving(2)) to listOf(halving(2)), listOf(halving(2)) to listOf(halving(1), halving(1)), listOf(appending, halving(1), appending, halving(1)) to listOf(halving(2), appending))

		for ((leftStack, rightStack) in stacks) {
			val result = puppet(leftStack, rightStack).applied()

			assertEquals(3 + 2 + 4, result.model.glues.single().pairs.size, "$leftStack")
			assertPairsMeet(result)
			assertEquals(emptyList(), result.unevenSeams)
		}
	}

	/** Every level both meshes have is glued.  What only one has is not, and the seam is reported from either side. */
	@Test
	fun theLevelsBothMeshesHaveAreGlued() {
		for ((leftCount, rightCount) in listOf(2 to 1, 1 to 2, 3 to 1)) {
			val result = puppet(listOf(halving(leftCount)), listOf(halving(rightCount))).applied()

			assertEquals(3 + 2, result.model.glues.single().pairs.size, "$leftCount and $rightCount")
			assertPairsMeet(result)
			assertEquals(listOf(UnevenSeam(left, right)), result.unevenSeams, "$leftCount and $rightCount")
		}
	}

	/** With one mesh split there is nothing to glue to, whether the other's edges are loose or belong to triangles. */
	@Test
	fun aSeamSplitOnOneSideKeepsItsGlue() {
		val leftOnly = puppet(listOf(halving(1)), emptyList()).applied()
		val rightOnly = puppet(emptyList(), listOf(halving(1))).applied()
		val besideTriangles = puppet(listOf(halving(1)), emptyList(), rightEdges = IntArray(0), rightIndices = intArrayOf(3, 0, 1, 3, 1, 2)).applied()

		for (result in listOf(leftOnly, rightOnly, besideTriangles)) {
			assertSame(seam, result.model.glues.single())
			assertEquals(listOf(UnevenSeam(left, right)), result.unevenSeams)
		}
	}

	/** An edge between two glued vertices that the other mesh never had is not part of the seam. */
	@Test
	fun anEdgeTheOtherMeshDoesNotHaveIsNoSeam() {
		val result = puppet(listOf(halving(1)), listOf(halving(1)), leftEdges = chain + intArrayOf(0, 2)).applied()
		val oneSided = puppet(listOf(halving(1)), emptyList(), leftEdges = intArrayOf(0, 2)).applied()

		assertEquals(3 + 2, result.model.glues.single().pairs.size, "the midpoint across stays free")
		assertEquals(emptyList(), result.unevenSeams)
		assertSame(seam, oneSided.model.glues.single())
		assertEquals(emptyList(), oneSided.unevenSeams)
	}

	/** A pair stored twice does not multiply, and two vertices on one partner never glue a new vertex to one that was there. */
	@Test
	fun aNewPairJoinsTwoNewVertices() {
		val twice = puppet(listOf(halving(2)), listOf(halving(2)), glue = seam.copy(pairs = seam.pairs + seam.pairs)).applied().model.glues.single()
		val shared = puppet(listOf(halving(1)), listOf(halving(1)), glue = seam.copy(pairs = listOf(GluePair(0, 2, 0f, 1f), GluePair(1, 2, 0f, 1f)))).applied()

		assertEquals(6 + 2 + 4, twice.pairs.size)
		assertTrue(twice.pairs.drop(6).all { pair -> pair.indexA >= 4 && pair.indexB >= 4 })
		assertEquals(2, shared.model.glues.single().pairs.size)
	}

	/** A glue keeps its instance while neither mesh is split differently, so an edit to one place does not weld every seam again. */
	@Test
	fun aGlueIsUsedAgainUntilItsMeshesAreSplitDifferently() {
		val model = puppet(listOf(halving(1)), listOf(halving(1)))
		val before = model.applied()
		val moved = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == left) drawable(left, FloatArray(8) { component -> leftPositions[component] + 1f }, chain, drawable.modifiers) else drawable })
		val afterMove = moved.applied(before)

		assertNotSame(before.model.drawables.first(), afterMove.model.drawables.first(), "the mesh itself is split again")
		assertSame(before.model.glues, afterMove.model.glues)

		val split = puppet(listOf(halving(2)), listOf(halving(1)), glue = model.glues.single()).applied(afterMove)
		assertEquals(listOf(UnevenSeam(left, right)), split.unevenSeams)
		assertEquals(listOf(UnevenSeam(left, right)), puppet(listOf(halving(2)), listOf(halving(1)), glue = model.glues.single()).applied(split).unevenSeams, "a seam that is used again is reported again")

		val loosened = model.copy(glues = listOf(seam.copy(intensity = 0f))).applied(before)
		assertEquals(0f to 5, loosened.model.glues.single().let { glue -> glue.intensity to glue.pairs.size }, "an edited glue is worked out again")
	}

	/** Glues on meshes that gained no midpoint are the authored list itself. */
	@Test
	fun gluesNothingTouchesStayTheSameList() {
		val model = puppet(listOf(appending), emptyList())

		assertSame(model.glues, model.applied().model.glues)
	}
}