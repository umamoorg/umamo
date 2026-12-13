package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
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
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A drawable's bone weights through the CMO3 export: CMO3 has no weights, so the export writes the drawable as its
 * plain mesh and says so in one notice naming it, whether the skin was added on a retained graph or the drawable was
 * created by a fresh conversion.  Both exports are kept under build/skin for the shape gate.
 */
class Cmo3SkinExportTest {
	private val exportDirectory = File("build/skin")
	private val drawableId = DrawableId("ArtMesh1")
	private val boneId = DeformerId("Bone")

	/** The mesh, a quad over the 8 px canvas. */
	private val base = floatArrayOf(1f, 1f, 7f, 1f, 7f, 7f, 1f, 7f)

	/** Two of the quad's corners weighted to the bone. */
	private val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(2, 3), floatArrayOf(1f, 0.5f), floatArrayOf(3f, 3f, -3f, 3f))))

	/** The one notice a CMO3 export of the skinned drawable raises. */
	private val skinNotice: ExportNotice = ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinNotExported(listOf("Tail")))

	private fun puppet(drawableSkin: SkinBinding?): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers =
				listOf(
					Deformer.Rotation(
						id = boneId,
						name = boneId.raw,
						parent = null,
						partId = null,
						baseAngle = 0f,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(4f, 4f, 0f, 1f)))),
						length = 4f,
					),
				),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "Tail",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(base.copyOf(), floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), intArrayOf(0, 1, 2, 0, 2, 3)),
						geometryGrid = null,
						skin = drawableSkin,
					),
				),
			rootChildren = listOf(OrgChild.Drawable(drawableId)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			worldOriginX = 4f,
			worldOriginZ = -4f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	private fun converted(model: PuppetModel): Cmo3Conversion.Result {
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))

		return Cmo3Conversion.freshCmo3(
			puppet = model,
			pages = listOf(Cmo3PageImage(page, 8, 8)),
			pageIndexByDrawableId = mapOf(drawableId.raw to 0),
			modelName = "skin",
			nowMillis = 0L,
			obfuscateKey = 0,
		)
	}

	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> = CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content.decodeToString().lines()

	private fun importOf(cmo3Bytes: ByteArray): PuppetModel = Cmo3Import.fromModelSource(assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root))

	private fun keep(cmo3Bytes: ByteArray, name: String) {
		exportDirectory.mkdirs()
		File(exportDirectory, "${name}ExportTest.cmo3").writeBytes(cmo3Bytes)
	}

	/** A skin added on a retained graph raises the one notice and writes main.xml exactly as it was read. */
	@Test
	fun aSkinAddedOnARetainedGraphRaisesOneNoticeAndLeavesTheGraph() {
		val sourceBytes = Cmo3.write(converted(puppet(null)).model)
		val cmo3 = Cmo3.read(sourceBytes)
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val edited = imported.copy(drawables = imported.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(skin = skin) else drawable })

		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)
		keep(written, "SkinOnRetainedGraph")

		assertEquals(listOf(skinNotice), report.notices)
		assertEquals(mainXmlLines(sourceBytes), mainXmlLines(written), "a skin writes nothing into the graph")
	}

	/** A fresh conversion writes the skinned drawable as its unskinned twin's mesh and raises the same one notice. */
	@Test
	fun aFreshConversionOfASkinnedDrawableWritesItsPlainMeshAndRaisesTheNotice() {
		val plain = converted(puppet(null))
		val skinned = converted(puppet(skin))
		val skinnedBytes = Cmo3.write(skinned.model)
		keep(skinnedBytes, "SkinFreshConversion")
		val reopenedPlain = importOf(Cmo3.write(plain.model)).drawables.single { drawable -> drawable.id == drawableId }
		val reopened = importOf(skinnedBytes).drawables.single { drawable -> drawable.id == drawableId }
		val reopenedMesh = assertNotNull(reopened.mesh)
		val plainMesh = assertNotNull(reopenedPlain.mesh)

		assertTrue(skinNotice !in plain.report.notices, "an unskinned drawable raises none")
		assertEquals(plain.report.notices + skinNotice, skinned.report.notices, "the skin adds its one notice and no other")
		// Two conversions mint their own guids, so the twins are compared as they reopen.
		assertContentEquals(base, reopenedMesh.positions, "the drawable keeps its mesh")
		assertContentEquals(plainMesh.localPositions, reopenedMesh.localPositions)
		assertContentEquals(plainMesh.indices, reopenedMesh.indices)
		assertEquals(reopenedPlain.parentDeformerId, reopened.parentDeformerId, "under the parent its unskinned twin has")
		assertNull(reopened.skin, "and reopens with no skin")
	}
}