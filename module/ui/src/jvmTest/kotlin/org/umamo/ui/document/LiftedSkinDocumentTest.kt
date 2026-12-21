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
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.interop.skinning.ChainViolation
import org.umamo.interop.skinning.SegmentChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.describeRefusedChain
import org.umamo.interop.skinning.liftSkinningChains
import org.umamo.render.eval.CpuDeformationEvaluator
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
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.storage.LogLevel
import org.umamo.storage.UmamoLog
import org.umamo.testkit.requireSample
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.model.repack.repackPageSizeOf
import org.umamo.ui.model.repack.runAtlasRepack
import org.umamo.ui.transform.deleteSelectionKeepingRest
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The skinning merge through the document loaders and the two exports, as the app runs them.  A CMO3 and a MOC3
 * load with their chains merged into skinned drawables that draw from the file's own pages, and the document keeps
 * the file as stored beside them.  A merged CMO3 document exports untouched as the file it was read from, exports a
 * change that stands beside its chains, and exports what a session's own operations did to a chain onto the chain's
 * segments, to a CMO3 and to a MOC3, reopening as the session left it.  A merged bake exports to both with its
 * skins as the bake's own segments.  A chain the import could not merge stays on the document for the shell to
 * report, and in the log with its reasons.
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

	private fun loadCmo3(bytes: ByteArray, name: String): Cmo3Document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(bytes, name, "/rigs/$name")).document)

	/**
	 * A document's puppet as its file stores it, with every skinning chain as its segments and glue.
	 *
	 * @param PuppetDocument document The document.
	 * @return PuppetModel The puppet as stored; the document's own when its file held no chain.
	 */
	private fun storedOf(document: PuppetDocument): PuppetModel = document.storedChains?.stored ?: document.puppet

	/**
	 * A bake and its family read into a document.
	 *
	 * @param File mocFile The bake, its sidecars beside it.
	 * @return Moc3Document The document.
	 */
	private fun loadMoc3(mocFile: File): Moc3Document {
		val directory = mocFile.parentFile

		return assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(buildMoc3Document(mocFile.path, mocFile.name, mocFile.readBytes()) { reference -> directory.resolve(reference).takeIf { file -> file.isFile }?.readBytes() }).document)
	}

	/**
	 * A written MOC3 family read into a document.
	 *
	 * @param Moc3Sidecars.Bundle bundle The family.
	 * @return Moc3Document The document.
	 */
	private fun loadFamily(bundle: Moc3Sidecars.Bundle): Moc3Document {
		val files = bundle.files.associate { file -> file.name to file.bytes }

		return assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(buildMoc3Document("/rigs/gate.moc3", "gate.moc3", files.getValue(bundle.mocFileName)) { reference -> files[reference] }).document)
	}

	private fun skinnedOf(puppet: PuppetModel): List<Drawable> = puppet.drawables.filter { drawable -> drawable.skin != null }

	/**
	 * The last warning the log holds about an imported file.
	 *
	 * @param String path The file, as its loader was handed it.
	 * @return String? The warning, or null when the log has none about the file.
	 */
	private fun lastWarningOf(path: String): String? = UmamoLog.entries.value.lastOrNull { entry -> entry.level == LogLevel.Warn && entry.message.startsWith("import: $path: ") }?.message

	/**
	 * The puppet with each skinned drawable's triangles in one fixed order, and no drawable of [created] sampling
	 * through another.  A file draws a skinned mesh segment by segment and binds each drawable's art to the drawable.
	 *
	 * @param PuppetModel     puppet  The puppet.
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
	fun aCmo3LoadsWithItsChainsMerged() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val stored = storedOf(document)
		val skinned = skinnedOf(document.puppet)

		assertTrue(skinned.isNotEmpty(), "the sample holds a skinning chain")
		assertEquals(emptyList(), skinnedOf(stored), "as stored, nothing is skinned")
		assertTrue(document.puppet.drawables.size < stored.drawables.size, "each chain's segments are one drawable")
		assertSame(document.puppet, assertNotNull(document.storedChains).lifted, "the document's puppet is the one its file's chains were merged into")
		assertEquals(skinned.map { drawable -> drawable.id }.toSet(), assertNotNull(document.storedChains).chains.map { chain -> chain.drawableId }.toSet())
		assertEquals(emptyList(), document.refusedChains, "every chain of the sample merges")
		assertTrue(skinned.all { drawable -> drawable.id.raw in document.textures.atlasIndexByDrawableId }, "a merged drawable draws from the file's pages")
	}

	/** The loader a picked file goes through merges too, for a CMO3 and for a MOC3 with its family. */
	@Test
	fun aPickedFileLoadsMerged() =
		runBlocking {
			for (property in listOf("cmo3.sample", "moc3.skinnedSample")) {
				val file = requireSample(property)
				val document = assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(loadDocument(PlatformFile(file))).document)

				assertTrue(skinnedOf(document.puppet).isNotEmpty(), "${file.name}: its chains are skinned drawables")
				assertEquals(emptyList(), skinnedOf(storedOf(document)), "${file.name}: the document keeps the file as stored beside them")
			}
		}

	@Test
	fun aMergedCmo3ExportsUntouchedAndWithAChangeBesideItsChains() {
		val file = requireSample("cmo3.sample")
		val bytes = file.readBytes()
		val document = loadCmo3(bytes, file.name)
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
		val reopened = loadCmo3(edited.bytes, "gate.cmo3")
		val difference = diffPuppetModels(reopened.puppet, session.model.value)
		assertTrue(difference.isEmpty, "the export reopens as the session has it: drawables ${difference.drawables.take(4)}, deformers ${difference.deformers.take(4)}, parts ${difference.parts.take(4)}")
		assertEquals(skinned.map { drawable -> drawable.id }, skinnedOf(reopened.puppet).map { drawable -> drawable.id }, "with the same chains merged")
		// As stored, the two renames are all that differs, so the chains' own meshes and glue are as the file had them.
		val storedBefore = storedOf(loadCmo3(bytes, file.name))
		val storedAfter = storedOf(loadCmo3(edited.bytes, "gate.cmo3"))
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
		val document = loadCmo3(bytes, file.name)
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
			val reopened = loadCmo3(exported.bytes, "gate.cmo3")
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
				val stored = storedOf(loadCmo3(exported.bytes, "gate.cmo3"))

				if (stored.parts.any { part -> part.id.raw == "${lifted.id.raw}_Skinning" } || stored.glues.size != storedOf(loadCmo3(bytes, file.name)).glues.size - (skin.influences.size - 1)) {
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
			val document = loadCmo3(bytes, file.name)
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
			val reopened = loadCmo3(written, "gate.cmo3")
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
	fun aMoc3LoadsWithItsChainsMerged() {
		val document = loadMoc3(requireSample("moc3.skinnedSample"))
		val stored = storedOf(document)
		val skinned = skinnedOf(document.puppet)

		assertTrue(skinned.isNotEmpty(), "the sample's bake holds a skinning chain")
		assertEquals(emptyList(), skinnedOf(stored), "as stored, nothing is skinned")
		assertTrue(document.puppet.drawables.size < stored.drawables.size, "each chain's segments are one drawable")
		assertTrue(document.puppet.glues.size < stored.glues.size, "and their glue is gone")
		assertSame(document.puppet, assertNotNull(document.storedChains).lifted)
		assertEquals(emptyList(), document.refusedChains, "every chain of the sample merges")
		// A merged drawable named after its part samples through the segment the bake binds the art to.
		assertTrue(skinned.all { drawable -> (drawable.textureSourceId ?: drawable.id).raw in document.textures.atlasIndexByDrawableId }, "a merged drawable draws from the bake's pages")
		assertTrue(skinned.any { drawable -> drawable.textureSourceId != null }, "the sample's bake holds a chain that takes its part's id")
	}

	/**
	 * A merged bake exports to a CMO3 as the app exports it, onto a graph made for the export: each skin goes back
	 * as the bake's own segments, under the bake's ids and with no mesh they were cut from, every drawable finds its
	 * art, and the file reads back with every chain merged again.
	 */
	@Test
	fun aMergedMoc3ExportsItsSkinsToACmo3() {
		val mocFile = requireSample("moc3.skinnedSample")
		val document = loadMoc3(mocFile)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val exported = renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		exportDirectory.mkdirs()
		File(exportDirectory, "${mocFile.nameWithoutExtension}MergedBakeExportTest.cmo3").writeBytes(exported.bytes)
		val reopened = loadCmo3(exported.bytes, "gate.cmo3")
		val leftOut = exported.report.notices.filter { notice -> notice is ExportNotice.UnsupportedChange && notice.reason == ExportNoticeReason.CreatedDrawableHasNoTextureSource }
		val writtenIds = idAttribute.findAll(mainXmlOf(exported.bytes).decodeToString()).map { match -> match.groupValues[1] }.toSet()
		val chains = assertNotNull(document.storedChains).chains
		val storedIds = storedOf(reopened).drawables.mapTo(HashSet()) { drawable -> drawable.id }

		assertTrue(skinnedOf(document.puppet).any { drawable -> drawable.textureSourceId != null }, "the sample's bake holds a chain that takes its part's id")
		assertEquals(emptyList(), leftOut, "no drawable is left out for want of its art")
		assertEquals(emptyList(), reopened.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "every chain merges again")
		assertEquals(skinnedOf(document.puppet).mapTo(HashSet()) { drawable -> drawable.id }, skinnedOf(reopened.puppet).mapTo(HashSet()) { drawable -> drawable.id })
		assertEquals(skinnedOf(reopened.puppet).size, skinnedOf(reopened.puppet).mapNotNullTo(HashSet()) { drawable -> drawable.atlasTileId }.size, "each over a piece of art of its own")
		assertEquals(emptyList(), writtenIds.filterNot(editorId::matches), "and every id is one the official editor takes")
		// As stored, the file holds the bake's own segments, and no mesh under a drawable's id that the bake has none for.
		assertTrue(chains.all { chain -> storedIds.containsAll(chain.segmentIds) }, "the segments are the bake's, under its ids")
		assertEquals(emptyList(), chains.filter { chain -> chain.drawableId !in chain.segmentIds && chain.drawableId in storedIds }.map { chain -> chain.drawableId.raw }, "with no mesh the bake does not hold")
	}

	/**
	 * A merged bake's drawables renamed in a session export to a CMO3 under their new names.  A bake's chain has no mesh
	 * it was cut from to hold the name, so it is read back from the chain's first segment.
	 */
	@Test
	fun aRenamedMergedBakeDrawableExportsToACmo3UnderItsNewName() {
		val document = loadMoc3(requireSample("moc3.skinnedSample"))
		val session = EditorSession(document.puppet, document.liveParams.values)
		val skinnedIds = skinnedOf(document.puppet).map { drawable -> drawable.id }

		for (drawableId in skinnedIds) {
			session.rename(SelectionTarget.Drawable(drawableId), "${drawableId.raw} (edited)")
		}

		val exported = renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		val reopened = loadCmo3(exported.bytes, "gate.cmo3")
		val nameById = reopened.puppet.drawables.associate { drawable -> drawable.id to drawable.name }

		assertTrue(assertNotNull(document.storedChains).chains.any { chain -> chain.originalId == null }, "the sample's bake holds a chain with no mesh it was cut from")
		assertEquals(skinnedIds.map { drawableId -> "${drawableId.raw} (edited)" }, skinnedIds.map { drawableId -> nameById[drawableId] })
		assertEquals(skinnedIds.toSet(), skinnedOf(reopened.puppet).mapTo(HashSet()) { drawable -> drawable.id }, "and every chain merges again")
	}

	/**
	 * A merged bake exports to a MOC3 family as the app exports it, with the export dialog's own choices: the bake is
	 * byte for byte the one its file gives with its chains left alone, on the same pages, with the same sidecars
	 * and the same report, and the family reads back with every chain merged under its id.
	 */
	@Test
	fun aMergedMoc3ExportsItsSkinsToAMoc3() {
		val document = loadMoc3(requireSample("moc3.skinnedSample"))
		val session = EditorSession(document.puppet, document.liveParams.values)
		val options = moc3ExportDialogDefaults()
		val bundle = prepareMoc3Export(document, exportedModelFor(document, session), document.textures, "gate", options)
		// The bake with its chains left alone: the puppet as the file stores it, through the same export.
		val storedBundle = prepareMoc3Export(document, storedOf(document), document.textures, "gate", options)
		val reloaded = loadFamily(bundle)
		val skinned = skinnedOf(document.puppet)

		/**
		 * The page a document draws a drawable from.
		 *
		 * @param Moc3Document of       The document.
		 * @param Drawable     drawable The drawable.
		 * @return Int? The page's index, or null when the document's page set does not know the drawable.
		 */
		fun pageOf(of: Moc3Document, drawable: Drawable): Int? = of.textures.atlasIndexByDrawableId[(drawable.textureSourceId ?: drawable.id).raw]

		assertTrue(skinned.any { drawable -> drawable.textureSourceId != null }, "the sample's bake holds a chain that takes its part's id")
		assertEquals(storedBundle.files.map { file -> file.name }, bundle.files.map { file -> file.name })

		for ((written, expected) in bundle.files.zip(storedBundle.files)) {
			assertContentEquals(expected.bytes, written.bytes, "${written.name} is the one the bake's own export writes")
		}

		assertEquals(storedBundle.report.notices, bundle.report.notices)
		assertEquals(emptyList(), reloaded.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "every chain merges again")
		assertEquals(skinned.mapTo(HashSet()) { drawable -> drawable.id }, skinnedOf(reloaded.puppet).mapTo(HashSet()) { drawable -> drawable.id })

		for (drawable in skinned) {
			val again = skinnedOf(reloaded.puppet).first { candidate -> candidate.id == drawable.id }

			assertNotNull(pageOf(document, drawable), "${drawable.id.raw} draws from a page")
			assertEquals(pageOf(document, drawable), pageOf(reloaded, again), "${drawable.id.raw} is written on the page it draws from")
		}
	}

	/**
	 * What a session's own operations do to a chain of a CMO3 goes into a bake too, as the app exports one with the
	 * export dialog's own choices: the family reads back with the session's skinned drawables, each on its page.
	 * A skin that now leaves its parent weight is the exception: its chain holds a segment no bone carries, which a
	 * bake's chains are not found by (docs/format/MOC3.md §5.6), so it reads back as its segments and glue.
	 */
	@Test
	fun aMergedCmo3ExportsWhatASessionDidToAChainToAMoc3() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val lifted = skinnedOf(document.puppet).first()
		val liftedTarget = SelectionTarget.Drawable(lifted.id)
		val mesh = assertNotNull(lifted.mesh)
		val lastDeformer = assertNotNull(lifted.skin).influences.last().deformerId
		val cases: List<Pair<String, (EditorSession) -> Unit>> =
			listOf(
				"Untouched" to { },
				"Renamed" to { session -> session.rename(liftedTarget, "Renamed") },
				"Deleted" to { session ->
					session.setSelection(Selection(setOf(liftedTarget), liftedTarget))
					assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded")
				},
				"VertexMoved" to { session ->
					val moved = mesh.positions.copyOf().also { positions -> positions[0] += 4f }

					session.commitMeshPositions(MeshChange.TransformVertices(mapOf(lifted.id to listOf(0)), ElementEditKind.Grab), mapOf(lifted.id to MeshRestPositions(moved, mesh.localPositions)))
				},
				"BoneDeleted" to { session ->
					session.setSelection(Selection(setOf(SelectionTarget.Deformer(lastDeformer)), SelectionTarget.Deformer(lastDeformer)))
					assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded")
				},
				"Duplicated" to { session ->
					session.setSelection(Selection(setOf(liftedTarget), liftedTarget))
					assertTrue(session.duplicateSelectedObjects().isNotEmpty(), "the duplicate is recorded")
				},
			)
		val failures = ArrayList<String>()

		for ((label, operation) in cases) {
			val session = EditorSession(document.puppet, document.liveParams.values)
			operation(session)
			val model = exportedModelFor(document, session)
			val bundle = prepareMoc3Export(document, model, document.textures, "gate", moc3ExportDialogDefaults())
			val reloaded = loadFamily(bundle)
			val skinnedIds = skinnedOf(model).mapTo(HashSet()) { drawable -> drawable.id }
			// The skins that still leave their parent no weight, which a bake's chains are found for.
			val foundAgain = skinnedOf(model).filter { drawable -> !assertNotNull(drawable.skin).parentKeepsWeight(assertNotNull(drawable.mesh).vertexCount) }.mapTo(HashSet()) { drawable -> drawable.id }
			val aboutSkins = bundle.report.notices.filter { notice -> notice is ExportNotice.UnsupportedChange && (notice.reason is ExportNoticeReason.SkinWeightsReduced || (notice.reason == ExportNoticeReason.HiddenDrawableOmittedByExportOption && notice.subject in skinnedIds.map { id -> id.raw })) }

			if (aboutSkins.isNotEmpty()) {
				failures.add("$label: the report says of a skin ${aboutSkins.take(3)}")
			}

			if (label == "BoneDeleted" && foundAgain == skinnedIds) {
				failures.add("$label: every skin still leaves its parent no weight, so the case shows nothing")
			}

			if (!skinnedOf(reloaded.puppet).mapTo(HashSet()) { drawable -> drawable.id }.containsAll(foundAgain)) {
				failures.add("$label: read back, ${skinnedOf(reloaded.puppet).map { drawable -> drawable.id.raw }} are skinned where the session has ${foundAgain.map { id -> id.raw }}")
			}

			val unbound = skinnedOf(reloaded.puppet).filter { drawable -> (drawable.textureSourceId ?: drawable.id).raw !in reloaded.textures.atlasIndexByDrawableId }

			if (unbound.isNotEmpty()) {
				failures.add("$label: read back, ${unbound.map { drawable -> drawable.id.raw }} draw from no page")
			}
		}

		assertEquals(emptyList(), failures, "what a session did to a chain is not what the bake holds")
	}

	/**
	 * A glue Umamo wrote onto fresh vertex-id tables looks like a skinning glue when its two meshes have equal vertex
	 * counts and every pair joins equal indices.  The two meshes are not copies of one, so the chain does not merge:
	 * the puppet loads as stored, the document holds the chain for the shell's notice, and the log has its reasons.
	 */
	@Test
	fun aChainThatDoesNotMergeStaysOnTheDocumentForTheShellToReport() {
		val bytes = lookAlikeGlueCmo3()
		exportDirectory.mkdirs()
		File(exportDirectory, "LookAlikeGlue.cmo3").writeBytes(bytes)
		val document = loadCmo3(bytes, "glued.cmo3")
		val asStored = Cmo3Import.fromModelSource(assertIs<CModelSource>(Cmo3.read(bytes).root))

		assertEquals(listOf(listOf(leftId, rightId)), document.refusedChains.map { chain -> chain.segmentIds })
		assertTrue(document.refusedChains.single().violations.isNotEmpty(), "with its reasons")
		assertTrue(diffPuppetModels(asStored, document.puppet).isEmpty, "the puppet loads as stored")
		assertEquals(emptyList(), skinnedOf(document.puppet))
		assertNull(document.storedChains, "and the document holds no chain to write back")
		assertEquals("import: /rigs/glued.cmo3: ${describeRefusedChain(document.refusedChains.single(), document.puppet)}", lastWarningOf("/rigs/glued.cmo3"))
	}

	/**
	 * A bake's chain that its glue marks and the other checks fault stays as its segments and glue: the document
	 * holds it for the shell's notice, the log has its reasons, and the bake's other chains still merge.
	 */
	@Test
	fun aBakesChainThatDoesNotMergeStaysOnTheDocumentForTheShellToReport() {
		val document = loadMoc3(requireSample("moc3.skinnedSample"))
		val stored = storedOf(document)
		val chain = assertNotNull(document.storedChains).chains.first()
		val weakened = stored.glues.first { glue -> glue.meshA in chain.segmentIds && glue.meshB in chain.segmentIds }
		// A skinning glue welds fully; one that welds by half is a rigger's own, and its meshes are not one drawable.
		val changed = stored.copy(glues = stored.glues.map { glue -> if (glue === weakened) glue.copy(intensity = 0.5f) else glue })
		val reloaded = loadFamily(prepareMoc3Export(document, changed, document.textures, "gate", moc3ExportDialogDefaults()))
		val refused = reloaded.refusedChains.single()

		assertEquals(chain.segmentIds.toSet(), refused.segmentIds.toSet())
		assertTrue(refused.violations.any { violation -> violation is ChainViolation.GlueIntensityNotOne }, "${refused.violations.map { violation -> violation.description }}")
		assertEquals(skinnedOf(document.puppet).size - 1, skinnedOf(reloaded.puppet).size, "the bake's other chains merge")
		assertTrue(reloaded.puppet.drawables.map { drawable -> drawable.id }.containsAll(chain.segmentIds), "the chain's segments stay")
		assertEquals("import: /rigs/gate.moc3: ${describeRefusedChain(refused, reloaded.puppet)}", lastWarningOf("/rigs/gate.moc3"))
	}

	/**
	 * A chain with no mesh it was cut from, in a project whose canvas meshes are twice the size its default pose draws
	 * them at, opens resting where it is drawn.  So a bone deleted from it, whose weight goes back to the drawable's
	 * parent, leaves the art where it was, and the file still exports untouched as it was read.  Exported with the bone
	 * gone, what the parent keeps is a mesh under no deformer resting off its canvas mesh, and the file opens merged
	 * again, drawn where it was.
	 */
	@Test
	fun aChainWithNoCutMeshRestsWhereItIsDrawn() {
		val bytes = scaledCanvasChainCmo3()
		val document = loadCmo3(bytes, "scaled.cmo3")
		val skinned = skinnedOf(document.puppet).single()
		val mesh = assertNotNull(skinned.mesh)

		/**
		 * The smallest and largest x and y of a mesh's vertices, rounded to the pixel.
		 *
		 * @param FloatArray positions The vertices, x then y; y may be negated.
		 * @return List<Int> Left, right, top, and bottom.
		 */
		fun extent(positions: FloatArray): List<Int> {
			val xs = positions.filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }
			val ys = positions.filterIndexed { componentIndex, _ -> componentIndex % 2 == 1 }.map { y -> abs(y) }

			return listOf(xs.min(), xs.max(), ys.min(), ys.max()).map { edge -> edge.roundToInt() }
		}

		/**
		 * Where a puppet's default pose draws the chain's drawable.
		 *
		 * @param PuppetModel puppet The puppet.
		 * @return List<Int> The drawn mesh's extent.
		 */
		fun drawnExtent(puppet: PuppetModel): List<Int> = extent(assertNotNull(CpuDeformationEvaluator().evaluate(puppet, emptyMap()).worldPositions[skinned.id]))

		assertEquals(emptyList(), document.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertNull(skinned.parentDeformerId, "the chain has no mesh to hang from a deformer")
		assertEquals(listOf(4, 28, 8, 20), extent(mesh.positions), "the canvas mesh is the file's, twice the drawn size")
		assertEquals(listOf(2, 14, 4, 10), extent(mesh.localPositions), "and the base its parent would read is where the skin draws it")
		assertEquals(listOf(2, 14, 4, 10), drawnExtent(document.puppet))
		assertSame(document.puppet, assertNotNull(document.storedChains).lifted)

		val untouched = renderCmo3Export(document, document.puppet, document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		assertContentEquals(mainXmlOf(bytes), mainXmlOf(untouched.bytes), "untouched, the file is written as read")

		val session = EditorSession(document.puppet, document.liveParams.values)
		session.setSelection(Selection(setOf(SelectionTarget.Deformer(lowerBone)), SelectionTarget.Deformer(lowerBone)))
		assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded")
		val after = session.model.value
		assertTrue(assertNotNull(after.drawables.single { drawable -> drawable.id == skinned.id }.skin).parentKeepsWeight(mesh.vertexCount), "the bone's weight went back to the parent")
		assertEquals(listOf(2, 14, 4, 10), drawnExtent(after), "and the art is where it was")

		val reopened = assertReopensMerged(document, after, skinned.id)

		assertEquals(listOf(2, 14, 4, 10), drawnExtent(reopened.puppet), "exported and opened again, the art is still where it was")
	}

	/**
	 * The same chain with one of its shared vertices carried whole by the bone that stays.  With the other bone gone,
	 * the parent's mesh holds that vertex at no weight, only so that it can draw its triangles.  Where such a copy
	 * rests is drawn nowhere, and the loader's move of it is no change for an export to write.
	 */
	@Test
	fun aCopyNoParentHoldsWeightOnIsNoChangeToWrite() {
		val document = loadCmo3(scaledCanvasChainCmo3(firstPair = GluePair(1, 0, 0f, 1f)), "scaled.cmo3")
		val skinned = skinnedOf(document.puppet).single()
		val session = EditorSession(document.puppet, document.liveParams.values)

		session.setSelection(Selection(setOf(SelectionTarget.Deformer(lowerBone)), SelectionTarget.Deformer(lowerBone)))
		assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded")
		assertReopensMerged(document, session.model.value, skinned.id)
	}

	/**
	 * Exports a session's model to a CMO3 and opens the export, holding it to one merged chain that is the session's
	 * drawable, and to exporting again untouched as it was read.
	 *
	 * @param PuppetDocument document  The document the session was opened from.
	 * @param PuppetModel    edited    The session's model.
	 * @param DrawableId     skinnedId The session's skinned drawable.
	 * @return Cmo3Document The export, opened.
	 */
	private fun assertReopensMerged(document: PuppetDocument, edited: PuppetModel, skinnedId: DrawableId): Cmo3Document {
		val exported = renderCmo3Export(document, edited, document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		val reopened = loadCmo3(exported.bytes, "reopened.cmo3")
		val asSession = diffPuppetModels(reopened.puppet, edited)

		assertEquals(emptyList(), reopened.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "the chain merges again")
		assertEquals(listOf(skinnedId), skinnedOf(reopened.puppet).map { drawable -> drawable.id })
		assertTrue(asSession.isEmpty, "opened again, the file is the session: $asSession")
		assertContentEquals(mainXmlOf(exported.bytes), mainXmlOf(renderCmo3Export(reopened, reopened.puppet, reopened.textures, "gate", nowMillis = 0L, obfuscateKey = 0).bytes), "and untouched, it is written as read")

		return reopened
	}

	/**
	 * A CMO3 of a skinning chain with no mesh it was cut from, whose canvas meshes are twice the size its default pose
	 * draws them at: two quads sharing an edge, each under a bone of its own.
	 *
	 * @param GluePair firstPair The weld of the shared edge's upper vertex, an even share of it to each bone unless given.
	 * @return ByteArray The file.
	 */
	private fun scaledCanvasChainCmo3(firstPair: GluePair = GluePair(1, 0, 0.5f, 0.5f)): ByteArray {
		/**
		 * One segment: a quad that rests in its bone's space and is twice as large on the canvas.
		 *
		 * @param DrawableId id     The segment.
		 * @param DeformerId boneId Its bone.
		 * @param Float      pivotX The bone's pivot on the canvas.
		 * @param FloatArray drawn  The quad where the default pose draws it.
		 * @return Drawable The segment.
		 */
		fun segment(id: DrawableId, boneId: DeformerId, pivotX: Float, drawn: FloatArray): Drawable =
			Drawable(
				id = id,
				name = id.raw,
				parentDeformerId = boneId,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh =
					DrawableMesh(
						positions = FloatArray(drawn.size) { componentIndex -> drawn[componentIndex] * 2f },
						localPositions = FloatArray(drawn.size) { componentIndex -> drawn[componentIndex] - if (componentIndex % 2 == 0) pivotX else 7f },
						uvs = FloatArray(drawn.size) { componentIndex -> drawn[componentIndex] / 32f },
						indices = intArrayOf(0, 1, 2, 0, 2, 3),
					),
				geometryGrid = null,
			)

		/**
		 * An unkeyed bone under no deformer.
		 *
		 * @param DeformerId id     The bone.
		 * @param Float      pivotX Its pivot on the canvas.
		 * @return Deformer.Rotation The bone.
		 */
		fun rootBone(id: DeformerId, pivotX: Float): Deformer.Rotation =
			Deformer.Rotation(
				id = id,
				name = id.raw,
				parent = null,
				partId = null,
				baseAngle = 0f,
				geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(pivotX, 7f, 0f, 1f)))),
				length = 4f,
			)

		val partId = PartId("ArtMesh9_Skinning")
		val stored =
			PuppetModel(
				parameters = emptyList(),
				parts = listOf(Part(id = partId, name = "Tail(Skinning)", children = listOf(OrgChild.Drawable(leftId), OrgChild.Drawable(rightId)))),
				deformers = listOf(rootBone(upperBone, 5f), rootBone(lowerBone, 11f)),
				drawables = listOf(segment(rightId, lowerBone, 11f, floatArrayOf(8f, 4f, 14f, 4f, 14f, 10f, 8f, 10f)), segment(leftId, upperBone, 5f, floatArrayOf(2f, 4f, 8f, 4f, 8f, 10f, 2f, 10f))),
				rootChildren = listOf(OrgChild.Part(partId)),
				rootPartId = null,
				// The left quad's right edge is the right quad's left edge.
				glues = listOf(Glue(leftId, rightId, listOf(firstPair, GluePair(2, 3, 0.5f, 0.5f)))),
				canvasWidth = 32f,
				canvasHeight = 32f,
				worldOriginX = 16f,
				worldOriginZ = -16f,
				runtimeTarget = RuntimeTarget.Cubism53,
			)
		val lift = liftSkinningChains(stored, listOf(SegmentChain(listOf(leftId, rightId), stored.glues)))
		assertEquals(emptyList(), lift.refused.map { chain -> chain.violations.map { violation -> violation.description } })
		val page = PngCodec.write(RasterImage(32, 32, ByteArray(32 * 32 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))
		val converted =
			Cmo3Conversion.freshCmo3(
				puppet = lift.puppet,
				pages = listOf(Cmo3PageImage(page, 32, 32)),
				pageIndexByDrawableId = mapOf(leftId.raw to 0, rightId.raw to 0),
				modelName = "scaled",
				nowMillis = 0L,
				obfuscateKey = 0,
				storedChains = StoredChains(stored, lift.puppet, lift.lifted),
			)

		return Cmo3.write(converted.model)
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
	 * @param DrawableId id     The drawable.
	 * @param DeformerId parent Its bone.
	 * @param Float      left   Its left edge on the canvas.
	 * @param Float      uLeft  The left edge of the half of the page it samples.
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
	 * @param DeformerId  id     The bone.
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