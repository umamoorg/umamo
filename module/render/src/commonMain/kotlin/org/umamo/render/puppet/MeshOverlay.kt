package org.umamo.render.puppet

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.drawableId

/** Flag for an unselected primitive, drawn in the domain's idle color. */
const val OVERLAY_FLAG_IDLE: Byte = 0

/** Flag for a selected primitive, drawn in the domain's selected color. */
const val OVERLAY_FLAG_SELECTED: Byte = 1

/** Flag for the domain's active primitive, drawn last in its active color. */
const val OVERLAY_FLAG_ACTIVE: Byte = 2

/**
 * Bit ORed onto a role flag when the primitive faces away from the viewer (such as a folded lattice).
 * Back-facing primitives scale their color's alpha by the frame's back-facing alpha; the low two bits
 * remain the role.
 */
const val OVERLAY_FLAG_BACK: Byte = 4

/**
 * Bit ORed onto a vertex or triangle flag to mark it with the palette's warning color (a ring around a
 * vertex, a fill on a triangle) when [org.umamo.render.FrameOverlays.weightWarnings] is enabled.
 */
const val OVERLAY_FLAG_WARNING: Byte = 8

/**
 * Sentinel weight in [MeshOverlayMesh.vertexWeights] for a vertex with no weight in any group of its mesh.
 * Negative so the weight fill distinguishes it from a vertex that is merely zero in the shown group.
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

	/** The plain object wireframe, drawing every listed mesh's edges in the idle color with no fills or dots. */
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
 * Whether a mesh in this overlay draws as the wireframe layer (faded by wireframe opacity and culled under
 * art in front).  Edit cages never do, and UV islands fade separately without culling.
 *
 * @param MeshStyle style The mesh's style, inspected only for [MeshOverlayKind.Edit].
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
 * Per-mesh rendering style beyond element flags.  Each [MeshOverlayKind] reads only the variant it expects.
 */
sealed interface MeshStyle {
	/** Drawn by its flags alone: an Edit cage, an object wireframe mesh, or an unstyled island. */
	data object Plain : MeshStyle

	/**
	 * An Edit overlay mesh outside the active edit, drawn as a plain idle wireframe before the cage's edges
	 * when the frame's wireframe flag is enabled.
	 */
	data object Wireframe : MeshStyle

	/** An Edit cage for a warp lattice shaped in Pose mode and not yet keyed; idle edges use the pending color. */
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
 * Overlay primitive sizes in display pixels.  The renderer multiplies by the render scale at draw time
 * so supersampled frames keep a constant on-screen size.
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
 * One mesh's overlay data: unique edges and per-element flags, indexed in the mesh's own index space.
 * The renderer does not derive flags from selection state.
 *
 * Entries pair with their model through [vertexCount] (and face flag count for Edit overlays); mismatched
 * meshes are skipped for the frame and recover on the next publish.  Direct overlays ([DirectMeshOverlay])
 * carry their own positions and indices under the same rule.  Flag and weight arrays are compared by
 * identity, so reusing instances avoids re-uploads.
 *
 * Glue meshes draw at their pre-weld cage positions, so a seam vertex dot can sit up to its weld
 * displacement away from the rendered art seam.
 *
 * @property ElementOwner owner               The owning drawable (paired with a resident 2D drawable) or, in a
 *                                            direct overlay only, a deformer.
 * @property Int          vertexCount         The vertex count this data was built against.
 * @property IntArray     edgeEndpoints       Pairs of local vertex indices per unique edge, low index first.
 * @property ByteArray    vertexFlags         One flag per vertex, or empty when unflagged.
 * @property ByteArray    edgeFlags           One flag per edge parallel to [edgeEndpoints], or empty.
 * @property ByteArray    faceFlags           One flag per triangle in triangle order, or empty.
 * @property Int?         activeVertex        The active vertex (also flagged active in [vertexFlags]), or null.
 * @property Int?         activeEdge          The active edge ordinal in [edgeEndpoints], or null.
 * @property Int?         activeFace          The active triangle ordinal, or null.
 * @property MeshStyle    style               How the mesh draws beyond its flags.
 * @property IntArray?    faceDotCorners      Three vertex indices per triangle locating its face dot in a direct
 *                                            overlay, or null to use each triangle's own centroid.
 * @property Int          vertexDotCount      Leading vertex count that draws vertex dots; trailing vertices act
 *                                            only as face-dot anchors.
 * @property Int          trianglesPerFaceDot Consecutive triangles sharing one face dot, drawn at the first
 *                                            triangle's [faceDotCorners] entry and flag.  Values above 1 require [faceDotCorners].
 * @property FloatArray?  vertexWeights       Per-vertex weight in 0..1 for the shown vertex group,
 *                                            [OVERLAY_WEIGHT_UNHELD] if unheld by any group, or null when weights are hidden.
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
 * Immutable mesh overlay description drawn over the art.  A new value is built when selection, mode,
 * visible meshes, or topology changes, never on preview position updates.  The order of [meshes] defines
 * the overlay's position-store layout.
 *
 * @property MeshOverlayKind       kind       What the overlay draws.
 * @property MeshOverlaySelectMode selectMode The mirrored select mode (read for [MeshOverlayKind.Edit]).
 * @property List<MeshOverlayMesh> meshes     The shown meshes, in layout order.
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