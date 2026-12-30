package org.umamo.render

import org.umamo.render.eval.DrawableSpaceResolver
import org.umamo.render.eval.PoseParameters
import org.umamo.render.eval.RotationWorld
import org.umamo.render.eval.buildDeformerWorlds
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies that reparented children (keyed and unkeyed drawables, warps, rotations, and skin influences)
 * preserve their rest pose and keyed motion across affine and curved parent transitions, and that
 * unreachable children are reported and left untouched.
 */
class ChildRehomeTest {
	private val cageId = DeformerId("cage")
	private val bentId = DeformerId("bent")
	private val turnerId = DeformerId("turner")
	private val collapsedId = DeformerId("collapsed")
	private val innerId = DeformerId("inner")
	private val pivotId = DeformerId("pivot")
	private val plainId = DrawableId("plain")
	private val keyedId = DrawableId("keyed")
	private val skinnedId = DrawableId("skinned")
	private val sway = ParameterId("ParamSway")
	private val swayed = mapOf(sway to 1f)
	private val children = RehomedChildren(listOf(plainId, keyedId), listOf(innerId, pivotId))

	/**
	 * The rig with a root strip weighted to [deformerId]: its first vertex whole, its second by half, and its third
	 * left to the root.  The members' base is [rests] in that deformer's space, and their keyed offsets are [atRest]
	 * at the default pose, so they do not rest on their base, and [sweep] as the rig sways.
	 *
	 * @param DeformerId deformerId The influence's deformer.
	 * @param FloatArray rests      The two members' rest positions in its space.
	 * @param FloatArray atRest     The members' keyed offsets at sway 0, in its space.
	 * @param FloatArray sweep      The members' keyed offsets at sway 1, in its space.
	 * @return PuppetModel The rig.
	 */
	private fun withSkinnedStrip(deformerId: DeformerId, rests: FloatArray, atRest: FloatArray, sweep: FloatArray): PuppetModel {
		val rig = model()
		val skin = SkinBinding(listOf(SkinInfluence(deformerId, intArrayOf(0, 1), floatArrayOf(1f, 0.5f), rests, swayGrid(MeshDeltaForm(atRest), MeshDeltaForm(sweep)))))

		return rig.copy(drawables = rig.drawables + drawable(skinnedId, floatArrayOf(120f, 20f, 160f, 30f, 140f, 70f), null).copy(skin = skin))
	}

	/**
	 * A skinned drawable's blended world positions at [pose].
	 *
	 * @param PuppetModel model The rig.
	 * @param Map         pose  The pose.
	 * @return FloatArray The world positions.
	 */
	private fun skinnedWorldOf(model: PuppetModel, pose: Map<ParameterId, Float>): FloatArray = assertNotNull(DrawableSpaceResolver(model, pose).worldPosed(skinnedId))

	@Test
	fun membersWeightedToARotationWhoseOwnFrameChangesRestWhereTheyRested() {
		val rig = withSkinnedStrip(turnerId, floatArrayOf(-5f, 4f, 6f, -3f), floatArrayOf(1f, -0.5f, 0f, 0.75f), floatArrayOf(2f, 0f, 0f, 3f))
		// The turner's own frame moves, turns, and shrinks; the strip is no child of it.
		val reframed = Deformer.Rotation(turnerId, "turner", null, null, 55f, swayGrid(RotationPivotForm(130f, 62f, 0f, 1.25f), RotationPivotForm(130f, 62f, 0f, 1.25f)))
		val after = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == turnerId) reframed else deformer })
		assertFalse(skinnedWorldOf(rig, emptyMap()).contentEquals(skinnedWorldOf(after, emptyMap())), "probe sanity: unconverted, the strip moves with the frame")

		val rehome = childrenRehomed(rig, after, RehomedChildren.directlyUnder(after, turnerId))

		assertEquals(0, rehome.unconvertedCount)
		assertClose(skinnedWorldOf(rig, emptyMap()), skinnedWorldOf(rehome.model, emptyMap()), 1e-3f, "the strip at rest")
		assertClose(skinnedWorldOf(rig, swayed), skinnedWorldOf(rehome.model, swayed), 1e-3f, "the strip swayed: its keyed offsets keep their size and direction on screen")
		val before = assertNotNull(rig.drawables.single { drawable -> drawable.id == skinnedId }.skin).influences.single()
		val kept = assertNotNull(rehome.model.drawables.single { drawable -> drawable.id == skinnedId }.skin).influences.single()
		assertSame(before.vertices, kept.vertices, "the members are the ones it had")
		assertSame(before.weights, kept.weights, "at the weights they had")
		assertSame(rig.drawables.single { drawable -> drawable.id == skinnedId }.mesh, rehome.model.drawables.single { drawable -> drawable.id == skinnedId }.mesh, "and the parent's share is untouched")
	}

	@Test
	fun membersWeightedToAReshapedWarpRestWhereTheyRested() {
		// The members sweep a pixel or two: a curved lattice carries an offset through its stretch at the rest point,
		// which holds close to that point.
		val rig = withSkinnedStrip(cageId, floatArrayOf(0.3f, 0.2f, 0.7f, 0.6f), floatArrayOf(0.005f, 0f, 0f, -0.01f), floatArrayOf(0.01f, 0f, 0f, 0.02f))
		val reshaped = Deformer.Warp(cageId, "cage", null, null, 2, 2, true, swayGrid(WarpLatticeForm(lattice(8f, bend = 12f)), WarpLatticeForm(lattice(8f, bend = 12f))))
		val after = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == cageId) reshaped else deformer })
		assertFalse(skinnedWorldOf(rig, emptyMap()).contentEquals(skinnedWorldOf(after, emptyMap())), "probe sanity: unconverted, the strip moves with the lattice")

		val rehome = childrenRehomed(rig, after, RehomedChildren.directlyUnder(after, cageId))

		assertEquals(0, rehome.unconvertedCount)
		assertClose(skinnedWorldOf(rig, emptyMap()), skinnedWorldOf(rehome.model, emptyMap()), LANDING_TOLERANCE_PX, "the strip at rest")
		assertFalse(skinnedWorldOf(rig, swayed).contentEquals(skinnedWorldOf(rig, emptyMap())), "probe sanity: the sway moves the strip")
		assertClose(skinnedWorldOf(rig, swayed), skinnedWorldOf(rehome.model, swayed), 0.25f, "the strip swayed")
	}

	@Test
	fun aDrawableMovedUnderANewParentWhileADeformerItIsWeightedToChangesKeepsBothShares() {
		val rig = withSkinnedStrip(turnerId, floatArrayOf(-5f, 4f, 6f, -3f), floatArrayOf(1f, -0.5f, 0f, 0.75f), floatArrayOf(2f, 0f, 0f, 3f))
		val reframed = Deformer.Rotation(turnerId, "turner", null, null, 55f, swayGrid(RotationPivotForm(130f, 62f, 0f, 1.25f), RotationPivotForm(130f, 62f, 0f, 1.25f)))
		// In one change the strip goes under the cage and the turner's own frame moves.
		val after =
			rig.copy(
				deformers = rig.deformers.map { deformer -> if (deformer.id == turnerId) reframed else deformer },
				drawables = rig.drawables.map { drawable -> if (drawable.id == skinnedId) drawable.copy(parentDeformerId = cageId) else drawable },
			)

		val rehome = childrenRehomed(rig, after, RehomedChildren(drawables = listOf(skinnedId), influences = listOf(RehomedInfluence(skinnedId, turnerId))))

		assertEquals(0, rehome.unconvertedCount)
		assertClose(skinnedWorldOf(rig, emptyMap()), skinnedWorldOf(rehome.model, emptyMap()), 1e-3f, "the strip at rest")
		val kept = rehome.model.drawables.single { drawable -> drawable.id == skinnedId }
		assertFalse(assertNotNull(kept.mesh).localPositions.contentEquals(assertNotNull(rig.drawables.single { drawable -> drawable.id == skinnedId }.mesh).localPositions), "its base is in the cage's coordinates now")
	}

	@Test
	fun membersAWarpCannotReachAreReportedAndLeftAsTheyWere() {
		val rig = withSkinnedStrip(cageId, floatArrayOf(0.3f, 0.2f, 0.7f, 0.6f), FloatArray(4), floatArrayOf(0.05f, 0f, 0f, 0.1f))
		val collapsed = Deformer.Warp(cageId, "cage", null, null, 2, 2, true, swayGrid(WarpLatticeForm(FloatArray(18) { 5f }), WarpLatticeForm(FloatArray(18) { 5f })))
		val after = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == cageId) collapsed else deformer })

		val rehome = childrenRehomed(rig, after, RehomedChildren.directlyUnder(after, cageId))

		assertEquals(listOf(skinnedId), rehome.unconvertedDrawables)
		assertSame(rig.drawables.single { drawable -> drawable.id == skinnedId }.skin, rehome.model.drawables.single { drawable -> drawable.id == skinnedId }.skin, "the skin is left as it was")
	}

	@Test
	fun whatRestsInADeformersSpaceIsItsChildrenAndTheMembersWeightedToIt() {
		val rig = withSkinnedStrip(turnerId, floatArrayOf(-5f, 4f, 6f, -3f), FloatArray(4), floatArrayOf(2f, 0f, 0f, 3f))
		val under = reparented(rig.copy(drawables = rig.drawables.filter { drawable -> drawable.id != skinnedId }), turnerId)
		val model = under.copy(drawables = under.drawables + rig.drawables.single { drawable -> drawable.id == skinnedId })

		val rested = RehomedChildren.directlyUnder(model, turnerId)

		assertEquals(listOf(plainId, keyedId), rested.drawables.toList(), "the strip is no child of the turner")
		assertEquals(listOf(innerId, pivotId), rested.deformers.toList())
		assertEquals(listOf(skinnedId to turnerId), rested.influences.map { influence -> influence.drawableId to influence.deformerId })
		assertTrue(RehomedChildren.directlyUnder(model, cageId).influences.isEmpty(), "no skin is weighted to the cage")
	}

	/**
	 * [model]'s drawable [keyedId] weighted whole to [deformerId], each vertex resting where the default pose draws it
	 * and bringing the drawable's keyed shape along ([keyedOffsetsUnder]).
	 *
	 * @param PuppetModel model      The rig.
	 * @param DeformerId  deformerId The deformer.
	 * @return PuppetModel The rig with the drawable's skin.
	 */
	private fun weightedWithItsShape(model: PuppetModel, deformerId: DeformerId): PuppetModel {
		val drawable = model.drawables.single { candidate -> candidate.id == keyedId }
		val spaces = DrawableSpaceResolver(model, emptyMap())
		val parentSpace = assertNotNull(spaces.mapping(keyedId))
		val posed = assertNotNull(spaces.localPosed(keyedId))
		val deformerSpace = assertNotNull(parentSpaceAt(model, deformerId))
		val rests = deformerSpace.worldToLocalLinearized(parentSpace.localToWorld(posed), FloatArray(posed.size) { 0.5f }, (0 until posed.size / 2).toSet())
		val offsets = assertNotNull(keyedOffsetsUnder(model, drawable, parentSpace, posed, deformerSpace, rests), "the keys move the drawable")
		val influence = SkinInfluence(deformerId, IntArray(posed.size / 2) { vertexIndex -> vertexIndex }, FloatArray(posed.size / 2) { 1f }, rests, offsets)

		return model.copy(drawables = model.drawables.map { candidate -> if (candidate.id == keyedId) candidate.copy(skin = SkinBinding(listOf(influence))) else candidate })
	}

	/**
	 * A drawable weighted to a deformer that stands still plays its keyed shape as it did under its parent: on the same
	 * places at every key, whatever the two spaces, and between keys too where both are affine.  Through a bent warp a
	 * vertex goes from key to key on a curve on one side and on a straight line on the other, so there it is held to a
	 * fraction of its ten-pixel move.
	 */
	@Test
	fun aKeyedShapeCarriedIntoAnInfluencePlaysAsItDidUnderTheParent() {
		// The default pose off the keys' own positions, where no cell is the shape the vertices rest in.
		val betweenKeys = model().let { rig -> rig.copy(parameters = rig.parameters.map { parameter -> parameter.copy(default = 0.4f) }) }
		val compared = ArrayList<String>()

		for ((label, rig) in listOf("at a key" to model(), "between keys" to betweenKeys)) {
			for (parentId in listOf(null, cageId, bentId, turnerId)) {
				val before = rehomed(rig, parentId)

				for (deformerId in listOf(cageId, bentId, turnerId) - setOfNotNull(parentId)) {
					val after = weightedWithItsShape(before, deformerId)
					val throughABend = bentId == parentId || bentId == deformerId

					for (swayAt in listOf(null, 0f, 0.7f, 1f)) {
						val pose = if (swayAt == null) emptyMap() else mapOf(sway to swayAt)
						val expected = assertNotNull(DrawableSpaceResolver(before, pose).worldPosed(keyedId))
						val actual = assertNotNull(DrawableSpaceResolver(after, pose).worldPosed(keyedId))
						val offTheKeys = swayAt == 0.7f || (rig === betweenKeys && swayAt == null)

						assertClose(expected, actual, if (throughABend && offTheKeys) 1f else 2e-3f, "the default $label, from $parentId to $deformerId at $swayAt")
						compared.add("$label $parentId $deformerId $swayAt")
					}
				}
			}
		}

		assertEquals(2 * 9 * 4, compared.distinct().size)
	}

	/** Each key's offset is from the default pose, so a vertex rests in one place whether or not it brings the shape. */
	@Test
	fun theCarriedOffsetsAreNothingAtTheDefaultPose() {
		val influence = assertNotNull(weightedWithItsShape(model(), turnerId).drawables.single { drawable -> drawable.id == keyedId }.skin).influences.single()
		val cells = assertNotNull(influence.offsetGrid).cells

		assertEquals(listOf(0f, 0f, 0f, 0f, 0f, 0f), cells.first().form.positionDeltas.toList())
		assertTrue(cells.last().form.positionDeltas.any { component -> abs(component) > 1f })
	}

	/**
	 * A vertex may rest under a deformer away from where its parent draws it, as one with a skin already can.  Its shape
	 * is then as far as the parent moves it, from where it rests.
	 */
	@Test
	fun aShapeCarriedFromAnotherPlaceMovesAsFarAsTheParentMovesIt() {
		val rig = rehomed(model(), cageId)
		val keyed = rig.drawables.single { drawable -> drawable.id == keyedId }
		val parentSpace = assertNotNull(DrawableSpaceResolver(rig, emptyMap()).mapping(keyedId))
		val posed = assertNotNull(DrawableSpaceResolver(rig, emptyMap()).localPosed(keyedId))
		val turnerSpace = assertNotNull(parentSpaceAt(rig, turnerId))
		val rests = floatArrayOf(3f, -4f, 0f, 12f, -7f, 5f)
		val offsets = assertNotNull(keyedOffsetsUnder(rig, keyed, parentSpace, posed, turnerSpace, rests)).cells.last().form.positionDeltas
		val restWorld = turnerSpace.localToWorld(rests)
		val movedWorld = turnerSpace.localToWorld(FloatArray(6) { componentIndex -> rests[componentIndex] + offsets[componentIndex] })
		val parentRest = assertNotNull(DrawableSpaceResolver(rig, emptyMap()).worldPosed(keyedId))
		val parentMoved = assertNotNull(DrawableSpaceResolver(rig, swayed).worldPosed(keyedId))

		assertClose(FloatArray(6) { componentIndex -> parentMoved[componentIndex] - parentRest[componentIndex] }, FloatArray(6) { componentIndex -> movedWorld[componentIndex] - restWorld[componentIndex] }, 2e-3f, "how far the shape moves each vertex")
	}

	/** A vertex the deformer cannot reach gets no offset and does not spoil the others', and keys that never move a vertex carry nothing. */
	@Test
	fun aShapeIsCarriedPerVertexAndOnlyWhenItMovesOne() {
		val rig = model()
		val keyed = rig.drawables.single { drawable -> drawable.id == keyedId }
		val mesh = assertNotNull(keyed.mesh)
		val rootSpace = assertNotNull(DrawableSpaceResolver(rig, emptyMap()).mapping(keyedId))
		val turnerSpace = assertNotNull(parentSpaceAt(rig, turnerId))
		val rests = turnerSpace.worldToLocalLinearized(rootSpace.localToWorld(mesh.localPositions), FloatArray(6) { 0.5f }, setOf(0, 1, 2))
		val whole = assertNotNull(keyedOffsetsUnder(rig, keyed, rootSpace, mesh.localPositions, turnerSpace, rests))
		val oneOutOfReach = assertNotNull(keyedOffsetsUnder(rig, keyed, rootSpace, mesh.localPositions, turnerSpace, rests.copyOf().also { places -> places.fill(Float.NaN, 2, 4) }))
		val expected = whole.cells.last().form.positionDeltas.copyOf().also { deltas -> deltas.fill(0f, 2, 4) }

		assertEquals(expected.toList(), oneOutOfReach.cells.last().form.positionDeltas.toList())

		val still = MeshDeltaForm(FloatArray(6) { 3f })
		val carries = { drawable: Drawable -> keyedOffsetsUnder(rig, drawable, rootSpace, mesh.localPositions, turnerSpace, rests) }

		assertNull(carries(keyed.copy(geometryGrid = null)), "no keys")
		assertNull(carries(keyed.copy(geometryGrid = swayGrid(still, still))), "one shape at every key")
	}

	/**
	 * A two-key grid on [sway] whose two cells hold [rest] and [swayedForm].
	 *
	 * @param TForm rest       The form at sway 0.
	 * @param TForm swayedForm The form at sway 1.
	 * @return KeyformGrid The grid.
	 */
	private fun <TForm> swayGrid(rest: TForm, swayedForm: TForm): KeyformGrid<TForm> =
		KeyformGrid(listOf(KeyformAxis(sway, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), rest), KeyformCell(intArrayOf(1), swayedForm)))

	/**
	 * A 2 x 2 lattice over [originX]..[originX] + 100 and 0..100 in canvas space, its center pushed by [bend].
	 *
	 * @param Float originX The left edge.
	 * @param Float bend    How far the center point is pushed.
	 * @return FloatArray The nine control points.
	 */
	private fun lattice(originX: Float, bend: Float = 0f): FloatArray =
		FloatArray(18) { componentIndex ->
			val pointIndex = componentIndex / 2
			val base = if (componentIndex % 2 == 0) originX + (pointIndex % 3) * 50f else (pointIndex / 3) * 50f
			if (pointIndex == 4) base + bend else base
		}

	/**
	 * The rig at the root: four parents to move into (a square cage, a bent cage, a rotation turned 20 degrees at
	 * scale 2, and a collapsed cage), and the children - an unkeyed and a keyed drawable, a warp, and a rotation that
	 * turns as it sways - all at the root, in canvas space over the square cage.
	 *
	 * @return PuppetModel The rig.
	 */
	private fun model(): PuppetModel {
		val points = floatArrayOf(20f, 30f, 50f, 50f, 80f, 60f)
		val sweep = floatArrayOf(10f, 0f, 10f, 5f, 10f, 0f)
		val cage = Deformer.Warp(cageId, "cage", null, null, 2, 2, true, swayGrid(WarpLatticeForm(lattice(0f)), WarpLatticeForm(lattice(0f))))
		val bent = Deformer.Warp(bentId, "bent", null, null, 2, 2, true, swayGrid(WarpLatticeForm(lattice(-10f, bend = 14f)), WarpLatticeForm(lattice(-10f, bend = 14f))))
		val turner = Deformer.Rotation(turnerId, "turner", null, null, 20f, swayGrid(RotationPivotForm(150f, 40f, 0f, 2f), RotationPivotForm(150f, 40f, 0f, 2f)))
		val collapsed = Deformer.Warp(collapsedId, "collapsed", null, null, 2, 2, true, swayGrid(WarpLatticeForm(FloatArray(18) { 5f }), WarpLatticeForm(FloatArray(18) { 5f })))
		val innerLattice = floatArrayOf(40f, 40f, 60f, 40f, 40f, 60f, 60f, 60f)
		val innerSwayed = FloatArray(8) { componentIndex -> innerLattice[componentIndex] + if (componentIndex % 2 == 0) 5f else 0f }
		val inner = Deformer.Warp(innerId, "inner", null, null, 1, 1, true, swayGrid(WarpLatticeForm(innerLattice), WarpLatticeForm(innerSwayed)))
		val pivot = Deformer.Rotation(pivotId, "pivot", null, null, 10f, swayGrid(RotationPivotForm(50f, 25f, 0f, 1f), RotationPivotForm(60f, 25f, 15f, 1.5f)))

		return PuppetModel(
			parameters = listOf(Parameter(sway, "Sway", 0f, 1f, 0f)),
			parts = emptyList(),
			deformers = listOf(cage, bent, turner, collapsed, inner, pivot),
			drawables = listOf(drawable(plainId, points, null), drawable(keyedId, points, swayGrid(MeshDeltaForm(FloatArray(6)), MeshDeltaForm(sweep)))),
			rootChildren = emptyList(),
			rootPartId = null,
		)
	}

	/**
	 * A root drawable at the given canvas points.
	 *
	 * @param DrawableId   id     The drawable.
	 * @param FloatArray   points Its base on the canvas.
	 * @param KeyformGrid? grid   Its keyforms, or null when unkeyed.
	 * @return Drawable The drawable.
	 */
	private fun drawable(id: DrawableId, points: FloatArray, grid: KeyformGrid<MeshDeltaForm>?): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(points.copyOf(), points.copyOf(), FloatArray(points.size), intArrayOf(0, 1, 2)),
			geometryGrid = grid,
		)

	/**
	 * [model] with every child moved under [parentId], its numbers untouched.
	 *
	 * @param PuppetModel model    The rig.
	 * @param DeformerId? parentId The new parent, or null for the root.
	 * @return PuppetModel The rig with the children re-parented.
	 */
	private fun reparented(model: PuppetModel, parentId: DeformerId?): PuppetModel =
		model.copy(
			drawables = model.drawables.map { drawable -> drawable.copy(parentDeformerId = parentId) },
			deformers =
				model.deformers.map { deformer ->
					when {
						deformer.id != innerId && deformer.id != pivotId -> deformer
						deformer is Deformer.Warp -> deformer.copy(parent = parentId)
						deformer is Deformer.Rotation -> deformer.copy(parent = parentId)
						else -> deformer
					}
				},
		)

	/**
	 * A drawable's world positions at [pose].
	 *
	 * @param PuppetModel model      The rig.
	 * @param DrawableId  drawableId The drawable.
	 * @param Map         pose       The pose.
	 * @return FloatArray The world positions.
	 */
	private fun worldOf(model: PuppetModel, drawableId: DrawableId, pose: Map<ParameterId, Float>): FloatArray {
		val spaces = DrawableSpaceResolver(model, pose)

		return assertNotNull(spaces.mapping(drawableId)).localToWorld(assertNotNull(spaces.localPosed(drawableId)))
	}

	/**
	 * A point taken through the pivot rotation's world at [pose]: (10, 0) in its frame, which carries its pivot,
	 * angle, and scale.
	 *
	 * @param PuppetModel model The rig.
	 * @param Map         pose  The pose.
	 * @return FloatArray The point in the cascade's world.
	 */
	private fun throughPivot(model: PuppetModel, pose: Map<ParameterId, Float>): FloatArray = throughBone(model, pose, pivotId)

	/**
	 * A point taken through a rotation's world at [pose]: (10, 0) in its frame, which carries its pivot, angle, and
	 * scale.
	 *
	 * @param PuppetModel model  The rig.
	 * @param Map         pose   The pose.
	 * @param DeformerId  boneId The rotation.
	 * @return FloatArray The point in the cascade's world.
	 */
	private fun throughBone(model: PuppetModel, pose: Map<ParameterId, Float>, boneId: DeformerId): FloatArray {
		val parameters = PoseParameters(model, pose)
		val world = buildDeformerWorlds(model.deformers, parameters.paramValue, parameters.defaultValue)[boneId] as RotationWorld
		val out = FloatArray(2)
		world.apply(10f, 0f, out, 0)

		return out
	}

	/**
	 * The rig with the pivot rotation inside the inner warp, in the warp's own coordinates, turning and growing as
	 * it sways.
	 *
	 * @return PuppetModel The rig.
	 */
	private fun pivotCarriedByInner(): PuppetModel {
		val rig = model()
		val carriedPivot = Deformer.Rotation(pivotId, "pivot", innerId, null, 10f, swayGrid(RotationPivotForm(0.5f, 0.5f, 0f, 1f), RotationPivotForm(0.6f, 0.5f, 15f, 1.5f)))

		return rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == pivotId) carriedPivot else deformer })
	}

	/**
	 * [model] with the inner warp under [parentId], its numbers untouched.
	 *
	 * @param PuppetModel model    The rig.
	 * @param DeformerId? parentId The new parent, or null for the root.
	 * @return PuppetModel The rig with the warp re-parented.
	 */
	private fun innerMovedUnder(model: PuppetModel, parentId: DeformerId?): PuppetModel =
		model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == innerId) deformer.copy(parent = parentId) else deformer })

	/**
	 * Asserts every child of [after] sits where it sits in [before] at rest and swayed, within [tolerance].
	 *
	 * @param PuppetModel before    The rig before the move.
	 * @param PuppetModel after     The rig after it.
	 * @param Float       tolerance The allowed difference.
	 * @param String      move      What moved, for the failure message.
	 */
	private fun assertEveryChildHolds(before: PuppetModel, after: PuppetModel, tolerance: Float, move: String) {
		for (pose in listOf(emptyMap(), swayed)) {
			assertClose(worldOf(before, plainId, pose), worldOf(after, plainId, pose), tolerance, "$move: plain at $pose")
			assertClose(worldOf(before, keyedId, pose), worldOf(after, keyedId, pose), tolerance, "$move: keyed at $pose")
			assertClose(assertNotNull(warpLatticeAt(before, pose, innerId)).world, assertNotNull(warpLatticeAt(after, pose, innerId)).world, tolerance, "$move: inner at $pose")
			assertClose(throughPivot(before, pose), throughPivot(after, pose), tolerance, "$move: pivot at $pose")
		}
	}

	/**
	 * Asserts two arrays agree within [tolerance].
	 *
	 * @param FloatArray expected  The expected values.
	 * @param FloatArray actual    The actual values.
	 * @param Float      tolerance The allowed difference.
	 * @param String     message   The failure context.
	 */
	private fun assertClose(expected: FloatArray, actual: FloatArray, tolerance: Float, message: String) {
		assertEquals(expected.size, actual.size, message)

		for (componentIndex in expected.indices) {
			assertTrue(abs(expected[componentIndex] - actual[componentIndex]) <= tolerance, "$message: component $componentIndex is ${actual[componentIndex]}, not ${expected[componentIndex]}")
		}
	}

	/**
	 * Moves every child under [parentId] with conversion, asserting nothing was left behind.
	 *
	 * @param PuppetModel model    The rig.
	 * @param DeformerId? parentId The new parent, or null for the root.
	 * @return PuppetModel The rig with the children re-parented and kept in place.
	 */
	private fun rehomed(model: PuppetModel, parentId: DeformerId?): PuppetModel {
		val rehome = childrenRehomed(model, reparented(model, parentId), children)
		assertEquals(0, rehome.unconvertedCount, "every child converts under $parentId")

		return rehome.model
	}

	@Test
	fun theRootToAWarpToARotationAndBackHoldsEveryChild() {
		val atRoot = model()
		val inCage = rehomed(atRoot, cageId)
		assertEveryChildHolds(atRoot, inCage, 1e-3f, "root to warp")

		val inTurner = rehomed(inCage, turnerId)
		assertEveryChildHolds(inCage, inTurner, 1e-3f, "warp to turned, scaled rotation")
		val pivot = inTurner.deformerById[pivotId] as Deformer.Rotation
		assertEquals(0.5f, assertNotNull(pivot.geometryGrid).cells[0].form.scale, 1e-4f, "the child's own scale halves under a parent of scale 2")

		val backAtRoot = rehomed(inTurner, null)
		assertEveryChildHolds(inTurner, backAtRoot, 1e-3f, "rotation to root")
		assertEveryChildHolds(atRoot, backAtRoot, 1e-2f, "the round trip")
	}

	/**
	 * Going back to its default form puts a child where that would have put it under the old parent, so each default
	 * form is converted with the shape that is drawn.
	 */
	@Test
	fun aDefaultFormIsKeptInPlaceToo() {
		val original = floatArrayOf(10f, 20f, 70f, 40f, 30f, 90f)
		val originalLattice = floatArrayOf(20f, 20f, 80f, 25f, 15f, 70f, 90f, 80f)
		val rig = model()
		val atRoot =
			rig.copy(
				drawables = rig.drawables.map { drawable -> drawable.copy(mesh = drawable.mesh!!.let { mesh -> mesh.withPositions(mesh.positions, mesh.localPositions, original) }) },
				deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == innerId) deformer.copy(defaultLattice = WarpLatticeForm(originalLattice)) else deformer },
			)

		/** Where the children would be drawn with their default forms as their shape at the default pose. */
		fun assertDefaultsAt(model: PuppetModel, tolerance: Float, move: String) {
			for (drawableId in listOf(plainId, keyedId)) {
				val default = assertNotNull(model.drawables.single { drawable -> drawable.id == drawableId }.mesh).defaultPositions

				assertClose(worldOf(atRoot.withBase(drawableId, original), drawableId, emptyMap()), worldOf(model.withBase(drawableId, default), drawableId, emptyMap()), tolerance, "$move: $drawableId")
			}

			val inner = model.deformerById.getValue(innerId) as Deformer.Warp
			val backAtDefault = model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == innerId) inner.copy(geometryGrid = swayGrid(assertNotNull(inner.defaultLattice), inner.defaultLattice!!)) else deformer })

			assertClose(floatArrayOf(20f, -20f, 80f, -25f, 15f, -70f, 90f, -80f), assertNotNull(warpLatticeAt(backAtDefault, emptyMap(), innerId)).world, tolerance, "$move: inner")
		}

		assertDefaultsAt(atRoot, 0f, "probe sanity")
		val inCage = rehomed(atRoot, cageId)
		assertDefaultsAt(inCage, 1e-3f, "root to warp")
		val inTurner = rehomed(inCage, turnerId)
		assertDefaultsAt(inTurner, 1e-2f, "warp to rotation")
		assertDefaultsAt(rehomed(inTurner, null), 1e-2f, "back at the root")

		val untouched = assertNotNull(rehomed(rig, turnerId).drawables.first().mesh)
		assertSame(untouched.localPositions, untouched.defaultPositions, "a mesh at its default form keeps one array for the two")
	}

	/**
	 * This rig with [drawableId]'s base replaced.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @param FloatArray base       The new base.
	 * @return PuppetModel The rig.
	 */
	private fun PuppetModel.withBase(drawableId: DrawableId, base: FloatArray): PuppetModel =
		copy(drawables = drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(mesh = drawable.mesh!!.withPositions(base, base, base)) else drawable })

	/**
	 * A warp adds no scale of its own: a bone inside one takes the scale the warp's own parent hands on.  So a warp
	 * moved under a scaled bone, or out from under one, would resize every bone it carries; each of those takes the
	 * change up in its own scale, and stays the size it was at every key.
	 */
	@Test
	fun aWarpMovedUnderAScaledRotationKeepsTheBoneItCarriesTheSizeItWas() {
		val carried = pivotCarriedByInner()

		val underTurner = childrenRehomed(carried, innerMovedUnder(carried, turnerId), RehomedChildren(deformers = listOf(innerId)))

		assertEquals(0, underTurner.unconvertedCount)
		val pivot = underTurner.model.deformerById[pivotId] as Deformer.Rotation
		assertEquals(listOf(0.5f, 0.75f), assertNotNull(pivot.geometryGrid).cells.map { cell -> cell.form.scale }, "each key's scale halves under a warp that now hands on a scale of 2")
		assertEquals(innerId, pivot.parent, "the bone stays in the warp")

		for (pose in listOf(emptyMap(), swayed)) {
			assertClose(assertNotNull(warpLatticeAt(carried, pose, innerId)).world, assertNotNull(warpLatticeAt(underTurner.model, pose, innerId)).world, 1e-3f, "the warp at $pose")
			assertClose(throughPivot(carried, pose), throughPivot(underTurner.model, pose), 1e-3f, "the bone it carries at $pose")
		}

		val backAtRoot = childrenRehomed(underTurner.model, innerMovedUnder(underTurner.model, null), RehomedChildren(deformers = listOf(innerId)))

		for (pose in listOf(emptyMap(), swayed)) {
			assertClose(throughPivot(carried, pose), throughPivot(backAtRoot.model, pose), 1e-2f, "back at the root at $pose")
		}
	}

	/**
	 * The scale a moved warp hands on is taken up by the first bone on each branch under it, through a warp nested in
	 * it, and by none below: a bone on one of those is carried by it.
	 */
	@Test
	fun aMovedWarpsScaleIsTakenUpByTheFirstBoneOnEachBranchAndNoneBelow() {
		val tipId = DeformerId("tip")
		val pocketId = DeformerId("pocket")
		val deepId = DeformerId("deep")
		val pocketLattice = floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.2f, 0.8f, 0.8f, 0.8f)
		val rig = pivotCarriedByInner()
		val carried =
			rig.copy(
				deformers =
					rig.deformers +
						listOf(
							Deformer.Rotation(tipId, "tip", pivotId, null, 5f, swayGrid(RotationPivotForm(6f, -4f, 0f, 1f), RotationPivotForm(6f, -4f, 20f, 1.25f))),
							Deformer.Warp(pocketId, "pocket", innerId, null, 1, 1, true, swayGrid(WarpLatticeForm(pocketLattice), WarpLatticeForm(pocketLattice))),
							Deformer.Rotation(deepId, "deep", pocketId, null, 0f, swayGrid(RotationPivotForm(0.5f, 0.5f, 0f, 1f), RotationPivotForm(0.5f, 0.5f, -10f, 0.8f))),
						),
			)
		val scalesOf = { model: PuppetModel, boneId: DeformerId -> assertNotNull((model.deformerById[boneId] as Deformer.Rotation).geometryGrid).cells.map { cell -> cell.form.scale } }

		val underTurner = childrenRehomed(carried, innerMovedUnder(carried, turnerId), RehomedChildren(deformers = listOf(innerId)))

		assertEquals(0, underTurner.unconvertedCount)
		assertEquals(listOf(0.5f, 0.75f), scalesOf(underTurner.model, pivotId), "the bone in the warp takes the change up")
		assertEquals(listOf(0.5f, 0.4f), scalesOf(underTurner.model, deepId), "and so does the bone in the warp nested in it")
		assertEquals(scalesOf(carried, tipId), scalesOf(underTurner.model, tipId), "a bone on one of those is carried by it")

		for (pose in listOf(emptyMap(), swayed)) {
			for (boneId in listOf(pivotId, tipId, deepId)) {
				assertClose(throughBone(carried, pose, boneId), throughBone(underTurner.model, pose, boneId), 1e-3f, "$boneId at $pose")
			}
		}
	}

	@Test
	fun aCurvedWarpKeepsEveryChildAtRest() {
		val inCage = rehomed(model(), cageId)
		val inBent = childrenRehomed(inCage, reparented(inCage, bentId), children)

		assertEquals(0, inBent.unconvertedCount)
		assertClose(worldOf(inCage, plainId, emptyMap()), worldOf(inBent.model, plainId, emptyMap()), LANDING_TOLERANCE_PX, "plain")
		assertClose(worldOf(inCage, keyedId, emptyMap()), worldOf(inBent.model, keyedId, emptyMap()), LANDING_TOLERANCE_PX, "keyed")
		assertClose(assertNotNull(warpLatticeAt(inCage, emptyMap(), innerId)).world, assertNotNull(warpLatticeAt(inBent.model, emptyMap(), innerId)).world, LANDING_TOLERANCE_PX, "inner")
		assertClose(throughPivot(inCage, emptyMap()), throughPivot(inBent.model, emptyMap()), LANDING_TOLERANCE_PX, "pivot")
	}

	@Test
	fun aParentThatCannotReachAChildReportsIt() {
		val atRoot = model()
		val moved = reparented(atRoot, collapsedId)
		val rehome = childrenRehomed(atRoot, moved, children)

		assertEquals(setOf(plainId, keyedId), rehome.unconvertedDrawables.toSet())
		assertEquals(setOf(innerId, pivotId), rehome.unconvertedDeformers.toSet())
		assertEquals(moved, rehome.model, "nothing is rewritten")
	}
}