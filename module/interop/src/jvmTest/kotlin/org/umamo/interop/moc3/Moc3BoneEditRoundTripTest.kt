package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.interop.ExportNotice
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.runtime.keyform.OutOfSpanKeyPolicy
import org.umamo.runtime.keyform.RotationPivotInterpolator
import org.umamo.runtime.keyform.withKeyInserted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A bone edited in Umamo survives a MOC3 export: a pivot written onto a key it has, and a key added to an axis it
 * has, read back from the written file.  The MOC3 lowering rebuilds every keyform from the model, so an edited bone
 * takes the path an imported one does; this pins the values through it.
 *
 * Angles and scales pass through as stored, so they are held to a float-noise tolerance.  An origin is converted to
 * the MOC3's spaces and back, so it is held to a looser one.
 */
class Moc3BoneEditRoundTripTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	/**
	 * One imported corpus model and the first bone in it keyed on two or more keys of one parameter.
	 *
	 * @property File              file     The corpus file.
	 * @property MocDocument       document The file as read.
	 * @property PuppetModel       puppet   The model it imports as.
	 * @property Deformer.Rotation bone     The keyed bone.
	 */
	private class KeyedBoneSample(
		val file: File,
		val document: MocDocument,
		val puppet: PuppetModel,
		val bone: Deformer.Rotation,
	)

	private fun keyedBoneSample(): KeyedBoneSample {
		val directory = samplesDir ?: skipTest("moc3.samples not present; skipping the bone edit round trip")
		val files = directory.walkTopDown().filter { candidate -> candidate.isFile && candidate.extension == "moc3" && candidate.parentFile?.name != "work" }.sortedBy { candidate -> candidate.name }

		for (file in files) {
			val document = runCatching { Moc3.read(file.readBytes()) }.getOrNull() ?: continue
			val puppet = runCatching { Moc3Import.fromMocDocument(document, displayInfo = null) }.getOrNull() ?: continue
			val bone =
				puppet.deformers.filterIsInstance<Deformer.Rotation>().firstOrNull { rotation ->
					val grid = rotation.geometryGrid
					grid != null && grid.axes.size == 1 && grid.axes.first().keys.size >= 2
				} ?: continue

			return KeyedBoneSample(file, document, puppet, bone)
		}

		skipTest("no corpus MOC3 holds a bone keyed on one parameter; skipping the bone edit round trip")
	}

	private fun reimported(sample: KeyedBoneSample, edited: Deformer.Rotation): Deformer.Rotation {
		val puppet = sample.puppet.copy(deformers = sample.puppet.deformers.map { candidate -> if (candidate.id == edited.id) edited else candidate })
		val written = Moc3.write(Moc3Export.toMocDocument(puppet, sample.document.version).document)
		val back = Moc3Import.fromMocDocument(Moc3.read(written), displayInfo = null)

		return back.deformers.filterIsInstance<Deformer.Rotation>().first { rotation -> rotation.id == edited.id }
	}

	private fun assertPivotsMatch(expected: KeyformGrid<RotationPivotForm>, actual: KeyformGrid<RotationPivotForm>?, label: String) {
		assertTrue(actual != null, "$label: the bone lost its pivot grid")
		assertEquals(expected.axes.map { axis -> axis.keys.toList() }, actual.axes.map { axis -> axis.keys.toList() }, "$label: the keys")
		val actualByCoordinate = actual.cells.associateBy { cell -> cell.coordinate.toList() }

		for (cell in expected.cells) {
			val back = actualByCoordinate[cell.coordinate.toList()]?.form
			assertTrue(back != null, "$label: cell ${cell.coordinate.toList()} vanished")
			assertEquals(cell.form.angle, back.angle, 1e-4f, "$label: cell ${cell.coordinate.toList()} angle")
			assertEquals(cell.form.scale, back.scale, 1e-5f * maxOf(1f, abs(cell.form.scale)), "$label: cell ${cell.coordinate.toList()} scale")
			val originTolerance = 1e-3f * maxOf(1f, abs(cell.form.originX), abs(cell.form.originY))
			assertEquals(cell.form.originX, back.originX, originTolerance, "$label: cell ${cell.coordinate.toList()} origin x")
			assertEquals(cell.form.originY, back.originY, originTolerance, "$label: cell ${cell.coordinate.toList()} origin y")
		}
	}

	@Test
	fun aPivotWrittenOntoAKeySurvives() {
		val sample = keyedBoneSample()
		val grid = sample.bone.geometryGrid!!
		val editedCells =
			grid.cells.mapIndexed { cellIndex, cell ->
				if (cellIndex == 0) {
					KeyformCell(cell.coordinate, RotationPivotForm(cell.form.originX, cell.form.originY, cell.form.angle + 17.5f, cell.form.scale * 1.25f))
				} else {
					cell
				}
			}
		val editedGrid = KeyformGrid(grid.axes, editedCells)

		assertPivotsMatch(editedGrid, reimported(sample, sample.bone.copy(geometryGrid = editedGrid)).geometryGrid, "${sample.file.name} ${sample.bone.id.raw}")
	}

	@Test
	fun aKeyAddedToAnAxisSurvives() {
		val sample = keyedBoneSample()
		val grid = sample.bone.geometryGrid!!
		val axis = grid.axes.first()
		val inserted = grid.withKeyInserted(axis.parameterId, (axis.keys[0] + axis.keys[1]) / 2f, RotationPivotInterpolator, OutOfSpanKeyPolicy.Reject)
		assertEquals(axis.keys.size + 1, inserted.axes.first().keys.size, "the edit added a key")
		// Turn the new key off the line between its neighbors, so it cannot be dropped as redundant.
		val turned =
			KeyformGrid(
				inserted.axes,
				inserted.cells.map { cell -> if (cell.coordinate[0] == 1) KeyformCell(cell.coordinate, RotationPivotForm(cell.form.originX, cell.form.originY, cell.form.angle + 40f, cell.form.scale)) else cell },
			)

		assertPivotsMatch(turned, reimported(sample, sample.bone.copy(geometryGrid = turned)).geometryGrid, "${sample.file.name} ${sample.bone.id.raw}")
	}

	@Test
	fun aBoneCreatedUnderABoneSurvives() {
		val sample = keyedBoneSample()
		// A bone as it is born: one keyform, no parameter axes.
		val bornGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(5f, -40f, 20f, 1f))))
		val created =
			Deformer.Rotation(
				id = DeformerId("UmamoCreatedBone"),
				name = "UmamoCreatedBone",
				parent = sample.bone.id,
				partId = sample.bone.partId,
				baseAngle = 0f,
				geometryGrid = bornGrid,
				length = 60f,
			)
		val lowered = Moc3Export.toMocDocument(sample.puppet.copy(deformers = sample.puppet.deformers + created), sample.document.version)
		assertTrue(lowered.report.notices.none { notice -> notice is ExportNotice.UnsupportedChange && notice.subject == created.id.raw }, "nothing about the created bone is unsupported: ${lowered.report.notices}")
		val back = Moc3Import.fromMocDocument(Moc3.read(Moc3.write(lowered.document)), displayInfo = null)
		val reopened = back.deformers.filterIsInstance<Deformer.Rotation>().firstOrNull { rotation -> rotation.id == created.id }

		assertTrue(reopened != null, "${sample.file.name}: the MOC3 carries the created bone")
		assertEquals(sample.bone.id, reopened.parent, "under the bone it was created on")
		assertPivotsMatch(bornGrid, reopened.geometryGrid, "${sample.file.name} ${created.id.raw}")
	}
}