package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.DocumentKey
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.deformerSelfAndDescendants
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.testkit.skipTest
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.transform.captureDrawableWorlds
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pastes a warp of another document, with everything under it and its art, into an opened CMO3 and exports it.  The
 * copy is of the same model with its artwork files somewhere else, so every id in it is taken and none of its art is the
 * document's own; one of its tiles comes from no file.
 *
 * Read back, each pasted drawable has its art and draws as the session draws it, what was there is unchanged, and an
 * unedited export of the file is byte-identical.  The CMO3 is written to build/pasted-art for Cmo3ShapeGateTest and the
 * official editor.
 *
 * Skips without the corpus sample.
 */
class PastedArtCmo3ExportGateTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun artPastedFromAnotherDocumentExportsAndReopens() =
		runBlocking {
			val file = sample ?: skipTest("cmo3.sample not present; skipping the pasted art export gate")
			val document = opened(file.readBytes(), file.name, file.path)
			val copied = elsewhere(document.puppet)
			val warp =
				copied.deformers.filterIsInstance<Deformer.Warp>().filter { candidate -> tiledArtUnder(copied, candidate).size in 3..12 }.maxBy { candidate -> tiledArtUnder(copied, candidate).size }
			val originals = tiledArtUnder(copied, warp)
			val looseTile = copied.drawables.first { drawable -> drawable.id == originals.first() }.atlasTileId
			val withLoose = copied.copy(atlas = copied.atlas.copy(tiles = copied.atlas.tiles.map { tile -> if (tile.id == looseTile) tile.copy(source = null) else tile }))
			val targets = copied.deformerSelfAndDescendants(warp.id).map { deformerId -> SelectionTarget.Deformer(deformerId) } + originals.map { drawableId -> SelectionTarget.Drawable(drawableId) }
			val objects = assertNotNull(withLoose.objectCopyOf(targets))
			val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(objects, DocumentKey(), document.artRasters) }
			println("[pasted-art] ${file.name}: ${originals.size} drawable(s) under ${warp.name}, over ${objects.model.atlas.tiles.size} tile(s) of ${objects.model.sources.size} file(s)")

			OpenDocumentWindow(document, this, temporaryFolder.root).whileOpen {
				paste(clipboard)
				val after = session.model.value
				val copies = assertIs<ClipboardContent.Objects>(clipboard.content).lastPastedIn(session.documentKey)
				val pasted = originals.map { drawableId -> assertIs<SelectionTarget.Drawable>(copies[SelectionTarget.Drawable(drawableId)]).id }
				assertEquals(document.puppet.atlas.tiles.size + objects.model.atlas.tiles.size, after.atlas.tiles.size, "every tile is art of its own")
				val restDrift = worstDrift(worldsAt(document.puppet, emptyMap(), originals), worldsAt(after, emptyMap(), pasted))
				assertTrue(restDrift <= 0.1f, "the paste rests where it was copied from ($restDrift px)")

				val exportedBytes = export()
				val exportFile = File("build/pasted-art/${file.nameWithoutExtension}PastedArtExportTest.cmo3")
				exportFile.parentFile.mkdirs()
				exportFile.writeBytes(exportedBytes)
				println("[pasted-art]   wrote ${exportFile.absolutePath}")

				val reopened = assertIs<Cmo3Document>(opened(exportedBytes, "gate.cmo3", "/art/gate.cmo3"))
				assertEquals(after.drawables.map { drawable -> drawable.id }.toSet(), reopened.puppet.drawables.map { drawable -> drawable.id }.toSet())

				for ((original, copy) in originals.zip(pasted)) {
					assertSameArt(document.puppet, original, document, reopened.puppet, copy, reopened)
				}

				for (untouched in originals) {
					assertSameArt(document.puppet, untouched, document, reopened.puppet, untouched, reopened)
				}

				val poses = listOf(emptyMap<ParameterId, Float>()) + after.parameters.flatMap { parameter -> listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max)) }
				val rest = worldsAt(after, emptyMap(), pasted)
				assertTrue(poses.maxOf { pose -> worstDrift(rest, worldsAt(after, pose, pasted)) } > 1f, "probe: the pasted art is moved by this document's parameters")
				val drift = poses.maxOf { pose -> worstDrift(worldsAt(after, pose, pasted), worldsAt(reopened.puppet, pose, pasted)) }
				println("[pasted-art]   the pasted art reopens within $drift px over ${poses.size} poses")
				assertTrue(drift <= 1e-2f, "the pasted art reopens where the session has it ($drift px)")

				val identity = prepareCmo3Export(reopened, reopened.puppet, reopened.textures, "gate", 0L, 0)
				assertTrue(identity.report.isEmpty, "an unedited export owes nothing: ${identity.report.notices}")
				assertContentEquals(mainXmlOf(exportedBytes), mainXmlOf(Cmo3.write(identity.model)), "main.xml survives the reopen byte-identical")
			}
		}

	/** [model] as another document has it: the same ids, over artwork files that are not this one's. */
	private fun elsewhere(model: PuppetModel): PuppetModel = model.copy(sources = model.sources.map { source -> source.copy(path = "/elsewhere/${source.name}", contentHash = null) })

	/** The drawables under [warp], at any depth, when each has a mesh and a tile; else none. */
	private fun tiledArtUnder(model: PuppetModel, warp: Deformer.Warp): List<DrawableId> {
		val inside = model.deformerSelfAndDescendants(warp.id).toSet()
		val art = model.drawables.filter { drawable -> drawable.parentDeformerId in inside }

		return if (art.all { drawable -> drawable.mesh != null && drawable.atlasTileId != null }) art.map { drawable -> drawable.id } else emptyList()
	}

	/** Asserts two drawables show the same pixels at every vertex: the same art, and the same coordinates in it. */
	private fun assertSameArt(expectedModel: PuppetModel, expectedId: DrawableId, expectedIn: PuppetDocument, actualModel: PuppetModel, actualId: DrawableId, actualIn: PuppetDocument) {
		val expected = expectedModel.drawables.first { drawable -> drawable.id == expectedId }
		val actual = actualModel.drawables.first { drawable -> drawable.id == actualId }
		val expectedArt = assertNotNull(expectedIn.artRasters.decodeRaster(assertNotNull(expected.atlasTileId)))
		val actualArt = assertNotNull(actualIn.artRasters.decodeRaster(assertNotNull(actual.atlasTileId)), "$actualId has art")
		assertEquals(expectedArt.width to expectedArt.height, actualArt.width to actualArt.height, "$actualId's art is of its size")
		assertContentEquals(expectedArt.rgba, actualArt.rgba, "$actualId has its own art")
		val expectedUvs = applyAffine(assertNotNull(expected.mesh).uvs, assertNotNull(expectedModel.atlas.storedToArtAffineForTile(assertNotNull(expected.atlasTileId))))
		val actualUvs = applyAffine(assertNotNull(actual.mesh).uvs, assertNotNull(actualModel.atlas.storedToArtAffineForTile(assertNotNull(actual.atlasTileId))))
		assertTrue(worstDrift(listOf(expectedUvs), listOf(actualUvs)) <= 1e-3f, "$actualId samples its art where the original does")
	}

	private fun mainXmlOf(bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content

	private fun worldsAt(model: PuppetModel, pose: Map<ParameterId, Float>, drawableIds: List<DrawableId>): List<FloatArray> = captureDrawableWorlds(model, pose, drawableIds).map { geometry -> geometry.world }

	private fun worstDrift(first: List<FloatArray>, second: List<FloatArray>): Float {
		assertEquals(first.map { positions -> positions.size }, second.map { positions -> positions.size }, "the same vertex counts on both sides")

		return first.zip(second).maxOf { (left, right) -> left.indices.maxOf { index -> abs(left[index] - right[index]) } }
	}
}