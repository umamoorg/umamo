package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.PuppetDiff
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.withDerivedRenderRoot
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The CMO3 export of a session whose import merged the file's skinning chains, over every corpus file that holds
 * one.  An untouched session writes main.xml as read.  A session that changed only what stands beside the chains
 * exports those changes, and the file reopens both ways: merged, as the session has it, and as stored, with every
 * segment, glue, and part of every chain as the file had them.  A session that changed something an export would
 * have to write onto a chain writes main.xml as read and says which drawables stopped it.
 *
 * The exports of the second kind are kept under build/skin for the shape gate and the official editor.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class LiftedExportCorpusTest {
	private val exportDirectory = File("build/skin")

	/**
	 * One corpus file, read for an export.
	 *
	 * @property String name The file name without its extension.
	 * @property ByteArray bytes The file.
	 * @property SkinningCorpusFile imports The file imported as stored and with its chains merged.
	 */
	private class Sample(val name: String, val bytes: ByteArray, val imports: SkinningCorpusFile) {
		/** The puppet with the file's chains merged. */
		val lifted: PuppetModel get() = checkNotNull(imports.lifted).puppet

		/** The chains that merged. */
		val chains: List<LiftedChain> get() = checkNotNull(imports.lifted).liftedChains

		/** The puppet as the file stores it. */
		val stored: PuppetModel get() = checkNotNull(imports.puppet)
	}

	/**
	 * A session's changes to what stands beside the chains, named by ids both imports of a file hold.
	 *
	 * @property DrawableId renamedDrawable A drawable of no chain, renamed.
	 * @property DrawableId deletedDrawable A drawable of no chain that nothing names, deleted.
	 * @property PartId? reversedPart A part no chain stands in, its children reversed; null when the file has none.
	 * @property DeformerId renamedBone A deformer one of the chains is weighted to, renamed.
	 */
	private class BesideEdits(val renamedDrawable: DrawableId, val deletedDrawable: DrawableId, val reversedPart: PartId?, val renamedBone: DeformerId)

	private fun samples(): List<Sample> {
		val fileByName = SkinningCorpus.cmo3Files.associateBy { file -> file.nameWithoutExtension }
		val samples = SkinningCorpus.skinnedFiles.filter { file -> file.lifted?.liftedChains?.isNotEmpty() == true }.map { file -> Sample(file.name, fileByName.getValue(file.name).readBytes(), file) }

		if (samples.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the lifted export gate")
		}

		return samples
	}

	private fun mainXmlOf(cmo3Bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content

	private fun rootOf(model: Cmo3Model): CModelSource = assertIs<CModelSource>(model.root)

	/** The id of the child list a drawable stands in; null is the root's. */
	private fun PuppetModel.listHolding(id: DrawableId): PartId? = parts.firstOrNull { part -> OrgChild.Drawable(id) in part.children }?.id

	private fun PuppetModel.withoutDrawable(id: DrawableId): PuppetModel =
		copy(
			drawables = drawables.filter { drawable -> drawable.id != id }.map { drawable -> if (id in drawable.maskedBy) drawable.copy(maskedBy = drawable.maskedBy - id) else drawable },
			parts =
				parts.map { part ->
					val children = part.children.filter { child -> child != OrgChild.Drawable(id) }
					val masks = part.composite.maskedBy - id

					if (children.size == part.children.size && masks.size == part.composite.maskedBy.size) part else part.copy(children = children, composite = part.composite.copy(maskedBy = masks))
				},
			rootChildren = rootChildren.filter { child -> child != OrgChild.Drawable(id) },
			glues = glues.filter { glue -> glue.meshA != id && glue.meshB != id },
		).withDerivedRenderRoot()

	private fun PuppetModel.withDrawableRenamed(id: DrawableId): PuppetModel = copy(drawables = drawables.map { drawable -> if (drawable.id == id) drawable.copy(name = "${drawable.name} (edited)") else drawable })

	private fun PuppetModel.withChildrenReversed(partId: PartId?): PuppetModel =
		if (partId == null) {
			copy(rootChildren = rootChildren.reversed()).withDerivedRenderRoot()
		} else {
			copy(parts = parts.map { part -> if (part.id == partId) part.copy(children = part.children.reversed()) else part }).withDerivedRenderRoot()
		}

	private fun PuppetModel.withDeformerRenamed(id: DeformerId): PuppetModel =
		copy(
			deformers =
				deformers.map { deformer ->
					when {
						deformer.id != id -> deformer
						deformer is Deformer.Warp -> deformer.copy(name = "${deformer.name} (edited)")
						deformer is Deformer.Rotation -> deformer.copy(name = "${deformer.name} (edited)")
						else -> deformer
					}
				},
		)

	/**
	 * Picks changes that stand beside every chain of a file: nothing a chain holds, no list a chain stands in, and
	 * nothing a glue or a mask names, so each has one file object of its own to be written onto.
	 *
	 * @param Sample sample The file.
	 * @return BesideEdits The changes.
	 */
	private fun besideEditsOf(sample: Sample): BesideEdits {
		val lifted = sample.lifted
		val chainLists = sample.chains.flatMapTo(HashSet()) { chain -> chain.childLists }
		val liftedIds = sample.chains.mapTo(HashSet()) { chain -> chain.drawableId }
		val named = HashSet<DrawableId>()
		lifted.drawables.flatMapTo(named) { drawable -> drawable.maskedBy }
		lifted.parts.flatMapTo(named) { part -> part.composite.maskedBy }
		lifted.glues.flatMapTo(named) { glue -> listOf(glue.meshA, glue.meshB) }
		val free = lifted.drawables.filter { drawable -> drawable.isVisible && drawable.mesh != null && drawable.id !in liftedIds && drawable.id !in named && lifted.listHolding(drawable.id) !in chainLists }
		val deleted = free.first()
		val renamed = free.first { drawable -> drawable.id != deleted.id }
		val reversed = lifted.parts.firstOrNull { part -> part.id !in chainLists && part.children.size >= 2 && part.id != lifted.listHolding(deleted.id) }
		val bone = assertNotNull(lifted.drawables.first { drawable -> drawable.id == sample.chains.first().drawableId }.skin).influences.first().deformerId

		return BesideEdits(renamed.id, deleted.id, reversed?.id, bone)
	}

	private fun PuppetModel.with(edits: BesideEdits): PuppetModel {
		val renamed = withDrawableRenamed(edits.renamedDrawable).withDeformerRenamed(edits.renamedBone).withoutDrawable(edits.deletedDrawable)

		return if (edits.reversedPart == null) renamed else renamed.withChildrenReversed(edits.reversedPart)
	}

	private fun describe(diff: PuppetDiff): String =
		"parameters ${diff.parameters.size}, groups ${diff.parameterGroups.size}, parts ${diff.parts.take(4)}, deformers ${diff.deformers.take(4)}, drawables ${diff.drawables.take(4)}, " +
			"glues ${diff.glues.take(4)}, tiles ${diff.atlasTiles.size}, document ${diff.document}"

	@Test
	fun anUntouchedLiftedSessionWritesTheFileAsRead() {
		for (sample in samples()) {
			val target = Cmo3.read(sample.bytes)
			val report = Cmo3Export.apply(sample.lifted, target, liftSkinning = true)

			assertEquals(emptyList(), report.notices, "${sample.name}: an untouched session has nothing to say")
			assertContentEquals(mainXmlOf(sample.bytes), mainXmlOf(Cmo3.write(target)), "${sample.name}: main.xml as read")
			// Probe sanity: against the file as stored, the merged session is a session full of changes.
			assertTrue(!diffPuppetModels(sample.stored, sample.lifted).isEmpty, "${sample.name}: the merged import differs from the stored one")
		}
	}

	@Test
	fun changesBesideTheChainsExportAndReopenBothWays() {
		val report = StringBuilder("## Changes beside the chains, exported\n\n| File | Chains | Renamed | Deleted | Reversed | Renamed bone | Notices |\n| --- | --- | --- | --- | --- | --- | --- |\n")

		for (sample in samples()) {
			val edits = besideEditsOf(sample)
			val session = sample.lifted.with(edits)
			val target = Cmo3.read(sample.bytes)
			val exported = Cmo3Export.apply(session, target, liftSkinning = true)
			val written = Cmo3.write(target)
			exportDirectory.mkdirs()
			File(exportDirectory, "${sample.name}LiftedUnrelatedEditExportTest.cmo3").writeBytes(written)
			report.append("| ${sample.name} | ${sample.chains.size} | ${edits.renamedDrawable.raw} | ${edits.deletedDrawable.raw} | ${edits.reversedPart?.raw} | ${edits.renamedBone.raw} | ${exported.notices.size} |\n")

			assertEquals(emptyList(), exported.notices, "${sample.name}: every change is written")
			assertTrue(!mainXmlOf(sample.bytes).contentEquals(mainXmlOf(written)), "${sample.name}: the file changed")
			val reopened = rootOf(Cmo3.read(written))
			val mergedAgain = Cmo3Import.importModelSource(reopened, liftSkinning = true)
			val asMerged = diffPuppetModels(mergedAgain.puppet, session)
			assertTrue(asMerged.isEmpty, "${sample.name}: reopened merged, it is the session: ${describe(asMerged)}")
			assertEquals(sample.chains.map { chain -> chain.drawableId }, mergedAgain.liftedChains.map { chain -> chain.drawableId }, "${sample.name}: the same chains merge")
			assertEquals(emptyList(), mergedAgain.refusedChains, "${sample.name}: and none is refused")
			// As stored, the file differs from the one read only by the same changes, so every segment, glue, and
			// part of every chain is as it was.
			val asStored = diffPuppetModels(Cmo3Import.fromModelSource(reopened), sample.stored.with(edits))
			assertTrue(asStored.isEmpty, "${sample.name}: reopened as stored, only the changes differ: ${describe(asStored)}")
		}

		println(report)
	}

	@Test
	fun aChangeThatReachesAChainWritesTheFileAsRead() {
		var reversedLists = 0

		for (sample in samples()) {
			val lifted = sample.lifted
			val chain = sample.chains.first()
			val liftedId = chain.drawableId
			val nameOf = lifted.drawables.associate { drawable -> drawable.id to drawable.name }
			val list = lifted.listHolding(liftedId)
			// Every chain standing in the list, in the import's order: a rebuilt list reaches them all.
			val inList = sample.chains.filter { other -> list in other.childLists }.map { other -> nameOf.getValue(other.drawableId) }
			val beside = besideEditsOf(sample).renamedDrawable
			val sessions =
				buildList {
					add(Triple("renamed", lifted.withDrawableRenamed(liftedId), listOf("${nameOf.getValue(liftedId)} (edited)")))
					add(Triple("deleted", lifted.withoutDrawable(liftedId), inList))
					val reversed = lifted.withChildrenReversed(list)

					if (!diffPuppetModels(lifted, reversed).isEmpty) {
						reversedLists++
						add(Triple("its list reversed", reversed, inList))
					}
				}

			for ((label, session, stoppedBy) in sessions) {
				val target = Cmo3.read(sample.bytes)
				// A change beside the chain rides along: it is not written either.
				val exported = Cmo3Export.apply(session.withDrawableRenamed(beside), target, liftSkinning = true)
				val expected: ExportNotice = ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.LiftedChainChanged(stoppedBy))

				assertEquals(listOf(expected), exported.notices, "${sample.name}, $label: one notice naming what stopped it")
				assertContentEquals(mainXmlOf(sample.bytes), mainXmlOf(Cmo3.write(target)), "${sample.name}, $label: main.xml as read")
			}
		}

		assertTrue(reversedLists > 0, "at least one file has a chain standing in a list of two or more")
	}
}