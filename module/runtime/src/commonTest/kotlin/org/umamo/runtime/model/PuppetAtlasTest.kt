package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests how a drawable resolves to its source art tile, whether it reads a packed page or the art
 * directly, and which page dimensions its mapping uses.
 *
 * The packed-versus-direct decision depends on [PuppetAtlas.storedUvsAddressPages] and whether the
 * tile has a placement, never on the display mode or importing format.
 */
class PuppetAtlasTest {
	private fun drawable(rawId: String, tileId: String? = null): Drawable =
		Drawable(
			id = DrawableId(rawId),
			name = rawId,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = null,
			geometryGrid = null,
			atlasTileId = tileId?.let { raw -> AtlasTileId(raw) },
		)

	private fun modelOf(atlas: PuppetAtlas, fromSourceLayers: Boolean = false, vararg drawables: Drawable): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables.toList(),
			rootChildren = drawables.map { entry -> OrgChild.Drawable(entry.id) },
			rootPartId = null,
			rendersFromSourceLayers = fromSourceLayers,
			atlas = atlas,
		)

	private fun packedTile(rawId: String, pageIndex: Int = 0): AtlasTile =
		AtlasTile(
			id = AtlasTileId(rawId),
			name = "Art",
			width = 8,
			height = 16,
			placement = AtlasPlacement(pageIndex, 4f, 6f, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f),
		)

	private fun unpackedTile(rawId: String): AtlasTile = AtlasTile(AtlasTileId(rawId), "Art", 8, 16)

	@Test
	fun aPackedTileInAtlasModeCarriesItsPlacementAndItsPageSize() {
		val model =
			modelOf(
				PuppetAtlas(pages = listOf(AtlasPage(64, 32)), tiles = listOf(packedTile("t0"))),
				drawables = arrayOf(drawable("a", "t0")),
			)

		val binding = assertNotNull(model.atlasBindingFor(model.drawables.single()))
		assertEquals("t0", binding.layerKey)
		assertNotNull(binding.placement, "a packed tile in atlas mode reads its page")
		assertEquals(64, binding.pageWidth)
		assertEquals(32, binding.pageHeight)
	}

	@Test
	fun aTileThatWasNeverPackedIsReadDirectly() {
		val model =
			modelOf(
				PuppetAtlas(pages = listOf(AtlasPage(64, 32)), tiles = listOf(unpackedTile("t0"))),
				drawables = arrayOf(drawable("a", "t0")),
			)

		val binding = assertNotNull(model.atlasBindingFor(model.drawables.single()))
		assertNull(binding.placement, "art that was never packed is sampled where it lies")
		assertTrue(
			layerUvAffineOf(binding, 8, 16).contentEquals(identityAffine()),
			"so its stored coordinates already address it and the mapping is the identity",
		)
	}

	/**
	 * Stored coordinate space is a property of the file, so toggling source-layer display must not
	 * reinterpret packed coordinates as layer-space coordinates.
	 */
	@Test
	fun theDisplayModeDoesNotReinterpretStoredCoordinates() {
		val atlas = PuppetAtlas(pages = listOf(AtlasPage(64, 32)), tiles = listOf(packedTile("t0")))
		val showingAtlas = modelOf(atlas, fromSourceLayers = false, drawables = arrayOf(drawable("a", "t0")))
		val showingArtwork = showingAtlas.copy(rendersFromSourceLayers = true)

		assertEquals(
			showingAtlas.atlasBindingFor(showingAtlas.drawables.single()),
			showingArtwork.atlasBindingFor(showingArtwork.drawables.single()),
			"the mapping is the same either way - only which texture is sampled differs",
		)
		assertNotNull(
			showingArtwork.atlasBindingFor(showingArtwork.drawables.single())?.placement,
			"packed art keeps its placement while the artwork is displayed",
		)
	}

	/**
	 * A document saved sampling its per-layer rasters already stores layer-space UVs, so its mapping
	 * is the identity even when a packed atlas is present.
	 */
	@Test
	fun aDocumentWhoseCoordinatesAddressTheArtMapsThroughTheIdentity() {
		val model =
			modelOf(
				PuppetAtlas(
					pages = listOf(AtlasPage(64, 32)),
					tiles = listOf(packedTile("t0")),
					storedUvsAddressPages = false,
				),
				drawables = arrayOf(drawable("a", "t0")),
			)

		val binding = assertNotNull(model.atlasBindingFor(model.drawables.single()))
		assertNull(binding.placement, "the coordinates already address the art, so recovery is the identity")
	}

	@Test
	fun aDrawableWithNoTileHasNoBinding() {
		val model =
			modelOf(PuppetAtlas(tiles = listOf(unpackedTile("t0"))), drawables = arrayOf(drawable("a")))

		assertNull(model.atlasBindingFor(model.drawables.single()), "no tile means no source-art view")
	}

	@Test
	fun aPlacementNamingAMissingPageResolvesToNothingRatherThanTheIdentity() {
		// Broken wiring must fail to resolve rather than returning an identity mapping in the wrong frame.
		val model =
			modelOf(
				PuppetAtlas(pages = emptyList(), tiles = listOf(packedTile("t0", pageIndex = 3))),
				drawables = arrayOf(drawable("a", "t0")),
			)

		assertNull(model.atlasBindingFor(model.drawables.single()))
	}

	@Test
	fun anUnknownTileIdResolvesToNothing() {
		val model = modelOf(PuppetAtlas(tiles = listOf(unpackedTile("t0"))), drawables = arrayOf(drawable("a", "gone")))

		assertNull(model.atlasBindingFor(model.drawables.single()))
		assertNull(model.atlasBindingForTile(AtlasTileId("gone")))
	}

	@Test
	fun everyDrawableOverOneTileSharesItsBinding() {
		val model =
			modelOf(
				PuppetAtlas(pages = listOf(AtlasPage(64, 32)), tiles = listOf(packedTile("t0"))),
				drawables = arrayOf(drawable("a", "t0"), drawable("b", "t0")),
			)

		val first = assertNotNull(model.atlasBindingFor(model.drawables[0]))
		val second = assertNotNull(model.atlasBindingFor(model.drawables[1]))
		assertEquals(first, second, "the placement belongs to the art, so its users cannot disagree")
		assertEquals(first, model.atlasBindingForTile(AtlasTileId("t0")), "and the tile answers the same alone")
	}

	@Test
	fun theTileInverseNamesEveryDrawableInDocumentOrder() {
		val model =
			modelOf(
				PuppetAtlas(tiles = listOf(unpackedTile("t0"), unpackedTile("t1"))),
				drawables = arrayOf(drawable("a", "t0"), drawable("b", "t1"), drawable("c", "t0"), drawable("d")),
			)

		assertEquals(
			mapOf(
				AtlasTileId("t0") to listOf(DrawableId("a"), DrawableId("c")),
				AtlasTileId("t1") to listOf(DrawableId("b")),
			),
			model.drawableIdsByAtlasTile(),
			"a drawable with no tile is absent, and the rest keep document order",
		)
	}

	@Test
	fun anEmptyAtlasReportsEmpty() {
		assertTrue(PuppetAtlas.Empty.isEmpty)
		assertTrue(PuppetAtlas(pages = listOf(AtlasPage(1, 1))).isEmpty.not(), "a page alone is still an atlas")
	}

	/**
	 * A tile keeps its source binding across placement edits, and a model with no linked art has no sources.
	 */
	@Test
	fun aTileKeepsItsSourceBindingThroughAPlacementChange() {
		val source = SourceLayerRef(ArtSourceId("art-0"), layerKey = "lyid:7", stableKey = true)
		val tile = unpackedTile("t0").copy(source = source)
		val placed = tile.copy(placement = AtlasPlacement(0, 1f, 2f, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f))

		assertEquals(source, placed.source, "the binding is what the tile IS, not where it packs")
		assertNull(unpackedTile("t1").source, "a tile with no retained binding has none")
		assertTrue(modelOf(PuppetAtlas.Empty).sources.isEmpty(), "a document with no linked art lists no sources")
	}

	@Test
	fun aReloadTakesTheFirstFreeRevisionOfItsLineage() {
		val root = AtlasTileId("art-0/lyid:1")
		val taken = setOf(AtlasTileId("art-0/lyid:1~1"), AtlasTileId("art-0/lyid:1~2"))

		assertEquals(AtlasTileId("art-0/lyid:1~1"), reloadTileId(root) { false })
		assertEquals(AtlasTileId("art-0/lyid:1~3"), reloadTileId(root) { candidate -> candidate in taken })
		assertEquals(AtlasTileId("art-0/lyid:1~5"), reloadTileId(AtlasTileId("art-0/lyid:1~4")) { candidate -> candidate in taken }, "a revision never goes back")
	}
}