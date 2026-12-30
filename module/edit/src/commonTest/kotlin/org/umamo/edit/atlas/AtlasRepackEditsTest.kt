package org.umamo.edit.atlas

import org.umamo.edit.EditorSession
import org.umamo.edit.change.DocumentChange
import org.umamo.runtime.model.AtlasComposition
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableLayerBinding
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.invertAffine
import org.umamo.runtime.model.layerUvAffineOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies atomic whole-atlas repack edits: UV re-derivation against new page dimensions, reference
 * preservation for unchanged mappings, single-step undo, and validation of malformed inputs.
 */
class AtlasRepackEditsTest {
	private val tileAId = AtlasTileId("tileA")
	private val tileBId = AtlasTileId("tileB")

	private fun placement(pageIndex: Int, x: Float, y: Float): AtlasPlacement =
		AtlasPlacement(pageIndex, x, y, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f)

	private fun meshedDrawable(id: String, tileId: AtlasTileId, uvs: FloatArray): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 1f, 1f), uvs, intArrayOf(0, 0, 0)),
			geometryGrid = null,
			atlasTileId = tileId,
		)

	private fun packedModel(atlas: PuppetAtlas, drawables: List<Drawable>): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = emptyList(),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 200f,
			worldOriginX = 50f,
			worldOriginZ = 100f,
			atlas = atlas,
		)

	/**
	 * Computes page-addressed stored UVs for a tile placement using the inverse of the runtime affine.
	 *
	 * @param FloatArray      artUvs   UVs in the tile's own frame.
	 * @param AtlasTileId     tileId   Tile id.
	 * @param AtlasPlacement? placed   Tile placement on the page.
	 * @param AtlasPage       page     Target page.
	 * @param Int             tileSide Square tile side length in pixels.
	 * @return FloatArray Page-addressed stored UVs.
	 */
	private fun storedUvsAt(
		artUvs: FloatArray,
		tileId: AtlasTileId,
		placed: AtlasPlacement?,
		page: AtlasPage,
		tileSide: Int,
	): FloatArray {
		val binding = DrawableLayerBinding(tileId.raw, placed, page.width, page.height)
		val storedToArt = assertNotNull(layerUvAffineOf(binding, tileSide, tileSide))

		return applyAffine(artUvs, assertNotNull(invertAffine(storedToArt)))
	}

	private fun assertUvsClose(expected: FloatArray, actual: FloatArray, message: String) {
		assertEquals(expected.size, actual.size, message)

		for (componentIndex in expected.indices) {
			assertTrue(
				abs(expected[componentIndex] - actual[componentIndex]) < 1e-5f,
				"$message: component $componentIndex expected ${expected[componentIndex]}, was ${actual[componentIndex]}",
			)
		}
	}

	@Test
	fun repackInstallsPagesAndPlacementsAndKeepsEveryVertexOnItsArtPixel() {
		val oldPage = AtlasPage(64, 64)
		val newPage = AtlasPage(128, 128)
		val oldA = placement(0, 4f, 4f)
		val oldB = placement(0, 40f, 40f)
		val atlas =
			PuppetAtlas(
				pages = listOf(oldPage),
				tiles = listOf(AtlasTile(tileAId, "A", 16, 16, oldA), AtlasTile(tileBId, "B", 16, 16, oldB)),
			)
		val artUvsA = floatArrayOf(0.25f, 0.5f, 0.75f, 0.125f)
		val artUvsB = floatArrayOf(0f, 0f, 1f, 1f)
		val base =
			packedModel(
				atlas,
				listOf(
					meshedDrawable("dA", tileAId, storedUvsAt(artUvsA, tileAId, oldA, oldPage, 16)),
					meshedDrawable("dB", tileBId, storedUvsAt(artUvsB, tileBId, oldB, oldPage, 16)),
				),
			)
		val newA = placement(0, 100f, 8f)
		val newB = placement(0, 8f, 100f)

		val repacked = base.withAtlasRepack(listOf(newPage), mapOf(tileAId to newA, tileBId to newB))

		assertEquals(listOf(newPage), repacked.atlas.pages, "the page inventory was replaced")
		assertEquals(newA, repacked.atlas.tiles[0].placement)
		assertEquals(newB, repacked.atlas.tiles[1].placement)
		assertUvsClose(
			storedUvsAt(artUvsA, tileAId, newA, newPage, 16),
			repacked.drawables[0].mesh!!.uvs,
			"tile A's drawable still addresses the same art pixels at the new spot",
		)
		assertUvsClose(
			storedUvsAt(artUvsB, tileBId, newB, newPage, 16),
			repacked.drawables[1].mesh!!.uvs,
			"tile B's drawable still addresses the same art pixels at the new spot",
		)
		assertSame(
			base.drawables[0].mesh!!.positions,
			repacked.drawables[0].mesh!!.positions,
			"moving art on a page never moves the mesh",
		)
	}

	@Test
	fun repackRederivesAgainstTheNewPageDimensionsNotTheOld() {
		// Only the page grows; a per-tile edit reading the old 64px page size would skip renormalizing.
		val samePlacement = placement(0, 4f, 4f)
		val atlas =
			PuppetAtlas(
				pages = listOf(AtlasPage(64, 64)),
				tiles = listOf(AtlasTile(tileAId, "A", 16, 16, samePlacement)),
			)
		val artUvs = floatArrayOf(0.5f, 0.5f)
		val base =
			packedModel(
				atlas,
				listOf(meshedDrawable("dA", tileAId, storedUvsAt(artUvs, tileAId, samePlacement, AtlasPage(64, 64), 16))),
			)

		val repacked = base.withAtlasRepack(listOf(AtlasPage(128, 128)), mapOf(tileAId to samePlacement))

		assertUvsClose(
			storedUvsAt(artUvs, tileAId, samePlacement, AtlasPage(128, 128), 16),
			repacked.drawables.single().mesh!!.uvs,
			"the coordinates renormalized against the new page size",
		)
	}

	@Test
	fun anUnchangedMappingPassesItsCoordinateArraysThroughByReference() {
		val oldPage = AtlasPage(64, 64)
		val stayA = placement(0, 4f, 4f)
		val oldB = placement(0, 40f, 40f)
		val atlas =
			PuppetAtlas(
				pages = listOf(oldPage),
				tiles = listOf(AtlasTile(tileAId, "A", 16, 16, stayA), AtlasTile(tileBId, "B", 16, 16, oldB)),
			)
		val base =
			packedModel(
				atlas,
				listOf(
					meshedDrawable("dA", tileAId, floatArrayOf(0.1f, 0.1f)),
					meshedDrawable("dB", tileBId, floatArrayOf(0.7f, 0.7f)),
				),
			)

		val repacked = base.withAtlasRepack(listOf(oldPage), mapOf(tileAId to stayA, tileBId to placement(0, 8f, 40f)))

		assertSame(base.drawables[0].mesh, repacked.drawables[0].mesh, "an unmoved tile's drawable is untouched")
		assertFalse(
			base.drawables[1].mesh!!.uvs.contentEquals(repacked.drawables[1].mesh!!.uvs),
			"the moved tile's drawable re-derived",
		)

		val unchanged = base.withAtlasRepack(listOf(oldPage), mapOf(tileAId to stayA, tileBId to oldB))
		assertSame(base, unchanged, "restating the atlas exactly is a no-op")
	}

	@Test
	fun anUnpackedTileLowersItsArtFrameCoordinatesOntoThePage() {
		val page = AtlasPage(64, 64)
		val atlas =
			PuppetAtlas(
				pages = listOf(page),
				tiles = listOf(AtlasTile(tileAId, "A", 16, 16, placement = null)),
			)
		// Unpacked art stores its coordinates in the tile's own frame.
		val artUvs = floatArrayOf(0.25f, 0.5f)
		val base = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, artUvs.copyOf())))
		val placed = placement(0, 32f, 16f)

		val repacked = base.withAtlasRepack(listOf(page), mapOf(tileAId to placed))

		assertUvsClose(
			storedUvsAt(artUvs, tileAId, placed, page, 16),
			repacked.drawables.single().mesh!!.uvs,
			"packing never-packed art lowers its coordinates onto the page",
		)
	}

	/** Before the first pack the coordinates address the art, even of a tile that sits on a page. */
	@Test
	fun aDocumentWhoseCoordinatesAddressItsArtAddressesItsPagesOncePacked() {
		val page = AtlasPage(64, 64)
		val artUvs = floatArrayOf(0.25f, 0.5f)
		val atlas = PuppetAtlas(pages = listOf(page), tiles = listOf(AtlasTile(tileAId, "A", 16, 16, placement = null), AtlasTile(tileBId, "B", 16, 16, placement(0, 0f, 0f))), storedUvsAddressPages = false)
		val base = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, artUvs.copyOf()), meshedDrawable("dB", tileBId, artUvs.copyOf())))
		val placedA = placement(0, 32f, 16f)

		val repacked = base.withAtlasRepack(listOf(page), mapOf(tileAId to placedA, tileBId to placement(0, 0f, 0f)))

		assertTrue(repacked.atlas.storedUvsAddressPages)
		assertUvsClose(storedUvsAt(artUvs, tileAId, placedA, page, 16), assertNotNull(repacked.drawables[0].mesh).uvs, "art that had no place")
		assertUvsClose(storedUvsAt(artUvs, tileBId, placement(0, 0f, 0f), page, 16), assertNotNull(repacked.drawables[1].mesh).uvs, "art that stayed where it was")
	}

	/** Nothing was packed, so the coordinates still address the art and stay as they are. */
	@Test
	fun theSameAtlasInstalledAgainLeavesArtAddressedCoordinatesAlone() {
		val atlas = PuppetAtlas(pages = listOf(AtlasPage(64, 64)), tiles = listOf(AtlasTile(tileAId, "A", 16, 16, placement(0, 32f, 16f))), storedUvsAddressPages = false)
		val base = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, floatArrayOf(0.25f, 0.5f))))

		val placed = base.withPlacementsOf(atlas)

		assertFalse(placed.atlas.storedUvsAddressPages)
		assertSame(base.drawables.single(), placed.drawables.single())
	}

	/** A model sharing the same tiles can adopt an atlas pack produced for another model. */
	@Test
	fun anotherModelOverTheSameTilesTakesAPackAsItIs() {
		val page = AtlasPage(64, 64)
		val atlas = PuppetAtlas(pages = listOf(page), tiles = listOf(AtlasTile(tileAId, "A", 16, 16, placement(0, 0f, 0f)), AtlasTile(tileBId, "B", 16, 16, placement = null)))
		val first = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, floatArrayOf(0.1f, 0.2f)), meshedDrawable("dB", tileBId, floatArrayOf(0.25f, 0.5f))))
		val second = first.copy(drawables = first.drawables.map { drawable -> drawable.copy(name = "second ${drawable.name}") })
		val packed = first.withAtlasRepack(listOf(AtlasPage(128, 64)), mapOf(tileAId to placement(0, 40f, 8f), tileBId to placement(0, 80f, 8f)), AtlasComposition(extrude = 4))

		val placed = second.withPlacementsOf(packed.atlas)

		assertSame(packed.atlas, placed.atlas)
		assertEquals(second.drawables.map { drawable -> drawable.name }, placed.drawables.map { drawable -> drawable.name })

		for ((expected, actual) in packed.drawables.zip(placed.drawables)) {
			assertContentEquals(assertNotNull(expected.mesh).uvs, assertNotNull(actual.mesh).uvs)
		}

		val equalAtlas = packed.copy(atlas = packed.atlas.copy())
		assertSame(packed.atlas, equalAtlas.withPlacementsOf(packed.atlas).atlas, "one that is placed the same already takes the instance")
	}

	@Test
	fun aPinnedTileThePackLeavesOutLosesItsPin() {
		val page = AtlasPage(64, 64)
		val atlas =
			PuppetAtlas(
				pages = listOf(page),
				tiles =
					listOf(
						AtlasTile(tileAId, "A", 16, 16, placement = placement(0, 0f, 0f), pinned = true),
						AtlasTile(tileBId, "B", 16, 16, placement = placement(0, 32f, 0f), pinned = true),
					),
			)
		val base = packedModel(atlas, emptyList())

		val repacked = base.withAtlasRepack(listOf(page), mapOf(tileAId to placement(0, 0f, 0f), tileBId to null))

		assertTrue(repacked.atlas.tileById.getValue(tileAId).pinned, "a pinned tile the pack keeps stays pinned")
		assertFalse(repacked.atlas.tileById.getValue(tileBId).pinned, "a tile without a placement is never pinned")
	}

	@Test
	fun sessionCommitIsOneUndoStepUnderItsOwnLabel() {
		val oldPage = AtlasPage(64, 64)
		val oldA = placement(0, 4f, 4f)
		val atlas = PuppetAtlas(pages = listOf(oldPage), tiles = listOf(AtlasTile(tileAId, "A", 16, 16, oldA)))
		val base = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, floatArrayOf(0.2f, 0.3f))))
		val session = EditorSession(base)
		val storedBefore = session.model.value.drawables.single().mesh!!.uvs.copyOf()

		session.commitAtlasRepack(listOf(AtlasPage(128, 128)), mapOf(tileAId to placement(0, 60f, 60f)))
		assertEquals(listOf(AtlasPage(128, 128)), session.model.value.atlas.pages)
		assertTrue(session.dirty.value, "a repack is document content, so it dirties")
		assertEquals("change.document.atlasRepack", DocumentChange.RepackAtlas(1, 1).labelKey)

		session.undo()
		assertEquals(listOf(oldPage), session.model.value.atlas.pages, "one undo restores the whole repack")
		assertContentEquals(storedBefore, session.model.value.drawables.single().mesh!!.uvs)
		assertFalse(session.dirty.value, "undo restores the saved model instance")

		// Restating the current state commits nothing.
		session.commitAtlasRepack(listOf(oldPage), mapOf(tileAId to oldA))
		assertFalse(session.canUndo.value)
	}

	@Test
	fun theCompositionLandsOnTheAtlasAndRidesUndo() {
		val oldPage = AtlasPage(64, 64)
		val oldA = placement(0, 4f, 4f)
		val atlas = PuppetAtlas(pages = listOf(oldPage), tiles = listOf(AtlasTile(tileAId, "A", 16, 16, oldA)))
		val base = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, floatArrayOf(0.2f, 0.3f))))
		val session = EditorSession(base)
		val policy = AtlasComposition(alphaThreshold = 64, extrude = 0)

		session.commitAtlasRepack(listOf(AtlasPage(128, 128)), mapOf(tileAId to placement(0, 60f, 60f)), policy)
		assertEquals(policy, session.model.value.atlas.composition, "the pack's policy is recorded beside its placements")

		session.undo()
		assertEquals(AtlasComposition.Default, session.model.value.atlas.composition, "undo restores the policy the earlier pages derive under")

		// A repack that names no policy keeps the atlas's current one, and a policy change alone is a change.
		val repacked = session.model.value.withAtlasRepack(listOf(AtlasPage(128, 128)), mapOf(tileAId to placement(0, 60f, 60f)))
		assertEquals(AtlasComposition.Default, repacked.atlas.composition)
		val recomposed = repacked.withAtlasRepack(repacked.atlas.pages, mapOf(tileAId to placement(0, 60f, 60f)), policy)
		assertEquals(policy, recomposed.atlas.composition, "the same placements under a new policy still produce a new atlas")
	}

	@Test
	fun malformedInputThrowsInsteadOfHalfApplying() {
		val page = AtlasPage(64, 64)
		val atlas =
			PuppetAtlas(
				pages = listOf(page),
				tiles = listOf(AtlasTile(tileAId, "A", 16, 16, placement(0, 4f, 4f))),
			)
		val base = packedModel(atlas, listOf(meshedDrawable("dA", tileAId, floatArrayOf(0.2f, 0.3f))))

		assertFailsWith<IllegalArgumentException>("a repack must restate every tile") {
			base.withAtlasRepack(listOf(page), emptyMap())
		}
		assertFailsWith<IllegalArgumentException>("a placement must name a page the repack ships") {
			base.withAtlasRepack(listOf(page), mapOf(tileAId to placement(3, 4f, 4f)))
		}

		// A bound tile whose old mapping cannot invert has no expressible re-derivation.
		val degenerate =
			base.copy(
				atlas =
					atlas.copy(
						tiles = listOf(AtlasTile(tileAId, "A", 16, 16, AtlasPlacement(0, 4f, 4f, 0f, 0f, 0f))),
					),
			)
		assertFailsWith<IllegalArgumentException>("a bound tile with a degenerate mapping is refused") {
			degenerate.withAtlasRepack(listOf(page), mapOf(tileAId to placement(0, 8f, 8f)))
		}
	}
}