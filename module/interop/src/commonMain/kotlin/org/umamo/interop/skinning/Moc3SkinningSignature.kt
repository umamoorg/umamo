package org.umamo.interop.skinning

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.nearestBone
import org.umamo.runtime.model.partByDrawable
import kotlin.math.abs
import kotlin.math.hypot

/*
 * A MOC3 keeps no vertex UIDs: its glue pairs are vertex indices (docs/format/MOC3.md §5.6, sections 94
 * to 100).  A skinning glue is found in one by what the bake does keep of the Skinning command's shape
 * (docs/format/CMO3.md §3 Skinning Chains): copies at one rest position with one UV, weights that sum to 1,
 * and bones that run root to tip.
 *
 * An export also writes glue the command never does: from a mesh under the cut mesh's own parent, which may hang
 * from no bone, and between meshes under bones that stand side by side.  Such a glue is told from hand-placed glue
 * by the part its two meshes stand in, which the command names after the mesh it cut, and it is taken unless its
 * bones run tip to root.
 */

/**
 * The criteria a glue in a MOC3 puppet is tested against, each kept so a miss can say which failed.
 *
 * @property Glue    glue           The glue.
 * @property Boolean unity          Every pair's weights sum to 1.
 * @property Boolean coincident     Every pair's copies sit within the tolerance at rest, in canvas space.
 * @property Float   largestGap     The largest rest distance between a pair's copies.
 * @property Boolean sameUv         Every pair's copies have the same UV, bit for bit.
 * @property Boolean onePairPerCopy No copy is in two of the glue's pairs.
 * @property Boolean sameTexture    Both meshes sample one texture page.
 * @property Boolean rootToTip      The A mesh's bone is an ancestor of the B mesh's bone.
 * @property Boolean tipToRoot      The B mesh's bone is an ancestor of the A mesh's bone.
 * @property Boolean inSkinningPart Both meshes stand in one part named as the Skinning command names the part of
 *                                  a cut mesh's segments (CMO3 §3 Skinning Chains, "The part").
 * @property Int     carrierCopies  Copies their own mesh's triangles do not draw.
 */
class MocGlueSignature(
	val glue: Glue,
	val unity: Boolean,
	val coincident: Boolean,
	val largestGap: Float,
	val sameUv: Boolean,
	val onePairPerCopy: Boolean,
	val sameTexture: Boolean,
	val rootToTip: Boolean,
	val tipToRoot: Boolean,
	val inSkinningPart: Boolean,
	val carrierCopies: Int,
) {
	/** Whether the glue runs as a skinning glue does: root to tip, or any way but tip to root between meshes of one cut. */
	val runsFromTheRoot: Boolean get() = rootToTip || (inSkinningPart && !tipToRoot)

	/** Whether the glue has the whole signature. */
	val matches: Boolean get() = unity && coincident && sameUv && onePairPerCopy && sameTexture && runsFromTheRoot

	/** The criteria the glue fails, by name. */
	val failedCriteria: List<String>
		get() =
			listOfNotNull(
				"unity".takeIf { !unity },
				"coincident at rest".takeIf { !coincident },
				"same UV".takeIf { !sameUv },
				"one pair per copy".takeIf { !onePairPerCopy },
				"same texture".takeIf { !sameTexture },
				"root to tip".takeIf { !runsFromTheRoot },
			)
}

/**
 * A chain the signature finds in a MOC3.
 *
 * @property List<DrawableId> segmentIds        The segments, each glue's mesh A before its mesh B: root first.
 * @property List<Glue>       glues             The glues, each between two of the segments.
 * @property Int              mergedVertexCount The vertices once the copies are merged.
 */
class MocSkinningChain(val segmentIds: List<DrawableId>, val glues: List<Glue>, val mergedVertexCount: Int)

/**
 * Tests every glue of a MOC3 puppet against the signature.
 *
 * @param PuppetModel puppet    The puppet, its rest meshes in canvas space.
 * @param Float       tolerance How far apart, in canvas pixels, a pair's copies may sit at rest.
 * @return List<MocGlueSignature> One result per glue whose meshes resolve with geometry, in the puppet's order.
 */
fun mocGlueSignatures(puppet: PuppetModel, tolerance: Float): List<MocGlueSignature> {
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val partOf = puppet.partByDrawable()

	return puppet.glues.mapNotNull { glue ->
		val meshA = drawableById[glue.meshA] ?: return@mapNotNull null
		val meshB = drawableById[glue.meshB] ?: return@mapNotNull null
		signatureOf(glue, meshA, meshB, puppet, partOf, tolerance)
	}
}

/**
 * Tests one glue against the signature.
 *
 * @param Glue                     glue      The glue.
 * @param Drawable                 meshA     The A mesh.
 * @param Drawable                 meshB     The B mesh.
 * @param PuppetModel              puppet    The puppet.
 * @param Map<DrawableId, PartId?> partOf    The part each drawable stands in.
 * @param Float                    tolerance The rest distance a pair may span.
 * @return MocGlueSignature? The result, or null when a mesh has no geometry.
 */
private fun signatureOf(glue: Glue, meshA: Drawable, meshB: Drawable, puppet: PuppetModel, partOf: Map<DrawableId, PartId?>, tolerance: Float): MocGlueSignature? {
	val geometryA = meshA.mesh ?: return null
	val geometryB = meshB.mesh ?: return null
	val positionsA = geometryA.positions
	val positionsB = geometryB.positions
	val uvsA = geometryA.uvs
	val uvsB = geometryB.uvs
	val pairs = glue.pairs.filter { pair -> pair.indexA * 2 + 1 < positionsA.size && pair.indexB * 2 + 1 < positionsB.size }
	val gaps = pairs.map { pair -> hypot(positionsA[pair.indexA * 2] - positionsB[pair.indexB * 2], positionsA[pair.indexA * 2 + 1] - positionsB[pair.indexB * 2 + 1]) }
	val drawnA = geometryA.indices.toSet()
	val drawnB = geometryB.indices.toSet()
	val boneA = meshA.parentDeformerId?.let { parentId -> nearestBone(puppet, parentId) }
	val boneB = meshB.parentDeformerId?.let { parentId -> nearestBone(puppet, parentId) }
	val partA = partOf[meshA.id]

	return MocGlueSignature(
		glue = glue,
		unity = pairs.isNotEmpty() && pairs.all { pair -> abs(pair.weightA + pair.weightB - 1f) <= WEIGHT_SUM_SLACK },
		coincident = gaps.all { gap -> gap <= tolerance },
		largestGap = gaps.maxOrNull() ?: 0f,
		sameUv = pairs.all { pair -> sameVertex(uvsA, pair.indexA, uvsB, pair.indexB) },
		onePairPerCopy = pairs.distinctBy { pair -> pair.indexA }.size == pairs.size && pairs.distinctBy { pair -> pair.indexB }.size == pairs.size,
		sameTexture = meshA.texturePage == meshB.texturePage,
		rootToTip = boneA != null && boneB != null && puppet.deformerChain(boneB).drop(1).any { ancestor -> ancestor.id == boneA },
		tipToRoot = boneA != null && boneB != null && puppet.deformerChain(boneA).drop(1).any { ancestor -> ancestor.id == boneB },
		// CMO3 §3 Skinning Chains, "The part": the part's id is the cut mesh's id followed by `_Skinning`.
		inSkinningPart = partA != null && partA == partOf[meshB.id] && partA.raw.endsWith(SKINNING_PART_ID_SUFFIX) && partA.raw != SKINNING_PART_ID_SUFFIX,
		carrierCopies = pairs.count { pair -> pair.indexA !in drawnA } + pairs.count { pair -> pair.indexB !in drawnB },
	)
}

/**
 * Groups the glues that match the signature into chains, the way the CMO3 detector does.
 *
 * @param PuppetModel            puppet     The puppet.
 * @param List<MocGlueSignature> signatures The glue results.
 * @return List<MocSkinningChain> The chains: each group of meshes that matching glue joins.
 */
fun mocSkinningChains(puppet: PuppetModel, signatures: List<MocGlueSignature>): List<MocSkinningChain> {
	val vertexCountOf = puppet.drawables.associate { drawable -> drawable.id to (drawable.mesh?.vertexCount ?: 0) }
	val matching = signatures.filter { signature -> signature.matches }.map { signature -> signature.glue }

	return gluedGroups(matching) { glue -> glue.meshA to glue.meshB }.map { group ->
		val segmentIds = meshesInGlueOrder(group.map { glue -> glue.meshA to glue.meshB })

		MocSkinningChain(segmentIds, group, segmentIds.sumOf { mesh -> vertexCountOf.getValue(mesh) } - group.sumOf { glue -> glue.pairs.size })
	}
}