package org.umamo.edit

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.eval.boneDrawnAt
import org.umamo.runtime.eval.defaultValueLookup
import org.umamo.runtime.eval.warpDrawnAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.deformerChain

/**
 * A selectable rig entity, addressed by its typed id.  A closed taxonomy (part, drawable, or deformer)
 * so a `when` over a selection is exhaustive; adding a fourth selectable kind becomes a compile error
 * until handled everywhere.  This is object-mode selection — whole entities, not their interior mesh
 * vertices or deformer control points (those belong to Edit and Pose mode, see [EditorMode]).
 */
sealed interface SelectionTarget {
	/** An organizational tree part. */
	data class Part(val id: PartId) : SelectionTarget

	/** A textured drawable mesh. */
	data class Drawable(val id: DrawableId) : SelectionTarget

	/** A warp or rotation deformer. */
	data class Deformer(val id: DeformerId) : SelectionTarget
}

/**
 * The kinds of object a by-kind Select All or Invert filters to.  Finer than [SelectionTarget], whose one
 * deformer case cannot tell a warp from a rotation without the model.
 */
enum class SelectableKind {
	/** An organizational tree part. */
	Part,

	/** A textured drawable mesh. */
	Drawable,

	/** A warp deformer. */
	WarpDeformer,

	/** A rotation deformer. */
	RotationDeformer,
}

/**
 * The selection the viewport shows: [stroke] while a circle stroke is painting, with no active item yet, so what the
 * brush paints lights up plain before the stroke commits, and the committed [selection] otherwise.  The one rule the
 * art's tint and the lattices' and bones' highlights both follow.
 *
 * @param Selection  selection The committed object selection.
 * @param Selection? stroke    What an in-flight circle stroke has painted ([SessionToolLatches.previewSelection]), or
 *   null when no stroke is live.
 * @return Selection The selection to show.
 */
fun shownSelection(selection: Selection, stroke: Selection?): Selection = stroke?.copy(active = null) ?: selection

/**
 * An immutable object-mode selection: the set of selected targets plus the active (primary) one — the
 * last target the user added, which the Properties panel features when several are selected and which
 * anchors the outliner's range select.  The active target is always a member of [targets], or null when
 * the selection is empty.
 */
data class Selection(
	/** The selected targets, empty when nothing is selected. */
	val targets: Set<SelectionTarget> = emptySet(),
	/** The primary target (last added), or null when [targets] is empty. */
	val active: SelectionTarget? = null,
) {
	/** True when nothing is selected. */
	val isEmpty: Boolean get() = targets.isEmpty()

	/** The number of selected targets. */
	val size: Int get() = targets.size

	/**
	 * Reports whether the given target is part of this selection.
	 *
	 * @param SelectionTarget target The target to test.
	 * @return Boolean True when [target] is selected.
	 */
	operator fun contains(target: SelectionTarget): Boolean = target in targets

	/**
	 * This selection without the targets [model] no longer holds: what a selection becomes when some of what it
	 * names is deleted.  The active target stays active when it survives, and nothing takes its place when it does
	 * not.
	 *
	 * @param PuppetModel model The model after the deletion.
	 * @return Selection The surviving selection, or this one when everything survives.
	 */
	fun prunedTo(model: PuppetModel): Selection {
		val drawableIds = model.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val partIds = model.parts.mapTo(HashSet()) { part -> part.id }
		val surviving =
			targets.filterTo(LinkedHashSet()) { target ->
				when (target) {
					is SelectionTarget.Drawable -> target.id in drawableIds
					is SelectionTarget.Deformer -> model.deformerById.containsKey(target.id)
					is SelectionTarget.Part -> target.id in partIds
				}
			}

		return if (surviving.size == targets.size) this else Selection(surviving, active?.takeIf { target -> target in surviving })
	}
}

/**
 * The parameters currently targeted for keyform authoring: the selected set plus the active (primary) one.
 *
 * Separate from [Selection] because it addresses a different axis of the document - you pick WHICH OBJECT
 * to key from the object selection, and WHICH PARAMETER to key it on from here, and the two move
 * independently.  Held on the session rather than a panel's view state because it is shared: a keyform
 * sheet in one area follows the parameter chosen in a parameters panel in another.
 */
data class ParameterSelection(
	/** The selected parameters, empty when none is targeted. */
	val ids: Set<ParameterId> = emptySet(),
	/** The primary parameter (last added), or null when [ids] is empty. */
	val active: ParameterId? = null,
) {
	/** True when no parameter is targeted. */
	val isEmpty: Boolean get() = ids.isEmpty()

	/**
	 * Reports whether the given parameter is selected.
	 *
	 * @param ParameterId id The parameter to test.
	 * @return Boolean True when [id] is selected.
	 */
	operator fun contains(id: ParameterId): Boolean = id in ids

	companion object {
		/**
		 * A selection of just [id], the plain-click result.
		 *
		 * @param ParameterId id The sole parameter to select.
		 * @return ParameterSelection A selection holding only [id], with it active.
		 */
		fun of(id: ParameterId): ParameterSelection = ParameterSelection(setOf(id), id)
	}

	/**
	 * This selection with [id] toggled (a Shift or primary-modifier click, matching [SelectionOps.toggle]).
	 *
	 * @param ParameterId id The parameter to toggle.
	 * @return ParameterSelection The resulting selection.
	 */
	fun toggled(id: ParameterId): ParameterSelection =
		if (id in ids) {
			val remaining = ids - id
			ParameterSelection(remaining, remaining.lastOrNull())
		} else {
			ParameterSelection(ids + id, id)
		}

	/**
	 * This selection with every parameter not in [surviving] dropped - applied after a parameter is
	 * deleted, so the target can never dangle on an id the model no longer has.
	 *
	 * @param Set<ParameterId> surviving The parameter ids still present in the model.
	 * @return ParameterSelection The pruned selection, or this when nothing was dropped.
	 */
	fun prunedTo(surviving: Set<ParameterId>): ParameterSelection {
		val kept = ids intersect surviving

		return if (kept.size == ids.size) this else ParameterSelection(kept, active?.takeIf { it in kept } ?: kept.lastOrNull())
	}
}

/**
 * Pure transformations over a [Selection], one per selection gesture.  Each returns a new immutable
 * [Selection] and never mutates its input, so they are trivially unit-testable without Compose or a
 * render context.  The active target is maintained per the [Selection] invariant: it is always a member
 * of the result's targets, or null when the result is empty.
 */
object SelectionOps {
	/**
	 * Replaces the whole selection with a single target (a plain click).
	 *
	 * @param SelectionTarget target The sole target to select.
	 * @return Selection A selection holding only [target], with it active.
	 */
	fun replace(target: SelectionTarget): Selection = Selection(setOf(target), target)

	/**
	 * Toggles a target's membership (a Shift or Ctrl / Cmd click, Blender-style): removes it when
	 * present, adds it otherwise.  When added it becomes active; when removed the active target falls
	 * back to another remaining member, or null if the selection became empty.
	 *
	 * @param Selection       selection The selection to modify.
	 * @param SelectionTarget target    The target to toggle.
	 * @return Selection The resulting selection.
	 */
	fun toggle(selection: Selection, target: SelectionTarget): Selection =
		if (target in selection.targets) {
			val remaining = selection.targets - target
			Selection(remaining, remaining.lastOrNull())
		} else {
			Selection(selection.targets + target, target)
		}

	/**
	 * Adds a target without removing anything (an additive gesture with no current default binding),
	 * making it active.  Adding a target already present simply promotes it to active.
	 *
	 * @param Selection       selection The selection to extend.
	 * @param SelectionTarget target    The target to add.
	 * @return Selection The extended selection.
	 */
	fun add(selection: Selection, target: SelectionTarget): Selection = Selection(selection.targets + target, target)

	/**
	 * Clears the selection.
	 *
	 * @return Selection An empty selection.
	 */
	fun clear(): Selection = Selection()

	/**
	 * Every selectable entity in the model as a target set, in parts-then-deformers-then-drawables order.
	 * A locked entity (isSelectable == false) is excluded, matching the pointer picker.  The full set
	 * [selectAll] fills and [invert] complements against, or with a [kind], the set the by-kind pair works over.
	 *
	 * @param PuppetModel     model The rig to enumerate.
	 * @param SelectableKind? kind  The one kind to enumerate, or null for every kind.
	 * @return Set<SelectionTarget> Every selectable target of [kind].
	 */
	private fun allSelectableTargets(
		model: PuppetModel,
		kind: SelectableKind? = null,
	): Set<SelectionTarget> {
		val targets = LinkedHashSet<SelectionTarget>()

		if (kind == null || kind == SelectableKind.Part) {
			for (part in model.parts) {
				if (part.isSelectable) {
					targets.add(SelectionTarget.Part(part.id))
				}
			}
		}

		for (deformer in model.deformers) {
			if (deformer.isSelectable && (kind == null || deformer.selectableKind == kind)) {
				targets.add(SelectionTarget.Deformer(deformer.id))
			}
		}

		if (kind == null || kind == SelectableKind.Drawable) {
			for (drawable in model.drawables) {
				if (drawable.isSelectable) {
					targets.add(SelectionTarget.Drawable(drawable.id))
				}
			}
		}

		return targets
	}

	/**
	 * Selects every selectable entity in the model (Blender's Select All in object mode).  Keeps the current
	 * active target (it is necessarily still selected); with none, the last enumerated target becomes active.
	 *
	 * @param Selection   selection The current selection (its active target is preserved when possible).
	 * @param PuppetModel model     The rig whose entities to select.
	 * @return Selection The selection holding every selectable target.
	 */
	fun selectAll(selection: Selection, model: PuppetModel): Selection {
		val allTargets = allSelectableTargets(model)
		val active = selection.active?.takeIf { target -> target in allTargets } ?: allTargets.lastOrNull()

		return Selection(allTargets, active)
	}

	/**
	 * Inverts the object selection (Blender's Ctrl+I): every selectable entity not currently selected
	 * becomes selected and vice versa.  The active target is kept only when it survives the inversion, which
	 * in practice drops it (a selected active target is deselected by the inversion).
	 *
	 * @param Selection   selection The selection to invert.
	 * @param PuppetModel model     The rig whose entities define the domain.
	 * @return Selection The inverted selection.
	 */
	fun invert(selection: Selection, model: PuppetModel): Selection {
		val inverted = allSelectableTargets(model) - selection.targets

		return Selection(inverted, selection.active?.takeIf { target -> target in inverted })
	}

	/**
	 * Replaces the selection with every selectable entity of one kind (Select All of Type).  Keeps the current
	 * active target when it is of that kind; otherwise the last enumerated target becomes active.
	 *
	 * @param Selection      selection The current selection (its active target is preserved when possible).
	 * @param PuppetModel    model     The rig whose entities to select.
	 * @param SelectableKind kind      The kind to select.
	 * @return Selection The selection holding every selectable target of [kind].
	 */
	fun selectAllOfKind(
		selection: Selection,
		model: PuppetModel,
		kind: SelectableKind,
	): Selection {
		val ofKind = allSelectableTargets(model, kind)
		val active = selection.active?.takeIf { target -> target in ofKind } ?: ofKind.lastOrNull()

		return Selection(ofKind, active)
	}

	/**
	 * Inverts the selection within one kind (Invert Selection of Type): what [invert] does, applied to that kind's
	 * targets alone, so every selected target of another kind stays selected.  The active target is kept only when
	 * it survives.
	 *
	 * @param Selection      selection The selection to invert.
	 * @param PuppetModel    model     The rig whose entities define the domain.
	 * @param SelectableKind kind      The kind to invert.
	 * @return Selection The selection with [kind]'s targets inverted.
	 */
	fun invertKind(
		selection: Selection,
		model: PuppetModel,
		kind: SelectableKind,
	): Selection {
		val ofKind = allSelectableTargets(model, kind)
		// Every selected target of the kind drops, a locked one included, as invert drops it; a target whose
		// deformer no longer resolves has no kind and is left as it is.
		val otherKinds = selection.targets.filterTo(LinkedHashSet()) { target -> model.selectableKindOf(target) != kind }
		val inverted = otherKinds + (ofKind - selection.targets)

		return Selection(inverted, selection.active?.takeIf { target -> target in inverted })
	}

	/**
	 * Expands every selected target to its outliner subtree ([PuppetModel.subtreeTargets]) - the Select
	 * Hierarchy context action.
	 *
	 * @param Selection   selection The selection whose targets to expand.
	 * @param PuppetModel model     The rig the subtrees are read from.
	 * @return Selection The selection with every subtree included.
	 */
	fun selectHierarchy(selection: Selection, model: PuppetModel): Selection {
		if (selection.isEmpty) {
			return selection
		}

		val expanded = LinkedHashSet<SelectionTarget>()

		for (target in selection.targets) {
			expanded.addAll(model.subtreeTargets(target))
		}

		return Selection(expanded, selection.active ?: expanded.lastOrNull())
	}
}

/**
 * Whether [target] names an object this model has.  A selection is not pruned when an object is deleted, so
 * a target read from one can name an object that is gone.
 *
 * @param SelectionTarget target The target to look up.
 * @return Boolean True when the model has the part, drawable, or deformer the target names.
 */
fun PuppetModel.hasTarget(target: SelectionTarget): Boolean =
	when (target) {
		is SelectionTarget.Part -> parts.any { part -> part.id == target.id }
		is SelectionTarget.Drawable -> drawables.any { drawable -> drawable.id == target.id }
		is SelectionTarget.Deformer -> deformers.any { deformer -> deformer.id == target.id }
	}

/** The kind this deformer counts as for a by-kind selection. */
private val Deformer.selectableKind: SelectableKind
	get() =
		when (this) {
			is Deformer.Warp -> SelectableKind.WarpDeformer
			is Deformer.Rotation -> SelectableKind.RotationDeformer
		}

/**
 * The kind [target] counts as, for a by-kind selection and for what a mode selects whole.
 *
 * @param SelectionTarget target The target to classify.
 * @return SelectableKind? The kind, or null for a deformer this model no longer has.
 */
fun PuppetModel.selectableKindOf(target: SelectionTarget): SelectableKind? =
	when (target) {
		is SelectionTarget.Part -> SelectableKind.Part
		is SelectionTarget.Drawable -> SelectableKind.Drawable
		is SelectionTarget.Deformer -> deformerById[target.id]?.selectableKind
	}

/**
 * Enumerates the outliner subtree rooted at [target], the target itself first, in tree order - exactly
 * what the outliner shows as its children, so a deformer's subtree holds its descendant deformers only,
 * never the drawables bound to them (those rows live under their parts).  An id that no longer resolves is
 * still yielded but never descended into, and a malformed cycle is visited once.
 *
 * @param SelectionTarget target The subtree root.
 * @return List<SelectionTarget> The subtree's targets, [target] first.
 */
fun PuppetModel.subtreeTargets(target: SelectionTarget): List<SelectionTarget> =
	when (target) {
		is SelectionTarget.Part -> {
			val partsById = parts.associateBy { part -> part.id }
			val visitedPartIds = HashSet<PartId>()
			val collected = mutableListOf<SelectionTarget>()

			/**
			 * Collects a part, its sub-parts, and their drawables, visiting each part once.
			 *
			 * @param PartId partId The part to visit.
			 */
			fun visitPart(partId: PartId) {
				if (!visitedPartIds.add(partId)) {
					return
				}

				collected += SelectionTarget.Part(partId)
				val part = partsById[partId] ?: return

				for (childEntry in part.children) {
					when (childEntry) {
						is OrgChild.Part -> visitPart(childEntry.id)
						is OrgChild.Drawable -> collected += SelectionTarget.Drawable(childEntry.id)
					}
				}
			}
			visitPart(target.id)
			collected
		}

		is SelectionTarget.Drawable -> {
			listOf(target)
		}

		is SelectionTarget.Deformer -> {
			val deformersByParent = deformers.groupBy { deformer -> deformer.parent }
			val visitedDeformerIds = HashSet<DeformerId>()
			val collected = mutableListOf<SelectionTarget>()

			/**
			 * Collects a deformer and every deformer nested under it, visiting each once.
			 *
			 * @param DeformerId deformerId The deformer to visit.
			 */
			fun visitDeformer(deformerId: DeformerId) {
				if (!visitedDeformerIds.add(deformerId)) {
					return
				}

				collected += SelectionTarget.Deformer(deformerId)

				for (childDeformer in deformersByParent[deformerId].orEmpty()) {
					visitDeformer(childDeformer.id)
				}
			}
			visitDeformer(target.id)
			collected
		}
	}

/**
 * The selected drawables that carry a mesh, or null when there are none: what an Object-mode operation over
 * drawables alone works on (Generate Mesh, Frame Selected's art).  Everything else is skipped rather than blocking,
 * so the operation still reaches the meshes a Select All / Invert swept in.  An Object-mode transform moves warps
 * and bones too, and resolves its items through [eligibleTransformTargets] instead.
 *
 * @param Selection   selection The object-mode selection to evaluate.
 * @param PuppetModel model     The rig the targets index into.
 * @return List<DrawableId>? The selected meshed drawable ids, or null when there are none.
 */
fun eligibleTransformDrawables(selection: Selection, model: PuppetModel): List<DrawableId>? {
	if (selection.isEmpty) {
		return null
	}

	val drawableIds = ArrayList<DrawableId>(selection.size)

	for (target in selection.targets) {
		// Parts and deformers are not this function's items (see the docblock); skip them, not the operation.
		val drawableTarget = target as? SelectionTarget.Drawable ?: continue
		// A drawable that carries no source geometry has no positions to move; skip it too.
		val drawable = model.drawables.firstOrNull { it.id == drawableTarget.id }

		if (drawable?.mesh == null) {
			continue
		}

		drawableIds.add(drawableTarget.id)
	}

	return drawableIds.ifEmpty { null }
}

/**
 * Transformable items of an Object-mode selection: every one of them ([transformableTargets]), or those that move on
 * their own ([eligibleTransformTargets]).
 *
 * @property List<DrawableId> drawableIds The drawables, each carrying a mesh.
 * @property List<DeformerId> warpIds     The warps, each with a lattice the default pose draws.
 * @property List<DeformerId> boneIds     The bones, each one the default pose draws.
 */
class TransformTargets(
	val drawableIds: List<DrawableId>,
	val warpIds: List<DeformerId>,
	val boneIds: List<DeformerId>,
) {
	/** Every item, as selection targets: the drawables, then the warps, then the bones. */
	val targets: List<SelectionTarget> get() = drawableIds.map { drawableId -> SelectionTarget.Drawable(drawableId) } + (warpIds + boneIds).map { deformerId -> SelectionTarget.Deformer(deformerId) }

	/**
	 * Whether an unkeyed pose in [heldForms] holds above any of these items ([posesUnder]).  Such an item is drawn
	 * where no key puts it, so moving it whole would write it through a form that exists at this pose alone.  A form
	 * one of the moving warps or bones holds itself does not count: the move replaces its keys and gives the pose up.
	 *
	 * @param PuppetModel           model     The rig the targets index into.
	 * @param DeformerFormOverrides heldForms The unkeyed lattices and pivots the viewport shows.
	 * @return Boolean True when one of the items sits under a held pose.
	 */
	fun sitUnderHeldPose(model: PuppetModel, heldForms: DeformerFormOverrides): Boolean {
		val moving = warpIds.toSet() + boneIds
		val standing = DeformerFormOverrides(heldForms.lattices - moving, heldForms.pivots - moving)

		if (standing.isEmpty) {
			return false
		}

		val posedDeformer = (warpIds + boneIds).any { deformerId -> standing.posesUnder(model, model.deformerById[deformerId]?.parent) }

		if (posedDeformer || drawableIds.isEmpty()) {
			return posedDeformer
		}

		val moved = drawableIds.toSet()

		// A drawable sits under its parent and, with a skin, under each deformer its vertices are weighted to.
		return model.drawables.any { drawable -> drawable.id in moved && drawable.carryingDeformers().any { deformerId -> standing.posesUnder(model, deformerId) } }
	}
}

/**
 * The items an Object-mode Grab / Scale / Rotate moves, or null when the gesture must be blocked.  A drawable
 * needs a mesh, a warp a lattice the default pose draws, and a bone to be drawn there; everything else is skipped
 * rather than blocking, so after a Select All, G still moves what it can.
 *
 * Each item moves once: an item under a warp or a bone that moves follows it, so it is left out rather than moved a
 * second time on its own (Blender's rule for a selected parent and child).  A skinned drawable follows every bone its
 * vertices are weighted to as it follows its parent, so one of those moving leaves it out too.  A Rotate about
 * Individual Origins is the exception for bones, as it is while they are posed ([posedBoneTargets]): every selected
 * bone turns about its own head, which is how a selected chain curls.
 *
 * @param Selection          selection The object-mode selection to evaluate.
 * @param PuppetModel        model     The rig the targets index into.
 * @param MeshOperatorKind   kind      The operator.
 * @param TransformPivotMode pivotMode The pivot the operator turns and scales about.
 * @return TransformTargets? The transformable items that move on their own, or null when nothing is transformable.
 */
fun eligibleTransformTargets(
	selection: Selection,
	model: PuppetModel,
	kind: MeshOperatorKind,
	pivotMode: TransformPivotMode,
): TransformTargets? {
	val every = transformableTargets(selection, model) ?: return null
	val drawableById = model.drawables.associateBy { drawable -> drawable.id }
	val moving = every.warpIds.toSet() + every.boneIds
	val outerDrawables = every.drawableIds.filterNot { drawableId -> drawableById[drawableId]?.carryingDeformers().orEmpty().any { deformerId -> model.movesWithAncestor(deformerId, moving) } }
	val outerWarps = every.warpIds.filterNot { warpId -> model.movesWithAncestor(model.deformerById[warpId]?.parent, moving) }
	val outerBones = if (turnsEveryBone(kind, pivotMode)) every.boneIds else every.boneIds.filterNot { boneId -> model.movesWithAncestor(model.deformerById[boneId]?.parent, moving) }

	if (outerDrawables.isEmpty() && outerWarps.isEmpty() && outerBones.isEmpty()) {
		return null
	}

	return TransformTargets(outerDrawables, outerWarps, outerBones)
}

/**
 * Every transformable item of an Object-mode selection, one in or on another selected item included: a drawable with
 * a mesh, a warp with a lattice the default pose draws, and a bone drawn there.  Everything else is skipped.
 *
 * @param Selection   selection The object-mode selection to evaluate.
 * @param PuppetModel model     The rig the targets index into.
 * @return TransformTargets? The transformable items, in selection order, or null when nothing is transformable.
 */
fun transformableTargets(selection: Selection, model: PuppetModel): TransformTargets? {
	val drawableById = model.drawables.associateBy { drawable -> drawable.id }
	val defaultValueOf = model.defaultValueLookup()
	val drawableIds = ArrayList<DrawableId>(selection.size)
	val warpIds = LinkedHashSet<DeformerId>()
	val boneIds = LinkedHashSet<DeformerId>()

	for (target in selection.targets) {
		when (target) {
			is SelectionTarget.Drawable -> {
				if (drawableById[target.id]?.mesh != null) {
					drawableIds.add(target.id)
				}
			}

			is SelectionTarget.Deformer -> {
				if (model.warpDrawnAt(target.id, defaultValueOf)) {
					warpIds.add(target.id)
				} else if (model.boneDrawnAt(target.id, defaultValueOf)) {
					boneIds.add(target.id)
				}
			}

			is SelectionTarget.Part -> {}
		}
	}

	if (drawableIds.isEmpty() && warpIds.isEmpty() && boneIds.isEmpty()) {
		return null
	}

	return TransformTargets(drawableIds, warpIds.toList(), boneIds.toList())
}

/**
 * The bones a Pose-mode Grab / Scale / Rotate of whole bones poses: the selected bones [valueOf]'s pose draws.  Each
 * bone moves once: a bone under another that moves follows it, so it is left out (Blender's rule for a selected
 * parent and child).  A Rotate about Individual Origins is the exception: there every selected bone turns about its
 * own head, which is how a selected chain curls.
 *
 * @param Selection          selection The selection, of which only bones are taken.
 * @param PuppetModel        model     The rig the targets index into.
 * @param Function           valueOf   Each parameter's value at the pose.
 * @param MeshOperatorKind   kind      The operator.
 * @param TransformPivotMode pivotMode The pivot the operator turns and scales about.
 * @return List<DeformerId> The bones, in selection order; empty when the selection holds no bone the pose draws.
 */
fun posedBoneTargets(
	selection: Selection,
	model: PuppetModel,
	valueOf: (ParameterId) -> Float,
	kind: MeshOperatorKind,
	pivotMode: TransformPivotMode,
): List<DeformerId> {
	val boneIds = selectedBonesDrawnAt(selection, model, valueOf).toSet()

	if (turnsEveryBone(kind, pivotMode)) {
		return boneIds.toList()
	}

	return boneIds.filterNot { boneId -> model.movesWithAncestor(model.deformerById[boneId]?.parent, boneIds) }
}

/**
 * Every selected bone [valueOf]'s pose draws, a bone under another selected bone included.
 *
 * @param Selection   selection The selection, of which only bones are taken.
 * @param PuppetModel model     The rig the targets index into.
 * @param Function    valueOf   Each parameter's value at the pose.
 * @return List<DeformerId> The bones, in selection order.
 */
fun selectedBonesDrawnAt(selection: Selection, model: PuppetModel, valueOf: (ParameterId) -> Float): List<DeformerId> =
	selection.targets.mapNotNull { target -> (target as? SelectionTarget.Deformer)?.id?.takeIf { deformerId -> model.boneDrawnAt(deformerId, valueOf) } }

/**
 * Whether the operator turns every selected bone about its own head, a bone under another that turns included: a
 * Rotate about Individual Origins.
 *
 * @param MeshOperatorKind   kind      The operator.
 * @param TransformPivotMode pivotMode The pivot the operator turns and scales about.
 * @return Boolean True for a Rotate about Individual Origins.
 */
private fun turnsEveryBone(kind: MeshOperatorKind, pivotMode: TransformPivotMode): Boolean = kind == MeshOperatorKind.Rotate && pivotMode == TransformPivotMode.IndividualOrigins

/**
 * Whether the deformer chain from [parent] up ([deformerChain]) holds one of [moving], the deformers that move.
 *
 * @param DeformerId?     parent The first deformer up the chain, or null at the root.
 * @param Set<DeformerId> moving The deformers that move.
 * @return Boolean True when an ancestor moves.
 */
private fun PuppetModel.movesWithAncestor(parent: DeformerId?, moving: Set<DeformerId>): Boolean =
	parent != null && deformerChain(parent).any { deformer -> deformer.id in moving }