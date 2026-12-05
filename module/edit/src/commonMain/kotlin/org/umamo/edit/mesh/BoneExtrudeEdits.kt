package org.umamo.edit.mesh

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.keyform.rotationGridPivotAt
import org.umamo.edit.structure.freshDeformerId
import org.umamo.edit.structure.freshDeformerName
import org.umamo.edit.structure.unsuffixed
import org.umamo.runtime.eval.boneTailLocal
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import kotlin.math.abs
import kotlin.math.max

/*
 * Extrude in a bone Edit session: a new bone pulled out of a selected point, the way a chain is built.  A selected
 * tail grows a child that starts on it; a head selected alone grows a sibling that starts on it, under the same
 * parent.  The new bone is born with no length and its tail selected, and the Grab latched with it pulls the tail
 * out.  A bone with no length is only a dot, so an extrude whose move records nothing is taken back whole.
 */

/** How far a bone's head may sit from its parent's tail and still share the joint, as a share of the parent's length. */
private const val SHARED_JOINT_TOLERANCE = 1e-3f

/**
 * Bones extruded from an Edit session's selected points, lowered onto the model.
 *
 * @property PuppetModel model The model with the new bones.
 * @property List<DeformerId> boneIds The new bones, in the order of the bones they came from.
 * @property List<DeformerId> fromIds The bone each came from.
 */
internal class BoneExtrusion(val model: PuppetModel, val boneIds: List<DeformerId>, val fromIds: List<DeformerId>)

/**
 * This model with a bone extruded from each of [selection]'s bones that has a point selected, or null when none
 * has.  A bone with its tail selected, alone or with its head, grows a child whose head is that tail.  A bone with
 * its head alone selected grows a sibling under its own parent whose head is that head, unless the head shares its
 * joint with the selected tail of the bone it sits on, which grows the one bone the joint gets.  Each new bone takes
 * its source's part, is named after it, has one keyform and no length, and is listed right after its source.
 *
 * @param MeshSelection selection The Edit session's element selection.
 * @return BoneExtrusion? The extruded bones, or null when no session bone has a point selected.
 */
internal fun PuppetModel.withBonesExtruded(selection: MeshSelection): BoneExtrusion? {
	val head = MeshElement.Vertex(BONE_HEAD_VERTEX)
	val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
	val tailSelected = selection.boneIds.filter { boneId -> tail in selection.elementsOf(ElementOwner.Bone(boneId)) }.toSet()
	var extruded = this
	val created = ArrayList<DeformerId>()
	val sources = ArrayList<DeformerId>()

	for (boneId in selection.boneIds) {
		val source = deformerById[boneId] as? Deformer.Rotation ?: continue
		val fromTail = boneId in tailSelected
		val restPivot = rotationGridPivotAt(boneId, emptyMap())

		if (!fromTail && (head !in selection.elementsOf(ElementOwner.Bone(boneId)) || restPivot == null || sharesSelectedJoint(source, restPivot, tailSelected))) {
			continue
		}

		// A child starts where its parent's own space puts the tail; a sibling starts on the head, in the parent they share.
		val origin = if (fromTail) boneTailLocal(source.length) else floatArrayOf(restPivot!!.originX, restPivot.originY)
		val newId = extruded.freshDeformerId(unsuffixed(source.id.raw))
		val bone =
			Deformer.Rotation(
				id = newId,
				name = extruded.freshDeformerName(unsuffixed(source.name)),
				parent = if (fromTail) source.id else source.parent,
				partId = source.partId,
				baseAngle = 0f,
				geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(origin[0], origin[1], 0f, 1f)))),
			)
		val sourceIndex = extruded.deformers.indexOfFirst { deformer -> deformer.id == boneId }
		extruded = extruded.copy(deformers = extruded.deformers.toMutableList().apply { add(sourceIndex + 1, bone) })
		created.add(newId)
		sources.add(boneId)
	}

	return if (created.isEmpty()) null else BoneExtrusion(extruded, created, sources)
}

/**
 * Whether [bone]'s head sits on the tail of the bone it is on, with that tail selected: the two points are one joint,
 * and an extrude from the joint is the tail's.
 *
 * @param Deformer.Rotation bone The bone whose head is selected.
 * @param RotationPivotForm restPivot Its pivot at the default pose, in its parent's space.
 * @param Set<DeformerId> tailSelected The session bones whose tail is selected.
 * @return Boolean True when the head shares its joint with a selected tail.
 */
private fun PuppetModel.sharesSelectedJoint(bone: Deformer.Rotation, restPivot: RotationPivotForm, tailSelected: Set<DeformerId>): Boolean {
	val parent = bone.parent?.takeIf { parentId -> parentId in tailSelected }?.let { parentId -> deformerById[parentId] as? Deformer.Rotation } ?: return false
	val joint = boneTailLocal(parent.length)
	val tolerance = SHARED_JOINT_TOLERANCE * max(1f, parent.length)

	return abs(restPivot.originX - joint[0]) <= tolerance && abs(restPivot.originY - joint[1]) <= tolerance
}

/**
 * Extrudes a bone from each selected point of the Edit session's bones ([withBonesExtruded]) as one undo step, and
 * latches a Grab of the new tails in [areaId] so the pointer pulls them out.  The new bones join the session and the
 * object selection, their tails alone are selected, and the last one is active.  If the Grab ends with no move
 * recorded, cancelled or confirmed where it began, the step is taken back and no bone is left.
 *
 * @param String areaId The viewport area whose overlay drives the Grab.
 * @return Boolean True when bones were extruded.
 */
fun EditorSession.extrudeBones(areaId: String): Boolean {
	val session = meshSelection.value

	if (mode.value != EditorMode.Edit || !session.editsBones) {
		return false
	}

	val extrusion = model.value.withBonesExtruded(session) ?: return false
	val newOwners = extrusion.boneIds.map { boneId -> ElementOwner.Bone(boneId) }
	val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
	val newTargets = extrusion.boneIds.map { boneId -> SelectionTarget.Deformer(boneId) }
	val newSelection = Selection(selection.value.targets + newTargets, newTargets.last())
	val change = DeformerChange.ExtrudeBone(extrusion.boneIds, extrusion.fromIds)
	elementMemory.rememberActiveOwnerOf(extrusion.model, newSelection)
	commitStep(
		change,
		model = extrusion.model,
		selection = newSelection,
		meshSelection =
			MeshSelection(
				owners = session.owners + newOwners,
				activeOwner = newOwners.last(),
				selectMode = MeshSelectMode.Vertex,
				elementsByOwner = newOwners.associateWith { setOf<MeshElement>(tail) },
				activeElement = ActiveMeshElement(newOwners.last(), tail),
			),
	)
	// Proportional weights have nothing to act on over bones; the latch says so as the duplicate's does.
	latches.latchMeshOperator(MeshOperatorKind.Grab, areaId, suppressProportional = true, onUnmoved = { revokeStep(change) })

	return true
}