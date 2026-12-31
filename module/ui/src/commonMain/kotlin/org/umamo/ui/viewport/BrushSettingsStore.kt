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

/** How long after the last change the settings are written, so that turning the wheel writes the file once. */
internal const val BRUSH_SETTINGS_WRITE_DELAY_MS = 400L

/** The decimals a stepped strength keeps: enough for a touchpad's small steps, and few enough that the steps add up exactly. */
private const val STEPPED_STRENGTH_DECIMALS = 4

/** The application's [BrushSettingsStore]. */
internal val LocalBrushSettings = staticCompositionLocalOf<BrushSettingsStore> { error("LocalBrushSettings not provided") }

/**
 * The settings of every brush and the size of Circle select, changed in memory at once and written to the application
 * settings a moment later.  Held at application scope, since the shell is rebuilt for every document that opens.
 *
 * @param Settings       settings The application settings.
 * @param CoroutineScope scope    The scope the delayed write runs in.
 */
@Stable
internal class BrushSettingsStore(private val settings: Settings, private val scope: CoroutineScope) {
	private var current: Map<BrushKind, BrushSettings> by mutableStateOf(BrushKind.entries.associateWith { brush -> brushSettingsOf(settings, brush) })
	private var written: Map<BrushKind, BrushSettings> = current
	private var delayedWrite: Job? = null

	/** The radius of Circle select's ring in screen pixels. */
	var circleSelectSize: Float by mutableStateOf(circleSelectSizeOf(settings))
		private set
	private var writtenCircleSelectSize: Float = circleSelectSize

	/** The brush armed last, in any document.  Not written to the settings, so the application starts at Grab. */
	var lastBrush: BrushKind = BrushKind.Grab
		private set

	/**
	 * The settings [brush] paints with now.
	 *
	 * @param BrushKind brush The brush.
	 * @return BrushSettings Its settings.
	 */
	operator fun get(brush: BrushKind): BrushSettings = current.getValue(brush)

	/**
	 * Keeps the brush that is armed as the one used last.
	 *
	 * @param BrushKind brush The brush.
	 */
	fun noteArmed(brush: BrushKind) {
		lastBrush = brush
	}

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
		writeSoon()
	}

	/**
	 * Makes [brush]'s ring larger or smaller, within the range of a brush's size.
	 *
	 * @param BrushKind brush The brush.
	 * @param Float     steps How many wheel notches or key presses, below zero for smaller.
	 */
	fun stepBrushSize(brush: BrushKind, steps: Float) {
		update(brush) { settings -> settings.copy(size = settings.size + steps * ViewportSettings.BRUSH_SIZE_STEP) }
	}

	/**
	 * Makes [brush] stronger or weaker, within the range of a brush's strength.
	 *
	 * @param BrushKind brush The brush.
	 * @param Float     steps How many wheel notches, below zero for weaker.
	 */
	fun stepBrushStrength(brush: BrushKind, steps: Float) {
		update(brush) { settings ->
			val stepped = (settings.strength + steps * ViewportSettings.BRUSH_STRENGTH_STEP).coerceIn(ViewportSettings.BRUSH_STRENGTH_RANGE)

			settings.copy(strength = roundToDecimals(stepped, STEPPED_STRENGTH_DECIMALS))
		}
	}

	/**
	 * Changes the size of Circle select's ring, held to the range of a brush's size.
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
	 * Makes Circle select's ring larger or smaller, within the range of a brush's size.
	 *
	 * @param Float steps How many wheel notches or key presses, below zero for smaller.
	 */
	fun stepCircleSelectSize(steps: Float) {
		updateCircleSelectSize(circleSelectSize + steps * ViewportSettings.BRUSH_SIZE_STEP)
	}

	/** Writes what has changed a moment from now, and not before if more changes until then. */
	private fun writeSoon() {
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

		if (circleSelectSize != writtenCircleSelectSize) {
			settings.set(ViewportSettings.CIRCLE_SELECT_SIZE_KEY, JsonPrimitive(circleSelectSize))
			writtenCircleSelectSize = circleSelectSize
		}
	}
}

/**
 * The application's brush settings, written at once when [session]'s armed brush or select tool is put down or changed
 * for another, and when this leaves the composition.  It also follows which brush was armed last.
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