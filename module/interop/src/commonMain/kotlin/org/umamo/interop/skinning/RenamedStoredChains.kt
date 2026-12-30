package org.umamo.interop.skinning

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode

/*
 * A lifted puppet does not hold its chains' segments or the parts the lift took out, so a session is free to give
 * their ids to something new: a duplicate counts up from its source's id straight into them.  The file's objects
 * keep being the chain's, so it is they that take another id, before anything is written back onto them.
 */

/**
 * A file's chains with every id the session has given to something else taken off them.
 *
 * @property StoredChains                chains      The file's chains, under ids the session does not use.
 * @property Map<DrawableId, DrawableId> drawableIds Each segment renamed: the id the file has it under, and its new one.
 * @property Map<PartId, PartId>         partIds     Each part renamed, likewise.
 */
internal class RenamedStoredChains(val chains: StoredChains, val drawableIds: Map<DrawableId, DrawableId>, val partIds: Map<PartId, PartId>)

/**
 * Renames each segment and each taken-out part of the file's chains whose id the session holds for something else,
 * counting up from the id to the next one neither the session nor the file holds.
 *
 * @param PuppetModel  session The session's puppet.
 * @param StoredChains stored  The file the session's skins were lifted from.
 * @return RenamedStoredChains The file's chains as they are written back onto, and what was renamed; the chains as
 *                             given when the session took no id.
 */
internal fun withTakenIdsRenamed(session: PuppetModel, stored: StoredChains): RenamedStoredChains {
	val sessionDrawableIds = session.drawables.mapTo(HashSet()) { drawable -> drawable.id }
	val sessionPartIds = session.parts.mapTo(HashSet()) { part -> part.id }
	val heldDrawableIds = stored.stored.drawables.mapTo(HashSet(sessionDrawableIds)) { drawable -> drawable.id }
	val heldPartIds = stored.stored.parts.mapTo(HashSet(sessionPartIds)) { part -> part.id }
	val drawableIds = LinkedHashMap<DrawableId, DrawableId>()
	val partIds = LinkedHashMap<PartId, PartId>()

	for (chain in stored.chains) {
		for (segmentId in chain.segmentIds) {
			// A chain with no hidden mesh is lifted under its first segment's id, which is then the chain's own.
			if (segmentId in sessionDrawableIds && segmentId != chain.drawableId) {
				drawableIds[segmentId] = DrawableId(nextNumberedId(segmentId.raw) { candidate -> DrawableId(candidate) in heldDrawableIds }).also(heldDrawableIds::add)
			}
		}

		val removedPartId = chain.removedPartId

		if (removedPartId != null && removedPartId in sessionPartIds) {
			partIds[removedPartId] = PartId(nextNumberedId(removedPartId.raw) { candidate -> PartId(candidate) in heldPartIds }).also(heldPartIds::add)
		}
	}

	if (drawableIds.isEmpty() && partIds.isEmpty()) {
		return RenamedStoredChains(stored, emptyMap(), emptyMap())
	}

	val chains =
		stored.chains.map { chain ->
			LiftedChain(
				drawableId = chain.drawableId,
				segmentIds = chain.segmentIds.map { segmentId -> drawableIds[segmentId] ?: segmentId },
				segmentVertices = chain.segmentVertices,
				originalId = chain.originalId,
				removedPartId = chain.removedPartId?.let { partId -> partIds[partId] ?: partId },
				refiledDeformerIds = chain.refiledDeformerIds,
				childLists = chain.childLists.mapTo(LinkedHashSet()) { partId -> partIds[partId] ?: partId },
			)
		}

	// The lifted puppet holds none of the renamed ids: that is what left them free to take.
	return RenamedStoredChains(StoredChains(stored.stored.withIdsRenamed(drawableIds, partIds), stored.lifted, chains), drawableIds, partIds)
}

/**
 * This puppet with drawables and parts under other ids, everywhere they are named.
 *
 * @param Map<DrawableId, DrawableId> drawableIds The drawables to rename, old id to new.
 * @param Map<PartId, PartId>         partIds     The parts to rename, old id to new.
 * @return PuppetModel The puppet.
 */
private fun PuppetModel.withIdsRenamed(drawableIds: Map<DrawableId, DrawableId>, partIds: Map<PartId, PartId>): PuppetModel {
	/**
	 * A drawable's id after the rename.
	 *
	 * @param DrawableId id The id.
	 * @return DrawableId The new id, or the same one.
	 */
	fun renamed(id: DrawableId): DrawableId = drawableIds[id] ?: id

	/**
	 * A part's id after the rename.
	 *
	 * @param PartId id The id.
	 * @return PartId The new id, or the same one.
	 */
	fun renamed(id: PartId): PartId = partIds[id] ?: id

	/**
	 * A child list after the rename.
	 *
	 * @param List<OrgChild> children The list.
	 * @return List<OrgChild> The list, its entries under their new ids.
	 */
	fun renamed(children: List<OrgChild>): List<OrgChild> =
		children.map { child ->
			when (child) {
				is OrgChild.Drawable -> OrgChild.Drawable(renamed(child.id))
				is OrgChild.Part -> OrgChild.Part(renamed(child.id))
			}
		}

	/**
	 * A render group after the rename, with the groups under it.
	 *
	 * @param RenderGroup group The group.
	 * @return RenderGroup The group, its nodes and masks under their new ids.
	 */
	fun renamed(group: RenderGroup): RenderGroup =
		group.copy(
			partId = group.partId?.let(::renamed),
			children =
				group.children.map<RenderNode, RenderNode> { node ->
					when (node) {
						is RenderDrawable -> RenderDrawable(renamed(node.id))
						is RenderGroup -> renamed(node)
					}
				},
			composite =
				group.composite?.let { composite ->
					composite.copy(
						maskedBy = composite.maskedBy.map(::renamed),
						maskedByParts = composite.maskedByParts.map(::renamed),
					)
				},
		)

	return copy(
		drawables =
			drawables.map { drawable ->
				drawable.copy(
					id = renamed(drawable.id),
					maskedBy = drawable.maskedBy.map(::renamed),
					textureSourceId = drawable.textureSourceId?.let(::renamed),
				)
			},
		parts =
			parts.map { part ->
				part.copy(
					id = renamed(part.id),
					children = renamed(part.children),
					composite =
						part.composite.copy(
							maskedBy = part.composite.maskedBy.map(::renamed),
							maskedByParts = part.composite.maskedByParts.map(::renamed),
						),
				)
			},
		deformers = deformers.map { deformer -> deformer.partId?.let { partId -> if (partId in partIds) deformer.filedUnder(renamed(partId)) else deformer } ?: deformer },
		rootChildren = renamed(rootChildren),
		rootPartId = rootPartId?.let(::renamed),
		glues = glues.map { glue -> if (glue.meshA in drawableIds || glue.meshB in drawableIds) Glue(renamed(glue.meshA), renamed(glue.meshB), glue.pairs, glue.channelGrids, glue.intensity, glue.id) else glue },
		renderRoot = renamed(renderRoot),
	)
}