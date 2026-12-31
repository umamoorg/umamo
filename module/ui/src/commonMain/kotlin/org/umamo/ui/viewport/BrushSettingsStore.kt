package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.settings.Settings
import org.umamo.ui.LocalSettings
import kotlin.time.Duration.Companion.milliseconds

/** How long after the last change the settings are written, so that turning the wheel writes the file once. */
internal const val BRUSH_SETTINGS_WRITE_DELAY_MS = 400L

/** The application's [BrushSettingsStore]. */
internal val LocalBrushSettings = staticCompositionLocalOf<BrushSettingsStore> { error("LocalBrushSettings not provided") }

/**
 * The settings of every brush, changed in memory at once and written to the application settings a moment later.  Held
 * at application scope, since the shell is rebuilt for every document that opens.
 *
 * @param Settings       settings The application settings.
 * @param CoroutineScope scope    The scope the delayed write runs in.
 */
@Stable
internal class BrushSettingsStore(private val settings: Settings, private val scope: CoroutineScope) {
	private var current: Map<BrushKind, BrushSettings> by mutableStateOf(BrushKind.entries.associateWith { brush -> brushSettingsOf(settings, brush) })
	private var written: Map<BrushKind, BrushSettings> = current
	private var delayedWrite: Job? = null

	/**
	 * The settings [brush] paints with now.
	 *
	 * @param BrushKind brush The brush.
	 * @return BrushSettings Its settings.
	 */
	operator fun get(brush: BrushKind): BrushSettings = current.getValue(brush)

	/**
	 * Changes [brush]'s settings, held to their ranges.
	 *
	 * @param BrushKind brush  The brush.
	 * @param Function  change Makes the new settings from the present ones.
	 */
	fun update(brush: BrushKind, change: (BrushSettings) -> BrushSettings) {
		val before = get(brush)
		val after = change(before).inRange()

		if (after == before) {
			return
		}

		current = current + (brush to after)
		delayedWrite?.cancel()
		delayedWrite =
			scope.launch {
				delay(BRUSH_SETTINGS_WRITE_DELAY_MS.milliseconds)
				writeChanges()
			}
	}

	/** Writes what has changed since the last write now, in place of the delayed write. */
	fun writeNow() {
		delayedWrite?.cancel()
		writeChanges()
	}

	/** Writes every value that differs from the one last read or written. */
	private fun writeChanges() {
		for ((brush, settingsNow) in current) {
			writeBrushSettings(settings, brush, before = written.getValue(brush), after = settingsNow)
		}

		written = current
	}
}

/**
 * The application's brush settings, written at once when [session]'s armed brush is put down or changed for another,
 * and when this leaves the composition.
 *
 * @param EditorSession? session The open document's session, or null with no document.
 * @return BrushSettingsStore The store, the same one for every document.
 */
@Composable
internal fun rememberBrushSettingsStore(session: EditorSession?): BrushSettingsStore {
	val settings = LocalSettings.current
	val scope = rememberCoroutineScope()
	val store = remember(settings) { BrushSettingsStore(settings, scope) }
	LaunchedEffect(store, session) {
		session?.armedBrush?.collect { store.writeNow() }
	}
	DisposableEffect(store) {
		onDispose { store.writeNow() }
	}

	return store
}