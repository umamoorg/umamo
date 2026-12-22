package org.umamo.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.settings.Settings
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandBind
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.KEYMAP_PRESET_IDS
import org.umamo.ui.action.KEYMAP_PRESET_KEY
import org.umamo.ui.action.KeyChord
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.addCommandBind
import org.umamo.ui.action.addMidiBind
import org.umamo.ui.action.bindableCommands
import org.umamo.ui.action.chordToSpec
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.keyChordOf
import org.umamo.ui.action.keyName
import org.umamo.ui.action.loadKeymap
import org.umamo.ui.action.moveCommandBindUp
import org.umamo.ui.action.removeCommandBind
import org.umamo.ui.action.removeMidiBind
import org.umamo.ui.action.replaceCommandBind
import org.umamo.ui.action.replaceMidiBind
import org.umamo.ui.action.resetKeymapOverrides
import org.umamo.ui.action.titleText
import org.umamo.ui.input.midi.LocalMidiInput
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.MidiControlSettings
import org.umamo.ui.input.midi.MidiEncoding
import org.umamo.ui.input.midi.MidiPresses
import org.umamo.ui.input.midi.isContinuous
import org.umamo.ui.input.midi.isRelative
import org.umamo.ui.input.midi.midiControlText
import org.umamo.ui.input.midi.midiControlToSpec
import org.umamo.ui.input.midi.midiEncodingDescription
import org.umamo.ui.input.midi.midiEncodingText
import org.umamo.ui.input.midi.rememberMidiControlSettings
import org.umamo.ui.input.midi.setMidiEncoding
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.button.Button
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.container.SectionCard
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.kit.field.SearchField
import org.umamo.ui.kit.field.SelectField
import org.umamo.ui.kit.textentry.LocalKeyCapture
import org.umamo.ui.rememberStringSetting
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.settings_keybindings_add
import org.umamo.ui.resources.settings_keybindings_chord_unbound
import org.umamo.ui.resources.settings_keybindings_chord_unlisted
import org.umamo.ui.resources.settings_keybindings_conflict
import org.umamo.ui.resources.settings_keybindings_move_control
import org.umamo.ui.resources.settings_keybindings_move_up
import org.umamo.ui.resources.settings_keybindings_no_matches
import org.umamo.ui.resources.settings_keybindings_preset
import org.umamo.ui.resources.settings_keybindings_preset_description
import org.umamo.ui.resources.settings_keybindings_preset_quick
import org.umamo.ui.resources.settings_keybindings_press_shortcut
import org.umamo.ui.resources.settings_keybindings_reassign
import org.umamo.ui.resources.settings_keybindings_remove
import org.umamo.ui.resources.settings_keybindings_reset
import org.umamo.ui.resources.settings_keybindings_reset_description
import org.umamo.ui.resources.settings_keybindings_search_hint
import org.umamo.ui.resources.settings_keybindings_search_record
import org.umamo.ui.resources.settings_keybindings_unbound
import org.umamo.ui.resources.settings_keymap_preset_blender
import org.umamo.ui.resources.settings_keymap_preset_cubism
import org.umamo.ui.resources.settings_keymap_preset_default
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.workspace.ConfirmRequest

/** The box of each button beside a chord chip, and of the empty slot that keeps the chips one width without one. */
private val BIND_BUTTON_SIZE = 20.dp

/** The width of a controller slot row's encoding dropdown, and of the room left for it beside a chip with none. */
private val ENCODING_FIELD_WIDTH = 144.dp

/** The key of a command's armed add row, which no chord spec can equal: a spec always names a key. */
private const val PENDING_BIND_KEY = ""

/** The drawn size of the glyphs on a chord row's buttons, a step under the chip's text height. */
private val BIND_GLYPH_SIZE = 14.dp

/**
 * A captured chord or MIDI control that collides with another command, held until its reassign prompt is raised in the
 * shell.
 *
 * @property String       commandId         The command the bind is for.
 * @property CommandBind? replacing         The command's bind it takes the place of, or null when it is one more.
 * @property CommandBind  bind              The captured chord or control.
 * @property String       existingCommandId The command that holds it now.
 */
private data class KeybindingConflict(val commandId: String, val replacing: CommandBind?, val bind: CommandBind, val existingCommandId: String)

/**
 * What on the page is waiting for a key press or a MIDI button press.  One at a time: arming one disarms the other.
 */
private sealed interface KeybindingCapture {
	/**
	 * One of a command's chips, capturing the chord or control to put in its place, or the command's add, capturing
	 * one more.
	 *
	 * @property String       commandId The command being rebound.
	 * @property CommandBind? replacing The bind the capture replaces, or null when it adds one.
	 */
	data class Bind(val commandId: String, val replacing: CommandBind?) : KeybindingCapture

	/** The search's recording, capturing the chord or control to look up. */
	data object Search : KeybindingCapture
}

/** Which MIDI events an armed capture takes. */
private enum class MidiCaptureKind {
	/** A press (a pad, a key, a controller rising through its middle): what a command run by a press binds to. */
	Press,

	/** Any message of a knob or slider: what a command a control drives binds to. */
	Continuous,

	/** Either: the search's recording, which looks up whatever the rigger touched. */
	Either,
}

/**
 * The keymap preset row, bound write-through to input.keybinding.preset: the keybindings editor and Quick
 * Setup share it.  A switch keeps the user's per-command overrides, which layer on whichever preset is chosen.
 *
 * @param Function onSelect Called after a preset is picked, for the host's own bookkeeping.
 * @param Boolean  quick    True to label the row for Quick Setup.
 */
@Composable
internal fun KeymapPresetSettingRow(onSelect: () -> Unit = {}, quick: Boolean = false) {
	var preset by rememberStringSetting(KEYMAP_PRESET_KEY, "default")
	// Preset display names are localized chrome; the ids stay stable (see KEYMAP_PRESET_IDS).
	val presetLabels =
		linkedMapOf(
			"default" to stringResource(Res.string.settings_keymap_preset_default),
			"cubism" to stringResource(Res.string.settings_keymap_preset_cubism),
			"blender" to stringResource(Res.string.settings_keymap_preset_blender),
		)
	PropertyFieldRow(
		label = stringResource(if (quick) Res.string.settings_keybindings_preset_quick else Res.string.settings_keybindings_preset),
		description = stringResource(Res.string.settings_keybindings_preset_description),
	) {
		SelectField(
			selected = preset,
			options = KEYMAP_PRESET_IDS,
			label = { presetId -> presetLabels[presetId] ?: presetId },
			onSelect = { presetId ->
				preset = presetId
				onSelect()
			},
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/**
 * The keybindings editor: pick a preset, then find and rebind individual commands under their categories.  The
 * preset dropdown and every rebind write through settings (input.keybinding.preset / .overrides) and the shell
 * re-resolves the live [LocalKeymap] reactively, so a change takes effect across menus, the palette, and dispatch
 * immediately.  Only the commands a chord can run appear, under their titles ([bindableCommands]).
 *
 * @param PreferencesFolds folds The window's fold state, which each category card persists into.
 */
@Composable
internal fun KeybindingsEditor(folds: PreferencesFolds) {
	val settings = LocalSettings.current
	val commands = LocalCommands.current
	val keymap = LocalKeymap.current
	var capture by remember { mutableStateOf<KeybindingCapture?>(null) }
	var search by remember { mutableStateOf<KeybindingSearch>(KeybindingSearch.Text("")) }
	var pendingConflict by remember { mutableStateOf<KeybindingConflict?>(null) }
	val captureFocus = remember { FocusRequester() }
	// Arming takes the keyboard in the same call.  Left to an effect, a press in the frame between would be
	// captured as the chord while its typed character still went to a focused search field.
	val arm: (KeybindingCapture) -> Unit = { armed ->
		capture = armed
		captureFocus.requestFocus()
	}
	// Whether the armed capture is for a command a knob or slider drives, which binds nothing else.
	val capturesControl = (capture as? KeybindingCapture.Bind)?.let { bind -> commands[bind.commandId]?.input == CommandInput.Value } == true
	// Whatever the armed capture was waiting for, a key chord or a MIDI control, lands here.
	val onCaptured: (CommandBind) -> Unit = handler@{ captured ->
		// A key cannot drive a value, so a chord pressed for one leaves the capture waiting for a knob or slider.
		if (capturesControl && captured !is CommandBind.Midi) {
			return@handler
		}

		when (val armed = capture) {
			is KeybindingCapture.Bind -> {
				val existingCommandId = keymap.commandFor(captured)

				if (existingCommandId != null && existingCommandId != armed.commandId) {
					pendingConflict = KeybindingConflict(armed.commandId, armed.replacing, captured, existingCommandId)
				} else {
					bindCaptured(settings, armed.commandId, armed.replacing, captured)
				}
			}

			KeybindingCapture.Search -> {
				search = KeybindingSearch.Bound(captured)
			}

			null -> {}
		}

		capture = null
	}
	val captureSink =
		rememberChordCaptureSink(
			focusRequester = captureFocus,
			isCapturing = { capture != null },
			onCaptured = { chord -> onCaptured(CommandBind.Key(chord)) },
			onCancelCapture = { capture = null },
		)
	MidiCaptureEffect(
		kind =
			when (capture) {
				is KeybindingCapture.Bind -> if (capturesControl) MidiCaptureKind.Continuous else MidiCaptureKind.Press
				KeybindingCapture.Search -> MidiCaptureKind.Either
				null -> null
			},
		onCaptured = onCaptured,
	)

	Box(modifier = Modifier.fillMaxSize().then(captureSink)) {
		SettingsCardPage(
			pinned = {
				KeymapPresetSettingRow(onSelect = { capture = null })
				ResetOverridesRow(
					onReset = {
						resetKeymapOverrides(settings)
						capture = null
					},
				)
				KeybindingSearchField(
					search = search,
					recording = capture == KeybindingCapture.Search,
					onSearchChange = { changed ->
						search = changed
						capture = null
					},
					onStartRecording = { arm(KeybindingCapture.Search) },
				)
			},
		) {
			val unboundLabel = stringResource(Res.string.settings_keybindings_unbound)
			val pressPrompt = stringResource(Res.string.settings_keybindings_press_shortcut)
			val movePrompt = stringResource(Res.string.settings_keybindings_move_control)
			val controlSettings by rememberMidiControlSettings()
			// The column a row of a command a control drives gets: the encoding of each knob bound to it.
			val encodingColumn: @Composable (CommandBind?) -> Unit = { bind ->
				EncodingColumn(bind, controlSettings) { control, encoding -> setMidiEncoding(settings, control, encoding) }
			}
			val boundSearch = search as? KeybindingSearch.Bound
			// What dispatch resolves the recorded press to, so the page answers "what does this press run" exactly as
			// the shell would, the macOS Control fallback included.
			val firingCommandId =
				when (val recorded = boundSearch?.bind) {
					is CommandBind.Key -> keymap.commandForPress(recorded.chord)
					is CommandBind.Midi -> keymap.commandForMidi(recorded.control)
					null -> null
				}
			val searching = search.isActive()
			val byCategory = bindableCommands(commands.all()).groupBy { command -> command.shownKeymapCategory }
			var shownCards = 0

			for (category in KeymapCategory.entries) {
				val rows =
					byCategory[category].orEmpty().mapNotNull { command ->
						val title = command.titleText() ?: return@mapNotNull null
						val bindLabels = keymap.bindsFor(command.id).map { bind -> bindLabel(bind) }.ifEmpty { listOf(unboundLabel) }

						KeybindingSearchRow(command.id, title, bindLabels)
					}
				val title = stringResource(category.heading)
				val visibility = keybindingCardVisibility(title, rows, search, firingCommandId)

				if (!visibility.shown) {
					continue
				}

				shownCards++
				val foldId = keybindingFoldId(category)
				key(category.id) {
					// A search forces its matching cards open; otherwise the rigger's persisted fold wins.
					SectionCard(
						title = title,
						expanded = searching || folds.isExpanded(foldId),
						onToggle = {
							folds.toggle(foldId)
							// A fold can hide the armed row, which would then take the next press unseen.
							capture = null
						},
					) {
						for (rowIndex in visibility.visibleRowIndices) {
							val row = rows[rowIndex]
							key(row.commandId) {
								KeybindingBindRows(
									title = row.title,
									binds = keymap.bindsFor(row.commandId),
									capturePrompt = if (commands[row.commandId]?.input == CommandInput.Value) movePrompt else pressPrompt,
									encodingColumn = encodingColumn.takeIf { commands[row.commandId]?.input == CommandInput.Value },
									armed = (capture as? KeybindingCapture.Bind)?.takeIf { bind -> bind.commandId == row.commandId },
									onArm = { replacing -> arm(KeybindingCapture.Bind(row.commandId, replacing)) },
									onRemove = { bind ->
										removeBind(settings, row.commandId, bind)
										capture = null
									},
									onMoveUp = { chord ->
										moveCommandBindUp(settings, row.commandId, chord)
										capture = null
									},
									onCancelCapture = { capture = null },
								)
							}
						}
					}
				}
			}

			if (searching && shownCards == 0) {
				NoMatchesLine(boundSearch = boundSearch, firingCommandId = firingCommandId)
			}
		}
	}

	pendingConflict?.let { conflict ->
		val existingTitle =
			commands[conflict.existingCommandId]?.titleText()
				?: conflict.existingCommandId
		val chordLabel = bindLabel(conflict.bind)
		// The prompt goes through the shell's confirm queue rather than a dialog of its own, so Enter
		// reassigns and Escape cancels it: a dialog drawn here sits outside the shell's key ladder, where
		// Escape falls to the Preferences overlay and closes it behind the prompt.  The strings resolve
		// here, where composition can read them, and the conflict clears once handed over.
		LaunchedEffect(conflict) {
			commands.invoke(
				"document.confirm",
				ConfirmRequest(
					message = Res.string.settings_keybindings_conflict,
					arguments = listOf(chordLabel, existingTitle),
					confirmLabel = Res.string.settings_keybindings_reassign,
				) { bindCaptured(settings, conflict.commandId, conflict.replacing, conflict.bind) },
			)
			pendingConflict = null
		}
	}
}

/**
 * The row under the preset that clears every per-command override, so each command falls back to the preset's chords.
 *
 * @param Function onReset Clears the overrides.
 */
@Composable
private fun ResetOverridesRow(onReset: () -> Unit) {
	PropertyFieldRow(label = "") {
		Tooltip(text = stringResource(Res.string.settings_keybindings_reset_description), modifier = Modifier.fillMaxWidth()) {
			Button(label = stringResource(Res.string.settings_keybindings_reset), onClick = onReset, modifier = Modifier.fillMaxWidth(), primary = false)
		}
	}
}

/**
 * Binds a captured chord or control to its command: in the place of [replacing], or after the command's others of its
 * kind when there is nothing to replace.  A chord captured over a control, or a control over a chord, takes the old
 * one's place by removing it, since the two kinds are listed apart.  Whatever held the captured bind loses it, so a
 * conflict is confirmed before this runs.  A bind the command already holds changes nothing.
 *
 * @param Settings     settings  The settings store to write to.
 * @param String       commandId The command the bind is for.
 * @param CommandBind? replacing The command's bind to replace, or null to add one.
 * @param CommandBind  bind      The captured chord or control.
 */
private fun bindCaptured(settings: Settings, commandId: String, replacing: CommandBind?, bind: CommandBind) {
	// Checked here for both kinds: across kinds the replaced bind would otherwise be removed with nothing added.
	if (bind in loadKeymap(settings).bindsFor(commandId)) {
		return
	}

	when {
		bind is CommandBind.Key && replacing is CommandBind.Key -> {
			replaceCommandBind(settings, commandId, replacing.chord, bind.chord)
		}

		bind is CommandBind.Midi && replacing is CommandBind.Midi -> {
			replaceMidiBind(settings, commandId, replacing.control, bind.control)
		}

		else -> {
			replacing?.let { replaced -> removeBind(settings, commandId, replaced) }

			when (bind) {
				is CommandBind.Key -> addCommandBind(settings, commandId, bind.chord)
				is CommandBind.Midi -> addMidiBind(settings, commandId, bind.control)
			}
		}
	}
}

/**
 * Removes one of a command's chords or controls.
 *
 * @param Settings    settings  The settings store to write to.
 * @param String      commandId The command losing the bind.
 * @param CommandBind bind      The chord or control to remove.
 */
private fun removeBind(settings: Settings, commandId: String, bind: CommandBind) {
	when (bind) {
		is CommandBind.Key -> removeCommandBind(settings, commandId, bind.chord)
		is CommandBind.Midi -> removeMidiBind(settings, commandId, bind.control)
	}
}

/**
 * A bind as its chip shows it: the chord's accelerator text, or the control's name.
 *
 * @param CommandBind bind The chord or control.
 * @return String The localized label.
 */
@Composable
private fun bindLabel(bind: CommandBind): String =
	when (bind) {
		is CommandBind.Key -> formatAccelerator(bind.chord)
		is CommandBind.Midi -> midiControlText(bind.control)
	}

/**
 * The key a bind's row is remembered by in its command's list: a chord's spec, or a control's behind a prefix no chord
 * spec starts with.
 *
 * @param CommandBind bind The chord or control.
 * @return String The row key.
 */
private fun bindRowKey(bind: CommandBind): String =
	when (bind) {
		is CommandBind.Key -> chordToSpec(bind.chord)
		is CommandBind.Midi -> "midi:" + midiControlToSpec(bind.control)
	}

/**
 * Hands an armed capture the first MIDI event of the [kind] it waits for, as the key sink hands it a chord.  The shell
 * runs nothing on that event: Preferences is open, which holds input away from every bind.
 *
 * @param MidiCaptureKind? kind       What the armed capture takes, or null while none is armed.
 * @param Function         onCaptured Receives the control.
 */
@Composable
private fun MidiCaptureEffect(kind: MidiCaptureKind?, onCaptured: (CommandBind) -> Unit) {
	val midiInput = LocalMidiInput.current ?: return
	val currentOnCaptured by rememberUpdatedState(onCaptured)
	val controlSettings by rememberMidiControlSettings()

	LaunchedEffect(midiInput, kind) {
		val waitingFor = kind ?: return@LaunchedEffect
		// A fresh reader per capture: a controller resting at or above 64 when the capture arms presses with its
		// first message, which is the control the rigger just touched.
		val presses = MidiPresses()

		midiInput.events.collect { event ->
			val pressed = presses.isPress(event)
			// A knob marked as a relative encoder has no up or down, so a bind run by a press passes over it.
			val relative = (event.control as? MidiControl.ControlChange)?.let { control -> controlSettings.encodingOf(control).isRelative } == true
			val taken =
				when (waitingFor) {
					MidiCaptureKind.Press -> pressed && !relative
					MidiCaptureKind.Continuous -> event.control.isContinuous
					MidiCaptureKind.Either -> pressed || event.control.isContinuous
				}

			if (taken) {
				currentOnCaptured(CommandBind.Midi(event.control))
			}
		}
	}
}

/**
 * The page's search: a text field matched against names and shown shortcuts, with a keyboard button that looks a
 * pressed chord up instead.  While it records, an armed chip face covers the whole field, so the field cannot be
 * mistaken for the place to type the shortcut; the search underneath is untouched until a chord lands, so a
 * cancelled recording leaves the list as it was.
 *
 * @param KeybindingSearch search           The current search.
 * @param Boolean          recording        Whether the page is recording a chord to look up.
 * @param Function         onSearchChange   Receives the typed text as a text search.
 * @param Function         onStartRecording Arms the recording.
 */
@Composable
private fun KeybindingSearchField(
	search: KeybindingSearch,
	recording: Boolean,
	onSearchChange: (KeybindingSearch) -> Unit,
	onStartRecording: () -> Unit,
) {
	val shownText =
		when (search) {
			is KeybindingSearch.Text -> search.query
			is KeybindingSearch.Bound -> bindLabel(search.bind)
		}
	Box(modifier = Modifier.fillMaxWidth()) {
		SearchField(
			value = shownText,
			// Editing the field always makes a text search, a recorded chord's label included.
			onValueChange = { typed -> onSearchChange(KeybindingSearch.Text(typed)) },
			modifier = Modifier.fillMaxWidth(),
			width = Dp.Unspecified,
			placeholder = stringResource(Res.string.settings_keybindings_search_hint),
			trailingAction = {
				IconButton(
					icon = LocalUmamoIcons.keyboard,
					onClick = onStartRecording,
					contentDescription = stringResource(Res.string.settings_keybindings_search_record),
					size = DpSize(16.dp, 16.dp),
					glyphSize = 16.dp,
				)
			},
		)

		if (recording) {
			ChordChipFace(label = stringResource(Res.string.settings_keybindings_press_shortcut), armed = true, modifier = Modifier.matchParentSize())
		}
	}
}

/**
 * The muted line shown in place of the cards when a search leaves none standing.  A recorded chord or control says
 * what became of it: nothing is bound to it, or it runs a built-in command the page does not list.
 *
 * @param KeybindingSearch.Bound? boundSearch     The recorded chord or control, or null for a text search.
 * @param String?                 firingCommandId The command it runs, or null when it runs none.
 */
@Composable
private fun NoMatchesLine(boundSearch: KeybindingSearch.Bound?, firingCommandId: String?) {
	val message =
		when {
			boundSearch == null -> stringResource(Res.string.settings_keybindings_no_matches)
			firingCommandId == null -> stringResource(Res.string.settings_keybindings_chord_unbound, bindLabel(boundSearch.bind))
			else -> stringResource(Res.string.settings_keybindings_chord_unlisted, bindLabel(boundSearch.bind))
		}
	Text(text = message, style = LocalUmamoTypography.current.bodyMedium, color = LocalUmamoColors.current.textMuted)
}

/**
 * A command's rows on the keybindings page: one per chord, then one per MIDI control, under the command's name, with
 * the buttons that remove, add, and reorder its chords, so the rigger also chooses which chord comes first, the one
 * menus show.  The controls are never shown there, so they keep the order they were bound in.
 *
 * @param String                  title           The command's localized display name.
 * @param List                    binds           The command's chords then its controls, each in order.
 * @param String                  capturePrompt   What an armed chip asks for: a shortcut, or a knob or slider for a
 *   command a control drives.
 * @param Function?               encodingColumn  Draws each row's encoding column, for a command a control drives, or
 *   null for a command with none.
 * @param KeybindingCapture.Bind? armed           The capture armed on one of these rows, or null when none is.
 * @param Function                onArm           Arms a capture: the bind it replaces, or null to add one.
 * @param Function                onRemove        Removes one of the binds.
 * @param Function                onMoveUp        Moves one of the chords a place earlier.
 * @param Function                onCancelCapture Ends the armed capture without a bind.
 */
@Composable
private fun KeybindingBindRows(
	title: String,
	binds: List<CommandBind>,
	capturePrompt: String,
	encodingColumn: (@Composable (CommandBind?) -> Unit)?,
	armed: KeybindingCapture.Bind?,
	onArm: (CommandBind?) -> Unit,
	onRemove: (CommandBind) -> Unit,
	onMoveUp: (KeyChord) -> Unit,
	onCancelCapture: () -> Unit,
) {
	val adding = armed != null && armed.replacing == null
	val addLabel = stringResource(Res.string.settings_keybindings_add)
	val moveUpLabel = stringResource(Res.string.settings_keybindings_move_up)

	if (binds.isEmpty()) {
		KeybindingBindRow(
			label = title,
			bind = null,
			capturePrompt = capturePrompt,
			encodingColumn = encodingColumn,
			capturing = adding,
			onStartCapture = { onArm(null) },
			removeEnabled = false,
			onRemove = {},
			// Dimmed: the "Unbound" chip takes the first chord itself.
			trailing = { BindRowButton(icon = LocalUmamoIcons.plus, label = addLabel, enabled = false, onClick = {}) },
		)
	} else {
		binds.forEachIndexed { bindIndex, bind ->
			key(bindRowKey(bind)) {
				KeybindingBindRow(
					label = if (bindIndex == 0) title else "",
					bind = bind,
					capturePrompt = capturePrompt,
					encodingColumn = encodingColumn,
					capturing = armed?.replacing == bind,
					onStartCapture = { onArm(bind) },
					removeEnabled = true,
					onRemove = { onRemove(bind) },
					trailing = {
						when {
							// Dimmed while an add is already armed.
							bindIndex == 0 -> BindRowButton(icon = LocalUmamoIcons.plus, label = addLabel, enabled = !adding, onClick = { onArm(null) })

							bind is CommandBind.Key -> BindRowButton(icon = LocalUmamoIcons.chevronUp, label = moveUpLabel, onClick = { onMoveUp(bind.chord) })

							else -> Spacer(modifier = Modifier.size(BIND_BUTTON_SIZE))
						}
					},
				)
			}
		}

		// An armed add stands as one more armed chip under the last chord until a press fills it; its remove button,
		// like Escape, cancels it.
		if (adding) {
			key(PENDING_BIND_KEY) {
				KeybindingBindRow(
					label = "",
					bind = null,
					capturePrompt = capturePrompt,
					encodingColumn = encodingColumn,
					capturing = true,
					onStartCapture = {},
					removeEnabled = true,
					onRemove = onCancelCapture,
					trailing = { Spacer(modifier = Modifier.size(BIND_BUTTON_SIZE)) },
				)
			}
		}
	}
}

/**
 * One bind's row in a command's list: the label column, the chip, its remove button, and a trailing slot of the same
 * width that the caller fills.
 *
 * @param String       label          The command's name on its first row, blank on the rest.
 * @param CommandBind? bind           The chord or control the row shows, or null for an empty slot.
 * @param String       capturePrompt  What the chip asks for while armed.
 * @param Function?    encodingColumn Draws the row's encoding column after the chip, or null for a row with none.
 * @param Boolean      capturing      Whether the row's chip is armed.
 * @param Function     onStartCapture Arms the row's chip (chip click).
 * @param Boolean      removeEnabled  Whether the remove button applies.
 * @param Function     onRemove       Removes the row's bind, or cancels the row's armed add.
 * @param Function     trailing       The trailing slot's content.
 */
@Composable
private fun KeybindingBindRow(
	label: String,
	bind: CommandBind?,
	capturePrompt: String,
	encodingColumn: (@Composable (CommandBind?) -> Unit)?,
	capturing: Boolean,
	onStartCapture: () -> Unit,
	removeEnabled: Boolean,
	onRemove: () -> Unit,
	trailing: @Composable () -> Unit,
) {
	PropertyFieldRow(label = label) {
		Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			BindChip(bind = bind, capturePrompt = capturePrompt, capturing = capturing, onStartCapture = onStartCapture, modifier = Modifier.weight(1f))
			Spacer(modifier = Modifier.width(4.dp))

			if (encodingColumn != null) {
				encodingColumn(bind)
				Spacer(modifier = Modifier.width(4.dp))
			}

			BindRowButton(icon = LocalUmamoIcons.close, label = stringResource(Res.string.settings_keybindings_remove), enabled = removeEnabled, onClick = onRemove)
			trailing()
		}
	}
}

/**
 * A controller slot row's encoding column: how the knob bound there reports itself, as a dropdown whose tooltip says
 * what the picked mode reads.  Beside a chip with no mode to pick (an empty slot, a pitch bend) it leaves room of the
 * same width, so the slot rows' chips line up.  The mode is the knob's, so a pick holds wherever the knob is bound.
 *
 * @param CommandBind?        bind            The row's bind, or null for an empty slot.
 * @param MidiControlSettings controlSettings The encodings the settings hold.
 * @param Function            onPick          Stores a control change's new mode.
 */
@Composable
private fun EncodingColumn(bind: CommandBind?, controlSettings: MidiControlSettings, onPick: (MidiControl.ControlChange, MidiEncoding) -> Unit) {
	val control = (bind as? CommandBind.Midi)?.control as? MidiControl.ControlChange

	if (control == null) {
		Spacer(modifier = Modifier.width(ENCODING_FIELD_WIDTH))

		return
	}

	val selected = controlSettings.encodingOf(control)
	val labels = MidiEncoding.entries.associateWith { encoding -> midiEncodingText(encoding) }

	Tooltip(text = midiEncodingDescription(selected), modifier = Modifier.width(ENCODING_FIELD_WIDTH)) {
		SelectField(
			selected = selected,
			options = MidiEncoding.entries,
			label = { encoding -> labels.getValue(encoding) },
			onSelect = { encoding -> onPick(control, encoding) },
			modifier = Modifier.fillMaxWidth(),
		)
	}
}

/**
 * One of the buttons beside a chord chip (remove, add, Move Up), all one size so every chip in a card ends on the
 * same line.
 *
 * @param UmamoIcon icon    The button's glyph.
 * @param String    label   What it does, its tooltip and accessible name.
 * @param Boolean   enabled Whether it applies.
 * @param Function  onClick What a click does.
 */
@Composable
private fun BindRowButton(icon: UmamoIcon, label: String, enabled: Boolean = true, onClick: () -> Unit) {
	IconButton(
		icon = icon,
		onClick = onClick,
		contentDescription = label,
		size = DpSize(BIND_BUTTON_SIZE, BIND_BUTTON_SIZE),
		glyphSize = BIND_GLYPH_SIZE,
		enabled = enabled,
	)
}

/**
 * The page's one key sink: whichever control is armed, a chip or the search's recording, the next key combination
 * lands here as its chord (a bare Escape cancels).
 *
 * It is the page's only focus node for captures, mounted for as long as the page is.  A control that held the
 * keyboard itself would take focus along when its row left the list, and with focus on nothing no key reaches the
 * shell at all: the reassign prompt a taken chord raises would answer to neither Enter nor Escape.
 *
 * The capture is announced on [LocalKeyCapture], because the shell's root handler previews every key before the sink
 * sees it and would otherwise take Escape to close Preferences.  A capture ends when the sink loses the keyboard, so
 * a click into the search field leaves no capture listening behind it.
 *
 * @param FocusRequester focusRequester  The sink's focus, requested by whatever arms a capture.
 * @param Function       isCapturing     Whether a capture is armed, asked as each key arrives.
 * @param Function       onCaptured      Receives a captured chord.
 * @param Function       onCancelCapture Ends the capture without a chord.
 * @return Modifier The focus node and key sink, for the page's outermost node.
 */
@Composable
private fun rememberChordCaptureSink(
	focusRequester: FocusRequester,
	isCapturing: () -> Boolean,
	onCaptured: (KeyChord) -> Unit,
	onCancelCapture: () -> Unit,
): Modifier {
	val capturing = isCapturing()
	val keyCapture = LocalKeyCapture.current
	DisposableEffect(capturing, keyCapture) {
		if (capturing) {
			keyCapture.begin()
		}

		onDispose {
			if (capturing) {
				keyCapture.end()
			}
		}
	}

	var heldFocus by remember { mutableStateOf(false) }

	return Modifier
		// Before the focus target it observes, so isFocused is the sink itself and a descendant taking focus (the
		// search field) reads as the sink losing it.  Only a loss cancels: taking the keyboard from that
		// descendant reports the sink unfocused once on the way to focused, with the capture already armed.
		.onFocusChanged { focusState ->
			if (heldFocus && !focusState.isFocused) {
				onCancelCapture()
			}

			heldFocus = focusState.isFocused
		}
		.focusRequester(focusRequester)
		.onPreviewKeyEvent { event -> isCapturing() && handleCaptureKey(event, onCaptured, onCancelCapture) }
		.focusable()
}

/**
 * The clickable bind chip: shows its chord or MIDI control (or "unbound"), and while capturing reads as armed until the
 * page's key sink ([rememberChordCaptureSink]) takes the next key combination, or [MidiCaptureEffect] the next MIDI
 * control, for its place.
 *
 * @param CommandBind? bind           The chord or control the chip shows, or null for an empty slot.
 * @param String       capturePrompt  What the chip asks for while armed.
 * @param Boolean      capturing      Whether this chip is capturing.
 * @param Function     onStartCapture Begins capture (chip click).
 * @param Modifier     modifier       Layout modifier for the chip.
 */
@Composable
private fun BindChip(
	bind: CommandBind?,
	capturePrompt: String,
	capturing: Boolean,
	onStartCapture: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val label =
		when {
			capturing -> capturePrompt
			bind != null -> bindLabel(bind)
			else -> stringResource(Res.string.settings_keybindings_unbound)
		}
	ChordChipFace(label = label, armed = capturing, modifier = modifier, onClick = if (capturing) null else onStartCapture)
}

/**
 * The face a chord chip and the search's recording cover share: a bordered label that turns to the accent while
 * armed.  It takes every press that lands on it, clickable or not, so nothing beneath an armed face is reached.
 *
 * @param String    label    The text the face shows.
 * @param Boolean   armed    Whether it is waiting for a key press.
 * @param Modifier  modifier Layout modifier for the face.
 * @param Function? onClick  What a click does, or null for a face that only swallows the press.
 */
@Composable
private fun ChordChipFace(label: String, armed: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
	val colors = LocalUmamoColors.current
	val typography = LocalUmamoTypography.current
	val shapes = LocalUmamoShapes.current
	val faceModifier =
		modifier
			.clip(shapes.small)
			// Armed is an accent state, not a selection - accent is deliberate here even though the two tokens
			// share a value in the dark scheme.
			.background(if (armed) colors.accent else colors.controlBackground)
			.border(BorderStroke(1.dp, if (armed) colors.accent else colors.controlBorder), shapes.small)
			// The page's key sink holds the keyboard; a face that took focus on its click would end the capture
			// it had just armed.
			.focusProperties { canFocus = false }
			.clickable(enabled = onClick != null, onClick = onClick ?: {})
	// The same text style and vertical inset as the field dropdowns, so a chip row stands as tall as the preset row.
	Box(modifier = faceModifier.padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
		Text(
			text = label,
			style = typography.labelMedium,
			color = if (armed) colors.accentText else colors.text,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

/**
 * Turns a key event during capture into a chord: ignores key-up and bare modifier presses (waiting for a
 * real key), treats unmodified Escape as cancel, and otherwise emits the chord via [onCaptured].  The key
 * naming is the shared [keyName] table and the modifiers come from [keyChordOf], the rule dispatch decodes
 * with, so a captured chord dispatches identically at runtime - a literal Control on macOS included.
 *
 * @param KeyEvent event           The key event during capture.
 * @param Function onCaptured      Receives the captured chord.
 * @param Function onCancelCapture Cancels capture (unmodified Escape).
 * @return Boolean true when the event was handled (consumed).
 */
private fun handleCaptureKey(event: KeyEvent, onCaptured: (KeyChord) -> Unit, onCancelCapture: () -> Unit): Boolean {
	if (event.type != KeyEventType.KeyDown) {
		return false
	}

	val pressedKeyName = keyName(event.key) ?: return false
	val noModifiers = !event.isCtrlPressed && !event.isMetaPressed && !event.isShiftPressed && !event.isAltPressed

	if (pressedKeyName == "Escape" && noModifiers) {
		onCancelCapture()

		return true
	}

	onCaptured(
		keyChordOf(
			keyName = pressedKeyName,
			controlPressed = event.isCtrlPressed,
			metaPressed = event.isMetaPressed,
			shiftPressed = event.isShiftPressed,
			altPressed = event.isAltPressed,
		),
	)

	return true
}