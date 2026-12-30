package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.eval.withDefaultLattices
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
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
 * Default forms through the MOC3 export: the file has none, so they change no byte of it, and the report names the
 * objects whose own is lost in one notice.
 */
class Moc3DefaultFormExportTest {
	private val turn = ParameterId("Turn")
	private val partId = PartId("Part1")
	private val positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
	private val depth = LatticeDepth.PerPoint(floatArrayOf(0f, 0f, 0f, 3f))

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

	private fun namesReported(puppet: PuppetModel): List<ExportNotice> = Moc3Export.toMocDocument(puppet, MocVersion.V50).report.notices

	/** The default-form notices of the rig with depth on every key of its warp and [defaultLattice] as its default form. */
	private fun deepenedNames(defaultLattice: WarpLatticeForm): List<ExportNotice> {
		val rig = puppet(defaultLattice = defaultLattice)
		val deepened = rig.deformers.map { deformer -> (deformer as Deformer.Warp).let { warp -> warp.copy(geometryGrid = warp.geometryGrid!!.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(cell.form.controlPoints, depth)) }) }) } }

		return namesReported(rig.copy(deformers = deepened)).filter { notice -> notice is ExportNotice.UnsupportedChange && notice.reason is ExportNoticeReason.DefaultFormsDropped }
	}

	private fun lost(vararg names: String): List<ExportNotice> = listOf(ExportNotice.UnsupportedChange(ExportEntityCategory.Document, null, ExportNoticeReason.DefaultFormsDropped(names.toList())))

	@Test
	fun defaultFormsChangeNoByteOfTheFile() {
		val bytesOf = { puppet: PuppetModel -> Moc3.write(Moc3Export.toMocDocument(puppet, MocVersion.V50).document) }

		assertContentEquals(bytesOf(puppet()), bytesOf(puppet(floatArrayOf(5f, 5f, 6f, 5f, 5f, 6f), lattice(9f))))
	}

	@Test
	fun onlyAFormAnImportWouldNotMakeAgainIsReported() {
		assertEquals(emptyList(), namesReported(puppet()))
		assertEquals(emptyList(), namesReported(puppet().withDefaultLattices()), "the lattice at the default pose")
		assertEquals(emptyList(), namesReported(puppet(floatArrayOf(0f, 0f, 1.000001f, 0f, 0f, 1f), lattice(0.100001f))), "a rounding error apart")
		assertEquals(lost("Cheek"), namesReported(puppet(floatArrayOf(0f, 0f, 1.1f, 0f, 0f, 1f))))
		assertEquals(lost("Face"), namesReported(puppet(defaultLattice = lattice(0f))), "a key away from the default pose is not what an import takes")
		assertEquals(lost("Face"), namesReported(puppet(defaultLattice = WarpLatticeForm(lattice(0.1f).controlPoints, depth))), "depth counts")
		assertEquals(emptyList(), deepenedNames(WarpLatticeForm(lattice(0.1f).controlPoints)), "a flat one comes back from a file that holds the lattice flattened")
		assertEquals(emptyList(), deepenedNames(WarpLatticeForm(lattice(0.1f).controlPoints, depth)), "one as deep as the lattice shown is lost with its depth, which has a notice of its own")
		assertEquals(lost("Face", "Cheek"), namesReported(puppet(FloatArray(6), lattice(0f))), "one notice, warps first")
	}
}