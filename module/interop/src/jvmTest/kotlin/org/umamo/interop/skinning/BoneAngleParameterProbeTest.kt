package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.runtime.model.Deformer
import org.umamo.testkit.skipTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Measures which way the editor keys the parameter it makes for a rotation deformer (docs/format/CMO3.md,
 * Parameters): for every rotation deformer keyed on one such parameter alone, whether its stored angle rises or falls
 * as the parameter rises, and how many hold exactly minus the key.  Umamo keys the parameter it makes for a bone the
 * other way, a positive value raising the stored angle, so this is the difference a rigger sees between a parameter
 * made there and one made here, read off the data.
 *
 * It asserts the editor's direction and reports the exact count: a rigger may retune a key's angle, but a corpus
 * parameter that ran the other way would mean the format note is wrong.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no file holding such a parameter.
 */
class BoneAngleParameterProbeTest {
	/** What the id of a parameter the editor makes for a rotation deformer starts with. */
	private val editorMadeIdStart = "Param_Angle_Rotation"

	@Test
	fun theEditorsBoneParametersTurnTheStoredAngleDownAsTheyRise() {
		var measured = 0
		var falling = 0
		var rising = 0
		var exactlyMinusKey = 0

		for (file in SkinningCorpus.cmo3Files) {
			val puppet = Cmo3Import.fromModelSource(Cmo3.read(file.readBytes()).root as? CModelSource ?: continue)
			val editorMade = puppet.parameters.filter { parameter -> parameter.id.raw.startsWith(editorMadeIdStart) }.associateBy { parameter -> parameter.id }
			var fileMeasured = 0

			for (bone in puppet.deformers.filterIsInstance<Deformer.Rotation>()) {
				val grid = bone.geometryGrid ?: continue
				val parameter = grid.axes.singleOrNull()?.let { axis -> editorMade[axis.parameterId] } ?: continue
				val keys = grid.axes.single().keys
				val angles = grid.cells.sortedBy { cell -> cell.coordinate.single() }.map { cell -> cell.form.angle }
				val defaultKey = keys.indexOfFirst { key -> key == parameter.default }

				if (defaultKey < 0) {
					continue
				}

				val turnByKey = keys.indices.map { keyIndex -> (keys[keyIndex] - parameter.default) to (angles[keyIndex] - angles[defaultKey]) }
				val slope = turnByKey.last().second - turnByKey.first().second
				measured++
				fileMeasured++

				if (slope < 0f) {
					falling++
				} else if (slope > 0f) {
					rising++
				}

				if (turnByKey.all { (key, turn) -> abs(turn + key) < EXACT_TOLERANCE_DEGREES }) {
					exactlyMinusKey++
				}
			}

			if (fileMeasured > 0) {
				println("[bone-angle-parameter] ${file.name}: ${editorMade.size} editor-made parameters, $fileMeasured bones keyed on one alone")
			}
		}

		if (measured == 0) {
			skipTest("no probed file holds a rotation deformer keyed on an editor-made angle parameter")
		}

		println("[bone-angle-parameter] $measured bones: $falling fall as the parameter rises, $rising rise, $exactlyMinusKey hold exactly minus the key")
		assertEquals(measured, falling, "every bone's stored angle falls as its editor-made parameter rises")
	}

	private companion object {
		/** How far a stored turn may sit from minus its key and still count as the editor's own number, in degrees. */
		const val EXACT_TOLERANCE_DEGREES = 1e-3f
	}
}