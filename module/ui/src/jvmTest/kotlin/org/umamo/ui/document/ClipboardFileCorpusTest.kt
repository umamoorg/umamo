package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.umamo.edit.DocumentKey
import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.keyLandingsFor
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.vertexCopyOf
import org.umamo.edit.clipboard.withKeysPasted
import org.umamo.edit.keyform.geometryGridOf
import org.umamo.interop.diffPuppetModels
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.channelTrackOf
import org.umamo.runtime.model.meshOf
import org.umamo.testkit.skipTest
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.CopiedTracks
import org.umamo.ui.model.clipboard.CopiedVertices
import org.umamo.ui.model.clipboard.copiedObjectsOf
import org.umamo.ui.model.clipboard.copiedTracksOf
import org.umamo.ui.model.clipboard.copiedVerticesOf
import org.umamo.ui.model.clipboard.documentOf
import org.umamo.ui.model.clipboard.keysIn
import org.umamo.ui.model.clipboard.objectsIn
import org.umamo.ui.model.clipboard.verticesIn
import org.umamo.ui.transform.captureDrawableWorlds
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

/**
 * Everything a paste goes by survives the way through the shared clipboard: each corpus puppet copied whole, and in part so
 * that much of what it names was not copied, reads back as it was, with its art.  So do all of its keys, and its meshes.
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

	/** Everything of a puppet that can have keys. */
	private fun ownersIn(model: PuppetModel): List<KeyformOwner> =
		model.drawables.map { drawable -> KeyformOwner.Drawable(drawable.id) } +
			model.deformers.map { deformer -> KeyformOwner.Deformer(deformer.id) } +
			model.parts.map { part -> KeyformOwner.Part(part.id) } +
			model.glues.map { glue -> KeyformOwner.Glue(glue.meshA, glue.meshB) }

	/** Every key of every object, by track and parameter. */
	private fun keysIn(model: PuppetModel): List<Triple<KeyformTrackRef, Parameter, Int>> {
		val parameterById = model.parameters.associateBy { parameter -> parameter.id }

		return ownersIn(model).distinct().flatMap { owner ->
			val shape = model.geometryGridOf(owner)?.let { grid -> listOf(KeyformTrackRef.Geometry(owner) to grid) }.orEmpty()
			val values = FormChannel.entries.mapNotNull { channel -> KeyableTarget(owner, channel).let { target -> model.channelTrackOf(target)?.let { grid -> KeyformTrackRef.Channel(target) to grid } } }

			(shape + values).flatMap { (track, grid) ->
				grid.axes.flatMap { axis -> parameterById[axis.parameterId]?.let { parameter -> axis.keys.indices.map { keyIndex -> Triple(track, parameter, keyIndex) } }.orEmpty() }
			}
		}
	}

	/** Every key of a puppet copied at once, which is every kind of track there is, on one parameter and on several. */
	@Test
	fun everyKeySurvivesTheSharedClipboard() {
		if (samples.isEmpty()) {
			skipTest("cmo3.probe not present")
		}

		val copied = LinkedHashMap<String, Int>()

		runBlocking {
			for (file in samples) {
				val model = opened(file.readBytes(), file.name, file.path).puppet
				val pose = model.parameters.associate { parameter -> parameter.id to (parameter.min + parameter.max) / 3f }
				val copy = model.keyCopyOf(keysIn(model), pose, emptySet()) ?: continue
				val index = copiedTracksOf(copy)
				val (document, written) = measureTimedValue { assertNotNull(documentOf(ClipboardContent.Keys(copy, DocumentKey()))) }
				val (read, readBack) = measureTimedValue { keysIn(document, Json.decodeFromString<CopiedTracks>(Json.encodeToString(index))) }
				println("[clipboard-file] ${file.name}: ${copy.count} key(s) of ${copy.keys.size} track(s), ${document.size / 1024} KiB, written in ${written.inWholeMilliseconds} ms, read in ${readBack.inWholeMilliseconds} ms")

				assertEquals(copy.keys.map { entry -> listOf(entry.track, entry.parameter, entry.values, entry.fit) }, read.keys.map { entry -> listOf(entry.track, entry.parameter, entry.values, entry.fit) }, file.name)
				assertEquals(copy.pose, read.pose, file.name)
				assertTrue(diffPuppetModels(copy.model, read.model).isEmpty, "${file.name}: ${diffPuppetModels(copy.model, read.model)}")

				// To the same objects of a puppet that is not the one they are from, every key a little further on.
				val targets = everythingIn(model).toSet()
				val fromMemory = model.withKeysPasted(copy, keyLandingsFor(copy, targets, ParameterSelection(), fromAnotherDocument = true), pose)
				val throughFile = model.withKeysPasted(read, keyLandingsFor(read, targets, ParameterSelection(), fromAnotherDocument = true), pose)
				assertEquals(fromMemory.landed, throughFile.landed, file.name)
				assertTrue(diffPuppetModels(fromMemory.model, throughFile.model).isEmpty, "${file.name}: ${diffPuppetModels(fromMemory.model, throughFile.model)}")

				copy.keys.forEach { entry -> copied.merge("${entry.track::class.simpleName} of ${entry.track.owner::class.simpleName} on ${if (entry.grid.axes.size > 1) "several" else "one"}", 1, Int::plus) }
			}
		}

		if (copied.isEmpty()) {
			skipTest("no corpus puppet has keys")
		}

		println("[clipboard-file] tracks copied: $copied")
	}

	/** The mesh of every drawable copied whole. */
	@Test
	fun everyMeshSurvivesTheSharedClipboard() {
		if (samples.isEmpty()) {
			skipTest("cmo3.probe not present")
		}

		var meshes = 0

		for (file in samples) {
			val model = runBlocking { opened(file.readBytes(), file.name, file.path) }.puppet

			for (geometry in captureDrawableWorlds(model, emptyMap(), model.drawables.map { drawable -> drawable.id })) {
				val mesh = assertNotNull(model.meshOf(geometry.drawableId))
				val copy = model.vertexCopyOf(geometry.drawableId, IntArray(mesh.vertexCount) { vertexIndex -> vertexIndex }, mesh.indices, mesh.looseEdges, geometry.world) ?: continue
				val read = verticesIn(Json.decodeFromString<CopiedVertices>(Json.encodeToString(copiedVerticesOf(copy))))
				val label = "${file.name}: ${geometry.drawableId.raw}"

				assertContentEquals(copy.world, read.world, label)
				assertContentEquals(copy.triangles, read.triangles, label)
				assertContentEquals(copy.looseEdges, read.looseEdges, label)
				assertEquals(copy.worldOriginX to copy.worldOriginZ, read.worldOriginX to read.worldOriginZ, label)
				meshes++
			}
		}

		if (meshes == 0) {
			skipTest("no corpus puppet has a mesh that is drawn")
		}

		println("[clipboard-file] $meshes mesh(es) copied")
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