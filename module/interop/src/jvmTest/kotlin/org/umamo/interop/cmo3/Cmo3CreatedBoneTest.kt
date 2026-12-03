package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CRotationDeformerSource
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3GraphIndex
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A bone the editor did not write: the export gives it the shape the official editor gives a rotation deformer it
 * makes (docs/format/CMO3.md, Created-Entity Conventions).  It is born with one keyform and no parameter axes, under
 * the root, a warp, or another bone, and may be keyed on a parameter created in the same export.
 */
class Cmo3CreatedBoneTest {
	private val warpId = DeformerId("Wrap")
	private val spineId = DeformerId("Spine")
	private val swingId = ParameterId("ParamSwing")

	/** The `useBoneUi_testImpl` element the editor writes on every rotation deformer. */
	private val boneUiFlagOn = """<b xs.n="useBoneUi_testImpl">true</b>"""

	private fun unkeyedBone(id: String, parent: DeformerId?, originX: Float, originY: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = DeformerId(id),
			name = id,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(originX, originY, 0f, 1f)))),
			length = 24f,
		)

	private fun puppet(): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(swingId, "Swing", -30f, 30f, 0f)),
			parts = emptyList(),
			deformers =
				listOf(
					Deformer.Warp(
						id = warpId,
						name = warpId.raw,
						parent = null,
						partId = null,
						rows = 1,
						columns = 1,
						isQuadTransform = false,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(floatArrayOf(0f, 0f, 64f, 0f, 0f, 64f, 64f, 64f))))),
					),
					unkeyedBone(spineId.raw, null, 32f, 32f),
				),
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

	private fun boneUiFlagLines(cmo3Bytes: ByteArray): List<String> =
		CaffCodec
			.read(cmo3Bytes)
			.firstByTag(CaffArchive.TAG_MAIN_XML)!!
			.content
			.decodeToString()
			.lines()
			.map { line -> line.trim() }
			.filter { line -> line.contains("useBoneUi_testImpl") }

	private fun importOf(cmo3Bytes: ByteArray): PuppetModel = Cmo3Import.fromModelSource(assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root))

	/**
	 * Exports [edit] of the converted puppet over its own graph and re-imports it, with the export reporting nothing
	 * and the edit surviving.
	 *
	 * @param Function edit The edit of the imported puppet.
	 * @return ByteArray The written CMO3.
	 */
	private fun exported(edit: (PuppetModel) -> PuppetModel): ByteArray {
		val cmo3 = Cmo3.read(convertedBytes())
		val edited = edit(Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root)))
		val report = Cmo3Export.apply(edited, cmo3)
		assertTrue(report.isEmpty, "a created bone lowers fully: ${report.notices}")
		val written = Cmo3.write(cmo3)
		val residual = diffPuppetModels(importOf(written), edited)
		assertTrue(residual.isEmpty, "the created bone survives re-import: $residual")

		return written
	}

	@Test
	fun aFreshConversionWritesTheBoneUiFlagOnEveryBone() {
		assertEquals(listOf(boneUiFlagOn), boneUiFlagLines(convertedBytes()))
	}

	@Test
	fun aBoneCreatedUnderEachParentKindKeepsItsOneKeyform() {
		val written =
			exported { imported ->
				imported.copy(
					deformers =
						imported.deformers +
							unkeyedBone("AtRoot", null, 10f, 12f) +
							unkeyedBone("InWarp", warpId, 0.25f, 0.75f) +
							unkeyedBone("OnBone", spineId, 0f, -24f),
				)
			}
		val created = importOf(written).deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> bone.id != spineId }

		assertEquals(listOf("AtRoot", "InWarp", "OnBone"), created.map { bone -> bone.id.raw })
		assertTrue(created.all { bone -> bone.geometryGrid?.axes?.isEmpty() == true && bone.geometryGrid?.cells?.size == 1 }, "each reopens with its one keyform and no axes")
		assertEquals(List(4) { boneUiFlagOn }, boneUiFlagLines(written))
	}

	@Test
	fun aCreatedBoneLeavesARetainedBonesFlagAsItsFileHasIt() {
		val cmo3 = Cmo3.read(convertedBytes())
		val modelSource = assertIs<CModelSource>(cmo3.root)
		// The model carries no such field, so a deformer the file already holds keeps whatever the file says.
		Cmo3GraphIndex(modelSource).deformerSources.filterIsInstance<CRotationDeformerSource>().single().useBoneUi_testImpl = false
		val imported = Cmo3Import.fromModelSource(modelSource)
		val report = Cmo3Export.apply(imported.copy(deformers = imported.deformers + unkeyedBone("AtRoot", null, 10f, 12f)), cmo3)

		assertTrue(report.isEmpty, "a created bone lowers fully: ${report.notices}")
		assertEquals(listOf("""<b xs.n="useBoneUi_testImpl">false</b>""", boneUiFlagOn), boneUiFlagLines(Cmo3.write(cmo3)))
	}

	@Test
	fun aCreatedBoneKeyedOnAParameterCreatedWithItSurvives() {
		val angleId = ParameterId("ParamAngleBone")
		val written =
			exported { imported ->
				val keyed =
					Deformer.Rotation(
						id = DeformerId("Bone"),
						name = "Bone",
						parent = spineId,
						partId = null,
						baseAngle = 0f,
						geometryGrid =
							KeyformGrid(
								listOf(KeyformAxis(angleId, floatArrayOf(-45f, 0f, 45f))),
								// The stored angle falls as the parameter rises, as the editor keys a bone's own parameter.
								listOf(
									KeyformCell(intArrayOf(0), RotationPivotForm(0f, -24f, 45f, 1f)),
									KeyformCell(intArrayOf(1), RotationPivotForm(0f, -24f, 0f, 1f)),
									KeyformCell(intArrayOf(2), RotationPivotForm(0f, -24f, -45f, 1f)),
								),
							),
						length = 24f,
					)

				imported.copy(
					parameters = imported.parameters + Parameter(angleId, "Bone", -45f, 45f, 0f),
					parameterTree = imported.parameterTree + ParameterNode.Param(angleId),
					deformers = imported.deformers + keyed,
				)
			}
		val reopened = importOf(written)
		val bone = assertIs<Deformer.Rotation>(reopened.deformers.single { deformer -> deformer.id == DeformerId("Bone") })

		assertEquals(listOf(-45f, 0f, 45f), bone.geometryGrid!!.axes.single().keys.toList())
		assertEquals(listOf(45f, 0f, -45f), bone.geometryGrid!!.cells.map { cell -> cell.form.angle })
		assertEquals(Triple(-45f, 0f, 45f), reopened.parameters.single { parameter -> parameter.id == angleId }.let { parameter -> Triple(parameter.min, parameter.default, parameter.max) })
	}
}