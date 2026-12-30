package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.skinProblems
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The CMO3 import over every skinning chain of the corpus, asked to lift: each chain merges into one skinned
 * drawable, as its hidden original wherever that original still matches its segments, and what the puppet holds
 * beside the chains is left as it was.  Not asked, the import gives the file as it stores it.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class SkinLiftCorpusTest {
	/**
	 * What one file imports as, counted.
	 *
	 * @property Int drawables The drawables.
	 * @property Int glues     The glues.
	 * @property Int parts     The parts.
	 */
	private data class Counts(val drawables: Int, val glues: Int, val parts: Int)

	@Test
	fun everyCorpusChainLiftsThroughTheImport() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the corpus lift")
		}

		val report =
			StringBuilder(
				"## Lifted chains, per file\n\n" +
					"| File | Chains | As the original | As the root segment | Parts taken out | Parts kept | Drawables | Glues | Parts |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		val rootSegmentChains = ArrayList<String>()
		var chainCount = 0
		var partsTakenOut = 0
		val refiledDeformers = LinkedHashMap<String, Int>()

		for (file in files) {
			val puppet = file.puppet ?: continue
			val imported = file.lifted ?: continue
			val lifted = imported.puppet
			val nameOf = puppet.drawables.associate { drawable -> drawable.id to drawable.name }
			val segmentCount = file.survey.chains.sumOf { chain -> chain.segments.size }
			val asOriginal = imported.liftedChains.count { chain -> chain.originalId != null }
			val takenOut = imported.liftedChains.count { chain -> chain.removedPartId != null }
			chainCount += imported.liftedChains.size
			partsTakenOut += takenOut
			imported.liftedChains.sumOf { chain -> chain.refiledDeformerIds.size }.takeIf { count -> count > 0 }?.let { count -> refiledDeformers[file.name] = count }
			rootSegmentChains.addAll(imported.liftedChains.filter { chain -> chain.originalId == null }.map { chain -> "${file.name} / ${nameOf[chain.drawableId]}" })
			report.append(
				"| ${file.name} | ${imported.liftedChains.size} | $asOriginal | ${imported.liftedChains.size - asOriginal} | $takenOut | ${imported.liftedChains.size - takenOut} | " +
					"${puppet.drawables.size} -> ${lifted.drawables.size} | ${puppet.glues.size} -> ${lifted.glues.size} | ${puppet.parts.size} -> ${lifted.parts.size} |\n",
			)

			for (refused in imported.refusedChains) {
				failures.add("${file.name}: ${refused.segmentIds.first().raw} does not lift: ${refused.violations.take(3).map { violation -> violation.description }}")
			}

			val problems = lifted.drawables.flatMap { drawable -> drawable.skinProblems() }

			if (problems.isNotEmpty()) {
				failures.add("${file.name}: ${problems.size} skin problems, first ${problems.first()}")
			}

			// Every segment leaves, and each chain's drawable is either its original or its root segment.
			val expectedDrawables = puppet.drawables.size - segmentCount + (imported.liftedChains.size - asOriginal)

			if (lifted.drawables.size != expectedDrawables) {
				failures.add("${file.name}: ${lifted.drawables.size} drawables after the lift, expected $expectedDrawables")
			}

			if (lifted.glues.size != file.survey.handPlacedGlues.size) {
				failures.add("${file.name}: ${lifted.glues.size} glues after the lift against ${file.survey.handPlacedGlues.size} hand-placed ones")
			}

			if (lifted.parts.size != puppet.parts.size - takenOut) {
				failures.add("${file.name}: ${lifted.parts.size} parts after the lift, expected ${puppet.parts.size - takenOut}")
			}

			val partIds = lifted.parts.mapTo(HashSet()) { part -> part.id }
			val drawableIds = lifted.drawables.mapTo(HashSet()) { drawable -> drawable.id }
			val placed = (lifted.parts.flatMap { part -> part.children } + lifted.rootChildren).filterIsInstance<OrgChild.Drawable>().map { child -> child.id }

			if (lifted.deformers.any { deformer -> deformer.partId != null && deformer.partId !in partIds }) {
				failures.add("${file.name}: a deformer is filed under a part that was taken out")
			}

			if (placed.toSet() != drawableIds || placed.size != drawableIds.size) {
				failures.add("${file.name}: the part tree places ${placed.size} drawables, ${placed.toSet().size} distinct, of ${drawableIds.size}")
			}

			if (lifted.drawables.any { drawable -> drawable.maskedBy.any { maskId -> maskId !in drawableIds } }) {
				failures.add("${file.name}: a mask names a drawable that left")
			}

			// The import does what the lift does over the file as stored, and nothing more.
			if (!diffPuppetModels(liftSkinningChains(puppet, segmentChainsOf(file.survey, puppet)).puppet, lifted).isEmpty) {
				failures.add("${file.name}: the import's lift differs from the lift over the file as stored")
			}

			val expected = EXPECTED_COUNTS[file.name]

			if (expected != null && expected != Counts(lifted.drawables.size, lifted.glues.size, lifted.parts.size)) {
				failures.add("${file.name}: imports lifted as ${Counts(lifted.drawables.size, lifted.glues.size, lifted.parts.size)}, measured $expected")
			}
		}

		println(report)
		assertTrue(failures.isEmpty(), "the corpus lift:\n" + failures.joinToString("\n"))

		if (!files.map { file -> file.name }.containsAll(EXPECTED_COUNTS.keys)) {
			skipTest("cmo3.probe lacks some of the skinned models; the per-file checks passed, the corpus totals were not checked")
		}

		assertEquals(19, chainCount, "lifted chains")
		// One hidden original is out of step with its segments, so that chain is its root segment.
		assertEquals(listOf("modelE / Side Hair L[0]"), rootSegmentChains, "chains that are not their hidden original")
		// Every part the Skinning command made is taken out, the two that file deformers among them.
		assertEquals(19, partsTakenOut, "parts taken out")
		assertEquals(mapOf("EricaTamamo" to 3, "EricaTamamoCubism53" to 3, "modelE" to 1), refiledDeformers, "deformers filed under a part that was taken out")
	}

	/** Two lifted imports of one parsed file differ in nothing, which is what lets an export diff against a second one. */
	@Test
	fun twoLiftedImportsOfOneFileAreTheSame() {
		val samples = skinnedSamples()

		for (sample in samples) {
			val root = Cmo3.read(sample).root as? CModelSource ?: error("${sample.name}: root is not a CModelSource")
			val first = Cmo3Import.importModelSource(root, liftSkinning = true)
			val second = Cmo3Import.importModelSource(root, liftSkinning = true)

			assertTrue(diffPuppetModels(first.puppet, second.puppet).isEmpty, "${sample.name}: two lifted imports differ")
			assertEquals(first.liftedChains.map { chain -> chain.drawableId }, second.liftedChains.map { chain -> chain.drawableId }, sample.name)
		}
	}

	/** An import that is not asked to lift gives the segments and glue as stored, with no skin and nothing to report. */
	@Test
	fun anImportNotAskedToLiftGivesTheFileAsStored() {
		val samples = skinnedSamples()

		for (sample in samples) {
			val root = Cmo3.read(sample).root as? CModelSource ?: error("${sample.name}: root is not a CModelSource")
			val asStored = Cmo3Import.importModelSource(root)
			val lifted = Cmo3Import.importModelSource(root, liftSkinning = true)

			assertTrue(asStored.puppet.drawables.none { drawable -> drawable.skin != null }, "${sample.name}: a skin without being asked")
			assertEquals(emptyList(), asStored.liftedChains, sample.name)
			assertEquals(emptyList(), asStored.refusedChains, sample.name)
			assertTrue(diffPuppetModels(asStored.puppet, Cmo3Import.fromModelSource(root)).isEmpty, "${sample.name}: the two unlifted entry points differ")
			assertTrue(!diffPuppetModels(asStored.puppet, lifted.puppet).isEmpty, "${sample.name}: asking to lift changed nothing")
			assertTrue(diffPuppetModels(lifted.puppet, Cmo3Import.fromModelSource(root, liftSkinning = true)).isEmpty, "${sample.name}: the two lifted entry points differ")
		}
	}

	/**
	 * The corpus files that hold a skinning chain.
	 *
	 * @return List The files; the test is skipped when there are none.
	 */
	private fun skinnedSamples(): List<File> {
		val skinnedNames = SkinningCorpus.skinnedFiles.mapTo(HashSet()) { file -> file.name }
		val samples = SkinningCorpus.cmo3Files.filter { file -> file.nameWithoutExtension in skinnedNames }

		if (samples.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the lifted import checks")
		}

		return samples
	}

	private companion object {
		/** What each skinned file imports as with its chains lifted. */
		val EXPECTED_COUNTS =
			mapOf(
				"EricaTamamo" to Counts(drawables = 171, glues = 0, parts = 40),
				"EricaTamamoCubism53" to Counts(drawables = 171, glues = 0, parts = 40),
				"miku" to Counts(drawables = 91, glues = 0, parts = 22),
				"miku_verycursed" to Counts(drawables = 75, glues = 0, parts = 15),
				"modelD" to Counts(drawables = 112, glues = 2, parts = 22),
				"modelE" to Counts(drawables = 113, glues = 3, parts = 22),
			)
	}
}