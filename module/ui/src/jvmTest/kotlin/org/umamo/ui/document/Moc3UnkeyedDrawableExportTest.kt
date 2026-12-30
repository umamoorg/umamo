package org.umamo.ui.document

import org.umamo.interop.ExportNotice
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests that an unkeyed drawable under a warp deformer exports without notices and restores its
 * rest-pose geometry on re-import.
 *
 * Gated on `-Dmoc3.sample`; self-skips without it.
 */
class Moc3UnkeyedDrawableExportTest {
	private val sample: File? = System.getProperty("moc3.sample")?.let(::File)?.takeIf { it.isFile }

	/**
	 * Returns the sample rig with one warp-parented drawable's keyform grid cleared.
	 *
	 * @return Pair The modified rig and the unkeyed drawable.  Skips when the sample is absent or has none.
	 */
	private fun rigWithAnUnkeyedChild(): Pair<PuppetModel, Drawable> {
		val sampleFile = sample ?: skipTest("moc3.sample not present")
		val directory = sampleFile.parentFile
		val loaded =
			assertIs<DocumentLoad.Loaded>(
				buildMoc3Document(sampleFile.path, sampleFile.name, sampleFile.readBytes()) { reference ->
					File(directory, reference).takeIf { it.isFile }?.readBytes()
				},
			).document as Moc3Document
		// Pick a warp child so a base in the wrong coordinate space misses by the full lattice transform.
		val warpIds = loaded.puppet.deformers.filterIsInstance<Deformer.Warp>().map { it.id }
		val target =
			loaded.puppet.drawables.firstOrNull { drawable ->
				drawable.parentDeformerId in warpIds && drawable.geometryGrid != null && drawable.mesh != null
			} ?: skipTest("${sampleFile.name} has no keyed drawable under a warp")
		val unkeyed = target.copy(geometryGrid = null)
		val rig =
			loaded.puppet.copy(
				drawables = loaded.puppet.drawables.map { drawable -> if (drawable.id == target.id) unkeyed else drawable },
			)

		return rig to unkeyed
	}

	@Test
	fun anUnkeyedWarpChildKeepsItsPlace() {
		val (rig, unkeyed) = rigWithAnUnkeyedChild()
		val lowered = Moc3Export.toMocDocument(rig)
		assertTrue(
			lowered.document.artMeshes.any { mesh -> mesh.id == unkeyed.id.raw },
			"the unkeyed drawable must be written, not dropped",
		)
		assertTrue(
			lowered.report.notices.none { notice ->
				notice is ExportNotice.UnsupportedChange && notice.subject == unkeyed.id.raw
			},
			"nothing about the drawable is unsupported",
		)

		// Transform rest meshes back to canvas space to match the editor's starting geometry.
		val reimported = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(lowered.document, displayInfo = null))
		val reimportedMesh = assertNotNull(reimported.drawables.first { it.id == unkeyed.id }.mesh)
		assertEquals(
			assertNotNull(unkeyed.mesh).localPositions.map(Float::toRawBits),
			reimportedMesh.localPositions.map(Float::toRawBits),
			"the base comes back bit for bit",
		)
		val original = assertNotNull(unkeyed.mesh).positions
		val roundTripped = reimportedMesh.positions
		assertEquals(original.size, roundTripped.size, "vertex count")
		var worstIndex = 0
		var worstError = 0f

		for (coordinate in original.indices) {
			// Use relative error because canvas coordinates can reach thousands of units.  Evaluation
			// introduces minor float drift, whereas a wrong coordinate space misses by orders of magnitude.
			val error = abs(original[coordinate] - roundTripped[coordinate]) / max(1f, abs(original[coordinate]))

			if (error > worstError) {
				worstError = error
				worstIndex = coordinate
			}
		}

		assertTrue(
			worstError < 1e-4f,
			"the rest mesh moved: worst relative error = $worstError at coordinate $worstIndex " +
				"(${original[worstIndex]} -> ${roundTripped[worstIndex]})",
		)
	}
}