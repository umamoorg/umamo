package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.interop.diffPuppetModels
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import org.umamo.ui.model.clipboard.copiedObjectsOf
import org.umamo.ui.model.clipboard.documentOf
import org.umamo.ui.model.clipboard.objectsIn
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/**
 * Everything a paste goes by survives the way through the shared clipboard: each corpus puppet copied whole, and in part so
 * that much of what it names was not copied, reads back as it was, with its art.
 *
 * Skips without the corpus.
 */
class ClipboardFileCorpusTest {
	private val samples: List<File> = System.getProperty("cmo3.probe")?.split(',').orEmpty().map(::File).filter { file -> file.isFile }

	private fun everythingIn(model: PuppetModel): List<SelectionTarget> =
		buildList {
			model.parts.forEach { part -> add(SelectionTarget.Part(part.id)) }
			model.drawables.forEach { drawable -> add(SelectionTarget.Drawable(drawable.id)) }
			// Last to first, since the order they are copied in is not always the document's.
			model.deformers.asReversed().forEach { deformer -> add(SelectionTarget.Deformer(deformer.id)) }
		}

	/** Every third object, and no part, which would bring all it holds. */
	private fun someOf(model: PuppetModel): List<SelectionTarget> = everythingIn(model).filter { target -> target !is SelectionTarget.Part }.filterIndexed { index, _ -> index % 3 == 0 }

	/** Writes a copy and reads it back, and says how large it was and how long both took. */
	private suspend fun assertSurvives(label: String, objects: ObjectCopy, art: SourceArtRasters) {
		val (document, written) = measureTimedValue { documentOf(objects, art) }
		val (read, readBack) = measureTimedValue { objectsIn(document, copiedObjectsOf(objects)) }
		val (there, artThere) = read
		println("[clipboard-file] $label: ${objects.targets.size} object(s), ${objects.model.atlas.tiles.size} tile(s), ${document.size / 1024} KiB, written in ${written.inWholeMilliseconds} ms, read in ${readBack.inWholeMilliseconds} ms")

		assertTrue(diffPuppetModels(objects.model, there.model).isEmpty, "$label: ${diffPuppetModels(objects.model, there.model)}")
		assertEquals(objects.model.sources, there.model.sources, label)
		assertEquals(objects.deformerIds, there.deformerIds, label)
		assertEquals(objects.deformerOrder.filter(objects.deformerIds.toSet()::contains), there.deformerOrder, label)
		assertEquals(objects.targets.toList(), there.targets.toList(), label)
		assertEquals(objects.active, there.active, label)

		// The id a paste gives a tile comes from these and its pixels.
		assertEquals(objects.model.atlas, there.model.atlas, label)
		objects.model.atlas.tiles.forEach { tile -> assertContentEquals(assertNotNull(art.pngOf(tile.id)), assertNotNull(artThere.pngOf(tile.id)), "$label: ${tile.id.raw}") }
		assertContentEquals(document, documentOf(there, artThere), "$label: nothing is lost on the way")
	}

	@Test
	fun everyPuppetSurvivesTheSharedClipboard() {
		if (samples.isEmpty()) {
			skipTest("cmo3.probe not present")
		}

		runBlocking {
			for (file in samples) {
				val document = opened(file.readBytes(), file.name, file.path)
				val model = document.puppet

				for ((label, targets) in listOf("whole" to everythingIn(model), "in part" to someOf(model))) {
					// A puppet with nothing in it has nothing to copy.
					val objects = model.objectCopyOf(targets) ?: continue
					assertSurvives("${file.name} $label", objects, document.artRasters)
				}
			}
		}
	}
}