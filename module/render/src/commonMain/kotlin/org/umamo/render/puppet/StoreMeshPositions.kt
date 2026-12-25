package org.umamo.render.puppet

import org.umamo.render.eval.deformMeshWorldFromCorners
import org.umamo.render.glsl.WELD_REACH_LIMIT
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.hypot

/**
 * Where the position store's meshes sit at the residents' pose, worked out on the CPU: each mesh's own
 * positions, which are what the store holds, and the positions it is drawn at, welded toward its glue
 * partners' by the rule the store draw applies.
 *
 * The weld happens in the art's draw, so nothing on the GPU keeps the drawn positions.  The mesh overlay
 * reads both kinds: the drawn ones for a wireframe, and a skinned mesh's own for its cage.
 *
 * One instance serves one fill of one pose.  It keeps each mesh's own positions once they are worked out, so
 * a mesh that several others weld to is deformed once.
 *
 * @param PuppetModel                  model           The model the residents reflect, for each mesh's base and keyforms.
 * @param Map<DrawableId, GpuDrawable> residents       The resident drawables, stamped with the pose.
 * @param PositionStoreLayout          layout          The store's layout: each mesh's region and weld attributes.
 * @param FloatArray                   glueIntensities The pose's weld intensity by glue index.
 */
internal class StoreMeshPositions(
	private val model: PuppetModel,
	private val residents: Map<DrawableId, GpuDrawable>,
	private val layout: PositionStoreLayout,
	private val glueIntensities: FloatArray,
) {
	private val drawableById: Map<DrawableId, Drawable> by lazy(LazyThreadSafetyMode.NONE) { model.drawables.associateBy { drawable -> drawable.id } }

	// Each mesh's own positions as worked out so far; a null value is a mesh the pose gives none.
	private val ownById = HashMap<DrawableId, FloatArray?>()

	/**
	 * The world positions a store mesh is drawn at (interleaved x,y): its own, welded.
	 *
	 * @param GpuDrawable resident The resident, one that draws from the store.
	 * @return FloatArray? Its positions, never to be written: the very array [ownPositionsOf] gives when no
	 *   vertex of it welds at this pose.  Null when the pose gives the mesh no positions.
	 */
	fun drawnPositionsOf(resident: GpuDrawable): FloatArray? {
		val own = ownPositionsOf(resident.id) ?: return null

		return weldedStorePositions(resident.id, own, layout, glueIntensities, ::ownPositionsOf)
	}

	/**
	 * A store mesh's own world positions (interleaved x,y), before any weld.
	 *
	 * @param GpuDrawable resident The resident, one that draws from the store.
	 * @return FloatArray? Its positions, never to be written, or null when the pose gives the mesh none.
	 */
	fun ownPositionsOf(resident: GpuDrawable): FloatArray? = ownPositionsOf(resident.id)

	/**
	 * A store mesh's own world positions by id, worked out once.
	 *
	 * @param DrawableId id The mesh.
	 * @return FloatArray? Its positions, or null when the pose gives it none.
	 */
	private fun ownPositionsOf(id: DrawableId): FloatArray? {
		if (id in ownById) {
			return ownById[id]
		}

		val positions = deformedPositionsOf(id)
		ownById[id] = positions

		return positions
	}

	/**
	 * Works out a store mesh's own world positions: the ones its skin's fill kept, or its own deform run here
	 * from the pose its resident is stamped with.
	 *
	 * @param DrawableId id The mesh.
	 * @return FloatArray? Its positions, or null when it is not resident or the pose hides it.
	 */
	private fun deformedPositionsOf(id: DrawableId): FloatArray? {
		val resident = residents[id] ?: return null

		// A hidden resident keeps an earlier pose's stamps, which place nothing.
		if (!resident.visible) {
			return null
		}

		if (resident.storeFill == StoreFill.Skin) {
			return resident.skinnedPositions
		}

		val drawable = drawableById[id] ?: return null
		val mesh = drawable.mesh ?: return null
		val corners = resident.corners ?: return null

		return deformMeshWorldFromCorners(drawable.geometryGrid, mesh.localPositions, corners, resident.parentWorld, resident.blend)
	}
}

/**
 * Welds one store mesh's positions toward its glue partners', as its draw does: the CPU's copy of the weld in
 * the store draw's vertex shader (`puppetStoreVertexShader`).
 *
 * Each glued vertex moves toward its partner's unwelded position by its weld weight times its glue's intensity
 * at the pose.  A vertex whose glue has no intensity stays where it is, and so does one the weld would move
 * [WELD_REACH_LIMIT] or further, or to a position that is not a number.
 *
 * @param DrawableId          id              The mesh.
 * @param FloatArray          own             Its unwelded world positions (interleaved x,y), which are read and never written.
 * @param PositionStoreLayout layout          The store's layout: each mesh's region and weld attributes.
 * @param FloatArray          glueIntensities The pose's weld intensity by glue index.
 * @param Function            ownPositionsOf  A mesh's own unwelded world positions, or null when the pose gives it none.
 * @return FloatArray [own] itself when no vertex welds, else a welded copy.
 */
internal fun weldedStorePositions(
	id: DrawableId,
	own: FloatArray,
	layout: PositionStoreLayout,
	glueIntensities: FloatArray,
	ownPositionsOf: (DrawableId) -> FloatArray?,
): FloatArray {
	val attributes = layout.attributesById[id] ?: return own
	var welded: FloatArray? = null

	for (vertexIndex in attributes.glueIndex.indices) {
		val glueIndex = attributes.glueIndex[vertexIndex]
		val weldWeight = attributes.weldWeight[vertexIndex]

		if (glueIndex < 0 || weldWeight == 0f) {
			continue
		}

		val intensity = glueIntensities[glueIndex]

		if (intensity == 0f) {
			continue
		}

		// The vertex names its partner by store index; the glue says which mesh's region that index is in.
		val glue = layout.glues[glueIndex]
		val partnerId = if (glue.meshA == id) glue.meshB else glue.meshA
		val partnerBase = layout.baseOffsetById[partnerId] ?: continue
		val partner = ownPositionsOf(partnerId) ?: continue
		val partnerVertex = attributes.partnerIndex[vertexIndex] - partnerBase

		// A partner holding fewer vertices than the plan gave it has none for this one to move toward.
		if (partnerVertex * 2 + 1 !in partner.indices) {
			continue
		}

		val ownX = own[vertexIndex * 2]
		val ownY = own[vertexIndex * 2 + 1]
		val share = weldWeight * intensity
		val weldedX = ownX + (partner[partnerVertex * 2] - ownX) * share
		val weldedY = ownY + (partner[partnerVertex * 2 + 1] - ownY) * share

		if (weldedX.isNaN() || weldedY.isNaN() || hypot(weldedX - ownX, weldedY - ownY) >= WELD_REACH_LIMIT) {
			continue
		}

		val target = welded ?: own.copyOf().also { copy -> welded = copy }
		target[vertexIndex * 2] = weldedX
		target[vertexIndex * 2 + 1] = weldedY
	}

	return welded ?: own
}