package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Verifies default forms through the MOC3 export; since the file has none, they change no byte of it and raise no notice.
 */
class Moc3DefaultFormExportTest {
	private val turn = ParameterId("Turn")
	private val partId = PartId("Part1")
	private val positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)

	/** A 1x1 lattice moved right by [right]. */
	private fun lattice(right: Float): WarpLatticeForm = WarpLatticeForm(floatArrayOf(right, 0f, right + 1f, 0f, right, 1f, right + 1f, 1f))

	/**
	 * A triangle and a warp keyed around the default pose, which is halfway between its keys.
	 *
	 * @param FloatArray       defaultPositions The triangle's default form.
	 * @param WarpLatticeForm? defaultLattice   The warp's, or null for none.
	 * @return PuppetModel The rig.
	 */
	private fun puppet(defaultPositions: FloatArray = positions, defaultLattice: WarpLatticeForm? = null): PuppetModel {
		val drawable =
			Drawable(
				id = DrawableId("ArtMesh1"),
				name = "Cheek",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				texturePage = 0,
				mesh = DrawableMesh(positions, positions, positions.copyOf(), intArrayOf(0, 1, 2), defaultPositions = defaultPositions),
				geometryGrid = null,
			)
		val warp =
			Deformer.Warp(
				id = DeformerId("Warp1"),
				name = "Face",
				parent = null,
				partId = partId,
				rows = 1,
				columns = 1,
				isQuadTransform = true,
				geometryGrid = KeyformGrid(listOf(KeyformAxis(turn, floatArrayOf(-1f, 1f))), listOf(KeyformCell(intArrayOf(0), lattice(0f)), KeyformCell(intArrayOf(1), lattice(0.2f)))),
				defaultLattice = defaultLattice,
			)

		return PuppetModel(
			parameters = listOf(Parameter(turn, turn.raw, min = -1f, max = 1f, default = 0f)),
			parts = listOf(Part(id = partId, name = "Part1", children = listOf(OrgChild.Drawable(drawable.id)))),
			deformers = listOf(warp),
			drawables = listOf(drawable),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 100f,
		)
	}

	@Test
	fun defaultFormsChangeNoByteOfTheFileAndAreNotReported() {
		val exportOf = { puppet: PuppetModel -> Moc3Export.toMocDocument(puppet, MocVersion.V50) }
		val withOwnDefaults = exportOf(puppet(floatArrayOf(5f, 5f, 6f, 5f, 5f, 6f), lattice(9f)))

		assertContentEquals(Moc3.write(exportOf(puppet()).document), Moc3.write(withOwnDefaults.document))
		assertEquals(emptyList(), withOwnDefaults.report.notices)
	}
}