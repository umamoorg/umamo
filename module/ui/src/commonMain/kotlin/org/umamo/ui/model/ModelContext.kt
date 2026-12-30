package org.umamo.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.viewport.PuppetViewportService

/*
 * The open document as the panels see it: the composition locals and handle interfaces the host
 * provides (this file), the session-backed selection and mode handles (SessionEditorState.kt), and the
 * resolver from the session's atlas to page pixels (SessionAtlasPages.kt).  This package root imports
 * none of its subpackages: repack and thumbnails build on it, and artwork builds on repack.
 */

/**
 * The open document's runtime [PuppetModel], or null when nothing is open.
 *
 * Tracked rather than static so edits recompose only scopes that read it; use [documentIsOpen] to check
 * whether a document exists.  Compared by reference because the session publishes a new instance only on
 * change.
 */
val LocalPuppet = compositionLocalOf<PuppetModel?>(referentialEqualityPolicy()) { null }

/**
 * The open document's [EditorSession] for the composition, or null when nothing is open.  The session is
 * the single mutable owner of the document model, the editor state, and the undo history; mutation sites
 * call its API, while [LocalPuppet] is the read-only model projection panels display.
 *
 * One session for as long as the document is open, so this local changes when a document opens, closes,
 * or gives way to another, and at no edit.
 */
val LocalEditorSession = staticCompositionLocalOf<EditorSession?> { null }

/**
 * The render-sync handle for the composition, or null when no puppet renderer is present (no document,
 * or a platform without the offscreen service).  Preview pushes no-op when it is null - the UV editor
 * still edits, just without a live GPU preview.
 */
val LocalPuppetRenderSync = staticCompositionLocalOf<PuppetRenderSync?> { null }

/**
 * The platform render service for the composition, or null when no puppet renderer is present (no
 * document, or a platform without the offscreen engine).  The UV editor renders its underlay and owns
 * its camera through it, and shows the grid placeholder without one.
 */
val LocalPuppetViewportService = staticCompositionLocalOf<PuppetViewportService?> { null }

/**
 * The open document's decoded texture atlas pages ([SessionAtlasPages]), or null when nothing is open.
 * Changes only on repack or undo.
 */
val LocalPuppetTextures = staticCompositionLocalOf<PuppetTextures?> { null }

/**
 * The session's atlas-page resolver, or null when nothing is open (or the desync guard built a
 * fallback session).  The repack command reads it to pre-warm the page cache with the pages it
 * composed; everything else reads the resolved pages through [LocalPuppetTextures].
 */
val LocalSessionAtlasPages = staticCompositionLocalOf<SessionAtlasPages?> { null }

/**
 * The open document's pre-atlas source artwork, or null when nothing is open.  Formats without retained
 * source art (such as MOC3) provide an empty store so callers can distinguish them from no open document.
 * Rasters decode lazily, keeping this reference stable for the document's life.
 */
val LocalSourceArtRasters = staticCompositionLocalOf<SourceArtRasters?> { null }

/**
 * The drawable-thumbnail provider for the composition, or null when none is wired (e.g. no document open,
 * or a platform without the renderer).  The Outliner and Sources hover previews no-op when it is null.
 */
val LocalDrawableThumbnails = staticCompositionLocalOf<DrawableThumbnailProvider?> { null }

/**
 * The live-parameter handle for the composition, or null when no posable document is open.  The
 * Parameters space writes slider changes here; the host wires it to the renderer.
 */
val LocalLiveParams = staticCompositionLocalOf<LiveParamsHandle?> { null }

/**
 * The selection handle for the composition, or null when no document is open.  Panels read
 * `LocalSelection.current?.selection`; gesture sites call `set`.
 */
val LocalSelection = staticCompositionLocalOf<SelectionHandle?> { null }

/**
 * The editor-mode handle for the composition, or null when no document is open.  A null handle is
 * treated as [EditorMode.Object] by callers.
 */
val LocalEditorMode = staticCompositionLocalOf<EditorModeHandle?> { null }

/**
 * Whether a document is open, asked of the session rather than of [LocalPuppet] so a control that needs
 * only this does not run again on every edit.
 *
 * @return Boolean True when a document is open.
 */
@Composable
@ReadOnlyComposable
internal fun documentIsOpen(): Boolean = LocalEditorSession.current != null

/**
 * A thin, platform-neutral handle for streaming transient preview models to the puppet renderer,
 * mirroring [LiveParamsHandle]'s preview / commit split for model-shaped edits: [previewModel] pushes
 * an uncommitted model to the render thread every pointer frame, the gesture boundary commits through
 * the session as usual, and [resync] restores the committed model after a cancelled or torn-down gesture.
 *
 * The preview is published to the COMPOSITION as well as to the render thread, through [preview], so a
 * read-only surface that derives from the model moves with the gesture - a second UV area showing the
 * atlas page must move with the mesh the viewport beside it is moving.
 */
interface PuppetRenderSync {
	/**
	 * The uncommitted model a gesture is currently previewing, or null when none is in flight.
	 *
	 * Backed by Compose state so read-only surfaces follow the gesture without touching session history,
	 * dirty flags, or the committed model ([LocalPuppet]).
	 */
	val preview: State<PuppetModel?>

	/**
	 * Pushes an uncommitted preview model to the renderer (transient; no undo step).
	 *
	 * @param PuppetModel model The preview model to render.
	 */
	fun previewModel(model: PuppetModel)

	/**
	 * Previews deformers at pending forms at the pose (transient; no undo step), a warp's lattice or a bone's pivot,
	 * each standing in for its deformer's grid blend so the art follows - what a Pose-mode edit outside the viewport
	 * shows while it is in flight.  [resync] clears it.  A surface that cannot preview them ignores it.
	 *
	 * @param DeformerFormOverrides forms Each previewed deformer's form in its parent's space, before blend shapes.
	 */
	fun previewPose(forms: DeformerFormOverrides) {}

	/** Restores the renderer to the session's committed model and pending forms (a cancelled / torn-down gesture). */
	fun resync()
}

/**
 * A platform-neutral source of small art-mesh previews, mirroring [SelectionHandle] / [LiveParamsHandle],
 * for the Outliner's and the Sources space's hover cards.  A null provider (or a null result) means no
 * preview, so callers simply show nothing.
 */
interface DrawableThumbnailProvider {
	/**
	 * The cropped art preview for a drawable, or null when it is untextured, mesh-less, or unknown.
	 *
	 * @param DrawableId id The drawable to preview.
	 * @return ImageBitmap? The preview bitmap, or null when none is available.
	 */
	fun thumbnailFor(id: DrawableId): ImageBitmap?

	/**
	 * A combined preview of every art mesh under a part (its own drawables and those of its sub-parts),
	 * assembled in rest-pose model space so it reads like the part's art, or null when the part holds no
	 * textured drawable.
	 *
	 * @param PartId id The part to preview.
	 * @return ImageBitmap? The composited preview, or null when the part has no previewable art.
	 */
	fun partThumbnailFor(id: PartId): ImageBitmap?
}

/**
 * A thin, platform-neutral handle for reading and writing live parameter values (the pose) from common
 * UI (the Parameters sliders) without `:ui` knowing how the value reaches the render thread or how it is
 * recorded for undo.  Scrubbing is a two-phase gesture: [preview] streams the in-progress value to the
 * renderer every frame with no undo step, and [commit] records one undo step at the gesture boundary.
 *
 * Both writes are refused while Edit mode pins the pose; callers that also display the value must check
 * pinning themselves.
 */
interface LiveParamsHandle {
	/** The current parameter values (parameter id → value). */
	val values: Map<ParameterId, Float>

	/**
	 * The same values as Compose state so readers recompose during scrubs.  Kept separate from [values] so
	 * one-shot readers do not subscribe to per-frame updates.
	 */
	val observedValues: Map<ParameterId, Float>

	/**
	 * The forms a running viewport gesture previews, read as Compose state like [observedValues]: a warp's lattice
	 * or a bone's pivot standing in for its keys while a drag moves it.  Empty with no gesture running.
	 */
	val observedFormPreview: DeformerFormOverrides

	/**
	 * Where a running Object-mode gesture has each drawable it moves whole, read as Compose state like
	 * [observedValues]: the drawable's points in world space, interleaved x, z.  Empty with no gesture running.
	 */
	val observedDrawablePreview: Map<DrawableId, FloatArray>

	/**
	 * Whether a gesture is part way through moving a parameter, so [values] shows a pose the session has not recorded.
	 * A plain read, not Compose state, and false while the pose is pinned.
	 */
	val isPreviewing: Boolean

	/**
	 * Previews one parameter's live value toward the renderer without recording an undo step.  Called every
	 * frame of a scrub gesture; the matching [commit] records the single step on release.
	 *
	 * @param ParameterId id    The parameter to set.
	 * @param Float       value The new value.
	 */
	fun preview(id: ParameterId, value: Float)

	/**
	 * Records the current values of [changedIds] as one undo step, ending a scrub gesture.  The step is labelled by
	 * them and holds nothing else: what another gesture is previewing stays a preview until that one commits.
	 *
	 * @param Set<ParameterId> changedIds The parameters this gesture moved.
	 */
	fun commit(changedIds: Set<ParameterId>)
}

/**
 * A thin, platform-neutral handle for reading and writing the current object-mode [Selection] from
 * common UI, mirroring [LiveParamsHandle].  The Outliner and viewport write gestures through it; the
 * Properties panel and the highlight bridge read it.  [SessionEditorState] backs it with the session.
 */
interface SelectionHandle {
	/** The current selection. */
	val selection: Selection

	/**
	 * Replaces the current selection.
	 *
	 * @param Selection selection The new selection.
	 */
	fun set(selection: Selection)

	/**
	 * The item the one-item panels show (see [shownTargetOf]).  This default knows no item made active
	 * before the current selection; the session-backed handle remembers one across a deselect.
	 *
	 * @param PuppetModel model The open document's model.
	 * @return SelectionTarget? The item to show, or null when there is none.
	 */
	fun shownTarget(model: PuppetModel): SelectionTarget? = shownTargetOf(selection, null, model)
}

/**
 * A platform-neutral handle for reading and setting the current [EditorMode], mirroring
 * [SelectionHandle].  The mode commands write it; the viewport pick router and the Properties panel read
 * it.
 */
interface EditorModeHandle {
	/** The current editor mode. */
	val mode: EditorMode

	/**
	 * Sets the editor mode.
	 *
	 * @param EditorMode mode The new mode.
	 */
	fun set(mode: EditorMode)

	/**
	 * Toggles Edit mode: enters it, or leaves it for the mode it was entered from (Blender's Tab).
	 */
	fun toggleEdit()

	/**
	 * Toggles Pose mode: enters it, or leaves it for Object mode.
	 */
	fun togglePose()
}