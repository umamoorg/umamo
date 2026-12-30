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
 * Remembers the editor's MIDI input over [accessFactory], syncing preferences until disposed and closing all ports
 * on leave.  Only the first factory instance is used.
 *
 * @param Function? accessFactory Creates the host's platform MIDI access, or null if unsupported.
 * @return MidiInputService? The input service, or null if unsupported.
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