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
 * Copied keys with the context needed to paste them.  Shares [KeyformGrid] instances with the source document; grids are
 * immutable, so subsequent edits do not affect the copy.
 *
 * @property List<CopiedKeys>     keys      Copied keys, grouped by track and parameter.
 * @property Pose                 pose      Parameter values when the keys were copied.
 * @property Set<SelectionTarget> selection Objects selected at copy time.
 * @property PuppetModel          model     Minimal model holding the key owners, their ancestor deformers, and the
 *                                          parameters they use, without artwork.
 */
class KeyCopy(
	val keys: List<CopiedKeys>,
	val pose: Pose,
	val selection: Set<SelectionTarget>,
	val model: PuppetModel,
) {
	/** Total number of copied keys. */
	val count: Int get() = keys.sumOf { copied -> copied.values.size }
}

/**
 * Keys copied from one track on one parameter.
 *
 * @property KeyformTrackRef track     Source track.
 * @property Parameter       parameter Source parameter snapshot.
 * @property List<Float>     values    Copied key values, sorted ascending.
 * @property KeyformGrid<*>  grid      Full track grid, used to read deltas from default and other-axis values.
 * @property ShapeFit?       fit       Shape compatibility requirements, or null for channel tracks.
 */
class CopiedKeys(
	val track: KeyformTrackRef,
	val parameter: Parameter,
	val values: List<Float>,
	val grid: KeyformGrid<*>,
	val fit: ShapeFit?,
)

/**
 * Structural compatibility criteria for pasting shape keys onto another owner.
 *
 * @property DeformerId? parent       Parent deformer whose coordinate space stores the positions, or null for canvas space.
 * @property Boolean     parentIsWarp Whether [parent] is a warp deformer (normalized 0–1 space) rather than a rotation
 *                                    deformer (pixel space).
 * @property ShapeSize   size         Stored geometry layout.
 */
data class ShapeFit(val parent: DeformerId?, val parentIsWarp: Boolean, val size: ShapeSize)

/** Stored geometry layout of a shape key. */
sealed interface ShapeSize {
	/**
	 * Drawable mesh vertices.
	 *
	 * @property Int pointCount Vertex count.
	 */
	data class Mesh(val pointCount: Int) : ShapeSize

	/**
	 * Warp deformer lattice points.
	 *
	 * @property Int rows    Lattice row count.
	 * @property Int columns Lattice column count.
	 */
	data class Lattice(val rows: Int, val columns: Int) : ShapeSize

	/** Rotation deformer pivot. */
	data object Pivot : ShapeSize
}

/**
 * Computes the [ShapeFit] of [owner], or null if it is absent or has no shape.
 *
 * @param KeyformOwner owner Track owner.
 * @return ShapeFit? Compatibility descriptor, or null.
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
 * Builds a [ShapeFit] under [parent].
 *
 * @param DeformerId? parent Parent deformer, or null for canvas space.
 * @param ShapeSize   size   Stored geometry layout.
 * @return ShapeFit Compatibility descriptor.
 */
private fun PuppetModel.shapeFitUnder(parent: DeformerId?, size: ShapeSize): ShapeFit = ShapeFit(parent, parentIsWarp = parent != null && deformerById[parent] is Deformer.Warp, size)

/**
 * Copies the specified keys from this model.
 *
 * @param List                 keys      Triples of track, parameter, and key ordinal; invalid entries are skipped.
 * @param Pose                 pose      Current editor pose.
 * @param Set<SelectionTarget> selection Objects selected at copy time.
 * @return KeyCopy? The copy, or null if no valid keys remain.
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
 * Returns a copy of this model retaining only [owners], their ancestor deformers, and the parameters they use.
 *
 * @param Set<KeyformOwner> owners Owners to keep.
 * @return PuppetModel Filtered model.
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