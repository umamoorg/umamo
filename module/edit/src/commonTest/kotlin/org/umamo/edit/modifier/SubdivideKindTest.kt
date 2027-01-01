package org.umamo.edit.modifier

import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.NO_LOOSE_EDGES
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.modifier.ModifierInput
import org.umamo.runtime.modifier.ModifierResult
import org.umamo.runtime.modifier.ModifierValue
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests what Subdivide makes of one mesh: its triangles and edges, the data of every midpoint, and when it refuses.
 *
 * The fixture is a strip of two triangles, v0 (0,0), v1 (8,0), v2 (0,8), v3 (8,8).  Its midpoints in order are v4 on
 * 0-1, v5 on 1-2, v6 on 0-2, v7 on 1-3, and v8 on 2-3.
 */
class SubdivideKindTest {
	private val keyed = ParameterId("Keyed")
	private val boneA = DeformerId("A")
	private val boneB = DeformerId("B")
	private val stripPositions = floatArrayOf(0f, 0f, 8f, 0f, 0f, 8f, 8f, 8f)
	private val stripIndices = intArrayOf(0, 1, 2, 1, 3, 2)

	/** The two vertices each of the strip's midpoints lies between, from v4 on. */
	private val stripEnds = listOf(0 to 1, 1 to 2, 0 to 2, 1 to 3, 2 to 3)

	private fun geometryOf(mesh: DrawableMesh, skin: SkinBinding? = null): DrawableGeometry = DrawableGeometry(mesh, geometryGrid = null, blendShapes = emptyList(), skin = skin)

	private fun strip(looseEdges: IntArray = NO_LOOSE_EDGES, indices: IntArray = stripIndices): DrawableMesh =
		DrawableMesh.withLocalEqualToCanvas(stripPositions, FloatArray(8) { component -> stripPositions[component] / 8f }, indices, looseEdges)

	private fun resultOf(geometry: DrawableGeometry, levels: Int, restsOf: (DeformerId) -> FloatArray? = { null }): ModifierResult =
		subdivideKind.modify(ModifierInput(geometry, mapOf(subdivideLevels.name to ModifierValue.Number(levels.toDouble())), restsOf))

	private fun subdivide(geometry: DrawableGeometry, levels: Int, restsOf: (DeformerId) -> FloatArray? = { null }): DrawableGeometry =
		assertIs<ModifierResult.Modified>(resultOf(geometry, levels, restsOf)).geometry

	/** Asserts that [values] starts with [given] and that each midpoint's pair is halfway between its two ends'. */
	private fun assertHalfway(given: FloatArray, values: FloatArray, message: String) {
		val midpoints = stripEnds.flatMap { (low, high) -> listOf((given[low * 2] + given[high * 2]) / 2f, (given[low * 2 + 1] + given[high * 2 + 1]) / 2f) }

		assertContentEquals(given + midpoints.toFloatArray(), values, message)
	}

	private fun doubledArea(mesh: DrawableMesh, triangle: Int): Float {
		val (first, second, third) = List(3) { corner -> mesh.indices[triangle * 3 + corner] }
		val positions = mesh.positions

		return (positions[second * 2] - positions[first * 2]) * (positions[third * 2 + 1] - positions[first * 2 + 1]) -
			(positions[second * 2 + 1] - positions[first * 2 + 1]) * (positions[third * 2] - positions[first * 2])
	}

	/** Each triangle becomes four in its own place, and the edge the two share gets one midpoint. */
	@Test
	fun aTriangleBecomesFourWhereItWas() {
		val mesh = subdivide(geometryOf(strip()), levels = 1).mesh
		val fromFirst = intArrayOf(0, 4, 6, 4, 1, 5, 6, 5, 2, 4, 5, 6)
		val fromSecond = intArrayOf(1, 7, 5, 7, 3, 8, 5, 8, 2, 7, 8, 5)

		assertContentEquals(fromFirst + fromSecond, mesh.indices)
		assertHalfway(stripPositions, mesh.positions, "the strip's own vertices come first, and each midpoint after them")
	}

	/** A second level splits what the first one made: same winding, equal sizes, no vertex twice, and the order kept. */
	@Test
	fun theSecondLevelSplitsTheFirst() {
		val given = strip()
		val mesh = subdivide(geometryOf(given), levels = 2).mesh

		assertEquals(25, mesh.vertexCount, "9 after one level, and 16 edges then")
		assertEquals(32, mesh.triangleCount)
		assertEquals(25, List(mesh.vertexCount) { vertex -> mesh.positions[vertex * 2] to mesh.positions[vertex * 2 + 1] }.toSet().size, "a shared edge is split once")
		assertContentEquals(stripPositions, mesh.positions.copyOf(8))

		for (triangle in 0 until 32) {
			assertEquals(doubledArea(given, triangle / 16) / 16f, doubledArea(mesh, triangle), "triangle $triangle")
			val centerSum = (0 until 3).sumOf { corner -> mesh.indices[triangle * 3 + corner].let { vertex -> (mesh.positions[vertex * 2] + mesh.positions[vertex * 2 + 1]).toDouble() } } / 3
			assertEquals(triangle < 16, centerSum < 8.0, "triangle $triangle is inside the one it was made from")
		}
	}

	/** The base, the default form, the texture coordinates, and every keyform and blend shape are halved along an edge. */
	@Test
	fun everyKindOfDataIsHalfwayAtAMidpoint() {
		val local = floatArrayOf(0f, 1f, 2f, 4f, 8f, 16f, 32f, 64f)
		val defaultForm = floatArrayOf(5f, 3f, 1f, 7f, 9f, 11f, 2f, 6f)
		val uvs = floatArrayOf(0.5f, 0.25f, 1f, 0f, 0f, 0.75f, 0.25f, 0.5f)
		val offsets = listOf(floatArrayOf(1f, 0f, 0f, 3f, 5f, 0f, 0f, 7f), FloatArray(8) { component -> component - 4f })
		val shape = floatArrayOf(2f, 4f, 6f, 8f, 1f, 3f, 5f, 7f)
		val given =
			DrawableGeometry(
				DrawableMesh(stripPositions, local, uvs, stripIndices, NO_LOOSE_EDGES, defaultForm),
				KeyformGrid(listOf(KeyformAxis(keyed, floatArrayOf(0f, 1f))), offsets.mapIndexed { key, deltas -> KeyformCell(intArrayOf(key), MeshDeltaForm(deltas)) }),
				listOf(BlendShapeBinding(ParameterId("Blended"), floatArrayOf(0f, 1f), neutralIndex = 0, forms = listOf(null, MeshForm(shape, drawOrder = 3f, opacity = 0.5f)))),
				skin = null,
			)
		val subdivided = subdivide(given, levels = 1)
		val grid = assertNotNull(subdivided.geometryGrid)
		val blendShape = subdivided.blendShapes.single()
		val form = assertNotNull(blendShape.forms[1])

		assertHalfway(stripPositions, subdivided.mesh.positions, "canvas positions")
		assertHalfway(local, subdivided.mesh.localPositions, "the base")
		assertHalfway(defaultForm, subdivided.mesh.defaultPositions, "the default form")
		assertHalfway(uvs, subdivided.mesh.uvs, "texture coordinates")
		assertEquals(2, grid.cells.size)
		grid.cells.forEachIndexed { key, cell -> assertHalfway(offsets[key], cell.form.positionDeltas, "keyform $key") }
		assertNull(blendShape.forms[0], "the neutral key still has no form")
		assertHalfway(shape, form.positionDeltas, "the blend shape")
		assertEquals(3f to 0.5f, form.drawOrder to form.opacity, "what a form holds besides offsets is kept")
	}

	/** A mesh whose base is its canvas positions, at its default form, still shares one array for all three. */
	@Test
	fun sharedPositionsStayShared() {
		val mesh = subdivide(geometryOf(strip()), levels = 2).mesh

		assertSame(mesh.positions, mesh.localPositions)
		assertSame(mesh.positions, mesh.defaultPositions)
	}

	/** An edge of no face is split like any other, beside faces or in a mesh that has none. */
	@Test
	fun looseEdgesAreSplit() {
		val beside = subdivide(geometryOf(strip(looseEdges = intArrayOf(0, 3))), levels = 1).mesh
		val alone = subdivide(geometryOf(strip(looseEdges = intArrayOf(0, 3), indices = IntArray(0))), levels = 2).mesh

		assertContentEquals(intArrayOf(0, 9, 3, 9), beside.looseEdges, "the loose edge's midpoint comes after the faces'")
		assertEquals(4f to 4f, beside.positions[18] to beside.positions[19])
		assertEquals(24, beside.indices.size)
		assertContentEquals(intArrayOf(0, 5, 4, 5, 3, 6, 4, 6), alone.looseEdges)
		assertContentEquals(stripPositions + floatArrayOf(4f, 4f, 2f, 2f, 6f, 6f), alone.positions)
		assertEquals(0, alone.indices.size)
	}

	/** Every new vertex names the two it lies between, across levels, which is what glues it along a seam. */
	@Test
	fun everyMidpointNamesItsEnds() {
		val result = assertIs<ModifierResult.Modified>(resultOf(geometryOf(strip(looseEdges = intArrayOf(0, 3))), levels = 2))
		val positions = result.geometry.mesh.positions
		val firstLevel = stripEnds.flatMap { (low, high) -> listOf(low, high) } + listOf(0, 3)

		assertEquals(firstLevel, result.midpointEnds.take(12), "the first level's, in the order of its vertices")
		assertEquals(positions.size - stripPositions.size, result.midpointEnds.size)

		for (added in 0 until result.midpointEnds.size / 2) {
			val vertex = 4 + added
			val (low, high) = result.midpointEnds[added * 2] to result.midpointEnds[added * 2 + 1]

			for (component in 0..1) {
				assertEquals((positions[low * 2 + component] + positions[high * 2 + component]) / 2f, positions[vertex * 2 + component], "vertex $vertex between $low and $high")
			}
		}
	}

	/** A mesh with no edge to split comes back as the same instance, so nothing counts as changed. */
	@Test
	fun aMeshWithNoEdgesIsHandedBack() {
		val given = geometryOf(strip(indices = IntArray(0)))

		assertSame(given, subdivide(given, levels = 4))
	}

	/** Bone A alone holds v0, v1, and v2, and bone B alone holds v3, so 1-3 and 2-3 are the edges that join the two. */
	private val joint =
		SkinBinding(
			listOf(
				SkinInfluence(boneA, intArrayOf(0, 1, 2), floatArrayOf(1f, 1f, 1f), floatArrayOf(100f, 0f, 110f, 0f, 120f, 0f)),
				SkinInfluence(boneB, intArrayOf(3), floatArrayOf(1f), floatArrayOf(230f, 0f)),
			),
		)

	/** Where each of the strip's vertices rests under a bone: x is 100 or 200, and 10 more per vertex index. */
	private fun rests(asked: MutableList<DeformerId> = ArrayList()): (DeformerId) -> FloatArray? =
		{ deformerId ->
			asked.add(deformerId)
			FloatArray(8) { component -> if (component % 2 == 0) (if (deformerId == boneA) 100f else 200f) + 10f * (component / 2) else 0f }
		}

	/** A bone's weight and where a vertex rests under it, or null for a vertex it does not hold. */
	private fun SkinBinding.weightAndRest(deformerId: DeformerId, vertex: Int): Pair<Float, Float>? {
		val influence = influences.single { candidate -> candidate.deformerId == deformerId }
		val member = influence.vertices.indexOf(vertex)

		return if (member < 0) null else influence.weights[member] to influence.restPositions[member * 2]
	}

	/** A midpoint on a joint has half of each bone, resting under both halfway between its ends. */
	@Test
	fun weightsBlendAcrossAJoint() {
		val asked = ArrayList<DeformerId>()
		val skin = assertNotNull(subdivide(geometryOf(strip(), joint), levels = 1, rests(asked)).skin)

		assertEquals(1f to 105f, skin.weightAndRest(boneA, 4), "0-1 is bone A's alone")
		assertNull(skin.weightAndRest(boneB, 4))
		assertEquals(0.5f to 120f, skin.weightAndRest(boneA, 7), "1-3, between 110 and 130")
		assertEquals(0.5f to 220f, skin.weightAndRest(boneB, 7), "1-3, between 210 and 230")
		assertEquals(listOf(boneA, boneB), asked.sortedBy { deformerId -> deformerId.raw }, "each bone is measured once")
	}

	/** At the second level a midpoint joins a bone that neither of its ends was weighted to before the first. */
	@Test
	fun weightsBlendAcrossAJointAtTheSecondLevel() {
		val asked = ArrayList<DeformerId>()
		val subdivided = subdivide(geometryOf(strip(), joint), levels = 2, rests(asked))
		val skin = assertNotNull(subdivided.skin)
		// Halfway between v5 (1-2) and v7 (1-3).
		val between = (9 until 25).single { vertex -> subdivided.mesh.positions[vertex * 2] == 6f && subdivided.mesh.positions[vertex * 2 + 1] == 4f }

		assertEquals(0.75f to 117.5f, skin.weightAndRest(boneA, between), "between 115 at weight 1 and 120 at a half")
		assertEquals(0.25f to 217.5f, skin.weightAndRest(boneB, between), "v5 rests at 215 under bone B, which does not hold it")
		assertEquals(listOf(boneA, boneB), asked.sortedBy { deformerId -> deformerId.raw }, "the second level measures nothing again")
	}

	/** An edge that joins two bones needs a rest under each.  Without one the mesh is refused whole, and with no such edge nothing is asked. */
	@Test
	fun aJointWithNoRestIsRefused() {
		val outOfReach = rests().let { known -> { deformerId: DeformerId -> known(deformerId)?.also { positions -> positions[6] = Float.NaN } } }
		val oneBone = SkinBinding(listOf(SkinInfluence(boneA, intArrayOf(0, 1, 2, 3), FloatArray(4) { 1f }, stripPositions)))

		for (restsOf in listOf<(DeformerId) -> FloatArray?>({ null }, { FloatArray(6) }, outOfReach)) {
			val refused = assertIs<ModifierResult.Refused>(resultOf(geometryOf(strip(), joint), levels = 2, restsOf))

			assertEquals("notice.modifier.subdivide.outOfReach", refused.messageKey)
		}

		assertIs<ModifierResult.Modified>(resultOf(geometryOf(strip(), oneBone), levels = 2) { error("no edge joins two bones") })
	}

	/** The limit is the most vertices a result may have, and a mesh past it gets no level at all. */
	@Test
	fun aMeshPastTheLimitIsRefused() {
		assertEquals(2, subdivisionLevels(strip(), levelCount = 2, vertexLimit = 25)?.size)
		assertNull(subdivisionLevels(strip(), levelCount = 2, vertexLimit = 24))

		// 51 by 51 vertices: 161,000 or so after three levels, and past the limit after four.
		val side = 51
		val positions = FloatArray(side * side * 2) { component -> if (component % 2 == 0) (component / 2 % side).toFloat() else (component / 2 / side).toFloat() }
		val cells = (0 until side - 1).flatMap { row -> (0 until side - 1).map { column -> row * side + column } }
		val indices = cells.flatMap { corner -> listOf(corner, corner + 1, corner + side, corner + 1, corner + side + 1, corner + side) }.toIntArray()
		val refused = assertIs<ModifierResult.Refused>(resultOf(geometryOf(DrawableMesh.withLocalEqualToCanvas(positions, positions, indices)), levels = 4))

		assertEquals("notice.modifier.subdivide.tooManyVertices", refused.messageKey)
		assertEquals(listOf(SUBDIVIDE_VERTEX_LIMIT.toString()), refused.arguments)
	}

	/** The count a mesh is refused by is the one splitting it gives, at every level and with edges of no face. */
	@Test
	fun theVertexCountIsKnownBeforeAnythingIsSplit() {
		for (mesh in listOf(strip(), strip(looseEdges = intArrayOf(0, 3)))) {
			for (levels in 1..4) {
				assertEquals(subdivide(geometryOf(mesh), levels).mesh.vertexCount.toLong(), subdividedVertexCount(mesh, levels), "$levels levels")
			}
		}
	}

	/** The meshes of one Subdivide count together, and one that is too large to split counts as it stays. */
	@Test
	fun tooManyVerticesTogetherAreRefused() {
		val meshes = listOf(strip(), strip())

		assertNull(refusalOfTotal(meshes, levelCount = 2, vertexLimit = 50))
		assertEquals(listOf("49"), refusalOfTotal(meshes, levelCount = 2, vertexLimit = 49)?.arguments)

		// Every triangle has corners of its own, so one level turns 3 vertices into 6.
		val large = DrawableMesh.withLocalEqualToCanvas(FloatArray(SUBDIVIDE_VERTEX_LIMIT + 2), FloatArray(SUBDIVIDE_VERTEX_LIMIT + 2), IntArray((SUBDIVIDE_VERTEX_LIMIT + 2) / 2) { corner -> corner })
		assertNull(refusalOfTotal(listOf(large), levelCount = 1, vertexLimit = large.vertexCount))
		assertNotNull(refusalOfTotal(listOf(large), levelCount = 1, vertexLimit = large.vertexCount - 1))

		val refused = assertNotNull(assertNotNull(subdivideKind.refusal)(List(200_000) { strip() }, mapOf(subdivideLevels.name to ModifierValue.Number(2.0))))
		assertEquals("notice.modifier.subdivide.tooManyVerticesTogether", refused.messageKey)
		assertEquals(listOf("3000000"), refused.arguments)
	}

	/** Two runs over one mesh agree, since what was split is compared and glued by vertex index. */
	@Test
	fun twoRunsAgree() {
		val given = geometryOf(strip(looseEdges = intArrayOf(0, 3)), joint)
		val (first, second) = List(2) { subdivide(given, levels = 3, rests()) }

		assertContentEquals(first.mesh.indices, second.mesh.indices)
		assertContentEquals(first.mesh.looseEdges, second.mesh.looseEdges)
		assertContentEquals(first.mesh.positions, second.mesh.positions)
		assertTrue(assertNotNull(first.skin).influences.zip(assertNotNull(second.skin).influences).all { (one, other) -> one.vertices.contentEquals(other.vertices) && one.weights.contentEquals(other.weights) })
	}
}