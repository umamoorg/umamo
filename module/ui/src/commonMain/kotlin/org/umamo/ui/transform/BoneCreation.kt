package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.keyform.withBoneAngleParameter
import org.umamo.edit.structure.boneBirth
import org.umamo.edit.structure.boneCreationParameters
import org.umamo.edit.structure.commitDeformerCreation
import org.umamo.edit.structure.freshDeformerId
import org.umamo.edit.structure.freshDeformerName
import org.umamo.render.ChildrenRehomed
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.eval.loneBoneLengthOnCanvas
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm

/*
 * Add Bone: a bone made over the selection, born with one keyform and standing straight up from its head, and the
 * selection re-parented under it without moving.  The head is the middle of what the selection carries at rest or the
 * 2D cursor, mapped into the new bone's parent's space, and the bone is landed by the same rest landing an Edit-mode
 * drag of its head and tail takes, so it stands straight up on screen whatever its parent turns or scales it by.  The
 * landing and the keep-in-place are :render's, which is why this sits in :ui beside the other transform lowerings.
 */

/** The display name and id base a created bone takes, numbered when taken: the name ".001", the id "_001". */
private const val BONE_BASE_NAME = "Bone"

/** The length a bone is born with on a canvas that has no size to take a share of, in world units. */
private const val BONE_BIRTH_LENGTH_WITHOUT_CANVAS = 100f

/**
 * A bone created over a selection, lowered onto the model.
 *
 * @property PuppetModel      model            The model with the bone created and the wrapped items kept in place under it.
 * @property DeformerId       boneId           The new bone.
 * @property List<DrawableId> wrappedDrawables The drawables re-parented under it.
 * @property List<DeformerId> wrappedDeformers The deformers re-parented under it.
 * @property ChildrenRehomed  rehome           How the wrapped items were kept in place, and which could not be.
 * @property ParameterId?     parameterId      The angle parameter made with the bone, or null when it was born unkeyed.
 */
internal class BoneCreation(
	val model: PuppetModel,
	val boneId: DeformerId,
	val wrappedDrawables: List<DrawableId>,
	val wrappedDeformers: List<DeformerId>,
	val rehome: ChildrenRehomed,
	val parameterId: ParameterId?,
)

/**
 * Lowers Add Bone onto [model]: a bone over the outermost wrappable items of [targets] ([wrappableTargets]) with
 * those items re-parented under it, kept where they rest.  The bone sits under the items' common ancestor, or at the
 * root when it wraps nothing, with its head where [birth] puts it and its tail straight above, the length a bone gets
 * when nothing gives it one.  It is born with one keyform and no parameter axes, or keyed on an angle parameter of its
 * own when [birth] asks for one.
 *
 * @param PuppetModel                 model               The model.
 * @param Collection<SelectionTarget> targets             The selection.
 * @param SelectionTarget?            active              The active item, whose part the bone joins.
 * @param FloatArray                  cursorWorld         The 2D cursor in world space, as [x, z].
 * @param BoneBirth                   birth               How the bone is born.
 * @param Set<ParameterId>            claimedParameterIds Parameter ids still spoken for, which a new parameter's id passes over.
 * @return BoneCreation? The created bone, or null when its parent's space cannot place it.
 */
internal fun boneCreationOf(
	model: PuppetModel,
	targets: Collection<SelectionTarget>,
	active: SelectionTarget?,
	cursorWorld: FloatArray,
	birth: BoneBirth,
	claimedParameterIds: Set<ParameterId> = emptySet(),
): BoneCreation? {
	val (drawables, deformers) = wrappableTargets(model, targets)
	val parentId = commonAncestor(model, drawables.map { drawableId -> model.drawables.first { drawable -> drawable.id == drawableId }.parentDeformerId } + deformers.map { deformerId -> model.deformerById.getValue(deformerId).parent })
	val carried = carriedWorldPoints(model, drawables, deformers)
	// With nothing selected, or nothing of it showing at rest, there is no center to take.
	val head =
		if (birth.headAt == BoneHeadAt.Cursor || carried.isEmpty()) {
			cursorWorld
		} else {
			WorldBox.of(carried).let { bounds -> floatArrayOf((bounds.minX + bounds.maxX) / 2f, (bounds.minZ + bounds.maxZ) / 2f) }
		}
	val parentSpace = parentSpaceAt(model, parentId) ?: return null
	val origin = worldPointsIntoParent(parentSpace, head)
	val boneId = model.freshDeformerId(BONE_BASE_NAME)
	val wrappedPart = drawables.firstOrNull()?.let { drawableId -> SelectionTarget.Drawable(drawableId) } ?: deformers.firstOrNull()?.let { deformerId -> SelectionTarget.Deformer(deformerId) }
	val unlanded =
		Deformer.Rotation(
			id = boneId,
			name = model.freshDeformerName(BONE_BASE_NAME),
			parent = parentId,
			partId = partOf(model, active) ?: partOf(model, wrappedPart),
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(origin[0], origin[1], 0f, 1f)))),
		)
	val listed = model.withDeformerBeforeWrapped(unlanded, deformers)
	// Nothing is under the bone yet, so it has no child bone to reach.  Its tail is placed in the world, as its head is.
	val length = model.loneBoneLengthOnCanvas().takeIf { share -> share > 0f } ?: BONE_BIRTH_LENGTH_WITHOUT_CANVAS
	val landed = boneRestOf(listed, mapOf(boneId to floatArrayOf(head[0], head[1], head[0], head[1] + length))).model
	val bone = landed.deformerById[boneId] as? Deformer.Rotation

	// A parent that could not place the bone leaves it with no length: a dot nothing could select by its body.
	if (bone == null || !(bone.length > 0f) || !bone.baseAngle.isFinite()) {
		return null
	}

	val rehome = wrappedUnder(landed, boneId, drawables, deformers)
	val keyed = if (birth.createParameter) rehome.model.withBoneAngleParameter(boneId, claimedParameterIds) else null

	return BoneCreation(keyed?.first ?: rehome.model, boneId, drawables, deformers, rehome, keyed?.second)
}

/**
 * Creates a bone over the session's selection as one undo step ([boneCreationOf]), born as the rigger last set one on the
 * strip, selects it, and registers it on the operation strip in [areaId].  A rerun rebuilds it from the step's base with
 * the adjusted rows, around the 2D cursor as it stood when the bone was created.
 *
 * @param String? areaId The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.createBoneAdjustable(areaId: String?) {
	if (mode.value != EditorMode.Object) {
		return
	}

	val birth = adjustedRows(AdjustableOperationKind.AddBone).boneBirth(BoneBirth())
	val chosen = selection.value
	val cursorWorld = cursor2dOrWorldOrigin().let { cursor -> floatArrayOf(cursor.worldX, cursor.worldZ) }
	// An id that holds a control pick or a controller slot is spoken for, as it is for a parameter created from the
	// Parameters area.
	val claimed = claimedParameterIds
	val before = model.value
	val creation = boneCreationOf(before, chosen.targets, chosen.active, cursorWorld, birth, claimed) ?: return

	if (!commitDeformerCreation(DeformerChange.CreateBone(creation.boneId, creation.wrappedDrawables, creation.wrappedDeformers), creation.model, creation.boneId)) {
		return
	}

	reportRehome(before, creation.rehome, "created ${creation.boneId.raw}")
	registerAdjustableOperation(AdjustableOperationKind.AddBone, model.value, areaId, boneCreationParameters(birth)) { record ->
		val base = record.baseSnapshot.model
		val baseSelection: Selection = record.baseSnapshot.selection
		val rerunBirth = record.parameters.boneBirth(birth)
		val rerun = boneCreationOf(base, baseSelection.targets, baseSelection.active, cursorWorld, rerunBirth, claimed) ?: return@registerAdjustableOperation

		if (amendLastCommit(record, rerun.model)) {
			reportRehome(base, rerun.rehome, "created ${rerun.boneId.raw}")
		}
	}
}