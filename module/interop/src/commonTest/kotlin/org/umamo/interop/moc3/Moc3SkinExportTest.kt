package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * A drawable's bone weights through the MOC3 export: the file has no weights, so a skinned drawable is written byte
 * for byte as its unskinned twin is, and the report names it in one notice.
 */
class Moc3SkinExportTest {
	private val partId = PartId("Part1")
	private val boneId = DeformerId("Bone")

	/**
	 * The rig: a page-bound triangle named Tail beside an unkeyed bone, the triangle carrying [skin].
	 *
	 * @param SkinBinding? skin The triangle's skin.
	 * @return PuppetModel The rig.
	 */
	private fun puppet(skin: SkinBinding?): PuppetModel {
		val drawable =
			Drawable(
				id = DrawableId("ArtMesh1"),
				name = "Tail",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				texturePage = 0,
				mesh = DrawableMesh.withLocalEqualToCanvas(positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), indices = intArrayOf(0, 1, 2)),
				geometryGrid = null,
				skin = skin,
			)
		val bone =
			Deformer.Rotation(
				id = boneId,
				name = "Bone",
				parent = null,
				partId = partId,
				baseAngle = 0f,
				geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))),
			)

		return PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(id = partId, name = "Part1", children = listOf(OrgChild.Drawable(drawable.id)))),
			deformers = listOf(bone),
			drawables = listOf(drawable),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 100f,
		)
	}

	/** The skinned rig's file is its unskinned twin's byte for byte, and only the skinned one raises the notice. */
	@Test
	fun aSkinnedDrawableIsWrittenAsItsPlainMeshWithOneNotice() {
		val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(1, 2), floatArrayOf(1f, 0.5f), floatArrayOf(1f, 0f, 0f, 1f))))
		val plain = Moc3Export.toMocDocument(puppet(null), MocVersion.V50)
		val skinned = Moc3Export.toMocDocument(puppet(skin), MocVersion.V50)
		val skinNotice: ExportNotice = ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinNotExported(listOf("Tail")))

		assertContentEquals(Moc3.write(plain.document), Moc3.write(skinned.document), "the file carries no weights")
		assertEquals(emptyList(), plain.report.notices.filter { notice -> notice == skinNotice })
		assertEquals(plain.report.notices + skinNotice, skinned.report.notices, "the skin adds its one notice and no other")
	}
}