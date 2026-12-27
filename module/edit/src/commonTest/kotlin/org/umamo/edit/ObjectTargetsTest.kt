package org.umamo.edit

import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.MeshChange
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what an Object-mode transform and Shift+D act on once warps and bones are objects: a meshed drawable, a warp
 * with a rest lattice, and a bone the default pose draws transform, everything else is skipped, an item inside a
 * moving warp or under or weighted to a moving bone follows it rather than moving twice, a Scale takes an axis
 * lock whether or not it moves a bone, nothing is moved from under an unkeyed pose, and a duplicate copies warps,
 * bones, and parts with their contents too, its copies keeping the hierarchy, masks, and glue among themselves.
 */
class ObjectTargetsTest {
	private val parameter = ParameterId("P")
	private val part = PartId("part")
	private val art = DrawableId("art")
	private val inner = DrawableId("inner")
	private val cage = DeformerId("cage")
	private val child = DeformerId("child")
	private val bare = DeformerId("bare")
	private val turn = DeformerId("turn")
	private val tip = DeformerId("tip")
	private val sleeve = DeformerId("sleeve")
	private val caged = DeformerId("caged")
	private val hidden = DeformerId("hidden")
	private val held = DrawableId("held")
	private val bound = DrawableId("bound")

	/**
	 * A 1 x 1 warp keyed at -1 and 1 on one lattice, or with no grid when [keyed] is false.
	 *
	 * @param DeformerId  id     The warp.
	 * @param DeformerId? parent Its parent.
	 * @param Boolean     keyed  Whether it carries a lattice.
	 * @return Deformer.Warp The warp.
	 */
	private fun warp(id: DeformerId, parent: DeformerId?, keyed: Boolean = true): Deformer.Warp {
		val points = floatArrayOf(0f, 0f, 40f, 0f, 0f, 40f, 40f, 40f)

		return SessionTestModels.keyedWarp(id, 1, 1, parameter, if (keyed) floatArrayOf(-1f, 1f) else null, parent, part) { points }
	}

	/**
	 * A quad of art under [parent].
	 *
	 * @param DrawableId  id     The drawable.
	 * @param DeformerId? parent Its parent deformer.
	 * @return Drawable The drawable.
	 */
	private fun quad(id: DrawableId, parent: DeformerId?): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), FloatArray(8), intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
		)

	/**
	 * A bone under [parent] keyed on two keys holding one pivot.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent Its parent.
	 * @param FloatArray  keys   Its two keys; the parameter's default is 0, so keys that do not bracket 0 hide it at rest.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?, keys: FloatArray = floatArrayOf(-1f, 1f)): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = part,
			baseAngle = 0f,
			geometryGrid =
				KeyformGrid(
					listOf(KeyformAxis(parameter, keys)),
					listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0f, 0f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0f, 0f, 0f, 1f))),
				),
		)

	/**
	 * The rig: art at the root; a cage with art, a child warp, and a bone inside it; a warp with no lattice; a bone
	 * with art, another bone, and a warp under it; and a bone the default pose hides.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(parameter, "P", -1f, 1f, 0f)),
			parts = listOf(Part(part, "Part", listOf(OrgChild.Drawable(art), OrgChild.Drawable(inner), OrgChild.Drawable(held)))),
			deformers =
				listOf(
					warp(cage, null),
					warp(child, cage),
					warp(bare, null, keyed = false),
					bone(turn, null),
					bone(tip, turn),
					warp(sleeve, turn),
					bone(caged, cage),
					bone(hidden, null, floatArrayOf(0.5f, 1f)),
				),
			drawables = listOf(quad(art, null), quad(inner, cage), quad(held, turn)),
			rootChildren = listOf(OrgChild.Part(part)),
			rootPartId = null,
		)

	/**
	 * A selection of [targets], the last active.
	 *
	 * @param List<SelectionTarget> targets The targets.
	 * @return Selection The selection.
	 */
	private fun selecting(vararg targets: SelectionTarget): Selection = Selection(targets.toSet(), targets.lastOrNull())

	/**
	 * What [kind] about [pivotMode] moves of [selection] on the rig; a Grab about the Median Point unless a case says
	 * otherwise.
	 *
	 * @param Selection          selection The selection.
	 * @param PuppetModel        model     The rig.
	 * @param MeshOperatorKind   kind      The operator.
	 * @param TransformPivotMode pivotMode The pivot mode.
	 * @return TransformTargets? The targets, or null when nothing is transformable.
	 */
	private fun targetsOf(
		selection: Selection,
		model: PuppetModel,
		kind: MeshOperatorKind = MeshOperatorKind.Grab,
		pivotMode: TransformPivotMode = TransformPivotMode.MedianPoint,
	): TransformTargets? = eligibleTransformTargets(selection, model, kind, pivotMode)

	@Test
	fun drawablesWarpsAndBonesTransformAndTheRestIsSkipped() {
		val everything =
			selecting(
				SelectionTarget.Drawable(art),
				SelectionTarget.Deformer(cage),
				SelectionTarget.Deformer(bare),
				SelectionTarget.Deformer(turn),
				SelectionTarget.Deformer(hidden),
				SelectionTarget.Part(part),
			)
		val targets = assertNotNull(targetsOf(everything, model()))

		assertEquals(listOf(art), targets.drawableIds)
		assertEquals(listOf(cage), targets.warpIds, "a warp with no lattice is skipped")
		assertEquals(listOf(turn), targets.boneIds, "a bone the default pose hides and a part are skipped")
		assertNull(
			targetsOf(selecting(SelectionTarget.Deformer(bare), SelectionTarget.Deformer(hidden), SelectionTarget.Part(part)), model()),
			"nothing transformable blocks the gesture",
		)
	}

	@Test
	fun anItemInsideAMovingWarpMovesOnceWithIt() {
		val withCage = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(inner), SelectionTarget.Deformer(child), SelectionTarget.Deformer(cage)), model()))
		assertTrue(withCage.drawableIds.isEmpty(), "the art inside follows the cage")
		assertEquals(listOf(cage), withCage.warpIds, "and so does the warp inside")

		val alone = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(inner), SelectionTarget.Deformer(child)), model()))
		assertEquals(listOf(inner), alone.drawableIds, "without the cage, they move on their own")
		assertEquals(listOf(child), alone.warpIds)
	}

	@Test
	fun anItemUnderAMovingBoneMovesOnceWithIt() {
		val withBone =
			assertNotNull(
				targetsOf(selecting(SelectionTarget.Drawable(held), SelectionTarget.Deformer(tip), SelectionTarget.Deformer(sleeve), SelectionTarget.Deformer(turn)), model()),
			)
		assertTrue(withBone.drawableIds.isEmpty(), "the art under the bone follows it")
		assertTrue(withBone.warpIds.isEmpty(), "and so does the warp under it")
		assertEquals(listOf(turn), withBone.boneIds, "and the bone on it")

		val alone = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(held), SelectionTarget.Deformer(tip), SelectionTarget.Deformer(sleeve)), model()))
		assertEquals(listOf(held), alone.drawableIds, "without the bone, they move on their own")
		assertEquals(listOf(sleeve), alone.warpIds)
		assertEquals(listOf(tip), alone.boneIds)

		val insideCage = assertNotNull(targetsOf(selecting(SelectionTarget.Deformer(caged), SelectionTarget.Deformer(cage)), model()))
		assertEquals(listOf(cage), insideCage.warpIds)
		assertTrue(insideCage.boneIds.isEmpty(), "a bone inside a moving warp follows the warp")
	}

	/**
	 * The rig with one more quad at the root, its first two vertices weighted to the tip bone.
	 *
	 * @return PuppetModel The model.
	 */
	private fun modelWithSkinnedArt(): PuppetModel {
		val rig = model()
		val skin = SkinBinding(listOf(SkinInfluence(tip, intArrayOf(0, 1), floatArrayOf(1f, 0.5f), FloatArray(4))))

		return rig.copy(
			parts = rig.parts.map { existing -> existing.copy(children = existing.children + OrgChild.Drawable(bound)) },
			drawables = rig.drawables + quad(bound, null).copy(skin = skin),
		)
	}

	@Test
	fun aSkinnedDrawableMovesOnceWithABoneItIsWeightedTo() {
		val rig = modelWithSkinnedArt()

		val withItsBone = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(bound), SelectionTarget.Deformer(tip)), rig))
		assertTrue(withItsBone.drawableIds.isEmpty(), "the art weighted to the bone follows it")
		assertEquals(listOf(tip), withItsBone.boneIds)

		val withTheBoneAbove = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(bound), SelectionTarget.Deformer(turn)), rig))
		assertTrue(withTheBoneAbove.drawableIds.isEmpty(), "and follows the bone that bone is on")

		val alone = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(bound)), rig))
		assertEquals(listOf(bound), alone.drawableIds, "without a bone of its own moving, it moves on its own")

		val besideAnother = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(bound), SelectionTarget.Deformer(cage)), rig))
		assertEquals(listOf(bound), besideAnother.drawableIds, "a deformer it is not weighted to does not carry it")
	}

	@Test
	fun aSkinnedDrawableIsNotMovedFromUnderAPoseHeldOnABoneItIsWeightedTo() {
		val rig = modelWithSkinnedArt()
		val alone = assertNotNull(targetsOf(selecting(SelectionTarget.Drawable(bound)), rig))

		assertTrue(alone.sitUnderHeldPose(rig, DeformerFormOverrides(pivots = mapOf(tip to RotationPivotForm(0f, 0f, 90f, 1f)))), "a pose held on its bone")
		assertTrue(alone.sitUnderHeldPose(rig, DeformerFormOverrides(pivots = mapOf(turn to RotationPivotForm(0f, 0f, 90f, 1f)))), "and one held above its bone")
		assertFalse(alone.sitUnderHeldPose(rig, DeformerFormOverrides(pivots = mapOf(caged to RotationPivotForm(0f, 0f, 90f, 1f)))), "a pose on a bone it is not weighted to")

		val session = EditorSession(rig)
		holdPose(session, turn)
		session.setSelection(selecting(SelectionTarget.Drawable(bound)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")

		assertNull(session.activeObjectOperator.value, "the gesture is refused")
		assertEquals("notice.transform.underUnkeyedPose", session.notice.value?.messageKey)
	}

	@Test
	fun aRotateAboutIndividualOriginsTurnsEverySelectedBone() {
		val chain = selecting(SelectionTarget.Drawable(held), SelectionTarget.Deformer(tip), SelectionTarget.Deformer(sleeve), SelectionTarget.Deformer(caged), SelectionTarget.Deformer(cage), SelectionTarget.Deformer(turn))

		val curled = assertNotNull(targetsOf(chain, model(), MeshOperatorKind.Rotate, TransformPivotMode.IndividualOrigins))
		assertEquals(listOf(tip, caged, turn), curled.boneIds, "each bone turns about its own head, under a moving bone or warp or not")
		assertEquals(listOf(cage), curled.warpIds, "a warp under a moving bone still follows it")
		assertTrue(curled.drawableIds.isEmpty(), "and so does the art")

		val grabbed = assertNotNull(targetsOf(chain, model(), MeshOperatorKind.Grab, TransformPivotMode.IndividualOrigins))
		assertEquals(listOf(turn), grabbed.boneIds, "a Grab about the same pivot moves each bone once")
		val turned = assertNotNull(targetsOf(chain, model(), MeshOperatorKind.Rotate, TransformPivotMode.MedianPoint))
		assertEquals(listOf(turn), turned.boneIds, "and so does a Rotate about any other")
	}

	@Test
	fun aWarpOrABoneAloneLatchesTheObjectTransform() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Deformer(cage)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind, "a warp is something to move")

		session.clearObjectOperator()
		session.setSelection(selecting(SelectionTarget.Deformer(turn)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind, "and so is a bone")

		session.clearObjectOperator()
		session.setSelection(selecting(SelectionTarget.Deformer(hidden)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertNull(session.activeObjectOperator.value)
		assertEquals("notice.transform.onlyDrawables", session.notice.value?.messageKey, "a bone the default pose hides says what can move")
	}

	@Test
	fun aScaleTakesAnAxisLockWhateverItMoves() {
		val session = EditorSession(model())
		val selections =
			listOf(
				"a bone" to selecting(SelectionTarget.Deformer(turn)),
				"a bone with art beside it" to selecting(SelectionTarget.Drawable(art), SelectionTarget.Deformer(turn)),
				"art and a warp" to selecting(SelectionTarget.Drawable(art), SelectionTarget.Deformer(cage)),
			)

		for ((label, selection) in selections) {
			for (kind in listOf(MeshOperatorKind.Scale, MeshOperatorKind.Grab)) {
				session.setSelection(selection)
				session.beginObjectOperator(kind, "area")
				assertNotNull(session.activeObjectOperator.value, "$label: the $kind must actually latch")
				session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
				assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value, "$label: a $kind locks to the axis")
				session.clearObjectOperator()
			}
		}
	}

	@Test
	fun aBoneIsNotMovedWhileTheRigIsPosed() {
		val session = EditorSession(model(), mapOf(parameter to 0.5f))
		session.setSelection(selecting(SelectionTarget.Deformer(turn)))

		session.beginObjectOperator(MeshOperatorKind.Grab, "area")

		assertNull(session.activeObjectOperator.value)
		assertEquals("notice.transform.deformed", session.notice.value?.messageKey, "the same refusal a warp gets")
	}

	/**
	 * Holds [pivot] on [boneId] as an unkeyed pose.
	 *
	 * @param EditorSession     session The session.
	 * @param DeformerId        boneId  The bone to pose.
	 * @param RotationPivotForm pivot   Its pivot.
	 */
	private fun holdPose(session: EditorSession, boneId: DeformerId, pivot: RotationPivotForm = RotationPivotForm(0f, 0f, 90f, 1f)) {
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(boneId), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(boneId to pivot)))
	}

	@Test
	fun nothingIsMovedFromUnderAnUnkeyedPose() {
		val session = EditorSession(model())
		holdPose(session, turn)

		for (target in listOf(SelectionTarget.Drawable(held), SelectionTarget.Deformer(tip), SelectionTarget.Deformer(sleeve))) {
			session.setSelection(selecting(target))
			session.beginObjectOperator(MeshOperatorKind.Grab, "area")

			assertNull(session.activeObjectOperator.value, "$target sits under the posed bone, where no key puts it")
			assertEquals("notice.transform.underUnkeyedPose", session.notice.value?.messageKey)
		}

		session.setSelection(selecting(SelectionTarget.Drawable(art), SelectionTarget.Deformer(cage)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind, "what no posed deformer holds moves as ever")

		session.clearObjectOperator()
		session.setSelection(selecting(SelectionTarget.Drawable(held), SelectionTarget.Deformer(turn)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind, "the bone holding the pose moves itself, its art following, and gives the pose up")

		session.clearObjectOperator()
		session.setSelection(selecting(SelectionTarget.Drawable(art), SelectionTarget.Drawable(held)))
		session.beginObjectOperator(MeshOperatorKind.Grab, "area")
		assertNull(session.activeObjectOperator.value, "one item under the pose refuses the whole gesture, and says why")
	}

	@Test
	fun aHeldPoseCountsAboveAnItemAndNotOnADeformerThatMoves() {
		val rig = model()
		val posed = DeformerFormOverrides(pivots = mapOf(turn to RotationPivotForm(0f, 0f, 90f, 1f)))

		assertTrue(posed.posesUnder(rig, turn), "the bone holding the pose poses what is under it")
		assertTrue(posed.posesUnder(rig, tip), "and what is under a bone on it")
		assertFalse(posed.posesUnder(rig, cage) || posed.posesUnder(rig, null), "and nothing else")

		val under = assertNotNull(targetsOf(selecting(SelectionTarget.Deformer(tip)), rig))
		assertTrue(under.sitUnderHeldPose(rig, posed))
		assertFalse(under.sitUnderHeldPose(rig, DeformerFormOverrides.Empty), "with nothing held, nothing is posed")

		val itself = assertNotNull(targetsOf(selecting(SelectionTarget.Deformer(turn)), rig))
		assertFalse(itself.sitUnderHeldPose(rig, posed), "a pose the moving bone holds itself is the move's to give up")

		val curled = assertNotNull(targetsOf(selecting(SelectionTarget.Deformer(tip), SelectionTarget.Deformer(turn)), rig, MeshOperatorKind.Rotate, TransformPivotMode.IndividualOrigins))
		assertEquals(listOf(tip, turn), curled.boneIds, "precondition: both bones turn about their own heads")
		assertFalse(curled.sitUnderHeldPose(rig, posed), "a bone under one that moves with it reads that bone's keys, as the move leaves them")
	}

	@Test
	fun theTransformChangeListsItsWarps() {
		val change = MeshChange.TransformObjects(listOf(art), MeshOperatorKind.Rotate, listOf(cage))

		assertEquals("change.object.rotate", change.labelKey)
		assertEquals(listOf(cage), change.deformerIds)
		assertEquals("change.drawable.duplicate", DrawableChange.Duplicate(listOf(art)).labelKey)
		assertEquals("change.object.duplicate", DrawableChange.Duplicate(listOf(art), listOf(cage)).labelKey)
		assertEquals("change.object.duplicate", DrawableChange.Duplicate(listOf(art), partIds = listOf(part)).labelKey)
	}

	@Test
	fun aDuplicateCopiesWarpsAndKeepsTheHierarchyAmongTheCopies() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Drawable(inner), SelectionTarget.Deformer(cage)))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		val copies = session.duplicateSelectedObjects()

		val model = session.model.value
		val cageCopy = DeformerId("cage_001")
		val innerCopy = DrawableId("inner_001")
		assertEquals(listOf<SelectionTarget>(SelectionTarget.Drawable(innerCopy), SelectionTarget.Deformer(cageCopy)), copies)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.object.duplicate", session.historyView.value.steps.last().labelKey)
		val copiedWarp = model.deformers.single { deformer -> deformer.id == cageCopy } as Deformer.Warp
		val sourceWarp = model.deformers.single { deformer -> deformer.id == cage } as Deformer.Warp
		assertNull(copiedWarp.parent, "the cage copy keeps its source's parent")
		assertSame(sourceWarp.geometryGrid!!.cells.first().form, copiedWarp.geometryGrid!!.cells.first().form, "with the same forms")
		assertEquals(cageCopy, model.drawables.single { drawable -> drawable.id == innerCopy }.parentDeformerId, "the art copy goes inside the cage copy")
		assertEquals(cage, model.drawables.single { drawable -> drawable.id == inner }.parentDeformerId, "the original stays inside the original")
		assertEquals(cage, model.deformers.single { deformer -> deformer.id == child }.parent, "an unselected child stays with the original, uncopied")
		assertTrue(model.deformers.none { deformer -> deformer.id == DeformerId("child_001") })
		assertEquals(SelectionTarget.Deformer(cageCopy), session.selection.value.active, "the active original's copy is active")

		session.undo()
		assertSame(before, session.model.value, "undo removes every copy")
	}

	@Test
	fun aCopiedChildWarpGoesUnderItsParentsCopy() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Deformer(child), SelectionTarget.Deformer(cage)))

		session.duplicateSelectedObjects()

		val model = session.model.value
		assertEquals(DeformerId("cage_001"), model.deformers.single { deformer -> deformer.id == DeformerId("child_001") }.parent)
	}

	@Test
	fun aDuplicateCopiesABoneWithItsKeysAndItsLength() {
		val rig = model()
		val session = EditorSession(rig.copy(deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == turn) deformer.copy(baseAngle = 30f, length = 55f) else deformer }))
		session.setSelection(selecting(SelectionTarget.Deformer(turn)))
		val before = session.model.value

		val copies = session.duplicateSelectedObjects()

		val model = session.model.value
		val turnCopy = DeformerId("turn_001")
		assertEquals(listOf<SelectionTarget>(SelectionTarget.Deformer(turnCopy)), copies)
		assertEquals("change.object.duplicate", session.historyView.value.steps.last().labelKey)
		val source = model.deformers.single { deformer -> deformer.id == turn } as Deformer.Rotation
		val copy = model.deformers.single { deformer -> deformer.id == turnCopy } as Deformer.Rotation
		assertEquals(model.deformers.indexOf(source) + 1, model.deformers.indexOf(copy), "the copy sits right after its source")
		assertNull(copy.parent, "under its source's parent")
		assertEquals(30f, copy.baseAngle)
		assertEquals(55f, copy.length)
		val sourceGrid = assertNotNull(source.geometryGrid)
		val copyGrid = assertNotNull(copy.geometryGrid)
		assertEquals(sourceGrid.axes.map { axis -> axis.parameterId to axis.keys.toList() }, copyGrid.axes.map { axis -> axis.parameterId to axis.keys.toList() }, "keyed as its source is")
		assertTrue(sourceGrid.cells.indices.all { cellIndex -> copyGrid.cells[cellIndex] !== sourceGrid.cells[cellIndex] }, "in cells of its own")
		assertTrue(sourceGrid.cells.indices.all { cellIndex -> copyGrid.cells[cellIndex].form === sourceGrid.cells[cellIndex].form }, "holding the same forms")
		assertEquals(turn, model.deformers.single { deformer -> deformer.id == tip }.parent, "what is under the bone stays with the original, uncopied")
		assertTrue(model.deformers.none { deformer -> deformer.id == DeformerId("tip_001") })
		assertEquals(turn, model.drawables.single { drawable -> drawable.id == held }.parentDeformerId)
		assertEquals(SelectionTarget.Deformer(turnCopy), session.selection.value.active, "the copy is what is selected")

		session.undo()
		assertSame(before, session.model.value, "undo removes the copy")
	}

	/**
	 * Shift+D on the copy it just made takes the next number, for a bone and for a warp, in the id and in the name: the
	 * copy the duplicate leaves selected is what the next Shift+D copies, so a name numbered whole would grow each time.
	 */
	@Test
	fun aCopyOfACopiedDeformerCountsUp() {
		for (sourceId in listOf(turn, cage)) {
			val session = EditorSession(model())
			val sourceName = session.model.value.deformers.single { deformer -> deformer.id == sourceId }.name
			session.setSelection(selecting(SelectionTarget.Deformer(sourceId)))

			val first = session.duplicateSelectedObjects()
			val second = session.duplicateSelectedObjects()
			val third = session.duplicateSelectedObjects()

			assertEquals(listOf<SelectionTarget>(SelectionTarget.Deformer(DeformerId("${sourceId.raw}_001"))), first)
			assertEquals(listOf<SelectionTarget>(SelectionTarget.Deformer(DeformerId("${sourceId.raw}_002"))), second, "the copy of the copy counts up")
			assertEquals(listOf<SelectionTarget>(SelectionTarget.Deformer(DeformerId("${sourceId.raw}_003"))), third)
			val nameOf = { id: String -> session.model.value.deformers.single { deformer -> deformer.id == DeformerId(id) }.name }
			assertEquals(listOf("$sourceName.001", "$sourceName.002", "$sourceName.003"), listOf(1, 2, 3).map { number -> nameOf("${sourceId.raw}_00$number") }, "and so do the names")
		}
	}

	@Test
	fun aCopiedChainOfBonesKeepsItsHierarchy() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Deformer(tip), SelectionTarget.Deformer(turn)))

		session.duplicateSelectedObjects()

		val model = session.model.value
		assertEquals(DeformerId("turn_001"), model.deformers.single { deformer -> deformer.id == DeformerId("tip_001") }.parent, "the lower copy goes under the upper copy")
		assertNull(model.deformers.single { deformer -> deformer.id == DeformerId("turn_001") }.parent)
		assertEquals(turn, model.deformers.single { deformer -> deformer.id == tip }.parent, "the originals stay as they were")
	}

	@Test
	fun whatIsCopiedWithItsBoneGoesUnderTheBonesCopy() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Drawable(held), SelectionTarget.Deformer(sleeve), SelectionTarget.Deformer(turn)))

		session.duplicateSelectedObjects()

		val model = session.model.value
		val turnCopy = DeformerId("turn_001")
		assertEquals(turnCopy, model.drawables.single { drawable -> drawable.id == DrawableId("held_001") }.parentDeformerId, "the art copy")
		assertEquals(turnCopy, model.deformers.single { deformer -> deformer.id == DeformerId("sleeve_001") }.parent, "the warp copy")
		assertEquals(turn, model.drawables.single { drawable -> drawable.id == held }.parentDeformerId)
	}

	/** The deformers filed in a part are not copied with it, so the copied art is still under the original ones. */
	@Test
	fun aDuplicatedPartBringsItsContentsAndAGrabMovesThem() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Part(part)))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		val copies = session.duplicateSelectedObjects()

		val model = session.model.value
		val partCopy = PartId("part_001")
		val drawableCopies = listOf("art_001", "inner_001", "held_001").map(::DrawableId)
		assertEquals(listOf(SelectionTarget.Part(partCopy)) + drawableCopies.map { id -> SelectionTarget.Drawable(id) }, copies)
		assertEquals(listOf<OrgChild>(OrgChild.Part(part), OrgChild.Part(partCopy)), model.rootChildren, "beside its source")
		assertEquals(drawableCopies.map { id -> OrgChild.Drawable(id) }, model.partById.getValue(partCopy).children)
		assertEquals(before.partById.getValue(part), model.partById.getValue(part), "the source holds what it held")
		assertEquals(before.deformers, model.deformers)
		assertEquals(cage, model.drawables.single { drawable -> drawable.id == DrawableId("inner_001") }.parentDeformerId)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.object.duplicate", session.historyView.value.steps.last().labelKey)

		assertEquals(Selection(copies.toSet(), SelectionTarget.Part(partCopy)), session.selection.value)
		assertEquals(drawableCopies, assertNotNull(targetsOf(session.selection.value, model)).drawableIds, "a Grab takes the copies alone")
		session.beginObjectOperator(MeshOperatorKind.Grab, "viewport-1")
		assertEquals(MeshOperatorKind.Grab, session.activeObjectOperator.value?.kind)
		session.clearActiveOperator()

		session.undo()
		assertSame(before, session.model.value)
	}

	/** The copy stays selected with what it holds, so the next Shift+D copies both and must not nest or repeat them. */
	@Test
	fun aPartDuplicatedAgainCountsUpBesideTheLast() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Drawable(art), SelectionTarget.Part(part)))

		repeat(3) { session.duplicateSelectedObjects() }

		val model = session.model.value
		assertEquals(listOf("part", "part_001", "part_002", "part_003").map { id -> OrgChild.Part(PartId(id)) }, model.rootChildren)
		assertEquals(3 * 4, model.drawables.size)

		for (number in 1..3) {
			assertEquals(listOf("art_00$number", "inner_00$number", "held_00$number").map { id -> OrgChild.Drawable(DrawableId(id)) }, model.partById.getValue(PartId("part_00$number")).children)
		}
	}

	@Test
	fun aBoneCopiedWithTheWarpItSitsInGoesInsideTheWarpsCopy() {
		val session = EditorSession(model())
		session.setSelection(selecting(SelectionTarget.Deformer(caged), SelectionTarget.Deformer(cage)))

		session.duplicateSelectedObjects()

		assertEquals(DeformerId("cage_001"), session.model.value.deformers.single { deformer -> deformer.id == DeformerId("caged_001") }.parent)
	}

	/**
	 * The rig with the root art clipped by the art in the cage and glued to the art under the bone.
	 *
	 * @return PuppetModel The model.
	 */
	private fun modelWithMaskAndGlue(): PuppetModel {
		val rig = model()

		return rig.copy(
			drawables = rig.drawables.map { drawable -> if (drawable.id == art) drawable.copy(maskedBy = listOf(inner)) else drawable },
			glues = listOf(Glue(art, held, listOf(GluePair(0, 1, 0.5f, 0.5f)))),
		)
	}

	/**
	 * Duplicates [ids] in the rig with a mask and glue, as Shift+D does.
	 *
	 * @param List<DrawableId> ids The drawables to select.
	 * @return PuppetModel The model afterwards.
	 */
	private fun duplicating(ids: List<DrawableId>): PuppetModel {
		val session = EditorSession(modelWithMaskAndGlue())
		session.setSelection(selecting(*ids.map { id -> SelectionTarget.Drawable(id) }.toTypedArray()))
		assertEquals(ids.size, session.duplicateSelectedObjects().size, "precondition: every selected drawable was copied")

		return session.model.value
	}

	@Test
	fun aDuplicateIsClippedByTheMasksCopyOnlyWhenTheMaskWasCopiedToo() {
		val artCopy = DrawableId("art_001")
		val masksOf = { model: PuppetModel, id: DrawableId -> model.drawables.single { drawable -> drawable.id == id }.maskedBy }

		val together = duplicating(listOf(art, inner))
		assertEquals(listOf(DrawableId("inner_001")), masksOf(together, artCopy), "copied with its mask, the copy is clipped by the mask's copy")
		assertEquals(listOf(inner), masksOf(together, art), "and the original by the original")

		assertEquals(listOf(inner), masksOf(duplicating(listOf(art)), artCopy), "copied without its mask, the copy is clipped by the original mask")
		assertEquals(listOf(inner), masksOf(duplicating(listOf(inner)), art), "a copy of the mask alone clips nothing")
	}

	@Test
	fun aDuplicateIsGluedOnlyToAMeshCopiedWithIt() {
		val together = duplicating(listOf(art, held))
		assertEquals(listOf(art to held, DrawableId("art_001") to DrawableId("held_001")), together.glues.map { glue -> glue.meshA to glue.meshB }, "the copies are glued to each other")
		assertEquals(together.glues.first().pairs, together.glues.last().pairs, "at the same vertices")

		for (alone in listOf(art, held)) {
			assertEquals(listOf(art to held), duplicating(listOf(alone)).glues.map { glue -> glue.meshA to glue.meshB }, "a copy of $alone alone is glued to nothing")
		}
	}
}