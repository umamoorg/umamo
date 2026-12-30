package org.umamo.ui.action

import org.jetbrains.compose.resources.StringResource
import org.umamo.ui.workspace.SpaceScope

/**
 * Status-bar suggestion metadata for a [Command].
 *
 * A command is suggested when both [Command.availability] and [suggestedWhen] hold.  [suggestedWhen]
 * and [suggestedOver] affect only the status bar; dispatch and the command palette ignore them.
 * Both predicates should depend only on the document and editor mode so suggestions stay current
 * when the bar recomputes.
 *
 * @property StringResource      label         Short suggestion label; commands sharing one label collapse into one entry.
 * @property CommandAvailability suggestedWhen Extra predicate controlling when the suggestion appears.
 * @property Function            suggestedOver Optional narrower space scope for the suggestion, or null to use [Command.spaces].
 */
class CommandHint(
	val label: StringResource,
	val suggestedWhen: CommandAvailability = CommandAvailability.Always,
	val suggestedOver: () -> SpaceScope? = { null },
)