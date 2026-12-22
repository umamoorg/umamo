package org.umamo.ui.input.midi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import dev.atsushieno.ktmidi.MidiAccess
import org.umamo.settings.Settings
import org.umamo.ui.LocalSettings

/** The editor's MIDI input, or null on a host that has none. */
internal val LocalMidiInput: ProvidableCompositionLocal<MidiInputService?> = staticCompositionLocalOf { null }

/**
 * The editor's MIDI input over the host's platform access, following the MIDI preferences for as long as it is
 * composed and closing every port when it leaves.
 *
 * The first factory is the one used: a host hands over one platform for the application's life.
 *
 * @param Function? accessFactory Makes the host's platform MIDI access, or null for a host with none.
 * @return MidiInputService? The input, or null for a host with none.
 */
@Composable
internal fun rememberMidiInput(accessFactory: (() -> MidiAccess)?): MidiInputService? {
	val settings = LocalSettings.current
	val scope = rememberCoroutineScope()
	val midiInput = remember { accessFactory?.let { factory -> MidiInputService(factory, scope) } } ?: return null

	DisposableEffect(midiInput) {
		onDispose { midiInput.close() }
	}
	LaunchedEffect(midiInput, settings) {
		configureFromSettings(midiInput, settings)
		settings.changes.collect { changedKey ->
			if (changedKey.startsWith(MidiSettings.NAMESPACE)) {
				configureFromSettings(midiInput, settings)
			}
		}
	}

	return midiInput
}

/**
 * Hands the stored MIDI preferences to the input.
 *
 * @param MidiInputService midiInput The input.
 * @param Settings         settings  The settings to read.
 */
private fun configureFromSettings(midiInput: MidiInputService, settings: Settings) {
	midiInput.configure(midiInputEnabledOf(settings), disabledMidiPortsOf(settings))
}

/**
 * The MIDI control settings (each knob's encoding, the encoder step) as live state, read again whenever a MIDI input
 * key changes.
 *
 * @return State<MidiControlSettings> The settings.
 */
@Composable
internal fun rememberMidiControlSettings(): State<MidiControlSettings> {
	val settings = LocalSettings.current

	return produceState(initialValue = midiControlSettingsOf(settings), settings) {
		settings.changes.collect { changedKey ->
			if (changedKey.startsWith(MidiSettings.NAMESPACE)) {
				value = midiControlSettingsOf(settings)
			}
		}
	}
}