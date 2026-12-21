package org.umamo.interop.skinning

import org.umamo.runtime.model.PuppetModel

/*
 * A MOC3's skinning chains handed to the lift.  A bake holds each chain as the editor wrote it, segments welded by
 * glue, with no vertex UIDs and usually no hidden original, so the chains are found by the signature and every one
 * lifts as its first segment.
 */

/**
 * How far apart, in canvas pixels, the two copies of a baked pair may rest and still be one vertex.
 *
 * MOC3 §5.6: a bake stores each copy in its own deformer's space, so two copies of one vertex round apart.  The
 * corpus's widest pair rests 0.059 px apart, and its hand-placed glue is told apart by its weights and its bones,
 * not by this distance.
 */
const val MOC_SKINNING_REST_TOLERANCE: Float = 0.1f

/**
 * The puppet's skinning chains as the lift reads them, found by the signature.
 *
 * The signature has already held each glue to unit weights, copies at one place with one UV, and bones that run root
 * to tip, or any way but tip to root in a part named for a cut mesh.  Each chain also carries what the rest of a CMO3
 * chain's checks find against it where they can be asked of a bake: every glue welds fully, and the segments agree on
 * what one drawable holds once.
 *
 * @param PuppetModel puppet        A MOC3 import whose rest meshes are in canvas space.
 * @param Float       restTolerance How far apart, in canvas pixels, a pair's two copies may rest.
 * @return List<SegmentChain> One chain per group of meshes that signature glue joins, none with an original.
 */
fun mocSegmentChains(puppet: PuppetModel, restTolerance: Float = MOC_SKINNING_REST_TOLERANCE): List<SegmentChain> {
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }

	return mocSkinningChains(puppet, mocGlueSignatures(puppet, restTolerance)).map { chain ->
		// The signature is read off each glue's two meshes, so every segment of a chain is a drawable of the puppet.
		val violations = intensityViolations(chain.glues) + agreementViolations(chain.segmentIds.map(drawableById::getValue), puppet)

		SegmentChain(chain.segmentIds, chain.glues, original = null, violations = violations)
	}
}

/**
 * Merges each skinning chain of a MOC3 import into one drawable with bone weights.
 *
 * The puppet has to be in canvas space, which a MOC3 import is only after its canvas meshes are derived from its
 * default pose: the signature compares rest positions there, and a lifted drawable rests there.  The file's stored
 * render order is kept, losing only the nodes of the segments that left, and so are its parts, but for a part the
 * lifted drawable is named after (`<id>_Skinning`, docs/format/CMO3.md §3 Skinning Chains), which leaves as it does
 * from a CMO3.
 *
 * @param PuppetModel puppet        A MOC3 import whose rest meshes are in canvas space.
 * @param Float       restTolerance How far apart, in canvas pixels, a pair's two copies may rest.
 * @return SkinLift The puppet with its chains merged, the record of each, and the chains left alone with reasons.
 */
fun liftMocSkinning(puppet: PuppetModel, restTolerance: Float = MOC_SKINNING_REST_TOLERANCE): SkinLift =
	liftSkinningChains(puppet, mocSegmentChains(puppet, restTolerance), keepsStoredStructure = true)