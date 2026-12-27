package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.png.PngCodec
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaWriterInfo
import org.umamo.format.uma.textures.UmaPixelSource
import org.umamo.format.uma.textures.UmaRenderPagePixels
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.cmo3AtlasPages
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.uma.UmaDocumentBridge
import org.umamo.interop.uma.conversionPagesOf
import org.umamo.interop.uma.documentDifferences
import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.runtime.model.AtlasTileId
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Each skinned corpus model imported with its chains lifted into skinned drawables, saved as a whole UMA document
 * and reopened: the puppet comes back bit for bit, its skins with it, the reopened puppet evaluates on the same bits
 * as the one saved, and its skinned drawables land where the segments and glue of the file as stored put their
 * copies.
 *
 * Each document is kept under build/skin as `<model>LiftedSkinTest.uma`, with the model's art, so a skinned puppet
 * can be opened in the app.
 *
 * The reopened document then exports to a CMO3, as the app exports a `.uma`: onto a fresh graph, every tile its real
 * layer.  No file's chain is at hand there, so each skin is written as the Skinning command would write it, and the
 * file reads back with every skin merged again and each chain's meshes naming one layer's art.  Each is kept under
 * build/skin as `<model>LiftedSkinUmaExportTest.cmo3`.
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
			val puppet = Cmo3Import.fromModelSource(root)
			val imported = Cmo3Import.importModelSource(root, liftSkinning = true)
			val chains = survey.chains

			if (imported.refusedChains.isNotEmpty()) {
				failures.add("$name: ${imported.refusedChains.size} chains do not lift")

				continue
			}

			val merged = imported.puppet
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

			val parity = skinParityOf(puppet, reopened, imported.liftedChains, poses, PARITY_ULPS)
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

	@Test
	fun aMergedCorpusPuppetSavedAsUmaExportsItsSkinsToCmo3() {
		val skinnedNames = SkinningCorpus.skinnedFiles.mapTo(HashSet()) { file -> file.name }
		val samples = SkinningCorpus.cmo3Files.filter { file -> file.nameWithoutExtension in skinnedNames }

		if (samples.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the lifted skin document's CMO3 export")
		}

		exportDirectory.mkdirs()
		val failures = ArrayList<String>()

		for (sample in samples) {
			val name = sample.nameWithoutExtension
			val cmo3 = Cmo3.read(sample)
			val root = cmo3.root as? CModelSource ?: error("$name: root is not a CModelSource")
			val imported = Cmo3Import.importModelSource(root, liftSkinning = true)
			val mergedIds = imported.puppet.drawables.mapTo(HashSet()) { drawable -> drawable.id.raw }
			val loaderPages = cmo3AtlasPages(root, cmo3::extractLayerPng)
			val resourceByTile = imported.atlasIngest.imageResourceByTile
			val pixels =
				UmaPixelSource(
					{ tileId -> resourceByTile[AtlasTileId(tileId)]?.let(cmo3::extractLayerPng) },
					UmaRenderPagePixels.Stored(loaderPages.pageBytes, loaderPages.atlasIndexByDrawableId.filterKeys { drawableId -> drawableId in mergedIds }),
					null,
				)
			val document = Uma.read(Uma.write(UmaDocumentBridge.documentOf(UmaModel.create(writer), imported.puppet, pixels)))
			val reopened = UmaDocumentBridge.modelOf(document)
			val documentPages = UmaDocumentBridge.pagesOf(document)
			val pageSet = documentPages.pageSet ?: error("$name: the render pages did not come back")
			val conversion = conversionPagesOf(reopened, pageSet.pageBytes, pageSet.atlasIndexByDrawableId)
			val result =
				Cmo3Conversion.freshCmo3(
					puppet = reopened,
					pages = conversion.pages,
					pageIndexByDrawableId = conversion.pageIndexByDrawableId,
					modelName = name,
					nowMillis = 0L,
					obfuscateKey = 0,
					tileRasters = { tileId -> documentPages.tilePng(tileId)?.let(PngCodec::read) },
				)
			val written = Cmo3.write(result.model)
			File(exportDirectory, "${name}LiftedSkinUmaExportTest.cmo3").writeBytes(written)
			val writtenRoot = Cmo3.read(written).root as? CModelSource ?: error("$name: the export's root is not a CModelSource")
			val back = Cmo3Import.importModelSource(writtenRoot, liftSkinning = true)
			val skinnedIds = reopened.drawables.filter { drawable -> drawable.skin != null }.mapTo(HashSet()) { drawable -> drawable.id }
			val dropped = result.report.notices.filter { notice -> notice is ExportNotice.UnsupportedChange && notice.reason == ExportNoticeReason.CreatedDrawableHasNoTextureSource }

			if (dropped.isNotEmpty()) {
				failures.add("$name: ${dropped.size} drawables were left out: ${dropped.take(4)}")
			}

			if (back.refusedChains.isNotEmpty() || back.liftedChains.mapTo(HashSet()) { chain -> chain.drawableId } != skinnedIds) {
				failures.add("$name: merges ${back.liftedChains.map { chain -> chain.drawableId.raw }} again, refusing ${back.refusedChains.size}, where the document holds ${skinnedIds.map { id -> id.raw }}")
			}

			// The hop counts every drawable's piece of art anew, and nothing else differs.
			val difference = diffPuppetModels(back.puppet, result.puppet)
			val beyondArt = difference.copy(drawables = difference.drawables.filterNot { entry -> entry is EntityDiff.Changed && entry.fields == setOf(DrawableField.ATLAS_TILE) })

			if (!beyondArt.isEmpty) {
				failures.add("$name: merged again, the file is not the document: parts ${beyondArt.parts.take(4)}, deformers ${beyondArt.deformers.take(4)}, drawables ${beyondArt.drawables.take(4)}, glues ${beyondArt.glues.take(4)}, tiles ${beyondArt.atlasTiles.take(4)}, document ${beyondArt.document}")
			}

			chainArtFault(writtenRoot, back.liftedChains.map { chain -> chain.segmentIds + listOfNotNull(chain.originalId) })?.let { fault -> failures.add("$name: $fault") }
		}

		assertTrue(failures.isEmpty(), "lifted skin documents exported to CMO3:\n" + failures.joinToString("\n"))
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