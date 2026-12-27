package org.umamo.ui.action

import org.umamo.ui.workspace.SpaceKind

/**
 * Reports whether this command is offered over a surface of [kind]: it belongs to that space and
 * currently applies.  The one rule the command palette and the status bar share, so the two cannot
 * come to disagree about what "offered here" means.
 *
 * @param SpaceKind? kind The space the pointer last touched, or null before it touched any.
 * @return Boolean True when the command is listed and suggested there.
 */
internal fun Command.isOfferedIn(kind: SpaceKind?): Boolean = spaces.appliesIn(kind) && isAvailable()

/**
 * The commands the palette offers over a surface of [hoveredKind]: titled, currently available, and
 * belonging to that space.  The rest are hidden rather than dimmed: the keybindings editor still lists
 * every command a chord can run ([bindableCommands]).
 *
 * @param List<Command> commands    The registered commands, in registration order.
 * @param SpaceKind?    hoveredKind The space the pointer last touched, or null before it touched any.
 * @return List<Command> The commands to list, in the order given.
 */
internal fun paletteCommands(commands: List<Command>, hoveredKind: SpaceKind?): List<Command> =
	commands.filter { command -> command.title != null && command.isOfferedIn(hoveredKind) }

/**
 * The commands the keybindings page lists: each titled command a bind can run, which is one that runs with no
 * argument, or one a knob or slider drives, whose argument the control supplies.
 *
 * @param List<Command> commands The registered commands, in registration order.
 * @return List<Command> The commands to list, in the order given.
 */
internal fun bindableCommands(commands: List<Command>): List<Command> =
	commands.filter { command -> command.title != null && (!command.needsArgument || command.input == CommandInput.Value) }