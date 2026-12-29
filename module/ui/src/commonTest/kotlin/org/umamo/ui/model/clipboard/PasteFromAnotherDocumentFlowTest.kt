package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.DocumentKey
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.matchingParameters
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.objectPasteParameters
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.transform.deleteSelectionKeepingRest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins how the art of objects copied in another document lands with them, and what keeps anything from landing. */
class PasteFromAnotherDocumentFlowTest {
	private val arm = DrawableId("arm")
	private val leg = DrawableId("leg")
	private val hat = DrawableId("hat")
	private val bone = DeformerId("bone")
	private val firstTile = AtlasTileId("art-0/lyid:1")
	private val artThere = SourceArtRasters { tileId -> solid(if (tileId == firstTile) 1 else 2) }
	private val artHere = SourceArtRasters { tileId -> if (tileId == firstTile) solid(7) else null }

	private fun solid(value: Byte) = DecodedImage(ByteArray(16 * 16 * 4) { component -> if (component % 4 == 3) 0xFF.toByte() else value }, 16, 16)

	private fun quadOver(id: DrawableId, tileId: AtlasTileId?) =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 16f, 0f, 16f, 16f, 0f, 16f), floatArrayOf(0f, 0f, 0.25f, 0f, 0.25f, 0.25f, 0f, 0.25f), intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
			atlasTileId = tileId,
		)

	/** A document of one artwork file at [path], whose layers are drawn by [drawableIds] in turn. */
	private fun documentOf(path: String, vararg drawableIds: String): PuppetModel {
		val drawables = drawableIds.mapIndexed { index, raw -> quadOver(DrawableId(raw), AtlasTileId("art-0/lyid:${index + 1}")) }
		val file = ArtSourceId("art-0")
		val tiles =
			drawables.mapIndexed { index, drawable ->
				AtlasTile(assertNotNull(drawable.atlasTileId), drawable.name, 16, 16, AtlasPlacement(0, index * 32f, 0f, 1f, 1f, 0f), source = SourceLayerRef(file, "lyid:${index + 1}", true))
			}
		val layers = tiles.map { tile -> ArtSourceLayer(assertNotNull(tile.source).layerKey, tile.name, "", 0, 0, 16, 16, visible = true) }

		return PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			atlas = PuppetAtlas(pages = listOf(AtlasPage(64, 64)), tiles = tiles),
			sources = listOf(ArtSource(file, path.substringAfterLast('/'), path, "psd", layers)),
		)
	}

	private val there = documentOf("/there.psd", "arm", "leg")
	private val thereWithBone = there.copy(deformers = listOf(Deformer.Rotation(bone, "Bone", parent = null, partId = null, baseAngle = 0f, geometryGrid = null)))
	private val here = documentOf("/here.psd", "hat")

	private fun target(id: DrawableId) = SelectionTarget.Drawable(id)

	/** A document, and a clipboard holding [copied] of another one. */
	private inner class Rig(model: PuppetModel = here, from: PuppetModel = there, copied: List<SelectionTarget> = listOf(target(arm)), art: SourceArtRasters = artThere) {
		val session = EditorSession(model)
		val before = session.model.value
		val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(assertNotNull(from.objectCopyOf(copied)), DocumentKey(), art) }
		val held get() = assertIs<ClipboardContent.Objects>(clipboard.content)

		suspend fun paste(scope: TestScope, editsObjects: () -> Boolean = { true }) = runPasteFromAnotherDocument(pasteHost(session, scope, artHere), held, null, areaId = "area", editsObjects)

		fun assertNothingPasted(messageKey: String) {
			assertSame(before, session.model.value)
			assertEquals(messageKey, session.notice.value?.messageKey)
		}
	}

	@Test
	fun theArtLandsWithTheObjectsAsOneStep() =
		runTest {
			val rig = Rig(copied = listOf(target(arm), target(leg)))
			val stepsBefore = rig.session.historyView.value.steps.size

			pasteObjectsLauncher(pasteHost(rig.session, this, artHere), rig.clipboard)(rig.held, null, null) { true }
			testScheduler.advanceUntilIdle()
			coroutineContext.job.children.forEach { child -> child.join() }

			val after = rig.session.model.value
			assertEquals(stepsBefore + 1, rig.session.historyView.value.steps.size)
			assertEquals("notice.clipboard.pasted", rig.session.notice.value?.messageKey)
			assertEquals(listOf(hat, arm, leg), after.drawables.map { drawable -> drawable.id })
			val values = after.drawables.map { drawable -> artHere.decodeRaster(assertNotNull(drawable.atlasTileId))?.rgba?.first()?.toInt() }
			assertEquals(listOf<Int?>(7, 1, 2), values, "each drawable has its own art, though two tiles were art-0/lyid:1")
			assertTrue(after.atlas.tiles.all { tile -> tile.placement != null })
			assertEquals(rig.before.atlas.tileById.getValue(firstTile), after.atlas.tileById.getValue(firstTile), "the document's art did not move")
			assertEquals(mapOf<SelectionTarget, SelectionTarget>(target(arm) to target(arm), target(leg) to target(leg)), rig.held.lastPastedIn(rig.session.documentKey))

			rig.session.undo()
			assertSame(rig.before, rig.session.model.value)
		}

	@Test
	fun aSecondPasteUsesTheArtOfTheFirst() =
		runTest {
			val rig = Rig()
			assertNotNull(rig.paste(this))
			val atlas = rig.session.model.value.atlas
			val raster = artHere.decodeRaster(atlas.tiles.last().id)

			assertNotNull(rig.paste(this))

			assertEquals(3, rig.session.model.value.drawables.size)
			assertSame(atlas, rig.session.model.value.atlas)
			assertSame(raster, artHere.decodeRaster(atlas.tiles.last().id), "the renderer knows the art by its instance")
		}

	/** The second piece needs a pack, which must not hand over the first one's art again. */
	@Test
	fun onlyTheArtTheDocumentLackedIsHandedOver() =
		runTest {
			val first = Rig()
			assertNotNull(first.paste(this))
			val armTile = first.session.model.value.atlas.tiles.last().id
			val raster = artHere.decodeRaster(armTile)
			first.clipboard.content = Rig(copied = listOf(target(arm), target(leg))).held

			assertNotNull(first.paste(this))

			assertEquals(3, first.session.model.value.atlas.tiles.size)
			assertSame(raster, artHere.decodeRaster(armTile))
		}

	/** The two documents share a file, so nothing is read into this one and nothing is packed. */
	@Test
	fun artOfTheSameFileIsNotAdded() =
		runTest {
			val rig = Rig(model = documentOf("/there.psd", "hat"))

			assertNotNull(rig.paste(this))

			assertSame(rig.before.atlas, rig.session.model.value.atlas)
			assertEquals(listOf<AtlasTileId?>(firstTile, firstTile), rig.session.model.value.drawables.map { drawable -> drawable.atlasTileId })
		}

	@Test
	fun artOnThePagesOfTheOtherDocumentIsRefused() =
		runTest {
			val baked = there.copy(drawables = there.drawables.map { drawable -> if (drawable.id == leg) drawable.copy(atlasTileId = null, texturePage = 0) else drawable })
			val rig = Rig(from = baked, copied = listOf(target(arm), target(leg)))

			assertNull(rig.paste(this))
			rig.assertNothingPasted("notice.clipboard.pageArt")
		}

	@Test
	fun artThatCannotBeReadIsRefusedWithACount() =
		runTest {
			val broken = SourceArtRasters { tileId -> if (tileId == firstTile) null else error("the file is damaged") }
			val rig = Rig(copied = listOf(target(arm), target(leg)), art = broken)

			assertNull(rig.paste(this))
			rig.assertNothingPasted("notice.clipboard.unreadableArt")
			assertEquals(listOf("2"), rig.session.notice.value?.arguments)
		}

	/** A pack composes the pages from the tiles, so a drawable drawn from a page alone would lose its art. */
	@Test
	fun aDocumentWithArtOnItsPagesAloneTakesNone() =
		runTest {
			val rig = Rig(model = here.copy(drawables = here.drawables.map { drawable -> drawable.copy(atlasTileId = null, texturePage = 0) }))

			assertNull(rig.paste(this))
			rig.assertNothingPasted("notice.import.bakedAtlas")
		}

	@Test
	fun objectsWithoutArtArePastedIntoAnyDocument() =
		runTest {
			val rig = Rig(model = here.copy(drawables = here.drawables.map { drawable -> drawable.copy(atlasTileId = null, texturePage = 0) }), from = thereWithBone, copied = listOf(SelectionTarget.Deformer(bone)))

			assertNotNull(rig.paste(this))
			assertEquals(listOf(bone), rig.session.model.value.deformers.map { deformer -> deformer.id })
			assertSame(rig.before.atlas, rig.session.model.value.atlas)
		}

	/** The paste is worked out over one model, and reading the art takes a while. */
	@Test
	fun anEditMadeWhileTheArtIsReadEndsThePaste() =
		runTest {
			val reading = CompletableDeferred<Unit>()
			val proceed = CompletableDeferred<Unit>()
			val slow =
				SourceArtRasters { tileId ->
					reading.complete(Unit)
					runBlocking { proceed.await() }
					artThere.decodeRaster(tileId)
				}
			val rig = Rig(model = documentOf("/there.psd", "hat"), art = slow)
			val paste = async { rig.paste(this@runTest) }
			reading.await()
			rig.session.setSelection(Selection(setOf(target(hat)), target(hat)))
			rig.session.deleteSelectionKeepingRest()
			val edited = rig.session.model.value
			proceed.complete(Unit)

			assertNull(paste.await())
			assertNotEquals(rig.before.drawables.size, edited.drawables.size, "probe: the edit was made")
			assertSame(edited, rig.session.model.value)
			assertEquals("notice.clipboard.superseded", rig.session.notice.value?.messageKey)
		}

	@Test
	fun aGestureOrModeBegunMeanwhileEndsThePaste() =
		runTest {
			val duringTheRead = Rig(model = documentOf("/there.psd", "hat"))
			assertNull(duringTheRead.paste(this) { false })
			duringTheRead.assertNothingPasted("notice.clipboard.superseded")

			val duringThePack = Rig()
			var asked = 0
			assertNull(duringThePack.paste(this) { asked++ == 0 })
			duringThePack.assertNothingPasted("notice.clipboard.superseded")
			assertEquals(2, asked, "probe: once after the read and once after the pack")
		}

	/** The one that lands changes the document, which would end the other with a notice that nothing was pasted. */
	@Test
	fun aPasteMadeWhileOneIsStillPackingIsIgnored() =
		runTest {
			val reading = CompletableDeferred<Unit>()
			val proceed = CompletableDeferred<Unit>()
			val slow =
				SourceArtRasters { tileId ->
					reading.complete(Unit)
					runBlocking { proceed.await() }
					artThere.decodeRaster(tileId)
				}
			val rig = Rig(art = slow)
			val runState = PasteRunState()

			/** Pastes as the command does, which gets a new launcher whenever its table is made anew. */
			fun paste() = pasteObjectsLauncher(pasteHost(rig.session, this, artHere), rig.clipboard, runState)(rig.held, null, null) { true }

			suspend fun join() {
				testScheduler.advanceUntilIdle()
				coroutineContext.job.children.forEach { child -> child.join() }
			}

			paste()
			reading.await()
			paste()
			proceed.complete(Unit)
			join()
			assertEquals(2, rig.session.model.value.drawables.size)
			assertEquals("notice.clipboard.pasted", rig.session.notice.value?.messageKey)

			paste()
			join()
			assertEquals(3, rig.session.model.value.drawables.size, "the next one is not")
		}

	/** A paste in its own document that packs nothing is done when the command returns, and so is this one. */
	@Test
	fun aPasteWithNoArtLandsAtOnce() =
		runTest {
			val rig = Rig(from = thereWithBone, copied = listOf(SelectionTarget.Deformer(bone)))

			pasteObjectsLauncher(pasteHost(rig.session, this, artHere), rig.clipboard)(rig.held, null, null) { true }

			assertEquals(listOf(bone), rig.session.model.value.deformers.map { deformer -> deformer.id })
		}

	/** What the art was dropped for may come back, so its pixels are held only for a paste that landed. */
	@Test
	fun aPasteThatEndsHandsOverNoPixels() =
		runTest {
			val landed = Rig()
			var asked = 0
			assertNull(landed.paste(this) { asked++ == 0 })
			val probe = EditorSession(here)
			val held = landed.held
			val tileId = copiedArtOf(held.objects.model, held.art).rasters.keys.single()

			assertNull(artHere.decodeRaster(tileId))
			assertNotNull(runPasteFromAnotherDocument(pasteHost(probe, this, artHere), held, null, areaId = null) { true })
			assertNotNull(artHere.decodeRaster(tileId), "probe: a paste that lands does")
		}

	private val smile = Parameter(ParameterId("Smile"), "Smile", 0f, 1f, 0f)
	private val smileAsNew = ParameterId("Smile_001")

	/** This document with every drawable keyed on Smile, which it lists. */
	private fun PuppetModel.keyedOnSmile(): PuppetModel {
		val cells = listOf(0, 1).map { key -> KeyformCell(intArrayOf(key), MeshDeltaForm(FloatArray(8) { key * 3f })) }

		return copy(parameters = listOf(smile), drawables = drawables.map { drawable -> drawable.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(smile.id, floatArrayOf(0f, 1f))), cells)) })
	}

	private fun EditorSession.chooseMatching(matching: MatchingParameters) = adjustLastOperation(objectPasteParameters(matching))

	/** The parameters each drawable is keyed on, by its id. */
	private fun keysIn(model: PuppetModel): Map<String, List<ParameterId>> = model.drawables.associate { drawable -> drawable.id.raw to drawable.geometryGrid?.axes.orEmpty().map { axis -> axis.parameterId } }

	@Test
	fun theStripOffersWhichParameterIsUsedWhenBothHaveIt() =
		runTest {
			val both = Rig(model = here.keyedOnSmile(), from = there.keyedOnSmile())
			assertNotNull(both.paste(this))
			val record = assertNotNull(both.session.adjustableOperation.value)
			assertEquals(AdjustableOperationKind.PasteObjects to "area", record.kind to record.areaId)
			assertEquals(MatchingParameters.UseDocuments, record.parameters.matchingParameters())
			assertEquals(mapOf("hat" to listOf(smile.id), "arm" to listOf(smile.id)), keysIn(both.session.model.value))

			val onlyTheCopy = Rig(from = there.keyedOnSmile())
			assertNotNull(onlyTheCopy.paste(this))
			assertNull(onlyTheCopy.session.adjustableOperation.value, "there is nothing to choose between")
		}

	/** The art is where the first run packed it, so the pages on screen stay the ones they are. */
	@Test
	fun aChangedRowKeysThePasteAnewInTheSameStep() =
		runTest {
			val rig = Rig(model = here.keyedOnSmile(), from = there.keyedOnSmile())
			assertNotNull(rig.paste(this))
			val first = rig.session.model.value
			val steps = rig.session.historyView.value.steps.size
			val pasted = rig.session.selection.value

			rig.session.chooseMatching(MatchingParameters.AddAsNew)

			val asNew = rig.session.model.value
			assertEquals(mapOf("hat" to listOf(smile.id), "arm" to listOf(smileAsNew)), keysIn(asNew))
			assertEquals(listOf(smile.id, smileAsNew), asNew.parameters.map { parameter -> parameter.id })
			assertSame(first.atlas, asNew.atlas)
			assertContentEquals(uvsOf(first), uvsOf(asNew))
			assertEquals(pasted, rig.session.selection.value)

			rig.session.chooseMatching(MatchingParameters.UseDocuments)

			val back = rig.session.model.value
			assertEquals(keysIn(first), keysIn(back))
			assertEquals(first.parameters, back.parameters)
			assertSame(first.atlas, back.atlas)
			assertContentEquals(uvsOf(first), uvsOf(back))
			assertEquals(steps, rig.session.historyView.value.steps.size)

			rig.session.undo()
			assertSame(rig.before, rig.session.model.value)
		}

	private fun uvsOf(model: PuppetModel): FloatArray = assertNotNull(model.drawables.single { drawable -> drawable.id == arm }.mesh).uvs

	/** Under Add as New no parameter is shared any more, and the row is still what takes that back. */
	@Test
	fun theNextPasteStartsFromTheRowAndStillShowsIt() =
		runTest {
			val rig = Rig(model = here.keyedOnSmile(), from = there.keyedOnSmile())
			val launcher = pasteObjectsLauncher(pasteHost(rig.session, this, artHere), rig.clipboard)

			suspend fun paste() {
				launcher(rig.held, null, "area") { true }
				testScheduler.advanceUntilIdle()
				coroutineContext.job.children.forEach { child -> child.join() }
			}

			paste()
			rig.session.chooseMatching(MatchingParameters.AddAsNew)
			val pastedArm = SelectionTarget.Drawable(rig.session.model.value.drawables.last().id)
			assertEquals(mapOf<SelectionTarget, SelectionTarget>(target(arm) to pastedArm), rig.held.lastPastedIn(rig.session.documentKey), "what the next paste goes beside is still there")

			paste()

			assertEquals(MatchingParameters.AddAsNew, assertNotNull(rig.session.adjustableOperation.value).parameters.matchingParameters())
			assertEquals(mapOf("hat" to listOf(smile.id), "arm" to listOf(smileAsNew), "arm_001" to listOf(ParameterId("Smile_002"))), keysIn(rig.session.model.value))
		}

	/** The log and the notice are about what the document has now. */
	@Test
	fun aChangedRowSaysWhatThePasteDidThisTime() =
		runTest {
			val narrow = here.keyedOnSmile().copy(parameters = listOf(smile.copy(max = 0.5f)))
			val rig = Rig(model = narrow, from = there.keyedOnSmile())
			assertNotNull(rig.paste(this))
			assertEquals("notice.clipboard.pastedNotes", rig.session.notice.value?.messageKey, "a key is outside the range")

			rig.session.chooseMatching(MatchingParameters.AddAsNew)

			assertEquals("notice.clipboard.pasted", rig.session.notice.value?.messageKey)
		}
}