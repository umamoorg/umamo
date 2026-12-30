package org.umamo.ui.workspace.statusbar

import org.jetbrains.compose.resources.StringResource
import org.umamo.ui.action.Command
import org.umamo.ui.action.KeyChord
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.isOfferedIn
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope

/** Maximum number of shortcut hints shown in the status bar at once. */
internal const val STATUS_HINT_LIMIT = 6

/**
 * One status bar suggestion: the chords that reach it, and the short label it reads under.
 *
 * @property List<KeyChord> chords The canonical chord of each command suggested under [label], in
 *                                 registration order - one for a lone command, several for commands sharing a label ("1/2/3").
 * @property StringResource label  The short localized label.
 */
internal data class StatusHint(val chords: List<KeyChord>, val label: StringResource)

/**
 * Resolves up to [STATUS_HINT_LIMIT] shortcut hints for the space under the pointer.
 * Space-scoped commands precede global ones; commands sharing a label are grouped into one
 * entry and omitted unless every member has a bound chord.
 *
 * @param List<Command> commands    The registered commands, in registration order.
 * @param Keymap        keymap      The active keymap.
 * @param SpaceKind?    hoveredKind The space the pointer last touched, or null before it touched any.
 * @return List<StatusHint> The suggestions to show, at most [STATUS_HINT_LIMIT].
 */
internal fun statusHintsFor(commands: List<Command>, keymap: Keymap, hoveredKind: SpaceKind?): List<StatusHint> =
	everyStatusHintFor(commands, keymap, hoveredKind).take(STATUS_HINT_LIMIT)

/**
 * Returns every shortcut hint for [hoveredKind] before truncating to [STATUS_HINT_LIMIT].
 *
 * @param List<Command> commands    The registered commands, in registration order.
 * @param Keymap        keymap      The active keymap.
 * @param SpaceKind?    hoveredKind The space the pointer last touched, or null before it touched any.
 * @return List<StatusHint> Every suggestion, in the order the strip shows them.
 */
internal fun everyStatusHintFor(commands: List<Command>, keymap: Keymap, hoveredKind: SpaceKind?): List<StatusHint> {
	// Each suggested command paired with the label it reads under, so the hint is resolved once.
	val suggested =
		commands.mapNotNull { command ->
			command.hint
				?.takeIf { hint -> command.isOfferedIn(hoveredKind) && hint.suggestedWhen.isAvailable() && hint.suggestedOver()?.appliesIn(hoveredKind) != false }
				?.let { hint -> hint.label to command }
		}
	// A stable sort, so each tier keeps registration order.
	val tiered = suggested.sortedBy { (_, command) -> if (command.spaces is SpaceScope.Everywhere) 1 else 0 }
	// groupBy keeps first-occurrence order (a LinkedHashMap), so a group sits where its first member does.
	val membersByLabel = tiered.groupBy({ (label, _) -> label }, { (_, command) -> command })
	val hints = mutableListOf<StatusHint>()

	for ((label, members) in membersByLabel) {
		val chords = members.mapNotNull { member -> keymap.chordFor(member.id) }

		if (chords.size == members.size) {
			hints.add(StatusHint(chords, label))
		}
	}

	return hints
}