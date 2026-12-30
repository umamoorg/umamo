package org.umamo.ui.viewport.viewport2d

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.VertexGroupState
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.visibleDrawableIds
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.gizmo.EditMeshOverlayProducer

/*
 * The 2D viewport's mesh overlay: the session's derive (gizmo/EditMeshOverlayProducer.kt) published to the
 * render service, which draws it over the art from the art's own deformed positions - the Edit cage, the
 * weights of its meshes' active vertex groups and the marks where an export would take weight from them, each while
 * some 2D area shows it, and the wireframe of the shown meshes (those outside the edit, or every one in Object mode)
 * while some 2D area shows that.
 */

/**
 * Publishes the mesh overlay to [service] for as long as it runs, whenever the derived value changes by identity,
 * so a Grab's confirm, which commits positions only, publishes nothing.  The wireframe covers the drawables the
 * renderer is handed to draw, so hidden parts stay hidden.
 *
 * The derive runs on [deriveDispatcher], one input at a time with the latest winning (a selection over a
 * whole large rig costs about a tenth of a second), and the publish lands back on the caller's dispatcher.
 *
 * @param PuppetViewportService  service          The render service to publish to.
 * @param EditorSession          session          The session to derive from.
 * @param Flow<MeshOverlaySizes> sizes            The overlay sizes, re-emitted when the density changes.
 * @param OverlayDemand          demand           Which overlays any 2D area shows.
 * @param Flow<PuppetModel?>     previewedModel   The model an edit in flight is previewing, whose weights and their marks
 *                                                show before the edit lands, or null while there is none.
 * @param CoroutineDispatcher    deriveDispatcher Where the derive runs.
 */
internal suspend fun publishMeshOverlay(
	service: PuppetViewportService,
	session: EditorSession,
	sizes: Flow<MeshOverlaySizes>,
	demand: OverlayDemand,
	previewedModel: Flow<PuppetModel?> = flowOf(null),
	deriveDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
	val producer = EditMeshOverlayProducer()
	val shownModels = session.model.map { model -> ShownModel(model) }
	// While no area shows the weights the groups are left out, so changing the active group then derives nothing, and
	// while none shows what an export would take from them either, neither does a preview.
	val shownWeights =
		combine(demand.wanted(OverlayToggle.Weights), demand.wanted(OverlayToggle.WeightWarnings), session.vertexGroups, previewedModel) { showsWeights, marksLoss, vertexGroups, previewed ->
			ShownWeights(vertexGroups.takeIf { showsWeights }, marksLoss, previewed.takeIf { showsWeights || marksLoss })
		}
			.distinctUntilChanged { previous, next -> previous.vertexGroups == next.vertexGroups && previous.marksLoss == next.marksLoss && previous.previewed === next.previewed }
	val optionalParts = combine(demand.wanted(OverlayToggle.Wireframe), shownWeights) { wireframe, weights -> OptionalOverlayParts(wireframe, weights) }
	combine(session.mode, session.meshSelection, session.meshPreviewSelection, shownModels, sizes) { mode, committed, preview, shown, overlaySizes ->
		MeshOverlayInputs(mode, preview ?: committed, shown, overlaySizes)
	}
		.combine(optionalParts) { inputs, parts -> inputs to parts }
		.conflate()
		.map { (inputs, parts) ->
			producer.produce(
				inputs.mode,
				inputs.selection,
				inputs.shown.model,
				inputs.sizes,
				wireframeOver = if (parts.wireframe) inputs.shown.shownIds else null,
				vertexGroups = parts.weights.vertexGroups,
				previewed = parts.weights.previewed,
				marksLoss = parts.weights.marksLoss,
			)
		}
		.flowOn(deriveDispatcher)
		.conflate()
		.distinctUntilChanged { previous, next -> previous === next }
		.collect { overlay -> service.setMeshOverlay(overlay) }
}

/**
 * One model with its shown drawables, walked at most once and only once some area asks for the wireframe:
 * the set depends on the model alone, where a derive runs for every selection, preview, and size change
 * besides.  One derive at a time reads it, so the walk needs no lock.
 *
 * @property PuppetModel model The model.
 */
private class ShownModel(val model: PuppetModel) {
	/** The drawables the renderer is handed to draw, which the wireframe covers. */
	val shownIds: Set<DrawableId> by lazy(LazyThreadSafetyMode.NONE) { model.visibleDrawableIds() }
}

/**
 * What of the weights some area shows, and what it is read from.
 *
 * @property Map<DrawableId, VertexGroupState>? vertexGroups The session's vertex group states while the weights are shown,
 *                                                           or null.
 * @property Boolean                            marksLoss    Whether the marks of what an export would take from the weights
 *                                                           are shown.
 * @property PuppetModel?                       previewed    The model an edit in flight is previewing while either is shown,
 *                                                           or null.
 */
private class ShownWeights(
	val vertexGroups: Map<DrawableId, VertexGroupState>?,
	val marksLoss: Boolean,
	val previewed: PuppetModel?,
)

/**
 * The parts of the overlay that are derived only while some area shows them.
 *
 * @property Boolean      wireframe Whether the wireframe is shown.
 * @property ShownWeights weights   What of the weights is shown.
 */
private class OptionalOverlayParts(
	val wireframe: Boolean,
	val weights: ShownWeights,
)

/**
 * One derive's inputs, taken together so the derive never pairs one emission's selection with another's
 * model by accident of timing.
 *
 * @property EditorMode       mode      The editor mode.
 * @property MeshSelection    selection The selection to show: the brush preview when one is live.
 * @property ShownModel       shown     The model, with its shown drawables.
 * @property MeshOverlaySizes sizes     The overlay sizes.
 */
private class MeshOverlayInputs(
	val mode: EditorMode,
	val selection: MeshSelection,
	val shown: ShownModel,
	val sizes: MeshOverlaySizes,
)