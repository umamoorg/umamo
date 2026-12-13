package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaWriterInfo
import org.umamo.format.uma.textures.UmaPixelSource
import org.umamo.format.uma.textures.UmaRenderPagePixels
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.cmo3AtlasPages
import org.umamo.interop.uma.UmaDocumentBridge
import org.umamo.interop.uma.documentDifferences
import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.runtime.model.AtlasTileId
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Each skinned corpus model with its chains merged into skinned drawables ([withChainsMerged]), saved as a whole UMA
 * document and reopened: the puppet comes back bit for bit, its skins with it, the reopened puppet evaluates on the
 * same bits as the one saved, and its skinned drawables land where the imported segments and glue put their copies.
 *
 * Each document is kept under build/skin as `<model>LiftedSkinTest.uma`, with the model's art, so a skinned puppet
 * can be opened in the app.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class UmaLiftedSkinCorpusTest {
	private val writer = UmaWriterInfo("Umamo", "corpus-test")
	private val exportDirectory = File("build/skin")
	private val evaluator = CpuDeformationEvaluator()

	@Test
	fun aMergedCorpusPuppetSavesReopensAndEvaluatesAsItsSegmentsDid() {
		val skinnedNames = SkinningCorpus.skinnedFiles.mapTo(HashSet()) { file -> file.name }
		val samples = SkinningCorpus.cmo3Files.filter { file -> file.nameWithoutExtension in skinnedNames }

		if (samples.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the lifted skin document round trip")
		}

		exportDirectory.mkdirs()
		val failures = ArrayList<String>()
		val report = StringBuilder("## Lifted skins, saved as UMA and reopened\n\n| File | Skinned drawables | Influences | Poses | Copies compared | Worst ULP | Document |\n| --- | --- | --- | --- | --- | --- | --- |\n")

		for (sample in samples) {
			val name = sample.nameWithoutExtension
			val cmo3 = Cmo3.read(sample)
			val root = cmo3.root as? CModelSource ?: error("$name: root is not a CModelSource")
			val survey = surveySkinning(root)
			val imported = Cmo3Import.importModelSource(root)
			val puppet = imported.puppet
			val chains = survey.chains
			val outcomes = chains.map { chain -> liftChain(checkChain(chain, survey, puppet), puppet) }

			if (outcomes.any { outcome -> outcome is LiftOutcome.Failed }) {
				failures.add("$name: a chain does not lift")

				continue
			}

			val lifted = outcomes.map { outcome -> (outcome as LiftOutcome.Lifted).skin }
			val merged = withChainsMerged(puppet, chains, lifted)
			val mergedIds = merged.drawables.mapTo(HashSet()) { drawable -> drawable.id.raw }
			val loaderPages = cmo3AtlasPages(root, cmo3::extractLayerPng)
			val resourceByTile = imported.atlasIngest.imageResourceByTile
			// A segment that left with the merge samples nothing, so its page entry leaves too.
			val pixels =
				UmaPixelSource(
					{ tileId -> resourceByTile[AtlasTileId(tileId)]?.let(cmo3::extractLayerPng) },
					UmaRenderPagePixels.Stored(loaderPages.pageBytes, loaderPages.atlasIndexByDrawableId.filterKeys { drawableId -> drawableId in mergedIds }),
					null,
				)
			val bytes = Uma.write(UmaDocumentBridge.documentOf(UmaModel.create(writer), merged, pixels))
			val keptFile = File(exportDirectory, "${name}LiftedSkinTest.uma")
			keptFile.writeBytes(bytes)
			val reopened = UmaDocumentBridge.modelOf(Uma.read(bytes))
			val differences = documentDifferences(merged, reopened)

			if (differences.isNotEmpty()) {
				failures.add("$name: ${differences.size} differences after the reopen, first ${differences.take(5)}")
			}

			val poses = probePoses(puppet, drivingKeys(puppet, chains.flatMap { chain -> chain.segmentIds }), RANDOM_POSES, RANDOM_SEED)
			var bitMismatches = 0

			for (pose in poses) {
				val saved = evaluator.evaluate(merged, pose).worldPositions
				val read = evaluator.evaluate(reopened, pose).worldPositions

				if (saved.keys != read.keys) {
					bitMismatches++

					continue
				}

				for ((drawableId, positions) in saved) {
					if (!positions.contentEquals(read.getValue(drawableId))) {
						bitMismatches++
					}
				}
			}

			val parity = skinParityOf(puppet, reopened, chains, lifted, poses, PARITY_ULPS)
			val skinnedDrawables = reopened.drawables.filter { drawable -> drawable.skin != null }
			val influenceCount = skinnedDrawables.sumOf { drawable -> drawable.skin?.influences?.size ?: 0 }
			report.append("| $name | ${skinnedDrawables.size} | $influenceCount | ${poses.size} | ${parity.compared} | ${"%.2f".format(parity.worstUlp)} | ${"%.2f".format(bytes.size / (1024.0 * 1024.0))} MiB |\n")

			if (skinnedDrawables.size != chains.size) {
				failures.add("$name: ${skinnedDrawables.size} skinned drawables reopened for ${chains.size} chains")
			}

			if (bitMismatches > 0) {
				failures.add("$name: $bitMismatches drawables evaluate on other bits after the reopen")
			}

			if (parity.compared == 0 || parity.overBound > 0 || parity.oneBoneBitMismatches > 0 || parity.oneSided > 0) {
				failures.add("$name: ${parity.compared} copies compared, ${parity.overBound} over $PARITY_ULPS ULP, ${parity.oneBoneBitMismatches} one-bone coordinates off by a bit, ${parity.oneSided} shown on one side only")
			}
		}

		println(report)
		println("Kept under ${exportDirectory.absolutePath}")
		assertTrue(failures.isEmpty(), "lifted skin documents:\n" + failures.joinToString("\n"))
	}

	private companion object {
		/** The bound, in units in the last place of the larger pre-weld copy, a skin vertex may sit from each welded copy. */
		const val PARITY_ULPS = 4.0

		/** The random poses added to the keyed ones. */
		const val RANDOM_POSES = 8

		/** The random poses' seed, fixed so a run repeats. */
		const val RANDOM_SEED = 0x5EED
	}
}