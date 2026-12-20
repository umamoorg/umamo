package org.umamo.interop.cmo3

import org.junit.Assume
import org.umamo.format.art.SourceLayerKind
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelImage
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CModelImageGroup
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.cmo3.model.gen.GTransform2
import org.umamo.format.cmo3.model.gen.ModelImageEntry
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.type.CAffine
import org.umamo.format.cmo3.model.type.GVector2
import org.umamo.format.psd.PsdReader
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.cmo3SourceArtOf
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.atlasBindingFor
import org.umamo.runtime.model.atlasPixelOf
import org.umamo.runtime.model.layerUvsFromAtlasUvs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Validates the atlas-placement recovery convention against real files, which is what keeps a sign or
 * ordering error from passing unnoticed: a wrong rotation sign still round-trips (the synthetic tests
 * in SourceArtRastersTest cannot catch it), and it is invisible on the axis-aligned majority - only the
 * corpus's genuinely rotated packings expose it.
 *
 * The check is the format's own documented composition (docs/format/CMO3.md §6): a model image is
 * upright canvas-space art, so `atlasLocalToCanvasTransform` composed with
 * `materialLocalToAtlasTransform` must reproduce `_materialLocalToCanvasTransform` exactly.  Reading
 * our AtlasPlacement out of the entry and pushing a point through [atlasPixelOf] must therefore land
 * where the file's own two affines say it lands.
 *
 * Gated on `cmo3.probe` (the whole corpus, comma-separated; the build defaults it to the local corpus,
 * and an explicit `-D` overrides that); self-skips by JUnit assumption when it names no readable file, so
 * an unfed run reports skipped rather than green.
 */
class Cmo3AtlasIngestCorpusTest {
	private companion object {
		/**
		 * How much of a drawable's recovered mapping must land on its layer's frame.  Generous, because
		 * an authored mesh reaching well past its art is normal; a mis-wired recovery overlaps by nothing
		 * at all, so anything short of total displacement still fails this decisively.
		 */
		const val MINIMUM_FRAME_OVERLAP = 0.25f

		/**
		 * How far past its art a mesh may reach before that counts against the overlap, in layer pixels.
		 * The auto-mesh rings outside the opaque region (CMO3.md §6 measures ~20px per side on Erica) and
		 * authored meshes extend further for deformation coverage.  A pixel quantity, deliberately: as a
		 * fraction the same margin is nothing on a 1021x1405 layer and everything on a 14x10 one.
		 */
		const val MESH_MARGIN_PIXELS = 32f
	}

	/**
	 * The fraction of a mapping's own bounding box that falls inside the layer's frame, that frame
	 * widened by [MESH_MARGIN_PIXELS] so a normal mesh margin does not read as a miss.
	 *
	 * @param FloatArray layerUvs    The recovered layer-frame texture coordinates, interleaved (u, v).
	 * @param Int        layerWidth  The layer's width in pixels (converts the margin into this uv frame).
	 * @param Int        layerHeight The layer's height in pixels.
	 * @return Float The overlapping fraction, 0 when the mapping misses the frame entirely.
	 */
	private fun frameOverlapFractionOf(layerUvs: FloatArray, layerWidth: Int, layerHeight: Int): Float {
		var minU = Float.MAX_VALUE
		var maxU = -Float.MAX_VALUE
		var minV = Float.MAX_VALUE
		var maxV = -Float.MAX_VALUE
		var componentIndex = 0

		while (componentIndex + 1 < layerUvs.size) {
			minU = minOf(minU, layerUvs[componentIndex])
			maxU = maxOf(maxU, layerUvs[componentIndex])
			minV = minOf(minV, layerUvs[componentIndex + 1])
			maxV = maxOf(maxV, layerUvs[componentIndex + 1])
			componentIndex += 2
		}

		val spanU = maxU - minU
		val spanV = maxV - minV

		if (spanU <= 0f || spanV <= 0f) {
			return 0f
		}

		val marginU = MESH_MARGIN_PIXELS / layerWidth
		val marginV = MESH_MARGIN_PIXELS / layerHeight
		val insideU = minOf(maxU, 1f + marginU) - maxOf(minU, -marginU)
		val insideV = minOf(maxV, 1f + marginV) - maxOf(minV, -marginV)

		if (insideU <= 0f || insideV <= 0f) {
			return 0f
		}

		return (insideU * insideV) / (spanU * spanV)
	}

	/**
	 * Whether the mapping's bounding box fully covers the layer's frame, each edge allowed to fall
	 * short by [MESH_MARGIN_PIXELS].
	 *
	 * The second acceptance shape beside the overlap fraction: a converted document's layer is the
	 * crop TRIMMED to its opaque pixels, so a mesh with a wide transparent reach maps to a box many
	 * times the layer's area and the landing fraction goes small - while the box still sits squarely
	 * OVER the art.  A mis-wired recovery displaces the box off the layer entirely and satisfies
	 * neither shape.
	 *
	 * @param FloatArray layerUvs    The recovered layer-frame texture coordinates, interleaved (u, v).
	 * @param Int        layerWidth  The layer's width in pixels (converts the margin into this uv frame).
	 * @param Int        layerHeight The layer's height in pixels.
	 * @return Boolean True when the mapping's box covers the layer's frame within the margin.
	 */
	private fun mappingCoversLayer(layerUvs: FloatArray, layerWidth: Int, layerHeight: Int): Boolean {
		var minU = Float.MAX_VALUE
		var maxU = -Float.MAX_VALUE
		var minV = Float.MAX_VALUE
		var maxV = -Float.MAX_VALUE
		var componentIndex = 0

		while (componentIndex + 1 < layerUvs.size) {
			minU = minOf(minU, layerUvs[componentIndex])
			maxU = maxOf(maxU, layerUvs[componentIndex])
			minV = minOf(minV, layerUvs[componentIndex + 1])
			maxV = maxOf(maxV, layerUvs[componentIndex + 1])
			componentIndex += 2
		}

		val marginU = MESH_MARGIN_PIXELS / layerWidth
		val marginV = MESH_MARGIN_PIXELS / layerHeight

		return minU <= marginU && minV <= marginV && maxU >= 1f - marginU && maxV >= 1f - marginV
	}

	private fun elements(collection: Any?): List<Any?> =
		when (collection) {
			is Map<*, *> -> collection.values.toList()
			is Iterable<*> -> collection.toList()
			is Array<*> -> collection.toList()
			else -> emptyList()
		}

	private fun corpusFiles(): List<File> =
		(System.getProperty("cmo3.probe") ?: "")
			.split(",")
			.map { path -> path.trim() }
			.filter { path -> path.isNotEmpty() }
			.map { path -> File(path) }
			.filter { file -> file.isFile }

	/** Applies a CMO3 affine (m00 m01 m02 / m10 m11 m12) to a point. */
	private fun applyAffine(affine: CAffine, x: Float, y: Float): FloatArray =
		floatArrayOf(
			affine.m00 * x + affine.m01 * y + affine.m02,
			affine.m10 * x + affine.m11 * y + affine.m12,
		)

	/** Our AtlasPlacement as read out of one atlas entry, matching cmo3AtlasIngest's own reading. */
	private fun placementOf(entry: ModelImageEntry, pageIndex: Int): AtlasPlacement? {
		// CMO3: ModelImageEntry field materialLocalToAtlasTransform
		val transform = entry.materialLocalToAtlasTransform as? GTransform2 ?: return null
		val position = transform.position as? GVector2
		val scale = transform.scale as? GVector2

		return AtlasPlacement(
			pageIndex = pageIndex,
			positionX = position?.x ?: 0f,
			positionY = position?.y ?: 0f,
			scaleX = scale?.x ?: 1f,
			scaleY = scale?.y ?: 1f,
			rotationDegrees = transform.eulerAngle,
		)
	}

	/**
	 * The store builder end to end on real documents: an art-bearing model must surface an inventory,
	 * bind its drawables to it, and land each bound drawable's recovered mapping ON its layer's art.
	 *
	 * Overlap, not containment, is the invariant.  A mesh legitimately reaches past the art it samples -
	 * the auto-mesh rings outside the opaque region and an authored mesh often extends further still so
	 * deformation has coverage (the corpus's forearms reach ~140px past a 576x646 layer) - and the UV
	 * editor draws unclipped for exactly that reason.  What a mis-wired recovery does instead is land the
	 * mesh somewhere else entirely: applying a page-space placement to uvs that already address their art
	 * threw modelA's meshes thousands of pixels off, overlapping their layer not at all.
	 */
	@Test
	fun storeBindsCorpusDrawablesToArtTheirMappingsLandOn() {
		val files = corpusFiles()
		Assume.assumeTrue("[layer-store] no cmo3.probe corpus models", files.isNotEmpty())

		var filesWithLayers = 0
		var boundDrawables = 0
		var checkedMappings = 0
		var worstOverlap = 1f
		var missedMappings = 0
		val failures = mutableListOf<String>()

		for (file in files) {
			val root = Cmo3.read(file).root as? CModelSource ?: continue
			val puppet = Cmo3Import.fromModelSource(root)

			if (puppet.atlas.isEmpty) {
				continue
			}

			filesWithLayers++

			for (drawable in puppet.drawables) {
				val binding = puppet.atlasBindingFor(drawable) ?: continue
				boundDrawables++
				val layer = puppet.atlas.tileById[drawable.atlasTileId] ?: continue
				val uvs = drawable.mesh?.uvs ?: continue

				if (uvs.isEmpty()) {
					continue
				}

				val layerUvs = layerUvsFromAtlasUvs(uvs, binding, layer.width, layer.height) ?: continue
				checkedMappings++
				val overlap = frameOverlapFractionOf(layerUvs, layer.width, layer.height)
				// Either shape says the mapping lands ON its art: mostly inside the layer, or fully
				// covering it (a trim-tight converted crop under a wide-reaching mesh).
				val landsOnLayer = overlap >= MINIMUM_FRAME_OVERLAP || mappingCoversLayer(layerUvs, layer.width, layer.height)
				worstOverlap = minOf(worstOverlap, overlap)

				if (!landsOnLayer) {
					missedMappings++
				}

				if (!landsOnLayer && failures.size < 10) {
					failures.add(
						"${file.name} ${drawable.id.raw} -> ${layer.name}: only $overlap of its mapping lands on the " +
							"layer (${layer.width}x${layer.height}) on a ${binding.pageWidth}x${binding.pageHeight} " +
							"page, placement=${binding.placement}",
					)
				}
			}
		}

		println(
			"[layer-store] $filesWithLayers art-bearing files, $boundDrawables bound drawables, " +
				"$checkedMappings mappings checked, $missedMappings below the $MINIMUM_FRAME_OVERLAP overlap bound, " +
				"least overlap $worstOverlap",
		)
		assertTrue(filesWithLayers > 0, "no corpus file surfaced any source layers; the builder walk is broken")
		assertTrue(boundDrawables > 0, "no drawable bound to a source layer; the drawable join is broken")
		assertTrue(checkedMappings > 0, "no uv mapping was checked; the recovery is untested against real meshes")
		assertTrue(failures.isEmpty(), "recovered mappings do not land on their layer:\n" + failures.joinToString("\n"))
	}

	/**
	 * Toggling the source-artwork display changes nothing about how coordinates are read.
	 *
	 * The display mode picks which texture is sampled; the frame the stored coordinates live in is a
	 * fact of the file.  Deriving the frame from the mode passed every import-time check - the two agree
	 * there - and broke the moment a rigger flipped the switch, drawing every mesh in the layer view at
	 * its atlas position instead of on its artwork.  Checked on real documents in BOTH modes, because
	 * the corpus carries files saved each way.
	 */
	@Test
	fun theDisplayModeNeverReinterpretsCorpusCoordinates() {
		val files = corpusFiles()
		Assume.assumeTrue("[layer-toggle] no cmo3.probe corpus models", files.isNotEmpty())

		var checkedFiles = 0
		var checkedBindings = 0
		var placedBindings = 0
		val failures = mutableListOf<String>()

		for (file in files) {
			val root = Cmo3.read(file).root as? CModelSource ?: continue
			val asSaved = Cmo3Import.fromModelSource(root)

			if (asSaved.atlas.isEmpty) {
				continue
			}

			checkedFiles++
			val toggled = asSaved.copy(rendersFromSourceLayers = !asSaved.rendersFromSourceLayers)

			for (drawable in asSaved.drawables) {
				val before = asSaved.atlasBindingFor(drawable)
				val after = toggled.atlasBindingFor(drawable)
				checkedBindings++

				if (before?.placement != null) {
					placedBindings++
				}

				if (before != after && failures.size < 10) {
					failures.add("${file.name} ${drawable.id.raw}: $before became $after when the display flipped")
				}
			}
		}

		println(
			"[layer-toggle] $checkedFiles art-bearing files, $checkedBindings bindings held across the toggle, " +
				"$placedBindings of them placed",
		)
		assertTrue(checkedFiles > 0, "no corpus file surfaced an atlas; the walk is broken")
		assertTrue(placedBindings > 0, "no placed binding was checked; the toggle guard would pass vacuously")
		assertTrue(failures.isEmpty(), "the display mode reinterpreted coordinates:\n" + failures.joinToString("\n"))
	}

	@Test
	fun placementForwardMatchesTheFormatsOwnComposition() {
		val files = corpusFiles()
		Assume.assumeTrue("[layer-recovery] no cmo3.probe corpus models", files.isNotEmpty())

		// Sample points spanning a plausible layer extent, so a rotation error shows up as a mismatch
		// rather than cancelling at the origin.
		val samplePoints = listOf(0f to 0f, 137f to 0f, 0f to 251f, 137f to 251f)
		val sampleExtent = 251f
		// The composition cannot be exact: the entry's scale and the atlas-to-canvas fit are separately
		// rounded floats, so their product misses identity by a small relative epsilon that the art's own
		// extent multiplies up (modelA's worst case measures ~1e-3 relative).  A model image is upright
		// canvas-space art - its material-to-canvas is a pure translation - so layer units ARE canvas
		// units here and the bound is simply proportional to the sample extent.  This stays a razor-sharp
		// convention check regardless: a wrong rotation sign or operand order displaces a sample by the
		// extent itself (hundreds of units), three orders of magnitude past this.
		val tolerance = 0.05f + 2e-3f * sampleExtent
		var checkedEntries = 0
		var checkedRotated = 0
		var checkedScaled = 0
		var worstResidual = 0f
		var worstRotatedResidual = 0f
		val failures = mutableListOf<String>()

		for (file in files) {
			val root = Cmo3.read(file).root as? CModelSource ?: continue
			val textureManager = root.textureManager as? CTextureManager ?: continue
			val modelImagesByGuid =
				elements(textureManager._modelImageGroups)
					.filterIsInstance<CModelImageGroup>()
					.flatMap { group -> elements(group._modelImages).filterIsInstance<CModelImage>() }
					.mapNotNull { image -> (image.guid as? Guid)?.uuid?.let { uuid -> uuid to image } }
					.toMap()

			for ((pageIndex, atlas) in elements(textureManager._textureAtlases).filterIsInstance<CTextureAtlas>().withIndex()) {
				for (entry in elements(atlas.modelImages).filterIsInstance<ModelImageEntry>()) {
					val guid = (entry.modelImageGuid as? Guid)?.uuid ?: continue
					val modelImage = modelImagesByGuid[guid] ?: continue
					// CMO3: ModelImageEntry field atlasLocalToCanvasTransform / CModelImage field
					// _materialLocalToCanvasTransform - the two halves of the documented composition.
					val atlasToCanvas = entry.atlasLocalToCanvasTransform as? CAffine ?: continue
					val materialToCanvas = modelImage._materialLocalToCanvasTransform as? CAffine ?: continue
					val placement = placementOf(entry, pageIndex) ?: continue

					checkedEntries++

					if (placement.rotationDegrees != 0f) {
						checkedRotated++
					}

					if (placement.scaleX != 1f || placement.scaleY != 1f) {
						checkedScaled++
					}

					for ((layerX, layerY) in samplePoints) {
						val viaPlacement = atlasPixelOf(placement, layerX, layerY)
						val throughFile = applyAffine(atlasToCanvas, viaPlacement[0], viaPlacement[1])
						val expected = applyAffine(materialToCanvas, layerX, layerY)
						val residual =
							maxOf(
								kotlin.math.abs(throughFile[0] - expected[0]),
								kotlin.math.abs(throughFile[1] - expected[1]),
							)
						worstResidual = maxOf(worstResidual, residual)

						if (placement.rotationDegrees != 0f) {
							worstRotatedResidual = maxOf(worstRotatedResidual, residual)
						}

						if (residual > tolerance && failures.size < 10) {
							failures.add(
								"${file.name} guid=$guid angle=${placement.rotationDegrees} " +
									"scale=(${placement.scaleX}, ${placement.scaleY}) at ($layerX, $layerY): " +
									"placement->file (${throughFile[0]}, ${throughFile[1]}) vs " +
									"declared (${expected[0]}, ${expected[1]}), residual $residual",
							)
						}
					}
				}
			}
		}

		println(
			"[layer-recovery] composed $checkedEntries placements ($checkedRotated rotated, $checkedScaled scaled) " +
				"across ${files.size} corpus files; worst residual $worstResidual (rotated: $worstRotatedResidual), " +
				"tolerance $tolerance",
		)
		assertTrue(checkedEntries > 0, "no atlas placements were checked; the corpus walk is broken")
		// Non-vacuity: an axis-aligned-only run would pass under EITHER rotation sign, so the rotated
		// packings must actually be present for this test to mean anything.
		assertTrue(checkedRotated > 0, "no rotated placement was checked; the rotation convention is unverified")
		assertTrue(
			failures.isEmpty(),
			"placement composition disagrees with the file's own affines:\n" + failures.joinToString("\n"),
		)
		// The rotated packings are what the convention actually hinges on, so hold them to the same bound
		// explicitly rather than letting them hide inside an aggregate that the axis-aligned majority passes.
		assertTrue(
			worstRotatedResidual <= tolerance,
			"a rotated placement composes to $worstRotatedResidual, past the $tolerance bound",
		)
	}

	/**
	 * Every CMO3-origin tile that recovers a source binding names one of the layered images the texture
	 * manager lists, keyed the way the inventory walk keys the decomposed tree: by the Photoshop layer
	 * id the editor recorded ("lyid:", stable unless suffixed for a duplicate), else by name ("name:",
	 * never stable) - and the model must say which, rather than pass a name off as a stable key.
	 */
	@Test
	fun corpusTilesBindToTheLayeredImagesTheEditorDecomposed() {
		val files = corpusFiles()
		Assume.assumeTrue("cmo3.probe names no readable file", files.isNotEmpty())
		var boundFileCount = 0

		for (file in files) {
			val puppet = Cmo3Import.fromModelSource(Cmo3.read(file.readBytes()).root as CModelSource)

			if (puppet.atlas.tiles.isEmpty()) {
				// The blank skeleton: no PSD was ever imported into it, so there is nothing to bind.
				println("${file.name}: no tiles, nothing to bind")

				continue
			}

			val sourceIds = puppet.sources.map { source -> source.id }.toSet()
			assertTrue(puppet.sources.isNotEmpty(), "${file.name}: the layered images the editor imported are listed")
			assertTrue(puppet.sources.all { source -> source.format.isNotEmpty() }, "${file.name}: every source records its format")
			var bound = 0

			for (tile in puppet.atlas.tiles) {
				val source = tile.source ?: continue
				bound++
				assertTrue(source.sourceId in sourceIds, "${file.name}: tile '${tile.name}' binds to a listed source")
				val byLayerId = source.layerKey.startsWith("lyid:")
				assertTrue(byLayerId || source.layerKey.startsWith("name:"), "${file.name}: tile '${tile.name}' is keyed by Photoshop layer id or by name")
				assertEquals(byLayerId && '#' !in source.layerKey, source.stableKey, "${file.name}: a layer-id key is stable, a name or suffixed key is not")
			}

			assertTrue(bound > 0, "${file.name}: at least one tile recovers its source layer")
			// The inventory walk lists the decomposed layer tree, and every binding names one of its rows
			// under the same key - the Sources space shows a stray binding otherwise.
			val inventoryKeysBySource = puppet.sources.associate { source -> source.id to source.layers.mapTo(HashSet()) { layer -> layer.key } }
			assertTrue(puppet.sources.any { source -> source.layers.isNotEmpty() }, "${file.name}: the layered images list their layers")

			for (source in puppet.sources) {
				// The Sources space keys its rows on the layer key; Erica alone has twenty layers named "1".
				assertEquals(source.layers.size, inventoryKeysBySource.getValue(source.id).size, "${file.name}: '${source.name}' lists one key per layer")
			}

			var stray = 0

			for (tile in puppet.atlas.tiles) {
				val source = tile.source ?: continue

				if (source.layerKey !in inventoryKeysBySource[source.sourceId].orEmpty()) {
					stray++
				}
			}

			assertEquals(0, stray, "${file.name}: bindings that name no inventory row")
			println("${file.name}: ${puppet.sources.size} source(s), ${puppet.sources.sumOf { source -> source.layers.size }} inventory rows, $bound of ${puppet.atlas.tiles.size} tiles bound")
			boundFileCount++
		}

		Assume.assumeTrue("cmo3.probe names no file that carries tiles to bind", boundFileCount > 0)
	}

	/**
	 * The walk's layer-id keys are the PSD reader's own: for every corpus CMO3 with a same-named PSD
	 * beside it (test/corpus/psd/<name>.psd), the layered image the editor decomposed from that PSD
	 * shares its "lyid:" keys with a fresh read of the file, and each shared key names the same layer in
	 * both.  That is the identity a CMO3-origin document re-imports against its PSD on, so a numeric
	 * coincidence would be caught by the name check and a wrong byte order by the share count.
	 */
	@Test
	fun cmo3LayerIdsAreThePsdReadersKeys() {
		val pairs =
			corpusFiles().mapNotNull { cmo3File ->
				val psdFile = File(cmo3File.parentFile?.parentFile, "psd/${cmo3File.nameWithoutExtension}.psd")
				if (psdFile.isFile) cmo3File to psdFile else null
			}
		Assume.assumeTrue("no corpus CMO3 has a same-named PSD beside it", pairs.isNotEmpty())

		for ((cmo3File, psdFile) in pairs) {
			val puppet = Cmo3Import.fromModelSource(Cmo3.read(cmo3File.readBytes()).root as CModelSource)
			val psdNameByKey = PsdReader.read(psdFile.readBytes()).layers.associate { layer -> layer.id.raw to layer.name }
			// The decomposed image with the most layers is the model's main PSD; its recorded name is the
			// artist's file name, not the corpus's, so it cannot be matched by name.
			val source = assertNotNull(puppet.sources.filter { source -> source.format == "psd" }.maxByOrNull { source -> source.layers.size }, "${cmo3File.name}: a decomposed PSD is listed")
			val layerIdRows = source.layers.filter { layer -> layer.key.startsWith("lyid:") }
			assertTrue(layerIdRows.isNotEmpty(), "${cmo3File.name}: the editor recorded Photoshop layer ids")
			var shared = 0

			for (row in layerIdRows) {
				val psdName = psdNameByKey[row.key] ?: continue
				shared++
				assertEquals(psdName, row.name, "${cmo3File.name}: ${row.key} names the same layer in the CMO3 and the PSD")
			}

			assertTrue(shared * 2 >= layerIdRows.size, "${cmo3File.name}: the PSD shares most of the CMO3's layer ids ($shared of ${layerIdRows.size})")
			println("${cmo3File.name} vs ${psdFile.name}: ${layerIdRows.size} layer-id rows, $shared shared with the PSD reader, every name agrees")
		}
	}

	/**
	 * The decomposed layer tree reads back as source art keyed exactly as the bindings are: every
	 * listed file yields a document whose layer keys are the inventory's, and each raster layer's
	 * pixels decode at its recorded bounds - the pixels a relink pulls when the file itself is gone.
	 */
	@Test
	fun decomposedLayersReadBackAsSourceArt() {
		val files = corpusFiles()
		Assume.assumeTrue("cmo3.probe names no readable file", files.isNotEmpty())
		var decodedLayers = 0

		for (file in files) {
			val cmo3 = Cmo3.read(file.readBytes())
			val root = cmo3.root as CModelSource
			val puppet = Cmo3Import.fromModelSource(root)

			for (source in puppet.sources) {
				val art = assertNotNull(cmo3SourceArtOf(root, source.id) { resource -> cmo3.extractLayerPng(resource) }, "${file.name}: '${source.name}' reads back")
				assertEquals(source.layers.map { layer -> layer.key }, art.layers.map { layer -> layer.id.raw }, "${file.name}: '${source.name}' keys as the inventory does")

				for ((row, layer) in source.layers.zip(art.layers)) {
					assertEquals(row.left, layer.bounds.left)
					assertEquals(row.top, layer.bounds.top)

					if (layer.kind != SourceLayerKind.Raster) {
						continue
					}

					assertEquals(row.width, layer.raster.width, "${file.name}: '${layer.name}' decodes at its bounds' width")
					assertEquals(row.height, layer.raster.height, "${file.name}: '${layer.name}' decodes at its bounds' height")
					decodedLayers++
				}
			}
		}

		assertTrue(decodedLayers > 0, "some raster layer decoded")
		println("decomposed art: $decodedLayers layer(s) decoded across ${files.size} file(s)")
	}
}