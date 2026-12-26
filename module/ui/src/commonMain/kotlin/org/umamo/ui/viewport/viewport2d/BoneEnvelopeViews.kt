package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.EditorMode
import org.umamo.edit.property.withLength
import org.umamo.render.puppet.BoneEnvelopeRole
import org.umamo.render.puppet.BoneEnvelopeView
import org.umamo.render.puppet.DeformerRole
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.envelopeOrDefault
import org.umamo.ui.transform.captureBonePoses
import kotlin.math.hypot

/**
 * Works out which bones' envelopes the 2D viewport draws: in Edit mode those of the bones being edited, elsewhere the
 * selected bones'.  They draw while some area shows envelopes, and one whose sizes are being changed draws whatever the
 * areas show.
 *
 * Not thread-safe: one sequential derive owns it.
 */
internal class BoneEnvelopeViews {
	// The scale each bone rests at in one model, kept so a drag of its points measures it once.
	private var scaleModel: PuppetModel? = null
	private val restScaleById = HashMap<DeformerId, Float>()

	/**
	 * The envelopes to draw for one state.
	 *
	 * @param EditorMode                    mode           The editor mode.
	 * @param Map<DeformerId, DeformerRole> roles          The deformers drawn over the art, each in its role.
	 * @param List<DeformerId>              editedIds      The bones being edited.
	 * @param PuppetModel                   model          The model.
	 * @param Boolean                       showsEnvelopes Whether some area shows envelopes.
	 * @param CageDragPreview?              drag           What an edit in flight previews on the bones, or null for none.
	 * @return Map<DeformerId, BoneEnvelopeView> The envelopes, empty for none.
	 */
	fun viewsOf(
		mode: EditorMode,
		roles: Map<DeformerId, DeformerRole>,
		editedIds: List<DeformerId>,
		model: PuppetModel,
		showsEnvelopes: Boolean,
		drag: CageDragPreview?,
	): Map<DeformerId, BoneEnvelopeView> {
		val draggedSizes = drag?.envelopes.orEmpty()

		if (!showsEnvelopes && draggedSizes.isEmpty()) {
			return emptyMap()
		}

		val editing = mode == EditorMode.Edit
		val boneIds = if (editing) editedIds else roles.filterValues { role -> role != DeformerRole.Idle }.keys
		val views = LinkedHashMap<DeformerId, BoneEnvelopeView>()

		for (boneId in boneIds) {
			val bone = model.deformerById[boneId] as? Deformer.Rotation ?: continue
			val sizes = draggedSizes[boneId]
			val ends = drag?.bones?.get(boneId)

			if (sizes != null) {
				views[boneId] = BoneEnvelopeView(BoneEnvelopeRole.Dragged, sizes, ends)
			} else if (showsEnvelopes) {
				val role = if (editing) BoneEnvelopeRole.Edited else BoneEnvelopeRole.Shown
				views[boneId] = BoneEnvelopeView(role, ends?.let { moved -> envelopeBetween(model, bone, moved) }, ends)
			}
		}

		return views
	}

	/**
	 * The envelope a bone lands with when its head and tail are left where a drag has them: its length changes with
	 * them, and its envelope with its length.
	 *
	 * @param PuppetModel       model The model.
	 * @param Deformer.Rotation bone  The bone as the model holds it.
	 * @param FloatArray        ends  Its head, then tail, in world space.
	 * @return BoneEnvelope? The envelope, or null when the bone is drawn at no size.
	 */
	private fun envelopeBetween(model: PuppetModel, bone: Deformer.Rotation, ends: FloatArray): BoneEnvelope? {
		if (scaleModel !== model) {
			scaleModel = model
			restScaleById.clear()
		}

		val restScale = restScaleById.getOrPut(bone.id) { captureBonePoses(model, listOf(bone.id))[bone.id]?.drawnScale ?: 0f }

		return if (restScale > 0f) bone.withLength(hypot(ends[2] - ends[0], ends[3] - ends[1]) / restScale).envelopeOrDefault else null
	}
}