package org.umamo.ui.viewport

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.settings.Settings
import org.umamo.storage.AppStorage
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.viewport.viewport2d.gizmoEditSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The brushes' settings: what they start at, what is read from the user's file, and when a change is written. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class BrushSettingsStoreTest {
	private val configDirectory: Path = "/config".toPath()
	private val fileSystem = FakeFileSystem().apply { createDirectories(configDirectory) }

	/** Counts the writes that reach the disk. */
	private val storage =
		object : AppStorage by OkioAppStorage(fileSystem, configDirectory, "/data".toPath(), "/cache".toPath()) {
			private val real = OkioAppStorage(fileSystem, configDirectory, "/data".toPath(), "/cache".toPath())
			var writes = 0

			override fun writeText(path: Path, text: String) {
				writes += 1
				real.writeText(path, text)
			}
		}

	/** The settings as a start of the application reads them, over the bundled defaults and [userJson] when given. */
	private fun loadSettings(userJson: String? = null): Settings {
		if (userJson != null) {
			fileSystem.write(configDirectory / "settings.json") { writeUtf8(userJson) }
		}

		return Settings.load(storage, runBlocking { defaultSettingsJson() })
	}

	/** The store over [settings], its delayed write on this test's virtual clock. */
	private fun TestScope.storeOver(settings: Settings): BrushSettingsStore = BrushSettingsStore(settings, backgroundScope)

	/** Mounts the application's store over [settings] for [session], and takes it away while [mounted] says so. */
	private fun ComposeUiTest.mountStore(settings: Settings, session: () -> EditorSession?, mounted: () -> Boolean): () -> BrushSettingsStore {
		var store: BrushSettingsStore? = null
		mainClock.autoAdvance = false
		setContent {
			CompositionLocalProvider(LocalSettings provides settings) {
				if (mounted()) {
					store = rememberBrushSettingsStore(session())
				}
			}
		}
		mainClock.advanceTimeByFrame()

		return { assertNotNull(store) }
	}

	/** Every brush starts at 40 px and a Smooth falloff with its switches off, Grab and Push at full strength. */
	@Test
	fun theBundledSettingsAreTheStartingValues() =
		runTest {
			val store = storeOver(loadSettings())
			val full = BrushSettings(size = 40f, strength = 1f, falloff = ProportionalFalloff.Smooth)
			val half = full.copy(strength = 0.5f)

			assertEquals(
				mapOf(BrushKind.Grab to full, BrushKind.Push to full, BrushKind.Smooth to half, BrushKind.Pinch to half),
				BrushKind.entries.associateWith { brush -> store[brush] },
			)
		}

	/** A value that cannot be used reads as the bundled one, and leaves its usable neighbors alone. */
	@Test
	fun anUnusableValueReadsAsTheBundledOne() =
		runTest {
			val store =
				storeOver(
					loadSettings(
						"""{"viewport":{"brush":{
							"grab":{"size":9000,"strength":0.25,"falloff":"wobbly","selectedOnly":true,"connectedOnly":"true"},
							"push":{"size":"80","strength":-1,"falloff":"sharp","selectedOnly":7},
							"smooth":{"size":[80],"strength":1.5,"lockBorders":true},
							"pinch":12
						}}}""",
					),
				)

			assertEquals(BrushSettings(40f, 0.25f, ProportionalFalloff.Smooth, selectedOnly = true), store[BrushKind.Grab])
			assertEquals(BrushSettings(40f, 1f, ProportionalFalloff.Sharp), store[BrushKind.Push])
			assertEquals(BrushSettings(40f, 0.5f, ProportionalFalloff.Smooth, lockBorders = true), store[BrushKind.Smooth])
			assertEquals(BrushSettings(40f, 0.5f, ProportionalFalloff.Smooth), store[BrushKind.Pinch])
		}

	/** Turning the wheel changes the size at once and writes the file once, after it stops. */
	@Test
	fun manyChangesInARowAreOneWrite() =
		runTest {
			val settings = loadSettings()
			val store = storeOver(settings)

			repeat(20) {
				store.update(BrushKind.Grab) { brush -> brush.copy(size = brush.size + 8f) }
				advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS - 1)
				runCurrent()
			}

			assertEquals(200f, store[BrushKind.Grab].size)
			assertEquals(0, storage.writes, "nothing is written while it turns")

			advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS)
			runCurrent()
			assertEquals(1, storage.writes)
			assertEquals(200.0, settings.getDouble("viewport.brush.grab.size"))
		}

	/** Only what changed is written, and the user's file keeps no copy of the rest. */
	@Test
	fun onlyChangedValuesAreWritten() =
		runTest {
			val settings = loadSettings()
			val store = storeOver(settings)
			store.update(BrushKind.Smooth) { brush -> brush.copy(strength = 0.75f, lockBorders = true) }
			store.update(BrushKind.Pinch) { brush -> brush.copy(size = 90f) }
			store.update(BrushKind.Pinch) { brush -> brush.copy(size = 40f) }
			store.writeNow()

			assertEquals(2, storage.writes, "a value changed back is not a change")
			assertEquals(BrushSettings(40f, 1f, ProportionalFalloff.Smooth), store[BrushKind.Grab])
			assertEquals(0.75, settings.getDouble("viewport.brush.smooth.strength"))
			val file = fileSystem.read(configDirectory / "settings.json") { readUtf8() }
			val storedNames = Regex("\"(\\w+)\":").findAll(file).map { match -> match.groupValues[1] }.toSet()
			assertEquals(setOf("viewport", "brush", "smooth", "strength", "lockBorders"), storedNames)

			store.writeNow()
			advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS * 2)
			runCurrent()
			assertEquals(2, storage.writes, "and nothing is written twice")

			store.update(BrushKind.Grab) { brush -> brush.copy(lockBorders = true) }
			store.writeNow()
			assertEquals(2, storage.writes, "nor is a setting the brush does not have")
		}

	/** A size or strength past its range stops at the end of it. */
	@Test
	fun aChangeStopsAtTheRange() =
		runTest {
			val store = storeOver(loadSettings())
			store.update(BrushKind.Grab) { brush -> brush.copy(size = 9000f, strength = 3f) }
			assertEquals(500f to 1f, store[BrushKind.Grab].size to store[BrushKind.Grab].strength)

			store.update(BrushKind.Grab) { brush -> brush.copy(size = -1f, strength = -1f) }
			assertEquals(5f to 0f, store[BrushKind.Grab].size to store[BrushKind.Grab].strength)
		}

	/** A brush grows and shrinks 8 px a step within its range, and the other brushes and Circle select keep their size. */
	@Test
	fun aBrushIsResizedByTheStep() =
		runTest {
			val store = storeOver(loadSettings())
			store.stepBrushSize(BrushKind.Grab, 2f)
			assertEquals(56f, store[BrushKind.Grab].size)
			store.stepBrushSize(BrushKind.Grab, -0.5f)
			assertEquals(52f, store[BrushKind.Grab].size)
			assertEquals(40f to 40f, store[BrushKind.Push].size to store.circleSelectSize)

			store.stepBrushSize(BrushKind.Grab, 100f)
			assertEquals(500f, store[BrushKind.Grab].size)
			store.stepBrushSize(BrushKind.Grab, -100f)
			assertEquals(5f, store[BrushKind.Grab].size)
		}

	/** A brush's strength goes 0.05 a step to exactly 0 and 1, small steps add up, and the turning is written once. */
	@Test
	fun aBrushsStrengthIsSteppedExactly() =
		runTest {
			val settings = loadSettings()
			val store = storeOver(settings)
			val atFirst = store[BrushKind.Grab]

			repeat(19) { store.stepBrushStrength(BrushKind.Grab, -1f) }
			assertEquals(0.05f, store[BrushKind.Grab].strength)
			store.stepBrushStrength(BrushKind.Grab, -1f)
			assertEquals(0f, store[BrushKind.Grab].strength)
			store.stepBrushStrength(BrushKind.Grab, -1f)
			assertEquals(atFirst.copy(strength = 0f), store[BrushKind.Grab])

			repeat(100) { store.stepBrushStrength(BrushKind.Grab, 0.1f) }
			assertEquals(0.5f, store[BrushKind.Grab].strength, "a touchpad's tenths of a notch")
			repeat(11) { store.stepBrushStrength(BrushKind.Grab, 1f) }
			assertEquals(atFirst, store[BrushKind.Grab])

			store.stepBrushStrength(BrushKind.Grab, -5f)
			assertEquals(0.5f, store[BrushKind.Smooth].strength, "the other brushes keep theirs")
			assertEquals(0, storage.writes, "nothing is written while it turns")
			advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS + 1)
			runCurrent()
			assertEquals(1, storage.writes)
			assertEquals(0.75, settings.getDouble("viewport.brush.grab.strength"))
		}

	/** Circle select starts at 40 px, a size it cannot have reads as that, and a usable one is kept. */
	@Test
	fun circleSelectReadsItsSize() =
		runTest {
			assertEquals(40f, storeOver(loadSettings()).circleSelectSize)

			for (unusable in listOf("4", "501", "\"80\"", "true", "[80]")) {
				assertEquals(40f, storeOver(loadSettings("""{"viewport":{"circleSelect":{"size":$unusable}}}""")).circleSelectSize, unusable)
			}

			assertEquals(80f, storeOver(loadSettings("""{"viewport":{"circleSelect":{"size":80}}}""")).circleSelectSize)
		}

	/** Circle select grows and shrinks 8 px a step, from 5 to 500, in one write, and starts again at the size it had. */
	@Test
	fun circleSelectKeepsItsSize() =
		runTest {
			val store = storeOver(loadSettings())
			store.stepCircleSelectSize(100f)
			assertEquals(500f, store.circleSelectSize)
			store.stepCircleSelectSize(-100f)
			assertEquals(5f, store.circleSelectSize)

			repeat(20) {
				store.stepCircleSelectSize(1f)
				advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS - 1)
				runCurrent()
			}

			store.stepCircleSelectSize(-0.5f)
			assertEquals(161f, store.circleSelectSize)
			assertEquals(0, storage.writes, "nothing is written while it turns")

			advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS)
			runCurrent()
			assertEquals(1, storage.writes)
			store.writeNow()
			assertEquals(1, storage.writes, "and nothing is written twice")

			val restarted = storeOver(loadSettings())
			assertEquals(161f, restarted.circleSelectSize)
			assertEquals(BrushKind.entries.associateWith { brush -> store[brush] }, BrushKind.entries.associateWith { brush -> restarted[brush] }, "the brushes keep theirs")
		}

	/** A size entered for Circle select is held to its range and written once, and one it has already is not a change. */
	@Test
	fun aSizeEnteredForCircleSelectIsHeldToItsRange() =
		runTest {
			val settings = loadSettings()
			val store = storeOver(settings)
			store.updateCircleSelectSize(9000f)
			assertEquals(500f, store.circleSelectSize)
			store.updateCircleSelectSize(-1f)
			assertEquals(5f, store.circleSelectSize)
			store.updateCircleSelectSize(64.5f)
			advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS + 1)
			runCurrent()
			assertEquals(1, storage.writes)
			assertEquals(64.5, settings.getDouble("viewport.circleSelect.size"))

			store.updateCircleSelectSize(64.5f)
			advanceTimeBy(BRUSH_SETTINGS_WRITE_DELAY_MS + 1)
			runCurrent()
			assertEquals(1, storage.writes)
		}

	/** Every value of every brush is the same after a restart. */
	@Test
	fun everyValueSurvivesARestart() =
		runTest {
			val store = storeOver(loadSettings())
			val changed =
				BrushKind.entries.associateWith { brush ->
					BrushSettings(
						size = 61.7f + brush.ordinal,
						strength = 0.1f + brush.ordinal * 0.2f,
						falloff = ProportionalFalloff.entries[3 + brush.ordinal],
						selectedOnly = true,
						connectedOnly = true,
						lockBorders = brush == BrushKind.Smooth,
					)
				}

			for ((brush, values) in changed) {
				store.update(brush) { values }
			}

			store.writeNow()
			val restarted = storeOver(loadSettings())
			assertEquals(changed, BrushKind.entries.associateWith { brush -> restarted[brush] })
		}

	/** Putting a brush down or taking up another writes at once, without the delay. */
	@Test
	fun puttingABrushDownWritesAtOnce() {
		val changes =
			listOf<Pair<String, (EditorSession) -> Unit>>(
				"put down" to { session -> session.clearBrush() },
				"changed for another" to { session -> session.beginBrush(BrushKind.Push, AREA_ID) },
				"put down by the mode" to { session -> session.setMode(EditorMode.Object) },
			)

		for ((name, change) in changes) {
			runComposeUiTest {
				val settings = loadSettings()
				val session = gizmoEditSession()
				session.beginBrush(BrushKind.Grab, AREA_ID)
				val store = mountStore(settings, session = { session }, mounted = { true })
				val before = storage.writes
				store().update(BrushKind.Grab) { brush -> brush.copy(size = brush.size + 8f) }
				mainClock.advanceTimeByFrame()
				assertEquals(before, storage.writes, "$name: fixture: the write must still wait")

				change(session)
				mainClock.advanceTimeByFrame()
				assertEquals(before + 1, storage.writes, name)
			}
		}
	}

	/** The brush used last is the one armed last, kept when it is put down and when another document opens. */
	@Test
	fun theLastBrushIsTheOneArmedLast() =
		runComposeUiTest {
			var session by mutableStateOf(gizmoEditSession())
			val store = mountStore(loadSettings(), session = { session }, mounted = { true })
			mainClock.advanceTimeByFrame()
			assertEquals(BrushKind.Grab, store().lastBrush)

			session.beginBrush(BrushKind.Smooth, AREA_ID)
			mainClock.advanceTimeByFrame()
			assertEquals(BrushKind.Smooth, store().lastBrush)

			session.clearBrush()
			mainClock.advanceTimeByFrame()
			assertEquals(BrushKind.Smooth, store().lastBrush)

			session = gizmoEditSession()
			mainClock.advanceTimeByFrame()
			assertEquals(BrushKind.Smooth, store().lastBrush)
		}

	/** Putting Circle select down or taking up Box select writes its size at once. */
	@Test
	fun puttingCircleSelectDownWritesAtOnce() {
		val changes =
			listOf<Pair<String, (EditorSession) -> Unit>>(
				"put down" to { session -> session.clearSelectTool() },
				"changed for another" to { session -> session.beginBoxSelect(AREA_ID) },
			)

		for ((name, change) in changes) {
			runComposeUiTest {
				val settings = loadSettings()
				val session = gizmoEditSession()
				session.beginCircleSelect(AREA_ID)
				val store = mountStore(settings, session = { session }, mounted = { true })
				val before = storage.writes
				store().stepCircleSelectSize(1f)
				mainClock.advanceTimeByFrame()
				assertEquals(before, storage.writes, "$name: fixture: the write must still wait")

				change(session)
				mainClock.advanceTimeByFrame()
				assertEquals(before + 1, storage.writes, name)
			}
		}
	}

	/** Opening another document right after a change loses nothing, since the store is not the document's. */
	@Test
	fun aChangeOutlivesItsDocument() =
		runComposeUiTest {
			val settings = loadSettings()
			var session: EditorSession? by mutableStateOf(gizmoEditSession())
			val store = mountStore(settings, session = { session }, mounted = { true })
			val before = store()
			before.update(BrushKind.Grab) { brush -> brush.copy(size = 88f) }

			session = gizmoEditSession()
			mainClock.advanceTimeByFrame()

			assertSame(before, store())
			assertEquals(88f, store()[BrushKind.Grab].size)
			assertEquals(88.0, settings.getDouble("viewport.brush.grab.size"))
		}

	/** Closing the application writes a change that was still waiting. */
	@Test
	fun leavingTheCompositionWritesAtOnce() =
		runComposeUiTest {
			val settings = loadSettings()
			var mounted by mutableStateOf(true)
			val store = mountStore(settings, session = { null }, mounted = { mounted })
			store().update(BrushKind.Pinch) { brush -> brush.copy(falloff = ProportionalFalloff.Root) }
			mainClock.advanceTimeByFrame()
			assertNull(fileSystem.metadataOrNull(configDirectory / "settings.json"), "fixture: the write must still wait")

			mounted = false
			mainClock.advanceTimeByFrame()
			assertEquals("root", settings.getString("viewport.brush.pinch.falloff"))
		}

	private companion object {
		/** The viewport the brushes are armed in. */
		const val AREA_ID = "viewport"
	}
}