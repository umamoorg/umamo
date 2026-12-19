package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.rename
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.testkit.requireSample
import org.umamo.ui.transform.deleteSelectionKeepingRest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The skinning merge through the document loaders and the CMO3 export, as the app runs them.  A file loads as it is
 * stored unless the loader is asked to merge, and then its chains load as skinned drawables that draw from the
 * file's own pages.  A merged CMO3 document exports untouched as the file it was read from, exports a change that
 * stands beside its chains, and writes nothing of a session that changed a chain, saying which drawable stopped it.
 * A chain the import could not merge stays on the document for the shell to report.
 *
 * The export of the change beside the chains is kept under build/skin-lift for the shape gate and the official
 * editor, and so is the file with a chain that does not merge, for opening by hand.
 */
class LiftedSkinDocumentTest {
	private val exportDirectory = File("build/skin-lift")
	private val leftId = DrawableId("ArtMesh1")
	private val rightId = DrawableId("ArtMesh2")
	private val upperBone = DeformerId("Upper")
	private val lowerBone = DeformerId("Lower")

	private fun mainXmlOf(cmo3Bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content

	private fun loadCmo3(bytes: ByteArray, name: String, liftSkinning: Boolean): Cmo3Document =
		assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(bytes, name, "/rigs/$name", liftSkinning = liftSkinning)).document)

	private fun skinnedOf(puppet: PuppetModel): List<Drawable> = puppet.drawables.filter { drawable -> drawable.skin != null }

	private fun stoppedBy(vararg names: String): List<ExportNotice> =
		listOf(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.LiftedChainChanged(names.toList())))

	@Test
	fun aCmo3LoadsAsStoredUnlessAskedToMerge() {
		val file = requireSample("cmo3.sample")
		val bytes = file.readBytes()
		val stored = loadCmo3(bytes, file.name, liftSkinning = false)
		val merged = loadCmo3(bytes, file.name, liftSkinning = true)
		val skinned = skinnedOf(merged.puppet)

		assertEquals(emptyList(), skinnedOf(stored.puppet), "as stored, nothing is skinned")
		assertEquals(false, stored.liftsSkinning)
		assertEquals(true, merged.liftsSkinning, "the document remembers how it was imported")
		assertTrue(skinned.isNotEmpty(), "the sample holds a skinning chain")
		assertTrue(merged.puppet.drawables.size < stored.puppet.drawables.size, "each chain's segments are one drawable")
		assertEquals(emptyList(), merged.refusedChains, "every chain of the sample merges")
		assertTrue(skinned.all { drawable -> drawable.id.raw in merged.textures.atlasIndexByDrawableId }, "a merged drawable draws from the file's pages")
	}

	/** The loader a picked file goes through takes the same switch, for a CMO3 and for a MOC3 with its family. */
	@Test
	fun aPickedFileLoadsMergedWhenAsked() =
		runBlocking {
			for (property in listOf("cmo3.sample", "moc3.skinnedSample")) {
				val file = requireSample(property)
				val stored = assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(loadDocument(PlatformFile(file))).document)
				val merged = assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(loadDocument(PlatformFile(file), liftSkinning = true)).document)

				assertEquals(emptyList(), skinnedOf(stored.puppet), "${file.name}: as stored, nothing is skinned")
				assertTrue(skinnedOf(merged.puppet).isNotEmpty(), "${file.name}: asked, its chains are skinned drawables")
			}
		}

	@Test
	fun aMergedCmo3ExportsUntouchedAndWithAChangeBesideItsChains() {
		val file = requireSample("cmo3.sample")
		val bytes = file.readBytes()
		val document = loadCmo3(bytes, file.name, liftSkinning = true)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val untouched = renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)

		assertEquals(emptyList(), untouched.report.notices, "an untouched session has nothing to say")
		assertContentEquals(mainXmlOf(bytes), mainXmlOf(untouched.bytes), "and writes main.xml as read")

		// A drawable of no chain and a deformer a chain is weighted to: each has one object of its own in the file.
		val skinned = skinnedOf(document.puppet)
		val beside = document.puppet.drawables.first { drawable -> drawable.skin == null && drawable.isVisible && drawable.mesh != null }
		val bone = assertNotNull(skinned.first().skin).influences.first().deformerId
		session.rename(SelectionTarget.Drawable(beside.id), "${beside.name} (edited)")
		session.rename(SelectionTarget.Deformer(bone), "${bone.raw} (edited)")
		val edited = renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		exportDirectory.mkdirs()
		File(exportDirectory, "${file.nameWithoutExtension}LiftedUnrelatedEditExportTest.cmo3").writeBytes(edited.bytes)

		assertEquals(emptyList(), edited.report.notices, "both changes are written")
		val reopened = loadCmo3(edited.bytes, "gate.cmo3", liftSkinning = true)
		val difference = diffPuppetModels(reopened.puppet, session.model.value)
		assertTrue(difference.isEmpty, "the export reopens as the session has it: drawables ${difference.drawables.take(4)}, deformers ${difference.deformers.take(4)}, parts ${difference.parts.take(4)}")
		assertEquals(skinned.map { drawable -> drawable.id }, skinnedOf(reopened.puppet).map { drawable -> drawable.id }, "with the same chains merged")
		// As stored, the two renames are all that differs, so the chains' own meshes and glue are as the file had them.
		val storedBefore = loadCmo3(bytes, file.name, liftSkinning = false).puppet
		val storedAfter = loadCmo3(edited.bytes, "gate.cmo3", liftSkinning = false).puppet
		val storedDifference = diffPuppetModels(storedBefore, storedAfter)
		assertEquals(listOf(beside.id), storedDifference.drawables.map { entry -> entry.id }, "as stored, one drawable differs")
		assertEquals(listOf(bone), storedDifference.deformers.map { entry -> entry.id }, "and one deformer")
		assertTrue(storedDifference.parts.isEmpty() && storedDifference.glues.isEmpty() && storedDifference.document.isEmpty(), "and nothing else")
	}

	@Test
	fun aMergedCmo3WritesNothingOfASessionThatChangedAChain() {
		val file = requireSample("cmo3.sample")
		val bytes = file.readBytes()
		val document = loadCmo3(bytes, file.name, liftSkinning = true)
		val lifted = skinnedOf(document.puppet).first()
		val beside = document.puppet.drawables.first { drawable -> drawable.skin == null && drawable.isVisible && drawable.mesh != null }

		// The chain's drawable renamed, beside a change that could have been written.
		val renaming = EditorSession(document.puppet, document.liveParams.values)
		renaming.rename(SelectionTarget.Drawable(beside.id), "${beside.name} (edited)")
		renaming.rename(SelectionTarget.Drawable(lifted.id), "Renamed")
		val renamed = renderCmo3Export(document, exportedModelFor(document, renaming), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)

		assertEquals(stoppedBy("Renamed"), renamed.report.notices)
		assertContentEquals(mainXmlOf(bytes), mainXmlOf(renamed.bytes), "main.xml as read, without the change beside the chain either")

		// The chain's drawable deleted, as Delete does it.
		val deleting = EditorSession(document.puppet, document.liveParams.values)
		deleting.setSelection(Selection(setOf(SelectionTarget.Drawable(lifted.id)), SelectionTarget.Drawable(lifted.id)))
		assertTrue(deleting.deleteSelectionKeepingRest(), "the delete is recorded")
		assertTrue(deleting.model.value.drawables.none { drawable -> drawable.id == lifted.id })
		val deleted = renderCmo3Export(document, exportedModelFor(document, deleting), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		val notice = assertIs<ExportNotice.UnsupportedChange>(deleted.report.notices.single())

		assertTrue(lifted.name in assertIs<ExportNoticeReason.LiftedChainChanged>(notice.reason).drawableNames, "the deleted drawable is named: ${notice.reason}")
		assertContentEquals(mainXmlOf(bytes), mainXmlOf(deleted.bytes), "main.xml as read")
	}

	@Test
	fun aMoc3LoadsItsChainsMergedWhenAsked() {
		val mocFile = requireSample("moc3.skinnedSample")
		val directory = mocFile.parentFile
		val bytes = mocFile.readBytes()

		fun load(liftSkinning: Boolean): Moc3Document {
			val load = buildMoc3Document(mocFile.path, mocFile.name, bytes, liftSkinning) { reference -> directory.resolve(reference).takeIf { file -> file.isFile }?.readBytes() }

			return assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(load).document)
		}

		val stored = load(liftSkinning = false)
		val merged = load(liftSkinning = true)
		val skinned = skinnedOf(merged.puppet)

		assertEquals(emptyList(), skinnedOf(stored.puppet), "as stored, nothing is skinned")
		assertTrue(skinned.isNotEmpty(), "the sample's bake holds a skinning chain")
		assertTrue(merged.puppet.drawables.size < stored.puppet.drawables.size, "each chain's segments are one drawable")
		assertTrue(merged.puppet.glues.size < stored.puppet.glues.size, "and their glue is gone")
		assertEquals(emptyList(), merged.refusedChains, "every chain of the sample merges")
		// A merged drawable named after its part samples through the segment the bake binds the art to.
		assertTrue(skinned.all { drawable -> (drawable.textureSourceId ?: drawable.id).raw in merged.textures.atlasIndexByDrawableId }, "a merged drawable draws from the bake's pages")
		assertTrue(skinned.any { drawable -> drawable.textureSourceId != null }, "the sample's bake holds a chain that takes its part's id")
	}

	/**
	 * A glue Umamo wrote onto fresh vertex-id tables looks like a skinning glue when its two meshes have equal vertex
	 * counts and every pair joins equal indices.  The two meshes are not copies of one, so the chain does not merge:
	 * the puppet loads as stored, and the document holds the chain for the shell's notice.
	 */
	@Test
	fun aChainThatDoesNotMergeStaysOnTheDocumentForTheShellToReport() {
		val bytes = lookAlikeGlueCmo3()
		exportDirectory.mkdirs()
		File(exportDirectory, "LookAlikeGlue.cmo3").writeBytes(bytes)
		val unasked = loadCmo3(bytes, "glued.cmo3", liftSkinning = false)
		val asked = loadCmo3(bytes, "glued.cmo3", liftSkinning = true)

		assertEquals(emptyList(), unasked.refusedChains, "nothing is reported unless the import is asked to merge")
		assertEquals(listOf(listOf(leftId, rightId)), asked.refusedChains.map { chain -> chain.segmentIds })
		assertTrue(asked.refusedChains.single().violations.isNotEmpty(), "with its reasons")
		assertTrue(diffPuppetModels(unasked.puppet, asked.puppet).isEmpty, "the puppet loads as stored")
		assertEquals(emptyList(), skinnedOf(asked.puppet))
	}

	/**
	 * A CMO3 of two quads under two bones, welded by a glue whose pairs join equal vertex indices.
	 *
	 * @return ByteArray The file.
	 */
	private fun lookAlikeGlueCmo3(): ByteArray {
		val puppet =
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = listOf(bone(upperBone, null), bone(lowerBone, upperBone)),
				drawables = listOf(quad(leftId, upperBone, 1f, 0f), quad(rightId, lowerBone, 9f, 0.5f)),
				rootChildren = listOf(OrgChild.Drawable(leftId), OrgChild.Drawable(rightId)),
				rootPartId = null,
				glues = listOf(Glue(leftId, rightId, listOf(GluePair(1, 1, 0.5f, 0.5f), GluePair(2, 2, 0.5f, 0.5f)))),
				canvasWidth = 16f,
				canvasHeight = 16f,
				worldOriginX = 8f,
				worldOriginZ = -8f,
				runtimeTarget = RuntimeTarget.Cubism53,
			)
		val page = PngCodec.write(RasterImage(16, 16, ByteArray(16 * 16 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))
		val converted =
			Cmo3Conversion.freshCmo3(
				puppet = puppet,
				pages = listOf(Cmo3PageImage(page, 16, 16)),
				pageIndexByDrawableId = mapOf(leftId.raw to 0, rightId.raw to 0),
				modelName = "glued",
				nowMillis = 0L,
				obfuscateKey = 0,
			)

		return Cmo3.write(converted.model)
	}

	/**
	 * A quad on the 16 px canvas, sampling its own half of the page.
	 *
	 * @param DrawableId id The drawable.
	 * @param DeformerId parent Its bone.
	 * @param Float left Its left edge on the canvas.
	 * @param Float uLeft The left edge of the half of the page it samples.
	 * @return Drawable The quad.
	 */
	private fun quad(id: DrawableId, parent: DeformerId, left: Float, uLeft: Float): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(left, 2f, left + 6f, 2f, left + 6f, 8f, left, 8f), floatArrayOf(uLeft, 0f, uLeft + 0.5f, 0f, uLeft + 0.5f, 1f, uLeft, 1f), intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
		)

	/**
	 * An unkeyed bone at the canvas's middle.
	 *
	 * @param DeformerId id The bone.
	 * @param DeformerId? parent The bone it hangs from.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(8f, 8f, 0f, 1f)))),
			length = 4f,
		)
}