package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportNotice
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3GraphIndex
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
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
import kotlin.test.assertTrue

/**
 * Loose edges through the CMO3 export: a mesh with an edge across it and a line of edges off it is written with both, on
 * a fresh file and onto an opened one, skinned or not, and reads back as it was.  The exports are kept under
 * build/loose-edges for the shape gate and the official editor.
 *
 * ```
 *   3 - 2
 *   | / |
 *   0 - 1 - 4 - 5
 * ```
 */
class Cmo3LooseEdgeExportTest {
	private val exportDirectory = File("build/loose-edges")
	private val drawableId = DrawableId("ArtMesh1")
	private val boneId = DeformerId("Bone")
	private val quadIndices = intArrayOf(0, 1, 2, 0, 2, 3)
	private val withLine = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f, 1f, 4f, 5.5f, 1f, 7f, 1f), intArrayOf(1, 4, 4, 5, 1, 3))
	private val quadAlone = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f, 1f, 4f), IntArray(0))

	/** The bone carries two corners and the line's far end, and the parent the rest, so the line's last edge is on no segment. */
	private val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(2, 3, 5), floatArrayOf(1f, 0.5f, 1f), floatArrayOf(0f, 0f, -3f, 0f, 3f, -3f))))

	/** What an export says of any drawable whose mesh was edited: nothing about its edges. */
	private val meshChanged = listOf<ExportNotice>(ExportNotice.WeldDivergence(listOf("Tail")))

	/** The quad over [positions], and [looseEdges]. */
	private fun meshOf(positions: FloatArray, looseEdges: IntArray): DrawableMesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size) { component -> positions[component] / 8f }, quadIndices, looseEdges)

	/** A puppet of one bone and one drawable. */
	private fun puppet(mesh: DrawableMesh, drawableSkin: SkinBinding? = null): PuppetModel =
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
			drawables = listOf(Drawable(id = drawableId, name = "Tail", parentDeformerId = null, blendMode = BlendMode.Normal, maskedBy = emptyList(), mesh = mesh, geometryGrid = null, skin = drawableSkin)),
			rootChildren = listOf(OrgChild.Drawable(drawableId)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			worldOriginX = 4f,
			worldOriginZ = -4f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	/** [model] converted to a file of its own. */
	private fun freshFile(model: PuppetModel): ByteArray {
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))

		return Cmo3.write(
			Cmo3Conversion.freshCmo3(
				puppet = model,
				pages = listOf(Cmo3PageImage(page, 8, 8)),
				pageIndexByDrawableId = mapOf(drawableId.raw to 0),
				modelName = "edges",
				nowMillis = 0L,
				obfuscateKey = 0,
			).model,
		)
	}

	/** The puppet a file holds, its chains joined. */
	private fun reopened(written: ByteArray): PuppetModel = Cmo3Import.importModelSource(assertIs<CModelSource>(Cmo3.read(written).root), liftSkinning = true).puppet

	/**
	 * Opens a file, changes its drawable, exports onto it, and holds what it reads back as to the change.
	 *
	 * @param ByteArray          source  The file.
	 * @param String             name    What to keep the export as.
	 * @param List<ExportNotice> notices What the export has to report.
	 * @param Function           change  What the drawable becomes.
	 * @return ByteArray The exported file.
	 */
	private fun exportedOnto(source: ByteArray, name: String, notices: List<ExportNotice>, change: (Drawable) -> Drawable): ByteArray {
		val cmo3 = Cmo3.read(source)
		val opened = Cmo3Import.importModelSource(assertIs<CModelSource>(cmo3.root), liftSkinning = true).puppet
		val edited = opened.copy(drawables = opened.drawables.map(change))
		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)
		keep(written, name)

		assertEquals(notices, report.notices)
		assertTrue(diffPuppetModels(reopened(written), edited).isEmpty, "the file is not the session: ${diffPuppetModels(reopened(written), edited)}")

		return written
	}

	private fun keep(written: ByteArray, name: String) {
		exportDirectory.mkdirs()
		File(exportDirectory, "${name}ExportTest.cmo3").writeBytes(written)
	}

	/** The loose edges of the one drawable a file reads back as. */
	private fun looseEdgesIn(written: ByteArray): IntArray = assertNotNull(reopened(written).drawables.single().mesh).looseEdges

	/** The stored mesh lists the triangles' sides and then the loose edges, each at the priority of a drawn edge. */
	@Test
	fun aFreshFileHoldsTheEdges() {
		val written = freshFile(puppet(withLine))
		keep(written, "LooseEdgesFresh")
		val source = Cmo3GraphIndex(assertIs<CModelSource>(Cmo3.read(written).root)).drawableByIdStr.getValue(drawableId.raw)
		val stored = assertNotNull(editableMeshOf(source))

		assertContentEquals(shortArrayOf(0, 1, 1, 2, 0, 2, 2, 3, 0, 3, 1, 4, 4, 5, 1, 3), assertIs<ShortArray>(stored.edge))
		assertContentEquals(ByteArray(8) { 30 }, assertIs<ByteArray>(stored.edgePriority))
		assertContentEquals(withLine.looseEdges, looseEdgesIn(written))
	}

	@Test
	fun aLineAddedToAnOpenedFileIsWritten() {
		exportedOnto(freshFile(puppet(quadAlone)), "LooseEdgesAdded", meshChanged) { drawable -> drawable.copy(mesh = withLine) }
	}

	/** An edge taken away or added between vertices the mesh keeps is a change on its own. */
	@Test
	fun anEdgeChangedAloneIsWritten() {
		val changed = intArrayOf(1, 4, 2, 5)
		val written =
			exportedOnto(freshFile(puppet(withLine)), "LooseEdgesChanged", meshChanged) { drawable ->
				val mesh = checkNotNull(drawable.mesh)

				drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, changed))
			}

		assertContentEquals(changed, looseEdgesIn(written))
	}

	/** The line runs from what the parent carries to what the bone does, so only the hidden mesh has its last edge. */
	@Test
	fun aLineThatFollowsTwoBonesComesBack() {
		val onto = exportedOnto(freshFile(puppet(withLine)), "LooseEdgesSkinned", emptyList()) { drawable -> drawable.copy(skin = skin) }
		val fresh = freshFile(puppet(withLine, skin))
		keep(fresh, "LooseEdgesSkinnedFresh")

		for (written in listOf(onto, fresh)) {
			assertContentEquals(withLine.looseEdges, looseEdgesIn(written))
			assertNotNull(reopened(written).drawables.single().skin)

			val stored = Cmo3Import.fromModelSource(assertIs<CModelSource>(Cmo3.read(written).root))

			val glue = stored.glues.single()
			val edgeCounts = listOf(drawableId, glue.meshA, glue.meshB).map { id -> assertNotNull(stored.drawables.single { drawable -> drawable.id == id }.mesh).looseEdges.size / 2 }

			assertEquals(listOf(3, 2, 0), edgeCounts, "the hidden mesh, the parent's segment, and the bone's")
		}
	}
}