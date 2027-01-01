package org.umamo.render.gl

import org.umamo.format.raster.RasterImage
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse

/**
 * Tests that meshes with more vertices than the GPU's max texture edge follow their keyforms and blend shapes.
 *
 * Each case renders the same two quads twice: as an 8-vertex mesh, and as the first and last four vertices of a
 * mesh exceeding the limit, whose interior vertices are unreferenced and carry large offsets that would push a
 * quad off-screen if misindexed.  Skips without a GL context.
 */
class DenseMeshRenderTest {
	private val viewportSize = 64
	private val keyed = ParameterId("Keyed")
	private val blended = ParameterId("Blended")
	private val denseId = DrawableId("dense")
	private val anchorId = DrawableId("anchor")
	private val quadPositions = floatArrayOf(-28f, -28f, -12f, -28f, -28f, -12f, -12f, -12f, 4f, 4f, 20f, 4f, 4f, 20f, 20f, 20f)
	private val poses = listOf(mapOf(keyed to 1f), mapOf(blended to 1f), mapOf(keyed to 0.5f, blended to 0.5f))

	@Test
	fun aMeshPastTheTextureLimitFollowsItsKeyformsAndBlendShapes() {
		requireHeadlessGl("[dense-mesh]")
		assertDenseMatchesSmall(glued = false)
	}

	/** Glued meshes deform into the position store through a separate program that reads the same delta offsets. */
	@Test
	fun aGluedMeshPastTheTextureLimitFollowsItsKeyformsAndBlendShapes() {
		requireHeadlessGl("[dense-mesh]")
		assertDenseMatchesSmall(glued = true)
	}

	/**
	 * Renders both meshes at every pose and compares the frames.
	 *
	 * @param Boolean glued Whether the mesh is glued to an anchor.
	 */
	private fun assertDenseMatchesSmall(glued: Boolean) {
		val device = GlRenderDevice()
		val small = rendererOf(model(vertexCount = 8, glued), device)
		val dense = rendererOf(model(vertexCount = device.maxTextureSize() + 7, glued), device)
		val rest = render(device, small, emptyMap())

		assertContentEquals(rest.rgba, render(device, dense, emptyMap()).rgba, "the two draw alike at rest")

		for (pose in poses) {
			val expected = render(device, small, pose)

			assertFalse(expected.rgba.contentEquals(rest.rgba), "$pose moves the quads, so the comparison below is not vacuous")
			assertContentEquals(expected.rgba, render(device, dense, pose).rgba, "the dense mesh follows $pose")
		}
	}

	private fun rendererOf(model: PuppetModel, device: GlRenderDevice): PuppetRenderer =
		PuppetRenderer(model, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device).also { renderer ->
			renderer.initGl()
			renderer.setCamera(ViewportCamera(0f, 0f, 1f))
		}

	private fun render(device: GlRenderDevice, renderer: PuppetRenderer, pose: Map<ParameterId, Float>): RasterImage {
		renderer.setPose(pose)
		val target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true))
		renderer.render(target, viewportSize, viewportSize)
		val image = device.readPixels(target)
		device.destroyRenderTarget(target)

		return image
	}

	/** Builds per-component offsets: [firstQuad] for the first four vertices, [lastQuad] for the last four, and [between] for the rest. */
	private fun offsets(vertexCount: Int, firstQuad: Float, lastQuad: Float, between: Float): FloatArray =
		FloatArray(vertexCount * 2) { component ->
			when {
				component < 8 -> firstQuad
				component >= vertexCount * 2 - 8 -> lastQuad
				else -> between
			}
		}

	private fun model(vertexCount: Int, glued: Boolean): PuppetModel {
		val positions = FloatArray(vertexCount * 2)
		quadPositions.copyInto(positions, destinationOffset = 0, startIndex = 0, endIndex = 8)
		quadPositions.copyInto(positions, destinationOffset = positions.size - 8, startIndex = 8, endIndex = 16)
		val last = vertexCount - 4
		val dense =
			Drawable(
				id = denseId,
				name = denseId.raw,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), intArrayOf(0, 1, 2, 1, 3, 2, last, last + 1, last + 2, last + 1, last + 3, last + 2)),
				geometryGrid =
					KeyformGrid(
						listOf(KeyformAxis(keyed, floatArrayOf(0f, 1f))),
						listOf(
							KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size))),
							KeyformCell(intArrayOf(1), MeshDeltaForm(offsets(vertexCount, firstQuad = 8f, lastQuad = -4f, between = 500f))),
						),
					),
				blendShapes =
					listOf(
						BlendShapeBinding(blended, floatArrayOf(0f, 1f), neutralIndex = 0, forms = listOf(null, MeshForm(offsets(vertexCount, firstQuad = -2f, lastQuad = 6f, between = 500f)))),
					),
			)
		val anchor =
			Drawable(
				id = anchorId,
				name = anchorId.raw,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(30f, 30f), FloatArray(2), IntArray(0)),
				geometryGrid = null,
			)
		val drawables = if (glued) listOf(anchor, dense) else listOf(dense)

		return PuppetModel(
			parameters = listOf(Parameter(keyed, "Keyed", 0f, 1f, 0f), Parameter(blended, "Blended", 0f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			glues = if (glued) listOf(Glue(anchorId, denseId, listOf(GluePair(0, vertexCount - 1, 0f, 1f)))) else emptyList(),
		).withDerivedRenderRoot()
	}
}