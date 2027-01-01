package org.umamo.ui.document

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.format.art.LayerRaster
import org.umamo.interop.art.ArtSourceDescriptor
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.documentSourceArtOf
import org.umamo.reimport.LayerMatch
import org.umamo.reimport.MatchSignals
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.artwork.MatchArtworkRequest
import org.umamo.ui.model.artwork.MatchParameterKeys
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.ReplaceArtworkRequest
import org.umamo.ui.model.artwork.SourceSuggestions
import org.umamo.ui.model.artwork.adjustMatchArtwork
import org.umamo.ui.model.artwork.reboundOf
import org.umamo.ui.model.artwork.runMatchArtwork
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.artwork.runReplaceArtwork
import org.umamo.ui.model.artwork.scoreSourceSuggestions
import org.umamo.ui.model.repack.AtlasRepackHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * End-to-end tests for Match Automatically and Replace Artwork over in-memory source art:
 * threshold adjustment, undo/redo, same- and cross-format replacement, and merging a freshly
 * minted drawable after a reload.
 */
class MatchArtworkFlowTest {
	/**
	 * The label key of the history step the session stands on.
	 *
	 * @param EditorSession session The session.
	 * @return String? The current step's label key, or null on the seed.
	 */
	private fun currentStepLabel(session: EditorSession): String? = session.historyView.value.let { view -> view.steps[view.cursor].labelKey }

	private val options = SourceArtImportOptions(alphaThreshold = 1, birthMeshMargin = 2)
	private val sourceId = ArtSourceId("art-0")

	private val hair = InMemoryLayer("lyid:1", "Hair Front", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 1))
	private val eye = InMemoryLayer("lyid:2", "Eye L", 1, LayerBounds(40, 40, 8, 8), solidRaster(8, 8, 2))

	/** Hair under a new key with the same pixels; the eye under a new key, renamed, moved, and repainted. */
	private val hairRenamed = InMemoryLayer("lyid:5", "Hair Front 2", 0, LayerBounds(10, 10, 8, 8), hair.raster)
	private val eyeMoved = InMemoryLayer("lyid:6", "Eye", 1, LayerBounds(100, 100, 8, 8), solidRaster(8, 8, 0xF0.toByte()))

	@Test
	fun matchAppliesTheConfidentRenameAndTheThresholdRowTakesTheRest() =
		runBlocking {
			val load = buildArtDocument(InMemoryArt(listOf(hair, eye)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> error("the match must not refuse: ${report.refusals.joinToString { "${it.tileName}: ${it.reason}" }}") },
					rememberOptions = { _, _ -> },
				)
			val before = session.model.value
			val tileHair = AtlasTileId("art-0/lyid:1")
			val tileEye = AtlasTileId("art-0/lyid:2")
			var published: SourceSuggestions = emptyMap()

			val renamedArt = InMemoryArt(listOf(hairRenamed, eyeMoved))
			val request = MatchArtworkRequest(listOf(ReloadEntry(sourceId, renamedArt, contentHash = "hash-v2")), threshold = 0.7f, options)
			assertTrue(runMatchArtwork(host, request, areaId = null) { suggestions -> published = suggestions }, "the confident rename lands")
			val matched = session.model.value
			val hairTile = matched.atlas.tiles.first { tile -> tile.replaces == tileHair }
			assertEquals("lyid:5", hairTile.source?.layerKey, "the hair tile moved to the layer with its pixels")
			assertEquals("lyid:2", matched.atlas.tileById.getValue(tileEye).source?.layerKey, "the eye binding is left for a person")
			assertEquals(listOf("lyid:5", "lyid:6", "lyid:2"), matched.sources.single().layers.map { layer -> layer.key })
			assertEquals(listOf(true, true, false), matched.sources.single().layers.map { layer -> layer.present })
			val eyeSuggestion = assertNotNull(published[sourceId to "lyid:2"], "the weak match is published as a suggestion")
			assertEquals("lyid:6", eyeSuggestion.key)
			assertTrue(eyeSuggestion.score < 0.7f, "below the bar: ${eyeSuggestion.score}")
			assertTrue(eyeSuggestion.score >= 0.5f, "but not hopeless: ${eyeSuggestion.score}")
			assertNotNull(eyeSuggestion.signals.pixels, "the pixels were compared")
			assertEquals("change.document.matchArtwork", currentStepLabel(session), "one step, labeled as a match")

			// Lowering the strip's threshold row re-lands the same step with both.
			val record = assertNotNull(session.adjustableOperation.value, "the match registered on the strip")
			val lowered = record.parameters.map { parameter -> if (parameter.key == MatchParameterKeys.THRESHOLD && parameter is OperatorParameter.FloatParameter) parameter.copy(value = 50f) else parameter }
			session.adjustLastOperation(lowered)
			withTimeout(120_000) {
				while (session.model.value.atlas.tiles.any { tile -> tile.source?.layerKey == "lyid:2" }) {
					yield()
				}
			}
			val both = session.model.value
			assertEquals(setOf("lyid:5", "lyid:6"), both.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey }.toSet(), "both bindings moved")
			assertEquals(listOf("lyid:5", "lyid:6"), both.sources.single().layers.map { layer -> layer.key }, "no lost row remains")
			assertTrue(published.isEmpty(), "nothing is left to suggest")
			assertEquals(2, both.drawables.size, "no drawable was added or lost")

			// One step: undo restores the document as imported.
			session.undo()
			assertSame(before, session.model.value)
			session.redo()
			assertEquals(setOf("lyid:5", "lyid:6"), session.model.value.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey }.toSet())
			follower.cancel()
		}

	/**
	 * A confident match whose layer has no pixels to pull (such as an unbound row read from document
	 * tiles) applies nothing and remains a suggestion on the lost binding's row.
	 */
	@Test
	fun aConfidentMatchWithNoArtToPullStaysASuggestion() =
		runBlocking {
			val load = buildArtDocument(InMemoryArt(listOf(hair, eye)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			// The file lost the hair's key and lists a layer of the same name, folder, and bounds under a new one.
			val imported = document.puppet
			val rows = imported.sources.single().layers
			val hairRow = rows.first { row -> row.key == "lyid:1" }
			val renamedRow = hairRow.copy(key = "lyid:5")
			val model = imported.copy(sources = listOf(imported.sources.single().copy(layers = rows.map { row -> if (row.key == "lyid:1") row.copy(present = false) else row } + renamedRow)))
			val session = EditorSession(model, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, model.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> error("the match must not refuse: ${report.refusals.joinToString { "${it.tileName}: ${it.reason}" }}") },
					rememberOptions = { _, _ -> },
				)
			var published: SourceSuggestions = emptyMap()
			val held = assertNotNull(documentSourceArtOf(model, sourceId) { tileId -> document.artRasters.decodeRaster(tileId)?.let { decoded -> LayerRaster(decoded.width, decoded.height, decoded.rgba) } })
			val entry = ReloadEntry(sourceId, held, inventoryOverride = model.sources.single().layers.filter { row -> row.present })
			val request = MatchArtworkRequest(listOf(entry), threshold = 0.7f, options)

			assertFalse(runMatchArtwork(host, request, areaId = null) { suggestions -> published = suggestions }, "nothing is pulled")
			assertSame(model, session.model.value, "and nothing is applied")
			val suggestion = assertNotNull(published[sourceId to "lyid:1"], "the confident match is kept as the row's suggestion")
			assertEquals("lyid:5", suggestion.key)
			assertTrue(suggestion.score >= 0.7f, "it was confident: ${suggestion.score}")
			assertNull(suggestion.signals.pixels, "on everything but pixels")
			follower.cancel()
		}

	/**
	 * The log names only the tiles the plan replaced: an accepted match the plan could not pull stayed a
	 * suggestion for its row, and is not reported as rebound beside the one that did.
	 */
	@Test
	fun theReboundLogNamesOnlyTheTilesThePlanReplaced() {
		val load = buildArtDocument(InMemoryArt(listOf(hair, eye)), FileKind.Psd, "a.psd", "/art/a.psd", options)
		val model = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document).puppet
		val hairTile = model.atlas.tiles.first { tile -> tile.source?.layerKey == "lyid:1" }
		val eyeTile = model.atlas.tiles.first { tile -> tile.source?.layerKey == "lyid:2" }
		val signals = MatchSignals(name = 1f, path = 1f, bounds = null, size = null, pixels = null, hashEqual = false)
		val suggestions = mapOf("lyid:1" to LayerMatch("lyid:5", 0.8f, signals), "lyid:2" to LayerMatch("lyid:6", 0.75f, signals))
		val accepted = listOf(hairTile.id to "lyid:5", eyeTile.id to "lyid:6")

		val rebound = reboundOf(accepted, setOf(hairTile.id), model, suggestions, InMemoryArt(listOf(hairRenamed, eyeMoved)))
		assertEquals(listOf(hairTile.name to "Hair Front 2"), rebound.map { entry -> entry.tileName to entry.layerName }, "the eye's match stayed a suggestion, so it is not logged as rebound")
		assertEquals(0.8f, rebound.single().score)
	}

	@Test
	fun raisingTheThresholdPastTheMatchAmendsTheStepBackToTheBase() =
		runBlocking {
			// A rename at the same bounds with repainted pixels scores just under 1.0, so raising the
			// threshold to 100% reverts the rebinding and publishes the proposal.  Hash-equal matches score 1.0.
			val repainted = InMemoryLayer("lyid:5", "Hair Front", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 3))
			val load = buildArtDocument(InMemoryArt(listOf(hair)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> error("the match must not refuse: ${report.refusals.joinToString { "${it.tileName}: ${it.reason}" }}") },
					rememberOptions = { _, _ -> },
				)
			val before = session.model.value
			var published: SourceSuggestions = emptyMap()

			val request = MatchArtworkRequest(listOf(ReloadEntry(sourceId, InMemoryArt(listOf(repainted)), contentHash = "hash-v2")), threshold = 0.7f, options)
			assertTrue(runMatchArtwork(host, request, areaId = null) { suggestions -> published = suggestions })
			assertEquals(listOf("lyid:5"), session.model.value.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey })
			assertTrue(published.isEmpty())
			val record = assertNotNull(session.adjustableOperation.value)

			val raised = record.parameters.map { parameter -> if (parameter.key == MatchParameterKeys.THRESHOLD && parameter is OperatorParameter.FloatParameter) parameter.copy(value = 100f) else parameter }
			session.adjustLastOperation(raised)
			withTimeout(120_000) {
				while (session.model.value !== before) {
					yield()
				}
			}
			assertEquals(listOf("lyid:1"), session.model.value.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey }, "the rebinding went with the bar")
			val proposal = assertNotNull(published[sourceId to "lyid:1"], "the proposal is published for the review row")
			assertEquals("lyid:5", proposal.key)
			assertTrue(proposal.score < 1f && proposal.score >= 0.7f, "near certain, not certain: ${proposal.score}")
			assertTrue(session.canUndo.value, "the step still stands, holding the base")
			assertEquals("change.document.matchArtwork", currentStepLabel(session))

			// And back down: the same record re-lands the rebinding.
			val lowered = record.parameters.map { parameter -> if (parameter.key == MatchParameterKeys.THRESHOLD && parameter is OperatorParameter.FloatParameter) parameter.copy(value = 70f) else parameter }
			session.adjustLastOperation(lowered)
			withTimeout(120_000) {
				while (session.model.value.atlas.tiles.any { tile -> tile.source?.layerKey == "lyid:1" }) {
					yield()
				}
			}
			assertTrue(published.isEmpty())
			session.undo()
			assertSame(before, session.model.value)
			follower.cancel()
		}

	/**
	 * Whichever way the threshold moved, a run for the value it had before must not land over the newer one: one
	 * direction rebinds through the shared landing, the other amends the step back to the base.
	 */
	@Test
	fun anOlderThresholdThatFinishesLastIsDropped() =
		runBlocking {
			val repainted = InMemoryLayer("lyid:5", "Hair Front", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 3))
			val load = buildArtDocument(InMemoryArt(listOf(hair)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			// On a cancelled scope the strip launches nothing, so the runs below finish in the order they are called.
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = null,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = CoroutineScope(Job()).also { scope -> scope.cancel() },
					report = { report -> error("the match must not refuse: ${report.refusals}") },
					rememberOptions = { _, _ -> },
				)
			val request = MatchArtworkRequest(listOf(ReloadEntry(sourceId, InMemoryArt(listOf(repainted)), contentHash = "hash-v2")), threshold = 0.7f, options)
			var published: SourceSuggestions = emptyMap()
			val publish = { suggestions: SourceSuggestions -> published = suggestions }
			assertTrue(runMatchArtwork(host, request, areaId = null, publish))

			fun adjustedTo(percent: Float): AdjustableOperation {
				val parameters = assertNotNull(session.adjustableOperation.value).parameters
				session.adjustLastOperation(parameters.map { parameter -> if (parameter.key == MatchParameterKeys.THRESHOLD && parameter is OperatorParameter.FloatParameter) parameter.copy(value = percent) else parameter })

				return assertNotNull(session.adjustableOperation.value)
			}

			fun boundKeys(): List<String> = session.model.value.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey }

			val olderPastTheMatch = adjustedTo(100f)
			val newerThatMatches = adjustedTo(70f)
			adjustMatchArtwork(host, newerThatMatches, request, publish)
			adjustMatchArtwork(host, olderPastTheMatch, request, publish)
			assertEquals(listOf("lyid:5"), boundKeys(), "the strip shows 70%, so the match stands")
			assertTrue(published.isEmpty(), "and so do its suggestions")

			val newerPastTheMatch = adjustedTo(100f)
			adjustMatchArtwork(host, newerPastTheMatch, request, publish)
			adjustMatchArtwork(host, newerThatMatches, request, publish)
			assertEquals(listOf("lyid:1"), boundKeys(), "the strip shows 100%, so nothing is rebound")
			assertEquals(1, published.size)
		}

	@Test
	fun twoLostLayersPreferringOneCandidateSettleOnTheMoreConfidentAndKeepTheOther() =
		runBlocking {
			// Two layers with identical pixels collapse to one layer under a new key; one claims it, and
			// the other stays as a suggestion counted as remaining.
			val front = InMemoryLayer("lyid:1", "Hair Front", 0, LayerBounds(10, 10, 8, 8), solidRaster(8, 8, 1))
			val back = InMemoryLayer("lyid:2", "Hair Back", 1, LayerBounds(10, 30, 8, 8), front.raster)
			val merged = InMemoryLayer("lyid:5", "Hair", 0, LayerBounds(10, 10, 8, 8), front.raster)
			val load = buildArtDocument(InMemoryArt(listOf(front, back)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> error("the match must not refuse: ${report.refusals.joinToString { "${it.tileName}: ${it.reason}" }}") },
					rememberOptions = { _, _ -> },
				)
			var published: SourceSuggestions = emptyMap()

			val request = MatchArtworkRequest(listOf(ReloadEntry(sourceId, InMemoryArt(listOf(merged)), contentHash = "hash-v2")), threshold = 0.7f, options)
			assertTrue(runMatchArtwork(host, request, areaId = null) { suggestions -> published = suggestions })
			val matched = session.model.value
			assertEquals(setOf("lyid:5", "lyid:2"), matched.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey }.toSet(), "one moved, one stayed")
			val notice = assertNotNull(session.notice.value)
			assertEquals("notice.match.done", notice.messageKey)
			assertEquals(listOf("1", "1"), notice.arguments, "one matched, one remaining")
			val leftover = assertNotNull(published[sourceId to "lyid:2"], "the loser keeps its proposal")
			assertEquals("lyid:5", leftover.key)
			assertTrue(leftover.signals.hashEqual)
			follower.cancel()
		}

	@Test
	fun replaceReloadsByKeyForATwinAndReboundsEverythingForACrossFormatOne() =
		runBlocking {
			val load = buildArtDocument(InMemoryArt(listOf(hair, eye)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> error("the replace must not refuse: ${report.refusals.joinToString { "${it.tileName}: ${it.reason}" }}") },
					rememberOptions = { _, _ -> },
				)
			var published: SourceSuggestions = emptyMap()

			// A same-format twin: the keys resolve, the record is repointed, no tile changes.
			val twin = ArtSourceDescriptor("b.psd", "/art/b.psd", "psd", "hash-b")
			val twinRequest = ReplaceArtworkRequest(sourceId, InMemoryArt(listOf(hair, eye)), twin, contentHash = "hash-b", options)
			assertTrue(runReplaceArtwork(host, twinRequest, areaId = null) { suggestions -> published = suggestions })
			val repointed = session.model.value
			assertEquals("b.psd", repointed.sources.single().name)
			assertEquals("/art/b.psd", repointed.sources.single().path)
			assertEquals("hash-b", repointed.sources.single().contentHash)
			assertEquals(listOf(AtlasTileId("art-0/lyid:1"), AtlasTileId("art-0/lyid:2")), repointed.atlas.tiles.map { tile -> tile.id }, "nothing replaced")
			assertEquals("change.document.replaceArtwork", currentStepLabel(session))
			assertTrue(published.isEmpty())

			// Cross-format twin: same art under different keys.  Every binding rebinds by pixels inside
			// the replace step with no new tiles minted or lost rows left behind.
			val clipHair = InMemoryLayer("clip:a", "Hair Front", 0, LayerBounds(10, 10, 8, 8), hair.raster)
			val clipEye = InMemoryLayer("clip:b", "Eye L", 1, LayerBounds(40, 40, 8, 8), eye.raster)
			val clip = ArtSourceDescriptor("a.clip", "/art/a.clip", "clip", "hash-c")
			val clipArt = InMemoryArt(listOf(clipHair, clipEye))
			assertTrue(runReplaceArtwork(host, ReplaceArtworkRequest(sourceId, clipArt, clip, contentHash = "hash-c", options), areaId = null) { suggestions -> published = suggestions })
			val replaced = session.model.value
			assertEquals("clip", replaced.sources.single().format)
			assertEquals(listOf("clip:a", "clip:b"), replaced.sources.single().layers.map { layer -> layer.key }, "no lost row remains")
			assertEquals(setOf("clip:a", "clip:b"), replaced.atlas.tiles.mapNotNull { tile -> tile.source?.layerKey }.toSet(), "both bindings moved")
			assertEquals(setOf(AtlasTileId("art-0/lyid:1"), AtlasTileId("art-0/lyid:2")), replaced.atlas.tiles.mapNotNull { tile -> tile.replaces }.toSet(), "the two tiles were replaced")
			assertEquals(2, replaced.atlas.tiles.size, "and none minted")
			assertEquals(2, replaced.drawables.size)
			assertEquals("change.document.replaceArtwork", currentStepLabel(session))
			val notice = assertNotNull(session.notice.value)
			assertEquals("notice.replace.done", notice.messageKey)
			assertEquals(listOf("0", "2", "0"), notice.arguments, "none by key, two matched, none for review")
			assertTrue(published.isEmpty(), "nothing is left to suggest")
			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(MatchParameterKeys.THRESHOLD, record.parameters.first().key, "the replace strip leads with the bar")

			// Nothing left to match: no step, the model untouched, and the notice says why.
			val matchRequest = MatchArtworkRequest(listOf(ReloadEntry(sourceId, clipArt, contentHash = "hash-c")), threshold = 0.7f, options)
			assertFalse(runMatchArtwork(host, matchRequest, areaId = null) { suggestions -> published = suggestions })
			assertSame(replaced, session.model.value)
			assertEquals("notice.match.noCandidates", assertNotNull(session.notice.value).messageKey)
			follower.cancel()
		}

	/**
	 * When a reload mints a candidate below the bar as a fresh drawable, a subsequent Match at a lower
	 * threshold moves the rigged tile onto that layer and retires the fresh drawable in one step.
	 */
	@Test
	fun aMatchAfterAReloadMergesTheFreshDrawableIntoTheRiggedTile() =
		runBlocking {
			val load = buildArtDocument(InMemoryArt(listOf(hair, eye)), FileKind.Psd, "a.psd", "/art/a.psd", options)
			val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(load).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val sessionAtlasPages = SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			val follower = launch { sessionAtlasPages.follow() }
			val host =
				AtlasRepackHost(
					session = session,
					artRasters = document.artRasters,
					sessionAtlasPages = sessionAtlasPages,
					premultipliedAlpha = document.textures.premultipliedAlpha,
					scope = this,
					report = { report -> error("the pass must not refuse: ${report.refusals.joinToString { "${it.tileName}: ${it.reason}" }}") },
					rememberOptions = { _, _ -> },
				)
			val tileHair = AtlasTileId("art-0/lyid:1")
			val fringe = InMemoryLayer("lyid:5", "Fringe", 0, LayerBounds(100, 100, 8, 8), solidRaster(8, 8, 0xF0.toByte()))
			val reloadEntry = ReloadEntry(sourceId, InMemoryArt(listOf(fringe, eye)), contentHash = "hash-v2")
			var published: SourceSuggestions = emptyMap()
			assertEquals(ReloadArtworkResult.Applied, runReloadArtwork(host, ReloadArtworkRequest(listOf(reloadEntry), options), areaId = null) { suggestions -> published = suggestions })
			val minted = session.model.value
			assertEquals(3, minted.drawables.size, "under the bar, the stranger is minted")
			val freshTile = AtlasTileId("art-0/lyid:5")
			assertNotNull(minted.atlas.tileById[freshTile])
			assertNotNull(minted.atlas.tileById[tileHair], "the lost binding's tile stands")
			val proposal = assertNotNull(published[sourceId to "lyid:1"], "the reload publishes the proposal it scored before minting")
			assertEquals("lyid:5", proposal.key)
			assertTrue(proposal.score < 0.7f, "under the bar: ${proposal.score}")
			assertTrue(scoreSourceSuggestions(host, listOf(reloadEntry)).isEmpty(), "re-scored on the model alone, the bound layer is no candidate")

			var afterMatch: SourceSuggestions = emptyMap()
			assertTrue(runMatchArtwork(host, MatchArtworkRequest(listOf(reloadEntry), threshold = 0.1f, options, standing = published), areaId = null) { suggestions -> afterMatch = suggestions })
			val merged = session.model.value
			assertEquals(2, merged.drawables.size, "the fresh drawable is gone")
			assertNull(merged.atlas.tileById[freshTile], "with its tile")
			val rebound = merged.atlas.tiles.first { tile -> tile.replaces == tileHair }
			assertEquals("lyid:5", rebound.source?.layerKey, "the rigged tile took the layer")
			assertNotNull(rebound.placement)
			assertEquals(listOf("lyid:5", "lyid:2"), merged.sources.single().layers.map { layer -> layer.key })
			assertTrue(afterMatch.isEmpty())
			assertEquals("change.document.matchArtwork", currentStepLabel(session))
			session.undo()
			assertSame(minted, session.model.value, "one step")
			follower.cancel()
		}
}