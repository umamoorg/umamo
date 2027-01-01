package org.umamo.render.eval

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.geometry
import org.umamo.runtime.model.withGeometry
import org.umamo.runtime.modifier.NOT_A_MIDPOINT
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests that midpoints are placed where the default pose draws the middle of their edges, under bent warps, under weights,
 * and beside glue.
 *
 * The warp's lattice has three rows of two points, 100 apart, with the middle row pushed 40 along x.
 */
class MidpointPlacementTest {
	private val parameter = ParameterId("P")
	private val warp = DeformerId("warp")
	private val art = DrawableId("art")
	private val other = DrawableId("other")

	/** One midpoint on each side of a triangle, then one between the first two of those. */
	private val ends = intArrayOf(0, 1, 1, 2, 0, 2, 3, 4)

	/** A triangle in the warp's coordinates, each side of which crosses the middle row or lies within one half. */
	private val triangle = floatArrayOf(0.1f, 0.1f, 0.9f, 0.9f, 0.2f, 0.8f)

	private val bent = floatArrayOf(0f, 0f, 100f, 0f, 40f, 100f, 140f, 100f, 0f, 200f, 100f, 200f)
	private val straight = FloatArray(12) { component -> if (component in 4..7 && component % 2 == 0) bent[component] - 40f else bent[component] }

	private fun warpOf(points: FloatArray): Deformer.Warp =
		Deformer.Warp(warp, "warp", null, null, rows = 2, columns = 1, isQuadTransform = true, geometryGrid = KeyformGrid(listOf(KeyformAxis(parameter, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(points)))))

	private fun drawable(id: DrawableId, parent: DeformerId?, mesh: DrawableMesh, opacity: Float = 1f): Drawable =
		Drawable(id, id.raw, parent, BlendMode.Normal, maskedBy = emptyList(), mesh = mesh, geometryGrid = null, opacity = opacity)

	private fun meshOf(local: FloatArray, default: FloatArray = local): DrawableMesh = DrawableMesh(FloatArray(local.size) { component -> component * 10f }, local, FloatArray(local.size), IntArray(0), defaultPositions = default)

	private fun puppet(drawables: List<Drawable>, points: FloatArray = bent, glues: List<Glue> = emptyList()): PuppetModel =
		PuppetModel(listOf(Parameter(parameter, "P", 0f, 1f, 0f)), parts = emptyList(), deformers = listOf(warpOf(points)), drawables = drawables, rootChildren = emptyList(), rootPartId = null, glues = glues)

	/** These values with the average of each pair of [ends] after them. */
	private fun FloatArray.withMiddles(ends: IntArray = this@MidpointPlacementTest.ends): FloatArray {
		val values = toMutableList()

		for ((low, high) in ends.toList().chunked(2)) {
			(0..1).forEach { axis -> values.add((values[low * 2 + axis] + values[high * 2 + axis]) / 2f) }
		}

		return values.toFloatArray()
	}

	/** A drawable's mesh with a vertex halfway between each pair of [ends] in all it stores.  Weights are left alone. */
	private fun Drawable.split(): DrawableGeometry {
		val given = assertNotNull(geometry())
		val local = given.mesh.localPositions.withMiddles()

		return given.copy(
			mesh =
				DrawableMesh(
					if (given.mesh.positions === given.mesh.localPositions) local else given.mesh.positions.withMiddles(),
					local,
					given.mesh.uvs.withMiddles(),
					IntArray(0),
					defaultPositions = if (given.mesh.isAtDefaultForm) local else given.mesh.defaultPositions.withMiddles(),
				),
			geometryGrid = given.geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(cell.form.positionDeltas.withMiddles())) }) },
		)
	}

	private fun worldOf(model: PuppetModel, pose: Map<ParameterId, Float> = emptyMap()): Map<DrawableId, FloatArray> = CpuDeformationEvaluator().evaluate(model, pose).worldPositions

	/** Asserts that the default pose draws every midpoint in the middle of its edge, and the other vertices where they were. */
	private fun assertStays(before: FloatArray, after: FloatArray, message: String = "") {
		assertContentEquals(before, after.copyOf(before.size), message)
		val middles = before.withMiddles()

		for (vertex in before.size / 2 until after.size / 2) {
			val distance = hypot(after[vertex * 2] - middles[vertex * 2], after[vertex * 2 + 1] - middles[vertex * 2 + 1])
			assertTrue(distance <= 0.06f, "$message vertex $vertex is $distance off its edge")
		}
	}

	private fun Drawable.placed(points: FloatArray = bent): Drawable = withGeometry(placeMidpointsAtRest(puppet(listOf(this), points), id, split(), ends))

	@Test
	fun underABentWarpMidpointsGoOntoTheirEdges() {
		val authored = drawable(art, warp, meshOf(triangle))
		val halfway = authored.withGeometry(authored.split())
		val before = worldOf(puppet(listOf(authored))).getValue(art)
		val placed = authored.placed()
		val mesh = assertNotNull(placed.mesh)

		assertTrue(abs(worldOf(puppet(listOf(halfway))).getValue(art)[6] - before.withMiddles()[6]) > 10f, "probe sanity: halfway in the warp is beside the edge")
		assertStays(before, worldOf(puppet(listOf(placed))).getValue(art))
		assertContentEquals(halfway.mesh?.positions, mesh.positions, "the canvas mesh is not in the warp's space")
		assertSame(mesh.localPositions, mesh.defaultPositions, "a mesh at its default form stays at it")
	}

	/** Keyed offsets and the default form are measured in the same space, so the offsets stay and the default form goes along. */
	@Test
	fun theOffsetsStayAndTheDefaultFormGoesAlong() {
		val offsets = KeyformGrid(listOf(KeyformAxis(parameter, floatArrayOf(0f, 1f))), listOf(floatArrayOf(0.05f, 0f, -0.1f, 0f, 0f, 0.1f), FloatArray(6)).mapIndexed { key, deltas -> KeyformCell(intArrayOf(key), MeshDeltaForm(deltas)) })
		val authored = drawable(art, warp, meshOf(triangle, default = FloatArray(6) { component -> component / 10f })).copy(geometryGrid = offsets)
		val split = authored.split()
		val placed = authored.withGeometry(placeMidpointsAtRest(puppet(listOf(authored)), art, split, ends))
		val mesh = assertNotNull(placed.mesh)

		assertStays(worldOf(puppet(listOf(authored))).getValue(art), worldOf(puppet(listOf(placed))).getValue(art))
		assertSame(split.geometryGrid, placed.geometryGrid)

		for (component in 0 until 14) {
			assertEquals(mesh.localPositions[component] - split.mesh.localPositions[component], mesh.defaultPositions[component] - split.mesh.defaultPositions[component], 1e-6f, "component $component")
		}
	}

	@Test
	fun aMeshThatIsInPlaceIsHandedBack() {
		for ((name, authored, points) in listOf(Triple("a flat warp", drawable(art, warp, meshOf(triangle)), straight), Triple("no deformer", drawable(art, null, meshOf(triangle)), bent))) {
			val split = authored.split()

			assertSame(split, placeMidpointsAtRest(puppet(listOf(authored), points), art, split, ends), name)
		}
	}

	/** A mesh that fades in at another pose is placed too: its warp is as bent there as here. */
	@Test
	fun aMeshThatIsNotSeenIsPlaced() {
		val authored = drawable(art, warp, meshOf(triangle), opacity = 0f)

		assertStays(worldOf(puppet(listOf(authored))).getValue(art), worldOf(puppet(listOf(authored.placed()))).getValue(art))
	}

	/** A warp squashed onto a line has no one place for a point on it, so the midpoints stay halfway. */
	@Test
	fun aWarpThatCannotReachThePlaceLeavesThemHalfway() {
		val squashed = FloatArray(12) { component -> if (component % 2 == 0) 0f else bent[component] + if (component in 4..7) 30f else 0f }
		val authored = drawable(art, warp, meshOf(triangle))

		assertContentEquals(authored.split().mesh.localPositions, assertNotNull(authored.placed(squashed).mesh).localPositions)
	}

	/** An added vertex with no ends stays where its modifier put it. */
	@Test
	fun aVertexThatIsNoMidpointStays() {
		val authored = drawable(art, warp, meshOf(triangle))
		val given = authored.split()
		val withOneMore = given.copy(mesh = meshOf(given.mesh.localPositions + floatArrayOf(0.5f, 0.6f)))
		val placed = placeMidpointsAtRest(puppet(listOf(authored)), art, withOneMore, ends + intArrayOf(NOT_A_MIDPOINT, NOT_A_MIDPOINT)).mesh.localPositions

		assertEquals(listOf(0.5f, 0.6f), placed.takeLast(2))
		assertFalse(placed.contentEquals(withOneMore.mesh.localPositions), "probe sanity: the others were placed")
	}

	/** A midpoint is drawn from every space it has weight in, so it is moved in each. */
	@Test
	fun weightedMidpointsArePlacedInEverySpace() {
		val members = intArrayOf(0, 1)
		val mesh = DrawableMesh.withLocalEqualToCanvas(worldToCanvas(triangle), FloatArray(6), IntArray(0))
		val authored = drawable(art, null, mesh).copy(skin = SkinBinding(listOf(SkinInfluence(warp, members, floatArrayOf(1f, 0.5f), triangle.copyOf(4)))))
		val split =
			authored.split().copy(
				skin =
					SkinBinding(
						listOf(
							// Of the midpoints, only the ones on sides with an end that has weight have any.
							SkinInfluence(warp, intArrayOf(0, 1, 3, 4, 5, 6), floatArrayOf(1f, 0.5f, 0.75f, 0.25f, 0.5f, 0.5f), triangle.withMiddles().let { rests -> rests.copyOf(4) + rests.copyOfRange(6, 14) }),
						),
					),
			)
		val placed = placeMidpointsAtRest(puppet(listOf(authored)), art, split, ends)
		val drawn = worldOf(puppet(listOf(authored.withGeometry(placed)))).getValue(art)

		assertStays(worldOf(puppet(listOf(authored))).getValue(art), drawn)
		assertContentEquals(split.skin?.influences?.single()?.weights, placed.skin?.influences?.single()?.weights)
		assertFalse(split.skin?.influences?.single()?.restPositions.contentEquals(placed.skin?.influences?.single()?.restPositions))
	}

	/** Where the bent warp puts points, as canvas positions of a mesh with no deformer. */
	private fun worldToCanvas(local: FloatArray): FloatArray = assertNotNull(parentSpaceAt(puppet(emptyList()), warp)).localToWorld(local).also { world -> (1 until world.size step 2).forEach { component -> world[component] = -world[component] } }

	// Glue.

	private val left = floatArrayOf(0f, 0f, 50f, 50f, 0f, 100f)
	private val right = floatArrayOf(80f, 0f, 90f, 60f, 200f, 100f)

	private fun rootMesh(positions: FloatArray): DrawableMesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), IntArray(0))

	/** Where the default pose draws two glued meshes before they are split, with their midpoints halfway, and with them placed. */
	private class GluedPlaces(val before: Map<DrawableId, FloatArray>, val halfway: Map<DrawableId, FloatArray>, val after: Map<DrawableId, FloatArray>, val moved: Set<DrawableId>)

	/** Places both meshes of a glue, the glue carried onto the midpoint between its two pairs when [isCarried]. */
	private fun placedWithGlue(pairs: List<GluePair>, isCarried: Boolean, rightOpacity: Float = 1f): GluedPlaces {
		val authored = listOf(drawable(art, null, rootMesh(left)), drawable(other, null, rootMesh(right), rightOpacity))
		val between = GluePair(3, 3, (pairs[0].weightA + pairs[1].weightA) / 2f, (pairs[0].weightB + pairs[1].weightB) / 2f)
		val splitModel = puppet(authored.map { drawable -> drawable.withGeometry(drawable.split()) }, glues = listOf(Glue(art, other, if (isCarried) pairs + between else pairs)))
		val placed = placeGluedMidpointsAtRest(splitModel, mapOf(art to ends, other to ends))

		for (geometry in placed.values) {
			assertSame(geometry.mesh.localPositions, geometry.mesh.positions, "a mesh with no deformer keeps one array for both")
		}

		return GluedPlaces(
			worldOf(puppet(authored, glues = listOf(Glue(art, other, pairs)))),
			worldOf(splitModel),
			worldOf(splitModel.copy(drawables = splitModel.drawables.map { drawable -> placed[drawable.id]?.let { geometry -> drawable.withGeometry(geometry) } ?: drawable })),
			placed.keys,
		)
	}

	/** Glue that closes its seam, closes it in part, pulls one side alone, and pulls its ends by different weights. */
	@Test
	fun gluePullsAMidpointLikeItsEnds() {
		val cases =
			mapOf(
				"closed" to listOf(GluePair(0, 0, 0.5f, 0.5f), GluePair(1, 1, 0.5f, 0.5f)),
				"closed, by other weights at each end" to listOf(GluePair(0, 0, 1f, 0f), GluePair(1, 1, 0.25f, 0.75f)),
				"closed in part" to listOf(GluePair(0, 0, 0.25f, 0.25f), GluePair(1, 1, 0.5f, 0.1f)),
				"one side alone" to listOf(GluePair(0, 0, 0.5f, 0f), GluePair(1, 1, 0.9f, 0f)),
			)

		for ((name, pairs) in cases) {
			for (isCarried in listOf(true, false)) {
				val places = placedWithGlue(pairs, isCarried)

				assertStays(places.before.getValue(art), places.after.getValue(art), "$name, midpoint glued: $isCarried, left:")
				assertStays(places.before.getValue(other), places.after.getValue(other), "$name, midpoint glued: $isCarried, right:")
			}
		}
	}

	/** A mesh the default pose hides keeps its midpoints, and the one it is glued to is placed all the same. */
	@Test
	fun aHiddenMeshIsNotPulled() {
		val places = placedWithGlue(listOf(GluePair(0, 0, 0.5f, 0.5f), GluePair(1, 1, 0.25f, 0.5f)), isCarried = false, rightOpacity = 0f)

		assertEquals(setOf(art), places.moved)
		assertStays(places.before.getValue(art), places.after.getValue(art))
	}

	/** Glue that pulls two vertices past each other has no place that settles, and looking for one never makes it worse. */
	@Test
	fun glueThatPullsTooFarIsNotMadeWorse() {
		val places = placedWithGlue(listOf(GluePair(0, 0, 1f, 1f), GluePair(1, 1, 0.5f, 1f)), isCarried = true)

		/** The furthest any midpoint is from the middle of its edge. */
		fun furthest(drawn: Map<DrawableId, FloatArray>): Float =
			drawn.maxOf { (drawableId, world) ->
				val middles = places.before.getValue(drawableId).withMiddles()
				(3 until 7).maxOf { vertex -> hypot(world[vertex * 2] - middles[vertex * 2], world[vertex * 2 + 1] - middles[vertex * 2 + 1]) }
			}

		assertTrue(furthest(places.halfway) > 1f, "probe sanity: the glue moves the midpoints off their edges")
		assertTrue(furthest(places.after) <= furthest(places.halfway), "${furthest(places.after)} after ${furthest(places.halfway)}")
	}
}