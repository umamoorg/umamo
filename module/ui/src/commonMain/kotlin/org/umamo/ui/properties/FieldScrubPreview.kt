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
 * Transient viewport preview for a property field scrub; release commits once as a single undo step.
 *
 * @param Function renderSync  The composition's current render-sync handle, read at each use, or null with no renderer.
 * @param Function livePreview The window's live mesh preview, read at each use, or null outside a shell.
 */
internal class FieldScrubPreview(
	private val renderSync: () -> PuppetRenderSync?,
	private val livePreview: () -> LiveMeshPreview? = { null },
) {
	private var previewing = false
	private var showingBones = false
	private var showingEnvelope = false

	/**
	 * Shows [model] as the scrub's current frame, or ends the preview when null.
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
	 * Shows [forms] as the scrub's current frame, or ends the preview when null.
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
		// A form shows over an unkeyed pose the deformer holds itself.  The keys of a pushed model would stay hidden under
		// that pose until the commit gives it up.
		sync.previewPose(forms)
	}

	/**
	 * Shows bones' rest points on the Edit cage as the scrub's current frame.  Editing a rest moves no art.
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
	 * Commits the field's value through [write], then ends the preview so the renderer resyncs to the new model.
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

		// Only a scrub that pushed a frame resyncs.  A chevron step or a typed entry commits without previewing, and a
		// resync for it would stomp whatever another surface is previewing.
		if (!previewing) {
			return
		}

		previewing = false
		renderSync()?.resync()
	}
}

/**
 * Remembers a [FieldScrubPreview] for one property row, ending it on dispose or when [enabled] turns false.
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