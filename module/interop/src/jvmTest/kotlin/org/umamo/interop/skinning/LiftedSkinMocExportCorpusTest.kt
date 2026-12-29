package org.umamo.interop.skinning

import org.umamo.format.moc3.Moc3
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A puppet with its skinning chains merged, exported to a MOC3.  A MOC3 holds no weights, so each skin is written
 * back as segments welded by glue (docs/format/MOC3.md §5.6).
 *
 * With the file the skins were merged from at hand, a bake or a project, the export is byte for byte the one that
 * file gives with its chains left alone, so every segment, part, and glue id a sidecar could name is the file's.
 * With none at hand each skin is written as the Skinning command's bake holds one, and the written file's chains
 * merge again.
 *
 * Corpus-gated: skips when `moc3.samples` and `cmo3.probe` hold no file with a chain.
 */
class LiftedSkinMocExportCorpusTest {
	/**
	 * The first byte at which two files differ, for a failure's message.
	 *
	 * @param ByteArray expected The file wanted.
	 * @param ByteArray actual   The file written.
	 * @return String Their sizes and where they part.
	 */
	private fun firstDifference(expected: ByteArray, actual: ByteArray): String {
		val limit = minOf(expected.size, actual.size)
		val offset = (0 until limit).firstOrNull { byteIndex -> expected[byteIndex] != actual[byteIndex] } ?: limit

		return "sizes ${expected.size} and ${actual.size}, first difference at byte $offset"
	}

	/**
	 * A file's own report as the merged puppet's export gives it: what is found on a segment is said of the drawable
	 * its chain was merged into, once.  A segment left alone counts the sides of a neighbor's triangles as loose edges
	 * of its own, which they are not once the two are one mesh, so no segment is named for its loose edges.
	 *
	 * @param List<ExportNotice> notices The report of the file exported with its chains left alone.
	 * @param PuppetModel        stored  The puppet of that file.
	 * @param List<LiftedChain>  chains  The record of each merged chain.
	 * @return List<ExportNotice> The report to expect of the merged puppet.
	 */
	private fun saidOfTheSkinnedDrawable(notices: List<ExportNotice>, stored: PuppetModel, chains: List<LiftedChain>): List<ExportNotice> {
		val skinnedBySegment = HashMap<String, String>()
		val segmentNames = chains.flatMap { chain -> chain.segmentIds }.mapTo(HashSet()) { segmentId -> stored.drawables.first { drawable -> drawable.id == segmentId }.name }

		for (chain in chains) {
			chain.segmentIds.forEach { segmentId -> skinnedBySegment[segmentId.raw] = chain.drawableId.raw }
		}

		return notices
			.mapNotNull { notice ->
				val edged = (notice as? ExportNotice.UnsupportedChange)?.reason as? ExportNoticeReason.LooseEdgesDropped

				if (edged != null) {
					val others = edged.drawableNames.filter { name -> name !in segmentNames }

					return@mapNotNull if (others.isEmpty()) null else notice.copy(reason = ExportNoticeReason.LooseEdgesDropped(others))
				}

				val skinnedId = (notice as? ExportNotice.UnsupportedChange)?.takeIf { finding -> finding.category == ExportEntityCategory.Drawable }?.subject?.let(skinnedBySegment::get)

				if (skinnedId == null) notice else (notice as ExportNotice.UnsupportedChange).copy(subject = skinnedId)
			}.distinct()
	}

	@Test
	fun aMergedBakeExportsTheFileItsBakeDoes() {
		val bakes = SkinningCorpus.mocFiles.map { mocFile -> mocFile to liftMocSkinning(mocFile.puppet) }.filter { (_, lift) -> lift.lifted.isNotEmpty() }

		if (bakes.isEmpty()) {
			skipTest("moc3.samples holds no bake with a chain; skipping the merged bake's MOC3 export")
		}

		val failures = ArrayList<String>()

		for ((mocFile, lift) in bakes) {
			val asStored = Moc3Export.toMocDocument(mocFile.puppet)
			val merged = Moc3Export.toMocDocument(lift.puppet, storedChains = StoredChains(mocFile.puppet, lift.puppet, lift.lifted))
			val expected = Moc3.write(asStored.document)
			val written = Moc3.write(merged.document)

			if (!written.contentEquals(expected)) {
				failures.add("${mocFile.name}: the merged bake's export is not its bake's: ${firstDifference(expected, written)}")
			}

			val expectedNotices = saidOfTheSkinnedDrawable(asStored.report.notices, mocFile.puppet, lift.lifted)

			if (merged.report.notices != expectedNotices) {
				failures.add("${mocFile.name}: the report differs: ${(merged.report.notices - expectedNotices.toSet()).take(3)} added, ${(expectedNotices - merged.report.notices.toSet()).take(3)} gone")
			}
		}

		println("merged bakes exported as their bakes: ${bakes.size} files, ${bakes.sumOf { (_, lift) -> lift.lifted.size }} chains")
		assertEquals(emptyList(), failures, "merged bakes exported to MOC3")
	}

	@Test
	fun aMergedProjectExportsTheFileItsProjectDoes() {
		val projects = SkinningCorpus.skinnedFiles.filter { file -> file.lifted?.liftedChains?.isNotEmpty() == true }

		if (projects.isEmpty()) {
			skipTest("cmo3.probe lists no project with a chain; skipping the merged project's MOC3 export")
		}

		val failures = ArrayList<String>()

		for (project in projects) {
			val lifted = checkNotNull(project.lifted)
			val asStored = Moc3Export.toMocDocument(checkNotNull(project.puppet))
			val merged = Moc3Export.toMocDocument(lifted.puppet, storedChains = lifted.storedChains)
			val expected = Moc3.write(asStored.document)
			val written = Moc3.write(merged.document)

			if (!written.contentEquals(expected)) {
				failures.add("${project.name}: the merged project's export is not its project's: ${firstDifference(expected, written)}")
			}

			val expectedNotices = saidOfTheSkinnedDrawable(asStored.report.notices, checkNotNull(project.puppet), lifted.liftedChains)

			if (merged.report.notices != expectedNotices) {
				failures.add("${project.name}: the report differs: ${(merged.report.notices - expectedNotices.toSet()).take(3)} added, ${(expectedNotices - merged.report.notices.toSet()).take(3)} gone")
			}
		}

		println("merged projects exported as their projects: ${projects.size} files, ${projects.sumOf { project -> project.lifted?.liftedChains?.size ?: 0 }} chains")
		assertEquals(emptyList(), failures, "merged projects exported to MOC3")
	}

	/**
	 * With no file at hand and hidden meshes left out, as the export dialog leaves them, a written chain is its
	 * segments, their glue, and their part, and the file's own import merges it again under the drawable's id.
	 */
	@Test
	fun aMergedBakeExportsWithNoBakeAtHandAndMergesAgain() {
		val bakes = SkinningCorpus.mocFiles.map { mocFile -> mocFile to liftMocSkinning(mocFile.puppet) }.filter { (_, lift) -> lift.lifted.isNotEmpty() }

		if (bakes.isEmpty()) {
			skipTest("moc3.samples holds no bake with a chain; skipping the merged bake's MOC3 export")
		}

		val failures = ArrayList<String>()

		for ((mocFile, lift) in bakes) {
			val skinnedIds = lift.lifted.mapTo(HashSet()) { chain -> chain.drawableId }
			val exported = Moc3Export.toMocDocument(lift.puppet, options = Moc3ExportOptions(exportHiddenDrawables = false))
			val again = liftMocSkinning(restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(Moc3.write(exported.document)), null)))
			val leftOut = exported.report.notices.filter { notice -> notice is ExportNotice.UnsupportedChange && notice.reason == ExportNoticeReason.HiddenDrawableOmittedByExportOption && notice.subject in skinnedIds.map { id -> id.raw } }

			if (leftOut.isNotEmpty()) {
				failures.add("${mocFile.name}: ${leftOut.size} skinned drawables are reported as left out for being hidden")
			}

			if (again.refused.isNotEmpty() || again.lifted.mapTo(HashSet()) { chain -> chain.drawableId } != skinnedIds) {
				failures.add("${mocFile.name}: merges ${again.lifted.map { chain -> chain.drawableId.raw }} again, refusing ${again.refused.map { chain -> chain.violations.take(2).map { violation -> violation.description } }}, where the session holds ${skinnedIds.map { id -> id.raw }}")
			}
		}

		assertEquals(emptyList(), failures, "merged bakes exported to MOC3 with no bake at hand")
	}
}