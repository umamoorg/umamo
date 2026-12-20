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
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.skinning.surveySkinning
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
 * A drawable's bone weights through the CMO3 export, for a skin no file holds: the export writes it as the Skinning
 * command would have (docs/format/CMO3.md §3 Skinning Chains), the drawable hidden beside a part of segment meshes
 * welded by glue, whether the skin was added on a retained graph or the drawable was created by a fresh conversion.
 * Read again with its chains merged, the file gives the skin back.  Both exports are kept under build/skin for the
 * shape gate and the official editor.
 */
class Cmo3SkinExportTest {
	private val exportDirectory = File("build/skin")
	private val drawableId = DrawableId("ArtMesh1")
	private val boneId = DeformerId("Bone")

	/** The mesh, a quad over the 8 px canvas. */
	private val base = floatArrayOf(1f, 1f, 7f, 1f, 7f, 7f, 1f, 7f)

	/** Two of the quad's corners weighted to the bone. */
	private val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(2, 3), floatArrayOf(1f, 0.5f), floatArrayOf(3f, 3f, -3f, 3f))))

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

	private fun rootOf(cmo3Bytes: ByteArray): CModelSource = assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root)

	private fun keep(cmo3Bytes: ByteArray, name: String) {
		exportDirectory.mkdirs()
		File(exportDirectory, "${name}ExportTest.cmo3").writeBytes(cmo3Bytes)
	}

	/**
	 * Holds a written file to the chain the skin is written as, and to giving the skin back.
	 *
	 * @param ByteArray written The exported file.
	 */
	private fun assertWrittenAsAChain(written: ByteArray) {
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val part = asStored.parts.single { part -> part.id.raw == "ArtMesh1_Skinning" }
		val segments = part.children.map { child -> asStored.drawables.single { drawable -> drawable.id == (child as OrgChild.Drawable).id } }
		val glue = asStored.glues.single()

		// The corners the bone leaves weight on are the parent's, whose segment comes first and draws both triangles.
		assertEquals(listOf<DeformerId?>(null, boneId), segments.map { segment -> segment.parentDeformerId })
		assertEquals(listOf("Tail[0]", "Tail[1]"), segments.map { segment -> segment.name })
		assertEquals(listOf(6, 0), segments.map { segment -> assertNotNull(segment.mesh).indices.size })
		assertEquals("Tail(Skinning)", part.name)
		assertEquals(false, asStored.drawables.single { drawable -> drawable.id == drawableId }.isVisible, "the drawable is the hidden mesh its segments were cut from")
		assertEquals(segments.map { segment -> segment.id }, listOf(glue.meshA, glue.meshB))
		assertEquals("Glue_0_1_", glue.id)
		assertTrue(glue.pairs.all { pair -> pair.weightA + pair.weightB == 1f })

		// The chain is found again by the vertex ids its meshes share: every mesh carries the skinned mesh's numbers.
		val chain = surveySkinning(rootOf(written)).chains.single()
		val original = assertNotNull(chain.original)

		assertTrue(chain.originalNamedByPart && chain.originalMatchedByUid)
		assertContentEquals(intArrayOf(0, 1, 2, 3), original.uids)
		assertEquals(listOf(4, 4, 4), (chain.segments + original).map { mesh -> mesh.nextPointUid }, "one counter over the chain")
		assertContentEquals(intArrayOf(2, 3), chain.segments[1].uids.sortedArray(), "the bone's segment holds the two corners it is weighted to")
		assertTrue(chain.glues.single().uidsA.contentEquals(chain.glues.single().uidsB))

		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)
		val lifted = merged.puppet.drawables.single { drawable -> drawable.id == drawableId }
		val influence = assertNotNull(lifted.skin).influences.single()

		assertEquals(emptyList(), merged.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(listOf(drawableId), merged.puppet.drawables.map { drawable -> drawable.id }, "merged again, the file holds the one drawable")
		assertEquals(boneId, influence.deformerId)
		assertContentEquals(skin.influences.single().vertices, influence.vertices)
		assertContentEquals(skin.influences.single().weights, influence.weights)
		assertContentEquals(skin.influences.single().restPositions, influence.restPositions)
		assertContentEquals(base, assertNotNull(lifted.mesh).positions)
		assertTrue(lifted.isVisible)
	}

	/** A skin added on a retained graph is written as a chain beside the drawable's own source, with nothing to report. */
	@Test
	fun aSkinAddedOnARetainedGraphIsWrittenAsAChain() {
		val sourceBytes = Cmo3.write(converted(puppet(null)).model)
		val cmo3 = Cmo3.read(sourceBytes)
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val edited = imported.copy(drawables = imported.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(skin = skin) else drawable })

		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)
		keep(written, "SkinOnRetainedGraph")

		assertEquals(emptyList(), report.notices)
		assertWrittenAsAChain(written)
		assertTrue(diffPuppetModels(Cmo3Import.importModelSource(rootOf(written), liftSkinning = true).puppet, edited).isEmpty, "merged again, the file is the session")
	}

	/** A fresh conversion writes a skinned drawable as a chain too, and reports nothing its unskinned twin does not. */
	@Test
	fun aFreshConversionOfASkinnedDrawableWritesAChain() {
		val plain = converted(puppet(null))
		val skinned = converted(puppet(skin))
		val skinnedBytes = Cmo3.write(skinned.model)
		keep(skinnedBytes, "SkinFreshConversion")

		assertEquals(plain.report.notices, skinned.report.notices, "the skin adds no notice")
		assertWrittenAsAChain(skinnedBytes)
	}
}