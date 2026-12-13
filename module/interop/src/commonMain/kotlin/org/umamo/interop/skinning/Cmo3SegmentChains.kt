package org.umamo.interop.skinning

import org.umamo.runtime.model.PuppetModel

/*
 * A CMO3's skinning chains handed to the lift.  The survey finds them in the graph by vertex UID; the lift reads the
 * imported puppet, where the importer has already turned each glue's UIDs into vertex indices.
 */

/**
 * The survey's chains as the lift reads them.
 *
 * Each carries the puppet's own glue between its segments, everything the checks found against it, and its hidden
 * original when that mesh still holds exactly its segments' vertices, so the lift can number the merged mesh as the
 * original is numbered.
 *
 * @param SkinningSurvey survey What the detector found in the file.
 * @param PuppetModel puppet The file's imported puppet.
 * @return List<SegmentChain> One chain per surveyed chain, in the survey's order.
 */
fun segmentChainsOf(survey: SkinningSurvey, puppet: PuppetModel): List<SegmentChain> =
	survey.chains.map { chain ->
		val check = checkChain(chain, survey, puppet)
		val violations = ArrayList(check.violations)
		val glues =
			chain.glues.indices.mapNotNull { glueIndex ->
				val between = puppet.glues.filter { glue -> glue.meshA == chain.segmentIds[glueIndex] && glue.meshB == chain.segmentIds[glueIndex + 1] }

				if (between.size != 1) {
					violations.add(ChainViolation.GlueNotBetweenNeighbors(glueIndex))
				}

				between.singleOrNull()
			}
		val original =
			chain.original?.takeIf { check.original?.isExact == true }?.let { original ->
				// An exact original holds every UID its segments hold, so each lookup resolves.
				ChainOriginal(original.drawableId, chain.segments.map { segment -> IntArray(segment.uids.size) { vertexIndex -> original.indexOfUid.getValue(segment.uids[vertexIndex]) } })
			}

		SegmentChain(chain.segmentIds, glues, original, violations)
	}