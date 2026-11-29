package org.umamo.format.moc3.json

import org.umamo.format.moc3.Moc3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the cdi3 art-mesh display names to the specification's optional `ArtMeshes` array: read from it,
 * written under it in the specification's key order, and omitted when there is nothing to carry.
 */
class Cdi3JsonTest {
	private val specShaped =
		"""
		{
			"Version": 3,
			"Parameters": [],
			"ParameterGroups": [],
			"Parts": [{ "Id": "Part1", "Name": "Body" }],
			"ArtMeshes": [
				{ "Id": "ArtMesh1", "Name": "Arm 01" },
				{ "Id": "ArtMesh2", "Name": "腕 02" }
			],
			"CombinedParameters": [["ParamAngleX", "ParamAngleY"]]
		}
		""".trimIndent()

	@Test
	fun readsArtMeshes() {
		val displayInfo = Moc3.readCdi3(specShaped)

		assertEquals(
			listOf(DisplayArtMesh("ArtMesh1", "Arm 01"), DisplayArtMesh("ArtMesh2", "腕 02")),
			displayInfo.artMeshes,
		)
	}

	@Test
	fun writesArtMeshesBetweenPartsAndCombinedParameters() {
		val written = Moc3.writeCdi3(Moc3.readCdi3(specShaped))
		val partsAt = written.indexOf("\"Parts\"")
		val artMeshesAt = written.indexOf("\"ArtMeshes\"")
		val combinedAt = written.indexOf("\"CombinedParameters\"")

		assertTrue(partsAt in 0 until artMeshesAt, "ArtMeshes follows Parts:\n$written")
		assertTrue(artMeshesAt < combinedAt, "ArtMeshes precedes CombinedParameters:\n$written")
		assertFalse("\"Drawables\"" in written, "the retired key is never written:\n$written")
	}

	@Test
	fun omitsArtMeshesWhenAbsent() {
		val written =
			Moc3.writeCdi3(
				Cdi3Json(version = 3, parameters = emptyList(), parameterGroups = emptyList(), parts = emptyList()),
			)

		assertFalse("\"ArtMeshes\"" in written, "no key without names:\n$written")
	}

	@Test
	fun ignoresTheRetiredDrawablesKey() {
		val retired =
			"""
			{
				"Version": 3,
				"Parameters": [],
				"ParameterGroups": [],
				"Parts": [],
				"Drawables": [{ "Id": "ArtMesh1", "Name": "Arm 01" }]
			}
			""".trimIndent()

		assertNull(Moc3.readCdi3(retired).artMeshes, "Drawables is not an alias of ArtMeshes")
	}
}