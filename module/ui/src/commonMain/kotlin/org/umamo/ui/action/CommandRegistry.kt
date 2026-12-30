package org.umamo.ui.action

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Active [CommandRegistry] for the composition.  Static because the instance lives for the app's lifetime.
 */
val LocalCommands =
	staticCompositionLocalOf<CommandRegistry> {
		error("LocalCommands not provided — wrap the editor in a CommandRegistry provider")
	}

/**
 * Central table of named [Command]s and single dispatch point for menus, headers, the palette, and
 * keybindings.  Preserves registration order via [LinkedHashMap] and exposes group queries via [inGroup].
 */
class CommandRegistry {
	private val commandsById = LinkedHashMap<String, Command>()

	/** Told of each command about to run; see [observeDispatch]. */
	private val dispatchObservers = mutableListOf<(Command) -> Unit>()

	/** Told of each command asked for, whether or not it then runs; see [observeRequest]. */
	private val requestObservers = mutableListOf<(Command) -> Unit>()

	/**
	 * Incremented on every table mutation so composables recompose after document-scoped commands
	 * re-register in post-composition effects.
	 */
	var revision: Int by mutableIntStateOf(0)
		private set

	/**
	 * Registers (or replaces) a command under its [Command.id].
	 *
	 * @param Command command The command to register.
	 */
	fun register(command: Command) {
		commandsById[command.id] = command
		revision++
	}

	/**
	 * Removes a command by id, if present.
	 *
	 * @param String id The command id to remove.
	 */
	fun unregister(id: String) {
		if (commandsById.remove(id) != null) {
			revision++
		}
	}

	/**
	 * Looks up a command by id without invoking it, subscribing the caller to [revision].
	 *
	 * @param String id The command id.
	 * @return Command? The command, or null if none is registered.
	 */
	operator fun get(id: String): Command? {
		observeTable()

		return commandsById[id]
	}

	/**
	 * Returns all registered commands in registration order.
	 *
	 * @return List<Command> The registered commands.
	 */
	fun all(): List<Command> = commandsById.values.toList()

	/**
	 * Lists registered commands within [group], subscribing the caller to [revision].
	 * Tables and sections preserve registration order; families sort by declared section order
	 * and preserve registration order within each section.
	 *
	 * @param CommandGroup group The table, family, or section to list.
	 * @return List<Command> The group's registered commands.
	 */
	fun inGroup(group: CommandGroup): List<Command> {
		observeTable()

		val listed = commandsById.values.filter { command -> command.table == group || command.group?.isWithin(group) == true }

		return if (group is CommandFamily) {
			// A stable sort, so each section keeps the order its table registered it in.
			listed.sortedBy { command -> command.group?.sectionIn(group)?.ordinal ?: UNSECTIONED }
		} else {
			listed
		}
	}

	/**
	 * Lists registered commands directly naming [group], excluding nested families, subscribing
	 * the caller to [revision].
	 *
	 * @param CommandListing group The family or section whose own commands are listed.
	 * @return List<Command> The commands naming [group].
	 */
	fun membersOf(group: CommandListing): List<Command> {
		observeTable()

		return commandsById.values.filter { command -> command.group == group }
	}

	/**
	 * Reads [revision] to subscribe the current composition or derived state to table changes.
	 *
	 * @return Int The revision read.
	 */
	private fun observeTable(): Int = revision

	/**
	 * Invokes the command bound to [id] with [argument].  Returns false silently if the command
	 * is missing or unavailable so stray chords or disabled items do not throw or consume input.
	 *
	 * @param String id       The command id to invoke.
	 * @param Any?   argument Optional context forwarded to the handler (default null).
	 * @return Boolean True if a command was found, applicable, and run; false otherwise.
	 */
	fun invoke(id: String, argument: Any? = null): Boolean {
		val command = commandsById[id] ?: return false

		// A copy each time, so an observer that stops observing as it is told cannot disturb the walk.
		requestObservers.toList().forEach { observer -> observer(command) }

		if (!command.isAvailable(argument)) {
			return false
		}

		dispatchObservers.toList().forEach { observer -> observer(command) }
		command.handler.run(argument)

		return true
	}

	/**
	 * Sends [ControllerInput.End] to the [CommandInput.Value] command bound to [id], skipping
	 * availability checks and observers so an already-started gesture always terminates cleanly.
	 *
	 * @param String id The command the control drove.
	 */
	fun endControllerGesture(id: String) {
		commandsById[id]?.handler?.run(ControllerInput.End)
	}

	/**
	 * Notifies [observer] before each dispatched command's handler runs.
	 *
	 * @param Function observer Receives the command about to run.
	 * @return Function Cleanup that unregisters [observer].
	 */
	fun observeDispatch(observer: (Command) -> Unit): () -> Unit {
		dispatchObservers += observer

		return { dispatchObservers -= observer }
	}

	/**
	 * Notifies [observer] on every invocation attempt before availability is checked.
	 *
	 * @param Function observer Receives the requested command, which may still be refused.
	 * @return Function Cleanup that unregisters [observer].
	 */
	fun observeRequest(observer: (Command) -> Unit): () -> Unit {
		requestObservers += observer

		return { requestObservers -= observer }
	}

	private companion object {
		/** Where a family lists a command that sits in none of its sections: ahead of every section. */
		const val UNSECTIONED = -1
	}
}