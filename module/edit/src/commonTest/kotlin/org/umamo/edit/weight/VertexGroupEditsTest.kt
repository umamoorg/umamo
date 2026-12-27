package org.umamo.edit.weight

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.withParameter
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The session's weight edits: a group added and removed, the active group and the locks it remembers, Assign and the
 * tools over all of a vertex's weights with their rows on the operation strip, what those tools act on in each mode,
 * and a group's members selected and deselected.
 *
 * The rig is three two-triangle meshes under a head bone, v0 (0,0), v1 (2,0), v2 (0,2), v3 (2,2).  The strip has an
 * upper bone's group over v0 and v1 and a lower bone's over v1 and v3, so v1 is a seam between the two and v2 is its
 * parent's.  The sleeve has v0 under three bones and its parent at once.  The plain mesh has no group, and a fourth
 * drawable has no mesh at all.
 */
class VertexGroupEditsTest {
	private val head = DeformerId("head")
	private val upper = DeformerId("upper")
	private val lower = DeformerId("lower")
	private val side = DeformerId("side")
	private val cage = DeformerId("cage")
	private val strip = DrawableId("strip")
	private val sleeve = DrawableId("sleeve")
	private val plain = DrawableId("plain")
	private val bare = DrawableId("bare")
	private val everyVertex = intArrayOf(0, 1, 2, 3)

	/** Where every mesh vertex rests under the deformer a test has vertices join. */
	private val joinRests = FloatArray(8) { componentIndex -> 500f + componentIndex }

	/**
	 * An influence whose members rest at [base] plus their vertex index.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @param IntArray   vertices   The member vertices, ascending.
	 * @param FloatArray weights    One weight per member.
	 * @param Float      base       The deformer's own number.
	 * @return SkinInfluence The influence.
	 */
	private fun influence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray, base: Float): SkinInfluence =
		SkinInfluence(deformerId, vertices, weights, FloatArray(vertices.size * 2) { componentIndex -> base + vertices[componentIndex / 2] })

	/**
	 * One of the rig's meshes, under the head bone.
	 *
	 * @param DrawableId   id   The drawable.
	 * @param SkinBinding? skin Its skin.
	 * @return Drawable The drawable.
	 */
	private fun mesh(id: DrawableId, skin: SkinBinding?): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = head,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 2f, 2f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), intArrayOf(0, 1, 2, 1, 3, 2)),
			geometryGrid = null,
			skin = skin,
		)

	/**
	 * An unkeyed bone.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent The deformer it hangs from.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?): Deformer.Rotation =
		Deformer.Rotation(id = id, name = id.raw, parent = parent, partId = null, baseAngle = 0f, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))))

	private val stripSkin =
		SkinBinding(
			listOf(
				influence(upper, intArrayOf(0, 1), floatArrayOf(1f, 0.5f), 100f),
				influence(lower, intArrayOf(1, 3), floatArrayOf(0.5f, 1f), 200f),
			),
		)

	private val sleeveSkin =
		SkinBinding(
			listOf(
				influence(upper, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f), 100f),
				influence(lower, intArrayOf(0), floatArrayOf(0.125f), 200f),
				influence(side, intArrayOf(0), floatArrayOf(0.125f), 300f),
			),
		)

	private val rig =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers =
				listOf(
					bone(head, null),
					bone(upper, head),
					bone(lower, upper),
					bone(side, head),
					Deformer.Warp(id = cage, name = cage.raw, parent = head, partId = null, rows = 2, columns = 2, isQuadTransform = false, geometryGrid = null),
				),
			drawables = listOf(mesh(strip, stripSkin), mesh(sleeve, sleeveSkin), mesh(plain, null), mesh(bare, null).copy(mesh = null)),
			rootChildren = listOf(OrgChild.Drawable(strip), OrgChild.Drawable(sleeve), OrgChild.Drawable(plain)),
			rootPartId = null,
		)

	/**
	 * A session in Edit mode over the given meshes, the first of them active.
	 *
	 * @param List<DrawableId> drawableIds The meshes to edit.
	 * @return EditorSession The session.
	 */
	private fun editing(drawableIds: List<DrawableId>): EditorSession {
		val session = EditorSession(rig)
		session.setSelection(Selection(drawableIds.mapTo(LinkedHashSet()) { drawableId -> SelectionTarget.Drawable(drawableId) }, SelectionTarget.Drawable(drawableIds.first())))
		session.setMode(EditorMode.Edit)
		assertEquals(drawableIds.toSet(), session.meshSelection.value.drawableIds.toSet(), "the session edits the meshes asked for")
		assertEquals(drawableIds.first(), session.weightEditDrawableId())

		return session
	}

	/**
	 * Adds vertices of a mesh to the Edit selection.
	 *
	 * @param EditorSession session    The session.
	 * @param DrawableId    drawableId The mesh.
	 * @param Int           vertices   The vertices.
	 */
	private fun select(session: EditorSession, drawableId: DrawableId, vararg vertices: Int) {
		for (vertexIndex in vertices) {
			session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, drawableId, MeshElement.Vertex(vertexIndex)))
		}
	}

	/**
	 * A drawable's skin as the session's model has it.
	 *
	 * @param EditorSession session    The session.
	 * @param DrawableId    drawableId The drawable.
	 * @return SkinBinding? The skin.
	 */
	private fun skinOf(session: EditorSession, drawableId: DrawableId): SkinBinding? = session.model.value.drawables.first { drawable -> drawable.id == drawableId }.skin

	/**
	 * The weight a deformer's group holds of a vertex.
	 *
	 * @param EditorSession session     The session.
	 * @param DrawableId    drawableId  The drawable.
	 * @param DeformerId    deformerId  The deformer.
	 * @param Int           vertexIndex The vertex.
	 * @return Float? The weight, or null when the vertex is not in the group.
	 */
	private fun weight(session: EditorSession, drawableId: DrawableId, deformerId: DeformerId, vertexIndex: Int): Float? =
		skinOf(session, drawableId)?.weightsAt(vertexIndex)?.firstOrNull { entry -> entry.deformerId == deformerId }?.weight

	/**
	 * How many steps the session's history holds.
	 *
	 * @param EditorSession session The session.
	 * @return Int The step count, the opening entry included.
	 */
	private fun steps(session: EditorSession): Int = session.historyView.value.steps.size

	/**
	 * Asserts every drawable's skin in the session breaks none of a skin's rules.
	 *
	 * @param EditorSession session The session.
	 */
	private fun assertSound(session: EditorSession) {
		for (drawable in session.model.value.drawables) {
			assertEquals(emptyList(), drawable.skinProblems(), drawable.id.raw)
		}
	}

	@Test
	fun aGroupIsAddedWithNoVertexAndMadeActiveInOneStep() {
		val session = EditorSession(rig)
		val before = steps(session)

		assertEquals(VertexGroupRef.ParentShare, session.activeVertexGroupOf(plain), "a mesh with no group has its parent's share alone")
		assertTrue(session.addVertexGroup(plain, cage), "a warp can be a group's deformer")

		val skin = assertNotNull(skinOf(session, plain))

		assertEquals(listOf(cage), skin.influences.map { influence -> influence.deformerId })
		assertEquals(0, skin.influences.single().memberCount)
		assertEquals(VertexGroupRef.OfDeformer(cage), session.activeVertexGroupOf(plain))
		assertEquals(before + 1, steps(session))
		assertEquals("change.weight.addGroup", session.historyView.value.steps.last().labelKey)
		assertSound(session)

		session.undo()

		assertNull(skinOf(session, plain))
		assertEquals(VertexGroupRef.ParentShare, session.activeVertexGroupOf(plain), "the remembered group is gone, so the active one falls back")

		session.redo()

		assertEquals(VertexGroupRef.OfDeformer(cage), session.activeVertexGroupOf(plain), "and it is active again once the group is back")

		assertTrue(session.addVertexGroup(strip, side))
		assertEquals(VertexGroupRef.OfDeformer(side), session.activeVertexGroupOf(strip), "a group added beside others is the active one, not the first")
	}

	@Test
	fun aGroupIsRefusedForTheParentARepeatAndADeformerTheModelLacks() {
		val session = EditorSession(rig)
		val before = steps(session)

		assertFalse(session.addVertexGroup(strip, head), "the parent already carries what the groups leave")
		assertFalse(session.addVertexGroup(strip, upper), "the strip has a group of it")
		assertFalse(session.addVertexGroup(strip, DeformerId("absent")))
		assertFalse(session.addVertexGroup(DrawableId("absent"), cage))
		assertFalse(session.addVertexGroup(bare, cage), "a drawable with no mesh has no vertex to put in a group")
		assertEquals(before, steps(session), "a refusal records nothing")
		assertSame(rig, session.model.value)
	}

	@Test
	fun theCandidatesAreEveryBoneAndWarpButTheParentAndTheGroupsADrawableHas() {
		assertEquals(listOf(side, cage), rig.vertexGroupCandidates(strip).map { deformer -> deformer.id })
		assertEquals(listOf(upper, lower, side, cage), rig.vertexGroupCandidates(plain).map { deformer -> deformer.id })
		assertEquals(emptyList(), rig.vertexGroupCandidates(DrawableId("absent")))
		assertEquals(emptyList(), rig.vertexGroupCandidates(bare))
	}

	@Test
	fun aRemovedGroupGivesItsWeightBackAndTheLastOneTakesTheSkinWithIt() {
		val session = EditorSession(rig)

		session.removeVertexGroup(strip, upper)

		assertEquals(listOf(lower), assertNotNull(skinOf(session, strip)).influences.map { influence -> influence.deformerId })
		assertEquals(1f, assertNotNull(skinOf(session, strip)).parentWeightAt(0), "what the group held is the parent's again")
		assertEquals("change.weight.removeGroup", session.historyView.value.steps.last().labelKey)

		session.setLockedVertexGroups(strip, setOf(lower))
		session.removeVertexGroup(strip, lower)

		assertNull(skinOf(session, strip), "a drawable with no group has no skin, and a lock does not hold a group against removal")

		val before = steps(session)
		session.removeVertexGroup(strip, lower)

		assertEquals(before, steps(session), "removing a group that is not there records nothing")
	}

	@Test
	fun theActiveGroupIsTheRememberedOneWhileTheDrawableHasIt() {
		val session = EditorSession(rig)
		val before = steps(session)

		assertEquals(VertexGroupRef.OfDeformer(upper), session.activeVertexGroupOf(strip), "with nothing chosen the first group is active")

		session.setActiveVertexGroup(strip, VertexGroupRef.OfDeformer(lower))

		assertEquals(VertexGroupRef.OfDeformer(lower), session.activeVertexGroupOf(strip))
		assertEquals(VertexGroupRef.OfDeformer(upper), session.activeVertexGroupOf(sleeve), "each drawable has its own")

		session.setActiveVertexGroup(strip, VertexGroupRef.ParentShare)

		assertEquals(VertexGroupRef.ParentShare, session.activeVertexGroupOf(strip))

		session.setActiveVertexGroup(strip, VertexGroupRef.OfDeformer(side))

		assertEquals(VertexGroupRef.OfDeformer(upper), session.activeVertexGroupOf(strip), "a group the strip does not have is not its active one")
		assertNull(session.activeVertexGroupOf(DrawableId("absent")))
		assertNull(session.activeVertexGroupOf(bare), "a drawable with no mesh has no group to act on")
		assertEquals(before, steps(session), "making a group active is no undo step")
		assertFalse(session.dirty.value)
	}

	@Test
	fun locksAreKeptPerDrawableAndReadAgainstTheGroupsItHas() {
		val session = EditorSession(rig)

		session.setVertexGroupLocked(strip, lower, true)

		assertEquals(setOf(lower), session.lockedVertexGroupsOf(strip))
		assertEquals(emptySet(), session.lockedVertexGroupsOf(sleeve))

		session.invertVertexGroupLocks(strip)

		assertEquals(setOf(upper), session.lockedVertexGroupsOf(strip))

		session.lockAllVertexGroups(strip)

		assertEquals(setOf(upper, lower), session.lockedVertexGroupsOf(strip))

		session.setVertexGroupLocked(strip, upper, false)

		assertEquals(setOf(lower), session.lockedVertexGroupsOf(strip))

		session.setVertexGroupLocked(strip, upper, true)

		assertEquals(setOf(upper, lower), session.lockedVertexGroupsOf(strip), "locking one group leaves the other locked")

		session.setVertexGroupLocked(strip, upper, false)

		session.removeVertexGroup(strip, lower)

		assertEquals(emptySet(), session.lockedVertexGroupsOf(strip), "a lock of a group that is gone locks nothing")

		session.undo()

		assertEquals(setOf(lower), session.lockedVertexGroupsOf(strip), "and holds again once an undo brings the group back")

		session.unlockAllVertexGroups(strip)

		assertEquals(emptySet(), session.lockedVertexGroupsOf(strip))
		assertFalse(session.canUndo.value, "a lock is no undo step: with the remove undone there is nothing left to undo")
		assertEquals(session.autoNormalize.value, session.weightEditRulesOf(strip).autoNormalize)
	}

	@Test
	fun assignSettlesTheOtherWeightsByAutoNormalizeAsItStands() {
		val normalizing = EditorSession(rig)

		assertTrue(normalizing.autoNormalize.value, "Auto Normalize is on in a session that opens with nothing saved")
		assertTrue(normalizing.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(1), 0.25f, null))
		assertEquals(0.25f, weight(normalizing, strip, upper, 1))
		assertEquals(0.75f, weight(normalizing, strip, lower, 1), "the seam's other bone fills what is left")
		assertEquals("change.weight.assign", normalizing.historyView.value.steps.last().labelKey)
		assertSound(normalizing)

		val plainly = EditorSession(rig)
		plainly.setAutoNormalize(false)
		plainly.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(1), 0.25f, null)

		assertEquals(0.5f, weight(plainly, strip, lower, 1), "with it off the other bone is left as it was")
		assertEquals(0.25f, assertNotNull(skinOf(plainly, strip)).parentWeightAt(1), "and the parent takes the difference")
		assertSound(plainly)
	}

	@Test
	fun assignHoldsToTheDrawablesLocks() {
		val session = EditorSession(rig)
		session.setVertexGroupLocked(strip, lower, true)

		session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(1), 1f, null)

		assertEquals(0.5f, weight(session, strip, lower, 1), "the locked weight stays")
		assertEquals(0.5f, weight(session, strip, upper, 1), "and the assigned one is held to what it leaves")

		assertTrue(session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(1), 0.25f, null))
		assertEquals(0.5f, weight(session, strip, lower, 1), "Auto Normalize does not fill a locked group")
		assertEquals(0.25f, assertNotNull(skinOf(session, strip)).parentWeightAt(1), "so the parent takes what the assigned one let go")

		val before = steps(session)

		assertFalse(session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(lower), intArrayOf(1, 3), 0f, null), "a locked group is not assigned to")
		assertEquals(before, steps(session))
		assertSound(session)
	}

	@Test
	fun assignJoinsAVertexOnlyWithAPlaceToRest() {
		val session = EditorSession(rig)

		assertFalse(session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(2), 1f, null), "v2 is not in the group and was given nowhere to rest")
		assertTrue(session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(2), 1f, joinRests))

		val group = assertNotNull(skinOf(session, strip)).influences.first()

		assertContentEquals(intArrayOf(0, 1, 2), group.vertices)
		assertContentEquals(floatArrayOf(100f, 100f, 101f, 101f, 504f, 505f), group.restPositions, "v2 rests where it was handed")
		assertEquals(0f, assertNotNull(skinOf(session, strip)).parentWeightAt(2))
		assertSound(session)
	}

	@Test
	fun assignToTheParentsShareScalesTheBones() {
		val session = EditorSession(rig)

		assertTrue(session.assignVertexWeights(strip, VertexGroupRef.ParentShare, intArrayOf(1, 2), 0.5f, null))
		assertEquals(0.25f, weight(session, strip, upper, 1))
		assertEquals(0.25f, weight(session, strip, lower, 1))
		assertEquals(0.5f, assertNotNull(skinOf(session, strip)).parentWeightAt(1))
		assertEquals(1f, assertNotNull(skinOf(session, strip)).parentWeightAt(2), "a vertex no bone holds has nothing to scale")
		assertSound(session)

		val locked = EditorSession(rig)
		locked.setVertexGroupLocked(strip, lower, true)
		locked.assignVertexWeights(strip, VertexGroupRef.ParentShare, intArrayOf(1), 0.5f, null)

		assertEquals(0.5f, weight(locked, strip, lower, 1), "a locked group is not scaled")
		assertEquals(0f, weight(locked, strip, upper, 1), "so the unlocked one gives the parent all it asked for")
		assertSound(locked)
	}

	@Test
	fun anAssignThatChangesNothingIsNoStepAndStillShowsItsWeightRow() {
		val session = EditorSession(rig)
		val before = steps(session)

		assertFalse(session.assignVertexWeights(plain, VertexGroupRef.ParentShare, everyVertex, 0.5f, null), "a mesh with no group has no weight to set")
		assertFalse(session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(0), 1f, null, "area"), "v0 already gives the upper bone everything")
		assertEquals(before, steps(session))
		assertSame(rig, session.model.value)

		val shown = assertNotNull(session.adjustableOperation.value, "the rigger still sees that Assign ran")

		assertEquals("change.weight.assign", shown.change.labelKey)
		assertEquals("area", shown.areaId)
		assertEquals(assignParameters(1f), shown.parameters)

		session.adjustLastOperation(assignParameters(0.5f))

		assertEquals(0.5f, weight(session, strip, upper, 0), "a Weight that does change something lands")
		assertEquals(before + 1, steps(session), "as the step Assign had not recorded")
		assertEquals("change.weight.assign", session.historyView.value.steps.last().labelKey)
		assertEquals(0.5f, session.vertexGroupWeight.value, "and is the weight the next Assign gives")

		session.adjustLastOperation(assignParameters(0.25f))

		assertEquals(0.25f, weight(session, strip, upper, 0))
		assertEquals(before + 1, steps(session), "a second change rewrites that step")
		assertSound(session)
		session.undo()
		assertSame(rig, session.model.value, "one undo takes it all back")
	}

	/** The strip's Weight row runs the Assign again from where it started, so two adjustments do not add up. */
	@Test
	fun theWeightRowRunsTheAssignAgainFromWhereItStarted() {
		val session = EditorSession(rig)
		session.setVertexGroupWeight(0.25f)
		session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(1, 2), 0.25f, joinRests, areaId = "area")

		val record = assertNotNull(session.adjustableOperation.value, "the Assign is on the strip")
		val before = steps(session)

		assertEquals("area", record.areaId)
		assertEquals(assignParameters(0.25f), record.parameters)

		session.adjustLastOperation(assignParameters(1f))

		assertEquals(1f, weight(session, strip, upper, 1))
		assertEquals(0f, weight(session, strip, lower, 1))

		session.adjustLastOperation(assignParameters(0.75f))

		assertEquals(0.75f, weight(session, strip, upper, 1))
		assertEquals(0.25f, weight(session, strip, lower, 1), "a quarter of the vertex, not a quarter of what the last run left")
		assertEquals(0.75f, weight(session, strip, upper, 2), "the vertex that joined joins again")
		assertEquals(before, steps(session), "the step was amended in place")
		assertEquals(0.75f, session.vertexGroupWeight.value, "the row's weight is what the next Assign gives")
		assertSound(session)

		session.undo()

		assertSame(rig, session.model.value, "one undo takes the whole Assign back")
	}

	@Test
	fun verticesAreTakenOutOfOneGroupOrOfEveryUnlockedOne() {
		val session = EditorSession(rig)

		session.removeVerticesFromGroup(strip, lower, intArrayOf(1, 2))

		assertNull(weight(session, strip, lower, 1))
		assertEquals(1f, weight(session, strip, upper, 1), "Auto Normalize has the other bone fill what the vertex gave")
		assertEquals("change.weight.removeFromGroup", session.historyView.value.steps.last().labelKey)

		session.setVertexGroupLocked(sleeve, side, true)
		val before = steps(session)
		session.removeVerticesFromAllGroups(listOf(WeightTarget(strip, intArrayOf(0, 3)), WeightTarget(sleeve, intArrayOf(0))))

		assertEquals(emptyList(), assertNotNull(skinOf(session, strip)).weightsAt(0))
		assertEquals(emptyList(), assertNotNull(skinOf(session, strip)).weightsAt(3))
		assertEquals(listOf(side), assertNotNull(skinOf(session, sleeve)).weightsAt(0).map { entry -> entry.deformerId }, "the sleeve's locked group keeps its member")
		assertEquals(before + 1, steps(session), "every drawable in one step")
		assertEquals("change.weight.removeFromAllGroups", session.historyView.value.steps.last().labelKey)
		assertSound(session)
	}

	@Test
	fun everyGroupIsTakenOffInOneStepLockedOrNot() {
		val session = EditorSession(rig)
		session.setVertexGroupLocked(sleeve, side, true)
		val before = steps(session)
		session.removeAllVertexGroups(listOf(strip, sleeve))

		assertNull(skinOf(session, strip))
		assertNull(skinOf(session, sleeve))
		assertEquals(before + 1, steps(session), "both drawables in one step")
		assertEquals("change.weight.removeAllGroups", session.historyView.value.steps.last().labelKey)

		session.removeAllVertexGroups(listOf(strip))

		assertEquals(before + 1, steps(session), "with no group there is nothing to record")

		session.undo()

		assertSame(rig, session.model.value)
		assertEquals(setOf(side), session.lockedVertexGroupsOf(sleeve), "and a group that comes back is locked as it was")
	}

	@Test
	fun normalizeAllHoldsTheActiveGroupUnlessItsRowSaysOtherwise() {
		val session = EditorSession(rig)
		val targets = listOf(WeightTarget(sleeve, everyVertex), WeightTarget(strip, everyVertex))

		assertTrue(session.normalizeAllWeights(targets, lockActive = true, areaId = "area"))
		assertEquals(0.5f, weight(session, sleeve, upper, 0), "the sleeve's active group is its first, and is held")
		assertEquals(0.25f, weight(session, sleeve, lower, 0), "the other two fill what it leaves")
		assertEquals(0.25f, weight(session, sleeve, side, 0))
		assertEquals(0.5f, weight(session, sleeve, upper, 1), "a vertex only the held group is on stays as it is")
		assertEquals("change.weight.normalizeAll", session.historyView.value.steps.last().labelKey)
		assertEquals(normalizeAllParameters(true), assertNotNull(session.adjustableOperation.value).parameters)

		val before = steps(session)
		session.adjustLastOperation(normalizeAllParameters(false))

		assertEquals(0.5f / 0.75f, assertNotNull(weight(session, sleeve, upper, 0)), 1e-6f, "with the row off every bone keeps its share of the whole")
		assertEquals(1f, weight(session, sleeve, upper, 1))
		assertEquals(before, steps(session))
		assertSound(session)

		val aroundALock = EditorSession(rig)
		aroundALock.setVertexGroupLocked(sleeve, side, true)
		aroundALock.normalizeAllWeights(listOf(WeightTarget(sleeve, everyVertex)), lockActive = false)

		assertEquals(0.125f, weight(aroundALock, sleeve, side, 0), "a locked group's weight stays")
		assertEquals(0.7f, assertNotNull(weight(aroundALock, sleeve, upper, 0)), 1e-6f, "and the others fill what it leaves")
		assertSound(aroundALock)

		val alreadyWhole = EditorSession(rig)

		assertFalse(alreadyWhole.normalizeAllWeights(listOf(WeightTarget(strip, everyVertex)), lockActive = false), "the strip's bones already carry their vertices whole")
		assertEquals(1, steps(alreadyWhole), "so nothing is recorded")
		assertEquals(normalizeAllParameters(false), assertNotNull(alreadyWhole.adjustableOperation.value, "and the Lock Active row shows all the same").parameters)
	}

	@Test
	fun limitTotalStartsAtWhatAnExportWritesAndItsRowRunsItAgain() {
		val session = EditorSession(rig)

		assertEquals(2, WEIGHT_LIMIT_DEFAULT)
		assertTrue(session.limitTotalWeights(listOf(WeightTarget(sleeve, everyVertex), WeightTarget(strip, everyVertex)), areaId = "area"))

		// v0 of the sleeve is under three bones and its parent: the upper bone's half and the parent's quarter stay.
		assertEquals(0.5f / 0.75f, assertNotNull(weight(session, sleeve, upper, 0)), 1e-6f)
		assertNull(weight(session, sleeve, lower, 0))
		assertNull(weight(session, sleeve, side, 0))
		assertEquals(0.25f / 0.75f, assertNotNull(skinOf(session, sleeve)).parentWeightAt(0), 1e-6f)
		assertSame(stripSkin, skinOf(session, strip), "a drawable within the limit is left as it was")
		assertEquals("change.weight.limitTotal", session.historyView.value.steps.last().labelKey)
		assertEquals(limitTotalParameters(2), assertNotNull(session.adjustableOperation.value).parameters)

		val before = steps(session)
		session.adjustLastOperation(limitTotalParameters(1))

		assertEquals(1f, weight(session, sleeve, upper, 0), "at one, the heaviest takes the vertex whole")
		assertEquals(1f, weight(session, strip, upper, 1), "and the strip's seam goes to the bone nearer the root")
		assertNull(weight(session, strip, lower, 1))
		assertEquals(before, steps(session))
		assertSound(session)
	}

	/** A skin already within the limit is left as it is, and the Limit row still shows so the limit can be lowered. */
	@Test
	fun limitTotalShowsItsRowOverASkinAlreadyWithinTheLimit() {
		val session = EditorSession(rig)
		val before = steps(session)

		assertFalse(session.limitTotalWeights(listOf(WeightTarget(strip, everyVertex)), areaId = "area"), "no vertex of the strip is under more than two")
		assertEquals(before, steps(session))
		assertEquals(limitTotalParameters(2), assertNotNull(session.adjustableOperation.value).parameters)

		session.adjustLastOperation(limitTotalParameters(1))

		assertEquals(1f, weight(session, strip, upper, 1), "at one, the seam goes to the bone nearer the root")
		assertNull(weight(session, strip, lower, 1))
		assertEquals(before + 1, steps(session), "which is the step the first run had not recorded")
		assertEquals("change.weight.limitTotal", session.historyView.value.steps.last().labelKey)

		session.adjustLastOperation(limitTotalParameters(2))

		assertSame(stripSkin, skinOf(session, strip), "back at two the skin is as it was")
		assertEquals(before + 1, steps(session))
		assertSound(session)
	}

	@Test
	fun theToolsActOnSelectedVerticesInEditModeAndOnWholeSkinnedDrawablesInObjectMode() {
		val session = EditorSession(rig)
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(sleeve), SelectionTarget.Drawable(plain), SelectionTarget.Deformer(upper)), SelectionTarget.Drawable(plain)))

		val whole = session.weightTargets()

		assertEquals(listOf(sleeve), whole.map { target -> target.drawableId }, "the mesh with no group is left out")
		assertContentEquals(everyVertex, whole.single().vertices)
		assertNull(session.weightEditDrawableId(), "Assign needs an Edit session")

		val edit = editing(listOf(strip, sleeve, plain))

		assertEquals(emptyList(), edit.weightTargets(), "nothing is selected yet")

		select(edit, strip, 3, 1)
		select(edit, plain, 0)

		assertEquals(setOf(1, 3), edit.selectedVerticesOf(strip).toSet())
		assertEquals(listOf(strip), edit.weightTargets().map { target -> target.drawableId }, "only a skinned mesh with a vertex selected")

		edit.setMeshSelectMode(MeshSelectMode.Face)

		assertEquals(emptyList(), edit.weightTargets(), "two vertices cover no face")
		edit.setMeshSelection(MeshSelectionOps.add(edit.meshSelection.value, sleeve, MeshElement.Face(1)))
		assertEquals(setOf(1, 2, 3), edit.weightTargets().single().vertices.toSet(), "a selected face covers its corners")
	}

	@Test
	fun aGroupsVerticesAreSelectedAndDeselected() {
		val session = editing(listOf(strip))
		val owner = ElementOwner.Drawable(strip)
		session.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(1), 0f, null)
		select(session, strip, 2)
		val before = steps(session)

		session.selectVertexGroup(strip, VertexGroupRef.OfDeformer(upper))

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(2), MeshElement.Vertex(0), MeshElement.Vertex(1)), session.meshSelection.value.elementsByOwner[owner], "a member at weight 0 is a member")
		assertEquals(before + 1, steps(session), "one step")

		session.selectVertexGroup(strip, VertexGroupRef.OfDeformer(upper))

		assertEquals(before + 1, steps(session), "selecting what is selected records nothing")

		session.deselectVertexGroup(strip, VertexGroupRef.ParentShare)

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), session.meshSelection.value.elementsByOwner[owner], "v2 is the only vertex that leaves the parent weight")

		session.deselectVertexGroup(strip, VertexGroupRef.OfDeformer(lower))

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0)), session.meshSelection.value.elementsByOwner[owner])

		session.selectVertexGroup(sleeve, VertexGroupRef.OfDeformer(upper))

		assertEquals(setOf(owner), session.meshSelection.value.elementsByOwner.keys, "a mesh outside the session is not selected on")
	}

	@Test
	fun inEdgeAndFaceModeAnElementFollowsItsVertices() {
		val edges = editing(listOf(strip))
		val owner = ElementOwner.Drawable(strip)
		edges.setMeshSelectMode(MeshSelectMode.Edge)

		edges.selectVertexGroup(strip, VertexGroupRef.OfDeformer(upper))

		assertEquals(setOf<MeshElement>(MeshElement.Edge.of(0, 1)), edges.meshSelection.value.elementsByOwner[owner], "the one edge with both ends in the group")

		edges.selectVertexGroup(strip, VertexGroupRef.OfDeformer(lower))

		assertEquals(setOf<MeshElement>(MeshElement.Edge.of(0, 1), MeshElement.Edge.of(1, 3)), edges.meshSelection.value.elementsByOwner[owner])

		edges.deselectVertexGroup(strip, VertexGroupRef.OfDeformer(lower))

		assertNull(edges.meshSelection.value.elementsByOwner[owner], "both edges touch v1, which is in the group")

		edges.setMeshSelection(MeshSelectionOps.add(edges.meshSelection.value, strip, MeshElement.Edge.of(0, 2)))
		edges.selectVertexGroup(strip, VertexGroupRef.OfDeformer(lower))

		assertEquals(5, edges.meshSelection.value.elementsByOwner[owner]?.size, "an edge joins when one end was selected and the other is in the group")

		val faces = editing(listOf(strip))
		faces.setMeshSelectMode(MeshSelectMode.Face)
		faces.selectVertexGroup(strip, VertexGroupRef.OfDeformer(upper))

		assertNull(faces.meshSelection.value.elementsByOwner[owner], "no face has every corner in the group")

		faces.selectVertexGroup(strip, VertexGroupRef.ParentShare)
		faces.assignVertexWeights(strip, VertexGroupRef.OfDeformer(upper), intArrayOf(2), 0.5f, joinRests)
		faces.selectVertexGroup(strip, VertexGroupRef.OfDeformer(upper))

		assertEquals(setOf<MeshElement>(MeshElement.Face(0)), faces.meshSelection.value.elementsByOwner[owner], "v0, v1, and v2 are all in the group now")
	}

	/** A vertex that stands alone makes up no edge and no face, so in those modes the ones around it are selected. */
	@Test
	fun theElementsAtAVertexJoinTheSelectionInEverySelectMode() {
		val owner = ElementOwner.Drawable(strip)
		val expected =
			mapOf(
				MeshSelectMode.Vertex to setOf(MeshElement.Vertex(0)),
				MeshSelectMode.Edge to setOf(MeshElement.Edge.of(0, 1), MeshElement.Edge.of(0, 2)),
				MeshSelectMode.Face to setOf(MeshElement.Face(0)),
			)

		for ((selectMode, elements) in expected) {
			val session = editing(listOf(strip))
			session.setMeshSelectMode(selectMode)
			val before = steps(session)

			session.selectElementsAt(strip, setOf(0))

			assertEquals<Set<MeshElement>?>(elements, session.meshSelection.value.elementsByOwner[owner], "$selectMode")
			assertEquals(before + 1, steps(session), "one step")

			session.selectElementsAt(strip, setOf(3))

			assertTrue(assertNotNull(session.meshSelection.value.elementsByOwner[owner]).containsAll(elements), "$selectMode adds to what is selected")

			session.selectElementsAt(sleeve, setOf(0))

			assertEquals(setOf(owner), session.meshSelection.value.elementsByOwner.keys, "a mesh outside the session is not selected on")
		}
	}

	/** Assign, Remove, Select, and Deselect read one place for the mesh and the group they act on. */
	@Test
	fun theGroupCommandsActOnTheEditSessionsActiveMeshAndItsActiveGroup() {
		val idle = EditorSession(rig)

		assertNull(idle.vertexGroupTarget(), "outside an Edit session there is no mesh to act on")
		assertFalse(idle.canAssignToVertexGroup())
		assertFalse(idle.canRemoveFromVertexGroup())

		val session = editing(listOf(strip, sleeve))
		val target = assertNotNull(session.vertexGroupTarget())

		assertEquals(strip, target.drawableId)
		assertEquals(VertexGroupRef.OfDeformer(upper), target.group)
		assertTrue(session.canAssignToVertexGroup())
		assertTrue(session.canRemoveFromVertexGroup())

		select(session, strip, 1)
		session.setActiveVertexGroup(strip, VertexGroupRef.OfDeformer(lower))
		session.removeSelectedFromVertexGroup()

		assertNull(weight(session, strip, lower, 1), "the selected vertex left the active group")
		assertEquals(1f, weight(session, strip, upper, 1))

		session.selectActiveVertexGroup()

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(1), MeshElement.Vertex(3)), session.meshSelection.value.elementsByOwner[ElementOwner.Drawable(strip)])

		session.deselectActiveVertexGroup()

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(1)), session.meshSelection.value.elementsByOwner[ElementOwner.Drawable(strip)])

		session.setVertexGroupLocked(strip, lower, true)

		assertFalse(session.canAssignToVertexGroup(), "a locked group is not assigned to")
		assertFalse(session.canRemoveFromVertexGroup(), "nor taken from")

		session.setActiveVertexGroup(strip, VertexGroupRef.ParentShare)

		assertTrue(session.canAssignToVertexGroup(), "the parent's share of a mesh with groups can be set")
		assertFalse(session.canRemoveFromVertexGroup(), "the parent's share has no member to take out")

		val before = steps(session)
		session.removeSelectedFromVertexGroup()

		assertEquals(before, steps(session))
		assertFalse(editing(listOf(plain)).canAssignToVertexGroup(), "a mesh with no group has no weight to set")
	}

	@Test
	fun theLocksAndThePanelReadTheActiveMeshOrElseTheActiveSelectedDrawable() {
		val session = EditorSession(rig)

		assertNull(session.vertexGroupDrawableId(), "nothing is selected")

		session.setSelection(Selection(setOf(SelectionTarget.Drawable(sleeve), SelectionTarget.Drawable(plain)), SelectionTarget.Drawable(plain)))

		assertEquals(plain, session.vertexGroupDrawableId())
		assertFalse(session.hasVertexGroups(plain))
		assertTrue(session.hasVertexGroups(sleeve))
		assertTrue(session.hasWeightTargets(), "a selected skinned drawable is enough, whichever is active")

		session.setSelection(Selection(setOf(SelectionTarget.Drawable(bare)), SelectionTarget.Drawable(bare)))

		assertNull(session.vertexGroupDrawableId(), "a drawable with no mesh has no groups to list")
		assertFalse(session.hasWeightTargets())

		session.setSelection(Selection(setOf(SelectionTarget.Drawable(sleeve)), SelectionTarget.Drawable(sleeve)))
		session.setMode(EditorMode.Pose)

		assertFalse(session.hasWeightTargets(), "posing is not weighting: the tools are Object mode's and an Edit session's")
		assertEquals(emptyList(), session.weightTargets())

		session.setMode(EditorMode.Object)

		assertTrue(session.hasWeightTargets())
		assertEquals(listOf(sleeve), session.weightTargets().map { target -> target.drawableId })

		session.setSelection(Selection(setOf(SelectionTarget.Deformer(upper)), SelectionTarget.Deformer(upper)))

		assertNull(session.vertexGroupDrawableId())

		val edit = editing(listOf(plain, strip))

		assertEquals(plain, edit.vertexGroupDrawableId(), "in Edit mode it is the session's active mesh")
		assertTrue(edit.hasWeightTargets(), "one skinned mesh in the session is enough")
		assertFalse(editing(listOf(plain)).hasWeightTargets())
	}

	@Test
	fun theStripRowsReadBackWithinTheirRanges() {
		assertEquals(0.5f, assignedWeightOf(assignParameters(0.5f), 1f))
		assertEquals(1f, assignedWeightOf(emptyList(), 1f), "an absent row is the weight the tool ran with")
		assertEquals(0.75f, assignedWeightOf(assignParameters(0.5f).withParameter(WeightParameterKeys.WEIGHT, OperatorParameter.FloatParameter(WeightParameterKeys.WEIGHT, WeightParameterKeys.WEIGHT, 0.75f, 0f, 1f)), 0f))
		assertEquals(3, weightLimitOf(limitTotalParameters(3), 2))
		assertEquals(WEIGHT_LIMIT_MAX, weightLimitOf(limitTotalParameters(99), 2), "the row holds its value to its range")
		assertEquals(1, weightLimitOf(limitTotalParameters(0), 2))
		assertEquals(2, weightLimitOf(emptyList(), 2))
		assertFalse(lockActiveOf(normalizeAllParameters(false), true))
		assertTrue(lockActiveOf(emptyList(), true))
	}
}