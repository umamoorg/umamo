package org.umamo.edit.clipboard

import org.umamo.edit.Pose
import org.umamo.edit.SelectionTarget
import org.umamo.edit.keyform.trackFormsOf
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.keyform.axisIndexOf
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.withDerivedRenderRoot

/**
 * Copied keys, with everything a paste needs to put them on a track.  It shares the tracks' grids with the document
 * they were copied from, which is safe because a grid never changes, so no later edit reaches a copy.
 *
 * @property List<CopiedKeys>     keys      The keys, one entry for each track and parameter.
 * @property Pose                 pose      What every parameter the copied tracks are keyed on was at.
 * @property Set<SelectionTarget> selection The objects that were selected.
 * @property PuppetModel          model     The objects the tracks are of, with the deformers above them and the parameters
 *   they use, and no art.  A copy of the same keys made from it ([keyCopyOf]) is this one again.
 */
class KeyCopy(
	val keys: List<CopiedKeys>,
	val pose: Pose,
	val selection: Set<SelectionTarget>,
	val model: PuppetModel,
) {
	/** How many keys were copied. */
	val count: Int get() = keys.sumOf { copied -> copied.values.size }
}

/**
 * The keys copied from one track on one parameter.
 *
 * @property KeyformTrackRef track     The track.
 * @property Parameter       parameter The parameter, as it was.
 * @property List<Float>     values    Where on it the keys are, lowest first.
 * @property KeyformGrid<*>  grid      The whole track, since a key holds a form for each key of the track's other
 *   parameters, and the change it makes is measured from the track's form at the default.
 * @property ShapeFit?       fit       What a shape has to have in common with these to take them, or null for a track that
 *   holds values.
 */
class CopiedKeys(
	val track: KeyformTrackRef,
	val parameter: Parameter,
	val values: List<Float>,
	val grid: KeyformGrid<*>,
	val fit: ShapeFit?,
)

/**
 * What two shapes need in common for one to take the other's keys.
 *
 * @property DeformerId? parent       The deformer whose space the stored positions are in, or null for the canvas.
 * @property Boolean     parentIsWarp Whether that is a warp, whose space runs from 0 to 1 where a bone's is in pixels.  In
 *   another document the same id can be either.
 * @property ShapeSize   size         What is stored.
 */
data class ShapeFit(val parent: DeformerId?, val parentIsWarp: Boolean, val size: ShapeSize)

/** What a shape key stores a position for. */
sealed interface ShapeSize {
	/**
	 * Every point of a mesh.
	 *
	 * @property Int pointCount How many points the mesh has.
	 */
	data class Mesh(val pointCount: Int) : ShapeSize

	/**
	 * Every point of a warp's lattice.
	 *
	 * @property Int rows    The lattice's rows.
	 * @property Int columns The lattice's columns.
	 */
	data class Lattice(val rows: Int, val columns: Int) : ShapeSize

	/** A bone's one pivot. */
	data object Pivot : ShapeSize
}

/**
 * What [owner]'s shape is made of and measured from.
 *
 * @param KeyformOwner owner The entity.
 * @return ShapeFit? Its fit, or null when it is not in this model or has no shape.
 */
internal fun PuppetModel.shapeFitOf(owner: KeyformOwner): ShapeFit? =
	when (owner) {
		is KeyformOwner.Drawable -> {
			drawables.firstOrNull { drawable -> drawable.id == owner.id }?.let { drawable ->
				drawable.mesh?.let { mesh -> shapeFitUnder(drawable.parentDeformerId, ShapeSize.Mesh(mesh.localPositions.size / 2)) }
			}
		}

		is KeyformOwner.Deformer -> {
			deformerById[owner.id]?.let { deformer ->
				when (deformer) {
					is Deformer.Warp -> shapeFitUnder(deformer.parent, ShapeSize.Lattice(deformer.rows, deformer.columns))
					is Deformer.Rotation -> shapeFitUnder(deformer.parent, ShapeSize.Pivot)
				}
			}
		}

		is KeyformOwner.Part, is KeyformOwner.Glue -> {
			null
		}
	}

/**
 * The fit of a shape under [parent].
 *
 * @param DeformerId? parent The deformer whose space it is in, or null for the canvas.
 * @param ShapeSize   size   What is stored.
 * @return ShapeFit The fit.
 */
private fun PuppetModel.shapeFitUnder(parent: DeformerId?, size: ShapeSize): ShapeFit = ShapeFit(parent, parentIsWarp = parent != null && deformerById[parent] is Deformer.Warp, size)

/**
 * Copies the keys [keys] names.
 *
 * @param List                 keys      The (track, parameter, key ordinal) triples.  One that names no key is passed over.
 * @param Pose                 pose      The pose the editor shows.
 * @param Set<SelectionTarget> selection The selected objects.
 * @return KeyCopy? The copy, or null when [keys] names no key.
 */
fun PuppetModel.keyCopyOf(keys: List<Triple<KeyformTrackRef, Parameter, Int>>, pose: Pose, selection: Set<SelectionTarget>): KeyCopy? {
	val copied =
		keys
			.groupBy { (track, parameter, _) -> track to parameter.id }
			.mapNotNull { (place, group) ->
				val (track, parameterId) = place
				val grid = trackFormsOf(track)?.grid ?: return@mapNotNull null
				val axis = grid.axes.getOrNull(grid.axisIndexOf(parameterId)) ?: return@mapNotNull null
				val values = group.mapNotNull { (_, _, keyIndex) -> axis.keys.getOrNull(keyIndex) }.distinct().sorted()
				val fit = if (track is KeyformTrackRef.Geometry) shapeFitOf(track.owner) else null

				if (values.isEmpty()) null else CopiedKeys(track, group.first().second, values, grid, fit)
			}

	if (copied.isEmpty()) {
		return null
	}

	val valueAt = poseValueLookup(pose)
	val keyedOn = copied.flatMapTo(LinkedHashSet<ParameterId>()) { entry -> entry.grid.axes.map { axis -> axis.parameterId } }

	return KeyCopy(copied, keyedOn.associateWith(valueAt), selection, withOnlyOwners(copied.mapTo(HashSet()) { entry -> entry.track.owner }))
}

/**
 * The part of this model that says what the keys of some objects are: the objects, what they are measured from, and the
 * parameters they use.
 *
 * @param Set<KeyformOwner> owners The objects.
 * @return PuppetModel The model.
 */
private fun PuppetModel.withOnlyOwners(owners: Set<KeyformOwner>): PuppetModel {
	val drawableIds = HashSet<DrawableId>()
	val deformerIds = HashSet<DeformerId>()
	val partIds = HashSet<PartId>()

	for (owner in owners) {
		when (owner) {
			is KeyformOwner.Drawable -> drawableIds.add(owner.id)
			is KeyformOwner.Deformer -> deformerIds.add(owner.id)
			is KeyformOwner.Part -> partIds.add(owner.id)
			is KeyformOwner.Glue -> drawableIds.addAll(listOf(owner.meshA, owner.meshB))
		}
	}

	val keptDrawables = drawables.filter { drawable -> drawable.id in drawableIds }
	val keptDeformers = (deformerIds + keptDrawables.mapNotNull { drawable -> drawable.parentDeformerId }).flatMapTo(HashSet()) { id -> deformerChain(id).map { deformer -> deformer.id } }
	val keptParts = parts.filter { part -> part.id in partIds }.map { part -> part.copy(children = emptyList()) }

	return copy(
		parts = keptParts,
		deformers = deformers.filter { deformer -> deformer.id in keptDeformers },
		drawables = keptDrawables,
		rootChildren = keptParts.map { part -> OrgChild.Part(part.id) } + keptDrawables.map { drawable -> OrgChild.Drawable(drawable.id) },
		rootPartId = null,
		glues = glues.filter { glue -> KeyformOwner.Glue(glue.meshA, glue.meshB) in owners },
		atlas = PuppetAtlas.Empty,
		sources = emptyList(),
	).withOnlyUsedParameters().withDerivedRenderRoot()
}