package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A bone's own envelope through the CMO3 export: CMO3 has none, so the export leaves it out and says so in one notice
 * naming the bones that have one, whether they were edited on a retained graph or created by a fresh conversion.
 */
class Cmo3BoneEnvelopeExportTest {
	private val shoulder = DeformerId("Shoulder")
	private val elbow = DeformerId("Elbow")
	private val hand = DeformerId("Hand")
	private val envelope = BoneEnvelope(headRadius = 4f, tailRadius = 2f, falloff = 10f)

	/** The one notice a CMO3 export of the shoulder's and the hand's envelopes raises. */
	private val envelopeNotice = ExportNotice.UnsupportedChange(ExportEntityCategory.Deformer, null, ExportNoticeReason.BoneEnvelopesDropped(listOf("Shoulder", "Hand")))

	/**
	 * Three bones, none with an envelope of its own.
	 *
	 * @return PuppetModel The puppet.
	 */
	private fun puppet(): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers =
				listOf(shoulder, elbow, hand).map { boneId ->
					Deformer.Rotation(
						id = boneId,
						name = boneId.raw,
						parent = null,
						partId = null,
						baseAngle = 0f,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(32f, 32f, 0f, 1f)))),
						length = 24f,
					)
				},
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			parameterTree = emptyList(),
			canvasWidth = 64f,
			canvasHeight = 64f,
			worldOriginX = 32f,
			worldOriginZ = -32f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	private fun PuppetModel.withEnvelopes(): PuppetModel =
		copy(deformers = deformers.map { deformer -> if (deformer.id == elbow) deformer else (deformer as Deformer.Rotation).copy(envelope = envelope) })

	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> = CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content.decodeToString().lines()

	private fun importOf(cmo3Bytes: ByteArray): PuppetModel = Cmo3Import.fromModelSource(assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root))

	/** An envelope-only edit on a retained graph raises the one notice and writes main.xml exactly as it was read. */
	@Test
	fun anEnvelopeOnlyEditRaisesOneNoticeAndLeavesTheGraph() {
		val sourceBytes = Cmo3.write(Cmo3Conversion.freshCmo3(puppet(), emptyList(), emptyMap(), "envelope", nowMillis = 0L, obfuscateKey = 0).model)
		val cmo3 = Cmo3.read(sourceBytes)
		val edited = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root)).withEnvelopes()

		val report = Cmo3Export.apply(edited, cmo3)

		assertEquals(listOf<ExportNotice>(envelopeNotice), report.notices)
		assertEquals(mainXmlLines(sourceBytes), mainXmlLines(Cmo3.write(cmo3)), "an envelope writes nothing into the graph")
	}

	/** A fresh conversion creates the bones without their envelopes and raises the same one notice, and none for a bone at the default. */
	@Test
	fun aFreshConversionLeavesEnvelopesOutAndRaisesTheNotice() {
		val converted = Cmo3Conversion.freshCmo3(puppet().withEnvelopes(), emptyList(), emptyMap(), "envelope", nowMillis = 0L, obfuscateKey = 0)
		val plain = Cmo3Conversion.freshCmo3(puppet(), emptyList(), emptyMap(), "envelope", nowMillis = 0L, obfuscateKey = 0)
		val reopened = importOf(Cmo3.write(converted.model)).deformers.map { deformer -> deformer as Deformer.Rotation }

		assertEquals(1, converted.report.notices.count { notice -> notice == envelopeNotice }, "the conversion names both bones once: ${converted.report.notices}")
		assertTrue(plain.report.notices.none { notice -> notice is ExportNotice.UnsupportedChange && notice.reason is ExportNoticeReason.BoneEnvelopesDropped }, "${plain.report.notices}")
		assertEquals(listOf(null, null, null), reopened.map { bone -> bone.envelope }, "and the bones reopen at the default")
	}
}