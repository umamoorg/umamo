package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.render.puppet.DeformerRole
import org.umamo.render.puppet.DirectMeshOverlay
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlayMesh
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.bonePointsBetween
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.transform.captureBonePoses
import org.umamo.ui.viewport.gizmo.EditCageEntries
import org.umamo.ui.viewport.gizmo.NO_OVERLAY_FLAGS
import org.umamo.ui.viewport.gizmo.editCageFlagsOf
import org.umamo.ui.viewport.gizmo.overlaySelectModeOf
import org.umamo.ui.viewport.gizmo.reusedOverlay

/*
 * The 2D viewport's bone cage: each bone an Edit session edits, drawn as its kite from positions of its own - the
 * bone as the default pose draws it, or the head and tail a drag has moved, since editing a bone's rest moves the
 * cage and never the art.  Its head and its tail are the two dots a click takes, lit by the rules a mesh's vertices
 * are, and the kite between them lights and fills when both are selected, as an edge of a mesh does.
 */

/** A bone's two points as a cage of their own, for a bone with no length: there is no kite to draw between them. */
private const val POINTS_ALONE = 2

/**
 * Turns a bone session's state into the renderer's direct cage.  It hands back the previous cage while the mode, the
 * selection, the model, the sizes, and the drag's points are the ones it was built from, so a publish that changes
 * none of them uploads nothing; and a bone's entry holds as long as its selected set, its active point, and its
 * shape do, so a drag re-uploads positions and no flags.
 *
 * Not thread-safe: one sequential derive owns it.
 */
internal class BoneCageProducer {
	/**
	 * What a cage was built from, each compared by identity but the selection and the sizes, which compare by value.
	 *
	 * @property MeshSelection                selection     The selection shown.
	 * @property PuppetModel                  model         The model.
	 * @property MeshOverlaySizes             sizes         The overlay sizes.
	 * @property Map<DeformerId, FloatArray>? liveWorldById A drag's moved points, or null.
	 */
	private class Source(
		val selection: MeshSelection,
		val model: PuppetModel,
		val sizes: MeshOverlaySizes,
		val liveWorldById: Map<DeformerId, FloatArray>?,
	) {
		/**
		 * Whether a cage built from this source still holds for [other].
		 *
		 * @param Source other The other source.
		 * @return Boolean True when nothing a cage reads differs.
		 */
		fun sameAs(other: Source): Boolean = selection == other.selection && model === other.model && sizes == other.sizes && liveWorldById === other.liveWorldById
	}

	// Keyed on the shape's line list, one shared array for every kite and one for every bone with no length.
	private val cageEntries = EditCageEntries<IntArray>()
	private var lastSource: Source? = null
	private var lastOverlay: MeshOverlay? = null
	private var lastCage: DirectMeshOverlay? = null

	/**
	 * The cage for one state: in Edit mode, every bone of the session the default pose draws, in the session's
	 * order, each from the head and tail a drag holds for it, or else as the model rests it; null outside Edit mode,
	 * or when the session edits no bone.
	 *
	 * @param EditorMode                   mode          The editor mode.
	 * @param MeshSelection                selection     The selection to show.
	 * @param PuppetModel                  model         The model the selection is over.
	 * @param MeshOverlaySizes             sizes         The overlay sizes.
	 * @param Map<DeformerId, FloatArray>? liveWorldById A drag's moved head, then tail, per bone, or null for none.
	 * @return DirectMeshOverlay? The cage, or null for none.
	 */
	fun produce(
		mode: EditorMode,
		selection: MeshSelection,
		model: PuppetModel,
		sizes: MeshOverlaySizes,
		liveWorldById: Map<DeformerId, FloatArray>?,
	): DirectMeshOverlay? {
		val boneIds = if (mode == EditorMode.Edit) selection.boneIds else emptyList()

		cageEntries.retainOnly(boneIds.mapTo(HashSet(boneIds.size)) { boneId -> ElementOwner.Bone(boneId) })

		if (boneIds.isEmpty()) {
			lastSource = null
			lastOverlay = null
			lastCage = null

			return null
		}

		val source = Source(selection, model, sizes, liveWorldById)

		if (lastSource?.sameAs(source) == true) {
			return lastCage
		}

		// One bake of the session bones' chains, made only when a bone has no drag to read.
		val rest = lazy(LazyThreadSafetyMode.NONE) { captureBonePoses(model, boneIds) }
		val entries = ArrayList<MeshOverlayMesh>(boneIds.size)
		val positionsById = LinkedHashMap<ElementOwner, FloatArray>(boneIds.size)
		val trianglesById = LinkedHashMap<ElementOwner, IntArray>(boneIds.size)

		for (boneId in boneIds) {
			val points =
				liveWorldById?.get(boneId)?.takeIf { world -> world.size == POINTS_ALONE * 2 }
					?: rest.value[boneId]?.let { bone -> floatArrayOf(bone.headWorldX, bone.headWorldZ, bone.tailWorldX, bone.tailWorldZ) }
					?: continue
			val owner = ElementOwner.Bone(boneId)
			val kite = bonePointsBetween(points[0], points[1], points[2], points[3]).shapeFor(DeformerRole.Idle)
			// A bone with no length draws no kite, so its cage is its two points alone, one on the other.
			val drawsKite = kite.positions.size > POINTS_ALONE
			val vertexCount = if (drawsKite) kite.positions.size / 2 else POINTS_ALONE
			entries.add(
				cageEntries.entryOf(owner, kite.edgeEndpoints, selection, MeshStyle.Plain) { elements, active, selectMode ->
					boneCageEntryOf(owner, elements, active, selectMode, vertexCount, kite.edgeEndpoints, kite.fillTriangles.size / 3)
				},
			)
			positionsById[owner] = if (drawsKite) kite.positions else points
			trianglesById[owner] = kite.fillTriangles
		}

		lastSource = source

		if (entries.isEmpty()) {
			lastOverlay = null
			lastCage = null

			return null
		}

		val overlay = reusedOverlay(lastOverlay, MeshOverlayKind.Edit, overlaySelectModeOf(selection.selectMode), entries, sizes)
		lastOverlay = overlay

		return DirectMeshOverlay(overlay, positionsById, trianglesById).also { cage -> lastCage = cage }
	}
}

/**
 * One bone's cage entry: its head's and its tail's flags as the mesh derive lights two vertices, the kite's other
 * points left idle and drawing no dot, and the flag of the one edge between head and tail on every line and both
 * halves of the kite, so the body lights and fills when both of its points are selected.
 *
 * @param ElementOwner     owner         The bone's owner.
 * @param Set<MeshElement> elements      Its selected points.
 * @param MeshElement?     active        Its active point, or null.
 * @param MeshSelectMode   selectMode    The select mode.
 * @param Int              vertexCount   The cage's points: the head and the tail, and the kite's shoulders when it has them.
 * @param IntArray         edgeEndpoints The kite's lines as index pairs; empty for a bone with no length.
 * @param Int              triangleCount The kite's filled triangles; none for a bone with no length.
 * @return MeshOverlayMesh The entry.
 */
private fun boneCageEntryOf(
	owner: ElementOwner,
	elements: Set<MeshElement>,
	active: MeshElement?,
	selectMode: MeshSelectMode,
	vertexCount: Int,
	edgeEndpoints: IntArray,
	triangleCount: Int,
): MeshOverlayMesh {
	val flags =
		editCageFlagsOf(ElementTopology.ofBone(), elements, active, selectMode)
			?: return MeshOverlayMesh(owner, vertexCount, edgeEndpoints, NO_OVERLAY_FLAGS, NO_OVERLAY_FLAGS, NO_OVERLAY_FLAGS, null, null, null, vertexDotCount = POINTS_ALONE)
	val vertexFlags = ByteArray(vertexCount)
	vertexFlags[BONE_HEAD_VERTEX] = flags.vertexFlags[BONE_HEAD_VERTEX]
	vertexFlags[BONE_TAIL_VERTEX] = flags.vertexFlags[BONE_TAIL_VERTEX]
	val bodyFlag = flags.edgeFlags[0]

	return MeshOverlayMesh(
		owner,
		vertexCount,
		edgeEndpoints,
		vertexFlags,
		ByteArray(edgeEndpoints.size / 2) { bodyFlag },
		ByteArray(triangleCount) { bodyFlag },
		flags.activeVertex,
		null,
		null,
		vertexDotCount = POINTS_ALONE,
	)
}