package org.umamo.render.puppet

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.drawableId

/** The flag of a primitive nobody selected: drawn in the domain's idle color. */
const val OVERLAY_FLAG_IDLE: Byte = 0

/** The flag of a selected primitive: drawn in the domain's selected color. */
const val OVERLAY_FLAG_SELECTED: Byte = 1

/** The flag of the one active primitive of a domain: drawn last, in the domain's active color. */
const val OVERLAY_FLAG_ACTIVE: Byte = 2

/**
 * A bit ORed onto any of the three flags above: the primitive faces away from the viewer (a lattice folded round
 * behind itself), so it draws at its color's alpha times the frame's back-facing alpha.  The low two bits stay the
 * primitive's role.
 */
const val OVERLAY_FLAG_BACK: Byte = 4

/**
 * A bit ORed onto a vertex's or a triangle's flag: an Edit overlay marks the primitive in the palette's warning color,
 * a vertex by a ring and a triangle by a fill, besides drawing it by its role, in a frame with
 * [org.umamo.render.FrameOverlays.weightWarnings] on.
 */
const val OVERLAY_FLAG_WARNING: Byte = 8

/**
 * The weight of a vertex no group of its mesh holds any weight on, in [MeshOverlayMesh.vertexWeights].  Under 0, so the
 * weight fill can tell it from a vertex the shown group alone leaves at 0.
 */
const val OVERLAY_WEIGHT_UNHELD: Float = -1f

/**
 * Whether [flag] carries [OVERLAY_FLAG_BACK].
 *
 * @param Byte flag The flag.
 * @return Boolean True when the primitive faces away.
 */
fun overlayFlagIsBack(flag: Byte): Boolean = flag.toInt() and OVERLAY_FLAG_BACK.toInt() != 0

/**
 * Whether [flag] carries [OVERLAY_FLAG_WARNING].
 *
 * @param Byte flag The flag.
 * @return Boolean True when the primitive is marked with a warning.
 */
fun overlayFlagIsWarning(flag: Byte): Boolean = flag.toInt() and OVERLAY_FLAG_WARNING.toInt() != 0

/** What a mesh overlay is for, which decides what it draws. */
enum class MeshOverlayKind {
	/** The Edit-mode wireframe with its per-element flags. */
	Edit,

	/** The plain object wireframe: every listed mesh's edges in the idle color, with no fills and no dots. */
	ObjectWireframe,

	/**
	 * A UV area's Object-mode islands, each mesh filled and outlined whole in the colors of its own [IslandStyle], island
	 * by island in the overlay's order (back to front), with no dots.
	 */
	Islands,

	/**
	 * The 2D viewport's deformers, each in the color of its own [DeformerRole]: a warp's lattice as grid lines and
	 * control-point dots with no fills, a bone as a filled kite with a dot on its head and its tail.
	 */
	Deformers,

	/** Bones' envelopes, each a filled area inside an outline. */
	BoneEnvelopes,
}

/**
 * Whether a mesh in an overlay of this kind draws as the wireframe, the part of the overlay a frame's
 * wireframe opacity fades and its culling leaves out under the art in front: every mesh of an object
 * wireframe, and an Edit overlay's plain meshes outside the edit.  The Edit cage never does; the UV
 * islands fade on a path of their own and never cull.
 *
 * @param MeshStyle style The mesh's style, read for an Edit overlay alone.
 * @return Boolean True when the mesh draws as the wireframe.
 */
internal fun MeshOverlayKind.drawsAsWireframe(style: MeshStyle): Boolean =
	this == MeshOverlayKind.ObjectWireframe || (this == MeshOverlayKind.Edit && style == MeshStyle.Wireframe)

/** Which face color an island fills with: the idle fill, or the selected fill (a selected or active island). */
enum class IslandFillRole {
	Idle,
	Selected,
}

/**
 * Which color an island outlines in: the idle, selected, or active edge color, the warning color of a tile
 * in a placement collision, or the pinned color of a pinned tile.
 */
enum class IslandEdgeRole {
	Idle,
	Selected,
	Active,
	Warning,
	Pinned,
}

/**
 * One island's colors, as roles the renderer resolves against the palette, so a palette change re-colors
 * every island without a new overlay.
 *
 * @property IslandFillRole fill The fill role.
 * @property IslandEdgeRole edge The outline role.
 */
data class IslandStyle(
	val fill: IslandFillRole,
	val edge: IslandEdgeRole,
)

/**
 * How one overlay mesh draws beyond what its flags say: the one per-mesh choice each overlay kind reads, so no mesh
 * carries a field another kind ignores.
 */
sealed interface MeshStyle {
	/** Drawn by its flags alone: an Edit overlay's cage, an object wireframe's mesh, an island with no colors of its own. */
	data object Plain : MeshStyle

	/**
	 * An Edit overlay's mesh outside the edit, drawn as a plain wireframe: its edges in the idle color, no fills and no
	 * dots, ahead of the cage's edges so the cage stays on top, and only in a frame whose wireframe flag is on.
	 */
	data object Wireframe : MeshStyle

	/** An Edit overlay's cage of a warp's lattice shaped in Pose mode and not yet keyed: its idle edges draw in the palette's lattice pending color. */
	data object PendingCage : MeshStyle

	/**
	 * An island in an [MeshOverlayKind.Islands] overlay, in its colors.
	 *
	 * @property IslandStyle colors The island's fill and outline roles.
	 */
	data class Island(val colors: IslandStyle) : MeshStyle

	/**
	 * A warp's lattice in a [MeshOverlayKind.Deformers] overlay: its grid lines and dots in its role's color, or in the
	 * palette's lattice pending color when it is shaped in Pose mode and not yet keyed.
	 *
	 * @property DeformerRole role    The lattice's role.
	 * @property Boolean      pending Whether it is an unkeyed Pose-mode lattice.
	 */
	data class Lattice(val role: DeformerRole, val pending: Boolean) : MeshStyle

	/**
	 * A bone in a [MeshOverlayKind.Deformers] overlay: its kite's fill, lines, and dots in its role's color, or in the
	 * palette's bone pending color when it is posed in Pose mode and not yet keyed.
	 *
	 * @property DeformerRole role    The bone's role.
	 * @property Boolean      pending Whether it holds an unkeyed Pose-mode pose.
	 */
	data class Bone(val role: DeformerRole, val pending: Boolean) : MeshStyle

	/**
	 * A bone's envelope in a [MeshOverlayKind.BoneEnvelopes] overlay, in the palette's envelope color.
	 *
	 * @property BoneEnvelopeRole role Which frames draw it.
	 */
	data class Envelope(val role: BoneEnvelopeRole) : MeshStyle
}

/**
 * The Edit-mode select mode the overlay mirrors, which decides the dot kind and the fill rule: vertex
 * dots in Vertex mode, face-centroid dots and every face filled in Face mode, neither in Edge mode.
 */
enum class MeshOverlaySelectMode {
	Vertex,
	Edge,
	Face,
}

/**
 * The overlay's sizes in DISPLAY pixels; the renderer multiplies by the render scale at draw time, the
 * way the grid line width already does, so a supersampled frame keeps the same on-screen size.
 *
 * @property Float vertexDotRadiusPx The vertex dot radius.
 * @property Float edgeWidthPx       The edge line width.
 * @property Float faceDotRadiusPx   The face-centroid dot radius.
 */
data class MeshOverlaySizes(
	val vertexDotRadiusPx: Float,
	val edgeWidthPx: Float,
	val faceDotRadiusPx: Float,
)

/**
 * One mesh's share of an overlay: its unique edges and the flags of its vertices, edges, and faces, all
 * in the mesh's OWN indices.  The renderer derives nothing from the selection; the producer ships these
 * as data, derived with the edit module's rules, so the two cannot drift.
 *
 * The value pairs with the model it was built against through [vertexCount] (and the face flag count,
 * in an Edit overlay): a mesh whose resident disagrees is skipped for that frame and self-heals on the next
 * publish, rather than drawn against ordinals a newer highlight set named.  A UV scene's overlay pairs
 * each mesh with its own positions and indices instead ([DirectMeshOverlay]), under the same rule.  A producer
 * that keeps a flag array's INSTANCE across publishes avoids a re-upload, since the renderer compares
 * the arrays by identity.
 *
 * A glue mesh draws at its pre-weld positions, the cage Edit mode edits and every pick and transform
 * reads: the weld happens in the art's glue draw, and the overlay reads the store its own capture wrote.
 * So a seam vertex's dot sits up to its weld displacement from the art's seam, most of all on a vertex the
 * weld pulls fully onto its partner.
 *
 * @property ElementOwner owner               The mesh's owner: a drawable, whose resident a 2D overlay pairs with, or - in a
 *   direct overlay alone - a deformer: a warp's lattice or a bone.
 * @property Int          vertexCount         The vertex count the data was built against.
 * @property IntArray     edgeEndpoints       Two local vertex indices per unique edge, low index first, in the
 *   edit module's first-encounter order.
 * @property ByteArray    vertexFlags         One flag per vertex, or empty when nothing is flagged (the object
 *   wireframe, the islands).
 * @property ByteArray    edgeFlags           One flag per edge, parallel to [edgeEndpoints], or empty.
 * @property ByteArray    faceFlags           One flag per triangle of the mesh, in triangle order, or empty.
 * @property Int?         activeVertex        The active vertex, or null; also flagged active in [vertexFlags].
 * @property Int?         activeEdge          The active edge's ordinal in [edgeEndpoints], or null.
 * @property Int?         activeFace          The active triangle's ordinal, or null.
 * @property MeshStyle    style               How the mesh draws beyond its flags, as its overlay's kind reads it.
 * @property IntArray?    faceDotCorners      Three vertex indices per triangle whose centroid is where that triangle's face
 *   dot draws, parallel to the mesh's triangle list, in a direct overlay; null draws each dot at its own triangle's
 *   centroid.  A lattice's Edit cage points both triangles of a cell at the cell's appended center vertex, so the
 *   cell, a quad, shows one dot where its center is.
 * @property Int          vertexDotCount      How many of the vertices, from the first, are the mesh's own and draw a vertex dot;
 *   the vertices after them are face-dot anchors only.  Every vertex by default.
 * @property Int          trianglesPerFaceDot How many triangles in a row, from the first, share one face dot, drawn once at the
 *   first one's [faceDotCorners] entry and with its flag: a lattice cell's two, so a dot drawn at less than full alpha
 *   blends once.  One by default, a dot per triangle; above one only with [faceDotCorners], and the triangle count a
 *   multiple of it.
 * @property FloatArray?  vertexWeights       The weight each vertex has in the vertex group shown, 0 to 1, or
 *   [OVERLAY_WEIGHT_UNHELD] where no group of the mesh holds the vertex; null when no weights are shown.  An Edit
 *   overlay's cage mesh draws them as a color ramp under its cage, in a frame that asks
 *   ([org.umamo.render.FrameOverlays.weights]).  Compared by identity, as the flag arrays are.
 */
class MeshOverlayMesh(
	val owner: ElementOwner,
	val vertexCount: Int,
	val edgeEndpoints: IntArray,
	val vertexFlags: ByteArray,
	val edgeFlags: ByteArray,
	val faceFlags: ByteArray,
	val activeVertex: Int?,
	val activeEdge: Int?,
	val activeFace: Int?,
	val style: MeshStyle = MeshStyle.Plain,
	val faceDotCorners: IntArray? = null,
	val vertexDotCount: Int = vertexCount,
	val trianglesPerFaceDot: Int = 1,
	val vertexWeights: FloatArray? = null,
) {
	/** How many unique edges the mesh carries. */
	val edgeCount: Int get() = edgeEndpoints.size / 2

	/** Whether any vertex or triangle is marked with a warning, decided once per value. */
	internal val carriesWarnings: Boolean = vertexFlags.any(::overlayFlagIsWarning) || faceFlags.any(::overlayFlagIsWarning)

	init {
		require(edgeEndpoints.size % 2 == 0) { "edge endpoints come in pairs, got ${edgeEndpoints.size} for $owner" }

		for (endpoint in edgeEndpoints) {
			require(endpoint in 0 until vertexCount) { "edge endpoint $endpoint is outside the $vertexCount vertices of $owner" }
		}

		require(vertexFlags.isEmpty() || vertexFlags.size == vertexCount) { "vertex flags must be empty or one per vertex for $owner" }
		require(edgeFlags.isEmpty() || edgeFlags.size == edgeCount) { "edge flags must be empty or one per edge for $owner" }
		require(activeVertex == null || activeVertex in 0 until vertexCount) { "active vertex $activeVertex is outside $owner" }
		require(activeEdge == null || activeEdge in 0 until edgeCount) { "active edge $activeEdge is outside $owner" }
		require(activeFace == null || activeFace in faceFlags.indices) { "active face $activeFace is outside the flagged faces of $owner" }
		require(vertexDotCount in 0..vertexCount) { "$vertexDotCount vertex dots are more than the $vertexCount vertices of $owner" }
		require(faceDotCorners == null || faceDotCorners.all { corner -> corner in 0 until vertexCount }) { "a face dot corner is outside the vertices of $owner" }
		require(trianglesPerFaceDot == 1 || (trianglesPerFaceDot > 1 && faceDotCorners != null)) { "$trianglesPerFaceDot triangles per face dot needs face-dot corners for $owner" }
		require(vertexWeights == null || vertexWeights.size == vertexCount) { "vertex weights must be one per vertex for $owner" }
	}

	/**
	 * This mesh showing [weights], every other array the same instance, so the renderer uploads the weights alone.
	 *
	 * @param FloatArray weights The weight per vertex ([vertexWeights]).
	 * @return MeshOverlayMesh The mesh with the weights.
	 */
	fun withVertexWeights(weights: FloatArray): MeshOverlayMesh =
		MeshOverlayMesh(owner, vertexCount, edgeEndpoints, vertexFlags, edgeFlags, faceFlags, activeVertex, activeEdge, activeFace, style, faceDotCorners, vertexDotCount, trianglesPerFaceDot, weights)

	/**
	 * This mesh with [vertices] and [faces] marked with a warning, over the flags it has.
	 *
	 * @param IntArray vertices  The vertices to mark.
	 * @param IntArray faces     The triangles to mark, by ordinal.
	 * @param Int      faceCount The mesh's triangle count, which empty face flags do not say.
	 * @return MeshOverlayMesh The mesh with the marks; its edges and weights stay the same instances.
	 */
	fun withWarnings(vertices: IntArray, faces: IntArray, faceCount: Int): MeshOverlayMesh =
		MeshOverlayMesh(
			owner,
			vertexCount,
			edgeEndpoints,
			flagsWithWarnings(vertexFlags, vertices, vertexCount),
			edgeFlags,
			flagsWithWarnings(faceFlags, faces, faceCount),
			activeVertex,
			activeEdge,
			activeFace,
			style,
			faceDotCorners,
			vertexDotCount,
			trianglesPerFaceDot,
			vertexWeights,
		)
}

/**
 * [flags] with [OVERLAY_FLAG_WARNING] added at [marked].
 *
 * @param ByteArray flags  A domain's flags, or empty for all idle.
 * @param IntArray  marked The primitives to mark.
 * @param Int       count  The domain's primitive count.
 * @return ByteArray A fresh array with the marks, or [flags] itself when nothing is marked.
 */
private fun flagsWithWarnings(flags: ByteArray, marked: IntArray, count: Int): ByteArray {
	if (marked.isEmpty()) {
		return flags
	}

	val withMarks = if (flags.isEmpty()) ByteArray(count) else flags.copyOf()

	for (index in marked) {
		withMarks[index] = (withMarks[index].toInt() or OVERLAY_FLAG_WARNING.toInt()).toByte()
	}

	return withMarks
}

/**
 * The drawable an overlay mesh pairs with when the 2D overlay reads its positions from a resident drawable, or null
 * for a deformer's lattice or bone, which has no resident and so only a direct overlay (its own positions) can carry.
 */
internal val MeshOverlayMesh.pairedDrawableId: DrawableId? get() = owner.drawableId

/**
 * The mesh overlay the renderer draws over the art: the Edit-mode wireframe, dots, and face fills (with
 * the plain wireframe of the meshes outside the edit, when the producer lists them), the object wireframe,
 * a UV area's Object-mode islands, or the 2D viewport's deformers or bones' envelopes (layers the renderer
 * builds itself, from a [DeformerOverlay]).  Immutable; the producer builds a new value when the selection, the
 * mode, the shown meshes, or the session's meshes change, never when a preview push moves positions.
 *
 * The mesh ORDER defines the overlay's position-store layout, the way the glue layout's walk order does.
 *
 * @property MeshOverlayKind       kind       What the overlay draws.
 * @property MeshOverlaySelectMode selectMode The select mode mirrored (read for [MeshOverlayKind.Edit]).
 * @property List<MeshOverlayMesh> meshes     The meshes shown, in layout order.
 * @property MeshOverlaySizes      sizes      The dot and line sizes in display pixels.
 */
class MeshOverlay(
	val kind: MeshOverlayKind,
	val selectMode: MeshOverlaySelectMode,
	val meshes: List<MeshOverlayMesh>,
	val sizes: MeshOverlaySizes,
) {
	/** Whether any of the meshes draws as the wireframe ([drawsAsWireframe]), decided once per overlay. */
	internal val carriesWireframe: Boolean = meshes.any { mesh -> kind.drawsAsWireframe(mesh.style) }
}