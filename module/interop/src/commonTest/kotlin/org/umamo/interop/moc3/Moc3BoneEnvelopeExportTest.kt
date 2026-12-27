package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * A bone's own envelope through the MOC3 export: the file has none, so a bone with one is written byte for byte as a
 * bone without, and the report names it in one notice.
 */
class Moc3BoneEnvelopeExportTest {
	private val partId = PartId("Part1")

	/**
	 * Two bones, the first with [envelope] as its own.
	 *
	 * @param BoneEnvelope? envelope The envelope, or null for the default.
	 * @return PuppetModel The puppet.
	 */
	private fun puppet(envelope: BoneEnvelope?): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(id = partId, name = "Part1", children = emptyList())),
			deformers =
				listOf("Shoulder" to envelope, "Elbow" to null).map { (name, own) ->
					Deformer.Rotation(
						id = DeformerId(name),
						name = name,
						parent = null,
						partId = partId,
						baseAngle = 0f,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(50f, 50f, 0f, 1f)))),
						length = 24f,
						envelope = own,
					)
				},
			drawables = emptyList(),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 100f,
		)

	@Test
	fun aBoneWithAnEnvelopeIsWrittenAsOneWithoutWithOneNotice() {
		val plain = Moc3Export.toMocDocument(puppet(null), MocVersion.V50)
		val sized = Moc3Export.toMocDocument(puppet(BoneEnvelope(4f, 2f, 10f)), MocVersion.V50)

		assertContentEquals(Moc3.write(plain.document), Moc3.write(sized.document), "the file carries no envelope")
		assertEquals(emptyList(), plain.report.notices)
		assertEquals(
			listOf<ExportNotice>(ExportNotice.UnsupportedChange(ExportEntityCategory.Deformer, null, ExportNoticeReason.BoneEnvelopesDropped(listOf("Shoulder")))),
			sized.report.notices,
		)
	}
}