package org.umamo.render.puppet

import org.umamo.render.glsl.MAX_GLUES
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.PuppetModel

/**
 * One store mesh's per-vertex weld attributes, parallel arrays indexed by the mesh's own vertex index.
 *
 * A vertex that is not glued points at ITSELF with weight 0 - a weld that is arithmetically a no-op
 * (`own + (own - own) * 0`), which is why the shader needs no "is this vertex glued" branch beyond the
 * cheap [glueIndex] test.  A skinned mesh no glue names carries nothing else.
 *
 * Three arrays rather than one packed byte blob deliberately.  The packed form is a GL vertex-attribute
 * layout (12 bytes/vertex, native byte order), and encoding it here would put a backend's memory layout
 * into shared code AND force this module to invent an endianness convention that the GL side would then
 * have to honor silently.  What each vertex welds to is shared; how the bytes sit is the backend's.
 *
 * @property IntArray   partnerIndex Per vertex: the partner's GLOBAL index in the shared position store,
 *   or the vertex's own global index when it is not glued.
 * @property IntArray   glueIndex    Per vertex: which glue supplies the per-pose intensity, or -1 when
 *   not glued.
 * @property FloatArray weldWeight   Per vertex: how far to move toward the partner (0 when not glued).
 */
public class GlueVertexAttributes(
	val partnerIndex: IntArray,
	val glueIndex: IntArray,
	val weldWeight: FloatArray,
)

/** What writes a mesh's region of the position store each pose. */
internal enum class StoreFill {
	/** The mesh's own deform, captured into the store by pass 1. */
	Deform,

	/** The mesh's skin: its positions under its parent and its influences, summed by weight. */
	Skin,
}

/**
 * The addressing plan for a model's position store: which meshes draw from it, where each sits in it, how
 * each one's region is written, and what every vertex welds to.
 *
 * A mesh draws from the store when a glue names it or it is skinned.  Either way its draw reads its own
 * positions from its region and welds toward its partners', so a skinned mesh welds like any other.
 *
 * @property List glues             The glue list the plan was made from, which [positionStoreLayoutFits]
 *   compares a later model against.
 * @property Set  glueMeshIds       Every mesh in any glue pair, INCLUDING zero-triangle anchors, which
 *   draw nothing but whose deformed positions are weld partners.
 * @property Map  fillById          Each store mesh's fill.  Its keys are the store's meshes.
 * @property Map  baseOffsetById    Each store mesh's first vertex index in the shared store.
 * @property Int  globalVertexCount The total vertex count, which the store must hold.
 * @property Map  attributesById    Each store mesh's per-vertex weld attributes.
 */
internal class PositionStoreLayout(
	val glues: List<Glue>,
	val glueMeshIds: Set<DrawableId>,
	val fillById: Map<DrawableId, StoreFill>,
	val baseOffsetById: Map<DrawableId, Int>,
	val globalVertexCount: Int,
	val attributesById: Map<DrawableId, GlueVertexAttributes>,
) {
	companion object {
		/** The plan for a model with no glue and no skin: nothing draws from the store and it is empty. */
		val EMPTY: PositionStoreLayout = PositionStoreLayout(emptyList(), emptySet(), emptyMap(), emptyMap(), 0, emptyMap())
	}
}

/**
 * Plans [model]'s position store: the meshes that draw from it, their base offsets, how each region is
 * written, and every vertex's weld attributes.
 *
 * Backend-neutral - it decides WHAT sits where and what welds to what, in terms of vertex indices, and
 * nothing about how a GPU stores it.
 *
 * The offsets are assigned by walking [PuppetModel.drawables] in order twice, giving each store mesh the
 * next region: the meshes pass 1 captures first, then the skinned ones.  That order DEFINES the addressing.
 * The writes (a capture or a fill into a mesh's own region) and the read (a draw fetching its own vertices
 * and a partner's by global index) depend on producer and consumer agreeing on it exactly.  The captured
 * meshes sit together so their captures run on in one pass with no region to step over.
 *
 * @param PuppetModel model The rig.
 * @return PositionStoreLayout The addressing plan; empty throughout when the model has no glue and no skin.
 * @note A glue pair whose vertex index is outside its mesh throws here, whereas the CPU weld
 *   (`applyGluesResolved`) silently skips it.  The divergence is left visible rather than quietly papered
 *   over - a malformed pair should be dealt with deliberately, not by two different behaviors in two
 *   backends.
 */
internal fun planPositionStoreLayout(model: PuppetModel): PositionStoreLayout {
	val glueMeshIds = HashSet<DrawableId>()

	for (glue in model.glues) {
		glueMeshIds.add(glue.meshA)
		glueMeshIds.add(glue.meshB)
	}

	val fillById = HashMap<DrawableId, StoreFill>(glueMeshIds.size)
	val vertexCountById = HashMap<DrawableId, Int>(glueMeshIds.size)
	val baseOffsetById = HashMap<DrawableId, Int>(glueMeshIds.size)
	var globalVertexCount = 0

	// model.drawables order within each fill defines the offsets - see the docblock.
	for (fill in StoreFill.entries) {
		for (drawable in model.drawables) {
			if (storeFillOf(drawable, glueMeshIds) != fill) {
				continue
			}

			val vertexCount = storeVertexCountOf(drawable)
			fillById[drawable.id] = fill
			vertexCountById[drawable.id] = vertexCount
			baseOffsetById[drawable.id] = globalVertexCount
			globalVertexCount += vertexCount
		}
	}

	// Every vertex starts as an un-glued no-op weld: partner = self, no glue, zero weight.  A glue naming a
	// drawable the model does not carry leaves that drawable with no entry.
	val attributesById = HashMap<DrawableId, GlueVertexAttributes>(fillById.size)

	for ((id, base) in baseOffsetById) {
		val vertexCount = vertexCountById.getValue(id)
		attributesById[id] =
			GlueVertexAttributes(
				partnerIndex = IntArray(vertexCount) { vertexIndex -> base + vertexIndex },
				glueIndex = IntArray(vertexCount) { -1 },
				weldWeight = FloatArray(vertexCount),
			)
	}

	// Then each pair points both members at each other, by global index.
	for ((glueIndex, glue) in model.glues.withIndex()) {
		// glue #65+ has no slot in the shader's fixed glueIntensity[MAX_GLUES] uniform array, and a
		// vertex tagged with it would index that array out of bounds.  Leave those vertices at their -1
		// (unwelded) default rather than tag them - this is what makes resolvePose's "renders unwelded"
		// promise actually true.
		if (glueIndex >= MAX_GLUES) {
			continue
		}

		val baseA = baseOffsetById[glue.meshA] ?: continue
		val baseB = baseOffsetById[glue.meshB] ?: continue
		val attributesA = attributesById[glue.meshA] ?: continue
		val attributesB = attributesById[glue.meshB] ?: continue

		for (pair in glue.pairs) {
			writeGlueVertex(attributesA, pair.indexA, baseB + pair.indexB, glueIndex, pair.weightA)
			writeGlueVertex(attributesB, pair.indexB, baseA + pair.indexA, glueIndex, pair.weightB)
		}
	}

	return PositionStoreLayout(model.glues, glueMeshIds, fillById, baseOffsetById, globalVertexCount, attributesById)
}

/**
 * Whether [layout] is still the plan for [next], so an edit moved no weld and no region and nothing need be
 * re-planned.
 *
 * A pair list compares by instance, since a GluePair is immutable and every edit that moves a pair builds
 * a new list.  A skin is read only for whether the drawable has one: what it weights moves nothing in the
 * plan.
 *
 * @param PositionStoreLayout layout The plan in use.
 * @param PuppetModel         next   The edited model.
 * @return Boolean True when [layout] is what [planPositionStoreLayout] would make of [next].
 */
internal fun positionStoreLayoutFits(layout: PositionStoreLayout, next: PuppetModel): Boolean {
	if (next.glues !== layout.glues) {
		if (next.glues.size != layout.glues.size) {
			return false
		}

		for ((glueIndex, glue) in next.glues.withIndex()) {
			val planned = layout.glues[glueIndex]

			if (glue !== planned && (glue.meshA != planned.meshA || glue.meshB != planned.meshB || glue.pairs !== planned.pairs)) {
				return false
			}
		}
	}

	var regionStart = 0
	var placedCount = 0

	// The glue pairs name the same meshes, so the plan's glue set is the edited model's.
	for (fill in StoreFill.entries) {
		for (drawable in next.drawables) {
			val drawableFill = storeFillOf(drawable, layout.glueMeshIds)

			if (drawableFill != layout.fillById[drawable.id]) {
				return false
			}

			if (drawableFill != fill) {
				continue
			}

			val plannedStart = layout.baseOffsetById[drawable.id] ?: return false
			val vertexCount = storeVertexCountOf(drawable)

			if (plannedStart != regionStart || layout.attributesById[drawable.id]?.partnerIndex?.size != vertexCount) {
				return false
			}

			regionStart += vertexCount
			placedCount++
		}
	}

	return placedCount == layout.baseOffsetById.size
}

/**
 * Whether one drawable's entry differs between two plans: it joined or left the store, or its region, its
 * fill, or any of its weld attributes moved.  An entry that differs needs its mesh re-uploaded, since a
 * mesh's weld attributes, region, and fill are fixed when it is uploaded.
 *
 * @param PositionStoreLayout previous The plan the drawable was uploaded with.
 * @param PositionStoreLayout next     The new plan.
 * @param DrawableId          id       The drawable.
 * @return Boolean True when the entries differ.
 */
internal fun storeEntryChanged(previous: PositionStoreLayout, next: PositionStoreLayout, id: DrawableId): Boolean {
	val before = previous.attributesById[id]
	val after = next.attributesById[id]

	if (before == null || after == null) {
		return (before == null) != (after == null)
	}

	return previous.baseOffsetById[id] != next.baseOffsetById[id] ||
		previous.fillById[id] != next.fillById[id] ||
		!before.partnerIndex.contentEquals(after.partnerIndex) ||
		!before.glueIndex.contentEquals(after.glueIndex) ||
		!before.weldWeight.contentEquals(after.weldWeight)
}

/**
 * What writes a drawable's region of the position store, or null when it draws without the store.
 *
 * A skinned drawable is in the store when it has triangles to draw or a glue names it, and a drawable with
 * no skin when a glue names it.  A skinned mesh with nothing to draw and no partner needs no positions.
 *
 * @param Drawable        drawable    The drawable.
 * @param Set<DrawableId> glueMeshIds Every mesh in any glue pair.
 * @return StoreFill? The fill, or null.
 */
private fun storeFillOf(drawable: Drawable, glueMeshIds: Set<DrawableId>): StoreFill? {
	val glued = drawable.id in glueMeshIds

	return when {
		drawable.skin != null && (glued || drawable.mesh?.indices?.isNotEmpty() == true) -> StoreFill.Skin
		glued -> StoreFill.Deform
		else -> null
	}
}

/**
 * The vertices a drawable's region of the position store holds: its mesh's, or none without a mesh.
 *
 * @param Drawable drawable The drawable.
 * @return Int The vertex count.
 */
private fun storeVertexCountOf(drawable: Drawable): Int = (drawable.mesh?.positions?.size ?: 0) / 2

/**
 * Points one vertex at its weld partner.
 *
 * @param GlueVertexAttributes attributes         The owning mesh's attributes.
 * @param Int                  vertexIndex        The vertex, in its own mesh's indexing.
 * @param Int                  partnerGlobalIndex The partner's index in the shared store.
 * @param Int                  glueIndex          Which glue supplies the per-pose intensity.
 * @param Float                weight             How far to move toward the partner.
 */
private fun writeGlueVertex(
	attributes: GlueVertexAttributes,
	vertexIndex: Int,
	partnerGlobalIndex: Int,
	glueIndex: Int,
	weight: Float,
) {
	attributes.partnerIndex[vertexIndex] = partnerGlobalIndex
	attributes.glueIndex[vertexIndex] = glueIndex
	attributes.weldWeight[vertexIndex] = weight
}