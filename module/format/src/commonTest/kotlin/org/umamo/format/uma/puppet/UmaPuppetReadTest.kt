package org.umamo.format.uma.puppet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.umamo.format.uma.TEST_WRITER
import org.umamo.format.uma.TestEntry
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaEntryKind
import org.umamo.format.uma.UmaFormatException
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaReadFailure
import org.umamo.format.uma.UmaWriteException
import org.umamo.format.uma.manifestJson
import org.umamo.format.uma.recordJson
import org.umamo.format.uma.umaArchiveOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Verifies puppet entry decoding (UMA §4.8): schema violations fail as malformed, and unknown keys
 * are ignored by the decoder while retained in the JSON tree.
 */
class UmaPuppetReadTest {
	/**
	 * A UMA file whose puppet entry is [puppetJson].
	 *
	 * @param String puppetJson The puppet entry's JSON text.
	 * @return ByteArray The file.
	 */
	private fun fileWithPuppet(puppetJson: String): ByteArray =
		umaArchiveOf(
			manifestJson(listOf(recordJson("model/puppet.json", "puppet", required = true))),
			listOf(TestEntry("model/puppet.json", puppetJson.encodeToByteArray())),
		)

	/**
	 * Asserts that reading a puppet entry fails as malformed, and returns the detail.
	 *
	 * @param String puppetJson The puppet entry's JSON text.
	 * @param String label      What is wrong with it.
	 * @return String The failure's detail.
	 */
	private fun assertMalformed(puppetJson: String, label: String): String {
		val failure = assertFailsWith<UmaFormatException>(label) { Uma.read(fileWithPuppet(puppetJson)) }.failure

		return assertIs<UmaReadFailure.MalformedEntry>(failure, label).detail
	}

	/**
	 * Each thing the schema refuses fails the read.
	 */
	@Test
	fun schemaViolationsAreMalformed() {
		assertMalformed("""{ "parameters": [ { "id": "ParamA", "name": "A", "max": 1, "default": 0 } ] }""", "a missing required field")
		assertMalformed("""{ "drawables": [ { "id": "D", "name": "D", "blendMode": "plusDarker" } ] }""", "an unknown enum value")
		assertMalformed("""{ "parts": [ { "id": "P", "name": "P", "drawOrder": "high" } ] }""", "a wrong type")
		assertMalformed("""{ "parts": [ { "id": "P", "name": "P", "drawOrder": 500.5 } ] }""", "a fraction where an integer belongs")
		assertMalformed("""{ "canvasWidth": 1e400 }""", "a number beyond a float")
		assertMalformed("""{ "drawables": [ { "id": "D", "name": 5 } ] }""", "a number where a string belongs")
		val duplicate = assertMalformed("""{ "parts": [ { "id": "P", "name": "P" }, { "id": "P", "name": "Q" } ] }""", "a repeated id")
		assertTrue(duplicate.contains("parts[1]"), "the failure names the repeat: $duplicate")
		assertMalformed("""{ "rootChildren": [ {} ] }""", "an org reference naming nothing")
		assertMalformed("""{ "rootChildren": [ { "part": "X" }, { "part": "X" } ] }""", "a repeated org reference")
	}

	/**
	 * Keys the schema does not know decode without complaint, and the tree keeps them.
	 */
	@Test
	fun unknownKeysAreIgnoredAndKept() {
		val model = Uma.read(fileWithPuppet("""{ "canvasWidth": 800, "futureSetting": { "enabled": true }, "parts": [ { "id": "P", "name": "P", "futurePartKey": 3 } ] }"""))
		assertEquals(800f, model.puppet!!.canvasWidth)
		assertEquals(listOf(UmaPart("P", "P")), model.puppet!!.parts)
		assertEquals(JsonPrimitive(3), elementOf(model.liveContent(UmaEntryKind.Puppet)!!, "parts", "id", "P")!!["futurePartKey"])
	}

	/**
	 * A part and a drawable may share a raw id, since org references are identified by kind.
	 */
	@Test
	fun kindsKeepSharedRawIdsApart() {
		val model = Uma.read(fileWithPuppet("""{ "rootChildren": [ { "part": "Head" }, { "drawable": "Head" } ] }"""))
		assertEquals(listOf(UmaOrgRef(part = "Head"), UmaOrgRef(drawable = "Head")), model.puppet!!.rootChildren)
	}

	/**
	 * Non-finite floats are rejected on save because JSON cannot represent them.
	 */
	@Test
	fun nonFiniteValuesRefuseTheSave() {
		assertFailsWith<UmaWriteException> { UmaModel.create(TEST_WRITER).withPuppet(UmaPuppet(canvasWidth = Float.NaN)) }
		assertFailsWith<UmaWriteException> { UmaModel.create(TEST_WRITER).withPuppet(UmaPuppet(drawables = listOf(UmaDrawable("D", "D", opacity = Float.POSITIVE_INFINITY)))) }
	}

	/**
	 * Floats survive a save bit for bit, including the ones a decimal round trip is most likely to bend.
	 */
	@Test
	fun floatsRoundTripBitExact() {
		val values = listOf(-0.0f, 0.0f, Float.MIN_VALUE, 1.4e-44f, 0.1f, 1f / 3f, 16777217f, Float.MAX_VALUE, -Float.MAX_VALUE)
		val puppet = UmaPuppet(parameters = values.mapIndexed { valueIndex, value -> UmaParameter("P$valueIndex", "P", value, value, value) })
		val decoded = Uma.read(Uma.write(UmaModel.create(TEST_WRITER).withPuppet(puppet))).puppet!!.parameters!!

		for ((valueIndex, value) in values.withIndex()) {
			assertEquals(value.toRawBits(), decoded[valueIndex].default.toRawBits(), "$value survives bit for bit")
		}
	}

	/**
	 * Builds a single-part puppet JSON string with the given `modifiers` value.
	 *
	 * @param String modifiersJson Raw JSON for the `modifiers` property.
	 * @return String Puppet entry JSON.
	 */
	private fun partWith(modifiersJson: String): String = """{ "parts": [ { "id": "P", "name": "P", "modifiers": $modifiersJson } ] }"""

	/** Rejects modifiers missing required fields, using wrong field types, repeating ids, or storing invalid JSON values (UMA §4.16). */
	@Test
	fun aBrokenModifierIsMalformed() {
		assertMalformed(partWith("""[ { "type": "a.b", "name": "M" } ]"""), "no id")
		assertMalformed(partWith("""[ { "id": "m", "name": "M" } ]"""), "no type")
		assertMalformed(partWith("""[ { "id": "m", "type": "a.b" } ]"""), "no name")
		assertMalformed(partWith("""[ { "id": "m", "type": "a.b", "name": "M", "export": "no" } ]"""), "a switch that is no boolean")
		assertMalformed(partWith("""[ { "id": "m", "type": "a.b", "name": "M", "settings": [ 2 ] } ]"""), "settings that are no object")
		assertMalformed(partWith("""{ "id": "m", "type": "a.b", "name": "M" }"""), "a list that is no array")
		val repeated = assertMalformed(partWith("""[ { "id": "m", "type": "a.b", "name": "M" }, { "id": "m", "type": "c.d", "name": "N" } ]"""), "a repeated id")
		assertTrue(repeated.contains("parts[0].modifiers[1]"), "the failure names the repeat: $repeated")

		for (value in listOf("1e999", "word", "[ { \"points\": [ 0, -1e999 ] } ]")) {
			val detail = assertMalformed(partWith("""[ { "id": "m", "type": "a.b", "name": "M", "settings": { "curve": $value } } ]"""), "a setting of $value")
			assertTrue(detail.contains("parts[P].modifiers[m].settings.curve"), "the failure names the setting: $detail")
		}
	}

	/** Reads unknown modifier types, scopes modifier ids per owner, and accepts arbitrary JSON setting values. */
	@Test
	fun modifiersOfAnyTypeAreRead() {
		val modifier = """{ "id": "m", "type": "a plugin/kind", "name": "M", "viewport": false, "settings": { "color": [ 1, 0 ], "levels": 2 } }"""
		val puppet = Uma.read(fileWithPuppet("""{ "parts": [ { "id": "P", "name": "P", "modifiers": [ $modifier ] } ], "drawables": [ { "id": "D", "name": "D", "modifiers": [ $modifier ] } ] }""")).puppet!!
		val expected = listOf(UmaModifier("m", "a plugin/kind", "M", viewport = false, settings = mapOf("color" to JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(0))), "levels" to JsonPrimitive(2))))

		assertEquals(expected, puppet.parts!!.single().modifiers)
		assertEquals(expected, puppet.drawables!!.single().modifiers)
	}

	/** Rejects accessors nested at any depth inside modifier settings on both read and write across all owner kinds (UMA §4.16). */
	@Test
	fun anAccessorInASettingIsRefused() {
		// Empty slice so the accessor itself satisfies UMA §4.9.
		val accessor = """{ "buffer": "model/buffers.bin", "byteOffset": 0, "byteLength": 0, "count": 0, "componentType": "float32" }"""

		for (value in listOf(accessor, """[ { "points": $accessor } ]""")) {
			val modifiers = """[ { "id": "m", "type": "a.b", "name": "M", "settings": { "curve": $value } } ]"""
			val owners =
				mapOf(
					"parts[O]" to """{ "parts": [ { "id": "O", "name": "O", "modifiers": $modifiers } ] }""",
					"deformers[O]" to """{ "deformers": [ { "id": "O", "kind": "rotation", "name": "O", "baseAngle": 0, "length": 1, "modifiers": $modifiers } ] }""",
					"drawables[O]" to """{ "drawables": [ { "id": "O", "name": "O", "modifiers": $modifiers } ] }""",
				)

			for ((owner, puppetJson) in owners) {
				val file =
					umaArchiveOf(
						manifestJson(listOf(recordJson("model/puppet.json", "puppet", required = true))),
						listOf(TestEntry("model/puppet.json", puppetJson.encodeToByteArray()), TestEntry("model/buffers.bin", ByteArray(4))),
					)
				val failure = assertIs<UmaReadFailure.MalformedEntry>(assertFailsWith<UmaFormatException>(owner) { Uma.read(file) }.failure)

				assertTrue(failure.detail.contains("$owner.modifiers[m].settings.curve"), "the failure names the setting: ${failure.detail}")
			}

			val written = UmaPuppet(parts = listOf(UmaPart("O", "O", modifiers = listOf(UmaModifier("m", "a.b", "M", settings = mapOf("curve" to Json.parseToJsonElement(value)))))))
			assertFailsWith<UmaWriteException> { UmaModel.create(TEST_WRITER).withPuppet(written) }
		}
	}
}