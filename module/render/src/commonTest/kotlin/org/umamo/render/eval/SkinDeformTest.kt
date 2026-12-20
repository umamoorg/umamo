package org.umamo.render.eval

import org.umamo.render.glsl.MAX_GLUES
import org.umamo.render.puppet.BONE_RIG_CAGE
import org.umamo.render.puppet.BONE_RIG_HELD
import org.umamo.render.puppet.BONE_RIG_RANGE
import org.umamo.render.puppet.BONE_RIG_RANGED
import org.umamo.render.puppet.BONE_RIG_SPINE
import org.umamo.render.puppet.BONE_RIG_TURN
import org.umamo.render.puppet.deformedWorldBounds
import org.umamo.render.puppet.resolvePose
import org.umamo.render.puppet.skinnedWorldBounds
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins a skinned drawable's deform: each vertex is its position under its parent and under each influence, blended
 * by weight.  The reference for a position under one deformer is a plain drawable parented to that deformer, which
 * the evaluator places without any skin code, so those expectations do not depend on what is under test.
 */
class SkinDeformTest {
	private val evaluator = CpuDeformationEvaluator()
	private val onSpine = DrawableId("onSpine")
	private val onElbow = DrawableId("onElbow")
	private val onCage = DrawableId("onCage")
	private val onHeld = DrawableId("onHeld")
	private val turns = listOf(-1f, -0.5f, 0f, 0.3f, 1f)

	/** Four points in the held bone's space. */
	private val heldRests = floatArrayOf(1f, 2f, 3f, 2f, 1f, 4f, 3f, 4f)

	/** The drawables each deformer places by itself, one per deformer the tests weight to. */
	private val references =
		listOf(
			skinRigDrawable(onSpine, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS),
			skinRigDrawable(onElbow, SKIN_RIG_ELBOW, SKIN_RIG_ELBOW_RESTS),
			skinRigDrawable(onCage, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS),
			skinRigDrawable(onHeld, BONE_RIG_HELD, heldRests),
		)

	/** A skin weighting vertex 0 to the spine, vertex 3 to the elbow, and the two between to both. */
	private val twoBoneSkin =
		SkinBinding(
			listOf(
				SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.75f, 0.25f), SKIN_RIG_SPINE_RESTS.copyOf(6)),
				SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(1, 2, 3), floatArrayOf(0.25f, 0.75f, 1f), SKIN_RIG_ELBOW_RESTS.copyOfRange(2, 8)),
			),
		)

	/**
	 * The rig holding the strip and the reference drawables.
	 *
	 * @param Drawable   strip The skinned drawable under test.
	 * @param List<Glue> glues The glues.
	 * @return PuppetModel The rig.
	 */
	private fun rig(strip: Drawable, glues: List<Glue> = emptyList()): PuppetModel = skinRigModel(listOf(strip) + references, glues)

	/**
	 * A drawable's world positions at a pose, or null when the pose hides it.
	 *
	 * @param PuppetModel model The rig.
	 * @param DrawableId  id    The drawable.
	 * @param Map         pose  The pose.
	 * @return FloatArray? Its world positions.
	 */
	private fun worldOf(model: PuppetModel, id: DrawableId, pose: Map<ParameterId, Float>): FloatArray? = evaluator.evaluate(model, pose).worldPositions[id]

	/**
	 * Whether the pose resolver poses the strip, which must agree with the evaluator giving it geometry.
	 *
	 * @param PuppetModel model The rig.
	 * @param Map         pose  The pose.
	 * @return Boolean True when the strip is posed.
	 */
	private fun isPosed(model: PuppetModel, pose: Map<ParameterId, Float>): Boolean {
		val ids = model.drawables.map { drawable -> drawable.id }
		val resolved = resolvePose(preparePose(model, pose), ids.associateWith { true }, ids.toSet(), ids, model.renderRoot, FloatArray(MAX_GLUES))
		val posed = SKIN_RIG_STRIP in resolved.posed

		assertEquals(posed, worldOf(model, SKIN_RIG_STRIP, pose) != null, "the resolver and the evaluator agree on what the pose hides")

		return posed
	}

	/**
	 * Asserts two position arrays agree within a thousandth of a pixel.
	 *
	 * @param FloatArray expected The expected positions.
	 * @param FloatArray actual   The actual positions.
	 * @param String     label    What is compared.
	 */
	private fun assertNear(expected: FloatArray, actual: FloatArray, label: String) {
		assertEquals(expected.size, actual.size, label)

		for (componentIndex in expected.indices) {
			assertTrue(abs(expected[componentIndex] - actual[componentIndex]) <= 1e-3f, "$label: component $componentIndex is ${actual[componentIndex]}, expected ${expected[componentIndex]}")
		}
	}

	/**
	 * A grid keyed at both ends of [parameter]'s span of [keys], at rest on the first key and moved by [deltas] on the second.
	 *
	 * @param ParameterId parameter The parameter.
	 * @param FloatArray  keys      The two keys.
	 * @param FloatArray  deltas    The second key's deltas.
	 * @return KeyformGrid<MeshDeltaForm> The grid.
	 */
	private fun twoKeyGrid(parameter: ParameterId, keys: FloatArray, deltas: FloatArray): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			listOf(KeyformAxis(parameter, keys)),
			listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(deltas.size))), KeyformCell(intArrayOf(1), MeshDeltaForm(deltas))),
		)

	@Test
	fun allWeightOnOneBoneIsTheMeshParentedToThatBoneBitForBit() {
		val offsets = twoKeyGrid(BONE_RIG_TURN, floatArrayOf(-1f, 1f), floatArrayOf(1f, 2f, 3f, 4f, -1f, -2f, -3f, -4f))
		val parented = skinRigDrawable(DrawableId("parented"), BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS, grid = offsets)
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), SKIN_RIG_SPINE_RESTS, offsets)))
		val model = skinRigModel(listOf(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin), parented))

		for (turn in turns) {
			val pose = mapOf(BONE_RIG_TURN to turn)

			assertContentEquals(assertNotNull(worldOf(model, parented.id, pose)), assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose)), "turn $turn")
		}
	}

	@Test
	fun aVertexOneDeformerCarriesWholeKeepsThatDeformersFloats() {
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1), floatArrayOf(1f, 1f), FloatArray(4))))
		// A negative zero is the one float that adding to a zero would change.
		val carried = floatArrayOf(5f, -0f, -0f, 7f)
		val world = blendSkinWorld(2, skin, parentPositions = null, influencePositions = listOf(carried))

		assertContentEquals(carried, world)
		// The premise: content equality tells the two zeros apart.
		assertTrue(!floatArrayOf(0f).contentEquals(floatArrayOf(-0f)))
	}

	@Test
	fun aMemberAtWeightZeroAddsNothing() {
		val skin =
			SkinBinding(
				listOf(
					SkinInfluence(BONE_RIG_SPINE, intArrayOf(0), floatArrayOf(0f), FloatArray(2)),
					SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(0), floatArrayOf(1f), FloatArray(2)),
				),
			)
		// The spine's position for the vertex is not a number, and at weight 0 it must not reach the sum.
		val world = blendSkinWorld(1, skin, parentPositions = null, influencePositions = listOf(floatArrayOf(Float.NaN, Float.NaN), floatArrayOf(3f, -0f)))

		assertContentEquals(floatArrayOf(3f, -0f), world)
	}

	@Test
	fun anInfluenceWithNoMembersChangesNothing() {
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_RANGED, IntArray(0), FloatArray(0), FloatArray(0))))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin))

		// At a range of 1 the ranged bone is hidden, which a bone that moves no vertex cannot pass on.
		for (pose in listOf(emptyMap(), mapOf(BONE_RIG_TURN to 0.6f), mapOf(BONE_RIG_RANGE to 1f))) {
			assertTrue(isPosed(model, pose))
			assertContentEquals(assertNotNull(worldOf(model, onCage, pose)), assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose)), "pose $pose")
		}
	}

	@Test
	fun aVertexBoundAtRestRestsWhereItWasBoundWhateverItsWeights() {
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = twoBoneSkin))
		val rest = emptyMap<ParameterId, Float>()

		// The elbow's rests are the spine's seen from the elbow at rest, so both bones place each vertex on one point.
		assertNear(assertNotNull(worldOf(model, onSpine, rest)), assertNotNull(worldOf(model, SKIN_RIG_STRIP, rest)), "the rest pose")
	}

	@Test
	fun twoBonesBlendByWeight() {
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = twoBoneSkin))
		val spineWeights = floatArrayOf(1f, 0.75f, 0.25f, 0f)

		for (turn in listOf(-1f, -0.5f, 0.3f, 1f)) {
			val pose = mapOf(BONE_RIG_TURN to turn)
			val underSpine = assertNotNull(worldOf(model, onSpine, pose))
			val underElbow = assertNotNull(worldOf(model, onElbow, pose))
			val expected = FloatArray(8) { componentIndex -> spineWeights[componentIndex / 2] * underSpine[componentIndex] + (1f - spineWeights[componentIndex / 2]) * underElbow[componentIndex] }

			// The premise: away from rest the two bones place the shared vertices apart, so the weights decide.
			assertTrue(abs(underSpine[2] - underElbow[2]) + abs(underSpine[3] - underElbow[3]) > 1f, "the bones move apart at turn $turn")
			assertNear(expected, assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose)), "turn $turn")
		}
	}

	@Test
	fun aBlendLandsOnHandComputedNumbers() {
		// At rest the spine pivots at (100, 200) and the elbow at (100, 150), neither turned, and world y is the
		// cascade's negated.  Vertex 0: the spine puts its (10, -20) at (110, -180), the elbow its (5, -10) at
		// (105, -140), and a quarter and three quarters of those is (106.25, -150).
		val skin =
			SkinBinding(
				listOf(
					SkinInfluence(BONE_RIG_SPINE, intArrayOf(0), floatArrayOf(0.25f), floatArrayOf(10f, -20f)),
					SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(0), floatArrayOf(0.75f), floatArrayOf(5f, -10f)),
				),
			)
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin))
		val world = assertNotNull(worldOf(model, SKIN_RIG_STRIP, emptyMap()))

		// Vertices 1 to 3 are weighted to no bone, so the cage places them: its 60 px square from (200, 0).
		assertNear(floatArrayOf(106.25f, -150f, 245f, -15f, 215f, -45f, 245f, -45f), world, "the rest pose")
	}

	@Test
	fun aVertexOnThreeBonesEvaluates() {
		val skin =
			SkinBinding(
				listOf(
					SkinInfluence(BONE_RIG_SPINE, intArrayOf(0), floatArrayOf(0.5f), SKIN_RIG_SPINE_RESTS.copyOf(2)),
					SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(0), floatArrayOf(0.25f), SKIN_RIG_ELBOW_RESTS.copyOf(2)),
					SkinInfluence(BONE_RIG_HELD, intArrayOf(0), floatArrayOf(0.25f), heldRests.copyOf(2)),
				),
			)
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin))
		val pose = mapOf(BONE_RIG_TURN to 1f)
		val world = assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose))
		val underSpine = assertNotNull(worldOf(model, onSpine, pose))
		val underElbow = assertNotNull(worldOf(model, onElbow, pose))
		val underHeld = assertNotNull(worldOf(model, onHeld, pose))
		val expected = FloatArray(2) { componentIndex -> 0.5f * underSpine[componentIndex] + 0.25f * underElbow[componentIndex] + 0.25f * underHeld[componentIndex] }

		assertNear(expected, world.copyOf(2), "the vertex on three bones")
		assertContentEquals(assertNotNull(worldOf(model, onCage, pose)).copyOfRange(2, 8), world.copyOfRange(2, 8), "the rest stay with the parent")
		assertEquals(listOf(0), skin.verticesOverInfluenceLimit(4), "which is past what a Cubism export holds, and evaluates all the same")
	}

	@Test
	fun aWarpIsAnInfluenceAndTheParentKeepsWhatItIsLeft() {
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_CAGE, intArrayOf(0, 1), floatArrayOf(0.5f, 1f), SKIN_RIG_CAGE_RESTS.copyOf(4))))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS, skin = skin))
		val pose = mapOf(BONE_RIG_TURN to -0.5f)
		val world = assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose))
		val underSpine = assertNotNull(worldOf(model, onSpine, pose))
		val underCage = assertNotNull(worldOf(model, onCage, pose))

		assertNear(FloatArray(2) { componentIndex -> 0.5f * underSpine[componentIndex] + 0.5f * underCage[componentIndex] }, world.copyOf(2), "half each")
		assertContentEquals(underCage.copyOfRange(2, 4), world.copyOfRange(2, 4), "the warp carries vertex 1 whole")
		assertContentEquals(underSpine.copyOfRange(4, 8), world.copyOfRange(4, 8), "the parent carries the vertices no influence takes")
	}

	@Test
	fun anInfluenceMayBeAnAffineOfAnyShape() {
		// A world that squashes and shears, which no rotation deformer bakes to: x' = 2x - 0.5y + 10, y' = 0.25x + 0.5y + 20.
		val squashed = RotationWorld(RotationXform(c12 = 2f, c13 = 0.5f, c14 = 0.25f, c15 = -0.5f, ox = 10f, oy = 20f), accY = 1f)
		val skin = SkinBinding(listOf(SkinInfluence(DeformerId("squashed"), intArrayOf(0), floatArrayOf(0.5f), floatArrayOf(3f, 8f))))
		val strip = skinRigDrawable(SKIN_RIG_STRIP, null, floatArrayOf(4f, 6f, 1f, 1f, 2f, 2f, 3f, 3f), skin = skin)
		val inputs =
			DrawableDeformInputs(
				drawableId = SKIN_RIG_STRIP,
				corners = REST_CORNERS,
				parentWorld = null,
				isParented = false,
				drawOrder = 500f,
				opacity = 1f,
				skin = SkinDeformInputs(listOf(InfluenceDeformInputs(REST_CORNERS, squashed)), parentKeepsWeight = true, influencesArePosed = true),
			)
		val world = assertNotNull(applyCpuDeform(skinRigModel(listOf(strip)), PoseDeformInputs(listOf(inputs), emptyList())).worldPositions[SKIN_RIG_STRIP])

		// The influence puts (3, 8) at (12, 24.75) and the root puts (4, 6) at itself; half of each, y negated.
		assertNear(floatArrayOf(8f, -15.375f, 1f, -1f, 2f, -2f, 3f, -3f), world, "the squashed influence")
	}

	@Test
	fun aHiddenDeformerThatMovesAVertexHidesTheMesh() {
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_RANGED, intArrayOf(0), floatArrayOf(0.5f), floatArrayOf(0f, 0f))))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin))

		assertTrue(isPosed(model, mapOf(BONE_RIG_RANGE to 0.25f)), "the bone is keyed up to half the range")
		assertTrue(!isPosed(model, mapOf(BONE_RIG_RANGE to 1f)), "and hidden past it")
	}

	@Test
	fun anInfluenceNamingNoDeformerOfTheModelHidesTheMesh() {
		val skin = SkinBinding(listOf(SkinInfluence(DeformerId("gone"), intArrayOf(0), floatArrayOf(0.5f), floatArrayOf(0f, 0f))))

		assertTrue(!isPosed(rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin)), emptyMap()))
	}

	@Test
	fun anInfluencesOffsetGridOutOfRangeHidesTheMesh() {
		val offsets = twoKeyGrid(BONE_RIG_RANGE, floatArrayOf(0f, 0.5f), floatArrayOf(1f, 1f))
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0), floatArrayOf(0.5f), floatArrayOf(10f, -20f), offsets)))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin))

		assertTrue(isPosed(model, mapOf(BONE_RIG_RANGE to 0.5f)))
		assertTrue(!isPosed(model, mapOf(BONE_RIG_RANGE to 1f)))
	}

	@Test
	fun theDrawablesOwnGridAndParentHideItOnlyWhileTheParentKeepsWeight() {
		val ownGrid = twoKeyGrid(BONE_RIG_RANGE, floatArrayOf(0f, 0.5f), FloatArray(8) { 0.01f })
		val wholeOnSpine = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), SKIN_RIG_SPINE_RESTS)))
		val partOnSpine = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 0.5f), SKIN_RIG_SPINE_RESTS)))
		val pastTheKeys = mapOf(BONE_RIG_RANGE to 1f)

		// The drawable's own grid, keyed up to half the range.
		assertTrue(isPosed(rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, ownGrid, wholeOnSpine)), pastTheKeys), "bones carry every vertex")
		assertTrue(!isPosed(rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, ownGrid, partOnSpine)), pastTheKeys), "the parent keeps half a vertex")
		// The drawable's parent, hidden past half the range.
		assertTrue(isPosed(rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_RANGED, SKIN_RIG_CAGE_RESTS, skin = wholeOnSpine)), pastTheKeys), "bones carry every vertex")
		assertTrue(!isPosed(rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_RANGED, SKIN_RIG_CAGE_RESTS, skin = partOnSpine)), pastTheKeys), "the parent keeps half a vertex")
	}

	@Test
	fun aDrawableItsBonesCarryWholePosesWithNoCornersOfItsOwn() {
		val ownGrid = twoKeyGrid(BONE_RIG_RANGE, floatArrayOf(0f, 0.5f), FloatArray(8) { 0.01f })
		val wholeOnSpine = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), SKIN_RIG_SPINE_RESTS)))
		val model = skinRigModel(listOf(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, ownGrid, wholeOnSpine)))
		val pose = mapOf(BONE_RIG_RANGE to 1f)
		val resolved = resolvePose(preparePose(model, pose), mapOf(SKIN_RIG_STRIP to true), setOf(SKIN_RIG_STRIP), listOf(SKIN_RIG_STRIP), model.renderRoot, FloatArray(MAX_GLUES))

		assertEquals(emptyList(), assertNotNull(resolved.posed[SKIN_RIG_STRIP]).corners, "its own grid is past its keys")
		assertEquals(listOf(SKIN_RIG_STRIP), resolved.drawOrder)
	}

	@Test
	fun glueWeldsTheBlendedPositions() {
		val anchorId = DrawableId("anchor")
		val anchor = skinRigDrawable(anchorId, null, floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f, 10f, 10f))
		val strip = skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = twoBoneSkin)
		val pose = mapOf(BONE_RIG_TURN to 1f)
		val unglued = skinRigModel(listOf(strip, anchor))
		val glued = skinRigModel(listOf(strip, anchor), listOf(Glue(SKIN_RIG_STRIP, anchorId, listOf(GluePair(1, 2, 0.5f, 0.25f)))))
		val stripAlone = assertNotNull(worldOf(unglued, SKIN_RIG_STRIP, pose))
		val anchorAlone = assertNotNull(worldOf(unglued, anchorId, pose))
		val stripWelded = assertNotNull(worldOf(glued, SKIN_RIG_STRIP, pose))
		val anchorWelded = assertNotNull(worldOf(glued, anchorId, pose))
		val expectedStrip = stripAlone.copyOf()
		val expectedAnchor = anchorAlone.copyOf()

		for (axis in 0 until 2) {
			expectedStrip[2 + axis] = stripAlone[2 + axis] + (anchorAlone[4 + axis] - stripAlone[2 + axis]) * 0.5f
			expectedAnchor[4 + axis] = anchorAlone[4 + axis] + (stripAlone[2 + axis] - anchorAlone[4 + axis]) * 0.25f
		}

		assertNear(expectedStrip, stripWelded, "the strip")
		assertNear(expectedAnchor, anchorWelded, "the anchor")
	}

	@Test
	fun theResolverPlacesASkinnedDrawableWhereTheEvaluatorDoes() {
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = twoBoneSkin))

		for (turn in turns) {
			val pose = mapOf(BONE_RIG_TURN to turn)
			// Made for the strip alone, so it has to bake the influences' chains, which the strip's parent is not on.
			val resolver = DrawableSpaceResolver(model, pose, drawableIds = listOf(SKIN_RIG_STRIP))

			assertContentEquals(assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose)), assertNotNull(resolver.worldPosed(SKIN_RIG_STRIP)), "turn $turn")
			assertContentEquals(
				assertNotNull(worldOf(model, onElbow, pose)),
				assertNotNull(resolver.influenceMapping(SKIN_RIG_STRIP, SKIN_RIG_ELBOW)).localToWorld(SKIN_RIG_ELBOW_RESTS),
				"the elbow's mapping at turn $turn",
			)
		}
	}

	@Test
	fun theResolverAddsAnInfluencesKeyedOffsets() {
		val offsets = twoKeyGrid(BONE_RIG_TURN, floatArrayOf(-1f, 1f), floatArrayOf(4f, -3f, 2f, 5f))
		val skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1), floatArrayOf(1f, 0.5f), SKIN_RIG_SPINE_RESTS.copyOf(4), offsets)))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = skin))
		val pose = mapOf(BONE_RIG_TURN to 0.5f)
		val unkeyed = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = SkinBinding(skin.influences.map { influence -> influence.copy(offsetGrid = null) })))
		val world = assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose))

		// The premise: between the keys the offsets move the two members.
		assertTrue(abs(world[0] - assertNotNull(worldOf(unkeyed, SKIN_RIG_STRIP, pose))[0]) > 0.5f)
		assertContentEquals(world, assertNotNull(DrawableSpaceResolver(model, pose).worldPosed(SKIN_RIG_STRIP)))
	}

	@Test
	fun theResolverPlacesAnUnskinnedDrawableAndAnswersNothingForWhatIsNotThere() {
		val ranged = SkinBinding(listOf(SkinInfluence(BONE_RIG_RANGED, intArrayOf(0), floatArrayOf(0.5f), floatArrayOf(0f, 0f))))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = ranged))
		val pose = mapOf(BONE_RIG_TURN to 0.3f)
		val resolver = DrawableSpaceResolver(model, pose)

		assertContentEquals(assertNotNull(worldOf(model, onSpine, pose)), assertNotNull(resolver.worldPosed(onSpine)), "an unskinned drawable")
		assertNull(resolver.influenceMapping(SKIN_RIG_STRIP, BONE_RIG_CAGE), "the parent is not an influence")
		assertNull(resolver.influenceMapping(onSpine, BONE_RIG_SPINE), "an unskinned drawable has none")
		assertNull(resolver.worldPosed(DrawableId("absent")))
		assertNull(DrawableSpaceResolver(model, mapOf(BONE_RIG_RANGE to 1f)).worldPosed(SKIN_RIG_STRIP), "hidden with its influence")
	}

	@Test
	fun aSkinnedDrawablesBoundsHoldEveryBlendedVertex() {
		// Every weight at 0.4, so the parent keeps weight on every vertex and the bones pull each one toward them.
		val partlyBound = SkinBinding(twoBoneSkin.influences.map { influence -> influence.copy(weights = FloatArray(influence.memberCount) { 0.4f }) })
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = partlyBound))

		for (turn in turns) {
			val pose = mapOf(BONE_RIG_TURN to turn)
			val inputs = preparePose(model, pose).drawables.single { drawableInputs -> drawableInputs.drawableId == SKIN_RIG_STRIP }
			val skinInputs = assertNotNull(inputs.skin)
			val parentBounds = deformedWorldBounds(SKIN_RIG_CAGE_RESTS, emptyMap(), assertNotNull(inputs.corners), inputs.parentWorld, null)
			val bounds = assertNotNull(skinnedWorldBounds(partlyBound, skinInputs, parentBounds))
			val world = assertNotNull(worldOf(model, SKIN_RIG_STRIP, pose))

			for (vertexIndex in 0 until 4) {
				assertTrue(world[vertexIndex * 2] in (bounds.minX - 1e-3f)..(bounds.maxX + 1e-3f), "vertex $vertexIndex x at turn $turn")
				assertTrue(world[vertexIndex * 2 + 1] in (bounds.minY - 1e-3f)..(bounds.maxY + 1e-3f), "vertex $vertexIndex y at turn $turn")
			}

			// The premise: the parent's bounds alone, which an unskinned drawable draws inside, do not hold the mesh.
			assertTrue(world[1] < assertNotNull(parentBounds).minY || world[0] < parentBounds.minX, "the bones pull the mesh out of the parent's bounds at turn $turn")
			assertNull(skinnedWorldBounds(partlyBound, skinInputs, null), "the parent keeps weight, so its bounds are needed")
		}
	}

	@Test
	fun aSkinnedDrawablesBoundsNeedEveryInfluenceThatPlacesAVertex() {
		val wholeOnSpine = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), SKIN_RIG_SPINE_RESTS)))
		val model = rig(skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS, skin = wholeOnSpine))
		val skinInputs = assertNotNull(preparePose(model, emptyMap()).drawables.single { drawableInputs -> drawableInputs.drawableId == SKIN_RIG_STRIP }.skin)
		val spineBounds = assertNotNull(deformedWorldBounds(SKIN_RIG_SPINE_RESTS, emptyMap(), REST_CORNERS, skinInputs.influences.single().world, null))
		val bounds = assertNotNull(skinnedWorldBounds(wholeOnSpine, skinInputs, parentBounds = null), "the parent keeps no weight, so its bounds are not read")

		assertEquals(listOf(spineBounds.minX, spineBounds.minY, spineBounds.maxX, spineBounds.maxY), listOf(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY))
		assertNull(skinnedWorldBounds(wholeOnSpine, SkinDeformInputs(listOf(InfluenceDeformInputs(REST_CORNERS, null)), parentKeepsWeight = false, influencesArePosed = false), null), "an influence with no world")
		assertNull(skinnedWorldBounds(wholeOnSpine, SkinDeformInputs(listOf(InfluenceDeformInputs(null, skinInputs.influences.single().world)), parentKeepsWeight = false, influencesArePosed = false), null), "an influence out of its keys")
	}
}