package org.umamo.interop.art

import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.lineageRoot
import kotlin.test.Test
import kotlin.test.assertEquals

/** Pins what the id of a pasted tile is made from: whatever tells its art from any other. */
class PastedTileIdTest {
	private val tile = AtlasTile(AtlasTileId("art-0/lyid:1~2"), "Arm", 4, 8)
	private val file = ArtSource(ArtSourceId("art-0"), "arm.psd", "/art/arm.psd", "psd")

	@Test
	fun theSameArtHasTheSameId() {
		val id = pastedTileId(tile, file, "pixels")

		assertEquals(id, pastedTileId(tile.copy(name = "Renamed", pinned = true), file.copy(id = ArtSourceId("art-3"), contentHash = "saved since", offsetX = 9), "pixels"))
		assertEquals(id, id.lineageRoot, "it starts a lineage of its own")
	}

	@Test
	fun artThatDiffersInAnyWayHasAnother() {
		val ids =
			listOf(
				pastedTileId(tile, file, "pixels"),
				pastedTileId(tile, file, "other pixels"),
				pastedTileId(tile.copy(width = 8, height = 4), file, "pixels"),
				pastedTileId(tile.copy(id = AtlasTileId("art-0/lyid:2")), file, "pixels"),
				pastedTileId(tile, file.copy(path = "/art/leg.psd"), "pixels"),
				pastedTileId(tile, null, "pixels"),
			)

		assertEquals(ids.size, ids.toSet().size)
	}
}