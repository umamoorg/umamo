package org.umamo.ui.model.clipboard

import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.DocumentKey
import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.keyLandingsFor
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.vertexCopyFrom
import org.umamo.edit.clipboard.withKeysPasted
import org.umamo.interop.diffPuppetModels
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier
import org.umamo.runtime.modifier.modifiersByOwner
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.transform.StructureTestRig
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies that copied keys and vertices round-trip losslessly through shared clipboard files or are rejected. */
class ClipboardFileTest {
	private val rig = StructureTestRig
	private val files = ClipboardFiles(OkioAppStorage(FakeFileSystem(), "/config".toPath(), "/data".toPath(), "/cache".toPath()))
	private val swing = rig.model().parameters.single()
	private val turn = Parameter(ParameterId("Turn"), "Turn", -30f, 30f, 0f)
	private val left = DrawableId("left")
	private val right = DrawableId("right")
	private val leftShape = KeyformTrackRef.Geometry(KeyformOwner.Drawable(left))
	private val cagedShape = KeyformTrackRef.Geometry(KeyformOwner.Drawable(DrawableId("caged")))
	private val spinShape = KeyformTrackRef.Geometry(KeyformOwner.Deformer(rig.spin))
	private val leftOpacity = KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Drawable(left), FormChannel.OPACITY))
	private val bodyOpacity = KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Part(rig.partId), FormChannel.OPACITY))
	private val glueIntensity = KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Glue(left, right), FormChannel.GLUE_INTENSITY))

	/** Channel grid keyed at both ends of [turn]. */
	private fun onTurn(channel: FormChannel, atMinimum: Float, atMaximum: Float): ChannelGrids =
		ChannelGrids(mapOf(channel to KeyformGrid<ChannelValue>(listOf(KeyformAxis(turn.id, floatArrayOf(-30f, 30f))), listOf(KeyformCell(intArrayOf(0), ChannelValue.Scalar(atMinimum)), KeyformCell(intArrayOf(1), ChannelValue.Scalar(atMaximum))))))

	/** Rig with a 2-parameter shape grid and 1-parameter opacity and glue grids. */
	private val puppet: PuppetModel =
		rig.model().let { model ->
			val swingKeys = floatArrayOf(-1f, 0f, 1f)
			val turnKeys = floatArrayOf(-30f, 30f)
			val shape =
				KeyformGrid(
					listOf(KeyformAxis(swing.id, swingKeys), KeyformAxis(turn.id, turnKeys)),
					turnKeys.indices.flatMap { turnIndex -> swingKeys.indices.map { swingIndex -> KeyformCell(intArrayOf(swingIndex, turnIndex), MeshDeltaForm(FloatArray(6) { component -> swingKeys[swingIndex] * turnKeys[turnIndex] + component / 3f })) } },
				)

			model.copy(
				parameters = listOf(swing, turn),
				drawables = model.drawables.map { drawable -> if (drawable.id == left) drawable.copy(geometryGrid = shape, channelGrids = onTurn(FormChannel.OPACITY, 0.1f, 0.7f)) else drawable },
				parts = model.parts.map { part -> part.copy(channelGrids = onTurn(FormChannel.OPACITY, 1f, 0.3f)) },
				glues = listOf(Glue(left, right, listOf(GluePair(0, 0, 0.5f, 0.5f)), channelGrids = onTurn(FormChannel.GLUE_INTENSITY, 0f, 1f))),
			)
		}

	private fun keyCopyOf(vararg keys: Triple<KeyformTrackRef, Parameter, Int>): KeyCopy = assertNotNull(puppet.keyCopyOf(keys.toList(), mapOf(turn.id to 12.3f), setOf(rig.drawable("right"))))

	/** Writes [copied] to the shared clipboard files and reads it back as another editor would. */
	private suspend fun throughTheFiles(copied: ClipboardContent): ClipboardContent {
		val index = assertNotNull(clipboardIndexOf("00112233445566778899aabbccddeeff", copied))
		files.writeIndex(index)
		documentOf(copied)?.let { document -> files.writeDocument(index.id, document) }
		val held = ClipboardContent.InFile(assertIs<FoundCopy.Readable>(files.newest()).index)
		assertEquals(copied.kind, held.kind)

		return contentIn(held) { assertNotNull(files.readDocument(held.index.id)) }.also { read -> assertSame(held.document, read.document) }
	}

	/** Tests every target kind on single and multi-axis grids, individually and together. */
	@Test
	fun copiedKeysComeBackAsTheyWere() =
		runTest {
			val keys =
				listOf(
					Triple(leftShape, swing, 2),
					Triple(leftShape, swing, 0),
					Triple(leftShape, turn, 1),
					Triple(cagedShape, swing, 1),
					Triple(spinShape, swing, 1),
					Triple(leftOpacity, turn, 0),
					Triple(bodyOpacity, turn, 1),
					Triple(glueIntensity, turn, 1),
				)
			val everything =
				keys.mapTo(LinkedHashSet<SelectionTarget>()) { (track, _, _) ->
					if (track == spinShape) {
						rig.deformer(rig.spin)
					} else if (track == bodyOpacity) {
						SelectionTarget.Part(rig.partId)
					} else if (track == cagedShape) {
						rig.drawable("caged")
					} else {
						rig.drawable("left")
					}
				}

			for (chosen in keys.map { key -> listOf(key) } + listOf(keys)) {
				val copy = keyCopyOf(*chosen.toTypedArray())
				val read = assertIs<ClipboardContent.Keys>(throughTheFiles(ClipboardContent.Keys(copy, DocumentKey()))).keys

				assertEquals(copy.keys.map { entry -> listOf(entry.track, entry.parameter, entry.values, entry.fit) }, read.keys.map { entry -> listOf(entry.track, entry.parameter, entry.values, entry.fit) })
				assertEquals(copy.pose, read.pose)
				assertTrue(diffPuppetModels(copy.model, read.model).isEmpty, "$chosen: ${diffPuppetModels(copy.model, read.model)}")
				assertEquals(emptySet(), read.selection, "what was selected there says nothing here")

				/** Result of pasting [held] into [puppet] as a cross-document paste. */
				fun pasted(held: KeyCopy): PuppetModel = puppet.withKeysPasted(held, keyLandingsFor(held, everything, ParameterSelection(), fromAnotherDocument = true), mapOf(turn.id to -4f)).model
				assertTrue(diffPuppetModels(pasted(copy), pasted(read)).isEmpty, "$chosen")
			}
		}

	/** Rejects mismatched index/document pairs and invalid track descriptors. */
	@Test
	fun keysThatAreNotInTheirDocumentAreRefused() =
		runTest {
			val copied = ClipboardContent.Keys(keyCopyOf(Triple(leftShape, swing, 2), Triple(glueIntensity, turn, 0)), DocumentKey())
			val document = assertNotNull(documentOf(copied))
			val whole = copiedTracksOf(copied.keys)
			val (shape, intensity) = whole.tracks
			assertEquals(1, keysIn(document, whole.copy(tracks = listOf(intensity))).count, "probe: the glue is there")
			assertEquals(3, keysIn(document, whole.copy(tracks = listOf(shape.copy(keys = listOf(0, 1, 2))))).count, "probe: these are there")

			val broken =
				listOf(
					shape.copy(owner = listOf("drawable:nobody")),
					shape.copy(owner = listOf("nobody")),
					shape.copy(owner = emptyList()),
					shape.copy(owner = listOf("nobody", "drawable:left")),
					intensity.copy(owner = listOf("drawable:left", "part:body")),
					intensity.copy(owner = intensity.owner + "drawable:left"),
					shape.copy(channel = FormChannel.DRAW_ORDER),
					shape.copy(parameter = "Nobody"),
					shape.copy(keys = listOf(2, 3)),
					shape.copy(keys = listOf(-1)),
					shape.copy(keys = listOf(1, 1)),
					shape.copy(keys = emptyList()),
				)

			for (track in broken) {
				assertFailsWith<UnreadableCopyException>("$track") { keysIn(document, whole.copy(tracks = listOf(track))) }
			}

			assertFailsWith<UnreadableCopyException>("one of two") { keysIn(document, whole.copy(tracks = listOf(shape, shape.copy(parameter = "Nobody")))) }
			assertFailsWith<UnreadableCopyException>("none") { keysIn(document, whole.copy(tracks = emptyList())) }
		}

	/** Verifies bit-exact float round-tripping through text serialization. */
	@Test
	fun copiedVerticesComeBackAsTheyWereWithoutADocument() =
		runTest {
			val world = floatArrayOf(0.1f, -1f / 3f, 1e-7f, 123456.79f, 20f, 20f, -0f, 5e8f)
			val vertices = assertNotNull(vertexCopyFrom(world, intArrayOf(0, 1, 2), intArrayOf(2, 3), worldOriginX = 7.3f, worldOriginZ = -0.7f))
			val copied = ClipboardContent.Vertices(vertices, DocumentKey())

			val read = assertIs<ClipboardContent.Vertices>(throughTheFiles(copied)).vertices

			assertEquals(null, documentOf(copied))
			assertEquals(null, files.readDocument("00112233445566778899aabbccddeeff"))
			assertContentEquals(vertices.world, read.world)
			assertContentEquals(vertices.triangles, read.triangles)
			assertContentEquals(vertices.looseEdges, read.looseEdges)
			assertEquals(vertices.worldOriginX to vertices.worldOriginZ, read.worldOriginX to read.worldOriginZ)
		}

	@Test
	fun verticesWithAFaceOfSomethingElseAreRefused() {
		assertFailsWith<UnreadableCopyException> { verticesIn(CopiedVertices(FloatArray(6), intArrayOf(0, 1, 3), intArrayOf(), 0f, 0f)) }
	}

	/** Rejects an inconsistent index before attempting to read its document file. */
	@Test
	fun aCopyThatDoesNotSayWhatItHoldsIsRefusedBeforeItsDocumentIsRead() =
		runTest {
			val tracks = copiedTracksOf(keyCopyOf(Triple(leftShape, swing, 2)))
			val vertices = CopiedVertices(FloatArray(2), intArrayOf(), intArrayOf(), 0f, 0f)
			val objects = CopiedObjects(emptyList(), emptyList(), "drawable:left")

			for (index in listOf(
				ClipboardIndex("00", CopiedKind.Objects, keys = tracks, vertices = vertices),
				ClipboardIndex("00", CopiedKind.Bones, keys = tracks, vertices = vertices),
				ClipboardIndex("00", CopiedKind.Keys, objects = objects, vertices = vertices),
				ClipboardIndex("00", CopiedKind.Vertices, objects = objects, keys = tracks),
			)) {
				assertFailsWith<UnreadableCopyException>("${index.kind}") { contentIn(ClipboardContent.InFile(index)) { error("read") } }
			}
		}

	/** Verifies modifiers with unknown kinds or unknown setting types survive clipboard file round trips intact. */
	@Test
	fun copiedObjectsKeepTheirModifiers() =
		runTest {
			val settings = mapOf("levels" to ModifierValue.Number(3.0), "color" to ModifierValue.Unknown("[1,0.5,0]"))
			val stack = listOf(ObjectModifier(ModifierId("a"), ModifierKindId("unknown.kind"), "A", isInExport = false, settings = settings), ObjectModifier(ModifierId("b"), ModifierKindId("test.kind"), "B"))
			val modified =
				puppet.copy(
					parts = puppet.parts.map { part -> part.copy(modifiers = stack) },
					deformers = puppet.deformers.map { deformer -> if (deformer is Deformer.Rotation) deformer.copy(modifiers = stack) else deformer },
					drawables = puppet.drawables.map { drawable -> drawable.copy(modifiers = stack) },
				)
			val copied = assertNotNull(modified.objectCopyOf(listOf(SelectionTarget.Part(rig.partId), rig.deformer(rig.spin))))

			val read = assertIs<ClipboardContent.Objects>(throughTheFiles(ClipboardContent.Objects(copied, DocumentKey(), SourceArtRasters { null }))).objects

			assertTrue(copied.model.modifiersByOwner().size > 2, "the copy holds a part, a bone, and drawables with modifiers")
			assertEquals(copied.model.modifiersByOwner(), read.model.modifiersByOwner())
		}
}