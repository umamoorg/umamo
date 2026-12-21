package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.skinning.ChainOriginal
import org.umamo.interop.skinning.SegmentChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.asAFileHolds
import org.umamo.interop.skinning.liftSkinningChains
import org.umamo.interop.skinning.lowerSkins
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A drawable's bone weights through the MOC3 export.  The file has no weights, so a skinned drawable is written as
 * the Skinning command's bake holds one (docs/format/MOC3.md §5.6): the mesh it is cut from hidden, a segment mesh
 * per deformer in a part named after it, and a glue welding each pair that share a vertex.  The report says of the
 * drawable what it would say of its unskinned twin.
 */
class Moc3SkinExportTest {
	private val partId = PartId("Part1")
	private val boneId = DeformerId("Bone")
	private val tipId = DeformerId("Tip")

	/** The bone carries one corner whole and half of another, and the rest is the drawable's parent's. */
	private val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(1, 2), floatArrayOf(1f, 0.5f), floatArrayOf(1f, 0f, 0f, 1f))))

	/**
	 * The rig: a triangle named Tail beside two unkeyed bones, the triangle carrying [skin].
	 *
	 * @param SkinBinding? skin        The triangle's skin.
	 * @param Int          texturePage The page the triangle samples, -1 for none.
	 * @return PuppetModel The rig.
	 */
	private fun puppet(skin: SkinBinding?, texturePage: Int = 0): PuppetModel {
		val drawable =
			Drawable(
				id = DrawableId("ArtMesh1"),
				name = "Tail",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				texturePage = texturePage,
				mesh = DrawableMesh.withLocalEqualToCanvas(positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), indices = intArrayOf(0, 1, 2)),
				geometryGrid = null,
				skin = skin,
			)

		/**
		 * An unkeyed bone at the canvas's corner.
		 *
		 * @param DeformerId id The bone.
		 * @return Deformer.Rotation The bone.
		 */
		fun bone(id: DeformerId): Deformer.Rotation =
			Deformer.Rotation(
				id = id,
				name = id.raw,
				parent = null,
				partId = partId,
				baseAngle = 0f,
				geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))),
			)

		return PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(id = partId, name = "Part1", children = listOf(OrgChild.Drawable(drawable.id)))),
			deformers = listOf(bone(boneId), bone(tipId)),
			drawables = listOf(drawable),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 100f,
		)
	}

	/** The skin is in the file as a chain: the cut mesh hidden, two segments in their own part, and one glue. */
	@Test
	fun aSkinnedDrawableIsWrittenAsSegmentsAndGlue() {
		val plain = Moc3Export.toMocDocument(puppet(null), MocVersion.V50)
		val skinned = Moc3Export.toMocDocument(puppet(skin), MocVersion.V50)
		val document = skinned.document
		val meshById = document.artMeshes.associateBy { mesh -> mesh.id }
		val deformerIds = document.deformers.map { deformer -> deformer.id }
		val glue = document.glues.single()

		// The parent's segment takes the bone's whole corner too, at no weight, so it can draw the one triangle.
		assertEquals(setOf("ArtMesh1", "ArtMesh2", "ArtMesh3"), meshById.keys)
		assertEquals(listOf(false, true, true), listOf("ArtMesh1", "ArtMesh2", "ArtMesh3").map { id -> meshById.getValue(id).isVisible })
		assertEquals(listOf(3, 3, 2), listOf("ArtMesh1", "ArtMesh2", "ArtMesh3").map { id -> meshById.getValue(id).vertexCount })
		assertEquals(listOf(3, 0), listOf("ArtMesh2", "ArtMesh3").map { id -> meshById.getValue(id).triangleIndices.size })
		assertEquals(listOf(-1, deformerIds.indexOf(boneId.raw)), listOf("ArtMesh2", "ArtMesh3").map { id -> meshById.getValue(id).parentDeformerIndex })
		assertEquals(listOf("Part1", "ArtMesh1_Skinning"), document.parts.map { part -> part.id })
		assertEquals(listOf(1, 1), listOf("ArtMesh2", "ArtMesh3").map { id -> meshById.getValue(id).parentPartIndex }, "the segments stand in the part named after the mesh")
		assertEquals("Glue_0_1_", glue.id)
		assertEquals(listOf("ArtMesh2", "ArtMesh3"), listOf(glue.meshAIndex, glue.meshBIndex).map { index -> document.artMeshes[index].id })
		assertEquals(2, glue.pairs.size)
		assertEquals(plain.report.notices, skinned.report.notices, "the skin adds no notice")
		assertEquals(listOf("ArtMesh1_Skinning", "ArtMesh2", "ArtMesh3"), listOf(skinned.puppet.parts.last().id.raw) + skinned.puppet.parts.last().children.map { child -> (child as OrgChild.Drawable).id.raw }, "the rig as written holds the chain")
	}

	/** Left out with the hidden meshes, the cut mesh is not reported: the drawable is in the file as its segments. */
	@Test
	fun theCutMeshLeftOutWithTheHiddenMeshesIsNotReported() {
		val options = Moc3ExportOptions(exportHiddenDrawables = false)
		val plain = Moc3Export.toMocDocument(puppet(null), MocVersion.V50, options)
		val skinned = Moc3Export.toMocDocument(puppet(skin), MocVersion.V50, options)
		val hidden = Moc3Export.toMocDocument(puppet(skin).let { rig -> rig.copy(drawables = rig.drawables.map { drawable -> drawable.copy(isVisible = false) }) }, MocVersion.V50, options)

		assertEquals(setOf("ArtMesh2", "ArtMesh3"), skinned.document.artMeshes.mapTo(HashSet()) { mesh -> mesh.id })
		assertEquals(plain.report.notices, skinned.report.notices)
		// A drawable the rigger hid is left out whole, and said to be, once.
		assertEquals(emptyList(), hidden.document.artMeshes)
		assertEquals(
			plain.report.notices + ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, "ArtMesh1", ExportNoticeReason.HiddenDrawableOmittedByExportOption),
			hidden.report.notices,
		)
	}

	/** What a producer finds on a segment is said of the skinned drawable, once, as it is of the unskinned twin. */
	@Test
	fun aFindingOnASegmentNamesTheDrawableOnce() {
		val plain = Moc3Export.toMocDocument(puppet(null, texturePage = -1), MocVersion.V50)
		val skinned = Moc3Export.toMocDocument(puppet(skin, texturePage = -1), MocVersion.V50)

		assertEquals(listOf<ExportNotice>(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, "ArtMesh1", ExportNoticeReason.NoAtlasPageBound)), plain.report.notices)
		assertEquals(plain.report.notices, skinned.report.notices)
	}

	/** A vertex under two bones and its parent has no exact form in the file, and the report says so, by name. */
	@Test
	fun weightsWithNoExactFormAreReported() {
		val threeWay = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(1), floatArrayOf(0.4f), floatArrayOf(1f, 0f)), SkinInfluence(tipId, intArrayOf(1), floatArrayOf(0.3f), floatArrayOf(1f, 0f))))
		val plain = Moc3Export.toMocDocument(puppet(null), MocVersion.V50)
		val skinned = Moc3Export.toMocDocument(puppet(threeWay), MocVersion.V50)
		val reduced: ExportNotice = ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinWeightsReduced(listOf("Tail")))

		assertEquals(listOf(reduced) + plain.report.notices, skinned.report.notices)
	}

	/** A glue on a vertex the bone and the parent carry between them is written onto one of its two copies, and the report says so, by name. */
	@Test
	fun aGlueOnAVertexTwoDeformersCarryIsReported() {
		/**
		 * The rig with a second triangle glued to the skinned one at one of its corners.
		 *
		 * @param Int corner The skinned triangle's corner.
		 * @return PuppetModel The rig.
		 */
		fun glued(corner: Int): PuppetModel {
			val base = puppet(skin)
			val other = base.drawables.single().copy(id = DrawableId("ArtMesh9"), name = "Cuff", skin = null)

			return base.copy(
				drawables = base.drawables + other,
				parts = base.parts.map { part -> part.copy(children = part.children + OrgChild.Drawable(other.id)) },
				glues = listOf(Glue(other.id, DrawableId("ArtMesh1"), listOf(GluePair(corner, corner, 0.5f, 0.5f)))),
			)
		}

		val weakened: ExportNotice = ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinGlueWeakened(listOf("Tail")))

		// The bone carries half of corner 2 and the parent the rest; corner 0 is the parent's alone.
		assertTrue(weakened in Moc3Export.toMocDocument(glued(2), MocVersion.V50).report.notices)
		assertTrue(weakened !in Moc3Export.toMocDocument(glued(0), MocVersion.V50).report.notices)
	}

	/**
	 * With the file a skin was merged from at hand, the skin goes back as that file's own segments and glue, under
	 * the ids the file gives them, and the export is the one the file gives with its chain left alone.
	 */
	@Test
	fun aSkinMergedFromAFileIsWrittenUnderThatFilesIds() {
		val lowered = lowerSkins(puppet(skin))
		val held = asAFileHolds(lowered)
		val fileIds = mapOf(DrawableId("ArtMesh2") to DrawableId("TailRoot"), DrawableId("ArtMesh3") to DrawableId("TailTip"))
		val file =
			held
				.copy(
					drawables = held.drawables.map { drawable -> drawable.copy(id = fileIds[drawable.id] ?: drawable.id) },
					parts = held.parts.map { part -> part.copy(children = part.children.map { child -> if (child is OrgChild.Drawable) OrgChild.Drawable(fileIds[child.id] ?: child.id) else child }) },
					glues = held.glues.map { glue -> glue.copy(meshA = fileIds.getValue(glue.meshA), meshB = fileIds.getValue(glue.meshB), id = "TailWeld") },
				).withDerivedRenderRoot()
		val chain = SegmentChain(lowered.chains.single().segmentIds.map(fileIds::getValue), file.glues, ChainOriginal(DrawableId("ArtMesh1"), lowered.chains.single().segmentVertices))
		val lift = liftSkinningChains(file, listOf(chain))
		val storedChains = StoredChains(file, lift.puppet, lift.lifted)
		val fromTheFile = Moc3.write(Moc3Export.toMocDocument(file, MocVersion.V50).document)
		val merged = Moc3Export.toMocDocument(lift.puppet, MocVersion.V50, storedChains = storedChains)

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(listOf(DrawableId("ArtMesh1")), lift.puppet.drawables.map { drawable -> drawable.id }, "merged, the file is the one skinned drawable")
		assertEquals(setOf("ArtMesh1", "TailRoot", "TailTip"), merged.document.artMeshes.mapTo(HashSet()) { mesh -> mesh.id })
		assertEquals("TailWeld", merged.document.glues.single().id)
		assertContentEquals(fromTheFile, Moc3.write(merged.document), "the export is the file's own")
		assertContentEquals(fromTheFile, Moc3Export.write(lift.puppet, MocVersion.V50, storedChains = storedChains).first)
		assertContentEquals(fromTheFile, Moc3Sidecars.bundle(lift.puppet, "tail", MocVersion.V50, pages = emptyList(), storedChains = storedChains).files.single { file -> file.name == "tail.moc3" }.bytes)
		// With no file at hand the same skin is written by the rule, under ids counted up from the drawable's.
		assertEquals(setOf("ArtMesh1", "ArtMesh2", "ArtMesh3"), Moc3Export.toMocDocument(lift.puppet, MocVersion.V50).document.artMeshes.mapTo(HashSet()) { mesh -> mesh.id })
	}

	/**
	 * What the target version cannot carry is taken from the skinned drawable before it is cut, so the report names
	 * the drawable, once, and none of the meshes it is written as.
	 */
	@Test
	fun whatTheTargetCannotCarryIsReportedOfTheSkinnedDrawable() {
		val tinted = puppet(skin).let { rig -> rig.copy(drawables = rig.drawables.map { drawable -> drawable.copy(multiplyColor = ColorRgb(0.5f, 0.5f, 0.5f)) }) }
		val stripped = Moc3Export.toMocDocument(tinted, MocVersion.V30).report.notices.filterIsInstance<ExportNotice.FeatureStripped>()

		assertEquals(listOf(ExportNotice.FeatureStripped(RuntimeFeature.MultiplyColor, listOf("Tail"))), stripped)
	}

	/** The display-info sidecar lists the file's objects, the part a skin's segments stand in among them. */
	@Test
	fun theDisplayInfoListsTheSegmentsPart() {
		val bundle = Moc3Sidecars.bundle(puppet(skin), "tail", MocVersion.V50, pages = emptyList())
		val displayInfo = bundle.files.single { file -> file.name == "tail.cdi3.json" }.bytes.decodeToString()

		assertTrue("ArtMesh1_Skinning" in displayInfo && "Tail(Skinning)" in displayInfo, displayInfo)
	}
}