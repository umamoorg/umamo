package org.umamo.ui.properties

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.model.PuppetRenderSync
import org.umamo.ui.viewport.LiveMeshPreview
import org.umamo.ui.viewport.LocalLiveMeshPreview

/**
 * A property field's scrub, carried to the renderer while it is in flight: each drag frame's model is
 * pushed as a transient preview, and the release commits once and hands the renderer back to the session.
 *
 * The session never sees a preview frame, so a whole scrub stays one undo step - the same split the
 * modal transforms use.  The preview rides PuppetRenderSync, the seam the UV editor's modal gestures
 * stream through, so every 2D area follows the drag.
 *
 * Only a scrub that previewed resyncs.  A chevron step or a typed entry commits without previewing, and
 * resyncing for it would stomp whatever another surface happened to be previewing.
 *
 * A frame is a model for most fields.  A warp or a bone moved whole or posed is a form shown in place of its keys
 * instead, its lattice or its pivot: that shows over an unkeyed pose the deformer holds itself, where a pushed
 * model's keys would stay hidden under it until the commit gave the pose up.  A bone's rest edit is a head and a tail
 * on the Edit cage alone, since editing a rest moves no art, and a bone's envelope is an outline alone.
 *
 * @param Function renderSync  The composition's current render-sync handle, read at each use (null with no
 *   renderer, which leaves the field committing on release alone).
 * @param Function livePreview The window's live mesh preview, read at each use, which carries a bone's rest points to
 *   the Edit cage and its envelope to the viewport; null outside a shell.
 */
internal class FieldScrubPreview(
	private val renderSync: () -> PuppetRenderSync?,
	private val livePreview: () -> LiveMeshPreview? = { null },
) {
	private var previewing = false
	private var showingBones = false
	private var showingEnvelope = false

	/**
	 * Shows [model] in the renderer as the scrub's current frame.  A null model - the value the field is on
	 * would change nothing - puts the committed model back instead.
	 *
	 * @param PuppetModel? model The model the scrub's value would commit, or null when it would commit nothing.
	 */
	fun preview(model: PuppetModel?) {
		if (model == null) {
			end()

			return
		}

		val sync = renderSync() ?: return
		previewing = true
		sync.previewModel(model)
	}

	/**
	 * Shows [forms] in place of their deformers' keys as the scrub's current frame: a warp's lattice or a bone's
	 * pivot, the art under it following.  Null forms - the value the field is on would change nothing - put back
	 * what is committed instead.
	 *
	 * @param DeformerFormOverrides? forms The forms the scrub's value would show, or null when it would change nothing.
	 */
	fun previewPose(forms: DeformerFormOverrides?) {
		if (forms == null) {
			end()

			return
		}

		val sync = renderSync() ?: return
		previewing = true
		sync.previewPose(forms)
	}

	/**
	 * Shows bones' rest points on the Edit cage as the scrub's current frame.
	 *
	 * @param Map<DeformerId, FloatArray> world Each bone's head, then tail, in world space.
	 */
	fun previewBones(world: Map<DeformerId, FloatArray>) {
		val preview = livePreview() ?: return
		showingBones = true
		preview.showBones(world)
	}

	/**
	 * Shows a bone's envelope at [sizes] as the scrub's current frame, whether or not the viewport shows envelopes.
	 *
	 * @param DeformerId   boneId The bone.
	 * @param BoneEnvelope sizes  The sizes, in the bone's own space.
	 */
	fun previewEnvelope(boneId: DeformerId, sizes: BoneEnvelope) {
		val preview = livePreview() ?: return
		showingEnvelope = true
		preview.envelopeByBone = mapOf(boneId to sizes)
	}

	/**
	 * Commits the field's value through [write], then ends the preview.  The write goes first, so the
	 * resync hands the renderer the NEW committed model rather than flashing back to the one the scrub
	 * started from; a refused or no-op write leaves the committed model as it was, which the resync restores.
	 *
	 * @param Function write The session write the field's value commits (one undo step).
	 */
	fun commit(write: () -> Unit) {
		write()
		end()
	}

	/**
	 * Ends the preview, returning the renderer to the session's committed model, the cage to its committed bones, and
	 * the envelope to its committed sizes, each only if this scrub moved it.
	 */
	fun end() {
		if (showingBones) {
			showingBones = false
			livePreview()?.clearBones()
		}

		if (showingEnvelope) {
			showingEnvelope = false
			livePreview()?.envelopeByBone = null
		}

		if (!previewing) {
			return
		}

		previewing = false
		renderSync()?.resync()
	}
}

/**
 * Remembers a [FieldScrubPreview] for one property row, ended whenever its scrub can no longer commit.
 *
 * Two ways a scrub stops without a release: the row leaves the composition mid-drag (the selection
 * changed, the area switched space), and the field turns disabled mid-drag (NumberField drops its draft
 * without committing, as when Edit mode is left on a posed rig).  Either way the preview it left must go,
 * or the renderer would keep showing an edit that never happened.
 *
 * @param Boolean enabled Whether the row's fields accept input.
 * @return FieldScrubPreview The row's scrub preview.
 */
@Composable
internal fun rememberFieldScrubPreview(enabled: Boolean): FieldScrubPreview {
	val renderSync = rememberUpdatedState(LocalPuppetRenderSync.current)
	val livePreview = rememberUpdatedState(LocalLiveMeshPreview.current)
	val scrub = remember { FieldScrubPreview({ renderSync.value }, { livePreview.value }) }
	DisposableEffect(scrub) {
		onDispose {
			scrub.end()
		}
	}
	LaunchedEffect(scrub, enabled) {
		if (!enabled) {
			scrub.end()
		}
	}

	return scrub
}