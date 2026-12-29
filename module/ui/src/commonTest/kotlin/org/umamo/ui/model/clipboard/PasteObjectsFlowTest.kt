package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.deleteTile
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.structure.withDrawablesDeleted
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.transform.deleteSelectionKeepingRest
import org.umamo.ui.transform.preparedPaste
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins a paste whose art has left the atlas since the copy: when it is packed, and when nothing is pasted instead. */
class PasteObjectsFlowTest {
	private val stayingTile = AtlasTileId("staying")
	private val goneTile = AtlasTileId("gone")
	private val staying = DrawableId("staying")
	private val gone = DrawableId("gone")
	private val art = SourceArtRasters { DecodedImage(ByteArray(16 * 16 * 4) { 0xFF.toByte() }, 16, 16) }

	private fun quadOver(id: DrawableId, tileId: AtlasTileId?): Drawable =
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

	/** A page with two drawables on it, each over a tile of its own. */
	private fun model(): PuppetModel {
		val drawables = listOf(quadOver(staying, stayingTile), quadOver(gone, goneTile))

		return PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			atlas =
				PuppetAtlas(
					pages = listOf(AtlasPage(64, 64)),
					tiles = listOf(AtlasTile(stayingTile, "Staying", 16, 16, AtlasPlacement(0, 0f, 0f, 1f, 1f, 0f)), AtlasTile(goneTile, "Gone", 16, 16, AtlasPlacement(0, 32f, 0f, 1f, 1f, 0f))),
				),
		)
	}

	/** A session that had both drawables, one of them copied and then deleted with its tile. */
	private class Deleted(val session: EditorSession, val objects: ObjectCopy) {
		val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(objects, session.documentKey, SourceArtRasters { null }) }
		val held get() = assertIs<ClipboardContent.Objects>(clipboard.content)
	}

	private fun deleted(): Deleted {
		val target = SelectionTarget.Drawable(gone)
		val session = EditorSession(model())
		val objects = assertNotNull(session.model.value.objectCopyOf(listOf(target)))
		session.setSelection(Selection(setOf(target), target))
		session.deleteSelectionKeepingRest()
		session.deleteTile(goneTile)
		assertNull(session.model.value.atlas.tileById[goneTile], "probe: the tile is gone")

		return Deleted(session, objects)
	}

	/** Waits for what a paste launched, whose pack runs on another thread. */
	private suspend fun TestScope.joinLaunched() {
		testScheduler.advanceUntilIdle()
		coroutineContext.job.children.forEach { child -> child.join() }
	}

	@Test
	fun artThatLeftTheAtlasIsPackedBackWithThePaste() =
		runTest {
			val rig = deleted()
			val before = rig.session.model.value
			val stepsBefore = rig.session.historyView.value.steps.size

			pasteObjectsLauncher(pasteHost(rig.session, this, art), rig.clipboard)(rig.held, null, null) { true }
			joinLaunched()

			val after = rig.session.model.value
			assertNotNull(after.atlas.tileById.getValue(goneTile).placement, "the art is on a page again")
			assertEquals(before.atlas.tileById.getValue(stayingTile), after.atlas.tileById.getValue(stayingTile), "the art that stayed did not move")
			assertEquals(goneTile, after.drawables.single { drawable -> drawable.id == gone }.atlasTileId)
			assertEquals(stepsBefore + 1, rig.session.historyView.value.steps.size, "the paste and its pack are one step")
			assertEquals(setOf<SelectionTarget>(SelectionTarget.Drawable(gone)), rig.session.selection.value.targets)
			assertEquals("notice.clipboard.pasted", rig.session.notice.value?.messageKey)
			assertEquals(mapOf<SelectionTarget, SelectionTarget>(SelectionTarget.Drawable(gone) to SelectionTarget.Drawable(gone)), rig.held.lastPastedIn(rig.session.documentKey), "the next paste goes after this one")

			rig.session.undo()
			assertSame(before, rig.session.model.value)
		}

	@Test
	fun aPasteThatNeedsNoPackLandsBeforeTheCommandReturns() {
		val session = EditorSession(model())
		val objects = assertNotNull(session.model.value.objectCopyOf(listOf(SelectionTarget.Drawable(gone))))
		val clipboard = EditorClipboard()
		val held = ClipboardContent.Objects(objects, session.documentKey, art)
		clipboard.content = held

		pasteObjectsLauncher(pasteHost(session), clipboard)(held, null, null) { true }

		assertEquals(3, session.model.value.drawables.size)
		assertEquals(model().atlas, session.model.value.atlas)
	}

	/** The paste is worked out over one model, so an edit made at any time before it lands ends it. */
	@Test
	fun anEditMadeBeforeThePackIsDoneEndsThePaste() =
		runTest {
			val rig = deleted()
			val held = rig.held
			val packing = CompletableDeferred<Unit>()
			val proceed = CompletableDeferred<Unit>()
			val slow =
				SourceArtRasters { tileId ->
					packing.complete(Unit)
					runBlocking { proceed.await() }
					art.decodeRaster(tileId)
				}
			pasteObjectsLauncher(pasteHost(rig.session, this, slow), rig.clipboard)(held, null, null) { true }
			packing.await()
			rig.session.setSelection(Selection(setOf(SelectionTarget.Drawable(staying)), SelectionTarget.Drawable(staying)))
			rig.session.deleteSelectionKeepingRest()
			val edited = rig.session.model.value
			proceed.complete(Unit)
			joinLaunched()

			assertSame(edited, rig.session.model.value, "the edit stands")
			assertTrue(edited.drawables.isEmpty(), "probe: the edit was made")
			assertEquals("notice.clipboard.superseded", rig.session.notice.value?.messageKey)
			assertSame(held, rig.clipboard.content)
		}

	@Test
	fun aGestureOrModeBegunDuringThePackEndsThePaste() =
		runTest {
			val rig = deleted()
			val before = rig.session.model.value

			assertNull(runPackedPaste(pasteHost(rig.session, this, art), rig.session.preparedPaste(rig.objects, emptyMap())) { false })
			assertSame(before, rig.session.model.value)
			assertEquals("notice.clipboard.superseded", rig.session.notice.value?.messageKey)
		}

	@Test
	fun aCopyMadeDuringThePackStays() =
		runTest {
			val rig = deleted()
			pasteObjectsLauncher(pasteHost(rig.session, this, art), rig.clipboard)(rig.held, null, null) { true }
			val newer = ClipboardContent.Objects(assertNotNull(rig.session.model.value.objectCopyOf(listOf(SelectionTarget.Drawable(staying)))), rig.session.documentKey, art)
			rig.clipboard.content = newer
			joinLaunched()

			assertTrue(rig.session.model.value.drawables.any { drawable -> drawable.id == gone }, "probe: the paste landed")
			assertSame(newer, rig.clipboard.content)
		}

	/** Packing composes the pages from the tiles, so a drawable drawn from a page alone would lose its art. */
	@Test
	fun aDocumentWithArtOnItsPagesAloneRefusesThePack() =
		runTest {
			val baked = quadOver(DrawableId("baked"), tileId = null)
			val whole = model().let { model -> model.copy(drawables = model.drawables + baked, rootChildren = model.rootChildren + OrgChild.Drawable(baked.id)) }
			val objects = assertNotNull(whole.objectCopyOf(listOf(SelectionTarget.Drawable(gone))))
			val session = EditorSession(whole.withDrawableDeleted(gone))
			session.deleteTile(goneTile)
			val before = session.model.value

			assertNull(runPackedPaste(pasteHost(session, this, art), session.preparedPaste(objects, emptyMap())) { true })
			assertSame(before, session.model.value)
			assertEquals("notice.clipboard.bakedAtlas", session.notice.value?.messageKey)
		}

	@Test
	fun artThatCannotStayWhereItIsRefusesThePackByName() =
		runTest {
			val rig = deleted()
			val before = rig.session.model.value
			val unreadable = SourceArtRasters { tileId -> if (tileId == stayingTile) null else art.decodeRaster(tileId) }
			val reports = ArrayList<AtlasRepackReport>()

			assertNull(runPackedPaste(pasteHost(rig.session, this, unreadable, reports::add), rig.session.preparedPaste(rig.objects, emptyMap())) { true })
			assertSame(before, rig.session.model.value)
			assertEquals(listOf("Staying"), reports.single().refusals.map { refusal -> refusal.tileName })
		}

	/** A document with nothing left in it still has a page to come back to. */
	@Test
	fun artComesBackIntoADocumentThatHasNoneLeft() =
		runTest {
			val whole = model()
			val objects = assertNotNull(whole.objectCopyOf(listOf(SelectionTarget.Drawable(staying), SelectionTarget.Drawable(gone))))
			val session = EditorSession(whole.withDrawablesDeleted(setOf(staying, gone)))
			session.deleteTile(stayingTile)
			session.deleteTile(goneTile)

			assertNotNull(runPackedPaste(pasteHost(session, this, art), session.preparedPaste(objects, emptyMap())) { true })
			assertTrue(session.model.value.atlas.tiles.size == 2 && session.model.value.atlas.tiles.all { tile -> tile.placement != null })
		}
}