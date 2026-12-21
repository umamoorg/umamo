package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.mesh.commitMeshTopology
import org.umamo.edit.parameter.deleteParameter
import org.umamo.edit.property.setSourceLayerDisplay
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.edit.structure.rename
import org.umamo.format.atlas.AtlasPackOptions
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
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.model.repack.repackPageSizeOf
import org.umamo.ui.model.repack.runAtlasRepack
import org.umamo.ui.transform.deleteSelectionKeepingRest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The skinning merge through the document loaders and the CMO3 export, as the app runs them.  A file loads as it is
 * stored unless the loader is asked to merge, and then its chains load as skinned drawables that draw from the
 * file's own pages.  A merged CMO3 document exports untouched as the file it was read from, exports a change that
 * stands beside its chains, and exports what a session's own operations did to a chain onto the chain's segments,
 * reopening as the session left it.  A chain the import could not merge stays on the document for the shell to
 * report.
 *
 * The exports are kept under build/skin-lift for the shape gate and the official editor, and so is the file with a
 * chain that does not merge, for opening by hand.
 */
class LiftedSkinDocumentTest {
	private val exportDirectory = File("build/skin-lift")
	private val leftId = DrawableId("ArtMesh1")
	private val rightId = DrawableId("ArtMesh2")
	private val upperBone = DeformerId("Upper")
	private val lowerBone = DeformerId("Lower")

	/** An id as the official editor takes one: letters, digits, and "_" alone, 63 characters or less, no digit first. */
	private val editorId = Regex("[A-Za-z_][A-Za-z0-9_]{0,62}")

	// CMO3: every id class (CDrawableId, CDeformerId, CPartId, CAffecterId, CParameterId, ...) attribute idstr
	private val idAttribute = Regex("idstr=\"([^\"]*)\"")

	private fun mainXmlOf(cmo3Bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content

	private fun loadCmo3(bytes: ByteArray, name: String, liftSkinning: Boolean): Cmo3Document =
		assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(bytes, name, "/rigs/$name", liftSkinning = liftSkinning)).document)

	private fun skinnedOf(puppet: PuppetModel): List<Drawable> = puppet.drawables.filter { drawable -> drawable.skin != null }

	/**
	 * The puppet with each skinned drawable's triangles in one fixed order, and no drawable of [created] sampling
	 * through another.  A file draws a skinned mesh segment by segment and binds each drawable's art to the drawable.
	 *
	 * @param PuppetModel puppet The puppet.
	 * @param Set<DrawableId> created The drawables a session made.
	 * @return PuppetModel The puppet as it compares with one read from a file.
	 */
	private fun asAFileGivesIt(puppet: PuppetModel, created: Set<DrawableId> = emptySet()): PuppetModel =
		puppet.copy(
			drawables =
				puppet.drawables.map { drawable ->
					val mesh = drawable.mesh
					val bound = if (drawable.id in created) drawable.copy(textureSourceId = null) else drawable

					if (drawable.skin == null || mesh == null) {
						bound
					} else {
						val sorted = mesh.indices.asList().chunked(3).sortedWith(compareBy({ triangle -> triangle[0] }, { triangle -> triangle[1] }, { triangle -> triangle[2] })).flatten().toIntArray()

						bound.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, sorted))
					}
				},
		)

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

	/**
	 * What a session's own operations do to a chain goes onto the chain's segments, glue, and part, and the file
	 * reopens as the session left it.
	 */
	@Test
	fun aMergedCmo3ExportsWhatASessionDidToAChain() {
		val file = requireSample("cmo3.sample")
		val bytes = file.readBytes()
		val document = loadCmo3(bytes, file.name, liftSkinning = true)
		val lifted = skinnedOf(document.puppet).first()
		val liftedTarget = SelectionTarget.Drawable(lifted.id)
		val mesh = assertNotNull(lifted.mesh)
		val skin = assertNotNull(lifted.skin)
		val lastDeformer = skin.influences.last().deformerId
		// Two corners of one triangle that the same deformers hold, so a merge of them has weights to give the survivor.
		val holdersOf = (0 until mesh.vertexCount).map { vertexIndex -> skin.influences.filter { influence -> vertexIndex in influence.vertices }.map { influence -> influence.deformerId } }
		val mergeable = mesh.indices.asList().chunked(3).firstNotNullOf { triangle -> listOf(triangle[0] to triangle[1], triangle[1] to triangle[2]).firstOrNull { (first, second) -> holdersOf[first] == holdersOf[second] } }
		// A parameter one of the chain's deformers is keyed on.
		val keyedOn =
			skin.influences.firstNotNullOf { influence ->
				when (val deformer = document.puppet.deformerById.getValue(influence.deformerId)) {
					is Deformer.Warp -> deformer.geometryGrid?.axes?.firstOrNull()?.parameterId
					is Deformer.Rotation -> deformer.geometryGrid?.axes?.firstOrNull()?.parameterId
				}
			}
		val cases: List<Pair<String, (EditorSession) -> Unit>> =
			listOf(
				"Renamed" to { session -> session.rename(liftedTarget, "Renamed") },
				"Deleted" to { session ->
					session.setSelection(Selection(setOf(liftedTarget), liftedTarget))
					assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded")
				},
				"VertexMoved" to { session ->
					val moved = mesh.positions.copyOf().also { positions -> positions[0] += 4f }

					session.commitMeshPositions(MeshChange.TransformVertices(mapOf(lifted.id to listOf(0)), ElementEditKind.Grab), mapOf(lifted.id to MeshRestPositions(moved, mesh.localPositions)))
				},
				"VerticesMerged" to { session ->
					val merge = assertNotNull(MeshTopologyOps.mergeVertices(mesh, listOf(mergeable.first, mergeable.second), MergeTarget.AtCenter))

					assertTrue(session.commitMeshTopology("change.mesh.merge", lifted.id, merge), "the skin follows the merge")
				},
				"BoneDeleted" to { session ->
					session.setSelection(Selection(setOf(SelectionTarget.Deformer(lastDeformer)), SelectionTarget.Deformer(lastDeformer)))
					assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded")
				},
				"ParameterDeleted" to { session -> session.deleteParameter(keyedOn) },
				"Duplicated" to { session ->
					session.setSelection(Selection(setOf(liftedTarget), liftedTarget))
					assertTrue(session.duplicateSelectedObjects().isNotEmpty(), "the duplicate is recorded")
				},
				"DisplayModeSwitched" to { session -> session.setSourceLayerDisplay(!document.puppet.rendersFromSourceLayers) },
			)
		val failures = ArrayList<String>()

		for ((label, operation) in cases) {
			val session = EditorSession(document.puppet, document.liveParams.values)
			operation(session)
			val model = exportedModelFor(document, session)
			assertTrue(model !== document.puppet, "$label changed the session's model")
			val exported = renderCmo3Export(document, model, document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
			exportDirectory.mkdirs()
			File(exportDirectory, "${file.nameWithoutExtension}Lifted${label}ExportTest.cmo3").writeBytes(exported.bytes)
			val reopened = loadCmo3(exported.bytes, "gate.cmo3", liftSkinning = true)
			val created = model.drawables.map { drawable -> drawable.id }.toSet() - document.puppet.drawables.map { drawable -> drawable.id }.toSet()
			val difference = diffPuppetModels(asAFileGivesIt(reopened.puppet), asAFileGivesIt(model, created))
			// A mesh the session moved or redrew is named once in the report.  A display mode with no art to show, and a
			// deleted parameter that physics still names, are said of any drawable and any parameter.
			val unexpected =
				exported.report.notices.filterNot { notice ->
					notice is ExportNotice.WeldDivergence ||
						(notice is ExportNotice.UnsupportedChange && (notice.reason == ExportNoticeReason.NoTextureInputForDisplayMode || notice.reason is ExportNoticeReason.PhysicsNamesDeletedParameter))
				}

			if (unexpected.isNotEmpty()) {
				failures.add("$label: ${unexpected.take(3)}")
			}

			if (reopened.refusedChains.isNotEmpty()) {
				failures.add("$label: ${reopened.refusedChains.first().violations.take(3).map { violation -> violation.description }}")
			}

			if (skinnedOf(reopened.puppet).map { drawable -> drawable.id }.toSet() != skinnedOf(model).map { drawable -> drawable.id }.toSet()) {
				failures.add("$label: reopened, ${skinnedOf(reopened.puppet).map { drawable -> drawable.id.raw }} are skinned where the session has ${skinnedOf(model).map { drawable -> drawable.id.raw }}")
			}

			if (!difference.isEmpty) {
				failures.add("$label: reopened, the file is not the session: drawables ${difference.drawables.take(4)}, deformers ${difference.deformers.take(4)}, parts ${difference.parts.take(4)}, glues ${difference.glues.take(4)}, parameters ${difference.parameters.take(4)}, document ${difference.document}")
			}

			val writtenIds = idAttribute.findAll(mainXmlOf(exported.bytes).decodeToString()).map { match -> match.groupValues[1] }.toSet()
			val refusedIds = writtenIds.filterNot(editorId::matches)

			if (refusedIds.isNotEmpty()) {
				failures.add("$label: the file holds ids the official editor reports as invalid: ${refusedIds.take(6)}")
			}

			// The copy's chain is made by the export, its segments' ids and its part's from the copy's own.
			if (label == "Duplicated" && created.none { copyId -> "${copyId.raw}_Skinning" in writtenIds }) {
				failures.add("$label: the copy's part is not among the ids read from the file, ${created.map { copyId -> copyId.raw }}")
			}

			if (label == "Deleted") {
				val stored = loadCmo3(exported.bytes, "gate.cmo3", liftSkinning = false).puppet

				if (stored.parts.any { part -> part.id.raw == "${lifted.id.raw}_Skinning" } || stored.glues.size != loadCmo3(bytes, file.name, liftSkinning = false).puppet.glues.size - (skin.influences.size - 1)) {
					failures.add("$label: as stored, the chain's part or its glue is still in the file")
				}
			}
		}

		assertEquals(emptyList(), failures, "what a session did to a chain is not what the file holds")
	}

	/** A repack moves every piece of art on its page, a chain's with it, and each segment still samples where its art went. */
	@Test
	fun aRepackOfAMergedCmo3MovesEachChainsArtWithItsSegments() =
		runBlocking {
			val file = requireSample("cmo3.sample")
			val bytes = file.readBytes()
			val document = loadCmo3(bytes, file.name, liftSkinning = true)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			var refusal: AtlasRepackReport? = null
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> refusal = report },
					rememberOptions = { _, _ -> },
				)
			runAtlasRepack(host, AtlasPackOptions(maxPageSize = repackPageSizeOf(document.puppet)), areaId = null)
			assertNull(refusal?.refusals?.joinToString { "${it.tileName}: ${it.reason}" }, "the repack refused")
			val repacked = session.model.value
			withTimeout(60_000) {
				while (sessionAtlasPages.binding.value.atlas !== repacked.atlas) {
					yield()
				}
			}
			val prepared = prepareCmo3Export(document, exportedModelFor(document, session), sessionAtlasPages.binding.value.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
			follower.cancel()
			val written = Cmo3.write(prepared.model)
			exportDirectory.mkdirs()
			File(exportDirectory, "${file.nameWithoutExtension}LiftedRepackedExportTest.cmo3").writeBytes(written)
			val reopened = loadCmo3(written, "gate.cmo3", liftSkinning = true)
			val skinned = skinnedOf(repacked)

			assertEquals(emptyList(), reopened.refusedChains, "every chain merges again")
			assertEquals(skinned.map { drawable -> drawable.id }, skinnedOf(reopened.puppet).map { drawable -> drawable.id })

			for (drawable in skinned) {
				val before = assertNotNull(document.puppet.drawables.first { candidate -> candidate.id == drawable.id }.mesh).uvs
				val after = assertNotNull(reopened.puppet.drawables.first { candidate -> candidate.id == drawable.id }.mesh).uvs

				assertTrue(!before.contentEquals(assertNotNull(drawable.mesh).uvs), "${drawable.name}: the repack moved its art")
				assertContentEquals(assertNotNull(drawable.mesh).uvs, after, "${drawable.name}: reopened, it samples where the session has its art")
			}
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
	 * A merged bake exports to a CMO3 as the app exports it, onto a graph made for the export: every drawable finds
	 * its art, a merged one named after its part through the segment the bake keys it by, and the file reads back
	 * with every chain merged again.
	 */
	@Test
	fun aMergedMoc3ExportsItsSkinsToACmo3() {
		val mocFile = requireSample("moc3.skinnedSample")
		val directory = mocFile.parentFile
		val load = buildMoc3Document(mocFile.path, mocFile.name, mocFile.readBytes(), liftSkinning = true) { reference -> directory.resolve(reference).takeIf { file -> file.isFile }?.readBytes() }
		val document = assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(load).document)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val exported = renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		exportDirectory.mkdirs()
		File(exportDirectory, "${mocFile.nameWithoutExtension}MergedBakeExportTest.cmo3").writeBytes(exported.bytes)
		val reopened = loadCmo3(exported.bytes, "gate.cmo3", liftSkinning = true)
		val leftOut = exported.report.notices.filter { notice -> notice is ExportNotice.UnsupportedChange && notice.reason == ExportNoticeReason.CreatedDrawableHasNoTextureSource }
		val writtenIds = idAttribute.findAll(mainXmlOf(exported.bytes).decodeToString()).map { match -> match.groupValues[1] }.toSet()

		assertTrue(skinnedOf(document.puppet).any { drawable -> drawable.textureSourceId != null }, "the sample's bake holds a chain that takes its part's id")
		assertEquals(emptyList(), leftOut, "no drawable is left out for want of its art")
		assertEquals(emptyList(), reopened.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "every chain merges again")
		assertEquals(skinnedOf(document.puppet).mapTo(HashSet()) { drawable -> drawable.id }, skinnedOf(reopened.puppet).mapTo(HashSet()) { drawable -> drawable.id })
		assertEquals(skinnedOf(reopened.puppet).size, skinnedOf(reopened.puppet).mapNotNullTo(HashSet()) { drawable -> drawable.atlasTileId }.size, "each over a piece of art of its own")
		assertEquals(emptyList(), writtenIds.filterNot(editorId::matches), "and every id is one the official editor takes")
	}

	/**
	 * A merged bake exports to a MOC3 family as the app exports it, with the export dialog's own choices: each skin
	 * is in the bake as segments and glue again, in the part named after it, on the page it draws from, and the
	 * family reads back with every chain merged under its id.  The report says nothing that the bake's own export,
	 * its chains left alone, does not say.
	 */
	@Test
	fun aMergedMoc3ExportsItsSkinsToAMoc3() {
		val mocFile = requireSample("moc3.skinnedSample")
		val directory = mocFile.parentFile

		fun load(liftSkinning: Boolean): Moc3Document =
			assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(buildMoc3Document(mocFile.path, mocFile.name, mocFile.readBytes(), liftSkinning) { reference -> directory.resolve(reference).takeIf { file -> file.isFile }?.readBytes() }).document)

		val document = load(liftSkinning = true)
		val stored = load(liftSkinning = false)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val options = moc3ExportDialogDefaults()
		val bundle = prepareMoc3Export(document, exportedModelFor(document, session), document.textures, "gate", options)
		val storedBundle = prepareMoc3Export(stored, stored.puppet, stored.textures, "gate", options)
		val files = bundle.files.associate { file -> file.name to file.bytes }
		val reloaded = assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(buildMoc3Document("/rigs/gate.moc3", "gate.moc3", files.getValue(bundle.mocFileName), liftSkinning = true) { reference -> files[reference] }).document)
		val skinned = skinnedOf(document.puppet)

		/**
		 * The page a document draws a drawable from.
		 *
		 * @param Moc3Document of The document.
		 * @param Drawable drawable The drawable.
		 * @return Int? The page's index, or null when the document's page set does not know the drawable.
		 */
		fun pageOf(of: Moc3Document, drawable: Drawable): Int? = of.textures.atlasIndexByDrawableId[(drawable.textureSourceId ?: drawable.id).raw]

		assertTrue(skinned.any { drawable -> drawable.textureSourceId != null }, "the sample's bake holds a chain that takes its part's id")
		assertEquals(storedBundle.report.notices, bundle.report.notices)
		assertEquals(storedBundle.files.map { file -> file.name }, bundle.files.map { file -> file.name })
		assertEquals(emptyList(), reloaded.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "every chain merges again")
		assertEquals(skinned.mapTo(HashSet()) { drawable -> drawable.id }, skinnedOf(reloaded.puppet).mapTo(HashSet()) { drawable -> drawable.id })
		assertEquals(stored.puppet.parts.map { part -> part.id }.toSet(), loadedAsStored(files, bundle.mocFileName).puppet.parts.map { part -> part.id }.toSet(), "the parts are the bake's, each chain's own among them")

		for (drawable in skinned) {
			val again = skinnedOf(reloaded.puppet).first { candidate -> candidate.id == drawable.id }

			assertNotNull(pageOf(document, drawable), "${drawable.id.raw} draws from a page")
			assertEquals(pageOf(document, drawable), pageOf(reloaded, again), "${drawable.id.raw} is written on the page it draws from")
		}
	}

	/**
	 * A written family's bake read as it is stored.
	 *
	 * @param Map<String, ByteArray> files The family's files, by name.
	 * @param String mocFileName The bake's name among them.
	 * @return Moc3Document The document.
	 */
	private fun loadedAsStored(files: Map<String, ByteArray>, mocFileName: String): Moc3Document =
		assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(buildMoc3Document("/rigs/gate.moc3", "gate.moc3", files.getValue(mocFileName), liftSkinning = false) { reference -> files[reference] }).document)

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