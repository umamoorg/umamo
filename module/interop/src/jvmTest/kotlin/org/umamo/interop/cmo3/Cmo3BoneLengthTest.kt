package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CRotationDeformerSource
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.Cmo3ImportContext
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.skinning.SkinningCorpus
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.testkit.skipTest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A bone's length crosses CMO3 both ways as the rotation deformer's `handleLengthOnCanvas` (docs/format/CMO3.md §3,
 * Rotation Deformer Handle): a fresh conversion writes how long each bone shows on the canvas at rest, an import reads
 * it back into the bone's own space, and an edit on a retained graph rewrites the handles it changed and no other.
 *
 * The corpus half skips when `cmo3.probe` lists no sample.
 */
class Cmo3BoneLengthTest {
	private val shortBoneId = DeformerId("BoneShort")
	private val longBoneId = DeformerId("BoneLong")

	private fun bone(id: DeformerId, parent: DeformerId?, length: Float, scale: Float = 1f): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(32f, 32f, 0f, scale)))),
			length = length,
		)

	private fun puppet(rootScale: Float = 1f): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = listOf(bone(shortBoneId, null, 137.5f, rootScale), bone(longBoneId, shortBoneId, 412.25f)),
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

	private fun convertedBytes(puppet: PuppetModel = puppet()): ByteArray = Cmo3.write(Cmo3Conversion.freshCmo3(puppet, emptyList(), emptyMap(), "bones", nowMillis = 0L, obfuscateKey = 0).model)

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

	/** Every handle [cmo3Bytes] stores, by its rotation deformer. */
	private fun handleById(cmo3Bytes: ByteArray): Map<DeformerId, Float> = handleById(assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root))

	private fun handleById(root: CModelSource): Map<DeformerId, Float> =
		Cmo3ImportContext(root)
			.deformerSources
			.filterIsInstance<CRotationDeformerSource>()
			.mapNotNull { source -> idStrOf(source.id)?.let { idStr -> DeformerId(idStr) to source.handleLengthOnCanvas } }
			.toMap()

	/** [cmo3Bytes] with [edit] made to its import and exported onto it, beside the edited model. */
	private fun editedOnto(cmo3Bytes: ByteArray, edit: (PuppetModel) -> PuppetModel): Pair<ByteArray, PuppetModel> {
		val cmo3 = Cmo3.read(cmo3Bytes)
		val edited = edit(Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root)))
		val report = Cmo3Export.apply(edited, cmo3)
		assertTrue(report.isEmpty, "the edit lowers fully: ${report.notices}")

		return Cmo3.write(cmo3) to edited
	}

	/** How long [model] draws bone [boneId] on the canvas at rest, or null when it does not draw it. */
	private fun drawnLength(model: PuppetModel, boneId: DeformerId): Float? = bonePoseAt(model, emptyMap(), boneId)?.let { pose -> hypot(pose.tailWorldX - pose.headWorldX, pose.tailWorldZ - pose.headWorldZ) }

	@Test
	fun aScaledBonesHandleIsItsLengthOnTheCanvas() {
		val sourceBytes = convertedBytes(puppet(rootScale = 0.25f))

		assertEquals(mapOf(shortBoneId to 34.375f, longBoneId to 103.0625f), handleById(sourceBytes), "a quarter of each length, the child's through its parent")
		assertEquals(mapOf(shortBoneId to 137.5f, longBoneId to 412.25f), lengthById(importOf(sourceBytes)))
	}

	@Test
	fun aTailPulledOutOnTheCanvasExportsThatLength() {
		val (written) =
			editedOnto(convertedBytes(puppet(rootScale = 0.01f))) { imported ->
				val pose = assertNotNull(bonePoseAt(imported, emptyMap(), longBoneId))
				val bone = imported.deformerById.getValue(longBoneId) as Deformer.Rotation
				val landing = assertNotNull(pose.restLandedAt(pose.headWorldX, pose.headWorldZ, pose.headWorldX, pose.headWorldZ + 80f, bone.length))

				imported.copy(deformers = imported.deformers.map { deformer -> if (deformer.id == longBoneId) bone.copy(length = landing.length) else deformer })
			}

		assertEquals(80f, handleById(written).getValue(longBoneId), 1e-3f)
		assertEquals(1.375f, handleById(written).getValue(shortBoneId), "the bone that was not pulled keeps its handle")
		assertEquals(80f, assertNotNull(drawnLength(importOf(written), longBoneId)), 1e-3f, "and it is drawn that long when reopened")
	}

	@Test
	fun aNewScaleAtRestRewritesTheHandlesUnderIt() {
		val (written, edited) =
			editedOnto(convertedBytes()) { imported ->
				imported.copy(
					deformers =
						imported.deformers.map { deformer ->
							if (deformer is Deformer.Rotation && deformer.id == shortBoneId) bone(shortBoneId, null, deformer.length, scale = 2f).copy(name = deformer.name, partId = deformer.partId) else deformer
						},
				)
			}

		assertEquals(mapOf(shortBoneId to 275f, longBoneId to 824.5f), handleById(written))
		assertEquals(lengthById(edited), lengthById(importOf(written)), "each bone comes back at the length the session gave it")
	}

	@Test
	fun anUneditedScaledBoneKeepsTheHandleItsFileGaveIt() {
		// Divided by three quarters and multiplied back, this handle comes out one float step away.
		val handle = 109.88f
		assertNotEquals(handle, (handle / 0.75f) * 0.75f)
		val source = Cmo3.read(convertedBytes(puppet(rootScale = 0.75f)))
		val longSource = Cmo3ImportContext(assertIs<CModelSource>(source.root)).deformerSources.filterIsInstance<CRotationDeformerSource>().single { rotation -> idStrOf(rotation.id) == longBoneId.raw }
		longSource.handleLengthOnCanvas = handle
		val (written) =
			editedOnto(Cmo3.write(source)) { imported ->
				imported.copy(deformers = imported.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == shortBoneId) deformer.copy(baseAngle = 15f) else deformer })
			}

		assertEquals(handle, handleById(written).getValue(longBoneId))
	}

	@Test
	fun everyCorpusBoneIsDrawnAtItsHandlesLength() {
		val files = SkinningCorpus.cmo3Files
		var measured = 0
		var scaled = 0

		for (file in files) {
			val root = Cmo3.read(file).root as? CModelSource ?: continue
			val puppet = Cmo3Import.fromModelSource(root)

			for ((boneId, handle) in handleById(root)) {
				val drawn = drawnLength(puppet, boneId) ?: continue
				assertEquals(handle, drawn, 1e-3f * handle.coerceAtLeast(1f), "${file.nameWithoutExtension} ${boneId.raw}")
				measured++

				if (abs((puppet.deformerById.getValue(boneId) as Deformer.Rotation).length - handle) > 1e-3f * handle) {
					scaled++
				}
			}
		}

		if (measured == 0) {
			skipTest("cmo3.probe lists no file with a rotation deformer; skipping the corpus bone lengths")
		}

		println("Bone lengths: $measured corpus bones drawn at their handle's length, $scaled of them at a scale other than 1.")
	}
}