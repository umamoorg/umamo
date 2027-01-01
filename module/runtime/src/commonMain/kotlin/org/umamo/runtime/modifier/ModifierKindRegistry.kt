package org.umamo.runtime.modifier

import kotlin.concurrent.Volatile

/**
 * Registry of available [ModifierKind] implementations.  Mutate on a single thread; [kinds] is safe to read from any
 * thread.
 */
class ModifierKindRegistry {
	/**
	 * Registered kinds keyed by id, preserving first-registration order.  Each mutation replaces the entire map so
	 * readers retain a consistent snapshot.
	 */
	@Volatile
	var kinds: Map<ModifierKindId, ModifierKind> = emptyMap()
		private set

	/** Active registration handle for each id in [kinds]. */
	private val registrationById = HashMap<ModifierKindId, KindRegistration>()

	/** Registered change listeners, replaced on each mutation to allow unregistration during notification. */
	private var listeners: List<ListenerRegistration> = emptyList()

	/**
	 * Registers [kind], replacing any existing kind with the same id.
	 *
	 * @param ModifierKind kind The modifier kind to register.
	 * @return ModifierRegistration Handle that removes only this registration.
	 * @throws IllegalArgumentException When the id lacks a namespace, setting names collide, or a setting's default
	 *                                  is outside its allowed domain.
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
	 * Registers [onChange] to be invoked on the mutating thread after each change to [kinds].
	 *
	 * @param Function onChange Callback invoked after [kinds] has been updated.
	 * @return ModifierRegistration Handle that unregisters [onChange].
	 */
	fun addListener(onChange: () -> Unit): ModifierRegistration {
		val registration = ListenerRegistration(onChange)
		listeners = listeners + registration

		return registration
	}

	/**
	 * Atomically replaces [kinds] with [changed] and notifies all listeners.
	 *
	 * @param Map<ModifierKindId, ModifierKind> changed The updated map of kinds.
	 */
	private fun replaceKinds(changed: Map<ModifierKindId, ModifierKind>) {
		kinds = changed

		for (listener in listeners) {
			listener.onChange()
		}
	}

	/**
	 * Registration handle returned by [register].
	 *
	 * @property ModifierKindId kindId The id registered by this handle.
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
	 * Registration handle returned by [addListener].
	 *
	 * @property Function onChange The registered listener callback.
	 */
	private inner class ListenerRegistration(val onChange: () -> Unit) : ModifierRegistration {
		override fun dispose() {
			listeners = listeners - this
		}
	}
}

/** Handle for a registered modifier kind or listener, removed via [dispose]. */
fun interface ModifierRegistration {
	/**
	 * Removes the registration.  Safe to call multiple times or after replacement by a newer registration.
	 */
	fun dispose()
}