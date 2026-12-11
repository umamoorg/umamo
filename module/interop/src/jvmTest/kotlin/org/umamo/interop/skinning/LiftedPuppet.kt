package org.umamo.interop.skinning

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.withDerivedRenderRoot

/*
 * The probe's lifted skin as the model holds one, and a puppet with its chains merged into skinned drawables.  It is
 * test support: enough of a lift to run the shipped evaluator over real chains, with none of what an import has to
 * decide (the merged drawable's identity, the hidden original, a chain that fails a check).
 */

/**
 * The drawable a chain merges into: its root segment's id.
 *
 * @param SkinningChain chain The chain.
 * @return DrawableId The merged drawable's id.
 */
fun mergedDrawableIdOf(chain: SkinningChain): DrawableId = chain.segmentIds.first()

/**
 * A lifted skin as a model binding: one influence per segment, its members the merged vertices that segment held, in
 * merged order, each with the weight, the rest position, and the keyed offsets the segment gave it.
 *
 * @param LiftedSkin skin The lifted skin.
 * @return SkinBinding The binding.
 */
fun skinBindingOf(skin: LiftedSkin): SkinBinding =
	SkinBinding(
		skin.influences.indices.map { influenceIndex ->
			val deformerId = checkNotNull(skin.influences[influenceIndex]) { "segment ${skin.segmentIds[influenceIndex].raw} has no parent deformer to be an influence" }
			val members = (0 until skin.vertexCount).filter { vertexIndex -> skin.slotOf(vertexIndex, influenceIndex) >= 0 }

			SkinInfluence(
				deformerId = deformerId,
				vertices = members.toIntArray(),
				weights = FloatArray(members.size) { memberIndex -> skin.slotWeight[members[memberIndex] * 2 + skin.slotOf(members[memberIndex], influenceIndex)] },
				restPositions = gathered(skin.restByInfluence[influenceIndex], members),
				offsetGrid =
					skin.offsetsByInfluence[influenceIndex]?.let { grid ->
						KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(gathered(cell.form.positionDeltas, members))) })
					},
			)
		},
	)

/**
 * A puppet with each chain's segments replaced by one skinned drawable.
 *
 * The merged drawable stands where the chain's root segment stood and takes that segment's id, name, and
 * appearance, which the segments of a checked chain share.  It has no parent deformer and no keyforms of its own,
 * since its influences carry every vertex.  The chain's glues leave with its segments, and a mask that named a
 * segment names the merged drawable.
 *
 * @param PuppetModel puppet The imported puppet.
 * @param List<SkinningChain> chains The chains.
 * @param List<LiftedSkin> skins Each chain's lifted skin, in the same order.
 * @return PuppetModel The puppet with the chains merged.
 */
fun withChainsMerged(puppet: PuppetModel, chains: List<SkinningChain>, skins: List<LiftedSkin>): PuppetModel {
	val mergedIdBySegment = HashMap<DrawableId, DrawableId>()
	val skinByMergedId = HashMap<DrawableId, LiftedSkin>()

	for ((chainIndex, chain) in chains.withIndex()) {
		val mergedId = mergedDrawableIdOf(chain)
		skinByMergedId[mergedId] = skins[chainIndex]

		for (segmentId in chain.segmentIds) {
			mergedIdBySegment[segmentId] = mergedId
		}
	}

	/**
	 * Whether a drawable is a segment that leaves: any segment but its chain's root.
	 *
	 * @param DrawableId id The drawable.
	 * @return Boolean True when it leaves.
	 */
	fun leaves(id: DrawableId): Boolean = mergedIdBySegment[id]?.let { mergedId -> mergedId != id } ?: false

	/**
	 * A child list without the segments that leave.
	 *
	 * @param List<OrgChild> children The children.
	 * @return List<OrgChild> The kept children.
	 */
	fun kept(children: List<OrgChild>): List<OrgChild> = children.filterNot { child -> child is OrgChild.Drawable && leaves(child.id) }

	val drawables =
		puppet.drawables.filterNot { drawable -> leaves(drawable.id) }.map { drawable ->
			val masks = drawable.maskedBy.map { maskId -> mergedIdBySegment[maskId] ?: maskId }.distinct()
			val skin = skinByMergedId[drawable.id]

			if (skin == null) drawable.copy(maskedBy = masks) else mergedDrawable(drawable, masks, skin)
		}

	return puppet
		.copy(
			drawables = drawables,
			parts = puppet.parts.map { part -> part.copy(children = kept(part.children)) },
			rootChildren = kept(puppet.rootChildren),
			glues = puppet.glues.filterNot { glue -> glue.meshA in mergedIdBySegment || glue.meshB in mergedIdBySegment },
		).withDerivedRenderRoot()
}

/**
 * The merged drawable over a chain's root segment.
 *
 * @param Drawable root The root segment's drawable.
 * @param List<DrawableId> masks Its masks, with merged segments renamed.
 * @param LiftedSkin skin The chain's lifted skin.
 * @return Drawable The skinned drawable.
 */
private fun mergedDrawable(root: Drawable, masks: List<DrawableId>, skin: LiftedSkin): Drawable =
	root.copy(
		parentDeformerId = null,
		maskedBy = masks,
		mesh = DrawableMesh.withLocalEqualToCanvas(skin.canvasPositions, skin.uvs, skin.triangles),
		geometryGrid = null,
		blendShapes = emptyList(),
		skin = skinBindingOf(skin),
	)

/**
 * The values of the listed merged vertices, in list order.
 *
 * @param FloatArray values Per merged vertex, interleaved x, y.
 * @param List<Int> vertices The merged vertices to take.
 * @return FloatArray Their values, interleaved x, y.
 */
private fun gathered(values: FloatArray, vertices: List<Int>): FloatArray =
	FloatArray(vertices.size * 2) { componentIndex -> values[vertices[componentIndex / 2] * 2 + componentIndex % 2] }