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