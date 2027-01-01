package org.umamo.runtime.modifier

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.deformersWithAncestors

/*
 * What a [ModifiedPuppet] records about its run, so the next run can tell which results still hold.
 */

/**
 * Evaluation record for one drawable.
 *
 * @property Drawable           authored The unmodified source drawable.
 * @property List<ModifierStep> steps    Per-modifier steps executed in order.
 * @property Drawable           modified The resulting drawable, before glue midpoint placement.
 */
internal class ModifiedDrawable(
	val authored: Drawable,
	val steps: List<ModifierStep>,
	val modified: Drawable,
) {
	/**
	 * Returns the endpoint pairs of all vertices added by the steps, in order, matching [ModifierResult.Modified.midpointEnds].
	 *
	 * @return IntArray Two endpoint indices per added vertex, or an empty array if no step recorded midpoints.
	 */
	fun midpointEnds(): IntArray {
		if (steps.all { step -> step.midpointEnds.isEmpty() }) {
			return IntArray(0)
		}

		val authoredCount = steps.first().given.mesh.vertexCount
		val ends = IntArray((steps.last().returned.mesh.vertexCount - authoredCount) * 2) { NOT_A_MIDPOINT }

		for (step in steps) {
			step.midpointEnds.copyInto(ends, (step.given.mesh.vertexCount - authoredCount) * 2)
		}

		return ends
	}
}

/**
 * Cached record of a single modifier execution on one mesh, paired with its inputs so unchanged steps can be reused.
 *
 * @property ModifierKind               kind         The executed modifier kind.
 * @property Map<String, ModifierValue> settings     The modifier's settings map.
 * @property DrawableGeometry           given        The input geometry.
 * @property RestSources?               rests        Dependencies for any requested rest positions, or null if unused.
 * @property DrawableGeometry           made         Raw geometry returned by the kind (equal to [given] when the modifier did not apply).
 * @property IntArray                   midpointEnds Endpoint pairs of the added vertices, as in [ModifierResult.Modified.midpointEnds].
 * @property PlacementSources?          placement    Dependencies for midpoint placement, or null when unplaced.
 * @property DrawableGeometry           returned     The output geometry: [made] with its midpoints placed.
 * @property ModifierProblemReason?     problem      Reason the modifier did not apply, or null on success.
 */
internal class ModifierStep(
	val kind: ModifierKind,
	val settings: Map<String, ModifierValue>,
	val given: DrawableGeometry,
	val rests: RestSources?,
	val made: DrawableGeometry,
	val midpointEnds: IntArray,
	val placement: PlacementSources?,
	val returned: DrawableGeometry,
	val problem: ModifierProblemReason?,
)

/**
 * Identifies a modifier within a puppet, since modifier ids are only unique within a single owner's stack.
 *
 * @property ModifierOwner owner      The owning object.
 * @property ModifierId    modifierId The modifier's id within the owner's stack.
 */
internal data class ModifierKey(val owner: ModifierOwner, val modifierId: ModifierId)

/**
 * Cached [ModifierKind.refusal] verdict for one modifier, reused while target mesh topology is unchanged.
 *
 * @property ModifierKind               kind     The modifier kind.
 * @property Map<String, ModifierValue> settings The modifier's settings map.
 * @property List<DrawableMesh>         meshes   The target meshes passed to the refusal check.
 * @property ModifierProblemReason?     problem  The refusal or failure reason, or null if permitted.
 */
internal class RefusalCheck(
	val kind: ModifierKind,
	val settings: Map<String, ModifierValue>,
	val meshes: List<DrawableMesh>,
	val problem: ModifierProblemReason?,
) {
	/**
	 * Returns whether this cached verdict still applies without re-running the check.
	 *
	 * @param RunnableModifier   runnable  The modifier to check.
	 * @param List<DrawableMesh> newMeshes The current target meshes.
	 * @return Boolean True when the kind, settings, and every mesh's topology match.
	 */
	fun holdsFor(runnable: RunnableModifier, newMeshes: List<DrawableMesh>): Boolean =
		kind === runnable.kind &&
			settings == runnable.modifier.settings &&
			meshes.size == newMeshes.size &&
			meshes.indices.all { index -> meshes[index].isConnectedLike(newMeshes[index]) }
}

/**
 * Dependencies (other than the mesh itself) affecting a mesh's rest positions in deformer space.
 *
 * @property Set<DeformerId>  requested  Deformers whose spaces were queried.
 * @property List<DeformerId> carriers   Deformers carrying the mesh.
 * @property List<Deformer>   chains     Each carrier and requested deformer together with all its ancestors.
 * @property List<Parameter>  parameters Model parameters defining the default pose.
 */
internal class RestSources(
	val requested: Set<DeformerId>,
	val carriers: List<DeformerId>,
	val chains: List<Deformer>,
	val parameters: List<Parameter>,
) {
	/**
	 * Returns whether [other] would produce identical rest positions.
	 *
	 * @param RestSources other The dependencies to compare against.
	 * @return Boolean True when all dependencies match.
	 */
	fun isSameAs(other: RestSources): Boolean =
		requested == other.requested && carriers == other.carriers && chains.hasSameItemsAs(other.chains) && parameters === other.parameters
}

/**
 * Dependencies (other than mesh geometry) affecting where drawables are placed in the default pose.
 *
 * @property List<Drawable>  drawables  The drawables (opacity included).
 * @property List<Glue>      glues      The glues between them.
 * @property List<Deformer>  chains     Each carrying deformer and all its ancestors.
 * @property List<Parameter> parameters Model parameters defining the default pose.
 */
internal class PlacementSources(
	val drawables: List<Drawable>,
	val glues: List<Glue>,
	val chains: List<Deformer>,
	val parameters: List<Parameter>,
) {
	/**
	 * Returns whether [other] would produce identical default-pose placement.
	 *
	 * @param PlacementSources other The dependencies to compare against.
	 * @return Boolean True when all dependencies match.
	 */
	fun isSameAs(other: PlacementSources): Boolean =
		drawables.hasSameItemsAs(other.drawables) && glues.hasSameItemsAs(other.glues) && chains.hasSameItemsAs(other.chains) && parameters === other.parameters
}

/**
 * Cached midpoint-placement record for a connected group of glued meshes.
 *
 * @property PlacementSources          sources    Placement dependencies for the group's post-modifier drawables.
 * @property Map<DrawableId, Drawable> placedById Drawables whose midpoints were adjusted by glue placement.
 */
internal class GluedGroup(val sources: PlacementSources, val placedById: Map<DrawableId, Drawable>)

/**
 * Captures the default-pose placement dependencies of [drawables] and [glues] in this puppet.
 *
 * @param List<Drawable>       drawables The target drawables.
 * @param List<Glue>           glues     The glues connecting them.
 * @param Iterable<DeformerId> carriers  Deformers carrying the drawables; given when the geometry in use is not the drawables' own.
 * @return PlacementSources The captured dependencies.
 */
internal fun PuppetModel.placementSources(
	drawables: List<Drawable>,
	glues: List<Glue>,
	carriers: Iterable<DeformerId> = drawables.flatMap { drawable -> drawable.carryingDeformers() },
): PlacementSources = PlacementSources(drawables, glues, deformersWithAncestors(carriers), parameters)

/**
 * Returns whether two geometries have identical vertex and rest positions.
 *
 * @param DrawableGeometry other The geometry to compare against.
 * @return Boolean True when every position and rest position matches.
 */
internal fun DrawableGeometry.isPlacedLike(other: DrawableGeometry): Boolean {
	val influences = skin?.influences.orEmpty()
	val otherInfluences = other.skin?.influences.orEmpty()

	return mesh.positions.contentEquals(other.mesh.positions) &&
		mesh.localPositions.contentEquals(other.mesh.localPositions) &&
		mesh.defaultPositions.contentEquals(other.mesh.defaultPositions) &&
		influences.indices.all { index -> influences[index].restPositions.contentEquals(otherInfluences[index].restPositions) }
}

/**
 * Returns whether both lists contain the exact same object instances in the same order.
 *
 * @param List<TItem> other The list to compare against.
 * @return Boolean True when element references and order match.
 */
internal fun <TItem> List<TItem>.hasSameItemsAs(other: List<TItem>): Boolean = size == other.size && indices.all { index -> this[index] === other[index] }