package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.weight.BindDrawable
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.BindPlaces
import org.umamo.edit.weight.WEIGHT_LIMIT_DEFAULT
import org.umamo.edit.weight.bindToBones
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.geometry.weight.WeightSegment
import org.umamo.interop.skinning.CUBISM_INFLUENCE_LIMIT
import org.umamo.interop.skinning.fitToCubism
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.skinShareWeightsOf
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** How many vertices a side the test's mesh has. */
private const val SIDE = 7

/** How many random skins are tried. */
private const val RANDOM_SKINS = 150

/** The most times over that a mesh's vertices over the limit are selected and limited before it has to be clear. */
private const val MOST_ROUNDS = 3

/**
 * Limit Total and a bind against the export: whatever the weights of a mesh either goes over whole, an export then has
 * nothing left to reduce.
 */
class LimitTotalExportTest {
	private val side = DeformerId("side")
	private val unshaped = DeformerId("unshaped")
	private val vertexCount = SIDE * SIDE
	private val triangles = (0 until (SIDE - 1) * (SIDE - 1)).flatMap { quadIndex -> (quadIndex / (SIDE - 1) * SIDE + quadIndex % (SIDE - 1)).let { first -> listOf(first, first + 1, first + SIDE, first + 1, first + SIDE + 1, first + SIDE) } }.toIntArray()

	/**
	 * The skin rig with its strip a square mesh under the given skin, a second bone beside the upper one, and a warp with
	 * no shape, which no vertex can rest under.
	 *
	 * @param SkinBinding skin The skin.
	 * @return PuppetModel The rig.
	 */
	private fun rigWith(skin: SkinBinding): PuppetModel {
		val rig = SkinTestRig.model()
		val upper = rig.deformers.first { deformer -> deformer.id == SkinTestRig.upper } as Deformer.Rotation
		val canvas = FloatArray(vertexCount * 2) { componentIndex -> 100f + 10f * (if (componentIndex % 2 == 0) componentIndex / 2 % SIDE else componentIndex / 2 / SIDE) }
		val mesh = DrawableMesh(canvas, FloatArray(canvas.size) { componentIndex -> canvas[componentIndex] / 200f }, FloatArray(canvas.size), triangles)
		val strip: Drawable = rig.drawables.first { drawable -> drawable.id == SkinTestRig.strip }.copy(mesh = mesh, geometryGrid = null, skin = skin)

		return rig.copy(
			deformers =
				buildList {
					addAll(rig.deformers)
					add(upper.copy(id = this@LimitTotalExportTest.side, name = this@LimitTotalExportTest.side.raw))
					add(Deformer.Warp(id = this@LimitTotalExportTest.unshaped, name = this@LimitTotalExportTest.unshaped.raw, parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null))
				},
			drawables = listOf(strip),
			rootChildren = listOf(OrgChild.Drawable(strip.id)),
		)
	}

	/**
	 * A skin at random over some deformers: each vertex under any number of them, some at weight 0, the parent keeping
	 * what is left.
	 *
	 * @param Random           random    The source.
	 * @param List<DeformerId> deformers The deformers.
	 * @return SkinBinding The skin.
	 */
	private fun randomSkin(random: Random, deformers: List<DeformerId>): SkinBinding {
		val drawn =
			List(vertexCount) {
				val row = FloatArray(deformers.size + 1) { if (random.nextInt(3) == 0) 0f else random.nextFloat() }

				if (row.sum() == 0f) row.also { empty -> empty[0] = 1f } else FloatArray(row.size) { column -> row[column] / row.sum() }
			}

		return SkinBinding(
			deformers.mapIndexed { deformerIndex, deformerId ->
				val members = drawn.indices.filter { vertexIndex -> drawn[vertexIndex][deformerIndex] > 0f || random.nextInt(12) == 0 }.toIntArray()

				SkinInfluence(deformerId, members, FloatArray(members.size) { memberIndex -> drawn[members[memberIndex]][deformerIndex] }, FloatArray(members.size * 2))
			},
		)
	}

	/** The two are set apart, since the tool knows no format.  A rigger who runs it as it comes gets what an export can hold. */
	@Test
	fun limitTotalStartsAtTheLimitAnExportHasForAVertex() {
		assertEquals(CUBISM_INFLUENCE_LIMIT, WEIGHT_LIMIT_DEFAULT)
	}

	@Test
	fun aMeshLimitedWholeHasNothingLeftForAnExportToReduce() {
		var joined = 0

		for (seed in 0 until RANDOM_SKINS) {
			// Every other skin has a group no vertex can join.
			val skin = randomSkin(Random(seed), listOf(SkinTestRig.upper, SkinTestRig.lower, if (seed % 2 == 0) side else unshaped))
			val session = EditorSession(rigWith(skin))
			val target = SelectionTarget.Drawable(SkinTestRig.strip)
			session.setSelection(Selection(setOf(target), target))

			session.limitTotalOnSelection(null)

			val model = session.model.value
			val strip = model.drawables.single()
			val limited = assertNotNull(strip.skin)

			assertEquals(emptyList(), strip.skinProblems(), "seed $seed")
			assertFalse(assertNotNull(skinShareWeightsOf(model, strip)).fitToCubism(triangles).losesWeight, "seed $seed: an export reduces nothing")

			for (influence in limited.influences) {
				val before = assertNotNull(skin.influenceOf(influence.deformerId)).vertices.toSet()
				val joining = influence.vertices.indices.filter { memberIndex -> influence.vertices[memberIndex] !in before }

				assertTrue(joining.all { memberIndex -> influence.weights[memberIndex] > 0f }, "seed $seed: no vertex joins a group for no weight")
				assertTrue(influence.deformerId != unshaped || joining.isEmpty(), "seed $seed: no vertex joins a group it has no place in")
				joined += joining.size
			}

			session.limitTotalOnSelection(null)
			assertSame(limited, session.model.value.drawables.single().skin, "seed $seed: a second run changes nothing")
		}

		assertTrue(joined > 0, "some vertices joined a group")
	}

	/**
	 * Selecting what an export would take weight from and limiting it clears a mesh, in every select mode.  Fitting some
	 * vertices can leave others to fit, so a mesh may take more than one round.
	 */
	@Test
	fun limitingTheVerticesOverTheLimitClearsAMesh() {
		var lossy = 0

		for (seed in 0 until RANDOM_SKINS) {
			val skin = randomSkin(Random(seed), listOf(SkinTestRig.upper, SkinTestRig.lower, side))
			val session = EditorSession(rigWith(skin))
			val target = SelectionTarget.Drawable(SkinTestRig.strip)
			val memo = ExportWeightLossMemo()
			session.setSelection(Selection(setOf(target), target))
			session.setMode(EditorMode.Edit)
			session.setMeshSelectMode(MeshSelectMode.entries[seed % MeshSelectMode.entries.size])
			var rounds = 0

			while (session.activeMeshWeightLoss(memo) != null) {
				assertTrue(rounds < MOST_ROUNDS, "seed $seed: still over the limit after $rounds rounds")
				session.selectVerticesOverWeightLimit(memo)
				session.limitTotalOnSelection(null)
				rounds++
			}

			assertNull(exportWeightLossOf(session.model.value, session.model.value.drawables.single()), "seed $seed: read afresh, it is clear too")
			lossy += minOf(rounds, 1)
		}

		assertTrue(lossy > RANDOM_SKINS / 2, "$lossy of the skins had something to fit")
	}

	@Test
	fun aBoundMeshHasNothingLeftForAnExportToReduce() {
		val bones = listOf(SkinTestRig.upper, SkinTestRig.lower, side)

		for (seed in 0 until RANDOM_SKINS) {
			val random = Random(seed)
			val before = if (random.nextBoolean()) randomSkin(random, bones) else SkinBinding(emptyList())
			val session = EditorSession(rigWith(before))
			val canvas = assertNotNull(session.model.value.drawables.single().mesh).positions
			val drawn = bones.associateWith { WeightEnvelope(WeightSegment(100.0 + random.nextInt(60), 100.0 + random.nextInt(60), 100.0 + random.nextInt(60), 100.0 + random.nextInt(60)), startRadius = 4.0, endRadius = 2.0, falloff = 10.0) }
			val chosen = (bones.filter { random.nextBoolean() } + bones.random(random)).toSet()
			val method = if (random.nextInt(3) == 0) BindMethod.Envelope else BindMethod.Automatic

			session.bindToBones(listOf(BindDrawable(SkinTestRig.strip, canvas) { BindPlaces(FloatArray(canvas.size)) }), chosen, method, drawn::get, rule = exportedTriangles)

			val model = session.model.value
			val strip = model.drawables.single()

			assertEquals(emptyList(), strip.skinProblems(), "seed $seed")
			// An envelope that reaches no vertex leaves the drawable its parent's alone, with no skin to reduce.
			skinShareWeightsOf(model, strip)?.let { shareWeights -> assertFalse(shareWeights.fitToCubism(triangles).losesWeight, "seed $seed: an export reduces nothing") }
		}
	}
}