package org.umamo.ui.viewport.gizmo

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.umamo.edit.EditorMode
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.VertexGroupState
import org.umamo.edit.activeVertexGroup
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlayMesh
import org.umamo.render.puppet.MeshOverlaySelectMode
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.OVERLAY_FLAG_ACTIVE
import org.umamo.render.puppet.OVERLAY_FLAG_SELECTED
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.LatticeBackFacing
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.drawableId
import org.umamo.ui.transform.ExportWeightLoss
import org.umamo.ui.transform.ExportWeightLossMemo

/*
 * The mesh overlay's derive, shared by both work surfaces: the Edit cage - the session meshes' edges and the
 * flags of their vertices, edges, and faces, as the renderer draws them - with the weights of each one's active
 * vertex group and marks where an export would take weight from the mesh, and the wireframe of the shown meshes
 * outside the cage (every shown mesh in Object mode); only the 2D viewport asks for the weights, the marks, and the
 * wireframe.  The 2D viewport publishes the overlay alone and the renderer draws it from the art's deformed positions
 * (viewport2d/MeshOverlayPublish.kt); a UV area pairs the cage with its meshes' display positions
 * (uv/UvSceneOverlay.kt).  Nothing here draws; the flags come from buildHighlightSets, the same derive-up and
 * flush-down rules the selection gestures use, so what lights up cannot drift from what a click selects.
 */

/** The flags of a mesh with nothing selected and no active element: the renderer reads empty as all idle. */
internal val NO_OVERLAY_FLAGS = ByteArray(0)

/**
 * The overlay's sizes for a screen density: a 3.5 dp vertex dot radius, a 1 dp edge (full width; the
 * renderer halves it into the band's half-width), and a 2.5 dp face-centroid dot radius, the same in the
 * 2D viewport and the UV editor, in the display pixels the renderer multiplies by its render scale.
 *
 * @param Density density The screen density.
 * @return MeshOverlaySizes The sizes in display pixels.
 */
internal fun editMeshOverlaySizes(density: Density): MeshOverlaySizes =
	with(density) {
		MeshOverlaySizes(
			vertexDotRadiusPx = 3.5.dp.toPx(),
			edgeWidthPx = 1.dp.toPx(),
			faceDotRadiusPx = 2.5.dp.toPx(),
		)
	}

/**
 * Turns the session's state into the renderer's [MeshOverlay], keeping everything it can from one call to
 * the next so the renderer re-uploads nothing it already has: the renderer compares edge and flag arrays by
 * identity, and the render service compares the value by identity.
 *
 * Not thread-safe: one sequential derive owns it.
 */
internal class EditMeshOverlayProducer {
	/**
	 * One mesh's topology as the overlay ships it.
	 *
	 * @property IntArray        indices       The triangle indices it was built from (compared by identity).
	 * @property IntArray        looseEdges    The loose edges it was built from (compared by identity).
	 * @property ElementTopology elements      Its vertices, edges, and faces.
	 * @property IntArray        edgeEndpoints The unique edges, in the topology's order; empty when not well formed.
	 * @property Boolean         wellFormed    Whether every index names one of the mesh's vertices, in whole triangles;
	 *   a mesh that does not is left out of the overlay rather than handed to the renderer.
	 */
	private class Topology(
		val indices: IntArray,
		val looseEdges: IntArray,
		val elements: ElementTopology,
		val edgeEndpoints: IntArray,
		val wellFormed: Boolean,
	) {
		/** The vertex count it was built against. */
		val vertexCount: Int get() = elements.vertexCount
	}

	/**
	 * One drawable's plain-wireframe entry and the topology it was built over.
	 *
	 * @property Topology        topology The topology (compared by identity).
	 * @property MeshOverlayMesh entry    The entry.
	 */
	private class WireframeEntry(
		val topology: Topology,
		val entry: MeshOverlayMesh,
	)

	/**
	 * One session mesh's cage entry with its weights, and what the weights were read from.
	 *
	 * @property SkinBinding?    skin    The skin they were read from (compared by identity).
	 * @property VertexGroupRef  group   The group they show.
	 * @property FloatArray      weights The weights.
	 * @property MeshOverlayMesh cage    The cage entry they were added to (compared by identity).
	 * @property MeshOverlayMesh entry   The entry with both.
	 */
	private class WeightedEntry(
		val skin: SkinBinding?,
		val group: VertexGroupRef,
		val weights: FloatArray,
		val cage: MeshOverlayMesh,
		val entry: MeshOverlayMesh,
	)

	/**
	 * One session mesh's cage entry with the marks of its weight loss, and what it was built from.
	 *
	 * @property ExportWeightLossMemo memo  The mesh's weight loss, kept between derives.
	 * @property ExportWeightLoss?    loss  The loss the entry marks (compared by identity).
	 * @property MeshOverlayMesh?     cage  The cage entry the marks were added to (compared by identity), or null before the
	 *   first.
	 * @property MeshOverlayMesh?     entry The entry with both, or null before the first.
	 */
	private class MarkedEntry(
		val memo: ExportWeightLossMemo = ExportWeightLossMemo(),
		var loss: ExportWeightLoss? = null,
		var cage: MeshOverlayMesh? = null,
		var entry: MeshOverlayMesh? = null,
	)

	private val topologyById = HashMap<DrawableId, Topology>()
	private val cageEntries = EditCageEntries<Topology>()
	private val wireframeEntryById = HashMap<DrawableId, WireframeEntry>()
	private val weightedEntryById = HashMap<DrawableId, WeightedEntry>()
	private val markedEntryById = HashMap<DrawableId, MarkedEntry>()
	private var lastOverlay: MeshOverlay? = null

	/** The model the topology cache was last trimmed to the drawables of, by identity. */
	private var trimmedToModel: PuppetModel? = null

	/**
	 * The overlay for one state, or the previous instance when nothing it shows changed: in Edit mode the
	 * plain wireframe of the drawables outside the session followed by the session meshes' cage, outside it
	 * the object wireframe alone.  A session's lattices are not listed, since their cage carries positions of
	 * its own (viewport2d/LatticeCagePublish.kt).
	 *
	 * @param EditorMode                         mode          The editor mode.
	 * @param MeshSelection                      selection     The selection to show.
	 * @param PuppetModel                        model         The model the selection is over.
	 * @param MeshOverlaySizes                   sizes         The overlay sizes.
	 * @param Set<DrawableId>?                   shownIds      The session meshes the surface shows, or null for all of them.
	 * @param Set<DrawableId>?                   wireframeOver The shown drawables to wireframe, or null for no wireframe.
	 * @param Map<DrawableId, VertexGroupState>? vertexGroups  The session's vertex group states, whose active groups' weights the
	 *   session meshes carry, or null for no weights.
	 * @param PuppetModel?                       previewed     The model an edit in flight is previewing, which the weights and
	 *   what an export would take from them are read from in place of [model], or null for none.
	 * @param Boolean                            marksLoss     Whether the session meshes carry the marks of what an export would
	 *   take from their weights.
	 * @return MeshOverlay? The overlay, or null for none.
	 */
	fun produce(
		mode: EditorMode,
		selection: MeshSelection,
		model: PuppetModel,
		sizes: MeshOverlaySizes,
		shownIds: Set<DrawableId>? = null,
		wireframeOver: Set<DrawableId>? = null,
		vertexGroups: Map<DrawableId, VertexGroupState>? = null,
		previewed: PuppetModel? = null,
		marksLoss: Boolean = false,
	): MeshOverlay? {
		val editing = mode == EditorMode.Edit
		val sessionIds = if (editing) selection.drawableIds.toSet() else emptySet()
		val wireframeIds = wireframeOver.orEmpty()

		// A drawable's edges are the same in the cage and in the wireframe, so its topology outlives a mode
		// switch and is dropped only once the drawable leaves the model.  A model never changes under its
		// identity, so the trim runs once per model rather than collecting every drawable's id per derive.
		if (model !== trimmedToModel) {
			val modelIds = model.drawables.mapTo(HashSet(model.drawables.size)) { drawable -> drawable.id }
			topologyById.keys.retainAll(modelIds)
			trimmedToModel = model
		}

		val sessionDrawableById = HashMap<DrawableId, Drawable>(sessionIds.size)
		val wireframeEntries = ArrayList<MeshOverlayMesh>()

		for (drawable in model.drawables) {
			val mesh = drawable.mesh ?: continue

			if (drawable.id in sessionIds) {
				sessionDrawableById[drawable.id] = drawable
			} else if (drawable.id in wireframeIds && (mesh.indices.isNotEmpty() || mesh.looseEdges.isNotEmpty())) {
				val topology = topologyOf(drawable.id, mesh)

				if (topology.wellFormed) {
					wireframeEntries.add(wireframeEntryOf(drawable.id, topology))
				}
			}
		}

		wireframeEntryById.keys.retainAll(wireframeIds)

		if (!editing) {
			return overlayOf(MeshOverlayKind.ObjectWireframe, MeshOverlaySelectMode.Vertex, wireframeEntries, sizes)
		}

		cageEntries.retainOnly(sessionIds.mapTo(HashSet(sessionIds.size)) { drawableId -> ElementOwner.Drawable(drawableId) })
		weightedEntryById.keys.retainAll(if (vertexGroups == null) emptySet() else sessionIds)
		markedEntryById.keys.retainAll(if (marksLoss) sessionIds else emptySet())
		val entries = ArrayList<MeshOverlayMesh>(wireframeEntries.size + selection.drawableIds.size)
		entries.addAll(wireframeEntries)

		for (drawableId in selection.drawableIds) {
			if (shownIds != null && drawableId !in shownIds) {
				continue
			}

			val drawable = sessionDrawableById[drawableId] ?: continue
			val mesh = drawable.mesh ?: continue
			val topology = topologyOf(drawableId, mesh)

			if (topology.wellFormed) {
				val readsWeights = vertexGroups != null || marksLoss
				val shown = previewed?.takeIf { readsWeights }?.drawables?.firstOrNull { candidate -> candidate.id == drawableId }
				val cage = entryOf(drawableId, topology, selection).let { plain -> if (marksLoss) markedEntryOf(previewed.takeIf { shown != null } ?: model, shown ?: drawable, mesh, plain) else plain }
				entries.add(if (vertexGroups == null) cage else weightedEntryOf(shown ?: drawable, vertexGroups[drawableId], cage))
			}
		}

		return overlayOf(MeshOverlayKind.Edit, overlaySelectModeOf(selection.selectMode), entries, sizes)
	}

	/**
	 * The overlay over [entries], or the previous instance when its kind, select mode, sizes, and entries are
	 * the same; null for no entries.
	 *
	 * @param MeshOverlayKind       kind       The overlay kind.
	 * @param MeshOverlaySelectMode selectMode The select mode (read by the Edit kind alone).
	 * @param List<MeshOverlayMesh> entries    The entries, in layout order.
	 * @param MeshOverlaySizes      sizes      The overlay sizes.
	 * @return MeshOverlay? The overlay, or null for none.
	 */
	private fun overlayOf(kind: MeshOverlayKind, selectMode: MeshOverlaySelectMode, entries: List<MeshOverlayMesh>, sizes: MeshOverlaySizes): MeshOverlay? {
		if (entries.isEmpty()) {
			return null
		}

		return reusedOverlay(lastOverlay, kind, selectMode, entries, sizes).also { overlay -> lastOverlay = overlay }
	}

	/**
	 * A drawable's plain-wireframe entry - its edges, nothing flagged - kept while its topology is the one it
	 * was built over.  The same entry serves an Edit overlay (as a mesh outside the edit) and an object
	 * wireframe, which reads no role.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @param Topology   topology   Its topology.
	 * @return MeshOverlayMesh The entry.
	 */
	private fun wireframeEntryOf(drawableId: DrawableId, topology: Topology): MeshOverlayMesh {
		val cached = wireframeEntryById[drawableId]

		if (cached != null && cached.topology === topology) {
			return cached.entry
		}

		val entry = MeshOverlayMesh(ElementOwner.Drawable(drawableId), topology.vertexCount, topology.edgeEndpoints, NO_OVERLAY_FLAGS, NO_OVERLAY_FLAGS, NO_OVERLAY_FLAGS, null, null, null, style = MeshStyle.Wireframe)
		wireframeEntryById[drawableId] = WireframeEntry(topology, entry)

		return entry
	}

	/**
	 * A mesh's topology, kept while its index array, loose edges, and vertex count are the ones it was built from.
	 *
	 * @param DrawableId   drawableId The mesh's drawable.
	 * @param DrawableMesh mesh       The mesh.
	 * @return Topology The topology.
	 */
	private fun topologyOf(drawableId: DrawableId, mesh: DrawableMesh): Topology {
		val cached = topologyById[drawableId]

		if (cached != null && cached.indices === mesh.indices && cached.looseEdges === mesh.looseEdges && cached.vertexCount == mesh.vertexCount) {
			return cached
		}

		val vertexCount = mesh.vertexCount
		val inMesh = { index: Int -> index in 0 until vertexCount }
		val wellFormed = mesh.indices.size % 3 == 0 && mesh.indices.all(inMesh) && mesh.looseEdges.all(inMesh)
		val elements = if (wellFormed) ElementTopology.ofMesh(mesh) else ElementTopology.unconnected(vertexCount)
		val topology = Topology(mesh.indices, mesh.looseEdges, elements, elements.edgeEndpoints, wellFormed)
		topologyById[drawableId] = topology

		return topology
	}

	/**
	 * A mesh's overlay entry, kept while its selected set (by identity), active element, select mode, and
	 * topology are the ones it was built from.
	 *
	 * @param DrawableId    drawableId The mesh's drawable.
	 * @param Topology      topology   Its topology.
	 * @param MeshSelection selection  The selection to show.
	 * @return MeshOverlayMesh The entry.
	 */
	private fun entryOf(drawableId: DrawableId, topology: Topology, selection: MeshSelection): MeshOverlayMesh =
		cageEntries.entryOf(ElementOwner.Drawable(drawableId), topology, selection, MeshStyle.Plain) { elements, active, selectMode ->
			buildEntry(drawableId, topology, elements, active, selectMode)
		}

	/**
	 * [cage] with the weights of the drawable's active vertex group.  Kept apart from the cage's own reuse, so a weight
	 * edit re-derives no flag and a selection change uploads no weights.
	 *
	 * @param Drawable          drawable The mesh's drawable.
	 * @param VertexGroupState? state    What the session remembers of its groups, or null for nothing.
	 * @param MeshOverlayMesh   cage     Its cage entry.
	 * @return MeshOverlayMesh The entry with the weights.
	 */
	private fun weightedEntryOf(drawable: Drawable, state: VertexGroupState?, cage: MeshOverlayMesh): MeshOverlayMesh {
		val cached = weightedEntryById[drawable.id]
		val skin = drawable.skin
		val group = drawable.activeVertexGroup(state)
		val weights =
			if (cached != null && cached.skin === skin && cached.group == group && cached.weights.size == cage.vertexCount) {
				cached.weights
			} else {
				// A move of a skinned mesh makes a new skin with the weights it had, so equal weights keep their array.
				val current = shownVertexWeights(skin, group, cage.vertexCount)
				cached?.weights?.takeIf { previous -> previous.contentEquals(current) } ?: current
			}

		val entry = if (cached != null && cached.cage === cage && cached.weights === weights) cached.entry else cage.withVertexWeights(weights)
		weightedEntryById[drawable.id] = WeightedEntry(skin, group, weights, cage, entry)

		return entry
	}

	/**
	 * [cage] with the vertices and triangles marked that an export would take weight from, or [cage] itself where it takes
	 * none.  Kept while the cage and the loss are, so a weight edit that changes neither re-flags nothing.
	 *
	 * @param PuppetModel     from     The model the drawable is read from.
	 * @param Drawable        drawable The mesh's drawable, as it stands in that model.
	 * @param DrawableMesh    mesh     The mesh the cage was built over.
	 * @param MeshOverlayMesh cage     Its cage entry.
	 * @return MeshOverlayMesh The entry with the marks.
	 */
	private fun markedEntryOf(from: PuppetModel, drawable: Drawable, mesh: DrawableMesh, cage: MeshOverlayMesh): MeshOverlayMesh {
		val marked = markedEntryById.getOrPut(cage.owner.drawableId ?: return cage) { MarkedEntry() }
		// A previewed mesh with other triangles has other ordinals to mark than the cage's.
		val loss = if (drawable.mesh?.indices === mesh.indices) marked.memo.lossOf(from, drawable) else null
		val kept = marked.entry

		if (kept != null && marked.cage === cage && marked.loss === loss) {
			return kept
		}

		val entry = if (loss == null) cage else cage.withWarnings(loss.vertices, loss.triangles, mesh.triangleCount)
		marked.loss = loss
		marked.cage = cage
		marked.entry = entry

		return entry
	}

	/**
	 * Builds one mesh's entry over the flags its selection lights ([editCageFlagsOf]).
	 *
	 * @param DrawableId       drawableId The mesh's drawable.
	 * @param Topology         topology   Its topology.
	 * @param Set<MeshElement> elements   Its selected elements.
	 * @param MeshElement?     active     Its active element, or null.
	 * @param MeshSelectMode   selectMode The select mode.
	 * @return MeshOverlayMesh The entry.
	 */
	private fun buildEntry(
		drawableId: DrawableId,
		topology: Topology,
		elements: Set<MeshElement>,
		active: MeshElement?,
		selectMode: MeshSelectMode,
	): MeshOverlayMesh {
		val owner = ElementOwner.Drawable(drawableId)
		val flags =
			editCageFlagsOf(topology.elements, elements, active, selectMode)
				?: return MeshOverlayMesh(owner, topology.vertexCount, topology.edgeEndpoints, NO_OVERLAY_FLAGS, NO_OVERLAY_FLAGS, NO_OVERLAY_FLAGS, null, null, null)

		return MeshOverlayMesh(owner, topology.vertexCount, topology.edgeEndpoints, flags.vertexFlags, flags.edgeFlags, flags.faceFlags, flags.activeVertex, flags.activeEdge, flags.activeFace)
	}
}

/**
 * One owner's Edit-cage flags as the renderer reads them: one byte per vertex, per edge (in the topology's edge
 * order), and per face (in its face order), with the active element's ordinal beside its flag.
 *
 * @property ByteArray vertexFlags  One flag per vertex.
 * @property ByteArray edgeFlags    One flag per edge.
 * @property ByteArray faceFlags    One flag per face.
 * @property Int?      activeVertex The active vertex, or null.
 * @property Int?      activeEdge   The active edge's ordinal, or null.
 * @property Int?      activeFace   The active face's ordinal, or null.
 */
internal class EditCageFlags(
	val vertexFlags: ByteArray,
	val edgeFlags: ByteArray,
	val faceFlags: ByteArray,
	val activeVertex: Int?,
	val activeEdge: Int?,
	val activeFace: Int?,
)

/**
 * The flags an owner's selection lights in its Edit cage: the highlight sets of its selection as flag bytes,
 * elements outside the topology dropped, and flag 2 at exactly the active element's ordinal (an active element
 * outside the topology is no active element), since the renderer draws a flag-2 primitive only through the active
 * ordinal.  A face is the topology's own: a triangle of a mesh, a cell of a lattice.
 *
 * @param ElementTopology  topology   The owner's topology.
 * @param Set<MeshElement> elements   Its selected elements.
 * @param MeshElement?     active     Its active element, or null.
 * @param MeshSelectMode   selectMode The select mode.
 * @return EditCageFlags? The flags, or null when nothing is selected or active (the renderer reads no flags as
 *   all idle).
 */
internal fun editCageFlagsOf(topology: ElementTopology, elements: Set<MeshElement>, active: MeshElement?, selectMode: MeshSelectMode): EditCageFlags? {
	if (elements.isEmpty() && active == null) {
		return null
	}

	val vertexCount = topology.vertexCount
	val faceCount = topology.faceCount
	val edgeEndpoints = topology.edgeEndpoints
	// A selection can name elements of an older shape of this owner (the selection and the model reach the
	// derive from different commits for a moment), and the highlight derive indexes the face list directly, so
	// only the elements this owner has go in.
	val inTopology = { element: MeshElement -> elementInTopology(element, vertexCount, faceCount) }
	val ownElements = if (elements.all(inTopology)) elements else elements.filterTo(HashSet(), inTopology)
	val ownActive = active?.takeIf(inTopology)
	val highlight = buildHighlightSets(ownElements, ownActive, selectMode, topology)

	val vertexFlags = ByteArray(vertexCount)

	for (vertexIndex in highlight.selectedVertexIndices) {
		vertexFlags[vertexIndex] = OVERLAY_FLAG_SELECTED
	}

	val activeVertex = highlight.activeVertexIndex

	if (activeVertex != null) {
		vertexFlags[activeVertex] = OVERLAY_FLAG_ACTIVE
	}

	val edgeCount = edgeEndpoints.size / 2
	val edgeFlags = ByteArray(edgeCount)
	val selectedEdges = highlight.selectedEdges
	val activeEdgeElement = highlight.activeEdge
	var activeEdge: Int? = null

	if (selectedEdges.isNotEmpty() || activeEdgeElement != null) {
		for (edgeOrdinal in 0 until edgeCount) {
			val edge = MeshElement.Edge(edgeEndpoints[edgeOrdinal * 2], edgeEndpoints[edgeOrdinal * 2 + 1])

			if (edge == activeEdgeElement) {
				edgeFlags[edgeOrdinal] = OVERLAY_FLAG_ACTIVE
				activeEdge = edgeOrdinal
			} else if (edge in selectedEdges) {
				edgeFlags[edgeOrdinal] = OVERLAY_FLAG_SELECTED
			}
		}
	}

	val faceFlags = ByteArray(faceCount)

	for (faceIndex in highlight.selectedFaceIndices) {
		faceFlags[faceIndex] = OVERLAY_FLAG_SELECTED
	}

	val activeFace = highlight.activeFaceIndex

	if (activeFace != null) {
		faceFlags[activeFace] = OVERLAY_FLAG_ACTIVE
	}

	return EditCageFlags(vertexFlags, edgeFlags, faceFlags, activeVertex, activeEdge, activeFace)
}

/**
 * Whether an element is one of a topology's own: a vertex it has, an edge between two of its vertices, or a face
 * it has.
 *
 * @param MeshElement element     The element.
 * @param Int         vertexCount The topology's vertex count.
 * @param Int         faceCount   The topology's face count.
 * @return Boolean True when the topology has it.
 */
private fun elementInTopology(element: MeshElement, vertexCount: Int, faceCount: Int): Boolean =
	when (element) {
		is MeshElement.Vertex -> element.index in 0 until vertexCount
		is MeshElement.Edge -> element.endpointLow in 0 until vertexCount && element.endpointHigh in 0 until vertexCount
		is MeshElement.Face -> element.index in 0 until faceCount
	}

/**
 * Whether two entry lists hold the same entries, by identity and in order.
 *
 * @param List<MeshOverlayMesh> previous The previous overlay's entries.
 * @param List<MeshOverlayMesh> next     This call's entries.
 * @return Boolean True when every entry is the same instance.
 */
internal fun sameOverlayEntries(previous: List<MeshOverlayMesh>, next: List<MeshOverlayMesh>): Boolean =
	previous.size == next.size && previous.indices.all { entryIndex -> previous[entryIndex] === next[entryIndex] }

/**
 * The renderer's select mode for the session's.
 *
 * @param MeshSelectMode selectMode The session's select mode.
 * @return MeshOverlaySelectMode The overlay's.
 */
internal fun overlaySelectModeOf(selectMode: MeshSelectMode): MeshOverlaySelectMode =
	when (selectMode) {
		MeshSelectMode.Vertex -> MeshOverlaySelectMode.Vertex
		MeshSelectMode.Edge -> MeshOverlaySelectMode.Edge
		MeshSelectMode.Face -> MeshOverlaySelectMode.Face
	}

/**
 * Each Edit-cage owner's overlay entry, kept between derives and rebuilt only when its selected set (by identity),
 * active element, select mode, topology (by identity), style, or back-facing parts (by value) change: the one reuse
 * rule a mesh's cage and a lattice's share, so a selection change re-flags only the owners whose selection changed.
 *
 * Not thread-safe: one sequential derive owns it.
 */
internal class EditCageEntries<Topology : Any> {
	/**
	 * One owner's last entry and what it was built from.
	 *
	 * @property Set<MeshElement>   elements   The selected set it reflects (compared by identity).
	 * @property MeshElement?       active     The active element it reflects.
	 * @property MeshSelectMode     selectMode The select mode it reflects.
	 * @property Topology           topology   The topology it was built over (compared by identity).
	 * @property MeshStyle          style      The style it was built with.
	 * @property LatticeBackFacing? backFacing The back-facing parts it marks, or null for none.
	 * @property MeshOverlayMesh    entry      The entry.
	 */
	private class Cached<Topology : Any>(
		val elements: Set<MeshElement>,
		val active: MeshElement?,
		val selectMode: MeshSelectMode,
		val topology: Topology,
		val style: MeshStyle,
		val backFacing: LatticeBackFacing?,
		val entry: MeshOverlayMesh,
	)

	private val byOwner = HashMap<ElementOwner, Cached<Topology>>()

	/**
	 * Drops every entry whose owner is not in [owners].
	 *
	 * @param Set<ElementOwner> owners The owners to keep.
	 */
	fun retainOnly(owners: Set<ElementOwner>) {
		byOwner.keys.retainAll(owners)
	}

	/**
	 * [owner]'s entry under [selection]: the kept one while what it reflects holds, else a fresh one from [build].
	 *
	 * @param ElementOwner       owner      The mesh or lattice.
	 * @param Topology           topology   Its topology.
	 * @param MeshSelection      selection  The selection to show.
	 * @param MeshStyle          style      Its style.
	 * @param LatticeBackFacing? backFacing The back-facing parts the entry marks, a lattice's, or null for none.
	 * @param Function           build      Builds the entry from the owner's selected elements, active element, and select mode.
	 * @return MeshOverlayMesh The entry.
	 */
	fun entryOf(
		owner: ElementOwner,
		topology: Topology,
		selection: MeshSelection,
		style: MeshStyle,
		backFacing: LatticeBackFacing? = null,
		build: (Set<MeshElement>, MeshElement?, MeshSelectMode) -> MeshOverlayMesh,
	): MeshOverlayMesh {
		val elements = selection.elementsOf(owner)
		val active = selection.activeElement?.takeIf { activeElement -> activeElement.owner == owner }?.element
		val cached = byOwner[owner]

		if (
			cached != null &&
			cached.elements === elements &&
			cached.active == active &&
			cached.selectMode == selection.selectMode &&
			cached.topology === topology &&
			cached.style == style &&
			cached.backFacing == backFacing
		) {
			return cached.entry
		}

		val entry = build(elements, active, selection.selectMode)
		byOwner[owner] = Cached(elements, active, selection.selectMode, topology, style, backFacing, entry)

		return entry
	}
}

/**
 * The overlay over [entries]: [previous] itself when its kind, select mode, sizes, and entries are the same, so the
 * renderer re-uploads nothing, else a new value.  The one overlay reuse rule every cage producer keeps.
 *
 * @param MeshOverlay?          previous   The overlay the producer last handed out, or null.
 * @param MeshOverlayKind       kind       The overlay kind.
 * @param MeshOverlaySelectMode selectMode The select mode.
 * @param List<MeshOverlayMesh> entries    The entries, in layout order.
 * @param MeshOverlaySizes      sizes      The overlay sizes.
 * @return MeshOverlay The overlay.
 */
internal fun reusedOverlay(
	previous: MeshOverlay?,
	kind: MeshOverlayKind,
	selectMode: MeshOverlaySelectMode,
	entries: List<MeshOverlayMesh>,
	sizes: MeshOverlaySizes,
): MeshOverlay =
	if (previous != null && previous.kind == kind && previous.selectMode == selectMode && previous.sizes == sizes && sameOverlayEntries(previous.meshes, entries)) {
		previous
	} else {
		MeshOverlay(kind, selectMode, entries, sizes)
	}