package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pins how texture coordinates move from one piece of art to the art that replaces it. */
class ArtFrameTest {
	@Test
	fun artInTheSamePlaceLeavesCoordinatesAlone() {
		val frame = ArtFrame(3, 7, 11, 13)

		assertContentEquals(identityAffine(), artUvCarryAffine(frame, frame))
	}

	/** Coordinates name the same canvas pixel over the new art, wherever that art begins and however large it is. */
	@Test
	fun coordinatesKeepTheirCanvasPixel() {
		val from = ArtFrame(left = 10, top = 20, width = 16, height = 8)
		val to = ArtFrame(left = 6, top = 26, width = 32, height = 4)
		val coordinates = floatArrayOf(0f, 0f, 0.5f, 0.25f, 1f, 1f, -0.25f, 1.5f)
		val carried = applyAffine(coordinates, artUvCarryAffine(from, to))

		for (vertex in 0 until coordinates.size / 2) {
			assertEquals(from.left + coordinates[vertex * 2] * from.width, to.left + carried[vertex * 2] * to.width, 1e-4f, "x of vertex $vertex")
			assertEquals(from.top + coordinates[vertex * 2 + 1] * from.height, to.top + carried[vertex * 2 + 1] * to.height, 1e-4f, "y of vertex $vertex")
		}
	}

	/** Two drawables cover other parts of one piece of art, and one of them was nudged by half a pixel. */
	@Test
	fun artIsPlacedWhereTheMeshesOverItHaveIt() {
		val artPixels = listOf(floatArrayOf(0f, 0f, 16f, 0f, 16f, 8f), floatArrayOf(4f, 2f, 8f, 6f))
		val nudges = listOf(0f, 0.5f)
		val meshes =
			artPixels.zip(nudges) { pixels, nudge ->
				val positions = FloatArray(pixels.size) { component -> pixels[component] + nudge + if (component % 2 == 0) -5f else 40f }
				val coordinates = FloatArray(pixels.size) { component -> pixels[component] / if (component % 2 == 0) 16f else 8f }

				positions to coordinates
			}

		assertEquals(ArtFrame(left = -5, top = 40, width = 16, height = 8), fittedArtFrame(meshes, width = 16, height = 8))
		assertEquals(ArtFrame(left = 0, top = 0, width = 16, height = 8), fittedArtFrame(emptyList(), width = 16, height = 8))
	}

	@Test
	fun aBindingNamesItsOwnFilesLayer() {
		val first = ArtSourceId("first")
		val second = ArtSourceId("second")
		val model =
			PuppetModel(
				parameters = emptyList(),
				parts = emptyList(),
				deformers = emptyList(),
				drawables = emptyList(),
				rootChildren = emptyList(),
				rootPartId = null,
				sources = listOf(sourceOf(first, left = 1), sourceOf(second, left = 2)),
			)

		assertEquals(2, model.artLayerOf(SourceLayerRef(second, "layer", stableKey = true))?.left)
		assertNull(model.artLayerOf(SourceLayerRef(second, "other", stableKey = true)))
		assertNull(model.artLayerOf(SourceLayerRef(ArtSourceId("third"), "layer", stableKey = true)))
	}

	private fun sourceOf(id: ArtSourceId, left: Int): ArtSource =
		ArtSource(id, "${id.raw}.psd", path = null, format = "psd", layers = listOf(ArtSourceLayer("layer", "Layer", "", left, 0, 8, 8, visible = true)))
}