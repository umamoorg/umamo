package org.umamo.interop.skinning

import org.umamo.runtime.model.DrawableId
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Measures how many of the CMO3's chains a UID-free signature recovers from each MOC3 bake, and how many
 * hand-placed glues it mistakes for skinning.  It reports without gating: whether a MOC3 import lifts by
 * the signature or keeps its segments is decided from these figures.
 *
 * Corpus-gated: skips when `moc3.samples` holds no MOC3 with glue.
 */
class Moc3SkinningSignatureProbeTest {
	@Test
	fun measuresTheSignatureAgainstTheCmo3Chains() {
		val mocFiles = SkinningCorpus.mocFiles

		if (mocFiles.isEmpty()) {
			skipTest("moc3.samples holds no MOC3 with glue; skipping the MOC3 skinning signature probe")
		}

		val cmo3ByName = SkinningCorpus.files.associateBy { file -> file.name }
		val report =
			StringBuilder(
				"## MOC3 skinning signature\n\n" +
					"| File | CMO3 twin | Glues | Matching glues | Chains found | CMO3 chains | Recalled exactly | Merged counts agree | False positives | CMO3 skinning glues missed | Largest skinning gap px | Smallest hand-placed gap px | Carrier copies (skinning, hand-placed) |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		var twinsCompared = 0

		for (mocFile in mocFiles) {
			val signatures = mocGlueSignatures(mocFile.puppet, REST_TOLERANCE_PX)
			val chains = mocSkinningChains(mocFile.puppet, signatures)
			val matching = signatures.filter { signature -> signature.matches }
			val twin = cmo3ByName[mocFile.name]

			if (twin == null) {
				report.append(
					"| ${mocFile.name} | none | ${signatures.size} | ${matching.size} | ${chains.size} | unknown | | | unverified | | | | ${matching.sumOf { signature -> signature.carrierCopies }}, unverified |\n",
				)

				continue
			}

			twinsCompared++
			val skinningPairs = twin.survey.chains.flatMap { chain -> chain.glues.map { glue -> glue.meshA to glue.meshB } }.toSet()
			val handPlacedPairs = twin.survey.handPlacedGlues.map { glue -> glue.meshA to glue.meshB }.toSet()
			val chainKeys = chains.associateBy { chain -> chain.segmentIds }
			val recalled =
				twin.survey.chains.filter { chain ->
					val found = chainKeys[chain.segmentIds] ?: return@filter false
					found.glues.map { glue -> glue.meshA to glue.meshB } == chain.glues.map { glue -> glue.meshA to glue.meshB }
				}
			val mergedAgree = recalled.count { chain -> chainKeys.getValue(chain.segmentIds).mergedVertexCount == membershipOf(chain).size }
			val falsePositives = matching.count { signature -> (signature.glue.meshA to signature.glue.meshB) !in skinningPairs }
			val signatureByPair = signatures.associateBy { signature -> signature.glue.meshA to signature.glue.meshB }
			val missed = skinningPairs.mapNotNull { pair -> signatureByPair[pair]?.takeIf { signature -> !signature.matches } }
			val absent = skinningPairs.count { pair -> pair !in signatureByPair }
			val missedCriteria = missed.flatMap { signature -> signature.failedCriteria }.groupingBy { criterion -> criterion }.eachCount()
			val skinningSignatures = signatures.filter { signature -> (signature.glue.meshA to signature.glue.meshB) in skinningPairs }
			val handPlacedSignatures = signatures.filter { signature -> (signature.glue.meshA to signature.glue.meshB) in handPlacedPairs }
			val missedText = if (missed.isEmpty() && absent == 0) "0" else "${missed.size} $missedCriteria, $absent absent"
			report.append(
				"| ${mocFile.name} | ${twin.name} | ${signatures.size} | ${matching.size} | ${chains.size} | ${twin.survey.chains.size} | ${recalled.size} | $mergedAgree | $falsePositives | $missedText | " +
					"${skinningSignatures.maxOfOrNull { signature -> signature.largestGap } ?: "-"} | ${handPlacedSignatures.minOfOrNull { signature -> signature.largestGap } ?: "-"} | " +
					"${skinningSignatures.sumOf { signature -> signature.carrierCopies }}, ${handPlacedSignatures.sumOf { signature -> signature.carrierCopies }} |\n",
			)

			for (signature in handPlacedSignatures.filter { candidate -> candidate.matches }) {
				report.append("\nFalse positive in ${mocFile.name}: ${signature.glue.meshA.raw} to ${signature.glue.meshB.raw}\n")
			}

			val nameOf = twin.puppet?.drawables?.associate { drawable -> drawable.id to drawable.name }.orEmpty()

			for (chain in twin.survey.chains - recalled.toSet()) {
				val failing = chain.glues.mapNotNull { glue -> signatureByPair[glue.meshA to glue.meshB]?.takeIf { signature -> !signature.matches } }
				report.append(
					"\nNot recalled in ${mocFile.name}: ${chain.original?.drawableId?.let(nameOf::get) ?: "?"} ${chain.segmentIds.map(DrawableId::raw)}, " +
						failing.joinToString { signature -> "${signature.glue.meshA.raw} to ${signature.glue.meshB.raw} fails ${signature.failedCriteria} (gap ${signature.largestGap} px)" } + "\n",
				)
			}
		}

		report.append("\n## MOC3 skinning signature, by rest tolerance\n\n| Tolerance px | Chains recalled | False positives |\n| --- | --- | --- |\n")

		for (tolerance in SWEPT_TOLERANCES_PX) {
			var recalledCount = 0
			var falsePositiveCount = 0

			for (mocFile in mocFiles) {
				val twin = cmo3ByName[mocFile.name] ?: continue
				val signatures = mocGlueSignatures(mocFile.puppet, tolerance)
				val chainKeys = mocSkinningChains(mocFile.puppet, signatures).associateBy { chain -> chain.segmentIds }
				val skinningPairs = twin.survey.chains.flatMap { chain -> chain.glues.map { glue -> glue.meshA to glue.meshB } }.toSet()
				recalledCount +=
					twin.survey.chains.count { chain ->
						chainKeys[chain.segmentIds]?.glues?.map { glue -> glue.meshA to glue.meshB } == chain.glues.map { glue -> glue.meshA to glue.meshB }
					}
				falsePositiveCount += signatures.count { signature -> signature.matches && (signature.glue.meshA to signature.glue.meshB) !in skinningPairs }
			}

			report.append("| $tolerance | $recalledCount | $falsePositiveCount |\n")
		}

		println(report)

		assertTrue(twinsCompared > 0, "no MOC3 had a CMO3 twin to measure against")
	}

	private companion object {
		/** How far apart, in canvas pixels, a pair's copies may sit at rest and still count as one vertex. */
		const val REST_TOLERANCE_PX = 0.01f

		/** The rest tolerances the recall is also measured at. */
		val SWEPT_TOLERANCES_PX = listOf(0.001f, 0.01f, 0.1f, 1f, 10f)
	}
}