package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Author
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CImageResource
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.cmo3.model.gen.GTexture2D
import org.umamo.format.cmo3.model.type.CAffine
import org.umamo.format.cmo3.xml.XmlCodec
import org.umamo.format.moc3.Moc3
import org.umamo.format.png.PngCodec
import org.umamo.interop.DocumentField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.PuppetDiff
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.export.fitAtlasPageToCanvasTransform
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.fidelity.DivergenceAspect
import org.umamo.interop.fidelity.FidelityGate
import org.umamo.interop.fidelity.FidelityLedger
import org.umamo.interop.fidelity.MocAttribute
import org.umamo.interop.fidelity.MocDivergence
import org.umamo.interop.fidelity.MocObjectKind
import org.umamo.interop.fidelity.compareMocDocuments
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests the MOC3 -> CMO3 -> MOC3 conversion round trip across corpus `.moc3` files with `model3`
 * sidecars.
 *
 * Re-importing the written CMO3 must reproduce the source [PuppetModel] (including `cdi3` display
 * names, parameter groups, and linked pairs) with only documented residues: `WORLD_ORIGIN` and
 * bounded-ULP drift on keyform deltas and scaled bone lengths.  Exporting the re-import back to
 * MOC3 must match the source moc in [compareMocDocuments] except for known path losses.
 */
class Cmo3ConversionRoundTripTest {
	private val geometryDriftTolerance = 1e-3f

	@Test
	fun corpusMocModelsConvertAndRoundTrip() {
		val samplesDirectory = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory } ?: skipTest("moc3.samples not present; skipping MOC3 conversion round trip")
		val mocFiles =
			samplesDirectory
				.walkTopDown()
				.filter { file -> file.isFile && file.extension == "moc3" }
				.filter { file -> File(file.parentFile, "${file.nameWithoutExtension}.model3.json").isFile }
				.sortedBy { file -> file.name }
				.toList()
		assertTrue(mocFiles.isNotEmpty(), "no corpus moc3 with a model3 sidecar under $samplesDirectory")
		val failures = ArrayList<String>()
		val ledger = FidelityLedger(FidelityGate.MOC3_CMO3_MOC3_LOOP)
		var convertedModelCount = 0

		for (mocFile in mocFiles) {
			runCatching { roundTripOne(mocFile, ledger, failures) }
				.onSuccess { converted -> convertedModelCount += if (converted) 1 else 0 }
				.onFailure { failure -> failures.add("${mocFile.name}: threw $failure") }
		}

		ledger.tallyLines().forEach(::println)
		failures.addAll(ledger.problems())
		assertEquals(emptyList(), failures.take(25), "MOC3 conversion round trip failed")

		if (convertedModelCount == 0) {
			skipTest("no corpus moc3 has its atlas pages on disk; nothing was converted")
		}
	}

	/**
	 * Converts one corpus moc and validates the self round trip.
	 *
	 * @param File           mocFile  The .moc3 file (sidecars beside it).
	 * @param FidelityLedger ledger   The loop's divergences, sorted against the known losses.
	 * @param ArrayList      failures The shared violation collector.
	 * @return Boolean Whether the model was converted, which it is not when its atlas pages are absent.
	 */
	private fun roundTripOne(mocFile: File, ledger: FidelityLedger, failures: ArrayList<String>): Boolean {
		val label = mocFile.name
		val mocDocument = Moc3.read(mocFile.readBytes())
		val manifest = Moc3.readModel3(File(mocFile.parentFile, "${mocFile.nameWithoutExtension}.model3.json").readText())
		val textureFiles = manifest.fileReferences.textures.map { textureReference -> File(mocFile.parentFile, textureReference) }

		if (textureFiles.any { textureFile -> !textureFile.isFile }) {
			println("$label: atlas pages not in the corpus; skipping")

			return false
		}

		val pages =
			textureFiles.map { textureFile ->
				val pngBytes = textureFile.readBytes()
				val decoded = PngCodec.read(pngBytes)
				Cmo3PageImage(pngBytes, decoded.width, decoded.height)
			}
		// Load cdi3 alongside the moc and rebase rest meshes into canvas space to match the app loader.
		val displayInfo =
			Moc3Sidecars.readDisplayInfo(
				manifest.fileReferences.displayInfo,
				Moc3Sidecars.basenameFor(mocFile.name),
				{ reference -> File(mocFile.parentFile, reference).takeIf { file -> file.isFile }?.readBytes() },
			) { reference, failure ->
				failures.add("$label: unparseable $reference: ${failure.message}")
			}
		val puppet = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(mocDocument, displayInfo))
		val pageIndexByDrawableId = mocDocument.artMeshes.associate { artMesh -> artMesh.id to artMesh.textureIndex }

		val result =
			Cmo3Conversion.freshCmo3(
				puppet = puppet,
				pages = pages,
				pageIndexByDrawableId = pageIndexByDrawableId,
				modelName = mocFile.nameWithoutExtension,
				nowMillis = 1_700_000_000_000L,
				obfuscateKey = 0x5EEDBEEF,
			)

		// Every MOC3-origin conversion must report MissingSourceArt.
		if (result.report.notices.none { notice -> notice is ExportNotice.MissingSourceArt }) {
			failures.add("$label: missing the MissingSourceArt notice")
		}

		// Documented residues: world origin and part statics shadowed by their keyform tracks.
		result.report.notices.filterNot { notice ->
			notice is ExportNotice.MissingSourceArt ||
				(
					notice is ExportNotice.UnsupportedChange &&
						(
							notice.reason == ExportNoticeReason.NoAuthoredWorldOrigin ||
								notice.reason == ExportNoticeReason.StaticDrawOrderShadowedByKeyforms ||
								notice.reason == ExportNoticeReason.CompositeStaticsShadowedByKeyforms
						)
				)
		}.forEach { notice ->
			failures.add("$label: unexpected notice $notice")
		}

		val written = Cmo3.write(result.model)
		// Each converted corpus model doubles as a manual official-editor gate input.
		File("build/converted-${mocFile.nameWithoutExtension}.cmo3").writeBytes(written)

		// Prologue reconciliation must be idempotent; the official editor resolves tags via this list.
		val writtenMainXml =
			CaffCodec.read(written)
				.firstByTag(CaffArchive.TAG_MAIN_XML)!!
				.content
		val reparsed = XmlCodec.parse(writtenMainXml)
		Cmo3Author.completePrologue(reparsed)

		if (!XmlCodec.write(reparsed).contentEquals(writtenMainXml)) {
			failures.add("$label: written prologue is incomplete (completePrologue on the output is not a no-op)")
		}

		val reimportedSource =
			Cmo3.read(written).root as? CModelSource
				?: run {
					failures.add("$label: re-read root is not a CModelSource")

					return true
				}
		checkDrawablesSampleTheAtlasPages(label, reimportedSource, failures)
		checkTwinsShareTheirSlot(label, reimportedSource, pages.map { page -> page.width to page.height }, result.puppet, pageIndexByDrawableId, failures)
		// Diff against the encoded puppet because twin co-location may have adjusted shared canvas meshes.
		val reimported = Cmo3Import.fromModelSource(reimportedSource)
		checkResidue(label, diffPuppetModels(reimported, result.puppet), result.puppet, reimported, failures)

		// Record any lost canvas scale once, then restore it before looping back to MOC3 so root
		// coordinates remain strictly comparable.
		val sourceScale = Moc3Export.mocPixelsPerUnitFor(result.puppet)
		val reimportedScale = Moc3Export.mocPixelsPerUnitFor(reimported)
		val scaleDivergences =
			if (sourceScale == reimportedScale) {
				emptyList()
			} else {
				listOf(
					MocDivergence(MocObjectKind.CANVAS, "canvas", DivergenceAspect.Attribute(MocAttribute.PIXELS_PER_UNIT, sourceScale, reimportedScale)),
				)
			}
		val looped = Moc3Export.toMocDocument(reimported.copy(pixelsPerUnit = result.puppet.pixelsPerUnit), mocDocument.version).document
		// A CMO3-origin drawable carries no atlas page index, so the page is not compared here.
		val divergences = compareMocDocuments(mocDocument, Moc3.read(Moc3.write(looped)), ignoredAttributes = setOf(MocAttribute.TEXTURE))
		ledger.record(label, scaleDivergences + divergences)

		return true
	}

	/**
	 * Fails every difference between the encoded puppet and its re-import that is not a documented residue.
	 *
	 * @param String      label      The corpus model name, for failure text.
	 * @param PuppetDiff  residual   The re-import diffed against the encoded puppet.
	 * @param PuppetModel encoded    The puppet the conversion encoded.
	 * @param PuppetModel reimported The written file's re-import.
	 * @param ArrayList   failures   The shared violation collector.
	 */
	private fun checkResidue(label: String, residual: PuppetDiff, encoded: PuppetModel, reimported: PuppetModel, failures: ArrayList<String>) {
		if (residual.isEmpty) {
			return
		}

		// Allowed residues: WORLD_ORIGIN plus bounded-ULP GEOMETRY/BLEND_SHAPES/LENGTH drift.
		(residual.document - setOf(DocumentField.WORLD_ORIGIN)).forEach { field ->
			failures.add("$label: unexpected document residue $field")
		}
		residual.parameters.forEach { failures.add("$label: parameter residue $it") }
		residual.parameterGroups.forEach { failures.add("$label: group residue $it") }

		for (entityDiff in residual.parts) {
			// Statics disagreeing with their track's head cell re-import as the head value.
			if (entityDiff !is EntityDiff.Changed || entityDiff.fields.any { field -> field.name !in setOf("DRAW_ORDER", "COMPOSITE") }) {
				failures.add("$label: part residue $entityDiff")
			}
		}

		residual.glues.forEach { failures.add("$label: glue residue $it") }

		for (entityDiff in residual.deformers) {
			if (entityDiff !is EntityDiff.Changed || entityDiff.fields.any { field -> field.name !in setOf("GEOMETRY", "BLEND_SHAPES", "LENGTH") }) {
				failures.add("$label: deformer residue $entityDiff")

				continue
			}

			val encodedLength = (encoded.deformerById[entityDiff.id] as? Deformer.Rotation)?.length ?: 0f
			val reimportedLength = (reimported.deformerById[entityDiff.id] as? Deformer.Rotation)?.length ?: 0f

			// Both are positive, so their raw bits count the floats between them.
			if (abs(encodedLength.toRawBits() - reimportedLength.toRawBits()) > 1) {
				failures.add("$label: deformer ${entityDiff.id.raw} length came back as $reimportedLength, not $encodedLength")
			}
		}

		for (entityDiff in residual.drawables) {
			// Compare absolute positions (base + delta) because each import picks its own reference cell.
			if (entityDiff !is EntityDiff.Changed || entityDiff.fields.any { field -> field.name !in setOf("GEOMETRY", "BLEND_SHAPES") }) {
				failures.add("$label: drawable residue $entityDiff")

				continue
			}

			val drift = maxGeometryDrift(encoded, reimported, entityDiff.id.raw)

			if (drift > geometryDriftTolerance) {
				failures.add("$label: drawable ${entityDiff.id.raw} geometry drifted by $drift")
			}
		}
	}

	/**
	 * Verifies that written atlases match the source pages and every shared slot uses one canvas
	 * placement (docs/format/CMO3.md §6, Fresh-Graph Synthesis).
	 *
	 * @param String       label                 The corpus model name, for failure text.
	 * @param CModelSource source                The re-read model root.
	 * @param List         pageSizes             The source atlas pages' pixel sizes, width then height.
	 * @param PuppetModel  encoded               The puppet the conversion encoded.
	 * @param Map          pageIndexByDrawableId Each drawable id's atlas page index.
	 * @param ArrayList    failures              The shared violation collector.
	 */
	private fun checkTwinsShareTheirSlot(
		label: String,
		source: CModelSource,
		pageSizes: List<Pair<Int, Int>>,
		encoded: PuppetModel,
		pageIndexByDrawableId: Map<String, Int>,
		failures: ArrayList<String>,
	) {
		// CMO3: CModelSource field textureManager -> CTextureManager field _textureAtlases.
		val textureManager = source.textureManager as? CTextureManager
		val atlasCount =
			elementsOf(textureManager?._textureAtlases)
				.filterIsInstance<CTextureAtlas>()
				.size

		if (atlasCount != pageSizes.size) {
			failures.add("$label: wrote $atlasCount atlases for ${pageSizes.size} source pages; a twin must share its slot, not get a page of its own")
		}

		val fitsBySlot = HashMap<List<Any>, MutableList<Pair<String, CAffine>>>()

		for (drawable in encoded.drawables) {
			val mesh = drawable.mesh ?: continue
			val pageIndex = pageIndexByDrawableId[drawable.id.raw] ?: continue
			val page = pageSizes.getOrNull(pageIndex) ?: continue
			val fit = fitAtlasPageToCanvasTransform(mesh.uvs, mesh.positions, page.first, page.second)
			fitsBySlot.getOrPut(listOf(pageIndex, mesh.uvs.toList(), mesh.indices.toList())) { ArrayList() }.add(drawable.id.raw to fit)
		}

		for (fits in fitsBySlot.values) {
			val (firstId, firstFit) = fits.first()

			for ((drawableId, fit) in fits.drop(1)) {
				if (!samePlacement(firstFit, fit)) {
					failures.add("$label: $drawableId samples $firstId's atlas slot from another canvas placement")
				}
			}
		}
	}

	/**
	 * Whether two fitted atlas-to-canvas placements are one placement: the linear parts within 1/1024 and the
	 * translations within a canvas pixel.
	 *
	 * @param CAffine first  One placement.
	 * @param CAffine second The other.
	 * @return Boolean True when they place the slot alike.
	 */
	private fun samePlacement(first: CAffine, second: CAffine): Boolean =
		abs(first.m00 - second.m00) <= 1f / 1024f &&
			abs(first.m01 - second.m01) <= 1f / 1024f &&
			abs(first.m10 - second.m10) <= 1f / 1024f &&
			abs(first.m11 - second.m11) <= 1f / 1024f &&
			abs(first.m02 - second.m02) <= 1f &&
			abs(first.m12 - second.m12) <= 1f

	/**
	 * Verifies every re-read drawable samples one of the document's atlas page `CImageResource`
	 * instances by object identity (docs/format/CMO3.md §6).
	 *
	 * @param String       label    The corpus model name, for failure text.
	 * @param CModelSource source   The re-read model root.
	 * @param ArrayList    failures The shared violation collector.
	 */
	private fun checkDrawablesSampleTheAtlasPages(label: String, source: CModelSource, failures: ArrayList<String>) {
		// CMO3: CTextureManager field _textureAtlases -> CTextureAtlas field cachedAtlasImage.
		val textureManager = source.textureManager as? CTextureManager ?: return
		val pageResources =
			elementsOf(textureManager._textureAtlases)
				.filterIsInstance<CTextureAtlas>()
				.mapNotNull { atlas -> atlas.cachedAtlasImage as? CImageResource }

		if (pageResources.isEmpty()) {
			return
		}

		val pageIdentities = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
		pageIdentities.addAll(pageResources)
		// CMO3: CDrawableSourceSet field _sources -> CArtMeshSource field texture -> GTexture2D field
		// srcImageResource.
		val meshes =
			elementsOf((source.drawableSourceSet as? CDrawableSourceSet)?._sources)
				.filterIsInstance<CArtMeshSource>()
		val strays =
			meshes.filter { mesh ->
				val sampled =
					(mesh.texture as? GTexture2D)
						?.srcImageResource as? CImageResource
				sampled != null && sampled !in pageIdentities
			}

		if (strays.isNotEmpty()) {
			failures.add(
				"$label: ${strays.size} of ${meshes.size} drawables sample a resource that is not one of the " +
					"${pageResources.size} atlas page resources",
			)
		}
	}

	/**
	 * Computes the largest per-component absolute keyform-position difference (base + delta) between
	 * two models' drawable grids.
	 *
	 * @param PuppetModel source        The conversion source.
	 * @param PuppetModel reimported    The re-imported model.
	 * @param String      drawableIdRaw The drawable to compare.
	 * @return Float The maximum absolute component difference (0 when either grid is absent).
	 */
	private fun maxGeometryDrift(
		source: PuppetModel,
		reimported: PuppetModel,
		drawableIdRaw: String,
	): Float {
		val sourceDrawable = source.drawables.firstOrNull { it.id.raw == drawableIdRaw }
		val reimportedDrawable = reimported.drawables.firstOrNull { it.id.raw == drawableIdRaw }
		val sourceGrid = sourceDrawable?.geometryGrid ?: return 0f
		val reimportedGrid = reimportedDrawable?.geometryGrid ?: return 0f
		val sourceBase = sourceDrawable.mesh?.localPositions ?: return 0f
		val reimportedBase = reimportedDrawable.mesh?.localPositions ?: return 0f
		val reimportedByCoordinate = reimportedGrid.cells.associate { cell -> cell.coordinate.toList() to cell.form.positionDeltas }
		var maxDifference = 0f

		for (cell in sourceGrid.cells) {
			val reimportedDeltas = reimportedByCoordinate[cell.coordinate.toList()] ?: return Float.MAX_VALUE

			for (component in cell.form.positionDeltas.indices) {
				val sourceAbsolute = sourceBase.getOrElse(component) { 0f } + cell.form.positionDeltas[component]
				val reimportedAbsolute = reimportedBase.getOrElse(component) { 0f } + reimportedDeltas.getOrElse(component) { 0f }
				maxDifference = maxOf(maxDifference, abs(sourceAbsolute - reimportedAbsolute))
			}
		}

		return maxDifference
	}
}