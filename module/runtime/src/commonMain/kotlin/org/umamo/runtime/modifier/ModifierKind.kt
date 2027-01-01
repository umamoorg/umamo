package org.umamo.runtime.modifier

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableMesh

/** Sentinel written twice in [ModifierResult.Modified.midpointEnds] for an added vertex that is not an edge midpoint. */
const val NOT_A_MIDPOINT = -1

/**
 * Modifier implementation registered in a [ModifierKindRegistry].  Operates on one mesh at a time regardless of which
 * object owns the modifier instance.
 *
 * @property ModifierKindId           id       Namespaced identifier referenced by [ObjectModifier.kindId].
 * @property Set<ModifierOwnerKind>   owners   Object kinds to which this modifier may be attached.
 * @property List<ModifierSetting<*>> settings Setting schemas in display order.
 * @property Function?                refusal  Optional whole-modifier check over all target meshes before execution; returns a
 *                                             refusal or null.  Must depend only on topology (vertex count, triangles, loose
 *                                             edges), as results are cached while topology matches.
 * @property Function                 modify   Pure, thread-safe transformation applied to one mesh.
 */
class ModifierKind(
	val id: ModifierKindId,
	val owners: Set<ModifierOwnerKind>,
	val settings: List<ModifierSetting<*>> = emptyList(),
	val refusal: ((meshes: List<DrawableMesh>, settings: Map<String, ModifierValue>) -> ModifierResult.Refused?)? = null,
	val modify: (ModifierInput) -> ModifierResult,
)

/** Object kinds that can own a modifier stack. */
enum class ModifierOwnerKind {
	Part,
	Drawable,
	Warp,
	Bone,
}

/**
 * Per-mesh input passed to a [ModifierKind].  Arrays in [geometry] belong to the authored model and must be treated as
 * read-only; replace them instead of mutating in place.
 *
 * @property DrawableGeometry           geometry Mesh geometry produced by preceding modifiers (or the authored mesh).
 * @property Map<String, ModifierValue> settings Stored settings map, read via [ModifierSetting.readFrom].
 * @property Function                   restsOf  Returns interleaved `(x, y)` rest positions for each vertex in the
 *                                               given deformer's space (NaN for unreachable vertices), or null if the
 *                                               default pose does not draw the mesh or deformer.
 */
class ModifierInput(
	val geometry: DrawableGeometry,
	val settings: Map<String, ModifierValue>,
	val restsOf: (DeformerId) -> FloatArray?,
)

/** Result returned by a [ModifierKind] for one mesh. */
sealed interface ModifierResult {
	/**
	 * Successful evaluation producing [geometry].
	 *
	 * Existing vertices must remain first and in their original order; newly added vertices follow them.
	 *
	 * Recording midpoint endpoints lets post-processing place them on the default-pose edge midpoint (preserving shape
	 * inside curved warps) and propagate glues onto midpoints along shared seams.
	 *
	 * @property DrawableGeometry geometry     The resulting geometry, or the input instance when unchanged.
	 * @property IntArray         midpointEnds Endpoint index pairs for each added vertex in order, or [NOT_A_MIDPOINT] twice
	 *                                         for non-midpoints.  Empty when no vertex is a midpoint.
	 */
	class Modified(val geometry: DrawableGeometry, val midpointEnds: IntArray = IntArray(0)) : ModifierResult

	/**
	 * Expected refusal indicating the modifier cannot apply to this mesh, which is left unchanged.
	 *
	 * @property String       messageKey Localization key describing the reason.
	 * @property List<String> arguments  Placeholder arguments in order.
	 */
	class Refused(val messageKey: String, val arguments: List<String> = emptyList()) : ModifierResult
}