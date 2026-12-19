package org.umamo.interop.skinning

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import kotlin.math.abs
import kotlin.math.hypot

/*
 * A MOC3 keeps no vertex UIDs: its glue pairs are vertex indices (docs/format/MOC3.md §5.6, sections 94
 * to 100).  A skinning glue is found in one by what the bake does keep of the Skinning command's shape
 * (docs/format/CMO3.md §3 Skinning Chains): copies at one rest position with one UV, weights that sum to 1
 * on the 1/24 grid, and bones that run root to tip.
 */

/**
 * The criteria a glue in a MOC3 puppet is tested against, each kept so a miss can say which failed.
 *
 * @property Glue glue The glue.
 * @property Boolean unity Every pair's weights sum to 1.
 * @property Boolean onGrid Every weight is a multiple of 1/24.
 * @property Boolean coincident Every pair's copies sit within the tolerance at rest, in canvas space.
 * @property Float largestGap The largest rest distance between a pair's copies.
 * @property Boolean sameUv Every pair's copies have the same UV, bit for bit.
 * @property Boolean onePairPerCopy No copy is in two of the glue's pairs.
 * @property Boolean sameTexture Both meshes sample one texture page.
 * @property Boolean rootToTip The A mesh's bone is an ancestor of the B mesh's bone.
 * @property Int carrierCopies Copies their own mesh's triangles do not draw.
 */
class MocGlueSignature(
	val glue: Glue,
	val unity: Boolean,
	val onGrid: Boolean,
	val coincident: Boolean,
	val largestGap: Float,
	val sameUv: Boolean,
	val onePairPerCopy: Boolean,
	val sameTexture: Boolean,
	val rootToTip: Boolean,
	val carrierCopies: Int,
) {
	/** Whether the glue has the whole signature. */
	val matches: Boolean get() = unity && onGrid && coincident && sameUv && onePairPerCopy && sameTexture && rootToTip

	/** The criteria the glue fails, by name. */
	val failedCriteria: List<String>
		get() =
			listOfNotNull(
				"unity".takeIf { !unity },
				"1/24 grid".takeIf { !onGrid },
				"coincident at rest".takeIf { !coincident },
				"same UV".takeIf { !sameUv },
				"one pair per copy".takeIf { !onePairPerCopy },
				"same texture".takeIf { !sameTexture },
				"root to tip".takeIf { !rootToTip },
			)
}

/**
 * A chain the signature finds in a MOC3.
 *
 * @property List<DrawableId> segmentIds The segments, root first.
 * @property List<Glue> glues Glue k welds segment k to segment k + 1.
 * @property Int mergedVertexCount The vertices once the copies are merged.
 */
class MocSkinningChain(val segmentIds: List<DrawableId>, val glues: List<Glue>, val mergedVertexCount: Int)

/**
 * Tests every glue of a MOC3 puppet against the signature.
 *
 * @param PuppetModel puppet The puppet, its rest meshes in canvas space.
 * @param Float tolerance How far apart, in canvas pixels, a pair's copies may sit at rest.
 * @return List<MocGlueSignature> One result per glue whose meshes resolve with geometry, in the puppet's order.
 */
fun mocGlueSignatures(puppet: PuppetModel, tolerance: Float): List<MocGlueSignature> {
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }

	return puppet.glues.mapNotNull { glue ->
		val meshA = drawableById[glue.meshA] ?: return@mapNotNull null
		val meshB = drawableById[glue.meshB] ?: return@mapNotNull null
		signatureOf(glue, meshA, meshB, puppet, tolerance)
	}
}

/**
 * Tests one glue against the signature.
 *
 * @param Glue glue The glue.
 * @param Drawable meshA The A mesh.
 * @param Drawable meshB The B mesh.
 * @param PuppetModel puppet The puppet.
 * @param Float tolerance The rest distance a pair may span.
 * @return MocGlueSignature? The result, or null when a mesh has no geometry.
 */
private fun signatureOf(glue: Glue, meshA: Drawable, meshB: Drawable, puppet: PuppetModel, tolerance: Float): MocGlueSignature? {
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

	return MocGlueSignature(
		glue = glue,
		unity = pairs.isNotEmpty() && pairs.all { pair -> abs(pair.weightA + pair.weightB - 1f) <= WEIGHT_SUM_SLACK },
		onGrid = pairs.all { pair -> isOnWeightGrid(pair.weightA) && isOnWeightGrid(pair.weightB) },
		coincident = gaps.all { gap -> gap <= tolerance },
		largestGap = gaps.maxOrNull() ?: 0f,
		sameUv = pairs.all { pair -> sameVertex(uvsA, pair.indexA, uvsB, pair.indexB) },
		onePairPerCopy = pairs.distinctBy { pair -> pair.indexA }.size == pairs.size && pairs.distinctBy { pair -> pair.indexB }.size == pairs.size,
		sameTexture = meshA.texturePage == meshB.texturePage,
		rootToTip = boneA != null && boneB != null && puppet.deformerChain(boneB).drop(1).any { ancestor -> ancestor.id == boneA },
		carrierCopies = pairs.count { pair -> pair.indexA !in drawnA } + pairs.count { pair -> pair.indexB !in drawnB },
	)
}

/**
 * Groups the glues that match the signature into chains, the way the CMO3 detector does.
 *
 * @param PuppetModel puppet The puppet.
 * @param List<MocGlueSignature> signatures The glue results.
 * @return List<MocSkinningChain> The chains; a group that is not one directed path is left out.
 */
fun mocSkinningChains(puppet: PuppetModel, signatures: List<MocGlueSignature>): List<MocSkinningChain> {
	val vertexCountOf = puppet.drawables.associate { drawable -> drawable.id to (drawable.mesh?.vertexCount ?: 0) }
	val matching = signatures.filter { signature -> signature.matches }.map { signature -> signature.glue }
	val outgoing = matching.groupBy { glue -> glue.meshA }
	val incoming = matching.groupBy { glue -> glue.meshB }
	val roots = matching.map { glue -> glue.meshA }.filter { mesh -> mesh !in incoming }.distinct()
	val chains = ArrayList<MocSkinningChain>()

	for (root in roots) {
		val segments = arrayListOf(root)
		val glues = ArrayList<Glue>()

		while (true) {
			val next = outgoing[segments.last()]?.singleOrNull() ?: break

			if (next.meshB in segments) {
				break
			}

			glues.add(next)
			segments.add(next.meshB)
		}

		val isPath = segments.all { mesh -> (outgoing[mesh]?.size ?: 0) <= 1 && (incoming[mesh]?.size ?: 0) <= 1 }

		if (isPath && glues.isNotEmpty()) {
			chains.add(MocSkinningChain(segments, glues, segments.sumOf { mesh -> vertexCountOf.getValue(mesh) } - glues.sumOf { glue -> glue.pairs.size }))
		}
	}

	return chains
}