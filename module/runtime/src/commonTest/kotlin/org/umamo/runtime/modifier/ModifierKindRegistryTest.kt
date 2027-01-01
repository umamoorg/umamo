package org.umamo.runtime.modifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** Tests [ModifierKindRegistry] registration, disposal, validation, and listener notifications. */
class ModifierKindRegistryTest {
	private val registry = ModifierKindRegistry()

	/** Creates a no-op [ModifierKind] for [ModifierOwnerKind.Drawable]. */
	private fun kind(id: String, vararg settings: ModifierSetting<*>): ModifierKind =
		ModifierKind(ModifierKindId(id), setOf(ModifierOwnerKind.Drawable), settings.toList()) { input -> ModifierResult.Modified(input.geometry) }

	/** Returns the raw ids of currently registered kinds, in registration order. */
	private fun registeredIds(): List<String> = registry.kinds.keys.map { id -> id.raw }

	@Test
	fun aKindIsThereUntilItIsWithdrawn() {
		val first = kind("test.first")
		val registration = registry.register(first)
		registry.register(kind("test.second"))

		assertSame(first, registry.kinds[first.id])
		assertEquals(listOf("test.first", "test.second"), registeredIds())

		registration.dispose()

		assertEquals(listOf("test.second"), registeredIds())
	}

	@Test
	fun registeringAnIdAgainReplacesItsKind() {
		registry.register(kind("test.first"))
		registry.register(kind("test.second"))
		val replacement = kind("test.first")
		registry.register(replacement)

		assertSame(replacement, registry.kinds[replacement.id])
		assertEquals(listOf("test.first", "test.second"), registeredIds(), "the replacement keeps the place")
	}

	@Test
	fun aReplacedRegistrationWithdrawsNothing() {
		val shared = kind("test.first")
		val replaced = registry.register(shared)
		val current = registry.register(shared)

		replaced.dispose()
		assertSame(shared, registry.kinds[shared.id], "the same kind registered twice is two registrations")

		current.dispose()
		assertEquals(emptyList(), registeredIds())
	}

	@Test
	fun withdrawingTwiceLeavesALaterRegistrationAlone() {
		val registration = registry.register(kind("test.first"))
		registration.dispose()
		registration.dispose()
		val later = kind("test.first")
		registry.register(later)
		registration.dispose()

		assertSame(later, registry.kinds[later.id])
	}

	@Test
	fun theKindsReadBeforeAChangeStayAsTheyWere() {
		val registration = registry.register(kind("test.first"))
		val before = registry.kinds
		registration.dispose()
		registry.register(kind("test.second"))

		assertEquals(listOf("test.first"), before.keys.map { id -> id.raw })
	}

	@Test
	fun aListenerHearsEachChangeOnce() {
		val heard = mutableListOf<List<String>>()
		val listener = registry.addListener { heard.add(registeredIds()) }
		val first = registry.register(kind("test.first"))
		val second = registry.register(kind("test.first"))
		first.dispose()
		second.dispose()
		second.dispose()

		assertEquals(listOf(listOf("test.first"), listOf("test.first"), emptyList()), heard, "a handle that withdraws nothing is not a change")

		listener.dispose()
		registry.register(kind("test.second"))

		assertEquals(3, heard.size, "a withdrawn listener hears nothing more")
	}

	@Test
	fun aListenerCanWithdrawItselfWhileItIsCalled() {
		val calls = mutableListOf<String>()
		var once: ModifierRegistration? = null
		once =
			registry.addListener {
				calls.add("once")
				once?.dispose()
			}
		registry.addListener { calls.add("always") }
		registry.register(kind("test.first"))
		registry.register(kind("test.second"))

		assertEquals(listOf("once", "always", "always"), calls)
	}

	@Test
	fun aKindWithAMistakeInItIsRefused() {
		var changes = 0
		registry.addListener { changes++ }
		val mistakes =
			mapOf(
				"no namespace" to kind("subdivide"),
				"an empty namespace" to kind(".subdivide"),
				"an empty name" to kind("umamo."),
				"two settings of one name" to kind("test.kind", ModifierSetting.Whole("levels", 1), ModifierSetting.Toggle("levels", true)),
				"a default out of range" to kind("test.kind", ModifierSetting.Whole("levels", default = 9, range = 1..4)),
				"a default that is no option" to kind("test.kind", ModifierSetting.Choice("axis", default = "y", options = listOf("x", "z"))),
			)

		for ((mistake, kind) in mistakes) {
			assertFailsWith<IllegalArgumentException>(mistake) { registry.register(kind) }
		}

		assertEquals(emptyList(), registeredIds())
		assertEquals(0, changes)
	}
}