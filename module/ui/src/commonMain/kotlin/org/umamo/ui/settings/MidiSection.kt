package org.umamo.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.clearMidiBinds
import org.umamo.ui.input.midi.LocalMidiInput
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.MidiInputService
import org.umamo.ui.input.midi.MidiPortState
import org.umamo.ui.input.midi.MidiPortStatus
import org.umamo.ui.input.midi.MidiSettings
import org.umamo.ui.input.midi.clicksOf
import org.umamo.ui.input.midi.disabledMidiPortsOf
import org.umamo.ui.input.midi.midiControlText
import org.umamo.ui.input.midi.rememberMidiControlSettings
import org.umamo.ui.input.midi.writeDisabledMidiPorts
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.button.Button
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyCheckboxRow
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.kit.field.PropertyLine
import org.umamo.ui.rememberBooleanSetting
import org.umamo.ui.rememberDoubleSetting
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.settings_midi_clear_bindings
import org.umamo.ui.resources.settings_midi_clear_bindings_description
import org.umamo.ui.resources.settings_midi_device_busy
import org.umamo.ui.resources.settings_midi_device_description
import org.umamo.ui.resources.settings_midi_device_listening
import org.umamo.ui.resources.settings_midi_devices
import org.umamo.ui.resources.settings_midi_enabled
import org.umamo.ui.resources.settings_midi_enabled_description
import org.umamo.ui.resources.settings_midi_encoder_step
import org.umamo.ui.resources.settings_midi_encoder_step_description
import org.umamo.ui.resources.settings_midi_input_heading
import org.umamo.ui.resources.settings_midi_last_received
import org.umamo.ui.resources.settings_midi_last_received_clicks
import org.umamo.ui.resources.settings_midi_last_received_description
import org.umamo.ui.resources.settings_midi_last_received_value
import org.umamo.ui.resources.settings_midi_no_devices
import org.umamo.ui.resources.settings_midi_nothing_received
import org.umamo.ui.resources.settings_midi_unavailable
import org.umamo.ui.resources.unit_percent
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography

/**
 * The MIDI page: whether the editor listens to MIDI devices, which of them, and the last control one sent, then the
 * encoder step and the MIDI binds as a whole.  Each bind is made on the Keybindings page, beside the command's key
 * shortcuts.
 *
 * @param PreferencesFolds folds The window's fold state.
 */
@Composable
internal fun MidiSection(folds: PreferencesFolds) {
	val midiInput = LocalMidiInput.current

	SettingsCard(folds, PreferencesSection.MidiDevices) {
		if (midiInput == null) {
			PropertyLine(stringResource(Res.string.settings_midi_unavailable))
		} else {
			MidiDeviceRows(midiInput)
			MidiLastReceivedRow(midiInput)
		}
	}
	SettingsCard(folds, PreferencesSection.MidiBindings) {
		EncoderStepRow()
		ClearMidiBindingsRow()
	}
}

/**
 * How far one click of a relative encoder moves a parameter, as a percent of its range.
 */
@Composable
private fun EncoderStepRow() {
	var encoderStep by rememberDoubleSetting(MidiSettings.ENCODER_STEP_KEY, MidiSettings.ENCODER_STEP_DEFAULT)

	PropertyFieldRow(
		label = stringResource(Res.string.settings_midi_encoder_step),
		description = stringResource(Res.string.settings_midi_encoder_step_description),
	) {
		NumberField(
			value = encoderStep.toFloat(),
			onValueChange = { committed -> encoderStep = committed.toDouble() },
			range = MidiSettings.ENCODER_STEP_RANGE,
			unitSuffix = stringResource(Res.string.unit_percent),
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/**
 * The button that unbinds every MIDI control from every command, leaving the key shortcuts alone.  Unconfirmed, like
 * the Keybindings page's reset: a bind is one press to make again.
 */
@Composable
private fun ClearMidiBindingsRow() {
	val settings = LocalSettings.current

	PropertyFieldRow(label = "") {
		Tooltip(text = stringResource(Res.string.settings_midi_clear_bindings_description), modifier = Modifier.fillMaxWidth()) {
			Button(
				label = stringResource(Res.string.settings_midi_clear_bindings),
				onClick = { clearMidiBinds(settings) },
				modifier = Modifier.fillMaxWidth(),
				primary = false,
			)
		}
	}
}

/**
 * The on switch, then a row per input port the platform lists, each ticked while the editor may open it.  A port
 * can be unticked while input is off, so turning input on never takes a device the rigger wants left to another
 * application.
 *
 * @param MidiInputService midiInput The editor's MIDI input.
 */
@Composable
private fun MidiDeviceRows(midiInput: MidiInputService) {
	val settings = LocalSettings.current
	var enabled by rememberBooleanSetting(MidiSettings.ENABLED_KEY, MidiSettings.ENABLED_DEFAULT)
	var disabledPorts by remember(settings) { mutableStateOf(disabledMidiPortsOf(settings)) }
	val ports by midiInput.ports.collectAsState()

	LaunchedEffect(settings) {
		settings.changes.collect { changedKey ->
			if (changedKey == MidiSettings.DISABLED_PORTS_KEY) {
				disabledPorts = disabledMidiPortsOf(settings)
			}
		}
	}
	DisposableEffect(midiInput) {
		midiInput.setListing(true)
		onDispose { midiInput.setListing(false) }
	}

	PropertyCheckboxRow(
		checked = enabled,
		onCheckedChange = { checked -> enabled = checked },
		label = stringResource(Res.string.settings_midi_enabled),
		description = stringResource(Res.string.settings_midi_enabled_description),
		heading = stringResource(Res.string.settings_midi_input_heading),
	)

	if (ports.isEmpty()) {
		PropertyFieldRow(label = stringResource(Res.string.settings_midi_devices)) {
			MutedValue(stringResource(Res.string.settings_midi_no_devices))
		}
	}

	ports.forEachIndexed { portIndex, port ->
		PropertyCheckboxRow(
			checked = port.name !in disabledPorts,
			onCheckedChange = { checked ->
				val unticked = if (checked) disabledPorts - port.name else disabledPorts + port.name
				disabledPorts = unticked
				writeDisabledMidiPorts(settings, unticked)
			},
			label = portLabel(port),
			description = stringResource(Res.string.settings_midi_device_description),
			heading = if (portIndex == 0) stringResource(Res.string.settings_midi_devices) else "",
		)
	}
}

/**
 * The last control any listened port sent, with its value, or for a knob marked as a relative encoder the clicks it
 * turned, signed, so one click each way shows whether the mode picked for it reads the hardware right.  Its own scope,
 * since a knob updates it hundreds of times a second and nothing else on the page needs to follow.
 *
 * @param MidiInputService midiInput The editor's MIDI input.
 */
@Composable
private fun MidiLastReceivedRow(midiInput: MidiInputService) {
	val lastEvent by midiInput.lastEvent.collectAsState()
	val controlSettings by rememberMidiControlSettings()

	PropertyFieldRow(
		label = stringResource(Res.string.settings_midi_last_received),
		description = stringResource(Res.string.settings_midi_last_received_description),
	) {
		val received = lastEvent

		if (received == null) {
			MutedValue(stringResource(Res.string.settings_midi_nothing_received))
		} else {
			val control = received.control
			val clicks = (control as? MidiControl.ControlChange)?.let { controlChange -> controlSettings.encodingOf(controlChange).clicksOf(received.value) }
			val text =
				if (clicks == null) {
					stringResource(Res.string.settings_midi_last_received_value, midiControlText(control), received.value)
				} else {
					stringResource(Res.string.settings_midi_last_received_clicks, midiControlText(control), if (clicks > 0) "+$clicks" else "$clicks")
				}

			Text(text = text, style = LocalUmamoTypography.current.bodySmall)
		}
	}
}

/**
 * A port's row label: its name, and how it stands where that is worth saying.
 *
 * @param MidiPortStatus port The port.
 * @return String The localized label.
 */
@Composable
private fun portLabel(port: MidiPortStatus): String =
	when (port.state) {
		MidiPortState.Listening -> stringResource(Res.string.settings_midi_device_listening, port.name)
		MidiPortState.Busy -> stringResource(Res.string.settings_midi_device_busy, port.name)
		MidiPortState.Idle -> port.name
	}

/**
 * A read-only value in a row's control column, muted because it stands in for one.
 *
 * @param String text The already-localized text.
 */
@Composable
private fun MutedValue(text: String) {
	Text(text = text, style = LocalUmamoTypography.current.bodySmall, color = LocalUmamoColors.current.textMuted)
}