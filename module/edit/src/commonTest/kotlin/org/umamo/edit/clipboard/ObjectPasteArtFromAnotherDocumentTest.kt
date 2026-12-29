package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.withDrawablesDeleted
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.artLayerOf
import org.umamo.runtime.model.lineageRoot
import org.umamo.runtime.model.storedToArtAffineForTile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies artwork, tile, and source-file resolution when pasting from another document.  Both
 * documents share the test rig so every copied tile and source id collides with a local one.
 */
class ObjectPasteArtFromAnotherDocumentTest {
	private val rig = ClipboardTestRig
	private val armLayer = "layer-arm"
	private val maskLayer = "layer-mask"
	private val armPasted = AtlasTileId("pasted/there-arm")
	private val maskPasted = AtlasTileId("pasted/there-mask")

	private fun drawable(id: DrawableId) = SelectionTarget.Drawable(id)

	private fun row(key: String, left: Int = 10, top: Int = 20, contentHash: String? = null) =
		ArtSourceLayer(key, key.removePrefix("layer-"), "Body", left, top, 16, 16, visible = true, contentHash = contentHash)

	private fun PuppetModel.withFile(id: ArtSourceId, change: (ArtSource) -> ArtSource): PuppetModel = copy(sources = sources.map { source -> if (source.id == id) change(source) else source })

	/** Returns the rig with its arm source at [path] containing [layers]. */
	private fun documentWith(path: String?, vararg layers: ArtSourceLayer): PuppetModel = rig.model().withFile(rig.armArt) { file -> file.copy(path = path, layers = layers.toList()) }

	private val there = documentWith("/there/arm.psd", row(armLayer), row(maskLayer), row("layer-leg"))

	/** Document containing distinct files that reuse every tile and source id present in [there]. */
	private val here = documentWith("/here/arm.psd", row(armLayer), row(maskLayer))

	private fun PuppetModel.copyOf(vararg targets: SelectionTarget): ObjectCopy = assertNotNull(objectCopyOf(targets.toList()))

	private fun PuppetModel.pasted(objects: ObjectCopy, opened: PuppetModel = this): PastedObjects =
		withObjectsPasted(objects, PasteLanding.WhereCopiedFrom, CopiedFrom.AnotherDocument(opened, rig.artOf(objects))) { _, unwrapped, _ -> unwrapped }

	private fun PastedObjects.copyOf(id: DrawableId): Drawable = model.drawables.single { drawable -> drawable.id == drawableCopies.getValue(id) }

	private fun PastedObjects.tileOf(id: DrawableId): AtlasTile = model.atlas.tileById.getValue(assertNotNull(copyOf(id).atlasTileId))

	private fun PuppetModel.fileOf(tile: AtlasTile): ArtSource = sources.single { source -> source.id == assertNotNull(tile.source).sourceId }

	/** Returns this document with arm drawables and tiles removed while keeping the arm source entry. */
	private fun PuppetModel.withArmFileUnused(): PuppetModel =
		withDrawablesDeleted(setOf(rig.arm, rig.hand, rig.mask)).let { left -> left.copy(atlas = left.atlas.copy(tiles = left.atlas.tiles.filter { tile -> tile.id == rig.looseTile })) }

	/** Returns the art pixel coordinate each vertex samples, in tile pixels. */
	private fun PuppetModel.artPixelsUnder(drawable: Drawable): List<Float> {
		val tile = atlas.tileById.getValue(assertNotNull(drawable.atlasTileId))

		return applyAffine(assertNotNull(drawable.mesh).uvs, assertNotNull(atlas.storedToArtAffineForTile(tile.id))).mapIndexed { component, value -> value * if (component % 2 == 0) tile.width else tile.height }
	}

	/** Returns the source-file pixel coordinate each vertex samples, accounting for file offset. */
	private fun PuppetModel.filePixelsUnder(drawable: Drawable): List<Float> {
		val tile = atlas.tileById.getValue(assertNotNull(drawable.atlasTileId))
		val layer = assertNotNull(artLayerOf(assertNotNull(tile.source)))
		val file = fileOf(tile)

		return artPixelsUnder(drawable).mapIndexed { component, value -> value + if (component % 2 == 0) layer.left - file.offsetX else layer.top + file.offsetZ }
	}

	private fun assertNear(expected: List<Float>, actual: List<Float>) {
		assertEquals(expected.size, actual.size)
		expected.forEachIndexed { index, value -> assertEquals(value, actual[index], 1e-3f, "component $index") }
	}

	// Art absent from the target document.

	@Test
	fun aTileIdThatIsTheSameHereIsOtherArt() {
		val pinned = there.copy(atlas = there.atlas.copy(tiles = there.atlas.tiles.map { tile -> tile.copy(pinned = true) }))
		val pasted = here.pasted(pinned.copyOf(drawable(rig.arm), drawable(rig.hand), drawable(rig.mask)))

		assertEquals(armPasted, pasted.copyOf(rig.arm).atlasTileId)
		assertEquals(armPasted, pasted.copyOf(rig.hand).atlasTileId)
		assertEquals(maskPasted, pasted.copyOf(rig.mask).atlasTileId)
		assertEquals(here.atlas.tiles, pasted.model.atlas.tiles.take(3), "what was here is untouched")
		assertEquals(5, pasted.model.atlas.tiles.size)

		for (tile in pasted.model.atlas.tiles.drop(3)) {
			assertNull(tile.placement)
			assertTrue(!tile.pinned)
			assertNull(tile.replaces, "it replaced a tile of the other document")
		}

		assertEquals(listOf(armPasted, maskPasted), pasted.tilesToPack)
		assertNear(there.artPixelsUnder(there.drawables.single { drawable -> drawable.id == rig.mask }), pasted.model.artPixelsUnder(pasted.copyOf(rig.mask)))
	}

	/** Unplaced status in the source document does not apply to the target document. */
	@Test
	fun artThatWasOnNoPageIsPackedHere() {
		val unplaced = there.copy(atlas = there.atlas.copy(tiles = there.atlas.tiles.map { tile -> tile.copy(placement = null) }))

		assertEquals(listOf(armPasted), here.pasted(unplaced.copyOf(drawable(rig.arm))).tilesToPack)
	}

	@Test
	fun aSecondPasteAddsNoArt() {
		val objects = there.copyOf(drawable(rig.arm), drawable(rig.mask))
		val first = here.pasted(objects)
		val second = first.model.pasted(objects, opened = here)

		assertSame(first.model.atlas, second.model.atlas)
		assertSame(first.model.sources, second.model.sources)
		assertEquals(armPasted, second.copyOf(rig.arm).atlasTileId)
	}

	@Test
	fun aPasteAfterAReloadShowsTheReloadedArt() {
		val objects = there.copyOf(drawable(rig.arm))
		val first = here.pasted(objects)
		val tile = first.tileOf(rig.arm)
		val reloadedId = AtlasTileId("${armPasted.raw}~1")
		assertEquals(armPasted, reloadedId.lineageRoot, "probe: a reload of it keeps its lineage")
		val reloaded =
			first.model
				.copy(
					atlas = first.model.atlas.copy(tiles = first.model.atlas.tiles.map { held -> if (held.id == armPasted) tile.copy(id = reloadedId, width = 24, height = 20, replaces = armPasted) else held }),
					drawables = first.model.drawables.filter { drawable -> drawable.atlasTileId != armPasted },
				).withFile(first.model.fileOf(tile).id) { file -> file.copy(layers = file.layers.map { row -> if (row.key == armLayer) row.copy(left = 6, top = 17, width = 24, height = 20) else row }) }
		val second = reloaded.pasted(objects, opened = here)

		assertEquals(reloadedId, second.copyOf(rig.arm).atlasTileId)
		assertEquals(reloaded.atlas.tiles, second.model.atlas.tiles)
		assertNear(there.filePixelsUnder(objects.model.drawables.single()), second.model.filePixelsUnder(second.copyOf(rig.arm)))
	}

	// Source file entry.

	/** Reload imports unused source layers unless they are marked ignored. */
	@Test
	fun theArtworkFileComesWithTheLayersLeftBehindIgnored() {
		val lost = row(maskLayer).copy(present = false)
		val listing = documentWith("/there/arm.psd", row(armLayer), lost, lost.copy(key = "layer-lost"), row("layer-leg")).withFile(rig.armArt) { file -> file.copy(contentHash = "file", offsetX = 3, offsetZ = -4) }
		val pasted = here.pasted(listing.copyOf(drawable(rig.arm), drawable(rig.mask)))
		val added = pasted.model.sources.drop(here.sources.size).single()

		assertEquals(listing.sources.first().copy(id = added.id, layers = listOf(row(armLayer), lost, row("layer-leg").copy(ignored = true))), added)
		assertEquals(SourceLayerRef(added.id, armLayer, stableKey = true), pasted.tileOf(rig.arm).source)
		assertEquals(SourceLayerRef(added.id, maskLayer, stableKey = true), pasted.tileOf(rig.mask).source)
		here.sources.forEachIndexed { index, source -> assertSame(source, pasted.model.sources[index]) }
	}

	@Test
	fun anEntryTakesNoIdThatIsOrWasInTheFile() {
		val opened = here.copy(sources = here.sources + ArtSource(ArtSourceId("art-0"), "gone.psd", null, "psd"))
		val listing = here.withFile(rig.looseArt) { file -> file.copy(id = ArtSourceId("art-1")) }
		val pasted = listing.pasted(there.copyOf(drawable(rig.arm), drawable(rig.loose)), opened)

		assertEquals(listOf(rig.armArt, ArtSourceId("art-1"), ArtSourceId("art-2"), ArtSourceId("art-3")), pasted.model.sources.map { source -> source.id })
	}

	/** Without a source entry, reload cannot locate the art and export of an opened file cannot repack the atlas. */
	@Test
	fun artFromNoFileIsListedWhereItsDrawablesHaveIt() {
		val mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(14f, 24f, 22f, 24f, 14f, 32f), floatArrayOf(0.0625f, 0.0625f, 0.1875f, 0.0625f, 0.0625f, 0.1875f), intArrayOf(0, 1, 2))
		val unlisted = SourceLayerRef(rig.armArt, "layer-unlisted", stableKey = true)

		for (source in listOf(null, unlisted, unlisted.copy(sourceId = ArtSourceId("unlisted")))) {
			val fromNowhere =
				there.copy(
					atlas = there.atlas.copy(tiles = there.atlas.tiles.map { tile -> if (tile.id == rig.armTile) tile.copy(name = "Arm", source = source) else tile }),
					drawables = there.drawables.map { drawable -> if (drawable.id == rig.hand) drawable.copy(mesh = mesh) else drawable },
				)
			val pasted = here.pasted(fromNowhere.copyOf(drawable(rig.hand)))
			val entry = pasted.model.sources.drop(here.sources.size).single()

			assertEquals(listOf(ArtSourceLayer("name:Arm", "Arm", "", 10, 20, 16, 16, visible = true, contentHash = "there-arm")), entry.layers, "bound to $source")
			assertNull(entry.path)
			assertEquals(SourceLayerRef(entry.id, "name:Arm", stableKey = false), pasted.tileOf(rig.hand).source)
		}
	}

	// Art already present in the target document.

	/** Documents place the file at different offsets, and the layer has moved within the file. */
	@Test
	fun theSameLayerOfTheSameFileIsThisDocumentsArt() {
		val placed = here.withFile(rig.armArt) { file -> file.copy(path = "/there/arm.psd", offsetX = 100, offsetZ = -50, layers = listOf(row(armLayer, left = 112, top = 75))) }
		val pasted = placed.pasted(there.copyOf(drawable(rig.arm)))

		assertEquals(rig.armTile, pasted.copyOf(rig.arm).atlasTileId)
		assertSame(placed.atlas, pasted.model.atlas)
		assertSame(placed.sources, pasted.model.sources)
		assertEquals(emptyList(), pasted.tilesToPack)
		assertNear(there.filePixelsUnder(there.drawables.single { drawable -> drawable.id == rig.arm }), pasted.model.filePixelsUnder(pasted.copyOf(rig.arm)))
	}

	@Test
	fun aFileIsTheSameByItsPathOrByItsContent() {
		/** Returns the tile id assigned to the pasted arm for the given source path/hash pairs. */
		fun tileFor(thereFile: Pair<String?, String?>, hereFile: Pair<String?, String?>): AtlasTileId? {
			val copied = there.withFile(rig.armArt) { file -> file.copy(path = thereFile.first, contentHash = thereFile.second) }
			val document = here.withFile(rig.armArt) { file -> file.copy(path = hereFile.first, contentHash = hereFile.second) }

			return document.pasted(copied.copyOf(drawable(rig.arm))).copyOf(rig.arm).atlasTileId
		}

		assertEquals(rig.armTile, tileFor("/a.psd" to "one", "/a.psd" to "two"), "saved since")
		assertEquals(rig.armTile, tileFor("/a.psd" to "one", "/b.psd" to "one"), "moved or copied")
		assertEquals(armPasted, tileFor("/a.psd" to "one", "/b.psd" to "two"))
		assertEquals(armPasted, tileFor(null to null, null to null), "nothing says so")
	}

	@Test
	fun anotherLayerOfTheSameFileIsOtherArt() {
		val document =
			here.withFile(rig.armArt) { file -> file.copy(path = "/there/arm.psd", layers = listOf(row("layer-leg"))) }.let { model ->
				model.copy(atlas = model.atlas.copy(tiles = model.atlas.tiles.map { tile -> if (tile.id == rig.armTile) tile.copy(source = SourceLayerRef(rig.armArt, "layer-leg", stableKey = true)) else tile }))
			}

		assertEquals(armPasted, document.pasted(there.copyOf(drawable(rig.arm))).copyOf(rig.arm).atlasTileId)
	}

	/** Local art stays unplaced when the copied art was also unplaced. */
	@Test
	fun thisDocumentsArtIsPackedOnlyForArtThatWasOnAPage() {
		fun PuppetModel.placedAt(placement: AtlasPlacement?): PuppetModel = copy(atlas = atlas.copy(tiles = atlas.tiles.map { tile -> tile.copy(placement = placement) }))
		val sameFile = here.withFile(rig.armArt) { file -> file.copy(path = "/there/arm.psd") }.placedAt(null)

		assertEquals(listOf(rig.armTile), sameFile.pasted(there.copyOf(drawable(rig.arm), drawable(rig.hand))).tilesToPack)
		assertEquals(emptyList(), sameFile.pasted(there.placedAt(null).copyOf(drawable(rig.arm))).tilesToPack)
	}

	// Unused layer listed by the target document.

	/** Returns whether the pasted arm reuses the listed layer rather than creating a new source entry. */
	private fun bindsToListedLayer(document: PuppetModel, opened: PuppetModel = document): Boolean {
		val pasted = document.withArmFileUnused().pasted(there.copyOf(drawable(rig.arm)), opened)
		assertEquals(armPasted, pasted.copyOf(rig.arm).atlasTileId, "probe: the art is added")

		return pasted.tileOf(rig.arm).source?.sourceId == rig.armArt
	}

	@Test
	fun aListedLayerIsUsedWhenItIsTheSameArt() {
		assertTrue(bindsToListedLayer(documentWith("/there/arm.psd", row(armLayer, contentHash = "there-arm"))))
		assertTrue(bindsToListedLayer(documentWith("/there/arm.psd", row(armLayer, left = 110, top = 70, contentHash = "there-arm")).withFile(rig.armArt) { file -> file.copy(offsetX = 100, offsetZ = -50) }), "the file is somewhere else here")

		assertTrue(!bindsToListedLayer(documentWith("/there/arm.psd", row(armLayer, contentHash = "other"))), "other pixels")
		assertTrue(!bindsToListedLayer(documentWith("/there/arm.psd", row(armLayer, left = 11, contentHash = "there-arm"))), "it has moved in the file")
		assertTrue(!bindsToListedLayer(documentWith("/there/arm.psd", row(armLayer, contentHash = "there-arm").copy(width = 17))), "another size")
		assertTrue(!bindsToListedLayer(documentWith("/there/arm.psd", row(armLayer, contentHash = "there-arm").copy(present = false))), "the file lost it")
		assertTrue(!bindsToListedLayer(documentWith("/elsewhere/arm.psd", row(armLayer, contentHash = "there-arm"))), "another file")
	}

	/** Export writes pixels from the opened file for such a layer, which may differ from the pasted art. */
	@Test
	fun aLayerWithNoWordOnItsPixelsIsUsedOnlyInAnEntryOfThisSession() {
		val document = documentWith("/there/arm.psd", row(armLayer))

		assertTrue(!bindsToListedLayer(document))
		assertTrue(bindsToListedLayer(document, opened = document.copy(sources = emptyList())))
	}

	/** Multiple layers pasted sequentially from one file share a single source entry. */
	@Test
	fun aSecondPieceOfAFileJoinsTheEntryOfTheFirst() {
		val first = here.pasted(there.copyOf(drawable(rig.arm)))
		val second = first.model.pasted(there.copyOf(drawable(rig.mask)), opened = here)
		val entry = second.model.fileOf(second.tileOf(rig.mask))

		assertEquals(first.model.sources.size, second.model.sources.size)
		assertEquals(assertNotNull(first.tileOf(rig.arm).source).sourceId, entry.id)
		assertEquals(listOf(armLayer to false, maskLayer to false, "layer-leg" to true), entry.layers.map { row -> row.key to row.ignored })
	}
}