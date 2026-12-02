package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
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
 * A bone's length crosses CMO3 both ways as the rotation deformer's `handleLengthOnCanvas` (docs/format/CMO3.md §3,
 * Rotation Deformer Handle): a fresh conversion writes each bone's own length, an import reads it back, and a new
 * length on a retained graph rewrites that one element and nothing else.
 */
class Cmo3BoneLengthTest {
	private val shortBoneId = DeformerId("BoneShort")
	private val longBoneId = DeformerId("BoneLong")

	private fun bone(id: DeformerId, parent: DeformerId?, length: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(32f, 32f, 0f, 1f)))),
			length = length,
		)

	private fun puppet(): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = listOf(bone(shortBoneId, null, 137.5f), bone(longBoneId, shortBoneId, 412.25f)),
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

	private fun convertedBytes(): ByteArray = Cmo3.write(Cmo3Conversion.freshCmo3(puppet(), emptyList(), emptyMap(), "bones", nowMillis = 0L, obfuscateKey = 0).model)

	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> =
		CaffCodec
			.read(cmo3Bytes)
			.firstByTag(CaffArchive.TAG_MAIN_XML)!!
			.content
			.decodeToString()
			.lines()

	private fun importOf(cmo3Bytes: ByteArray): PuppetModel = Cmo3Import.fromModelSource(assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root))

	private fun lengthById(model: PuppetModel): Map<DeformerId, Float> = model.deformers.filterIsInstance<Deformer.Rotation>().associate { rotation -> rotation.id to rotation.length }

	@Test
	fun aFreshConversionWritesEachBonesOwnLength() {
		assertEquals(mapOf(shortBoneId to 137.5f, longBoneId to 412.25f), lengthById(importOf(convertedBytes())))
	}

	@Test
	fun aNewLengthRewritesOnlyThatBonesHandle() {
		val sourceBytes = convertedBytes()
		val cmo3 = Cmo3.read(sourceBytes)
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val edited =
			imported.copy(
				deformers =
					imported.deformers.map { deformer ->
						if (deformer is Deformer.Rotation && deformer.id == longBoneId) deformer.copy(length = 260f) else deformer
					},
			)
		val report = Cmo3Export.apply(edited, cmo3)
		assertTrue(report.isEmpty, "a length edit lowers fully: ${report.notices}")
		val written = Cmo3.write(cmo3)

		val residual = diffPuppetModels(importOf(written), edited)
		assertTrue(residual.isEmpty, "the length survives re-import: $residual")

		val before = mainXmlLines(sourceBytes)
		val after = mainXmlLines(written)
		assertEquals(before.size, after.size, "the re-emitted main.xml keeps its line count")
		val changed = before.indices.filter { lineIndex -> before[lineIndex] != after[lineIndex] }.map { lineIndex -> before[lineIndex].trim() to after[lineIndex].trim() }
		assertEquals(
			listOf("""<f xs.n="handleLengthOnCanvas">412.25</f>""" to """<f xs.n="handleLengthOnCanvas">260.0</f>"""),
			changed,
			"only the edited bone's handleLengthOnCanvas changes",
		)
	}

	@Test
	fun anUneditedReExportLeavesMainXmlAsItWas() {
		val sourceBytes = convertedBytes()
		val cmo3 = Cmo3.read(sourceBytes)
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val report = Cmo3Export.apply(imported, cmo3)

		assertTrue(report.isEmpty, "nothing to lower: ${report.notices}")
		assertEquals(mainXmlLines(sourceBytes), mainXmlLines(Cmo3.write(cmo3)))
	}
}