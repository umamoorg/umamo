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

/**
 * How a document was being worked on, as opposed to what it is: the session state a saved document carries so a
 * rigger reopens it where they left off (docs/format/UMA.md § 7.4).  None of it is document content - nothing here
 * mints a model, so none of it marks a document dirty - and the pose rides beside it as the session's initial pose.
 *
 * Plain data with no format knowledge: whoever reads the file builds one, and the session validates it against
 * the model it opens on ([fittedTo]), since a saved id can name an object the file no longer has.
 *
 * @property Selection                          selection            The object selection.
 * @property ParameterSelection                 parameterSelection   The parameters targeted for keyform authoring.
 * @property EditorMode                         mode                 The interaction mode; Edit and Pose hold only when they can be entered.
 * @property MeshSelectMode                     selectMode           The element select mode; kept in every mode, and Edit and Pose
 *   mode select with it.
 * @property Cursor2d?                          cursor2d             The 2D cursor, or null when never placed.
 * @property UvCursor?                          uvCursor             The UV cursor, or null when never placed.
 * @property TransformPivotMode                 pivotMode            What a modal Scale or Rotate turns about.
 * @property Float                              pivotDepth           How far a depth rotation's pivot is pushed along world Y, in world px.
 * @property DepthSurface                       depthSurface         How deep the points sit before a depth rotation.
 * @property Boolean                            proportionalEnabled  Whether proportional editing is on.
 * @property ProportionalEditState?             proportionalSettings The proportional falloff, radius, and connected flag - kept
 *   while proportional editing is off, since a toggle brings them back - or null for the defaults.
 * @property Map<ParameterId, ParameterControl> parameterControls    The control each parameter, or each pair by its
 *   horizontal member, was set to show in the Parameters panel; one that is absent follows the preference.
 * @property Float                              vertexGroupWeight    The weight Assign gives, from 0 to 1.
 * @property Boolean                            autoNormalize        Whether a weight edit keeps a vertex's bone weights summing to 1.
 * @property Map<DrawableId, VertexGroupState>  vertexGroups         The active and the locked vertex groups of each drawable that
 *   has either remembered.
 * @property Map<ParameterId, Int>              controllerSlots      The controller slot each parameter follows, 1 to
 *   [CONTROLLER_SLOT_COUNT]; one that is absent follows none.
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
)

/**
 * This state with every reference [model] cannot satisfy taken out: a selected target, or a parameter's control or
 * controller slot, the model lacks is dropped, as is a slot outside 1 to [CONTROLLER_SLOT_COUNT], and an active that
 * did not survive falls to one that did.  A saved file can name an object deleted by another writer or by a hand edit,
 * and a selection holding a ghost would hand every command a target that is not there.
 *
 * @param PuppetModel model The model the session opens on.
 * @return SessionViewState The state that fits the model.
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
	)
}

/**
 * This state's vertex groups with what [model] cannot satisfy taken out: a drawable the model lacks, an active group
 * or a lock of a deformer the drawable has no group of, and a drawable left with nothing remembered.
 *
 * @param PuppetModel model The model the session opens on.
 * @return Map<DrawableId, VertexGroupState> The states that fit the model.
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
 * The owners an Edit- or Pose-mode session opens on, and which of them is active: drawables' meshes, warps'
 * lattices, or bones, never two kinds at once (Edit mode edits the active item's kind).
 *
 * @property List<ElementOwner> owners         The session's owners.
 * @property ElementOwner       activeOwner    The active owner.
 * @property Boolean            activeSelected Whether [activeOwner] is the object selection's own active item, as opposed to
 *   another selected owner or a fallback the entry chose.
 * @property Boolean            fallback       Whether the entry fell back to an owner the object selection does not hold (the
 *   remembered owner, or the first one there is), which the entry then selects.
 */
internal class EditSeed(
	val owners: List<ElementOwner>,
	val activeOwner: ElementOwner,
	val activeSelected: Boolean,
	val fallback: Boolean = false,
) {
	/** The fresh element session the seed opens: its owners, the active one active, nothing selected yet. */
	val session: MeshSelection get() = MeshSelection.editing(owners, activeOwner)

	/**
	 * The object selection the entry lands on: a fallback's owner alone, as Alt+Q's switch selects the owner it moves
	 * to, so every panel shows what the session edits and the next mode switch seeds from it; else [current], whose
	 * owners the seed came from.
	 *
	 * @param Selection current The object selection the entry starts from.
	 * @return Selection The object selection the entry leaves.
	 */
	fun selectionOver(current: Selection): Selection = if (fallback) SelectionOps.replace(activeOwner.toSelectionTarget()) else current

	companion object {
		/**
		 * The seed of an entry that fell back to [owner]: a one-owner session the entry selects.
		 *
		 * @param ElementOwner owner The owner fallen back to.
		 * @return EditSeed The seed.
		 */
		fun fallbackOn(owner: ElementOwner): EditSeed = EditSeed(listOf(owner), owner, activeSelected = false, fallback = true)
	}
}

/**
 * Whether Pose mode can open on this model: it poses deformers, so a model with none has nothing to pose.  The one
 * rule entering, returning to, and restoring Pose mode read.
 */
internal val PuppetModel.canPose: Boolean get() = deformers.isNotEmpty()

/** What an attempt to enter Edit mode comes to: a session to open, or a refusal. */
internal sealed interface EditEntry {
	/**
	 * Edit mode opens on [seed].
	 *
	 * @property EditSeed seed The owners to open on.
	 */
	class Opens(val seed: EditSeed) : EditEntry

	/**
	 * Edit mode stays shut.
	 *
	 * @property String? noticeKey The near-cursor notice that says why, or null when the model simply has nothing
	 *   editable.
	 */
	class Refused(val noticeKey: String?) : EditEntry
}

/**
 * What entering Edit mode opens on, by the active item's kind (Blender's rule): the selected warps Edit mode can
 * shape ([hasRestLattice]) when a warp is active, the selected bones the default pose draws when a bone is, else the
 * selected mesh-carrying drawables, else a fallback owner the entry selects ([EditSeed.fallback]), or a refusal.
 *
 * @param PuppetModel   model           The session's model.
 * @param Selection     selection       The object selection.
 * @param ElementOwner? rememberedOwner The last owner that was active, or null.
 * @return EditEntry The session to open, or the refusal.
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
 * What entering Pose mode opens on, by the active item's kind as Edit mode does: the selected warps the pose draws,
 * whose lattices it shapes by their points, a fallback warp the entry selects ([EditSeed.fallback]), or null for an
 * empty session over the object selection as it stands, where bones are posed whole ([selectsObjects]).  Pose mode
 * still scrubs and keys, so it never refuses for want of an owner.
 *
 * @param PuppetModel   model           The session's model.
 * @param Selection     selection       The object selection.
 * @param ElementOwner? rememberedOwner The last owner that was active, or null.
 * @param Pose          pose            The pose Pose mode shows.
 * @return EditSeed? The warps to open on, or null for an empty session.
 */
internal fun poseSeedOf(model: PuppetModel, selection: Selection, rememberedOwner: ElementOwner?, pose: Pose): EditSeed? {
	// An active bone is posed whole, so the session opens with no owner and the selected bones stay selected.
	if (model.isBone(selection.active)) {
		return null
	}

	val valueOf = model.poseValueLookup(pose)
	val warps = selectedWarpOwners(model, selection, valueOf)

	if (warps.isNotEmpty()) {
		val activeWarp = model.editOwnerOf(selection.active)?.takeIf { owner -> owner in warps }

		return EditSeed(warps, activeWarp ?: warps.first(), activeSelected = activeWarp != null)
	}

	// Selected bones with no warp the pose draws among them are posed whole too, never replaced by a fallback warp.
	if (selection.targets.any { target -> model.isBone(target) }) {
		return null
	}

	// A fallback the rigger did not choose never lands on a warp whose lattice the viewport hides.
	val shownDeformers = model.visibleDeformerIds()
	val fallbackOwner =
		(rememberedOwner as? ElementOwner.Deformer)?.takeIf { owner -> model.warpDrawnAt(owner.id, valueOf) }
			?: model.deformers.firstOrNull { deformer -> deformer.id in shownDeformers && model.warpDrawnAt(deformer.id, valueOf) }?.let { warp -> ElementOwner.Deformer(warp.id) }

	return fallbackOwner?.let { owner -> EditSeed.fallbackOn(owner) }
}

/**
 * Whether [owner] can join a session in [mode]: in Edit mode a drawable that carries a mesh, a warp with a rest
 * lattice, or a bone the default pose draws; in Pose mode a warp whose lattice [pose] draws; and nothing in Object
 * mode.
 *
 * @param PuppetModel  model The model.
 * @param ElementOwner owner The owner.
 * @param EditorMode   mode  The mode.
 * @param Pose         pose  The pose Pose mode shows.
 * @return Boolean True when the owner can be edited there.
 */
internal fun isSessionOwner(model: PuppetModel, owner: ElementOwner, mode: EditorMode, pose: Pose): Boolean =
	when (mode) {
		EditorMode.Object -> false
		EditorMode.Edit -> isEditableOwner(model, owner)
		EditorMode.Pose -> owner is ElementOwner.Deformer && model.warpDrawnAt(owner.id, model.poseValueLookup(pose))
	}

/**
 * The selected warps whose lattice the pose [valueOf] reads draws, as session owners in selection order.
 *
 * @param PuppetModel model     The model.
 * @param Selection   selection The object selection.
 * @param Function    valueOf   Each parameter's value at the pose.
 * @return List<ElementOwner> The warps.
 */
private fun selectedWarpOwners(model: PuppetModel, selection: Selection, valueOf: (ParameterId) -> Float): List<ElementOwner> =
	selection.targets
		.filterIsInstance<SelectionTarget.Deformer>()
		.filter { target -> model.warpDrawnAt(target.id, valueOf) }
		.map { target -> ElementOwner.Deformer(target.id) }

/**
 * The selected bones the pose [valueOf] reads draws, as session owners in selection order.
 *
 * @param PuppetModel model     The model.
 * @param Selection   selection The object selection.
 * @param Function    valueOf   Each parameter's value at the pose.
 * @return List<ElementOwner> The bones.
 */
private fun selectedBoneOwners(model: PuppetModel, selection: Selection, valueOf: (ParameterId) -> Float): List<ElementOwner> =
	selection.targets
		.filterIsInstance<SelectionTarget.Deformer>()
		.filter { target -> model.boneDrawnAt(target.id, valueOf) }
		.map { target -> ElementOwner.Bone(target.id) }

/**
 * Whether [target] names a bone, a rotation deformer the model holds.
 *
 * @param SelectionTarget? target The target, or null.
 * @return Boolean True for a bone.
 */
private fun PuppetModel.isBone(target: SelectionTarget?): Boolean = target is SelectionTarget.Deformer && deformerById[target.id] is Deformer.Rotation

/**
 * Whether Edit mode can open on [owner]: a drawable that carries a mesh, a warp with a rest lattice, or a bone the
 * default pose draws.
 *
 * @param PuppetModel  model The model.
 * @param ElementOwner owner The owner.
 * @return Boolean True when it is editable.
 */
private fun isEditableOwner(model: PuppetModel, owner: ElementOwner): Boolean =
	when (owner) {
		is ElementOwner.Drawable -> model.meshOf(owner.id) != null
		is ElementOwner.Deformer -> model.hasRestLattice(owner.id)
		is ElementOwner.Bone -> model.boneDrawnAt(owner.id, model.defaultValueLookup())
	}

/**
 * Whether [deformerId] is a warp Edit mode can shape: one with a lattice the default pose draws.  Edit mode pins the
 * pose at the defaults, so a warp whose keyform grid does not bracket every default - or one under a deformer whose grid
 * does not - is hidden there and has no rest lattice to edit, which is exactly when the evaluator leaves it out.
 *
 * @param DeformerId deformerId The deformer.
 * @return Boolean True for a warp with a rest lattice.
 */
internal fun PuppetModel.hasRestLattice(deformerId: DeformerId): Boolean = warpDrawnAt(deformerId, defaultValueLookup())

/**
 * The Edit owner a selection target names in this model: a drawable's mesh, a warp's lattice, or a bone; null for a
 * part.  A deformer the model does not hold is read as a warp, which no session then takes.
 *
 * @param SelectionTarget? target The target, or null.
 * @return ElementOwner? Its owner, or null.
 */
fun PuppetModel.editOwnerOf(target: SelectionTarget?): ElementOwner? =
	when (target) {
		is SelectionTarget.Drawable -> ElementOwner.Drawable(target.id)
		is SelectionTarget.Deformer -> if (deformerById[target.id] is Deformer.Rotation) ElementOwner.Bone(target.id) else ElementOwner.Deformer(target.id)
		is SelectionTarget.Part, null -> null
	}

/**
 * The selection target naming this Edit owner's item: the drawable, the warp, or the bone - the inverse of
 * [editOwnerOf].
 *
 * @return SelectionTarget The target.
 */
fun ElementOwner.toSelectionTarget(): SelectionTarget =
	when (this) {
		is ElementOwner.Drawable -> SelectionTarget.Drawable(id)
		is ElementOwner.Deformer -> SelectionTarget.Deformer(id)
		is ElementOwner.Bone -> SelectionTarget.Deformer(id)
	}

/**
 * The snapshot a session opens on: the model and pose as given, with [viewState] fitted to the model laid in, so
 * the state a document was saved with is where its history STARTS rather than a run of undo steps on top of it.
 *
 * A saved Edit or Pose mode holds only when entering it would, under the same refusals [EditorSession.setMode]
 * makes, and opens its session seeded as entering it seeds one; otherwise the session opens in Object mode.
 *
 * @param PuppetModel       model     The document model at open.
 * @param Pose              pose      The pose at open.
 * @param SessionViewState? viewState The saved session state, already fitted, or null for a plain open.
 * @return EditorSnapshot The session's first snapshot.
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
	// A Pose session opens on the warps the saved selection poses, as entering Pose mode seeds it.
	val sessionSeed = if (mode == EditorMode.Pose) poseSeedOf(model, viewState.selection, rememberedOwner = null, pose) else editSeed
	val session = sessionSeed?.session ?: MeshSelection()

	return EditorSnapshot(
		model = model,
		selection = sessionSeed?.selectionOver(viewState.selection) ?: viewState.selection,
		pose = pose,
		// The select mode holds in Object mode too, so the next Edit or Pose entry selects in it.  A session seeded
		// over bones selects by their points whatever was saved, as entering the mode on them does.
		meshSelection = session.copy(selectMode = session.selectModeFor(viewState.selectMode)),
		mode = mode,
		parameterSelection = viewState.parameterSelection,
	)
}