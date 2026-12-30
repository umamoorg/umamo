package org.umamo.edit.export

import org.umamo.edit.keyform.withBoneAngleParameter
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.ExportReport
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies the Created path, where session-created parts, deformers, and glues synthesize identity shells
 * and lower through the ordinary Changed path, surviving an export/re-import with no notices and
 * no residual diff.  (Created parameters, groups, and duplicated drawables are covered by
 * Cmo3ExportStructureRoundTripTest; the fresh-graph drawable binding path is covered by the
 * MOC3-conversion round trip in :interop.)
 */
class Cmo3ExportCreationRoundTripTest {
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	/** Where the bone cases keep the files they export, so the shape gate and the official editor can check a created bone. */
	private val exportDirectory = File("build/bone-create")

	private class RoundTrip(
		val edited: PuppetModel,
		val reimported: PuppetModel,
		val report: ExportReport,
		val written: ByteArray,
	)

	private fun roundTrip(file: File, keptAs: String? = null, edit: (PuppetModel) -> PuppetModel): RoundTrip {
		val cmo3 = Cmo3.read(file.readBytes())
		val modelSource = cmo3.root as? CModelSource ?: error("${file.name}: root is not a CModelSource")
		val edited = edit(Cmo3Import.fromModelSource(modelSource))
		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)

		if (keptAs != null) {
			exportDirectory.mkdirs()
			File(exportDirectory, "${file.nameWithoutExtension}${keptAs}ExportTest.cmo3").writeBytes(written)
		}

		val reimportedSource = Cmo3.read(written).root as? CModelSource ?: error("re-read root is not a CModelSource")

		return RoundTrip(edited, Cmo3Import.fromModelSource(reimportedSource), report, written)
	}

	/**
	 * Asserts the written file marks every rotation deformer for the editor's bone UI, a created one included: the
	 * shape gate compares field names, so the value needs a check of its own.
	 *
	 * // CMO3: CRotationDeformerSource field useBoneUi_testImpl.
	 *
	 * @param RoundTrip result The round trip.
	 * @param String    label  What was created, for the failure message.
	 */
	private fun assertEveryBoneHasTheBoneUiFlag(result: RoundTrip, label: String) {
		val flagLines =
			CaffCodec
				.read(result.written)
				.firstByTag(CaffArchive.TAG_MAIN_XML)!!
				.content
				.decodeToString()
				.lines()
				.map { line -> line.trim() }
				.filter { line -> line.contains("useBoneUi_testImpl") }
		val bones = result.edited.deformers.count { deformer -> deformer is Deformer.Rotation }

		assertEquals(List(bones) { """<b xs.n="useBoneUi_testImpl">true</b>""" }, flagLines, "$label: every rotation deformer is written with the bone UI flag on")
	}

	private fun assertLossless(result: RoundTrip, label: String) {
		assertTrue(result.report.isEmpty, "$label: expected no notices, got ${result.report.notices}")
		val residual = diffPuppetModels(result.reimported, result.edited)
		assertTrue(residual.isEmpty, "$label: edits lost through export/import: $residual")
	}

	private fun sampleOrSkip(): File = sample ?: skipTest("cmo3.sample not present; skipping creation round-trip test")

	@Test
	fun createdPartRoundTrips() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				val fresh =
					Part(
						id = PartId("UmamoCreatedPart"),
						name = "Created Part",
						children = emptyList(),
						drawOrder = 480,
					)
				puppet.copy(
					parts = puppet.parts + fresh,
					rootChildren = puppet.rootChildren + OrgChild.Part(fresh.id),
				)
			}
		assertLossless(result, "created part")
	}

	@Test
	fun createdWarpDeformerRoundTrips() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				// Clone the lattice shape from an existing warp so the control-point count matches
				// the dimensions the official format expects for that grid size.
				val template = puppet.deformers.filterIsInstance<Deformer.Warp>().first { it.geometryGrid != null }
				val templateForm = template.geometryGrid!!.cells.first().form
				val axisParameter = puppet.parameters.first { it.max - it.min >= 1f }
				val nudged = templateForm.controlPoints.copyOf().also { points -> points[0] += 5f }
				val fresh =
					Deformer.Warp(
						id = DeformerId("UmamoCreatedWarp"),
						name = "Created Warp",
						parent = null,
						partId = puppet.parts.first().id,
						rows = template.rows,
						columns = template.columns,
						isQuadTransform = template.isQuadTransform,
						geometryGrid =
							KeyformGrid(
								listOf(
									KeyformAxis(
										axisParameter.id,
										floatArrayOf(axisParameter.min, axisParameter.max),
									),
								),
								listOf(
									KeyformCell(intArrayOf(0), WarpLatticeForm(templateForm.controlPoints.copyOf())),
									KeyformCell(intArrayOf(1), WarpLatticeForm(nudged)),
								),
							),
					)
				puppet.copy(deformers = puppet.deformers + fresh)
			}
		assertLossless(result, "created warp deformer")
	}

	@Test
	fun createdRotationDeformerRoundTrips() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				val axisParameter = puppet.parameters.first { it.max - it.min >= 1f }
				val fresh =
					Deformer.Rotation(
						id = DeformerId("UmamoCreatedRotation"),
						name = "Created Rotation",
						parent = null,
						partId = puppet.parts.first().id,
						baseAngle = 15f,
						geometryGrid =
							KeyformGrid(
								listOf(
									KeyformAxis(
										axisParameter.id,
										floatArrayOf(axisParameter.min, axisParameter.max),
									),
								),
								listOf(
									KeyformCell(intArrayOf(0), RotationPivotForm(100f, 200f, 0f, 1f)),
									KeyformCell(intArrayOf(1), RotationPivotForm(100f, 200f, 30f, 1.25f)),
								),
							),
					)
				puppet.copy(deformers = puppet.deformers + fresh)
			}
		assertLossless(result, "created rotation deformer")
	}

	/**
	 * Builds a bone as Add Bone creates it, with one keyform and no parameter axes.
	 *
	 * @param String      id      The bone's id and name.
	 * @param DeformerId? parent  The deformer it is created under, or null for the root.
	 * @param PartId?     partId  Its part.
	 * @param Float       originX The pivot's x in the parent's space.
	 * @param Float       originY The pivot's y in the parent's space.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bornBone(id: String, parent: DeformerId?, partId: PartId?, originX: Float, originY: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = DeformerId(id),
			name = id,
			parent = parent,
			partId = partId,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(originX, originY, 0f, 1f)))),
			length = 120f,
		)

	@Test
	fun aBoneBornUnkeyedRoundTripsUnderEachParentKind() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file, keptAs = "BoneBornUnkeyed") { puppet ->
				val warp = puppet.deformers.filterIsInstance<Deformer.Warp>().firstOrNull { candidate -> candidate.geometryGrid != null } ?: skipTest("${file.name} holds no warp; skipping")
				val bone = puppet.deformers.filterIsInstance<Deformer.Rotation>().firstOrNull { candidate -> candidate.geometryGrid != null } ?: skipTest("${file.name} holds no bone; skipping")

				puppet.copy(
					deformers =
						puppet.deformers +
							bornBone("UmamoBoneAtRoot", null, puppet.parts.first().id, 100f, 200f) +
							bornBone("UmamoBoneInWarp", warp.id, warp.partId, 0.4f, 0.6f) +
							bornBone("UmamoBoneOnBone", bone.id, bone.partId, 0f, -bone.length),
				)
			}
		assertLossless(result, "bones born unkeyed")
		assertEveryBoneHasTheBoneUiFlag(result, "bones born unkeyed")
	}

	@Test
	fun aCreatedBoneKeyedOnItsOwnAngleParameterRoundTrips() {
		val file = sampleOrSkip()
		var parameterId: ParameterId? = null
		val result =
			roundTrip(file, keptAs = "BoneAngleParameter") { puppet ->
				val bone = puppet.deformers.filterIsInstance<Deformer.Rotation>().firstOrNull { candidate -> candidate.geometryGrid != null } ?: skipTest("${file.name} holds no bone; skipping")
				val created = bornBone("UmamoBone", bone.id, bone.partId, 0f, -bone.length)
				val (keyed, newId) = puppet.copy(deformers = puppet.deformers + created).withBoneAngleParameter(created.id) ?: error("the angle parameter was refused")
				parameterId = newId
				keyed
			}
		assertLossless(result, "a created bone keyed on a created parameter")
		assertEveryBoneHasTheBoneUiFlag(result, "a created bone keyed on a created parameter")
		val reopened = result.reimported.deformers.single { deformer -> deformer.id == DeformerId("UmamoBone") } as Deformer.Rotation
		assertEquals(listOf(-45f, 0f, 45f), reopened.geometryGrid!!.axes.single { axis -> axis.parameterId == parameterId }.keys.toList(), "the CMO3 reopens the bone keyed across the new parameter")
		assertEquals(listOf(-45f, 0f, 45f), reopened.geometryGrid!!.cells.map { cell -> cell.form.angle }, "turned by each key's own value")
	}

	@Test
	fun createdGlueRoundTrips() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				// Weld the first two drawables that have enough vertices; the static intensity stays
				// at the 1f default (the only static CMO3 can express without a form).
				val candidates = puppet.drawables.filter { drawable -> (drawable.mesh?.positions?.size ?: 0) >= 6 }
				val meshA = candidates[0]
				val meshB = candidates[1]
				val fresh =
					Glue(
						meshA = meshA.id,
						meshB = meshB.id,
						pairs =
							listOf(
								GluePair(indexA = 0, indexB = 0, weightA = 0.5f, weightB = 0.5f),
								GluePair(indexA = 1, indexB = 1, weightA = 0.25f, weightB = 0.75f),
							),
					)
				puppet.copy(glues = puppet.glues + fresh)
			}
		assertLossless(result, "created glue")
	}
}