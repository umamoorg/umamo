package org.umamo.interop.moc3

import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The id a glue is baked under (MOC3 §5.6 s90): its own, or one made from its two meshes' ids, so a glue made in
 * Umamo carries the name the Cubism Editor would give one placed by hand.
 */
class Moc3GlueIdExportTest {
	private val partId = PartId("Part1")
	private val meshA = DrawableId("ArtMesh1")
	private val meshB = DrawableId("ArtMesh2")

	/**
	 * A page-bound triangle with no keyforms.
	 *
	 * @param DrawableId id The drawable's id.
	 * @return Drawable The drawable.
	 */
	private fun triangle(id: DrawableId): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			texturePage = 0,
			mesh = DrawableMesh.withLocalEqualToCanvas(positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), indices = intArrayOf(0, 1, 2)),
			geometryGrid = null,
		)

	/**
	 * Two triangles under one part, joined by [glues].
	 *
	 * @param List<Glue> glues The glues between them.
	 * @return PuppetModel The rig.
	 */
	private fun puppet(glues: List<Glue>): PuppetModel {
		val drawables = listOf(triangle(meshA), triangle(meshB))

		return PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(id = partId, name = "Part1", children = drawables.map { drawable -> OrgChild.Drawable(drawable.id) })),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 100f,
			glues = glues,
		)
	}

	/**
	 * A glue welding the two triangles' first vertices.
	 *
	 * @param String? id The glue's own id, or null for none.
	 * @return Glue The glue.
	 */
	private fun weld(id: String?): Glue = Glue(meshA, meshB, listOf(GluePair(0, 0, 0.5f, 0.5f)), id = id)

	@Test
	fun aGlueIsBakedUnderItsOwnIdOrOneMadeFromItsMeshes() {
		val lowered = Moc3Export.toMocDocument(puppet(listOf(weld("Glue_0_1_"), weld(null), weld(null))), MocVersion.V50)

		assertEquals(listOf("Glue_0_1_", "Glue__ArtMesh1__ArtMesh2", "Glue__ArtMesh1__ArtMesh22"), lowered.document.glues.map { glue -> glue.id })
		assertTrue(lowered.report.notices.isEmpty(), "naming a glue is nothing to report: ${lowered.report.notices}")
	}
}