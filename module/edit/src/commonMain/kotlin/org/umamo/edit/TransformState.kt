package org.umamo.edit

/** The farthest the Depth row pushes a depth rotation's pivot either way, in world px. */
const val PIVOT_DEPTH_LIMIT = 100_000f

/**
 * Placeable world-space 2D cursor used as a transform pivot and snap target.  Transient session
 * state outside [EditorSnapshot] (cursor moves are not undo steps).
 *
 * @property Float worldX The cursor's world-space x.
 * @property Float worldZ The cursor's world-space z (up).
 */
data class Cursor2d(val worldX: Float, val worldZ: Float)

/**
 * Placeable UV-editor cursor in normalized atlas coordinates.  Transient session state outside
 * [EditorSnapshot] (cursor moves are not undo steps).
 *
 * @property Float u The cursor's normalized atlas u coordinate.
 * @property Float v The cursor's normalized atlas v coordinate.
 */
data class UvCursor(val u: Float, val v: Float)

/**
 * What a modal Scale / Rotate turns the selection about (Blender's pivot point selector, the Period
 * pie).  MedianPoint is the covered vertices' centroid (the default); IndividualOrigins splits the
 * selection into connectivity islands (edit mode) or per drawable (object mode), each turning about
 * its own centroid; ActiveElement anchors on the active element (or active drawable); Cursor anchors
 * on the 2D cursor.
 */
enum class TransformPivotMode {
	MedianPoint,
	IndividualOrigins,
	ActiveElement,
	Cursor,
}

/**
 * Axis a modal Grab or Scale is locked to (X or Z during the gesture).  Named for the displayed
 * right-handed axes (X+ right, Z+ up), so AxisZ constrains position-array y coordinates.
 */
enum class TransformAxisConstraint {
	AxisX,
	AxisZ,
}

/**
 * Surface a depth rotation maps points onto, with radius equal to the pivot depth.  [Unchanged]
 * keeps a lattice's existing depth (or acts as [Flat] for meshes).  Declaration order is the cycle
 * order for [next].
 */
enum class DepthSurface {
	Unchanged,
	Flat,
	Cylinder,
	Sphere,
}

/**
 * The surface after this one in T's cycle: Unchanged, Flat, Cylinder, Sphere, then Unchanged again.
 *
 * @return DepthSurface The next surface.
 */
fun DepthSurface.next(): DepthSurface = DepthSurface.entries[(ordinal + 1) % DepthSurface.entries.size]

/**
 * [depthWorld] clamped into the Depth row's range - the one clamp every write of the pivot depth goes through (a
 * mid-gesture wheel push, the strip's write-back, and a saved document's seed).  A NaN lands on 0, the depth a fresh
 * session starts at.
 *
 * @param Float depthWorld The requested depth in world px.
 * @return Float The depth within -[PIVOT_DEPTH_LIMIT]..[PIVOT_DEPTH_LIMIT].
 */
fun clampPivotDepth(depthWorld: Float): Float = if (depthWorld.isNaN()) 0f else depthWorld.coerceIn(-PIVOT_DEPTH_LIMIT, PIVOT_DEPTH_LIMIT)

/**
 * The surface To Shape bends the selected points round, seen from the front: Cylinder bends the selection round one
 * axis, so its sides foreshorten toward two edges, and Sphere bends it out from the pivot every way, so it rounds toward
 * a circle - the surfaces a depth rotation turns ([DepthSurface]).
 */
enum class TargetShape {
	Cylinder,
	Sphere,
}

/**
 * Which radial pie menu is open over the viewport, or none (null in the session flow).  The pie
 * entries dispatch through the command registry; the session only coordinates which pie is showing
 * (a transient latch like the modal operators).
 */
enum class PieMenuKind {
	PivotMode,
	Snap,
	UvSnap,
	MergeTarget,
	InsertKey,
	Add,
	Parent,
	VertexGroups,
	Brush,
}

/**
 * Latched modal transform operator paired with the initiating viewport [areaId] (published
 * atomically so gesture capture, HUD, and confirm stay scoped to that split view).
 *
 * @property MeshOperatorKind kind   The latched operator.
 * @property String           areaId The initiating viewport's area id.
 */
data class ActiveOperator(
	val kind: MeshOperatorKind,
	val areaId: String,
)