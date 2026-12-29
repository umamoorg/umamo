package org.umamo.interop.skinning

import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins that the detector finds every chain the Skinning command left in the corpus, with the figures an
 * independent count measured on 2026-11-24, and that every chain keeps the invariants a lift relies on.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no sample.
 */
class SkinningChainProbeTest {
	/**
	 * What one file holds, as the independent count found it.
	 *
	 * @property Int chains          The skinning chains.
	 * @property Int segments        The segments across those chains.
	 * @property Int skinningGlues   The glues inside the chains.
	 * @property Int handPlacedGlues The glues outside every chain.
	 */
	private data class FileFigures(val chains: Int, val segments: Int, val skinningGlues: Int, val handPlacedGlues: Int)

	/**
	 * CMO3 §3 Skinning Chains, "The glue": the glue between segments k and k + 1 is `Glue_<k>_<k+1>_`, followed by a
	 * counter over the file that the first such glue goes without, and a glue placed by hand is named after the ids
	 * its two meshes had when it was made, which a later rename of a mesh does not follow.  The export names what it
	 * creates by the same two rules.
	 */
	@Test
	fun everyGlueOfASkinnedFileCarriesTheEditorsId() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the glue id check")
		}

		val failures = ArrayList<String>()
		var skinningGlues = 0
		var handPlacedGlues = 0
		var namedAfterTheirMeshesToday = 0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val segmentIndexByPair = HashMap<Pair<String, String>, Int>()

			for (chain in file.survey.chains) {
				for (glueIndex in chain.glues.indices) {
					segmentIndexByPair[chain.segmentIds[glueIndex].raw to chain.segmentIds[glueIndex + 1].raw] = glueIndex
				}
			}

			val idsByBase = HashMap<String, MutableList<String?>>()

			for (glue in puppet.glues) {
				val segmentIndex = segmentIndexByPair[glue.meshA.raw to glue.meshB.raw]

				if (segmentIndex == null) {
					handPlacedGlues++

					if (glue.id == "Glue__${glue.meshA.raw}__${glue.meshB.raw}") {
						namedAfterTheirMeshesToday++
					} else if (glue.id?.let(HAND_PLACED_GLUE_ID::matches) != true) {
						failures.add("${file.name}: the hand-placed glue ${glue.meshA.raw} to ${glue.meshB.raw} is ${glue.id}")
					}

					continue
				}

				skinningGlues++
				idsByBase.getOrPut("Glue_${segmentIndex}_${segmentIndex + 1}_") { ArrayList() }.add(glue.id)
			}

			// The counter follows the order the chains were made in, which the file does not record, so each
			// base's ids are held to the set the counter gives, not to an order.
			for ((base, ids) in idsByBase) {
				val counted = List(ids.size) { ordinal -> if (ordinal == 0) base else "$base${ordinal + 1}" }

				if (ids.toSet() != counted.toSet() || ids.size != ids.toSet().size) {
					failures.add("${file.name}: the glues named $base are $ids, against $counted")
				}
			}
		}

		assertTrue(failures.isEmpty(), failures.joinToString("\n"))
		assertEquals(106, skinningGlues, "skinning glues with an id of the command's form")
		assertEquals(5, handPlacedGlues, "hand-placed glues in the skinned files")
		// modelD's two keep the ids their meshes had before a rename (`Glue__D_PSD3_04__D_PSD_87`).
		assertEquals(3, namedAfterTheirMeshesToday, "hand-placed glues whose meshes still have the ids the glue names")
	}

	@Test
	fun reproducesTheMeasuredCorpusFigures() {
		val files = SkinningCorpus.files

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no readable samples; skipping the skinning chain probe")
		}

		val report = StringBuilder("## Skinning chains, per file\n\n| File | Chains (segments) | Skinning glues | Hand-placed glues |\n| --- | --- | --- | --- |\n")

		for (file in files) {
			val figures = figuresOf(file.survey)
			report.append("| ${file.name} | ${figures.chains} (${figures.segments}) | ${figures.skinningGlues} | ${figures.handPlacedGlues} |\n")
		}

		println(report)

		for (file in files) {
			val expected = expectedFiguresOf(file.name) ?: continue

			assertEquals(expected, figuresOf(file.survey), "${file.name}: chains, segments, skinning glues, hand-placed glues")

			// The Skinning command cuts along one run of bones: glue k welds segment k, its mesh A, to segment k + 1.
			for (chain in file.survey.chains) {
				assertEquals(chain.segmentIds.zipWithNext(), chain.glues.map { glue -> glue.meshA to glue.meshB }, "${file.name}: ${chain.segmentIds.first().raw} is one path, root first")
			}
		}

		if (!files.map { file -> file.name }.containsAll(EXPECTED_FIGURES.keys)) {
			skipTest("cmo3.probe lacks some of the measured models; the per-file figures passed, the corpus totals were not checked")
		}

		// The totals cover the measured files, so a new sample joins the report without moving them.
		val measured = files.filter { file -> expectedFiguresOf(file.name) != null }
		val skinningPairs = measured.flatMap { file -> file.survey.chains.flatMap { chain -> chain.glues } }
		val handPlaced = measured.flatMap { file -> file.survey.handPlacedGlues }
		val handPlacedPairs = handPlaced.sumOf { glue -> glue.pairCount }
		val handPlacedOnGrid = handPlaced.sumOf { glue -> (0 until glue.pairCount).count { pairIndex -> isOnWeightGrid(glue.weightsA[pairIndex]) && isOnWeightGrid(glue.weightsB[pairIndex]) } }
		val distinct = measured.filter { file -> file.name !in REPEATED_MODELS }.flatMap { file -> file.survey.chains }
		val distinctPairs = distinct.sumOf { chain -> chain.glues.sumOf { glue -> glue.pairCount } }
		val distinctCarriers = distinct.sumOf(::carrierPairCount)
		val distinctSegments = distinct.sumOf { chain -> chain.segments.size }
		val emptySegments = distinct.sumOf { chain -> chain.segments.count { segment -> segment.indices.isEmpty() } }

		println(
			"""
			|## Skinning chains, corpus totals
			|
			|- Skinning pairs: ${skinningPairs.sumOf { glue -> glue.pairCount }}
			|- Hand-placed glues: ${handPlaced.size}, pairs $handPlacedPairs, on the 1/24 grid $handPlacedOnGrid
			|- Distinct models: $distinctCarriers carrier pairs of $distinctPairs, $emptySegments of $distinctSegments segments with no triangles
			""".trimMargin(),
		)

		assertEquals(3_292, skinningPairs.sumOf { glue -> glue.pairCount }, "skinning pairs")
		assertEquals(26, handPlaced.size, "hand-placed glues")
		assertEquals(459, handPlacedPairs, "hand-placed pairs")
		assertEquals(357, handPlacedOnGrid, "hand-placed pairs on the 1/24 grid")
		assertEquals(1_863, distinctPairs, "skinning pairs over the distinct models")
		assertEquals(1_475, distinctCarriers, "carrier pairs over the distinct models")
		assertEquals(94, distinctSegments, "segments over the distinct models")
		assertEquals(9, emptySegments, "segments with no triangles over the distinct models")
	}

	@Test
	fun everyChainKeepsTheLiftInvariants() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the skinning invariants probe")
		}

		val report =
			StringBuilder(
				"## Skinning chains, lift checks\n\n" +
					"| File | Original | Found by | Segments | Violations | Original match | Hand-placed touches | Imported UVs agree | One tile | Keyed deltas >= 0.5 px |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		val inexactOriginals = ArrayList<String>()
		var chainCount = 0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val nameOf = puppet.drawables.associate { drawable -> drawable.id to drawable.name }

			for (chain in file.survey.chains) {
				chainCount++
				val check = checkChain(chain, file.survey, puppet)
				val originalName = chain.original?.let { original -> nameOf[original.drawableId] ?: original.drawableId.raw } ?: "none"
				val originalMatch =
					when {
						check.original == null -> "no original"
						check.original.isExact -> "exact"
						else -> check.original.toString()
					}
				report.append(
					"| ${file.name} | $originalName | ${listOfNotNull("part".takeIf { chain.originalNamedByPart }, "UID".takeIf { chain.originalMatchedByUid }).joinToString()} | ${chain.segments.size} | ${check.violations.size} | $originalMatch | ${check.handPlacedGlueTouches} | " +
						"${check.importedUvsAgree} | ${check.sharedAtlasTile} | ${check.disagreeingDeltaSamples} of ${check.comparableDeltaSamples}, max ${check.largestDeltaDisagreement} |\n",
				)

				for (violation in check.violations.take(VIOLATIONS_SHOWN)) {
					failures.add("${file.name} / $originalName: ${violation.description}")
				}

				if (check.violations.size > VIOLATIONS_SHOWN) {
					failures.add("${file.name} / $originalName: and ${check.violations.size - VIOLATIONS_SHOWN} more")
				}

				if (check.original?.isExact != true) {
					inexactOriginals.add("${file.name} / $originalName")
				}
			}
		}

		println(report)
		println("## Skinning chains, violations\n\n" + failures.joinToString("\n") { line -> "- $line" })

		assertTrue(failures.isEmpty(), "chains that cannot lift:\n" + failures.joinToString("\n"))

		if (files.map { file -> file.name }.containsAll(SKINNED_MODELS)) {
			assertEquals(19, chainCount, "skinning chains")
			// The hidden original matches its segments in 18 of 19 chains; modelE's
			// Side Hair L original lacks three vertices its segment [0] has.
			assertEquals(listOf("modelE / Side Hair L"), inexactOriginals, "chains whose hidden original differs from the merged mesh")
		}
	}

	/**
	 * The figures measured for a file: its row in the table, zero for the fixtures and the
	 * glue-free models, and null for a file it never saw.
	 *
	 * @param String name The file name without its extension.
	 * @return FileFigures? The expected figures, or null for a file the count never saw.
	 */
	private fun expectedFiguresOf(name: String): FileFigures? =
		EXPECTED_FIGURES[name] ?: FileFigures(0, 0, 0, 0).takeIf { EMPTY_FILE_PATTERNS.any { pattern -> pattern.matches(name) } }

	/**
	 * Counts a survey's chains, segments, and glues.
	 *
	 * @param SkinningSurvey survey The survey.
	 * @return FileFigures The counts.
	 */
	private fun figuresOf(survey: SkinningSurvey): FileFigures =
		FileFigures(
			chains = survey.chains.size,
			segments = survey.chains.sumOf { chain -> chain.segments.size },
			skinningGlues = survey.chains.sumOf { chain -> chain.glues.size },
			handPlacedGlues = survey.handPlacedGlues.size,
		)

	/**
	 * Counts a chain's carrier pairs: pairs where one of the two copies is drawn by no triangle of its segment.
	 *
	 * @param SkinningChain chain The chain.
	 * @return Int The carrier pairs.
	 */
	private fun carrierPairCount(chain: SkinningChain): Int =
		chain.glues.withIndex().sumOf { (glueIndex, glue) ->
			val segmentA = chain.segments[glueIndex]
			val segmentB = chain.segments[glueIndex + 1]
			glue.uidsA.count { uid -> uid !in segmentA.drawnUids || uid !in segmentB.drawnUids }
		}

	private companion object {
		/** The per-file figures, counted independently of this probe on 2026-11-24. */
		val EXPECTED_FIGURES =
			mapOf(
				"EricaTamamo" to FileFigures(chains = 2, segments = 6, skinningGlues = 4, handPlacedGlues = 0),
				"EricaTamamoCubism53" to FileFigures(chains = 2, segments = 6, skinningGlues = 4, handPlacedGlues = 0),
				"modelD" to FileFigures(chains = 4, segments = 28, skinningGlues = 24, handPlacedGlues = 2),
				"miku" to FileFigures(chains = 3, segments = 25, skinningGlues = 22, handPlacedGlues = 0),
				"miku_verycursed" to FileFigures(chains = 3, segments = 25, skinningGlues = 22, handPlacedGlues = 0),
				"modelE" to FileFigures(chains = 5, segments = 35, skinningGlues = 30, handPlacedGlues = 3),
				"modelA" to FileFigures(chains = 0, segments = 0, skinningGlues = 0, handPlacedGlues = 13),
				"modelC" to FileFigures(chains = 0, segments = 0, skinningGlues = 0, handPlacedGlues = 7),
				"modelB" to FileFigures(chains = 0, segments = 0, skinningGlues = 0, handPlacedGlues = 1),
			)

		/** The measured files that hold no glue: the 20 fixtures and the four small models. */
		val EMPTY_FILE_PATTERNS =
			listOf(
				Regex("BareMinimum"),
				Regex("MultiplyScreenColors"),
				Regex("ModelWith(out)?Offscreen.*"),
				Regex(".*_pc_pro_t02"),
			)

		/** The six files that hold skinning chains. */
		val SKINNED_MODELS = setOf("EricaTamamo", "EricaTamamoCubism53", "modelD", "miku", "miku_verycursed", "modelE")

		/** The violations listed per chain before the rest are counted. */
		const val VIOLATIONS_SHOWN = 8

		/** The files whose chains repeat another's: miku_verycursed miku's, and EricaTamamoCubism53 EricaTamamo's, saved again by a later editor. */
		val REPEATED_MODELS = setOf("miku_verycursed", "EricaTamamoCubism53")

		/** The form of a hand-placed glue's id: `Glue`, then two mesh ids, each after two underscores. */
		val HAND_PLACED_GLUE_ID = Regex("Glue__.+__.+")
	}
}