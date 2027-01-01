package org.umamo.ui.transform

import org.umamo.edit.modifier.subdivideKind
import org.umamo.edit.modifier.subdivideLevels
import org.umamo.edit.modifier.umamoModifierKinds
import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.model.Deformer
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
		val applied = stacked.withModifiersApplied(registry.kinds, ModifierUse.Viewport, ::vertexGroupRestsOf)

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

	/** Under a bent warp a midpoint goes where the warp takes that place, and not straight between its ends. */
	@Test
	fun underABentWarpMidpointsFollowTheWarp() {
		val straight = FloatArray(18) { component -> if (component % 2 == 0) component / 2 % 3 * 100f else component / 6 * 100f }
		// The middle row is pushed 40 down.
		val bent = FloatArray(18) { component -> straight[component] + if (component in 6..11 && component % 2 == 1) 40f else 0f }
		val rig = SkinTestRig.model()
		val model =
			rig.copy(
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
		val dense = subdivided(model, levels = 1)
		val base = assertNotNull(model.meshOf(SkinTestRig.parentShare)).localPositions
		// Vertex 4 is on the edge 0-1, which crosses the middle row.
		val between = floatArrayOf((base[0] + base[2]) / 2f, (base[1] + base[3]) / 2f)

		for ((turn, bends) in listOf(-1f to false, 1f to true)) {
			val pose = mapOf(SkinTestRig.turn to turn)
			val world = SkinTestRig.worldOf(dense, SkinTestRig.parentShare, pose)
			val followed = assertNotNull(parentSpaceAt(model, SkinTestRig.cage, pose)).localToWorld(between)

			assertTrue(hypot(world[8] - followed[0], world[9] - followed[1]) <= tolerance, "at $pose: ${world[8]}, ${world[9]} against ${followed.toList()}")
			assertEquals(bends, world.distanceFromMiddle(4, 0, 1) > 1f, "at $pose the midpoint is ${world.distanceFromMiddle(4, 0, 1)} off its edge")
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

	/** A midpoint between bones that do not share both its ends is drawn on its edge at the default pose, so a joint does not open. */
	@Test
	fun aMidpointOnAJointRestsOnItsEdge() {
		val world = SkinTestRig.worldOf(subdivided(SkinTestRig.model(), levels = 1), SkinTestRig.strip, emptyMap())

		// Vertex 0 is on the upper bone alone and vertex 1 is on both bones and the warp.  The warp's own keyform leaves
		// vertex 1 a fraction of a pixel off.
		assertTrue(world.distanceFromMiddle(4, 0, 1) < 0.5f, "${world.distanceFromMiddle(4, 0, 1)} off the edge")
	}
}