package org.umamo.ui.action

import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind

/**
 * Reports whether this command applies to [kind] and is currently available.  Shared by the command
 * palette and status bar.
 *
 * @param SpaceKind? kind The space the pointer last touched, or null before it touched any.
 * @return Boolean True when the command is offered there.
 */
internal fun Command.isOfferedIn(kind: SpaceKind?): Boolean = spaces.appliesIn(kind) && isAvailable()

/**
 * Reports whether this command works on [surface] right now, for a button that belongs to that surface.
 *
 * @param HoveredSurface surface The surface the button belongs to, which it runs the command with.
 * @return Boolean True when the button is enabled.
 */
internal fun Command.isOfferedIn(surface: HoveredSurface): Boolean = spaces.appliesIn(surface.kind) && isAvailable(surface)

/**
 * Filters [commands] to titled commands offered in [hoveredKind].  For all bindable commands, see
 * [bindableCommands].
 *
 * @param List<Command> commands    The registered commands, in registration order.
 * @param SpaceKind?    hoveredKind The space the pointer last touched, or null before it touched any.
 * @return List<Command> The commands to list, in the order given.
 */
internal fun paletteCommands(commands: List<Command>, hoveredKind: SpaceKind?): List<Command> =
	commands.filter { command -> command.title != null && command.isOfferedIn(hoveredKind) }

/**
 * Returns every titled command the keybindings page lists that a bind can run, either with no
 * argument or driven by a knob or slider whose argument the control supplies.
 *
 * @param List<Command> commands The registered commands, in registration order.
 * @return List<Command> The commands to list, in the order given.
 */
internal fun bindableCommands(commands: List<Command>): List<Command> =
	commands.filter { command -> command.title != null && (!command.needsArgument || command.input == CommandInput.Value) }