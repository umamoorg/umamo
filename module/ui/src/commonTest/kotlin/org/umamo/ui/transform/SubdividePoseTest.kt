package org.umamo.ui.transform

import org.umamo.edit.modifier.subdivideKind
import org.umamo.edit.modifier.subdivideLevels
import org.umamo.edit.modifier.umamoModifierKinds
import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindRegistry
import org.umamo.runtime.modifier.ModifierUse
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier
import org.umamo.runtime.modifier.RestPose
import org.umamo.runtime.modifier.withModifiersApplied
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Tests where a subdivided mesh is drawn, on [SkinTestRig] with Subdivide on its warp and on its upper bone. */
class SubdividePoseTest {
	private val tolerance = 2e-3f

	/** The ends of the vertices the last [subdivided] added to each drawable. */
	private val endsById = HashMap<DrawableId, IntArray>()

	/** The app's answers for the default pose, keeping the ends they are asked about. */
	private val restPose =
		object : RestPose by EvaluatedRestPose {
			override fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry {
				endsById[drawableId] = midpointEnds

				return EvaluatedRestPose.placeMidpoints(model, drawableId, split, midpointEnds)
			}
		}

	/** Calls [visit] with each vertex the last [subdivided] added to a drawable, and its two ends. */
	private fun forEachMidpoint(drawableId: DrawableId, firstAdded: Int, visit: (Int, Int, Int) -> Unit) {
		endsById.getValue(drawableId).toList().chunked(2).forEachIndexed { added, (low, high) -> visit(firstAdded + added, low, high) }
	}

	/** The rig with every stack applied.  Between them the warp and the upper bone hold all four drawables. */
	private fun subdivided(model: PuppetModel, levels: Int): PuppetModel {
		val registry = ModifierKindRegistry()
		umamoModifierKinds.forEach { kind -> registry.register(kind) }
		val modifiers = listOf(ObjectModifier(ModifierId("only"), subdivideKind.id, "Subdivide", settings = mapOf(subdivideLevels.name to ModifierValue.Number(levels.toDouble()))))
		val stacked =
			model.copy(
				deformers =
					model.deformers.map { deformer ->
						when {
							deformer is Deformer.Warp -> deformer.copy(modifiers = modifiers)
							deformer is Deformer.Rotation && deformer.id == SkinTestRig.upper -> deformer.copy(modifiers = modifiers)
							else -> deformer
						}
					},
			)
		val applied = stacked.withModifiersApplied(registry.kinds, ModifierUse.Viewport, restPose)

		assertEquals(emptyList(), applied.problems)

		for (drawable in model.drawables) {
			assertTrue(vertexCountOf(applied.model, drawable.id) > vertexCountOf(model, drawable.id), "${drawable.id} is subdivided")
		}

		return applied.model
	}

	private fun vertexCountOf(model: PuppetModel, drawableId: DrawableId): Int = assertNotNull(model.meshOf(drawableId)).vertexCount

	/** How far vertex [midpoint] is from the middle of the straight line between [low] and [high]. */
	private fun FloatArray.distanceFromMiddle(midpoint: Int, low: Int, high: Int): Float =
		hypot(this[midpoint * 2] - (this[low * 2] + this[high * 2]) / 2f, this[midpoint * 2 + 1] - (this[low * 2 + 1] + this[high * 2 + 1]) / 2f)

	/** Subdividing adds vertices and moves none of the rigger's own, whatever holds the mesh. */
	@Test
	fun theRiggersVerticesStayWhereTheyAre() {
		val model = SkinTestRig.model()

		for (levels in 1..2) {
			val dense = subdivided(model, levels)

			for (drawable in model.drawables) {
				for (pose in SkinTestRig.poses) {
					val expected = SkinTestRig.worldOf(model, drawable.id, pose)

					assertContentEquals(expected, SkinTestRig.worldOf(dense, drawable.id, pose).copyOf(expected.size), "${drawable.id} after $levels at $pose")
				}
			}
		}
	}

	/** A bone moves a mesh as one piece, so a midpoint stays in the middle of its edge, keyed offsets included. */
	@Test
	fun underABoneMidpointsStayOnTheirEdges() {
		val dense = subdivided(SkinTestRig.model(), levels = 1)

		for (drawableId in listOf(SkinTestRig.upperShare, SkinTestRig.lowerShare)) {
			for (pose in SkinTestRig.poses) {
				val world = SkinTestRig.worldOf(dense, drawableId, pose)

				for ((midpoint, ends) in mapOf(3 to (0 to 1), 4 to (1 to 2), 5 to (0 to 2))) {
					assertTrue(world.distanceFromMiddle(midpoint, ends.first, ends.second) <= tolerance, "$drawableId vertex $midpoint at $pose")
				}
			}
		}
	}

	/** No art moves at the default pose, whatever holds the mesh: the rigger left it straight between two vertices, and it stays so. */
	@Test
	fun nothingMovesAtTheDefaultPose() {
		for ((name, model) in mapOf("the rig" to SkinTestRig.model(), "a bent warp" to withBentCage(SkinTestRig.model()))) {
			for (levels in 1..2) {
				val dense = subdivided(model, levels)

				for (drawable in model.drawables) {
					val mesh = assertNotNull(drawable.mesh)
					val world = SkinTestRig.worldOf(dense, drawable.id, emptyMap())

					forEachMidpoint(drawable.id, mesh.vertexCount) { vertex, low, high ->
						assertTrue(world.distanceFromMiddle(vertex, low, high) <= 0.1f, "$name, ${drawable.id} after $levels: vertex $vertex is ${world.distanceFromMiddle(vertex, low, high)} off its edge")
					}
				}
			}
		}
	}

	/** The rig with more rows in its cage, the middle one pushed down with the turn, so the cage is half bent at the default pose. */
	private fun withBentCage(rig: PuppetModel): PuppetModel {
		val straight = FloatArray(18) { component -> if (component % 2 == 0) component / 2 % 3 * 100f else component / 6 * 100f }
		// The middle row is pushed 40 down.
		val bent = FloatArray(18) { component -> straight[component] + if (component in 6..11 && component % 2 == 1) 40f else 0f }

		return rig.copy(
			deformers =
				rig.deformers.map { deformer ->
					if (deformer is Deformer.Warp) {
						deformer.copy(
							rows = 2,
							columns = 2,
							geometryGrid =
								KeyformGrid(
									listOf(KeyformAxis(SkinTestRig.turn, floatArrayOf(-1f, 1f))),
									listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(straight)), KeyformCell(intArrayOf(1), WarpLatticeForm(bent))),
								),
						)
					} else {
						deformer
					}
				},
			drawables = rig.drawables.map { drawable -> if (drawable.id == SkinTestRig.parentShare) drawable.copy(geometryGrid = null) else drawable },
		)
	}

	/** As a warp bends and straightens, a midpoint goes where the warp takes its place, and not straight between its ends. */
	@Test
	fun underABendingWarpMidpointsFollowTheWarp() {
		val model = withBentCage(SkinTestRig.model())
		val dense = subdivided(model, levels = 1)
		// Vertex 4 is on the edge 0-1, which crosses the middle row.
		val placed = assertNotNull(dense.meshOf(SkinTestRig.parentShare)).localPositions.copyOfRange(8, 10)

		for (turn in listOf(-1f, 1f)) {
			val pose = mapOf(SkinTestRig.turn to turn)
			val world = SkinTestRig.worldOf(dense, SkinTestRig.parentShare, pose)
			val followed = assertNotNull(parentSpaceAt(model, SkinTestRig.cage, pose)).localToWorld(placed)

			assertTrue(hypot(world[8] - followed[0], world[9] - followed[1]) <= tolerance, "at $pose: ${world[8]}, ${world[9]} against ${followed.toList()}")
			assertTrue(world.distanceFromMiddle(4, 0, 1) > 1f, "at $pose the midpoint is ${world.distanceFromMiddle(4, 0, 1)} off its edge")
		}
	}

	/**
	 * Two meshes glued along an edge, each on a bone of its own, meet at every new vertex of the seam, and the glue still
	 * moves the rigger's own vertices as before.
	 */
	@Test
	fun aGluedSeamStaysClosed() {
		val rig = SkinTestRig.model()
		val seam = Glue(SkinTestRig.upperShare, SkinTestRig.lowerShare, listOf(GluePair(1, 0, 0.5f, 0.5f), GluePair(2, 1, 0.25f, 0.75f)))
		val model = rig.copy(glues = listOf(seam))
		val dense = subdivided(model, levels = 2)
		val pairs = dense.glues.single().pairs

		assertEquals(2 + 1 + 2, pairs.size, "one midpoint, then two more")

		for (pose in SkinTestRig.poses) {
			val unglued = CpuDeformationEvaluator().evaluate(dense.copy(glues = emptyList()), pose).worldPositions
			val world = CpuDeformationEvaluator().evaluate(dense, pose).worldPositions
			val before = CpuDeformationEvaluator().evaluate(model, pose).worldPositions

			for (pair in pairs) {
				assertTrue(pose.isEmpty() || gap(unglued, pair) > 1f, "probe sanity: without glue, $pose opens the seam")
				assertTrue(gap(world, pair) <= tolerance, "${pair.indexA} and ${pair.indexB} are ${gap(world, pair)} apart at $pose")
			}

			for (drawableId in listOf(seam.meshA, seam.meshB)) {
				val expected = before.getValue(drawableId)
				assertContentEquals(expected, world.getValue(drawableId).copyOf(expected.size), "$drawableId at $pose")
			}
		}
	}

	/** How far apart the two vertices of a pair between the upper and the lower share are drawn. */
	private fun gap(world: Map<DrawableId, FloatArray>, pair: GluePair): Float {
		val upper = world.getValue(SkinTestRig.upperShare)
		val lower = world.getValue(SkinTestRig.lowerShare)

		return hypot(upper[pair.indexA * 2] - lower[pair.indexB * 2], upper[pair.indexA * 2 + 1] - lower[pair.indexB * 2 + 1])
	}

	/** Glue that pulls one mesh onto another at the default pose takes the midpoints beside the seam along. */
	@Test
	fun gluePullsAnEdgeWhole() {
		val rig = SkinTestRig.model()
		// The pairs rest well apart, and the glue closes three quarters of the way.
		val seam = Glue(SkinTestRig.upperShare, SkinTestRig.parentShare, listOf(GluePair(1, 2, 0.5f, 0.25f), GluePair(2, 3, 0.25f, 0.5f)))
		val model = rig.copy(glues = listOf(seam))
		val dense = subdivided(model, levels = 1)
		val before = CpuDeformationEvaluator().evaluate(model, emptyMap()).worldPositions
		val world = CpuDeformationEvaluator().evaluate(dense, emptyMap()).worldPositions

		assertEquals(3, dense.glues.single().pairs.size)

		for (drawableId in listOf(seam.meshA, seam.meshB)) {
			val mesh = assertNotNull(model.meshOf(drawableId))
			val own = before.getValue(drawableId)
			val drawn = world.getValue(drawableId)
			assertContentEquals(own, drawn.copyOf(own.size), "$drawableId")

			forEachMidpoint(drawableId, mesh.vertexCount) { vertex, low, high ->
				assertTrue(drawn.distanceFromMiddle(vertex, low, high) <= 0.1f, "$drawableId vertex $vertex is ${drawn.distanceFromMiddle(vertex, low, high)} off its edge")
			}
		}
	}
}