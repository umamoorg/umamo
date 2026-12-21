package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.format.png.PngCodec
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.PuppetDiff
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A bake opened with its skinning chains merged, converted to a CMO3 on a fresh graph: with the bake at hand, each
 * skin is written back as the segments, glue, and part the bake holds, under the ids it gives them, so the file is
 * the one the bake converts to as stored, and reads back with every chain merged again.  A chain's meshes name one
 * model image, as the editor's own do (docs/format/CMO3.md §3 Skinning Chains).
 *
 * Each converted file is kept under build/skin for the shape gate and the official editor.
 *
 * Corpus-gated: skips when `moc3.samples` holds no bake with a chain and its pages on disk.
 */
class LiftedBakeConversionCorpusTest {
	private val exportDirectory = File("build/skin")

	/**
	 * One bake with a chain, as imported and as merged.
	 *
	 * @property String              name                  The file name without its extension.
	 * @property PuppetModel         stored                The bake as it stores its chains, in canvas space.
	 * @property SkinLift            lift                  The same puppet with its chains merged.
	 * @property List<Cmo3PageImage> pages                 The bake's atlas pages, in texture order.
	 * @property Map<String, Int>    pageIndexByDrawableId Each of the bake's art meshes' page.
	 */
	private class Bake(val name: String, val stored: PuppetModel, val lift: SkinLift, val pages: List<Cmo3PageImage>, val pageIndexByDrawableId: Map<String, Int>)

	private fun bakes(): List<Bake> {
		val samplesDirectory = System.getProperty("moc3.samples")?.let(::File)?.takeIf { directory -> directory.isDirectory } ?: skipTest("moc3.samples not present; skipping the lifted bake conversion")

		return samplesDirectory
			.walkTopDown()
			.filter { file -> file.isFile && file.extension == "moc3" && file.parentFile?.name != "work" }
			.filter { file -> File(file.parentFile, "${file.nameWithoutExtension}.model3.json").isFile }
			.sortedBy { file -> file.nameWithoutExtension }
			.mapNotNull { file ->
				val mocDocument = Moc3.read(file.readBytes())
				val manifest = Moc3.readModel3(File(file.parentFile, "${file.nameWithoutExtension}.model3.json").readText())
				val textureFiles = manifest.fileReferences.textures.map { reference -> File(file.parentFile, reference) }

				if (mocDocument.glues.isEmpty() || textureFiles.any { textureFile -> !textureFile.isFile }) {
					return@mapNotNull null
				}

				val displayInfo =
					Moc3Sidecars.readDisplayInfo(
						manifest.fileReferences.displayInfo,
						Moc3Sidecars.basenameFor(file.name),
						{ reference -> File(file.parentFile, reference).takeIf { sidecar -> sidecar.isFile }?.readBytes() },
					) { _, _ -> }
				val stored = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(mocDocument, displayInfo))
				val lift = liftMocSkinning(stored)

				if (lift.lifted.isEmpty()) {
					return@mapNotNull null
				}

				val pages =
					textureFiles.map { textureFile ->
						val pngBytes = textureFile.readBytes()
						val decoded = PngCodec.read(pngBytes)
						Cmo3PageImage(pngBytes, decoded.width, decoded.height)
					}

				Bake(file.nameWithoutExtension, stored, lift, pages, mocDocument.artMeshes.associate { artMesh -> artMesh.id to artMesh.textureIndex })
			}.toList()
	}

	private fun rootOf(cmo3Bytes: ByteArray): CModelSource = assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root)

	private fun describe(diff: PuppetDiff): String =
		"parameters ${diff.parameters.size}, groups ${diff.parameterGroups.size}, parts ${diff.parts.take(4)}, deformers ${diff.deformers.take(4)}, drawables ${diff.drawables.take(4)}, " +
			"glues ${diff.glues.take(4)}, tiles ${diff.atlasTiles.take(4)}, document ${diff.document}"

	@Test
	fun aMergedBakeConvertsToTheChainsItsBakeHolds() {
		val bakes = bakes()

		if (bakes.isEmpty()) {
			skipTest("moc3.samples holds no bake with a chain and its pages on disk; skipping the lifted bake conversion")
		}

		exportDirectory.mkdirs()
		val failures = ArrayList<String>()
		val report = StringBuilder("## Merged bakes, converted\n\n| File | Chains | Segments | Chains merged again | Segments moved | Farthest, px |\n| --- | --- | --- | --- | --- | --- |\n")

		for (bake in bakes) {
			val storedChains = StoredChains(bake.stored, bake.lift.puppet, bake.lift.lifted)
			val converted = Cmo3Conversion.freshCmo3(bake.lift.puppet, bake.pages, bake.pageIndexByDrawableId, bake.name, nowMillis = 0L, obfuscateKey = 0, storedChains = storedChains)
			val asStored = Cmo3Conversion.freshCmo3(bake.stored, bake.pages, bake.pageIndexByDrawableId, bake.name, nowMillis = 0L, obfuscateKey = 0)
			val written = Cmo3.write(converted.model)
			File(exportDirectory, "${bake.name}LiftedBakeExportTest.cmo3").writeBytes(written)
			val root = rootOf(written)

			val notices = converted.report.notices.map { notice -> notice.toString() }
			val storedNotices = asStored.report.notices.map { notice -> notice.toString() }

			if (notices != storedNotices) {
				failures.add("${bake.name}: the report differs from the bake's as stored: ${(notices - storedNotices.toSet()).take(3)} added, ${(storedNotices - notices.toSet()).take(3)} gone")
			}

			// As stored, the file holds what the bake converts to with its chains left alone, but for where a chain's
			// meshes rest on the canvas and which piece of art each drawable is counted as.
			val held = Cmo3Import.fromModelSource(root)
			val bakeHeld = Cmo3Import.fromModelSource(rootOf(Cmo3.write(asStored.model)))
			val difference = diffPuppetModels(held, bakeHeld)
			val segmentIds = bake.lift.lifted.flatMapTo(HashSet()) { chain -> chain.segmentIds }
			val otherDrawables =
				difference.drawables.filterNot { entry ->
					entry is EntityDiff.Changed && (entry.fields - DrawableField.ATLAS_TILE).let { fields -> fields.isEmpty() || (fields == setOf(DrawableField.MESH_POSITIONS) && entry.id in segmentIds) }
				}

			if (!difference.copy(drawables = otherDrawables).isEmpty) {
				failures.add("${bake.name}: as stored, the file is not the bake's: ${describe(difference.copy(drawables = otherDrawables))}")
			}

			// A segment rests where its merged mesh does, which is no farther from where the bake's own copy rests
			// than a bake's copies of one vertex are from each other.
			val bakeHeldById = bakeHeld.drawables.associateBy { drawable -> drawable.id }
			val moved = difference.drawables.filter { entry -> entry is EntityDiff.Changed && DrawableField.MESH_POSITIONS in entry.fields }.map { entry -> entry.id }
			val farthest =
				moved.maxOfOrNull { segmentId ->
					val canvas = checkNotNull(held.drawables.first { drawable -> drawable.id == segmentId }.mesh).positions
					val bakeCanvas = checkNotNull(bakeHeldById.getValue(segmentId).mesh).positions

					canvas.indices.maxOf { componentIndex -> abs(canvas[componentIndex] - bakeCanvas[componentIndex]) }
				} ?: 0f

			if (farthest > MOC_SKINNING_REST_TOLERANCE) {
				failures.add("${bake.name}: a segment rests $farthest px from where its bake has it")
			}

			// Merged again, it is the session.
			val merged = Cmo3Import.importModelSource(root, liftSkinning = true)

			if (merged.refusedChains.isNotEmpty()) {
				failures.add("${bake.name}: ${merged.refusedChains.size} chains do not merge again: ${merged.refusedChains.first().violations.take(3).map { violation -> violation.description }}")
			}

			if (merged.liftedChains.map { chain -> chain.drawableId to chain.segmentIds }.toSet() != bake.lift.lifted.map { chain -> chain.drawableId to chain.segmentIds }.toSet()) {
				failures.add("${bake.name}: merges ${merged.liftedChains.map { chain -> chain.drawableId.raw }} again where the bake merged ${bake.lift.lifted.map { chain -> chain.drawableId.raw }}")
			}

			val againstSession = diffPuppetModels(merged.puppet, converted.puppet)

			if (!againstSession.isEmpty) {
				failures.add("${bake.name}: merged again, the file is not the session: ${describe(againstSession)}")
			}

			// A chain is one piece of art: its meshes name one model image, and no two chains the same one.
			chainArtFault(root, bake.lift.lifted.map { chain -> chain.segmentIds + listOfNotNull(chain.originalId) })?.let { fault -> failures.add("${bake.name}: $fault") }

			report.append("| ${bake.name} | ${bake.lift.lifted.size} | ${bake.lift.lifted.sumOf { chain -> chain.segmentIds.size }} | ${merged.liftedChains.size} | ${moved.size} | $farthest |\n")
		}

		println(report)
		assertEquals(emptyList(), failures, "merged bakes converted to CMO3")
	}

	/**
	 * A merged drawable a session renamed converts under its new name.  A bake's chain usually has no mesh it was cut
	 * from, and then the name is written onto its first segment, where the merge reads it from.
	 */
	@Test
	fun aRenamedMergedBakeDrawableConvertsUnderItsNewName() {
		val bakes = bakes()

		if (bakes.isEmpty()) {
			skipTest("moc3.samples holds no bake with a chain and its pages on disk; skipping the lifted bake conversion")
		}

		val failures = ArrayList<String>()
		var withNoHiddenMesh = 0

		for (bake in bakes) {
			val skinnedIds = bake.lift.lifted.mapTo(HashSet()) { chain -> chain.drawableId }
			val session = bake.lift.puppet.copy(drawables = bake.lift.puppet.drawables.map { drawable -> if (drawable.id in skinnedIds) drawable.copy(name = "${drawable.name} (edited)") else drawable })
			val storedChains = StoredChains(bake.stored, bake.lift.puppet, bake.lift.lifted)
			val converted = Cmo3Conversion.freshCmo3(session, bake.pages, bake.pageIndexByDrawableId, bake.name, nowMillis = 0L, obfuscateKey = 0, storedChains = storedChains)
			val merged = Cmo3Import.importModelSource(rootOf(Cmo3.write(converted.model)), liftSkinning = true)
			val nameById = merged.puppet.drawables.associate { drawable -> drawable.id to drawable.name }
			withNoHiddenMesh += bake.lift.lifted.count { chain -> chain.originalId == null }

			for (drawable in session.drawables) {
				if (drawable.id in skinnedIds && nameById[drawable.id] != drawable.name) {
					failures.add("${bake.name}: ${drawable.id.raw} reads back as ${nameById[drawable.id]} where the session named it ${drawable.name}")
				}
			}
		}

		assertEquals(emptyList(), failures, "renamed merged drawables, converted")
		assertTrue(withNoHiddenMesh > 0, "the corpus holds a chain with no mesh it was cut from")
	}

	/**
	 * With no bake at hand, as when the merged puppet was saved as a document of its own and opened again, each skin
	 * is written as the Skinning command would write it, and every drawable still finds its art.
	 */
	@Test
	fun aMergedBakeConvertsWithNoBakeAtHand() {
		val bakes = bakes()

		if (bakes.isEmpty()) {
			skipTest("moc3.samples holds no bake with a chain and its pages on disk; skipping the lifted bake conversion")
		}

		val failures = ArrayList<String>()

		for (bake in bakes) {
			val converted = Cmo3Conversion.freshCmo3(bake.lift.puppet, bake.pages, bake.pageIndexByDrawableId, bake.name, nowMillis = 0L, obfuscateKey = 0)
			val asStored = Cmo3Conversion.freshCmo3(bake.stored, bake.pages, bake.pageIndexByDrawableId, bake.name, nowMillis = 0L, obfuscateKey = 0)
			val root = rootOf(Cmo3.write(converted.model))
			val notices = converted.report.notices.map { notice -> notice.toString() }
			val storedNotices = asStored.report.notices.map { notice -> notice.toString() }

			if (notices != storedNotices) {
				failures.add("${bake.name}: the report differs from the bake's as stored: ${(notices - storedNotices.toSet()).take(3)} added, ${(storedNotices - notices.toSet()).take(3)} gone")
			}

			val merged = Cmo3Import.importModelSource(root, liftSkinning = true)
			val skinnedIds = bake.lift.lifted.mapTo(HashSet()) { chain -> chain.drawableId }

			if (merged.refusedChains.isNotEmpty() || merged.liftedChains.mapTo(HashSet()) { chain -> chain.drawableId } != skinnedIds) {
				failures.add("${bake.name}: merges ${merged.liftedChains.map { chain -> chain.drawableId.raw }} again, refusing ${merged.refusedChains.size}, where the session holds ${skinnedIds.map { id -> id.raw }}")
			}

			// The session's drawable samples through the bake's first segment, which this file never held.
			val againstSession = diffPuppetModels(merged.puppet, converted.puppet)
			val otherDrawables = againstSession.drawables.filterNot { entry -> entry is EntityDiff.Changed && entry.id in skinnedIds && entry.fields == setOf(DrawableField.TEXTURE_SOURCE) }

			if (!againstSession.copy(drawables = otherDrawables).isEmpty) {
				failures.add("${bake.name}: merged again, the file is not the session: ${describe(againstSession.copy(drawables = otherDrawables))}")
			}

			chainArtFault(root, merged.liftedChains.map { chain -> chain.segmentIds + listOfNotNull(chain.originalId) })?.let { fault -> failures.add("${bake.name}: $fault") }
		}

		assertEquals(emptyList(), failures, "merged bakes converted to CMO3 with no bake at hand")
	}
}