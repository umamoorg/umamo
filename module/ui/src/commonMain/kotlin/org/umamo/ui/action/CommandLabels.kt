package org.umamo.ui.action

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource

/**
 * The command's title as the interface shows it, its [Command.labelArguments] filled in.
 *
 * @return String? The localized title, or null for an untitled command.
 */
@Composable
fun Command.titleText(): String? = title?.let { resource -> stringResource(resource, *labelArguments.toTypedArray()) }

/**
 * The label of the command's row in a listing of its group ([Command.rowLabel]), its [Command.labelArguments] filled in.
 *
 * @return String? The localized label, or null for a command with neither a group label nor a title.
 */
@Composable
fun Command.rowLabelText(): String? = rowLabel?.let { resource -> stringResource(resource, *labelArguments.toTypedArray()) }

/**
 * The title of [family]'s command in effect, which for the brushes is the name of the brush that is armed.  The caller
 * observes the state that decides which one is.
 *
 * @param CommandFamily family The family to look in.
 * @return String? The localized title, or null while none of the family's commands is in effect.
 */
@Composable
internal fun CommandRegistry.titleInEffect(family: CommandFamily): String? = inGroup(family).firstOrNull { command -> command.isOn() }?.titleText()