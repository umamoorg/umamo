package org.umamo.render.puppet

import org.umamo.render.device.DeformedPositionStore
import org.umamo.render.device.OverlayMeshBuffers
import org.umamo.render.device.OverlayMeshSpec
import org.umamo.render.device.RenderDevice
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel

/**
 * How far a triangle's centroid sits from the centroid across one of its edges, as a share of that edge, for a triangle
 * near equilateral: 1 / sqrt(3).  A mesh's face dots sit that much closer together than its vertex dots.
 */
internal const val TRIANGLE_CENTROID_GAP_SHARE = 0.577f

/**
 * What one overlay mesh's draws need, whichever scene it is drawn in: its per-instance buffers, its first
 * vertex's index in the position store, and its active primitive resolved to local vertex indices (-1 when
 * the domain has no active primitive), and its colors when it is an island, a lattice, or a bone.
 *
 * @property OverlayMeshBuffers buffers          Its per-instance device buffers.
 * @property Int                baseOffset       Its first vertex's index in the position store.
 * @property Int                activeVertex     The active vertex, or -1.
 * @property Int                activeEdgeA      The active edge's first endpoint, or -1.
 * @property Int                activeEdgeB      The active edge's second endpoint, or -1.
 * @property Int                activeFaceA      The active triangle's first corner, or -1.
 * @property Int                activeFaceB      The active triangle's second corner, or -1.
 * @property Int                activeFaceC      The active triangle's third corner, or -1.
 * @property MeshStyle          style            How it draws beyond its flags ([MeshOverlayMesh.style]).
 * @property ElementOwner       owner            The mesh's owner; a drawable owner is how a culling frame finds its draw order.
 * @property Boolean            activeVertexBack Whether the active vertex faces away ([OVERLAY_FLAG_BACK]): its own draw reads no
 *   flag, so the encoder dims its color instead.
 * @property Boolean            activeEdgeBack   Whether the active edge faces away.
 * @property Boolean            activeFaceBack   Whether the active face faces away.
 * @property Float?             dotSpacing       How far apart its dotted points sit, in world units, when its dots shrink at low zoom to
 *   stay apart ([pointSpacing]); null draws them at the overlay's sizes at every zoom.
 * @property Float?             faceDotSpacing   How far apart its face dots sit, read the same way.
 * @property Boolean            weighted         Whether its buffers hold the vertex weights the weight fill draws.
 * @property Boolean            warned           Whether its flags mark any vertex or triangle with a warning.
 */
internal class OverlayDrawEntry(
	val buffers: OverlayMeshBuffers,
	val baseOffset: Int,
	val activeVertex: Int,
	val activeEdgeA: Int,
	val activeEdgeB: Int,
	val activeFaceA: Int,
	val activeFaceB: Int,
	val activeFaceC: Int,
	val style: MeshStyle,
	val owner: ElementOwner,
	val activeVertexBack: Boolean = false,
	val activeEdgeBack: Boolean = false,
	val activeFaceBack: Boolean = false,
	val dotSpacing: Float? = null,
	val faceDotSpacing: Float? = null,
	val weighted: Boolean = false,
	val warned: Boolean = false,
)

/**
 * One overlay mesh as the 2D renderer holds it: its value, the resident it draws over, and its draw entry.
 *
 * @property MeshOverlayMesh  mesh        The mesh's overlay value.
 * @property GpuDrawable      gpuDrawable The resident drawable whose deformed positions it reads.
 * @property OverlayDrawEntry entry       Its buffers, store offset, and resolved actives.
 * @property Boolean          wireframe   Whether it draws as the wireframe ([drawsAsWireframe]), which shows where the art
 *   is drawn.  A cage shows the mesh's own vertices, where the edit tools find them.
 * @property Boolean          held        Whether it is kept as it was last drawn, until a value arrives that fits the mesh
 *   its resident now has ([OverlayPlacement.held]).  Nothing writes its region of the store meanwhile.
 * @property Boolean          drawn       Whether its region of the store holds the positions it was last drawn from.
 */
internal class OverlayResident(
	val mesh: MeshOverlayMesh,
	val gpuDrawable: GpuDrawable,
	val entry: OverlayDrawEntry,
	val wireframe: Boolean,
	val held: Boolean = false,
	var drawn: Boolean = false,
) {
	/** Whether the pose shows the mesh and its region of the store follows the pose. */
	val followsPose: Boolean
		get() = gpuDrawable.visible && !held

	/**
	 * Whether the CPU supplies the mesh's positions in the overlay store, where the overlay's capture deforms
	 * every other mesh's.  A skinned mesh's are a sum the capture cannot run.  A glued mesh's art is welded in
	 * its draw, so its wireframe takes the welded positions the CPU works out, while its cage is captured,
	 * unwelded.
	 */
	val filledFromCpu: Boolean
		get() =
			when (gpuDrawable.storeFill) {
				StoreFill.Skin -> true
				StoreFill.Deform -> wireframe
				null -> false
			}

	/** Its first vertex's index in the overlay store. */
	val baseOffset: Int get() = entry.baseOffset

	/** Its per-instance device buffers. */
	val buffers: OverlayMeshBuffers get() = entry.buffers
}

/**
 * One mesh's draw entry, with its active primitive resolved to local indices: an edge to its two
 * endpoints, a face to the three corners its dot draws at - its own, or its entry in the mesh's face-dot
 * corners (a face outside them is no active face).
 *
 * @param MeshOverlayMesh    mesh        The mesh's overlay value.
 * @param OverlayMeshBuffers buffers     Its device buffers.
 * @param Int                baseOffset  Its place in the position store.
 * @param IntArray           faceCorners Its triangle indices.
 * @param Float?             dotSpacing  How far apart its dotted points sit, for a mesh whose dots shrink to stay apart, or null.
 * @return OverlayDrawEntry The entry.
 */
internal fun overlayDrawEntry(mesh: MeshOverlayMesh, buffers: OverlayMeshBuffers, baseOffset: Int, faceCorners: IntArray, dotSpacing: Float? = null): OverlayDrawEntry {
	val activeEdge = mesh.activeEdge
	val activeFace = mesh.activeFace
	// The active face's dot draws where its face dot does: at its own corners, or where the mesh's face-dot
	// corners put it.
	val dotCorners = mesh.faceDotCorners ?: faceCorners
	val faceResolved = activeFace != null && activeFace * 3 + 2 < dotCorners.size
	val faceStart = if (faceResolved) activeFace * 3 else 0

	return OverlayDrawEntry(
		buffers = buffers,
		baseOffset = baseOffset,
		activeVertex = mesh.activeVertex ?: -1,
		activeEdgeA = if (activeEdge != null) mesh.edgeEndpoints[activeEdge * 2] else -1,
		activeEdgeB = if (activeEdge != null) mesh.edgeEndpoints[activeEdge * 2 + 1] else -1,
		activeFaceA = if (faceResolved) dotCorners[faceStart] else -1,
		activeFaceB = if (faceResolved) dotCorners[faceStart + 1] else -1,
		activeFaceC = if (faceResolved) dotCorners[faceStart + 2] else -1,
		style = mesh.style,
		owner = mesh.owner,
		activeVertexBack = flagIsBackAt(mesh.vertexFlags, mesh.activeVertex),
		activeEdgeBack = flagIsBackAt(mesh.edgeFlags, activeEdge),
		activeFaceBack = faceResolved && flagIsBackAt(mesh.faceFlags, activeFace),
		dotSpacing = dotSpacing,
		// A dot the mesh places itself, a lattice cell's, sits a whole point gap from the next; a triangle's own
		// centroid sits nearer its neighbors'.
		faceDotSpacing = dotSpacing?.let { spacing -> if (mesh.faceDotCorners == null) spacing * TRIANGLE_CENTROID_GAP_SHARE else spacing },
		weighted = mesh.vertexWeights != null,
		warned = mesh.carriesWarnings,
	)
}

/**
 * Whether the flag at [index] carries the back-facing bit; false for no index or one past the flags.
 *
 * @param ByteArray flags A domain's flags, possibly empty.
 * @param Int?      index The primitive, or null.
 * @return Boolean True when it faces away.
 */
private fun flagIsBackAt(flags: ByteArray, index: Int?): Boolean = index != null && index in flags.indices && overlayFlagIsBack(flags[index])

/**
 * The flag array the device gets: the value's own, or all-idle zeros of the domain's count when the value
 * carries none (the object wireframe, the islands), so the device always sees exact sizes.
 *
 * @param ByteArray flags The value's flags, possibly empty.
 * @param Int       count The domain's primitive count.
 * @return ByteArray The flags to upload.
 */
internal fun overlayFlagsOrZeros(flags: ByteArray, count: Int): ByteArray =
	if (flags.isEmpty()) {
		ByteArray(count)
	} else {
		flags
	}

/**
 * Whether two flag arrays differ by identity, with two empty arrays counting as the same (both mean all
 * idle, and a producer may mint a fresh empty array per value).
 *
 * @param ByteArray previous The flags the buffers hold.
 * @param ByteArray next     The flags the new value carries.
 * @return Boolean True when the device must take [next].
 */
internal fun overlayFlagsDiffer(previous: ByteArray, next: ByteArray): Boolean = previous !== next && !(previous.isEmpty() && next.isEmpty())

/**
 * The weights of a mesh's triangle corners, three per triangle, which a fill needs side by side: an instanced triangle
 * has no vertex attributes to read them from.
 *
 * @param FloatArray vertexWeights One weight per vertex.
 * @param IntArray   faceCorners   The mesh's triangle indices.
 * @return FloatArray One weight per entry of [faceCorners].
 */
internal fun overlayCornerWeights(vertexWeights: FloatArray, faceCorners: IntArray): FloatArray = FloatArray(faceCorners.size) { cornerIndex -> vertexWeights[faceCorners[cornerIndex]] }

/**
 * One overlay mesh's buffer set on this device: [previousBuffers] while the mesh keeps the topology they were built
 * from - the same edge and face-dot arrays, as many dotted vertices and triangles per face dot, and the caller's own source ([sameSource]: the
 * resident it pairs with, or the triangle indices it was given) - with only its flags and its weights updated in place,
 * each when it changed by identity; else a fresh set, freeing the previous one.  The one reuse rule every overlay
 * residency keeps.
 *
 * @param MeshOverlayMesh     mesh            The mesh's overlay value.
 * @param IntArray            faceCorners     Its triangle indices.
 * @param MeshOverlayMesh?    previousMesh    The mesh as the buffers were last given it, or null.
 * @param OverlayMeshBuffers? previousBuffers Its buffers, or null.
 * @param Boolean             sameSource      Whether the caller's own source for the mesh is unchanged.
 * @return OverlayMeshBuffers The buffers.
 */
internal fun RenderDevice.overlayBuffersFor(
	mesh: MeshOverlayMesh,
	faceCorners: IntArray,
	previousMesh: MeshOverlayMesh?,
	previousBuffers: OverlayMeshBuffers?,
	sameSource: Boolean,
): OverlayMeshBuffers {
	val vertexFlags = overlayFlagsOrZeros(mesh.vertexFlags, mesh.vertexCount)
	val edgeFlags = overlayFlagsOrZeros(mesh.edgeFlags, mesh.edgeCount)
	val faceFlags = overlayFlagsOrZeros(mesh.faceFlags, faceCorners.size / 3)

	if (
		previousMesh != null &&
		previousBuffers != null &&
		sameSource &&
		previousMesh.edgeEndpoints === mesh.edgeEndpoints &&
		previousMesh.faceDotCorners === mesh.faceDotCorners &&
		previousMesh.vertexDotCount == mesh.vertexDotCount &&
		previousMesh.trianglesPerFaceDot == mesh.trianglesPerFaceDot
	) {
		if (overlayFlagsDiffer(previousMesh.vertexFlags, mesh.vertexFlags) ||
			overlayFlagsDiffer(previousMesh.edgeFlags, mesh.edgeFlags) ||
			overlayFlagsDiffer(previousMesh.faceFlags, mesh.faceFlags)
		) {
			updateOverlayMeshFlags(previousBuffers, vertexFlags, edgeFlags, faceFlags)
		}

		if (previousMesh.vertexWeights !== mesh.vertexWeights) {
			uploadWeights(mesh, faceCorners, previousBuffers)
		}

		return previousBuffers
	}

	previousBuffers?.let { stale -> destroyOverlayMeshBuffers(stale) }
	val fresh = createOverlayMeshBuffers(OverlayMeshSpec(mesh.edgeEndpoints, faceCorners, vertexFlags, edgeFlags, faceFlags, mesh.faceDotCorners, mesh.vertexDotCount, mesh.trianglesPerFaceDot))
	uploadWeights(mesh, faceCorners, fresh)

	return fresh
}

/**
 * Uploads the weights an overlay mesh carries into its buffers; nothing for a mesh that carries none, whose buffers keep
 * whatever weights they had, undrawn, until it carries some again.
 *
 * @param MeshOverlayMesh    mesh        The mesh's overlay value.
 * @param IntArray           faceCorners Its triangle indices.
 * @param OverlayMeshBuffers buffers     Its buffers.
 */
private fun RenderDevice.uploadWeights(mesh: MeshOverlayMesh, faceCorners: IntArray, buffers: OverlayMeshBuffers) {
	mesh.vertexWeights?.let { weights -> updateOverlayMeshWeights(buffers, overlayCornerWeights(weights, faceCorners)) }
}

/**
 * An overlay's position store that only grows: sized to the largest overlay it has held, replaced when a larger one
 * arrives and kept for a smaller one, and freed by [dispose].  The one store policy every overlay residency keeps.
 *
 * @param RenderDevice device The backend the store lives on.
 */
internal class GrowingPositionStore(
	private val device: RenderDevice,
) {
	/** The store, or null before the first overlay that needs one. */
	var store: DeformedPositionStore? = null
		private set

	private var capacity = 0

	/**
	 * Whether the store holds [vertexCount] vertices as it is, so what is in it survives [ensureCapacity].
	 *
	 * @param Int vertexCount The vertices the overlay needs.
	 * @return Boolean True when it does.
	 */
	fun holds(vertexCount: Int): Boolean = vertexCount <= capacity

	/**
	 * Grows the store to hold [vertexCount] vertices.
	 *
	 * @param Int vertexCount The vertices the overlay needs.
	 * @return Boolean True when the store was replaced, so nothing in it survives.
	 */
	fun ensureCapacity(vertexCount: Int): Boolean {
		if (holds(vertexCount)) {
			return false
		}

		store?.let { outgrown -> device.destroyDeformedPositionStore(outgrown) }
		store = device.createDeformedPositionStore(vertexCount)
		capacity = vertexCount

		return true
	}

	/** Frees the store.  Must run with the device's context current. */
	fun dispose() {
		store?.let { live -> device.destroyDeformedPositionStore(live) }
		store = null
		capacity = 0
	}
}

/**
 * The mesh overlay's device objects and what they reflect: the overlay store the capture writes, and one
 * buffer set per overlay mesh.  Render thread only; [apply] and [fillCpuPositions] are self-contained
 * resource operations that run between frames, never inside one.
 *
 * What costs what, by design: a preview push costs nothing here (the store is re-captured or refilled, the
 * buffers stand); a selection change costs one flag upload per mesh whose flag arrays changed by IDENTITY and
 * nothing else; a weight change costs the same, one weight upload per mesh whose array changed; a topology
 * change or a new session mesh set re-creates only the meshes concerned; a new value that reorders the meshes
 * re-uploads nothing, since the buffers hold local indices and the draw adds each mesh's store offset.  The store is sized to the overlay's total vertex count and only ever
 * grows: a larger overlay replaces it, a smaller one keeps it, and [dispose] frees it.
 *
 * @param RenderDevice device The backend the buffers and the store live on.
 */
internal class MeshOverlayResidency(
	private val device: RenderDevice,
) {
	private val positionStore = GrowingPositionStore(device)

	/** The overlay store, or null before the first non-empty overlay. */
	val store: DeformedPositionStore? get() = positionStore.store

	/**
	 * Whether the store is behind the positions: set by a pose, by a model push of either kind, and by an
	 * apply that moved or added a placement; cleared by the capture, which follows the CPU's fill.
	 */
	var storeStale: Boolean = true

	/**
	 * Whether the residents may have been rebuilt since the last apply (a structural model push), so a
	 * repeated value must be re-paired rather than taken as applied.
	 */
	var residencyChanged: Boolean = false

	/** The value the buffers reflect, or null when none is applied. */
	var applied: MeshOverlay? = null
		private set

	/** The placed meshes, in store order. */
	var entries: List<OverlayResident> = emptyList()
		private set

	/**
	 * Brings the device objects to [overlay] over the current [residents]: pairs each mesh, keeps or
	 * re-creates its buffers, updates flags in place, frees what left, and grows the store when needed.
	 * A mesh whose resident has already moved on to an edit's new vertices stays as it was last drawn
	 * ([planOverlayLayout]), so the overlay does not blink out while the value for that edit is on its way.
	 *
	 * @param MeshOverlay?                 overlay   The value to reflect, or null for no overlay.
	 * @param Map<DrawableId, GpuDrawable> residents The resident drawables.
	 * @param PuppetModel                  model     The model the residents reflect, for each mesh's triangle indices.
	 */
	fun apply(overlay: MeshOverlay?, residents: Map<DrawableId, GpuDrawable>, model: PuppetModel) {
		if (overlay === applied && !residencyChanged) {
			return
		}

		residencyChanged = false
		val previousByOwner = entries.associateBy { entry -> entry.mesh.owner }

		if (overlay == null) {
			for (entry in entries) {
				device.destroyOverlayMeshBuffers(entry.buffers)
			}

			entries = emptyList()
			applied = null

			return
		}

		val vertexCounts = residents.mapValues { (_, resident) -> resident.vertexCount }
		val triangleCounts = residents.mapValues { (_, resident) -> resident.indexCount / 3 }
		val holdingLayout = planOverlayLayout(overlay, vertexCounts, triangleCounts, drawnPlacements(overlay))
		// A store that has to grow starts empty, so nothing that relies on what is in it can be held.
		val storeSurvives = positionStore.holds(holdingLayout.totalVertexCount)
		val layout = if (storeSurvives) holdingLayout else planOverlayLayout(overlay, vertexCounts, triangleCounts)
		val drawableById = model.drawables.associateBy { drawable -> drawable.id }
		val next = ArrayList<OverlayResident>(layout.placed.size)
		val placedOwners = HashSet<ElementOwner>(layout.placed.size)

		for (placement in layout.placed) {
			val mesh = placement.mesh

			if (placement.held) {
				val drawn = previousByOwner.getValue(mesh.owner)
				placedOwners.add(mesh.owner)
				next.add(OverlayResident(drawn.mesh, drawn.gpuDrawable, drawn.entry, drawn.wireframe, held = true, drawn = true))

				continue
			}

			val resident = residents.getValue(placement.drawableId)
			val restMesh = drawableById[placement.drawableId]?.mesh
			val faceCorners = restMesh?.indices ?: IntArray(0)
			val previous = previousByOwner[mesh.owner]
			val buffers = device.overlayBuffersFor(mesh, faceCorners, previous?.mesh, previous?.buffers, sameSource = previous?.gpuDrawable === resident)

			// A held mesh's region was left alone while the pose moved on, so it is behind even over the same resident.
			val samePlace = previous != null && !previous.held && previous.gpuDrawable === resident && previous.baseOffset == placement.baseOffset

			if (!samePlace) {
				storeStale = true
			}

			placedOwners.add(mesh.owner)
			next.add(
				residentOf(
					mesh,
					resident,
					placement.baseOffset,
					buffers,
					faceCorners,
					cageDotSpacingOf(overlay, mesh, restMesh),
					overlay.kind.drawsAsWireframe(mesh.style),
					drawn = samePlace && storeSurvives && previous.drawn,
				),
			)
		}

		for (entry in entries) {
			if (entry.mesh.owner !in placedOwners) {
				device.destroyOverlayMeshBuffers(entry.buffers)
			}
		}

		entries = next

		if (positionStore.ensureCapacity(layout.totalVertexCount)) {
			storeStale = true
		}

		applied = overlay
	}

	/** Marks the store as holding what this frame draws: the shown pose's positions, and a held mesh's as they were. */
	fun markStoreWritten() {
		for (entry in entries) {
			entry.drawn = entry.gpuDrawable.visible
		}

		storeStale = false
	}

	/**
	 * The placed meshes [overlay] may keep showing as they were last drawn: those the last pose showed and whose
	 * positions the store holds.  None for an overlay of another kind, which draws its meshes another way.
	 *
	 * @param MeshOverlay overlay The value about to be applied.
	 * @return Map<ElementOwner, OverlayPlacement> The placements, by owner.
	 */
	private fun drawnPlacements(overlay: MeshOverlay): Map<ElementOwner, OverlayPlacement> {
		if (applied?.kind != overlay.kind) {
			return emptyMap()
		}

		return entries
			.filter { entry -> entry.drawn && entry.gpuDrawable.visible }
			.associate { entry -> entry.mesh.owner to OverlayPlacement(entry.mesh, entry.gpuDrawable.id, entry.baseOffset) }
	}

	/**
	 * Writes the positions the CPU supplies into the overlay store, when the store is behind the positions: each
	 * posed mesh the capture leaves alone ([OverlayResident.filledFromCpu]).  A wireframe goes where its mesh's
	 * art is drawn, glue welds included, and a skinned mesh's cage where its skin puts its own vertices.
	 *
	 * @param DrawableResidency residency The puppet's residency, for where the store's meshes are drawn.
	 * @param PuppetModel       model     The model the residents reflect.
	 * @pre The puppet's own store is filled for the pose ([DrawableResidency.fillSkinnedPositions]).
	 */
	fun fillCpuPositions(residency: DrawableResidency, model: PuppetModel) {
		val store = positionStore.store ?: return

		if (!storeStale) {
			return
		}

		val storePositions = residency.storeMeshPositions(model)

		for (entry in entries) {
			if (!entry.filledFromCpu || entry.held) {
				continue
			}

			val resident = entry.gpuDrawable
			// A mesh the pose hides has no positions, and its region waits for the pose that shows it.
			val positions = (if (entry.wireframe) storePositions.drawnPositionsOf(resident) else storePositions.ownPositionsOf(resident)) ?: continue
			device.updateDeformedPositions(store, entry.baseOffset, positions)
		}
	}

	/** Frees every buffer set and the store.  Must run with the device's context current. */
	fun dispose() {
		for (entry in entries) {
			device.destroyOverlayMeshBuffers(entry.buffers)
		}

		entries = emptyList()
		positionStore.dispose()
		applied = null
	}

	/**
	 * One placed mesh's resident, with its active primitive resolved to local indices.
	 *
	 * @param MeshOverlayMesh    mesh        The mesh's overlay value.
	 * @param GpuDrawable        gpuDrawable The resident drawable.
	 * @param Int                baseOffset  Its place in the store.
	 * @param OverlayMeshBuffers buffers     Its device buffers.
	 * @param IntArray           faceCorners Its triangle indices.
	 * @param Float?             dotSpacing  How far apart its vertices sit, for a mesh whose dots shrink to stay apart, or null.
	 * @param Boolean            wireframe   Whether it draws as the wireframe.
	 * @param Boolean            drawn       Whether its region of the store holds the positions it was last drawn from.
	 * @return OverlayResident The resident.
	 */
	private fun residentOf(
		mesh: MeshOverlayMesh,
		gpuDrawable: GpuDrawable,
		baseOffset: Int,
		buffers: OverlayMeshBuffers,
		faceCorners: IntArray,
		dotSpacing: Float?,
		wireframe: Boolean,
		drawn: Boolean,
	): OverlayResident = OverlayResident(mesh, gpuDrawable, overlayDrawEntry(mesh, buffers, baseOffset, faceCorners, dotSpacing), wireframe, drawn = drawn)

	/**
	 * How far apart an Edit cage mesh's vertices sit ([pointSpacing]), which its dots shrink to fit at low zoom.  It is
	 * measured on the mesh's rest shape, since the posed one exists only in the store.  A pose that scales the mesh
	 * changes the gaps by as much, and its dots keep the size the rest shape gave them.
	 *
	 * @param MeshOverlay     overlay  The overlay the mesh is in.
	 * @param MeshOverlayMesh mesh     The mesh's overlay value.
	 * @param DrawableMesh?   restMesh The drawable's mesh as the model holds it, or null.
	 * @return Float? The spacing; null for a mesh that draws no dots, or whose rest shape is not the one the value was
	 *   built against.
	 */
	private fun cageDotSpacingOf(overlay: MeshOverlay, mesh: MeshOverlayMesh, restMesh: DrawableMesh?): Float? {
		if (overlay.kind != MeshOverlayKind.Edit || mesh.style == MeshStyle.Wireframe || restMesh == null || restMesh.positions.size != mesh.vertexCount * 2) {
			return null
		}

		return pointSpacing(restMesh.positions, mesh.edgeEndpoints, mesh.vertexDotCount)
	}
}