package org.umamo.ui.viewport.viewport2d

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.editsElements
import org.umamo.edit.shownPendingDeformerForms
import org.umamo.render.eval.WarpLatticeResolver
import org.umamo.render.puppet.DirectMeshOverlay
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlayMesh
import org.umamo.render.puppet.MeshOverlaySelectMode
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.pointSpacing
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.LatticeBackFacing
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.backFacingOf
import org.umamo.runtime.model.latticeDepthsEqual
import org.umamo.runtime.model.latticeLayout
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.gizmo.EditCageEntries
import org.umamo.ui.viewport.gizmo.NO_OVERLAY_FLAGS
import org.umamo.ui.viewport.gizmo.editCageFlagsOf
import org.umamo.ui.viewport.gizmo.overlaySelectModeOf
import org.umamo.ui.viewport.gizmo.reusedOverlay

/*
 * The 2D viewport's lattice cage: the cage of each warp an Edit or Pose session shapes, drawn from positions of its
 * own - the lattice as the shown pose draws it with the pending lattices in place (at rest in Edit mode), or the points
 * a rest drag has moved, since shaping a rest lattice moves the cage and never the art.  A posed drag hands over its
 * pending forms instead, and every posed warp is evaluated through them, so a child warp's cage follows a moved parent
 * as its art does.  The flags come from the same derive as a mesh's cage (gizmo/EditMeshOverlayProducer.kt), so a
 * lattice lights up by the rules a click selects by, and a warp holding an unkeyed Pose-mode shape is marked pending.
 * The parts of a deep lattice that face away from the viewer carry the back-facing bit, read off the depth the
 * lattice shows (a drag's, at rest), and each area's frame decides whether they dim.
 * A cell is a quad: it fills as its two triangles, and its one face dot sits on an anchor vertex appended past the
 * lattice's own points, at the cell's center.
 */

/**
 * What an edit in flight is previewing on the lattices or bones it changes: at rest a lattice's moved world points and
 * depths and a bone's moved head and tail, at the pose a lattice's pending forms, and in either a bone's envelope.
 *
 * @property Map<DeformerId, FloatArray>?      world     A rest drag's moved world points per lattice, or null.
 * @property Map<DeformerId, WarpLatticeForm>? forms     A posed drag's pending forms per lattice, or null.
 * @property Map<DeformerId, LatticeDepth>?    depth     A drag's depth per moved lattice, or null; a rest drag's cage reads its
 *   back-facing parts at it.
 * @property Map<DeformerId, FloatArray>?      bones     A rest drag's moved head, then tail, per bone, or null.
 * @property Map<DeformerId, BoneEnvelope>?    envelopes The sizes per bone whose envelope is being changed, or null.
 */
internal class CageDragPreview(
	val world: Map<DeformerId, FloatArray>?,
	val forms: Map<DeformerId, WarpLatticeForm>?,
	val depth: Map<DeformerId, LatticeDepth>? = null,
	val bones: Map<DeformerId, FloatArray>? = null,
	val envelopes: Map<DeformerId, BoneEnvelope>? = null,
)

/**
 * Turns a lattice session's state into the renderer's direct cage, keeping everything it can from one call to the
 * next: a lattice's topology, triangles, and dot anchors live as long as its grid size, its flags as long as its
 * selected set (by identity), active element, and select mode, its rest positions as long as their values, and the
 * whole value as long as every entry and position array - the renderer uploads only what changed by identity.
 *
 * Not thread-safe: one sequential derive owns it.
 */
internal class LatticeCageProducer {
	/**
	 * What an evaluated lattice was read off, each compared by identity.
	 *
	 * @property PuppetModel             model     The model.
	 * @property Map<ParameterId, Float> pose      The pose.
	 * @property DeformerFormOverrides   overrides The forms standing in for grid blends: a lattice of the session's, or a
	 *   lattice or a pivot of a deformer above one.
	 */
	private class EvaluationSource(
		val model: PuppetModel,
		val pose: Map<ParameterId, Float>,
		val overrides: DeformerFormOverrides,
	) {
		/**
		 * Whether this is the same source as [other], by identity.
		 *
		 * @param EvaluationSource other The other source.
		 * @return Boolean True when every input is the same instance.
		 */
		fun sameAs(other: EvaluationSource): Boolean = model === other.model && pose === other.pose && overrides === other.overrides
	}

	/**
	 * One lattice's cage positions, the world points and depth they were built from, and the parts that face away
	 * there.
	 *
	 * @property EvaluationSource?  source     What an evaluated lattice was read off, or null for a drag's points.
	 * @property FloatArray         world      The lattice's world points, interleaved x, y.
	 * @property LatticeDepth       depth      How deep each point sits.
	 * @property FloatArray         cage       The points with the cell centers appended.
	 * @property LatticeBackFacing? backFacing The lattice's back-facing parts, or null for none.
	 * @property Float              dotSpacing How far apart the world points sit ([pointSpacing]), which the cage's dots
	 *   shrink to fit at low zoom.
	 */
	private class CagePositions(
		val source: EvaluationSource?,
		val world: FloatArray,
		val depth: LatticeDepth,
		val cage: FloatArray,
		val backFacing: LatticeBackFacing?,
		val dotSpacing: Float,
	)

	private val topologyById = HashMap<DeformerId, CageTopology>()
	private val cageEntries = EditCageEntries<CageTopology>()
	private val evaluatedById = HashMap<DeformerId, CagePositions>()
	private val liveById = HashMap<DeformerId, CagePositions>()
	private var lastOverlay: MeshOverlay? = null
	private var lastCage: DirectMeshOverlay? = null

	/**
	 * The cage for one state, the previous instance when nothing it shows changed: in a mode that edits elements,
	 * every lattice of the session in the session's order, each at the points a rest drag holds for it, or else as
	 * [pose] draws it with [pending] - and a posed drag's forms - standing in for grid blends; null in Object mode, or
	 * when the session shapes no lattice the pose draws.
	 *
	 * @param EditorMode              mode      The editor mode.
	 * @param MeshSelection           selection The selection to show.
	 * @param PuppetModel             model     The model the selection is over.
	 * @param MeshOverlaySizes        sizes     The overlay sizes.
	 * @param CageDragPreview?        drag      What an element drag previews on its lattices, or null for none.
	 * @param Map<ParameterId, Float> pose      The pose the viewport shows (empty at rest).
	 * @param DeformerFormOverrides   pending   The pending lattices and pivots the viewport shows.
	 * @return DirectMeshOverlay? The cage, or null for none.
	 */
	fun produce(
		mode: EditorMode,
		selection: MeshSelection,
		model: PuppetModel,
		sizes: MeshOverlaySizes,
		drag: CageDragPreview?,
		pose: Map<ParameterId, Float> = emptyMap(),
		pending: DeformerFormOverrides = DeformerFormOverrides.Empty,
	): DirectMeshOverlay? {
		val latticeIds =
			if (mode.editsElements) {
				selection.deformerIds.toCollection(LinkedHashSet())
			} else {
				emptySet()
			}
		val dragForms = drag?.forms
		// A posed drag evaluates every lattice through its forms; a rest drag hands over its moved points as they are.
		val liveWorldById = if (dragForms == null) drag?.world else null
		val overrides = if (dragForms == null) pending else pending + DeformerFormOverrides(lattices = dragForms)

		topologyById.keys.retainAll(latticeIds)
		cageEntries.retainOnly(latticeIds.mapTo(HashSet(latticeIds.size)) { deformerId -> ElementOwner.Deformer(deformerId) })
		evaluatedById.keys.retainAll(latticeIds)
		liveById.keys.retainAll(liveWorldById?.keys.orEmpty())

		if (latticeIds.isEmpty()) {
			lastOverlay = null
			lastCage = null

			return null
		}

		val warpById = model.deformers.filter { deformer -> deformer.id in latticeIds }.filterIsInstance<Deformer.Warp>().associateBy { warp -> warp.id }
		val entries = ArrayList<MeshOverlayMesh>(latticeIds.size)
		val positionsById = LinkedHashMap<ElementOwner, FloatArray>(latticeIds.size)
		val trianglesById = LinkedHashMap<ElementOwner, IntArray>(latticeIds.size)
		val dotSpacingById = HashMap<ElementOwner, Float>(latticeIds.size)

		val source = EvaluationSource(model, pose, overrides)
		// One bake of the session lattices' chains, made only when a lattice's cached positions no longer hold.
		val resolver = lazy(LazyThreadSafetyMode.NONE) { WarpLatticeResolver(model, pose, overrides, latticeIds) }

		for (deformerId in latticeIds) {
			val warp = warpById[deformerId] ?: continue
			val topology = topologyOf(deformerId, warp)
			val positions =
				livePositionsOf(deformerId, topology, liveWorldById?.get(deformerId), drag?.depth?.get(deformerId))
					?: evaluatedPositionsOf(deformerId, source, resolver, topology)
					?: continue
			val owner = ElementOwner.Deformer(deformerId)
			val style = if (deformerId in pending.lattices) MeshStyle.PendingCage else MeshStyle.Plain
			val backFacing = positions.backFacing
			entries.add(cageEntries.entryOf(owner, topology, selection, style, backFacing) { elements, active, selectMode -> cageEntryOf(owner, topology, elements, active, selectMode, style, backFacing) })
			positionsById[owner] = positions.cage
			trianglesById[owner] = topology.triangleIndices
			dotSpacingById[owner] = positions.dotSpacing
		}

		return cageOf(overlaySelectModeOf(selection.selectMode), entries, sizes, positionsById, trianglesById, dotSpacingById)
	}

	/**
	 * The cage over [entries] at [positionsById], or the previous instance when its overlay and every position array
	 * are the same; null for no entries.
	 *
	 * @param MeshOverlaySelectMode         selectMode     The select mode.
	 * @param List<MeshOverlayMesh>         entries        The entries, in layout order.
	 * @param MeshOverlaySizes              sizes          The overlay sizes.
	 * @param Map<ElementOwner, FloatArray> positionsById  Each entry's cage positions.
	 * @param Map<ElementOwner, IntArray>   trianglesById  Each entry's triangles.
	 * @param Map<ElementOwner, Float>      dotSpacingById How far apart each entry's points sit, measured off the same
	 *   world points as its positions.
	 * @return DirectMeshOverlay? The cage, or null for none.
	 */
	private fun cageOf(
		selectMode: MeshOverlaySelectMode,
		entries: List<MeshOverlayMesh>,
		sizes: MeshOverlaySizes,
		positionsById: Map<ElementOwner, FloatArray>,
		trianglesById: Map<ElementOwner, IntArray>,
		dotSpacingById: Map<ElementOwner, Float>,
	): DirectMeshOverlay? {
		if (entries.isEmpty()) {
			lastOverlay = null
			lastCage = null

			return null
		}

		val overlay = reusedOverlay(lastOverlay, MeshOverlayKind.Edit, selectMode, entries, sizes)
		lastOverlay = overlay
		val previousCage = lastCage

		if (previousCage != null && previousCage.overlay === overlay && samePositions(previousCage.positionsByOwner, positionsById)) {
			return previousCage
		}

		val cage = DirectMeshOverlay(overlay, positionsById, trianglesById, dotSpacingById)
		lastCage = cage

		return cage
	}

	/**
	 * A lattice's cage topology, kept while its grid size is the one it was built for.
	 *
	 * @param DeformerId    deformerId The warp.
	 * @param Deformer.Warp warp       The warp as the model holds it.
	 * @return CageTopology The topology.
	 */
	private fun topologyOf(deformerId: DeformerId, warp: Deformer.Warp): CageTopology {
		val cached = topologyById[deformerId]

		if (cached != null && cached.rows == warp.rows && cached.columns == warp.columns) {
			return cached
		}

		return cageTopologyOf(warp).also { topology -> topologyById[deformerId] = topology }
	}

	/**
	 * A lattice's cage positions at a drag's moved points and depth, kept while the drag hands over the same arrays.
	 * A drag that names no depth for it keeps the depth the lattice was last evaluated at.
	 *
	 * @param DeformerId    deformerId The warp.
	 * @param CageTopology  topology   Its topology.
	 * @param FloatArray?   world      The drag's world points for it, or null when the drag has not moved it.
	 * @param LatticeDepth? depth      The drag's depth for it, or null.
	 * @return CagePositions? The cage positions, or null when there is no drag for it (or one of another grid size).
	 */
	private fun livePositionsOf(deformerId: DeformerId, topology: CageTopology, world: FloatArray?, depth: LatticeDepth?): CagePositions? {
		if (world == null || world.size != topology.pointCount * 2) {
			liveById.remove(deformerId)

			return null
		}

		val shownDepth = depth ?: evaluatedById[deformerId]?.depth ?: LatticeDepth.Flat
		val cached = liveById[deformerId]

		if (cached != null && cached.world === world && cached.depth === shownDepth && cached.cage.size == topology.vertexCount * 2) {
			return cached
		}

		val positions = CagePositions(null, world, shownDepth, cagePositionsOf(world, topology), topology.layout.backFacingOf(world, shownDepth), pointSpacing(world, topology.layout.edgeEndpoints, topology.pointCount))
		liveById[deformerId] = positions

		return positions
	}

	/**
	 * A lattice's cage positions as [source]'s pose draws it with its lattices standing in for grid blends (at rest in
	 * Edit mode), kept while the source is the same and while the values are, so a commit or a pose change that leaves
	 * the lattice where it was re-uploads nothing.
	 *
	 * @param DeformerId                deformerId The warp.
	 * @param EvaluationSource          source     The model, pose, and lattices to read it off.
	 * @param Lazy<WarpLatticeResolver> resolver   The source's lattice resolver, baked on first use.
	 * @param CageTopology              topology   Its topology.
	 * @return CagePositions? The cage positions, or null when the pose does not draw the warp.
	 */
	private fun evaluatedPositionsOf(deformerId: DeformerId, source: EvaluationSource, resolver: Lazy<WarpLatticeResolver>, topology: CageTopology): CagePositions? {
		val cached = evaluatedById[deformerId]
		val fits = cached != null && cached.cage.size == topology.vertexCount * 2

		if (cached != null && fits && cached.source?.sameAs(source) == true) {
			return cached
		}

		val lattice = resolver.value.lattice(deformerId)
		val world = lattice?.world

		if (world == null || world.size != topology.pointCount * 2) {
			evaluatedById.remove(deformerId)

			return null
		}

		val depth = lattice.gridDepth
		// A depth-only change keeps the cage's arrays, so the renderer re-uploads nothing but the flags it marks.
		val positions =
			if (cached != null && fits && cached.world.contentEquals(world)) {
				val backFacing = if (latticeDepthsEqual(cached.depth, depth, topology.pointCount)) cached.backFacing else topology.layout.backFacingOf(cached.world, depth)
				CagePositions(source, cached.world, depth, cached.cage, backFacing, cached.dotSpacing)
			} else {
				CagePositions(source, world, depth, cagePositionsOf(world, topology), topology.layout.backFacingOf(world, depth), pointSpacing(world, topology.layout.edgeEndpoints, topology.pointCount))
			}
		evaluatedById[deformerId] = positions

		return positions
	}

	/**
	 * Whether two position maps hold the same arrays for the same owners, in the same order.
	 *
	 * @param Map<ElementOwner, FloatArray> previous The previous cage's positions.
	 * @param Map<ElementOwner, FloatArray> next     This call's.
	 * @return Boolean True when every array is the same instance.
	 */
	private fun samePositions(previous: Map<ElementOwner, FloatArray>, next: Map<ElementOwner, FloatArray>): Boolean =
		previous.size == next.size && previous.keys.zip(next.keys).all { (previousOwner, nextOwner) -> previousOwner == nextOwner && previous[previousOwner] === next[nextOwner] }
}

/**
 * Publishes the cage of the session's lattices, or of its bones, to [service] for as long as it runs, whenever the
 * derived value changes by identity, so a commit that leaves every lattice and bone where it was publishes nothing.
 * A session edits one kind of owner, so at most one of the two cages exists at a time.
 *
 * @param PuppetViewportService         service   The render service to publish to.
 * @param EditorSession                 session   The session to derive from.
 * @param Flow<MeshOverlaySizes>        sizes     The overlay sizes, re-emitted when the density changes.
 * @param Flow<CageDragPreview?>        drag      What an element drag previews on its lattices or bones, or null for none.
 * @param Flow<Map<ParameterId, Float>> shownPose The pose the viewport shows, a scrub's frames included (empty at
 *   rest).
 */
internal suspend fun publishLatticeCage(
	service: PuppetViewportService,
	session: EditorSession,
	sizes: Flow<MeshOverlaySizes>,
	drag: Flow<CageDragPreview?>,
	shownPose: Flow<Map<ParameterId, Float>>,
) {
	val producer = LatticeCageProducer()
	val boneProducer = BoneCageProducer()
	val shownForms = session.shownPendingDeformerForms
	combine(session.mode, session.meshSelection, session.meshPreviewSelection, session.model, sizes) { mode, committed, preview, model, cageSizes ->
		LatticeCageInputs(mode, preview ?: committed, model, cageSizes)
	}
		.combine(combine(drag, shownPose, shownForms) { live, pose, pending -> Triple(live, pose, pending) }) { inputs, (live, pose, pending) ->
			producer.produce(inputs.mode, inputs.selection, inputs.model, inputs.sizes, live, pose, pending)
				?: boneProducer.produce(inputs.mode, inputs.selection, inputs.model, inputs.sizes, live?.bones)
		}
		.distinctUntilChanged { previous, next -> previous === next }
		.collect { cage -> service.setEditDirectOverlay(cage) }
}

/**
 * One derive's session inputs, taken together so the derive never pairs one emission's selection with another's
 * model by accident of timing.
 *
 * @property EditorMode       mode      The editor mode.
 * @property MeshSelection    selection The selection to show: the brush preview when one is live.
 * @property PuppetModel      model     The model.
 * @property MeshOverlaySizes sizes     The overlay sizes.
 */
private class LatticeCageInputs(
	val mode: EditorMode,
	val selection: MeshSelection,
	val model: PuppetModel,
	val sizes: MeshOverlaySizes,
)