package org.umamo.runtime.modifier

import org.umamo.runtime.modifier.ModifierSetting.Choice
import org.umamo.runtime.modifier.ModifierSetting.Decimal
import org.umamo.runtime.modifier.ModifierSetting.Toggle
import org.umamo.runtime.modifier.ModifierSetting.Whole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests what each type of setting reads from stored values, whatever those are. */
class ModifierSettingTest {
	private val levels = Whole("levels", default = 2, range = 1..4)
	private val amount = Decimal("amount", default = 0.5, range = 0.0..1.0)
	private val smooth = Toggle("smooth", default = true)
	private val axis = Choice("axis", default = "x", options = listOf("x", "z"))

	/** What [setting] reads when [stored] is stored under its name. */
	private fun <TValue : Any> read(setting: ModifierSetting<TValue>, stored: ModifierValue): TValue = setting.readFrom(mapOf(setting.name to stored))

	/** One stored value of each type. */
	private val oneOfEach = listOf(ModifierValue.Number(1.0), ModifierValue.Toggle(false), ModifierValue.Text("z"), ModifierValue.Unknown("[1]"))

	@Test
	fun aStoredValueIsRead() {
		assertEquals(3, read(levels, ModifierValue.Number(3.0)))
		assertEquals(0.25, read(amount, ModifierValue.Number(0.25)))
		assertEquals(false, read(smooth, ModifierValue.Toggle(false)))
		assertEquals("z", read(axis, ModifierValue.Text("z")))
	}

	@Test
	fun aMissingValueReadsAsTheDefault() {
		val settingsOfAnother = mapOf("other" to ModifierValue.Number(4.0))

		for (setting in listOf(levels, amount, smooth, axis)) {
			assertEquals(setting.default, setting.readFrom(emptyMap()), setting.name)
			assertEquals(setting.default, setting.readFrom(settingsOfAnother), setting.name)
		}
	}

	@Test
	fun aValueOfAnotherTypeReadsAsTheDefault() {
		val typeOf = mapOf(levels to ModifierValue.Number::class, amount to ModifierValue.Number::class, smooth to ModifierValue.Toggle::class, axis to ModifierValue.Text::class)

		for ((setting, type) in typeOf) {
			for (stored in oneOfEach.filterNot { value -> type.isInstance(value) }) {
				assertEquals(setting.default, read(setting, stored), "${setting.name} from $stored")
			}
		}
	}

	@Test
	fun aNumberOutOfRangeReadsAsTheNearestAllowedOne() {
		assertEquals(1, read(levels, ModifierValue.Number(-7.0)))
		assertEquals(4, read(levels, ModifierValue.Number(1e18)))
		assertEquals(0.0, read(amount, ModifierValue.Number(-0.01)))
		assertEquals(1.0, read(amount, ModifierValue.Number(3.0)))
	}

	@Test
	fun aWholeNumberIsRounded() {
		assertEquals(3, read(levels, ModifierValue.Number(2.6)))
		assertEquals(2, read(levels, ModifierValue.Number(2.4)))
	}

	@Test
	fun aNumberThatIsNotFiniteReadsAsTheDefault() {
		for (stored in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
			assertEquals(levels.default, read(levels, ModifierValue.Number(stored)), "$stored")
			assertEquals(amount.default, read(amount, ModifierValue.Number(stored)), "$stored")
		}
	}

	@Test
	fun anUnknownOptionReadsAsTheDefault() {
		assertEquals("x", read(axis, ModifierValue.Text("y")))
	}

	@Test
	fun aNumberWithNoRangeIsReadAsItIs() {
		assertEquals(-900_000, read(Whole("offset", default = 0), ModifierValue.Number(-900_000.0)))
		assertEquals(1e200, read(Decimal("scale", default = 1.0), ModifierValue.Number(1e200)))
	}

	@Test
	fun aDefaultHasToBeAllowed() {
		for (setting in listOf(levels, amount, smooth, axis)) {
			assertTrue(setting.allowsDefault, setting.name)
		}

		assertFalse(levels.copy(default = 5).allowsDefault)
		assertFalse(levels.copy(range = 4..1).allowsDefault, "a range with nothing in it")
		assertFalse(amount.copy(default = Double.NaN).allowsDefault)
		assertFalse(axis.copy(default = "y").allowsDefault)
	}
}