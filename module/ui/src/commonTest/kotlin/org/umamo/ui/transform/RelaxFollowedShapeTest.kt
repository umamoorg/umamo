package org.umamo.ui.transform

import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.atlasPixelOf
import org.umamo.ui.assertArrayNear
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HEAD
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TIP
import org.umamo.ui.viewport.viewport2d.latticeRigModel
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBoneChain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Which shape Relax's Geometry method follows for a mesh with a layer, with a page, or with no art, and for a lattice. */
class RelaxFollowedShapeTest {
	private val tileId = AtlasTileId("art")

	/** Where the rig's art is cut out of a layer 100 px wide and 40 px high, y down. */
	private val cutOut = floatArrayOf(10f, 5f, 90f, 0f, 100f, 40f, 0f, 30f)

	/** The same points with y flipped to measure upward from [height]. */
	private fun upward(points: FloatArray, height: Float): FloatArray = FloatArray(points.size) { slot -> if (slot % 2 == 0) points[slot] else height - points[slot] }

	/** The rig with its art sampling [uvs], over [atlas]. */
	private fun rigWith(uvs: FloatArray, atlas: PuppetAtlas): PuppetModel {
		val rig = latticeRigModel()

		return rig.copy(
			atlas = atlas,
			drawables = rig.drawables.map { drawable -> drawable.copy(mesh = assertNotNull(drawable.mesh).withUvs(uvs), atlasTileId = tileId.takeUnless { atlas.isEmpty }) },
		)
	}

	/** What the rig's art follows at rest. */
	private fun followedByTheArt(model: PuppetModel, textures: PuppetTextures?): FloatArray? = relaxFollowedShape(model, assertNotNull(captureDrawableWorld(model, emptyMap(), LATTICE_RIG_ART)), ElementEditStage.Rest, textures)

	/** One page of [width] by [height] px under the rig's art. */
	private fun pageOf(width: Int, height: Int): PuppetTextures = PuppetTextures(listOf(DecodedImage(ByteArray(0), width, height)), mapOf(LATTICE_RIG_ART.raw to 0), premultipliedAlpha = false)

	/** Unwraps a rotated and scaled atlas placement back to the layer's own coordinates. */
	@Test
	fun aMeshFollowsItsUvsOverItsLayer() {
		val placement = AtlasPlacement(pageIndex = 0, positionX = 80f, positionY = 20f, rotationDegrees = 30f, scaleX = 2f, scaleY = 1f)
		val onPage = FloatArray(8) { slot -> atlasPixelOf(placement, cutOut[slot / 2 * 2], cutOut[slot / 2 * 2 + 1])[slot % 2] / if (slot % 2 == 0) 512f else 256f }
		val atlas = PuppetAtlas(listOf(AtlasPage(512, 256)), listOf(AtlasTile(tileId, "art", 100, 40, placement)))

		assertArrayNear(upward(cutOut, 40f), assertNotNull(followedByTheArt(rigWith(onPage, atlas), pageOf(512, 256))), 1e-2f, "placed on a page")

		val overLayer = FloatArray(8) { slot -> cutOut[slot] / if (slot % 2 == 0) 100f else 40f }
		val unplaced = PuppetAtlas(tiles = listOf(AtlasTile(tileId, "art", 100, 40)), storedUvsAddressPages = false)
		assertArrayNear(upward(cutOut, 40f), assertNotNull(followedByTheArt(rigWith(overLayer, unplaced), textures = null)), 1e-2f, "on no page")
	}

	@Test
	fun aMeshWithoutALayerFollowsItsUvsOverItsPage() {
		val uvs = FloatArray(8) { slot -> cutOut[slot] / if (slot % 2 == 0) 400f else 100f }

		assertArrayNear(upward(cutOut, 100f), assertNotNull(followedByTheArt(rigWith(uvs, PuppetAtlas.Empty), pageOf(400, 100))), 1e-2f, "a page of 400 by 100 px")
	}

	/** Follows the mesh's default form transformed by its parent deformer. */
	@Test
	fun aMeshWithoutArtFollowsItsDefaultForm() {
		val rig = latticeRigModel()
		val default = floatArrayOf(0.1f, 0.1f, 0.9f, 0.2f, 0.7f, 0.8f, 0.2f, 0.6f)
		val withBase = { base: FloatArray, defaultForm: FloatArray ->
			rig.copy(
				drawables =
					rig.drawables.map { drawable ->
						val mesh = assertNotNull(drawable.mesh)
						drawable.copy(parentDeformerId = LATTICE_RIG_BODY, mesh = DrawableMesh(mesh.positions, base, mesh.uvs, mesh.indices, mesh.looseEdges, defaultForm))
					},
			)
		}
		val atDefault = assertNotNull(captureDrawableWorld(withBase(default, default), emptyMap(), LATTICE_RIG_ART)).world
		val reshaped = withBase(floatArrayOf(0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f), default)

		assertArrayNear(atDefault, assertNotNull(followedByTheArt(reshaped, textures = null)), 1e-3f, "in a warp")
	}

	/** Follows the lattice's default form evaluated inside its parent deformer, preserving the parent's pending edits. */
	@Test
	fun aLatticeFollowsItsDefaultFormWhereItIsDrawn() {
		val default = WarpLatticeForm(floatArrayOf(0.1f, 0.2f, 0.9f, 0.1f, 0.3f, 0.7f, 0.6f, 0.9f))
		val rig = latticeRigModel()

		/** The rig with the head warp changed by [change]. */
		fun withHead(change: (Deformer.Warp) -> Deformer.Warp): PuppetModel = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == LATTICE_RIG_HEAD) change(deformer) else deformer })

		val model = withHead { head -> head.copy(defaultLattice = default) }
		val atDefault = withHead { head -> head.copy(geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), default)))) }
		val bodyPending = DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_BODY to WarpLatticeForm(floatArrayOf(0f, 0f, 40f, 10f, -10f, 40f, 50f, 60f))))
		val headPending = DeformerFormOverrides(lattices = mapOf(LATTICE_RIG_HEAD to WarpLatticeForm(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))))
		val pose = mapOf(LATTICE_RIG_PARAMETER to 0.5f)

		for ((name, stages) in mapOf(
			"at rest" to (ElementEditStage.Rest to ElementEditStage.Rest),
			"posed" to (ElementEditStage.Posed(pose, bodyPending + headPending) to ElementEditStage.Posed(pose, bodyPending)),
		)) {
			val (edited, expected) = stages
			val followed = relaxFollowedShape(model, assertNotNull(captureLatticeWorld(model, LATTICE_RIG_HEAD, edited)), edited, textures = null)
			assertArrayNear(assertNotNull(captureLatticeWorld(atDefault, LATTICE_RIG_HEAD, expected)).world, assertNotNull(followed), 1e-3f, name)
		}
	}

	@Test
	fun aLatticeWithoutADefaultFormAndABoneFollowNothing() {
		val rig = latticeRigModel()
		assertNull(relaxFollowedShape(rig, assertNotNull(captureLatticeWorld(rig, LATTICE_RIG_HEAD)), ElementEditStage.Rest, textures = null))

		val bones = latticeRigModelWithBoneChain()
		val captured = captureBoneWorlds(bones, listOf(LATTICE_RIG_TIP))
		assertEquals(1, captured.size, "fixture: the bone is drawn")
		assertNull(relaxFollowedShape(bones, captured.first(), ElementEditStage.Rest, textures = null))
	}
}