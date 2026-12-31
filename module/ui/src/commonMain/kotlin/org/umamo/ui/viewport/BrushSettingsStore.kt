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
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.settings.Settings
import org.umamo.ui.LocalSettings
import org.umamo.ui.kit.field.roundToDecimals
import kotlin.time.Duration.Companion.milliseconds

/** Debounce delay before persisting brush setting changes, avoiding repeated writes during wheel scrolling. */
internal const val BRUSH_SETTINGS_WRITE_DELAY_MS = 400L

/** Decimal places retained when stepping strength so small increments stay exact. */
private const val STEPPED_STRENGTH_DECIMALS = 4

/** The application's [BrushSettingsStore]. */
internal val LocalBrushSettings = staticCompositionLocalOf<BrushSettingsStore> { error("LocalBrushSettings not provided") }

/**
 * In-memory store for per-brush settings and Circle select radius with debounced persistence to
 * application settings.  Scoped to the application because the editor shell is recreated per document.
 *
 * @param Settings       settings The application settings.
 * @param CoroutineScope scope    Coroutine scope used for debounced writes.
 */
@Stable
internal class BrushSettingsStore(private val settings: Settings, private val scope: CoroutineScope) {
	private var current: Map<BrushKind, BrushSettings> by mutableStateOf(BrushKind.entries.associateWith { brush -> brushSettingsOf(settings, brush) })
	private var written: Map<BrushKind, BrushSettings> = current
	private var delayedWrite: Job? = null

	/** Circle select ring radius in screen pixels. */
	var circleSelectSize: Float by mutableStateOf(circleSelectSizeOf(settings))
		private set
	private var writtenCircleSelectSize: Float = circleSelectSize

	/** Most recently armed brush across documents.  Not persisted; startup defaults to Grab. */
	var lastBrush: BrushKind = BrushKind.Grab
		private set

	/**
	 * Returns the current settings for [brush].
	 *
	 * @param BrushKind brush The brush.
	 * @return BrushSettings Its current settings.
	 */
	operator fun get(brush: BrushKind): BrushSettings = current.getValue(brush)

	/**
	 * Records [brush] as the most recently armed brush.
	 *
	 * @param BrushKind brush The newly armed brush.
	 */
	fun noteArmed(brush: BrushKind) {
		lastBrush = brush
	}

	/**
	 * Updates [brush]'s settings using [change], clamping the result to valid ranges.
	 *
	 * @param BrushKind brush  The brush to update.
	 * @param Function  change Transforms the current settings into the new settings.
	 */
	fun update(brush: BrushKind, change: (BrushSettings) -> BrushSettings) {
		val before = get(brush)
		val after = change(before).inRange()

		if (after == before) {
			return
		}

		current = current + (brush to after)
		writeSoon()
	}

	/**
	 * Steps [brush]'s ring radius by [steps] increments, clamped to the valid size range.
	 *
	 * @param BrushKind brush The brush to update.
	 * @param Float     steps Number of wheel notches or key presses (negative to shrink).
	 */
	fun stepBrushSize(brush: BrushKind, steps: Float) {
		update(brush) { settings -> settings.copy(size = settings.size + steps * ViewportSettings.BRUSH_SIZE_STEP) }
	}

	/**
	 * Steps [brush]'s strength by [steps] increments, clamped to the valid strength range.
	 *
	 * @param BrushKind brush The brush to update.
	 * @param Float     steps Number of wheel notches (negative to decrease).
	 */
	fun stepBrushStrength(brush: BrushKind, steps: Float) {
		update(brush) { settings ->
			val stepped = (settings.strength + steps * ViewportSettings.BRUSH_STRENGTH_STEP).coerceIn(ViewportSettings.BRUSH_STRENGTH_RANGE)

			settings.copy(strength = roundToDecimals(stepped, STEPPED_STRENGTH_DECIMALS))
		}
	}

	/**
	 * Sets the Circle select ring radius, clamped to the valid size range.
	 *
	 * @param Float size The new radius in screen pixels.
	 */
	fun updateCircleSelectSize(size: Float) {
		val after = size.coerceIn(ViewportSettings.BRUSH_SIZE_RANGE)

		if (after != circleSelectSize) {
			circleSelectSize = after
			writeSoon()
		}
	}

	/**
	 * Steps the Circle select ring radius by [steps] increments, clamped to the valid size range.
	 *
	 * @param Float steps Number of wheel notches or key presses (negative to shrink).
	 */
	fun stepCircleSelectSize(steps: Float) {
		updateCircleSelectSize(circleSelectSize + steps * ViewportSettings.BRUSH_SIZE_STEP)
	}

	/** Schedules a debounced flush, resetting the timer on each call. */
	private fun writeSoon() {
		delayedWrite?.cancel()
		delayedWrite =
			scope.launch {
				delay(BRUSH_SETTINGS_WRITE_DELAY_MS.milliseconds)
				writeChanges()
			}
	}

	/** Cancels any pending debounced write and flushes changes immediately. */
	fun writeNow() {
		delayedWrite?.cancel()
		writeChanges()
	}

	/** Persists all values that differ from the last read or written snapshot. */
	private fun writeChanges() {
		for ((brush, settingsNow) in current) {
			writeBrushSettings(settings, brush, before = written.getValue(brush), after = settingsNow)
		}

		written = current

		if (circleSelectSize != writtenCircleSelectSize) {
			settings.set(ViewportSettings.CIRCLE_SELECT_SIZE_KEY, JsonPrimitive(circleSelectSize))
			writtenCircleSelectSize = circleSelectSize
		}
	}
}

/**
 * Remembers the application-scoped [BrushSettingsStore], flushing pending writes when the armed brush
 * or select tool changes in [session] or when leaving composition.  Also tracks the last armed brush.
 *
 * @param EditorSession? session The open document's session, or null when no document is open.
 * @return BrushSettingsStore The shared store instance.
 */
@Composable
internal fun rememberBrushSettingsStore(session: EditorSession?): BrushSettingsStore {
	val settings = LocalSettings.current
	val scope = rememberCoroutineScope()
	val store = remember(settings) { BrushSettingsStore(settings, scope) }
	LaunchedEffect(store, session) {
		session?.let { open ->
			val armings = open.armedBrush.onEach { armed -> armed?.let { store.noteArmed(armed.brush) } }
			merge(armings, open.activeSelectTool).collect { store.writeNow() }
		}
	}
	DisposableEffect(store) {
		onDispose { store.writeNow() }
	}

	return store
}