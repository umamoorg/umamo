package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.eval.DeformerWorld
import org.umamo.render.eval.RotationWorld
import org.umamo.render.eval.WarpWorld
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner

/** The triangle list of a shape that never fills. */
internal val NO_TRIANGLES = IntArray(0)

/** Every deformer role, what a frame showing every deformer of a kind draws of it. */
internal val EVERY_DEFORMER_ROLE: Set<DeformerRole> = DeformerRole.entries.toSet()

/** The roles a frame that shows only the picked deformers of a kind draws of it. */
private val PICKED_DEFORMER_ROLES: Set<DeformerRole> = setOf(DeformerRole.Selected, DeformerRole.Active)

/**
 * Which color a deformer draws in over the art: the idle color of one shown only because its area shows every
 * deformer of its kind, the selected color, or the active color.  The layer draws the roles in this order, so a
 * selected deformer lands over an idle one and the active deformer over both.
 */
enum class DeformerRole {
	Idle,
	Selected,
	Active,
}

/**
 * The deformers the 2D viewport draws over the art, each in its role, and the sizes it draws them at: a warp as its
 * lattice, a rotation as a bone.  The value names the deformers and nothing more: the renderer reads each one's shape
 * from the pose it is drawing, so a deformer follows its art through every pose without a new value, and the clicks
 * that read the same pose land on what is drawn.
 *
 * An [DeformerRole.Idle] deformer draws only in a frame that shows every deformer of its kind
 * ([org.umamo.render.FrameOverlays.allLattices], [org.umamo.render.FrameOverlays.allBones]); a selected or active one
 * draws in every frame that draws the mesh overlay.
 *
 * @property Map<DeformerId, DeformerRole>     roles      The deformers to draw, each in its role.  One the pose hides is left
 *   out.
 * @property MeshOverlaySizes                  sizes      The dot radius and the line width, in display pixels.
 * @property Set<DeformerId>                   pendingIds The deformers posed in Pose mode and not yet keyed, a warp's lattice or a
 *   bone's pivot, each drawn in its kind's pending color whatever its role.
 * @property Map<DeformerId, BoneEnvelopeView> envelopes  The bones whose envelope to draw, which need not be in [roles]: the
 *   Edit cage draws a bone being edited.
 */
class DeformerOverlay(
	val roles: Map<DeformerId, DeformerRole>,
	val sizes: MeshOverlaySizes,
	val pendingIds: Set<DeformerId> = emptySet(),
	val envelopes: Map<DeformerId, BoneEnvelopeView> = emptyMap(),
)

/**
 * One deformer as the current pose draws it, in world space, x right and z up, the space the 2D viewport projects
 * and picks in: a warp's lattice ([LatticePoints]) or a bone's kite ([BonePoints]).  Immutable; a pose that leaves a
 * deformer where it was keeps the same instance, so whatever compares it by identity (the GPU upload) does nothing.
 */
sealed interface DeformerPoints {
	/** Every point the deformer draws at the pose, interleaved x, z: what a framing box around it covers. */
	val world: FloatArray

	/** The one world point, as [x, z], a box or a circle select takes the deformer by. */
	val center: FloatArray

	/**
	 * What the deformer draws in [role], and so what picks it.  Each shape is built once per instance, so an unmoved
	 * deformer hands back the same arrays and the upload that compares them by identity does nothing.
	 *
	 * @param DeformerRole role The deformer's role.
	 * @return DeformerShape The drawn shape.
	 */
	fun shapeFor(role: DeformerRole): DeformerShape
}

/**
 * What of one deformer is drawn, and so what a click on it can land on: the points, the edges between them, how many
 * of the points, from the first, are dotted, and the triangles that fill.  The undotted rest are only the edges'
 * anchors.
 *
 * @property FloatArray positions     The points in world space, interleaved x, z.
 * @property IntArray   edgeEndpoints The edges as index pairs into [positions].
 * @property Int        dotCount      How many points, from the first, draw a dot and pick as a point.
 * @property IntArray   fillTriangles The filled triangles as index triples into [positions]: a bone's body.  Empty
 *   for a shape that never fills, as a lattice is.
 * @property Float?     dotSpacing    How far apart the dotted points sit, in world units, for a shape whose dots shrink at
 *   low zoom to stay apart, as a lattice's do ([pointSpacing]); null for dots that keep their size, a bone's.
 */
class DeformerShape(
	val positions: FloatArray,
	val edgeEndpoints: IntArray,
	val dotCount: Int,
	val fillTriangles: IntArray = NO_TRIANGLES,
	val dotSpacing: Float? = null,
)

/**
 * Every deformer the pose built, in the model's deformer order, from the pose's baked worlds: each warp's lattice
 * and each rotation's bone.  A deformer the pose hides is absent, as it is from the bake.
 *
 * Instances carry over from [previous] wherever they still hold ([latticePointsOf], [bonePointsOf]), so the GPU
 * upload and buffers that compare them by identity are left alone.
 *
 * @param List<Deformer>                  deformers The model's deformers, in model order.
 * @param Map<DeformerId, DeformerWorld>  worlds    The pose's baked deformer worlds.
 * @param Map<DeformerId, DeformerPoints> previous  What the previous pose produced, or empty.
 * @return Map<DeformerId, DeformerPoints> The deformers, in model order.
 */
internal fun deformerPointsOf(
	deformers: List<Deformer>,
	worlds: Map<DeformerId, DeformerWorld>,
	previous: Map<DeformerId, DeformerPoints>,
): Map<DeformerId, DeformerPoints> {
	val drawn = LinkedHashMap<DeformerId, DeformerPoints>()

	for (deformer in deformers) {
		val earlier = previous[deformer.id]
		val points: DeformerPoints? =
			when (deformer) {
				is Deformer.Warp -> (worlds[deformer.id] as? WarpWorld)?.let { world -> latticePointsOf(world, earlier as? LatticePoints) }
				is Deformer.Rotation -> (worlds[deformer.id] as? RotationWorld)?.let { world -> bonePointsOf(world, deformer.length, earlier as? BonePoints) }
			}

		if (points != null) {
			drawn[deformer.id] = points
		}
	}

	return drawn
}

/**
 * The deformer layer the renderer draws: a direct overlay of kind [MeshOverlayKind.Deformers] holding each deformer
 * [overlay] lists that [points] holds, in model order, each styled by its kind, role, and pending mark
 * ([MeshStyle.Lattice], [MeshStyle.Bone]) and drawn in its role's shape ([DeformerPoints.shapeFor]).  Null when none
 * of them is drawn.
 *
 * [previous] is handed back whole when nothing in it changed, and each mesh value in it is reused while its style
 * and shape hold, so a frame over an unchanged pose and selection uploads nothing.
 *
 * @param DeformerOverlay                 overlay  The deformers to draw and their roles.
 * @param Map<DeformerId, DeformerPoints> points   The current pose's deformers ([deformerPointsOf]), in model order.
 * @param DirectMeshOverlay?              previous The layer the previous call produced, or null.
 * @return DirectMeshOverlay? The layer, or null when no listed deformer is drawn.
 */
internal fun deformerLayerOf(
	overlay: DeformerOverlay,
	points: Map<DeformerId, DeformerPoints>,
	previous: DirectMeshOverlay?,
): DirectMeshOverlay? {
	val previousByOwner = previous?.overlay?.meshes?.associateBy { mesh -> mesh.owner } ?: emptyMap()
	val meshes = ArrayList<MeshOverlayMesh>()
	val positionsByOwner = HashMap<ElementOwner, FloatArray>()
	val trianglesByOwner = HashMap<ElementOwner, IntArray>()
	val dotSpacingByOwner = HashMap<ElementOwner, Float>()

	for ((deformerId, deformerPoints) in points) {
		val role = overlay.roles[deformerId] ?: continue
		val owner = ElementOwner.Deformer(deformerId)
		val held = previousByOwner[owner]
		val style: MeshStyle =
			when (deformerPoints) {
				is LatticePoints -> MeshStyle.Lattice(role, deformerId in overlay.pendingIds)
				is BonePoints -> MeshStyle.Bone(role, deformerId in overlay.pendingIds)
			}
		val shape = deformerPoints.shapeFor(role)
		val mesh =
			if (held != null && held.style == style && held.edgeEndpoints === shape.edgeEndpoints) {
				held
			} else {
				MeshOverlayMesh(
					owner = owner,
					vertexCount = shape.positions.size / 2,
					edgeEndpoints = shape.edgeEndpoints,
					vertexFlags = ByteArray(0),
					edgeFlags = ByteArray(0),
					faceFlags = ByteArray(0),
					activeVertex = null,
					activeEdge = null,
					activeFace = null,
					style = style,
					vertexDotCount = shape.dotCount,
				)
			}
		meshes.add(mesh)
		positionsByOwner[owner] = shape.positions
		trianglesByOwner[owner] = shape.fillTriangles
		shape.dotSpacing?.let { spacing -> dotSpacingByOwner[owner] = spacing }
	}

	if (meshes.isEmpty()) {
		return null
	}

	if (previous != null && previous.overlay.sizes == overlay.sizes && sameLayer(previous, meshes, positionsByOwner)) {
		return previous
	}

	return DirectMeshOverlay(
		MeshOverlay(MeshOverlayKind.Deformers, MeshOverlaySelectMode.Vertex, meshes, overlay.sizes),
		positionsByOwner,
		trianglesByOwner,
		dotSpacingByOwner,
	)
}

/**
 * Whether [previous] already holds exactly these meshes, in this order, over these position arrays.
 *
 * @param DirectMeshOverlay             previous         The earlier layer.
 * @param List<MeshOverlayMesh>         meshes           The meshes the layer would hold now.
 * @param Map<ElementOwner, FloatArray> positionsByOwner Their positions.
 * @return Boolean True when every mesh and array is the same instance.
 */
internal fun sameLayer(previous: DirectMeshOverlay, meshes: List<MeshOverlayMesh>, positionsByOwner: Map<ElementOwner, FloatArray>): Boolean {
	val previousMeshes = previous.overlay.meshes

	if (previousMeshes.size != meshes.size) {
		return false
	}

	for (meshIndex in meshes.indices) {
		val mesh = meshes[meshIndex]

		if (previousMeshes[meshIndex] !== mesh || previous.positionsByOwner[mesh.owner] !== positionsByOwner[mesh.owner]) {
			return false
		}
	}

	return true
}

/**
 * The roles a frame drawing with [overlays] draws of one kind of deformer.
 *
 * @param FrameOverlays overlays   The frame's overlay options.
 * @param Boolean       showsEvery Whether the frame shows every deformer of the kind.
 * @return Set<DeformerRole> The drawn roles.
 */
private fun rolesDrawnIn(overlays: FrameOverlays, showsEvery: Boolean): Set<DeformerRole> =
	when {
		!overlays.meshOverlay || overlays.deformerOpacity <= 0f -> emptySet()
		showsEvery -> EVERY_DEFORMER_ROLE
		else -> PICKED_DEFORMER_ROLES
	}

/**
 * The roles a frame drawing with [overlays] draws lattices in.  With [boneRolesDrawnIn], the one rule both the
 * renderer's deformer draws and the picks over them ([deformersDrawnIn]) read, so a pick - and so a hover - never
 * lands on a deformer the area does not draw.
 *
 * @param FrameOverlays overlays The frame's overlay options.
 * @return Set<DeformerRole> The drawn roles.
 */
fun latticeRolesDrawnIn(overlays: FrameOverlays): Set<DeformerRole> = rolesDrawnIn(overlays, overlays.allLattices)

/**
 * The roles a frame drawing with [overlays] draws bones in ([latticeRolesDrawnIn] is the lattices' half).
 *
 * @param FrameOverlays overlays The frame's overlay options.
 * @return Set<DeformerRole> The drawn roles.
 */
fun boneRolesDrawnIn(overlays: FrameOverlays): Set<DeformerRole> = rolesDrawnIn(overlays, overlays.allBones)

/**
 * The deformers a frame drawing with [overlays] shows of [points]: each listed deformer whose role the frame draws
 * for its kind ([latticeRolesDrawnIn], [boneRolesDrawnIn]), whole.  What box and circle select test by center; a
 * click reads the drawn shapes ([deformerShapesDrawnIn]).
 *
 * @param DeformerOverlay?                overlay  The deformers the renderer holds, or null.
 * @param Map<DeformerId, DeformerPoints> points   The current pose's deformers, in model order.
 * @param FrameOverlays                   overlays The frame's overlay options.
 * @return Map<DeformerId, DeformerPoints> The drawn deformers, in model order.
 */
fun deformersDrawnIn(
	overlay: DeformerOverlay?,
	points: Map<DeformerId, DeformerPoints>,
	overlays: FrameOverlays,
): Map<DeformerId, DeformerPoints> {
	if (overlay == null) {
		return emptyMap()
	}

	val latticeRoles = latticeRolesDrawnIn(overlays)
	val boneRoles = boneRolesDrawnIn(overlays)

	if (latticeRoles.isEmpty() && boneRoles.isEmpty()) {
		return emptyMap()
	}

	return points.filter { (deformerId, deformerPoints) ->
		val roles =
			when (deformerPoints) {
				is LatticePoints -> latticeRoles
				is BonePoints -> boneRoles
			}
		overlay.roles[deformerId] in roles
	}
}

/**
 * The shapes a frame drawing with [overlays] draws of [points]: each deformer [deformersDrawnIn] keeps, in its
 * role's shape ([DeformerPoints.shapeFor]).  What a click or a hover in that frame can land on, so a deformer picks
 * exactly where it is drawn.
 *
 * @param DeformerOverlay?                overlay  The deformers the renderer holds, or null.
 * @param Map<DeformerId, DeformerPoints> points   The current pose's deformers, in model order.
 * @param FrameOverlays                   overlays The frame's overlay options.
 * @return Map<DeformerId, DeformerShape> The drawn shapes, in model order.
 */
fun deformerShapesDrawnIn(
	overlay: DeformerOverlay?,
	points: Map<DeformerId, DeformerPoints>,
	overlays: FrameOverlays,
): Map<DeformerId, DeformerShape> {
	val drawn = deformersDrawnIn(overlay, points, overlays)

	if (overlay == null || drawn.isEmpty()) {
		return emptyMap()
	}

	val shapes = LinkedHashMap<DeformerId, DeformerShape>()

	for ((deformerId, deformerPoints) in drawn) {
		val role = overlay.roles[deformerId] ?: continue
		shapes[deformerId] = deformerPoints.shapeFor(role)
	}

	return shapes
}