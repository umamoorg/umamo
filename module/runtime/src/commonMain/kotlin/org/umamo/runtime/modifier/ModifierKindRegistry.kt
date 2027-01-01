package org.umamo.runtime.modifier

import kotlin.concurrent.Volatile

/**
 * The modifier kinds that are available.  Register and withdraw on one thread; [kinds] can be read from any.
 */
class ModifierKindRegistry {
	/**
	 * The registered kinds by id, in the order their ids were first registered.  Each change replaces the whole map, so
	 * a caller that keeps the one it read is not affected by a later change.
	 */
	@Volatile
	var kinds: Map<ModifierKindId, ModifierKind> = emptyMap()
		private set

	/** The registration behind each kind in [kinds]. */
	private val registrationById = HashMap<ModifierKindId, KindRegistration>()

	/** The listeners, replaced whole so that one can be withdrawn while they are being called. */
	private var listeners: List<ListenerRegistration> = emptyList()

	/**
	 * Registers [kind], replacing a kind registered under the same id.
	 *
	 * @param ModifierKind kind The kind.
	 * @return ModifierRegistration The handle that withdraws this registration alone.
	 * @throws IllegalArgumentException When the id has no namespace, two settings share a name, or a setting does not
	 *                                  allow its own default.
	 */
	fun register(kind: ModifierKind): ModifierRegistration {
		require(kind.id.raw.substringBefore('.', "").isNotBlank() && kind.id.raw.substringAfter('.').isNotBlank()) {
			"modifier kind id \"${kind.id.raw}\" has no namespace, as in \"umamo.subdivide\""
		}

		val settingNames = HashSet<String>()

		for (setting in kind.settings) {
			require(settingNames.add(setting.name)) { "modifier kind ${kind.id.raw} has two settings named \"${setting.name}\"" }
			require(setting.allowsDefault) { "modifier kind ${kind.id.raw} setting \"${setting.name}\" does not allow its default, ${setting.default}" }
		}

		val registration = KindRegistration(kind.id)
		registrationById[kind.id] = registration
		replaceKinds(kinds + (kind.id to kind))

		return registration
	}

	/**
	 * Calls [onChange] after each change to [kinds], on the thread that made it.
	 *
	 * @param Function onChange Called with the change already in [kinds].
	 * @return ModifierRegistration The handle that stops the calls.
	 */
	fun addListener(onChange: () -> Unit): ModifierRegistration {
		val registration = ListenerRegistration(onChange)
		listeners = listeners + registration

		return registration
	}

	/**
	 * Puts [changed] in place of [kinds] and tells the listeners.
	 *
	 * @param Map<ModifierKindId, ModifierKind> changed The kinds after the change.
	 */
	private fun replaceKinds(changed: Map<ModifierKindId, ModifierKind>) {
		kinds = changed

		for (listener in listeners) {
			listener.onChange()
		}
	}

	/**
	 * One call of [register].
	 *
	 * @property ModifierKindId kindId The id it registered a kind under.
	 */
	private inner class KindRegistration(val kindId: ModifierKindId) : ModifierRegistration {
		override fun dispose() {
			if (registrationById[kindId] === this) {
				registrationById.remove(kindId)
				replaceKinds(kinds - kindId)
			}
		}
	}

	/**
	 * One call of [addListener].
	 *
	 * @property Function onChange The listener.
	 */
	private inner class ListenerRegistration(val onChange: () -> Unit) : ModifierRegistration {
		override fun dispose() {
			listeners = listeners - this
		}
	}
}

/** A registered modifier kind or listener, withdrawn by [dispose]. */
fun interface ModifierRegistration {
	/**
	 * Withdraws what was registered.  Withdrawing twice, or after a newer registration replaced it, does nothing.
	 */
	fun dispose()
}