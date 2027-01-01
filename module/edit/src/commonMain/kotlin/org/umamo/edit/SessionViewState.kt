package org.umamo.edit

import org.umamo.runtime.eval.boneDrawnAt
import org.umamo.runtime.eval.defaultValueLookup
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.eval.warpDrawnAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.firstEditableDrawableInPanelOrder
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.model.visibleDeformerIds
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.modifiersByOwner

/**
 * Session-level view state persisted alongside a document so it reopens where the rigger left off
 * (docs/format/UMA.md § 7.4).  Not part of document content and does not mark a document dirty.
 *
 * Validated against the opened model via [fittedTo] because saved ids may refer to deleted objects.
 *
 * @property Selection                          selection            The object selection.
 * @property ParameterSelection                 parameterSelection   The parameters targeted for keyform authoring.
 * @property EditorMode                         mode                 The interaction mode; Edit and Pose apply only when enterable.
 * @property MeshSelectMode                     selectMode           The element select mode, retained across modes.
 * @property Cursor2d?                          cursor2d             The 2D cursor, or null when unset.
 * @property UvCursor?                          uvCursor             The UV cursor, or null when unset.
 * @property TransformPivotMode                 pivotMode            The pivot used by modal Scale and Rotate.
 * @property Float                              pivotDepth           Depth offset of a depth rotation's pivot along world Y, in world px.
 * @property DepthSurface                       depthSurface         Surface depth profile used for depth rotations.
 * @property Boolean                            proportionalEnabled  Whether proportional editing is enabled.
 * @property ProportionalEditState?             proportionalSettings Proportional falloff, radius, and connected flag preserved while toggled off, or null for defaults.
 * @property Map<ParameterId, ParameterControl> parameterControls    Per-parameter (or per-pair horizontal id) control overrides in the Parameters panel.
 * @property Float                              vertexGroupWeight    Weight applied by Assign, in [0, 1].
 * @property Boolean                            autoNormalize        Whether weight edits keep a vertex's bone weights summing to 1.
 * @property Map<DrawableId, VertexGroupState>  vertexGroups         Active and locked vertex groups remembered per drawable.
 * @property Map<ParameterId, Int>              controllerSlots      Controller slot (1 to [CONTROLLER_SLOT_COUNT]) assigned per parameter.
 * @property Map<ModifierOwner, ModifierId>     activeModifiers      Modifier last made active per object.
 */
data class SessionViewState(
	val selection: Selection = Selection(),
	val parameterSelection: ParameterSelection = ParameterSelection(),
	val mode: EditorMode = EditorMode.Object,
	val selectMode: MeshSelectMode = MeshSelectMode.Vertex,
	val cursor2d: Cursor2d? = null,
	val uvCursor: UvCursor? = null,
	val pivotMode: TransformPivotMode = TransformPivotMode.MedianPoint,
	val pivotDepth: Float = 0f,
	val depthSurface: DepthSurface = DepthSurface.Unchanged,
	val proportionalEnabled: Boolean = false,
	val proportionalSettings: ProportionalEditState? = null,
	val parameterControls: Map<ParameterId, ParameterControl> = emptyMap(),
	val vertexGroupWeight: Float = DEFAULT_VERTEX_GROUP_WEIGHT,
	val autoNormalize: Boolean = true,
	val vertexGroups: Map<DrawableId, VertexGroupState> = emptyMap(),
	val controllerSlots: Map<ParameterId, Int> = emptyMap(),
	val activeModifiers: Map<ModifierOwner, ModifierId> = emptyMap(),
)

/**
 * Returns a copy with all references missing from [model] removed and out-of-range controller slots
 * dropped.  Replaces a removed active item with a surviving selection target.
 *
 * @param PuppetModel model The model the session opens on.
 * @return SessionViewState The validated state.
 */
internal fun SessionViewState.fittedTo(model: PuppetModel): SessionViewState {
	val partIds = model.parts.mapTo(HashSet()) { part -> part.id }
	val drawableIds = model.drawables.mapTo(HashSet()) { drawable -> drawable.id }
	val deformerIds = model.deformers.mapTo(HashSet()) { deformer -> deformer.id }
	val targets =
		selection.targets.filterTo(LinkedHashSet()) { target ->
			when (target) {
				is SelectionTarget.Part -> target.id in partIds
				is SelectionTarget.Drawable -> target.id in drawableIds
				is SelectionTarget.Deformer -> target.id in deformerIds
			}
		}
	val parameterIds = model.parameters.mapTo(HashSet()) { parameter -> parameter.id }
	val modifiersByOwner = model.modifiersByOwner()
	val targetedParameters = parameterSelection.ids.filterTo(LinkedHashSet()) { parameterId -> parameterId in parameterIds }

	return copy(
		selection = Selection(targets, selection.active?.takeIf { active -> active in targets } ?: targets.lastOrNull()),
		parameterSelection =
			ParameterSelection(
				targetedParameters,
				parameterSelection.active?.takeIf { active -> active in targetedParameters } ?: targetedParameters.lastOrNull(),
			),
		parameterControls = parameterControls.filterKeys { parameterId -> parameterId in parameterIds },
		vertexGroups = vertexGroupsFittedTo(model),
		controllerSlots = controllerSlots.filter { (parameterId, slot) -> parameterId in parameterIds && slot in 1..CONTROLLER_SLOT_COUNT },
		activeModifiers = activeModifiers.filter { (owner, modifierId) -> modifiersByOwner[owner].orEmpty().any { modifier -> modifier.id == modifierId } },
	)
}

/**
 * Filters [vertexGroups] to entries valid for [model], dropping absent drawables, groups no longer on the drawable,
 * and empty entries.
 *
 * @param PuppetModel model The model the session opens on.
 * @return Map<DrawableId, VertexGroupState> The filtered states.
 */
private fun SessionViewState.vertexGroupsFittedTo(model: PuppetModel): Map<DrawableId, VertexGroupState> {
	if (vertexGroups.isEmpty()) {
		return vertexGroups
	}

	val fitted = LinkedHashMap<DrawableId, VertexGroupState>()

	for (drawable in model.drawables) {
		val state = vertexGroups[drawable.id] ?: continue
		val groupDeformers = drawable.skin?.influences.orEmpty().mapTo(HashSet()) { influence -> influence.deformerId }
		val active = state.active?.takeIf { group -> group !is VertexGroupRef.OfDeformer || group.deformerId in groupDeformers }
		val kept = VertexGroupState(active, state.locked.filterTo(LinkedHashSet()) { deformerId -> deformerId in groupDeformers })

		if (kept != VertexGroupState()) {
			fitted[drawable.id] = kept
		}
	}

	return fitted
}

/**
 * Owners and active owner for an Edit- or Pose-mode session.  All owners share a single kind
 * (drawable meshes, warp lattices, or bones).
 *
 * @property List<ElementOwner> owners         The session's owners.
 * @property ElementOwner       activeOwner    The active owner.
 * @property Boolean            activeSelected Whether [activeOwner] was the object selection's active item.
 * @property Boolean            fallback       Whether entry fell back to an unselected owner that entry will select.
 */
internal class EditSeed(
	val owners: List<ElementOwner>,
	val activeOwner: ElementOwner,
	val activeSelected: Boolean,
	val fallback: Boolean = false,
) {
	/** Fresh element selection initialized with [owners] and [activeOwner]. */
	val session: MeshSelection get() = MeshSelection.editing(owners, activeOwner)

	/**
	 * Returns the object selection after entry: the fallback owner alone when [fallback] is true,
	 * otherwise [current].
	 *
	 * @param Selection current The object selection before entry.
	 * @return Selection The resulting object selection.
	 */
	fun selectionOver(current: Selection): Selection = if (fallback) SelectionOps.replace(activeOwner.toSelectionTarget()) else current

	companion object {
		/**
		 * Creates a single-owner fallback seed for [owner].
		 *
		 * @param ElementOwner owner The fallback owner.
		 * @return EditSeed The seed.
		 */
		fun fallbackOn(owner: ElementOwner): EditSeed = EditSeed(listOf(owner), owner, activeSelected = false, fallback = true)
	}
}

/** Whether Pose mode can open on this model (requires at least one deformer). */
internal val PuppetModel.canPose: Boolean get() = deformers.isNotEmpty()

/** Result of attempting to enter Edit mode. */
internal sealed interface EditEntry {
	/**
	 * Edit mode opens on [seed].
	 *
	 * @property EditSeed seed The owners to open on.
	 */
	class Opens(val seed: EditSeed) : EditEntry

	/**
	 * Edit mode cannot open.
	 *
	 * @property String? noticeKey Near-cursor notice key explaining the refusal, or null when nothing is editable.
	 */
	class Refused(val noticeKey: String?) : EditEntry
}

/**
 * Resolves the [EditEntry] for entering Edit mode based on the active selection item's kind,
 * falling back to [rememberedOwner] or the first editable drawable in panel order.
 *
 * @param PuppetModel   model           The session's model.
 * @param Selection     selection       The object selection.
 * @param ElementOwner? rememberedOwner The last active owner, or null.
 * @return EditEntry The seed to open on, or the refusal.
 */
internal fun editEntryOf(model: PuppetModel, selection: Selection, rememberedOwner: ElementOwner?): EditEntry {
	val active = selection.active

	if (active is SelectionTarget.Deformer) {
		when (val deformer = model.deformers.firstOrNull { candidate -> candidate.id == active.id }) {
			is Deformer.Rotation -> {
				val defaultValueOf = model.defaultValueLookup()

				if (!model.boneDrawnAt(deformer.id, defaultValueOf)) {
					return EditEntry.Refused(if (deformer.geometryGrid == null) "notice.edit.boneHasNoPivot" else "notice.edit.boneHiddenAtRest")
				}

				return EditEntry.Opens(EditSeed(selectedBoneOwners(model, selection, defaultValueOf), ElementOwner.Bone(deformer.id), activeSelected = true))
			}

			is Deformer.Warp -> {
				if (!model.hasRestLattice(deformer.id)) {
					return EditEntry.Refused(if (deformer.geometryGrid == null) "notice.edit.warpHasNoLattice" else "notice.edit.warpHiddenAtRest")
				}

				return EditEntry.Opens(EditSeed(selectedWarpOwners(model, selection, model.defaultValueLookup()), ElementOwner.Deformer(deformer.id), activeSelected = true))
			}

			null -> {}
		}
	}

	val selectedMeshedIds =
		selection.targets
			.filterIsInstance<SelectionTarget.Drawable>()
			.map { target -> target.id }
			.filter { candidateId -> model.meshOf(candidateId) != null }
	val activeSelectedId = (active as? SelectionTarget.Drawable)?.id?.takeIf { activeId -> activeId in selectedMeshedIds }

	if (selectedMeshedIds.isNotEmpty()) {
		val owners = selectedMeshedIds.map { drawableId -> ElementOwner.Drawable(drawableId) }
		val activeOwner = ElementOwner.Drawable(activeSelectedId ?: selectedMeshedIds.first())

		return EditEntry.Opens(EditSeed(owners, activeOwner, activeSelected = activeSelectedId != null))
	}

	val fallbackOwner = rememberedOwner?.takeIf { owner -> isEditableOwner(model, owner) } ?: model.firstEditableDrawableInPanelOrder()?.let { drawableId -> ElementOwner.Drawable(drawableId) }

	return if (fallbackOwner != null) EditEntry.Opens(EditSeed.fallbackOn(fallbackOwner)) else EditEntry.Refused(null)
}

/**
 * Resolves the [EditSeed] for entering Pose mode, or null for an empty session over the current
 * object selection when posing bones.
 *
 * @param PuppetModel   model           The session's model.
 * @param Selection     selection       The object selection.
 * @param ElementOwner? rememberedOwner The last active owner, or null.
 * @param Pose          pose            The pose shown in Pose mode.
 * @return EditSeed? The warps to open on, or null for an empty session.
 */
internal fun poseSeedOf(model: PuppetModel, selection: Selection, rememberedOwner: ElementOwner?, pose: Pose): EditSeed? {
	// Active bones are posed whole, so keep the object selection with no element owner.
	if (model.isBone(selection.active)) {
		return null
	}

	val valueOf = model.poseValueLookup(pose)
	val warps = selectedWarpOwners(model, selection, valueOf)

	if (warps.isNotEmpty()) {
		val activeWarp = model.editOwnerOf(selection.active)?.takeIf { owner -> owner in warps }

		return EditSeed(warps, activeWarp ?: warps.first(), activeSelected = activeWarp != null)
	}

	// Selected bones without a visible warp are posed whole.
	if (selection.targets.any { target -> model.isBone(target) }) {
		return null
	}

	// Avoid falling back to a warp whose lattice is hidden.
	val shownDeformers = model.visibleDeformerIds()
	val fallbackOwner =
		(rememberedOwner as? ElementOwner.Deformer)?.takeIf { owner -> model.warpDrawnAt(owner.id, valueOf) }
			?: model.deformers.firstOrNull { deformer -> deformer.id in shownDeformers && model.warpDrawnAt(deformer.id, valueOf) }?.let { warp -> ElementOwner.Deformer(warp.id) }

	return fallbackOwner?.let { owner -> EditSeed.fallbackOn(owner) }
}

/**
 * Returns whether [owner] can join a session in [mode] at [pose].
 *
 * @param PuppetModel  model The model.
 * @param ElementOwner owner The owner.
 * @param EditorMode   mode  The mode.
 * @param Pose         pose  The pose shown in Pose mode.
 * @return Boolean True when the owner can be edited in [mode].
 */
internal fun isSessionOwner(model: PuppetModel, owner: ElementOwner, mode: EditorMode, pose: Pose): Boolean =
	when (mode) {
		EditorMode.Object -> false
		EditorMode.Edit -> isEditableOwner(model, owner)
		EditorMode.Pose -> owner is ElementOwner.Deformer && model.warpDrawnAt(owner.id, model.poseValueLookup(pose))
	}

/**
 * Returns the selected warps whose lattice is drawn at [valueOf], in selection order.
 *
 * @param PuppetModel model     The model.
 * @param Selection   selection The object selection.
 * @param Function    valueOf   Parameter values for the pose.
 * @return List<ElementOwner> The warp owners.
 */
private fun selectedWarpOwners(model: PuppetModel, selection: Selection, valueOf: (ParameterId) -> Float): List<ElementOwner> =
	selection.targets
		.filterIsInstance<SelectionTarget.Deformer>()
		.filter { target -> model.warpDrawnAt(target.id, valueOf) }
		.map { target -> ElementOwner.Deformer(target.id) }

/**
 * Returns the selected bones drawn at [valueOf], in selection order.
 *
 * @param PuppetModel model     The model.
 * @param Selection   selection The object selection.
 * @param Function    valueOf   Parameter values for the pose.
 * @return List<ElementOwner> The bone owners.
 */
private fun selectedBoneOwners(model: PuppetModel, selection: Selection, valueOf: (ParameterId) -> Float): List<ElementOwner> =
	selection.targets
		.filterIsInstance<SelectionTarget.Deformer>()
		.filter { target -> model.boneDrawnAt(target.id, valueOf) }
		.map { target -> ElementOwner.Bone(target.id) }

/**
 * Returns whether [target] references a rotation deformer in this model.
 *
 * @param SelectionTarget? target The target, or null.
 * @return Boolean True for a bone.
 */
internal fun PuppetModel.isBone(target: SelectionTarget?): Boolean = target is SelectionTarget.Deformer && deformerById[target.id] is Deformer.Rotation

/**
 * Returns whether Edit mode can open on [owner].
 *
 * @param PuppetModel  model The model.
 * @param ElementOwner owner The owner.
 * @return Boolean True when editable.
 */
private fun isEditableOwner(model: PuppetModel, owner: ElementOwner): Boolean =
	when (owner) {
		is ElementOwner.Drawable -> model.meshOf(owner.id) != null
		is ElementOwner.Deformer -> model.hasRestLattice(owner.id)
		is ElementOwner.Bone -> model.boneDrawnAt(owner.id, model.defaultValueLookup())
	}

/**
 * Returns whether [deformerId] is a warp drawn at the default pose.  Edit mode pins the pose to
 * defaults, so warps whose grid does not bracket every default have no rest lattice to edit.
 *
 * @param DeformerId deformerId The deformer id.
 * @return Boolean True for a warp with a rest lattice.
 */
internal fun PuppetModel.hasRestLattice(deformerId: DeformerId): Boolean = warpDrawnAt(deformerId, defaultValueLookup())

/**
 * Maps a selection target to its Edit-mode owner, or null for a part.
 *
 * @param SelectionTarget? target The target, or null.
 * @return ElementOwner? The corresponding owner, or null.
 */
fun PuppetModel.editOwnerOf(target: SelectionTarget?): ElementOwner? =
	when (target) {
		is SelectionTarget.Drawable -> ElementOwner.Drawable(target.id)
		is SelectionTarget.Deformer -> if (deformerById[target.id] is Deformer.Rotation) ElementOwner.Bone(target.id) else ElementOwner.Deformer(target.id)
		is SelectionTarget.Part, null -> null
	}

/**
 * Maps this Edit-mode owner back to its selection target.
 *
 * @return SelectionTarget The corresponding target.
 */
fun ElementOwner.toSelectionTarget(): SelectionTarget =
	when (this) {
		is ElementOwner.Drawable -> SelectionTarget.Drawable(id)
		is ElementOwner.Deformer -> SelectionTarget.Deformer(id)
		is ElementOwner.Bone -> SelectionTarget.Deformer(id)
	}

/**
 * Builds the initial [EditorSnapshot] for a newly opened session with [viewState] applied.
 * A saved Edit or Pose mode is honored only when entering it would succeed under [EditorSession.setMode]'s rules.
 *
 * @param PuppetModel       model     The document model at open.
 * @param Pose              pose      The pose at open.
 * @param SessionViewState? viewState The fitted view state, or null for defaults.
 * @return EditorSnapshot The initial snapshot.
 */
internal fun openingSnapshotOf(model: PuppetModel, pose: Pose, viewState: SessionViewState?): EditorSnapshot {
	if (viewState == null) {
		return EditorSnapshot(model, Selection(), pose)
	}

	val editSeed = if (viewState.mode == EditorMode.Edit) (editEntryOf(model, viewState.selection, rememberedOwner = null) as? EditEntry.Opens)?.seed else null
	val mode =
		when {
			editSeed != null -> EditorMode.Edit
			viewState.mode == EditorMode.Pose && model.canPose -> EditorMode.Pose
			else -> EditorMode.Object
		}
	val sessionSeed = if (mode == EditorMode.Pose) poseSeedOf(model, viewState.selection, rememberedOwner = null, pose) else editSeed
	val session = sessionSeed?.session ?: MeshSelection()

	return EditorSnapshot(
		model = model,
		selection = sessionSeed?.selectionOver(viewState.selection) ?: viewState.selection,
		pose = pose,
		// Preserve select mode in Object mode for the next Edit or Pose entry; bone sessions force vertex selection.
		meshSelection = session.copy(selectMode = session.selectModeFor(viewState.selectMode)),
		mode = mode,
		parameterSelection = viewState.parameterSelection,
	)
}