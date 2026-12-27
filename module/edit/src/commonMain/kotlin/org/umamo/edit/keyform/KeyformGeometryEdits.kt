package org.umamo.edit.keyform

import org.umamo.edit.EditorSession
import org.umamo.edit.Pose
import org.umamo.edit.change.KeyformChange
import org.umamo.edit.gridLatticeAt
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.keyform.FormInterpolator
import org.umamo.runtime.keyform.MeshDeltaInterpolator
import org.umamo.runtime.keyform.RotationPivotInterpolator
import org.umamo.runtime.keyform.WarpLatticeInterpolator
import org.umamo.runtime.keyform.axisIndexOf
import org.umamo.runtime.keyform.withAxisSeeded
import org.umamo.runtime.keyform.withFormCaptured
import org.umamo.runtime.keyform.withKeyInserted
import org.umamo.runtime.keyform.withKeyMoved
import org.umamo.runtime.keyform.withKeyRemoved
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm

/*
 * Editing the key POSITIONS of a geometry track, and capturing a warp's lattice or a bone's pivot.
 *
 * Deliberately separate from KeyformChannelEdits: a channel is addressed by (owner, channel) and its cells
 * hold a ChannelValue, while geometry is a privileged per-owner field whose cell type differs by owner
 * (MeshDeltaForm / WarpLatticeForm / RotationPivotForm).  One generic op cannot span both without erasing
 * that distinction, and erasing it is exactly what would let a scalar track reach buildDeltaTexels.
 *
 * Most of these ops move, insert, and remove KEYS and never author a form - key positions are ordinary grid
 * algebra, and leaving them uneditable would make every geometry row in the keyform sheet silently swallow every
 * gesture, which on a corpus rig is nearly every row on screen.  The forms they author are a warp's lattice
 * ([withWarpLatticeCaptured]) and a bone's pivot ([withRotationPivotCaptured]): Pose mode lowers either through the
 * posed parent chain before it gets here, so the capture itself is plain grid algebra too.  Nothing captures a
 * drawable's mesh form.  [geometryFormsOf] hands any owner's forms to an edit that writes them itself, as a paste does.
 */

/**
 * Whether [owner] has a geometry track keyed on [parameterId] at all.
 *
 * @param KeyformOwner owner       The entity.
 * @param ParameterId  parameterId The parameter to look for.
 * @return Boolean True when a geometry grid exists and keys on that parameter.
 */
fun PuppetModel.isGeometryKeyedOn(owner: KeyformOwner, parameterId: ParameterId): Boolean =
	// Through geometryGridOf, the one owner dispatch - a second copy of the when would let the keyed
	// indicator and the actual edit ops disagree about a new owner kind.
	(geometryGridOf(owner)?.axisIndexOf(parameterId) ?: -1) >= 0

/**
 * [owner]'s geometry grid, or null when that kind of entity carries none.
 *
 * The grid rather than one axis, so callers can use the grid's own tolerance-aware lookups instead of
 * re-deriving the evaluator's epsilon beside them.
 *
 * @param KeyformOwner owner The entity.
 * @return KeyformGrid? Its geometry grid, or null.
 */
fun PuppetModel.geometryGridOf(owner: KeyformOwner): KeyformGrid<*>? =
	when (owner) {
		is KeyformOwner.Drawable -> {
			drawableGeometry(owner)
		}

		is KeyformOwner.Deformer -> {
			when (val deformer = deformers.firstOrNull { candidate -> candidate.id == owner.id }) {
				is Deformer.Warp -> deformer.geometryGrid
				is Deformer.Rotation -> deformer.geometryGrid
				null -> null
			}
		}

		// A part is organizational and a glue welds two meshes; neither carries geometry of its own.
		is KeyformOwner.Part, is KeyformOwner.Glue -> {
			null
		}
	}

/**
 * [owner]'s geometry as [trackFormsOf] hands it over.  A drawable with no shape keys shows its mesh as it is, so it can
 * be given its first one; a deformer with none has no shape to start from.
 *
 * @param KeyformOwner owner The entity.
 * @return TrackForms? The geometry, or null when the entity is unknown or has none.
 */
internal fun PuppetModel.geometryFormsOf(owner: KeyformOwner): TrackForms<*>? =
	when (owner) {
		is KeyformOwner.Drawable -> {
			val drawable = drawables.firstOrNull { candidate -> candidate.id == owner.id }

			drawable?.mesh?.let { mesh ->
				TrackForms(
					grid = drawable.geometryGrid,
					unkeyedForm = MeshDeltaForm(FloatArray(mesh.localPositions.size)),
					interpolator = MeshDeltaInterpolator,
					addition = MeshDeltaAddition,
				) { grid -> copy(drawables = drawables.map { candidate -> if (candidate.id == owner.id) candidate.copy(geometryGrid = grid) else candidate }) }
			}
		}

		is KeyformOwner.Deformer -> {
			when (val deformer = deformers.firstOrNull { candidate -> candidate.id == owner.id }) {
				is Deformer.Warp -> {
					TrackForms(deformer.geometryGrid, unkeyedForm = null, WarpLatticeInterpolator, WarpLatticeAddition) { grid ->
						withDeformer(deformer.copy(geometryGrid = grid))
					}
				}

				is Deformer.Rotation -> {
					TrackForms(deformer.geometryGrid, unkeyedForm = null, RotationPivotInterpolator, RotationPivotAddition) { grid ->
						withDeformer(deformer.copy(geometryGrid = grid))
					}
				}

				null -> {
					null
				}
			}
		}

		is KeyformOwner.Part, is KeyformOwner.Glue -> {
			null
		}
	}

/**
 * This model with [changed] in place of the deformer that has its id.
 *
 * @param Deformer changed The deformer as it is to be.
 * @return PuppetModel The model.
 */
private fun PuppetModel.withDeformer(changed: Deformer): PuppetModel =
	copy(deformers = deformers.map { deformer -> if (deformer.id == changed.id) changed else deformer })

/**
 * This model with [owner]'s geometry key [keyIndex] moved to [toValue] on [parameter]'s axis.
 *
 * Moving a key changes only WHERE on the parameter its form applies, never what it holds, so it is safe
 * for every owner, including a deformer with no rest lattice.  The key may cross its neighbours, and the
 * grid nudges the destination only to keep spans resolvable, so the stored position can differ slightly
 * from the requested one.
 *
 * @param KeyformOwner owner     The entity whose geometry track to edit.
 * @param Parameter    parameter The parameter whose axis the key sits on.
 * @param Int          keyIndex  The key's ordinal on that axis.
 * @param Float        toValue   The requested new position.
 * @return PuppetModel The model with the key moved, or this on a refusal.
 */
fun PuppetModel.withGeometryKeyMoved(
	owner: KeyformOwner,
	parameter: Parameter,
	keyIndex: Int,
	toValue: Float,
): PuppetModel = rewriteGeometry(owner) { grid -> grid.withKeyMoved(parameter.id, keyIndex, toValue) }

/**
 * This model with a key inserted at [position] on [owner]'s geometry track, holding the interpolated form.
 *
 * Shape-preserving: the new slice is the blend of its neighbours, the same operation the export refinement
 * performs, so the deformation through the new key is the deformation that was already there.
 *
 * @param KeyformOwner owner     The entity whose geometry track to edit.
 * @param Parameter    parameter The parameter whose axis to insert on.
 * @param Float        position  The new key's parameter value.
 * @return PuppetModel The model with the key inserted, or this on a refusal.
 */
fun PuppetModel.withGeometryKeyInserted(owner: KeyformOwner, parameter: Parameter, position: Float): PuppetModel =
	rewriteGeometry(owner) { grid, interpolator -> grid.withKeyInserted(parameter.id, position, interpolator) }

/**
 * This model with [owner]'s geometry key [keyIndex] removed from [parameter]'s axis.
 *
 * REFUSED for a deformer when the removal would collapse its last axis: a deformer's shape lives only in
 * its keyform cells, so an unkeyed deformer and everything under it would vanish.  A drawable has a rest
 * mesh, so the same removal there simply returns it to its rest shape.
 *
 * @param KeyformOwner owner     The entity whose geometry track to edit.
 * @param Parameter    parameter The parameter whose axis to remove from.
 * @param Int          keyIndex  The key's ordinal on that axis.
 * @return PuppetModel The model with the key removed, or this on a refusal.
 */
fun PuppetModel.withGeometryKeyRemoved(owner: KeyformOwner, parameter: Parameter, keyIndex: Int): PuppetModel =
	rewriteGeometryNullable(owner) { grid ->
		val reduced = grid.withKeyRemoved(parameter.id, keyIndex)
		if (reduced == null && owner is KeyformOwner.Deformer) grid else reduced
	}

/**
 * The lattice warp [warpId]'s keyform grid blends to at [pose]: the parent-space shape before any blend shape adds
 * to it, with its depth, which is what a capture with nothing pending pins.
 *
 * @param DeformerId warpId The warp.
 * @param Pose       pose   The pose, by parameter id; a parameter it does not name sits at its default.
 * @return WarpLatticeForm? The lattice, or null when the model holds no such warp or its grid does not bracket the pose.
 */
fun PuppetModel.warpGridLatticeAt(warpId: DeformerId, pose: Pose): WarpLatticeForm? {
	val warp = deformers.firstOrNull { deformer -> deformer.id == warpId } as? Deformer.Warp ?: return null

	return warp.gridLatticeAt(poseValueLookup(pose))
}

/**
 * This model with [form] captured as warp [warpId]'s lattice at [pose], keyed on [parameter] - the lattice
 * counterpart of [withChannelKeyCaptured], and where a Pose-mode shape lands when it is keyed.
 *
 * [form] is the grid's own lattice at the pose - the parent-space shape with any blend-shape contribution taken
 * out - which is what a pending Pose-mode lattice holds and what [warpGridLatticeAt] reads.
 *
 * @param DeformerId      warpId    The warp.
 * @param Parameter       parameter The parameter to key on.
 * @param Pose            pose      The pose the capture lands at.
 * @param WarpLatticeForm form      The lattice to store.
 * @return PuppetModel The model with the lattice captured, or this when the model holds no such warp or the grid
 *   algebra refused (a degenerate parameter range, a sparse grid, or a pose too close to a key to tell apart).
 */
fun PuppetModel.withWarpLatticeCaptured(warpId: DeformerId, parameter: Parameter, pose: Pose, form: WarpLatticeForm): PuppetModel {
	val warp = deformers.firstOrNull { deformer -> deformer.id == warpId } as? Deformer.Warp ?: return this
	val bound = warp.geometryGrid.withAxisSeeded(parameter, form) ?: return this
	// Compared against BOUND, not the warp's grid: a capture that refuses after a fresh seed must refuse the whole op,
	// or the bare axis bind would land while the shape the user made is dropped.
	val captured = bound.withFormCaptured(poseValueLookup(pose), form, WarpLatticeInterpolator)

	if (captured === bound) {
		return this
	}

	return withDeformer(warp.copy(geometryGrid = captured))
}

/**
 * The pivot bone [boneId]'s keyform grid blends to at [pose]: its parent-space origin, keyed angle, and scale before
 * any blend shape adds to them, which is what a capture with nothing pending pins.
 *
 * @param DeformerId boneId The bone.
 * @param Pose       pose   The pose, by parameter id; a parameter it does not name sits at its default.
 * @return RotationPivotForm? The pivot, or null when the model holds no such bone or its grid does not bracket the pose.
 */
fun PuppetModel.rotationGridPivotAt(boneId: DeformerId, pose: Pose): RotationPivotForm? {
	val bone = deformers.firstOrNull { deformer -> deformer.id == boneId } as? Deformer.Rotation ?: return null

	return rotationFormAt(bone.geometryGrid, poseValueLookup(pose))
}

/**
 * This model with [form] captured as bone [boneId]'s pivot at [pose], keyed on [parameter] - the bone's counterpart of
 * [withWarpLatticeCaptured], and where a Pose-mode pose of a bone lands when it is keyed.
 *
 * [form] is the grid's own pivot at the pose - with any blend-shape contribution taken out, and its angle without the
 * bone's base angle - which is what a pending Pose-mode pivot holds and what [rotationGridPivotAt] reads.
 *
 * @param DeformerId        boneId    The bone.
 * @param Parameter         parameter The parameter to key on.
 * @param Pose              pose      The pose the capture lands at.
 * @param RotationPivotForm form      The pivot to store.
 * @return PuppetModel The model with the pivot captured, or this when the model holds no such bone or the grid
 *   algebra refused (a degenerate parameter range, a sparse grid, or a pose too close to a key to tell apart).
 */
fun PuppetModel.withRotationPivotCaptured(boneId: DeformerId, parameter: Parameter, pose: Pose, form: RotationPivotForm): PuppetModel {
	val bone = deformers.firstOrNull { deformer -> deformer.id == boneId } as? Deformer.Rotation ?: return this
	val bound = bone.geometryGrid.withAxisSeeded(parameter, form) ?: return this
	// Compared against BOUND, not the bone's grid: a capture that refuses after a fresh seed must refuse the whole op,
	// or the bare axis bind would land while the pose the user made is dropped.
	val captured = bound.withFormCaptured(poseValueLookup(pose), form, RotationPivotInterpolator)

	if (captured === bound) {
		return this
	}

	return withDeformer(bone.copy(geometryGrid = captured))
}

/**
 * Applies a same-shaped rewrite to whichever geometry grid [owner] has, keeping the form type.
 *
 * The generic form, for ops whose expression does not depend on what a cell holds.  Returning the receiver
 * means "no change", matching the algebra's own refusal convention.
 *
 * @param KeyformOwner owner   The entity.
 * @param Function     rewrite Produces the new grid from the current one.
 * @return PuppetModel The rewritten model, or this.
 */
private fun PuppetModel.rewriteGeometry(
	owner: KeyformOwner,
	rewrite: (KeyformGrid<Nothing>) -> KeyformGrid<Nothing>,
): PuppetModel = rewriteGeometryNullable(owner) { grid -> rewrite(grid) }

/**
 * Applies a rewrite that needs the grid's matching [FormInterpolator].
 *
 * A second overload rather than a parameter on the first, because the interpolator's type is tied to the
 * grid's and only the per-owner dispatch below knows both at once.
 *
 * @param KeyformOwner owner   The entity.
 * @param Function     rewrite Produces the new grid from the current one and its interpolator.
 * @return PuppetModel The rewritten model, or this.
 */
private fun PuppetModel.rewriteGeometry(
	owner: KeyformOwner,
	rewrite: (KeyformGrid<Nothing>, FormInterpolator<Nothing>) -> KeyformGrid<Nothing>,
): PuppetModel =
	when (owner) {
		is KeyformOwner.Drawable -> {
			replaceDrawableGeometry(owner) { grid -> rewrite(grid.asNothing(), MeshDeltaInterpolator.asNothing()) }
		}

		is KeyformOwner.Deformer -> {
			replaceDeformerGeometry(
				owner = owner,
				onWarp = { grid -> rewrite(grid.asNothing(), WarpLatticeInterpolator.asNothing()) },
				onRotation = { grid -> rewrite(grid.asNothing(), RotationPivotInterpolator.asNothing()) },
			)
		}

		is KeyformOwner.Part, is KeyformOwner.Glue -> {
			this
		}
	}

/**
 * The shared owner dispatch: reads [owner]'s geometry grid, asks [rewrite] for the new one, writes it back.
 *
 * One place that knows which entity kinds carry geometry, so adding one is a compile error here rather
 * than a silently-ignored owner at three call sites.  A null result drops the grid entirely (the entity
 * becomes unkeyed); returning the receiver leaves the model untouched.
 *
 * @param KeyformOwner owner   The entity.
 * @param Function     rewrite Produces the new grid, the same grid to refuse, or null to drop it.
 * @return PuppetModel The rewritten model, or this.
 */
private fun PuppetModel.rewriteGeometryNullable(
	owner: KeyformOwner,
	rewrite: (KeyformGrid<Nothing>) -> KeyformGrid<Nothing>?,
): PuppetModel =
	when (owner) {
		is KeyformOwner.Drawable -> {
			replaceDrawableGeometry(owner) { grid -> rewrite(grid.asNothing()) }
		}

		is KeyformOwner.Deformer -> {
			replaceDeformerGeometry(
				owner = owner,
				onWarp = { grid -> rewrite(grid.asNothing()) },
				onRotation = { grid -> rewrite(grid.asNothing()) },
			)
		}

		is KeyformOwner.Part, is KeyformOwner.Glue -> {
			this
		}
	}

/**
 * This drawable's geometry grid, or null when the id is unknown or it has none.
 *
 * @param KeyformOwner.Drawable owner The drawable to look up.
 */
private fun PuppetModel.drawableGeometry(owner: KeyformOwner.Drawable) =
	drawables.firstOrNull { candidate -> candidate.id == owner.id }?.geometryGrid

/**
 * Runs [rewrite] over a drawable's mesh-delta grid and writes the result back.
 *
 * @param KeyformOwner.Drawable owner   The drawable.
 * @param Function              rewrite Produces the new grid, the same one to refuse, or null to drop it.
 * @return PuppetModel The rewritten model, or this.
 */
private fun <TForm> PuppetModel.replaceDrawableGeometry(
	owner: KeyformOwner.Drawable,
	rewrite: (KeyformGrid<TForm>) -> KeyformGrid<TForm>?,
): PuppetModel {
	@Suppress("UNCHECKED_CAST")
	val grid = (drawableGeometry(owner) as KeyformGrid<TForm>?) ?: return this
	val rewritten = rewrite(grid)

	if (rewritten === grid) {
		return this
	}

	@Suppress("UNCHECKED_CAST")
	return copy(
		drawables =
			drawables.map { candidate ->
				if (candidate.id == owner.id) {
					candidate.copy(geometryGrid = rewritten as KeyformGrid<MeshDeltaForm>?)
				} else {
					candidate
				}
			},
	)
}

/**
 * Runs the matching rewrite over a deformer's lattice or pivot grid and writes the result back.
 *
 * @param KeyformOwner.Deformer owner      The deformer.
 * @param Function              onWarp     The rewrite for a warp's lattice grid.
 * @param Function              onRotation The rewrite for a rotation's pivot grid.
 * @return PuppetModel The rewritten model, or this.
 */
private fun <TForm> PuppetModel.replaceDeformerGeometry(
	owner: KeyformOwner.Deformer,
	onWarp: (KeyformGrid<TForm>) -> KeyformGrid<TForm>?,
	onRotation: (KeyformGrid<TForm>) -> KeyformGrid<TForm>?,
): PuppetModel {
	val deformer = deformers.firstOrNull { candidate -> candidate.id == owner.id } ?: return this

	@Suppress("UNCHECKED_CAST")
	val grid =
		when (deformer) {
			is Deformer.Warp -> deformer.geometryGrid as KeyformGrid<TForm>?
			is Deformer.Rotation -> deformer.geometryGrid as KeyformGrid<TForm>?
		} ?: return this
	val rewritten =
		when (deformer) {
			is Deformer.Warp -> onWarp(grid)
			is Deformer.Rotation -> onRotation(grid)
		}

	if (rewritten === grid) {
		return this
	}

	@Suppress("UNCHECKED_CAST")
	return copy(
		deformers =
			deformers.map { candidate ->
				when {
					candidate.id != owner.id -> {
						candidate
					}

					candidate is Deformer.Warp -> {
						candidate.copy(
							geometryGrid = rewritten as KeyformGrid<WarpLatticeForm>?,
						)
					}

					candidate is Deformer.Rotation -> {
						candidate.copy(
							geometryGrid = rewritten as KeyformGrid<RotationPivotForm>?,
						)
					}

					else -> {
						candidate
					}
				}
			},
	)
}

/**
 * Views a grid as one over an unconstrained form type.
 *
 * The ops here move, insert, and remove KEYS without depending on the cell type, so the form type is
 * irrelevant to them - but Kotlin has no way to say "any grid" without a type argument.  Confined to this
 * file, and sound because [KeyformGrid] is immutable and a cell is only ever read or built through the
 * interpolator of its own grid.
 *
 * @return KeyformGrid<Nothing> This grid, typed over no form.
 */
@Suppress("UNCHECKED_CAST")
private fun <TForm> KeyformGrid<TForm>.asNothing(): KeyformGrid<Nothing> = this as KeyformGrid<Nothing>

/**
 * The [asNothing] counterpart for an interpolator, for the same reason and with the same confinement.
 *
 * @return FormInterpolator<Nothing> This interpolator, typed over no form.
 */
@Suppress("UNCHECKED_CAST")
private fun <TForm> FormInterpolator<TForm>.asNothing(): FormInterpolator<Nothing> = this as FormInterpolator<Nothing>

/**
 * Moves [owner]'s geometry key [keyIndex] to [toValue], as one undo step.
 *
 * @param KeyformOwner owner     The entity.
 * @param Parameter    parameter The parameter whose axis the key sits on.
 * @param Int          keyIndex  The key's ordinal on that axis.
 * @param Float        toValue   The new position.
 */
fun EditorSession.moveGeometryKey(owner: KeyformOwner, parameter: Parameter, keyIndex: Int, toValue: Float) {
	mutate(KeyformChange.MoveKey(null)) { model -> model.withGeometryKeyMoved(owner, parameter, keyIndex, toValue) }
}

/**
 * Inserts a shape-preserving key at [position] on [owner]'s geometry track, as one undo step.
 *
 * @param KeyformOwner owner     The entity.
 * @param Parameter    parameter The parameter whose axis to insert on.
 * @param Float        position  The new key's parameter value.
 */
fun EditorSession.insertGeometryKeyAt(owner: KeyformOwner, parameter: Parameter, position: Float) {
	mutate(KeyformChange.InsertKey(null)) { model -> model.withGeometryKeyInserted(owner, parameter, position) }
}

/**
 * Removes [owner]'s geometry key [keyIndex], as one undo step.
 *
 * @param KeyformOwner owner     The entity.
 * @param Parameter    parameter The parameter whose axis to remove from.
 * @param Int          keyIndex  The key's ordinal on that axis.
 */
fun EditorSession.removeGeometryKeyAt(owner: KeyformOwner, parameter: Parameter, keyIndex: Int) {
	mutate(KeyformChange.DeleteKey(null)) { model -> model.withGeometryKeyRemoved(owner, parameter, keyIndex) }
}