package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Default forms through the CMO3 export and import: an import takes each from the shape at the default pose, and an
 * export of one that differs from it writes nothing and names the object in one notice.
 */
class Cmo3DefaultFormExportTest {
	private val square = floatArrayOf(0f, 0f, 8f, 0f, 0f, 8f, 8f, 8f)
	private val quad = floatArrayOf(8f, 0f, 8f, 8f, 0f, 8f, 0f, 0f)

	/** The one notice an export of [withOwnDefaults] raises. */
	private val notice = ExportNotice.UnsupportedChange(ExportEntityCategory.Document, null, ExportNoticeReason.DefaultFormsDropped(listOf("Face", "Cheek")))

	private fun puppet(): PuppetModel {
		val cheek =
			Drawable(
				id = DrawableId("ArtMesh1"),
				name = "Cheek",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(quad, FloatArray(quad.size) { component -> quad[component] / 8f }, intArrayOf(0, 1, 2, 0, 2, 3)),
				geometryGrid = null,
			)
		val face = Deformer.Warp(DeformerId("Warp1"), "Face", null, null, rows = 1, columns = 1, isQuadTransform = false, geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(square)))))

		return PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = listOf(face),
			drawables = listOf(cheek),
			rootChildren = listOf(OrgChild.Drawable(cheek.id)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
		)
	}

	/** This rig with a default form of its own on its mesh and its warp. */
	private fun PuppetModel.withOwnDefaults(): PuppetModel =
		copy(
			deformers = deformers.map { deformer -> (deformer as Deformer.Warp).copy(defaultLattice = WarpLatticeForm(FloatArray(8) { component -> component.toFloat() })) },
			drawables = drawables.map { drawable -> drawable.copy(mesh = drawable.mesh!!.let { mesh -> mesh.withPositions(mesh.positions, mesh.localPositions, FloatArray(mesh.localPositions.size)) }) },
		)

	/** [puppet] written to a fresh graph over one opaque page. */
	private fun freshOf(puppet: PuppetModel): Cmo3Conversion.Result {
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))

		return Cmo3Conversion.freshCmo3(puppet, listOf(Cmo3PageImage(page, 8, 8)), puppet.drawables.associate { drawable -> drawable.id.raw to 0 }, "defaults", nowMillis = 0L, obfuscateKey = 0)
	}

	private fun importOf(cmo3: Cmo3Model): PuppetModel = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))

	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> = CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content.decodeToString().lines()

	@Test
	fun anImportTakesThemFromTheDefaultPose() {
		val imported = importOf(Cmo3.read(Cmo3.write(freshOf(puppet().withOwnDefaults()).model)))
		val mesh = assertNotNull(imported.drawables.single().mesh)

		assertContentEquals(square, assertNotNull((imported.deformers.single() as Deformer.Warp).defaultLattice).controlPoints)
		assertSame(mesh.localPositions, mesh.defaultPositions)
	}

	@Test
	fun anEditOfThemAloneRaisesOneNoticeAndLeavesTheGraph() {
		val sourceBytes = Cmo3.write(freshOf(puppet()).model)
		val untouched = Cmo3.read(sourceBytes)
		val edited = Cmo3.read(sourceBytes)

		assertEquals(emptyList(), Cmo3Export.apply(importOf(untouched), untouched).notices)
		assertEquals(listOf<ExportNotice>(notice), Cmo3Export.apply(importOf(edited).withOwnDefaults(), edited).notices)
		assertEquals(mainXmlLines(sourceBytes), mainXmlLines(Cmo3.write(edited)), "a default form writes nothing into the graph")
	}

	@Test
	fun aFreshConversionNamesThemOnce() {
		val droppedIn = { result: Cmo3Conversion.Result -> result.report.notices.filter { reported -> reported is ExportNotice.UnsupportedChange && reported.reason is ExportNoticeReason.DefaultFormsDropped } }

		assertEquals(listOf<ExportNotice>(notice), droppedIn(freshOf(puppet().withOwnDefaults())))
		assertTrue(droppedIn(freshOf(puppet())).isEmpty())
	}
}