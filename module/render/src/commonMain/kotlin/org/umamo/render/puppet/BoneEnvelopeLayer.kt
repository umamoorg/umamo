package org.umamo.render.puppet

import org.umamo.render.FrameOverlays
import org.umamo.render.eval.DeformerWorld
import org.umamo.render.eval.RotationWorld
import org.umamo.runtime.eval.boneTailLocal
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.envelopeOrDefault
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/*
 * The envelopes of the bones the 2D viewport is asked to show, drawn under the bones themselves: the area a bind by
 * envelope gives full weight, filled, and the line where the falloff takes the weight to none.  Each follows its bone
 * through the pose being drawn.  They are only looked at: no click lands on one.
 */

/** How many straight lines each rounded end of an envelope is drawn with. */
private const val END_LINE_COUNT = 32

/** The points of one outline: both rounded ends, with the straight sides running between them. */
private const val OUTLINE_POINT_COUNT = 2 * (END_LINE_COUNT + 1)

/** The points of an envelope: the outline of the full weight, then the outline of the falloff. */
internal const val ENVELOPE_POINT_COUNT: Int = 2 * OUTLINE_POINT_COUNT

/** A half turn as cosine and sine pairs, one per point of a rounded end. */
private val HALF_TURN = FloatArray((END_LINE_COUNT + 1) * 2) { index -> (PI * (index / 2) / END_LINE_COUNT).let { angle -> if (index % 2 == 0) cos(angle) else sin(angle) }.toFloat() }

/** The falloff's outline as edges, closed. */
private val ENVELOPE_EDGES = IntArray(OUTLINE_POINT_COUNT * 2) { index -> OUTLINE_POINT_COUNT + (index / 2 + index % 2) % OUTLINE_POINT_COUNT }

/** The full weight's outline as triangles: a fan over each rounded end, and the two halves of what lies between. */
private val ENVELOPE_TRIANGLES: IntArray =
	buildList {
		val headStart = END_LINE_COUNT + 1

		for (endStart in listOf(0, headStart)) {
			for (lineIndex in 1 until END_LINE_COUNT) {
				addAll(listOf(endStart, endStart + lineIndex, endStart + lineIndex + 1))
			}
		}

		addAll(listOf(0, END_LINE_COUNT, headStart))
		addAll(listOf(0, headStart, OUTLINE_POINT_COUNT - 1))
	}.toIntArray()

/** Which frames draw an envelope, and at what alpha. */
enum class BoneEnvelopeRole {
	/** One of a bone drawn over the art: in a frame that shows envelopes, faded as its deformers are. */
	Shown,

	/** One of a bone being edited: in a frame that shows envelopes, at the palette's alpha, as the Edit cage draws. */
	Edited,

	/** One whose sizes are being changed: in every frame that draws the mesh overlay, at the palette's alpha. */
	Dragged,
}

/**
 * One bone's envelope to draw.  Compared by value, its [ends] by their contents.
 *
 * @property BoneEnvelopeRole role     Which frames draw it.
 * @property BoneEnvelope?    envelope The sizes to draw it at while an edit previews them, or null for the model's.
 * @property FloatArray?      ends     The bone's head, then tail, in world space, interleaved x, z, while an edit moves them
 *   and the model does not hold them yet; null for where the pose draws the bone.
 */
data class BoneEnvelopeView(
	val role: BoneEnvelopeRole,
	val envelope: BoneEnvelope? = null,
	val ends: FloatArray? = null,
) {
	// data class with an array field: generated equals/hashCode use referential array equality,
	// which is wrong for value semantics (same rationale as Keyform).
	override fun equals(other: Any?): Boolean {
		if (this === other) {
			return true
		}

		if (other !is BoneEnvelopeView) {
			return false
		}

		return role == other.role && envelope == other.envelope && ends.contentEquals(other.ends)
	}

	override fun hashCode(): Int = 31 * (31 * role.hashCode() + envelope.hashCode()) + ends.contentHashCode()
}

/**
 * The envelopes a frame drawing with [overlays] draws.
 *
 * @param FrameOverlays overlays The frame's overlay options.
 * @return Set<BoneEnvelopeRole> The drawn roles.
 */
internal fun envelopeRolesDrawnIn(overlays: FrameOverlays): Set<BoneEnvelopeRole> =
	when {
		!overlays.meshOverlay -> emptySet()
		!overlays.boneEnvelopes -> setOf(BoneEnvelopeRole.Dragged)
		overlays.deformerOpacity <= 0f -> setOf(BoneEnvelopeRole.Edited, BoneEnvelopeRole.Dragged)
		else -> BoneEnvelopeRole.entries.toSet()
	}

/**
 * The layer of envelopes the renderer draws: a direct overlay of kind [MeshOverlayKind.BoneEnvelopes] holding each bone
 * [overlay] names that [worlds] draws.  An envelope with no size at all, as a bone of no length has by default, is left
 * out.  Null when nothing is drawn.
 *
 * [previous] is handed back whole when nothing in it changed, and each mesh and position array in it is reused while it
 * holds, so a frame over an unchanged pose uploads nothing.
 *
 * @param DeformerOverlay                overlay  The deformers to draw, which name the envelopes.
 * @param PuppetModel                    model    The model the pose was read from.
 * @param Map<DeformerId, DeformerWorld> worlds   The pose's baked deformer worlds.
 * @param DirectMeshOverlay?             previous The layer the previous call produced, or null.
 * @return DirectMeshOverlay? The layer, or null when no envelope is drawn.
 */
internal fun boneEnvelopeLayerOf(
	overlay: DeformerOverlay,
	model: PuppetModel,
	worlds: Map<DeformerId, DeformerWorld>,
	previous: DirectMeshOverlay?,
): DirectMeshOverlay? {
	val previousByOwner = previous?.overlay?.meshes?.associateBy { mesh -> mesh.owner } ?: emptyMap()
	val meshes = ArrayList<MeshOverlayMesh>(overlay.envelopes.size)
	val positionsByOwner = HashMap<ElementOwner, FloatArray>()
	val trianglesByOwner = HashMap<ElementOwner, IntArray>()

	for ((boneId, view) in overlay.envelopes) {
		val bone = model.deformerById[boneId] as? Deformer.Rotation ?: continue
		val world = worlds[boneId] as? RotationWorld ?: continue
		val points = envelopePointsOf(view, bone, world) ?: continue
		val owner = ElementOwner.Bone(boneId)
		val style = MeshStyle.Envelope(view.role)
		meshes.add(
			previousByOwner[owner]?.takeIf { held -> held.style == style }
				?: MeshOverlayMesh(owner, ENVELOPE_POINT_COUNT, ENVELOPE_EDGES, ByteArray(0), ByteArray(0), ByteArray(0), null, null, null, style, vertexDotCount = 0),
		)
		positionsByOwner[owner] = previous?.positionsByOwner?.get(owner)?.takeIf { held -> held.contentEquals(points) } ?: points
		trianglesByOwner[owner] = ENVELOPE_TRIANGLES
	}

	if (meshes.isEmpty()) {
		return null
	}

	if (previous != null && previous.overlay.sizes == overlay.sizes && sameLayer(previous, meshes, positionsByOwner)) {
		return previous
	}

	return DirectMeshOverlay(MeshOverlay(MeshOverlayKind.BoneEnvelopes, MeshOverlaySelectMode.Vertex, meshes, overlay.sizes), positionsByOwner, trianglesByOwner)
}

/**
 * The outlines of one bone's envelope in world space.  The sizes are in the bone's own space, so they are drawn at the
 * scale the pose draws the bone at.
 *
 * @param BoneEnvelopeView  view  What to draw of the bone.
 * @param Deformer.Rotation bone  The bone.
 * @param RotationWorld     world Its baked world.
 * @return FloatArray? The full weight's outline, then the falloff's, interleaved x, z, or null for an envelope of no size.
 */
private fun envelopePointsOf(view: BoneEnvelopeView, bone: Deformer.Rotation, world: RotationWorld): FloatArray? {
	val envelope = view.envelope ?: bone.envelopeOrDefault
	val axis = boneTailLocal(1f)
	val tail = boneTailLocal(bone.length)
	// The head, the tail, and one unit along the bone, which gives its drawn scale.  The cascade's y grows downward, so
	// world z is its negative.
	val points = FloatArray(6)
	world.xform.apply(0f, 0f, points, 0)
	world.xform.apply(tail[0], tail[1], points, 2)
	world.xform.apply(axis[0], axis[1], points, 4)
	val drawnScale = hypot(points[4] - points[0], points[5] - points[1])
	val ends = view.ends ?: floatArrayOf(points[0], -points[1], points[2], -points[3])
	val headRadius = envelope.headRadius * drawnScale
	val tailRadius = envelope.tailRadius * drawnScale
	val falloff = envelope.falloff * drawnScale

	if (headRadius <= 0f && tailRadius <= 0f && falloff <= 0f) {
		return null
	}

	val outlines = FloatArray(ENVELOPE_POINT_COUNT * 2)
	writeOutline(outlines, 0, ends, headRadius, tailRadius)
	writeOutline(outlines, OUTLINE_POINT_COUNT, ends, headRadius + falloff, tailRadius + falloff)

	return outlines
}

/**
 * Writes the outline of everything within a radius of a bone, the radius running evenly from the head's to the tail's
 * and staying each end's past it, which is how a bind measures it: a half circle around the tail, then one around the
 * head, with the straight sides between them.
 *
 * @param FloatArray out        Where to write, interleaved x, z.
 * @param Int        firstPoint The first point to write.
 * @param FloatArray ends       The head, then the tail, interleaved x, z.
 * @param Float      headRadius The radius at the head, in world units.
 * @param Float      tailRadius The radius at the tail, in world units.
 */
private fun writeOutline(out: FloatArray, firstPoint: Int, ends: FloatArray, headRadius: Float, tailRadius: Float) {
	val length = hypot(ends[2] - ends[0], ends[3] - ends[1])
	// A bone of no length has no direction and measures from its head alone, so any direction draws its circle.
	val alongX = if (length > 0f) (ends[2] - ends[0]) / length else 0f
	val alongZ = if (length > 0f) (ends[3] - ends[1]) / length else 1f
	val endRadius = if (length > 0f) tailRadius else headRadius
	var tailOffset = firstPoint * 2
	var headOffset = tailOffset + HALF_TURN.size

	for (component in HALF_TURN.indices step 2) {
		// From one side of the bone, around past its end, to the other side.
		val acrossShare = HALF_TURN[component]
		val alongShare = HALF_TURN[component + 1]
		val towardX = alongX * alongShare - alongZ * acrossShare
		val towardZ = alongZ * alongShare + alongX * acrossShare
		out[tailOffset++] = ends[2] + towardX * endRadius
		out[tailOffset++] = ends[3] + towardZ * endRadius
		out[headOffset++] = ends[0] - towardX * headRadius
		out[headOffset++] = ends[1] - towardZ * headRadius
	}
}