package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CAffecterSourceSet
import org.umamo.format.cmo3.model.gen.CGlueSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A glue's id crosses a CMO3 both ways: the import reads the name the file gives it, a created glue is written under
 * its own name or one made from its two meshes, and a renamed glue's source takes the new name and nothing else.
 * Pinned on a synthetic pair of glued quads, so it runs where the corpus is absent.
 */
class Cmo3GlueIdTest {
	private val left = DrawableId("ArtMesh1")
	private val right = DrawableId("ArtMesh2")

	@Test
	fun aCreatedGlueIsWrittenUnderItsOwnId() {
		val reread = rereadOf(freshGraphOf(gluedQuads(listOf(weld("Seam")))))

		assertEquals(listOf<String?>("Seam"), reread.glues.map { glue -> glue.id })
	}

	@Test
	fun aCreatedGlueWithNoIdIsNamedAfterItsMeshes() {
		val reread = rereadOf(freshGraphOf(gluedQuads(listOf(weld(null), weld(null)))))

		assertEquals(listOf<String?>("Glue__ArtMesh1__ArtMesh2", "Glue__ArtMesh1__ArtMesh22"), reread.glues.map { glue -> glue.id })
	}

	/**
	 * The editor labels a glue's tab with its name, and the model holds none, so a created glue is named from its id,
	 * without the underscore the Skinning command's ids end in.
	 */
	@Test
	fun aCreatedGlueIsNamedFromItsId() {
		val written = Cmo3.read(Cmo3.write(freshGraphOf(gluedQuads(listOf(weld("Glue_0_1_"), weld("Glue_0_1_2"), weld(null))))))
		val glueSources = elementsOf(((written.root as CModelSource).affecterSourceSet as CAffecterSourceSet)._sources).filterIsInstance<CGlueSource>()

		assertEquals(listOf<String?>("Glue_0_1", "Glue_0_1_2", "Glue__ArtMesh1__ArtMesh2"), glueSources.map { glueSource -> glueSource.localName })
		assertEquals(listOf<String?>("Glue_0_1_", "Glue_0_1_2", "Glue__ArtMesh1__ArtMesh2"), glueSources.map { glueSource -> idStrOf(glueSource.id) })
	}

	@Test
	fun aRenamedGlueTakesItsNewIdAndNothingElseChanges() {
		val target = freshGraphOf(gluedQuads(listOf(weld(null))))
		val written = Cmo3Import.fromModelSource(target.root as CModelSource)
		val edited = written.copy(glues = written.glues.map { glue -> glue.copy(id = "Seam") })

		val report = Cmo3Export.apply(edited, target)

		assertTrue(report.notices.isEmpty(), "a rename is written whole: ${report.notices}")
		val reread = rereadOf(target)
		assertEquals(listOf<String?>("Seam"), reread.glues.map { glue -> glue.id })
		assertTrue(diffPuppetModels(edited, reread).isEmpty, "the file holds the session's model")
	}

	/** A glue rebuilt with no id asks for no name, so the export has nothing to write and the file keeps its own. */
	@Test
	fun aGlueWithNoIdLeavesTheFilesOwnAlone() {
		val target = freshGraphOf(gluedQuads(listOf(weld("Seam"))))
		val before = Cmo3.write(target)
		val written = Cmo3Import.fromModelSource(target.root as CModelSource)
		val edited = written.copy(glues = written.glues.map { glue -> glue.copy(id = null) })

		val report = Cmo3Export.apply(edited, target)

		assertTrue(report.notices.isEmpty(), "nothing was asked for: ${report.notices}")
		assertContentEquals(mainXmlOf(before), mainXmlOf(Cmo3.write(target)), "the document is as it was read")
		assertEquals(listOf<String?>("Seam"), rereadOf(target).glues.map { glue -> glue.id })
	}

	/** A glue made in a session beside one the file holds does not take the held one's name. */
	@Test
	fun aGlueAddedBesideOneTheFileHoldsIsNumbered() {
		val target = freshGraphOf(gluedQuads(listOf(weld(null))))
		val written = Cmo3Import.fromModelSource(target.root as CModelSource)
		val edited = written.copy(glues = written.glues + weld(null))

		Cmo3Export.apply(edited, target)

		assertEquals(listOf<String?>("Glue__ArtMesh1__ArtMesh2", "Glue__ArtMesh1__ArtMesh22"), rereadOf(target).glues.map { glue -> glue.id })
	}

	/**
	 * A made id gives way to one only the file holds.  The file's glue is named as a glue the other way round
	 * would be, and the session's copy of it carries no id, so nothing in the model says that name is taken.
	 */
	@Test
	fun aMadeIdGivesWayToOneOnlyTheFileHolds() {
		val target = freshGraphOf(gluedQuads(listOf(weld("Glue__ArtMesh2__ArtMesh1"))))
		val written = Cmo3Import.fromModelSource(target.root as CModelSource)
		val reversed = Glue(right, left, listOf(GluePair(3, 3, 0.5f, 0.5f)))
		val edited = written.copy(glues = written.glues.map { glue -> glue.copy(id = null) } + reversed)

		Cmo3Export.apply(edited, target)

		assertEquals(setOf<String?>("Glue__ArtMesh2__ArtMesh1", "Glue__ArtMesh2__ArtMesh12"), rereadOf(target).glues.map { glue -> glue.id }.toSet())
	}

	/**
	 * A glue welding the left quad's last corner to the right quad's.
	 *
	 * @param String? id The glue's id, or null for none.
	 * @return Glue The glue.
	 */
	private fun weld(id: String?): Glue = Glue(left, right, listOf(GluePair(3, 3, 0.5f, 0.5f)), id = id)

	/**
	 * Two quads side by side at the root, joined by [glues].
	 *
	 * @param List<Glue> glues The glues between them.
	 * @return PuppetModel The rig.
	 */
	private fun gluedQuads(glues: List<Glue>): PuppetModel {
		val drawables = listOf(quadDrawable(left, floatArrayOf(4f, 4f, 0f, 4f, 0f, 0f, 4f, 0f)), quadDrawable(right, floatArrayOf(8f, 0f, 8f, 4f, 4f, 4f, 4f, 0f)))

		return PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			glues = glues,
		)
	}

	/**
	 * An unkeyed quad drawable, its texture coordinates its corners over the 8 px canvas, so the two quads sample
	 * different art.
	 *
	 * @param DrawableId id        The drawable id.
	 * @param FloatArray positions The four corners, counter-clockwise.
	 * @return Drawable The drawable.
	 */
	private fun quadDrawable(id: DrawableId, positions: FloatArray): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size) { component -> positions[component] / 8f }, intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
		)

	/**
	 * A rig written to a fresh graph over one opaque page.
	 *
	 * @param PuppetModel puppet The rig.
	 * @return Cmo3Model The graph.
	 */
	private fun freshGraphOf(puppet: PuppetModel): Cmo3Model {
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))

		return Cmo3Conversion.freshCmo3(
			puppet = puppet,
			pages = listOf(Cmo3PageImage(page, 8, 8)),
			pageIndexByDrawableId = puppet.drawables.associate { drawable -> drawable.id.raw to 0 },
			modelName = "glued",
			nowMillis = 0L,
			obfuscateKey = 0,
		).model
	}

	/**
	 * A graph written out, read back, and imported.
	 *
	 * @param Cmo3Model model The graph.
	 * @return PuppetModel The model the written file imports as.
	 */
	private fun rereadOf(model: Cmo3Model): PuppetModel = Cmo3Import.fromModelSource(Cmo3.read(Cmo3.write(model)).root as CModelSource)

	/**
	 * A written file's `main.xml`, inflated.
	 *
	 * @param ByteArray bytes The file.
	 * @return ByteArray The document's bytes.
	 */
	private fun mainXmlOf(bytes: ByteArray): ByteArray = CaffCodec.read(bytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content
}