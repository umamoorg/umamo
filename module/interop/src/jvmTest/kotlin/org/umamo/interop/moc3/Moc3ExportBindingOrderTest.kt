package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies two ordering invariants of reference-free MOC3 export: binding indices are assigned in
 * lowering order, and offscreen keyform rows match the owner part's bundle row count.
 *
 * Skips when `moc3.samples` is absent.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
class Moc3ExportBindingOrderTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	private fun samples(): List<File> =
		samplesDir
			?.walkTopDown()
			// work/ holds our own bake outputs - same models, no new coverage.
			?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
			?.sortedBy { it.name }
			?.toList()
			.orEmpty()

	@Test
	fun bindingIndicesAreAssignedInLoweringOrder() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping export binding-order gate")
		}

		val failures = ArrayList<String>()
		var covered = 0

		for (file in files) {
			val source = Moc3.decode(MocCodec.read(file.readBytes()))
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			val exported = Moc3Export.toMocDocument(puppet, source.version).document
			covered++

			// Index 0 is reserved for the empty-axis static binding.
			val firstBinding = exported.bindings.firstOrNull()

			if (firstBinding == null || firstBinding.index != 0 || firstBinding.axes.isNotEmpty()) {
				failures.add("${file.name}: binding 0 is not the reserved empty-axis record (got $firstBinding)")
			}

			// Each newly seen binding index must increase monotonically in lowering order; gaps are valid.
			val seen = HashSet<Int>()
			var highestSoFar = -1
			val walk =
				exported.parts.map { "part ${it.id}" to it.keyformBindingIndex } +
					exported.deformers.map { "deformer ${it.id}" to it.keyformBindingIndex } +
					exported.artMeshes.map { "artMesh ${it.id}" to it.keyformBindingIndex } +
					exported.glues.map { "glue ${it.id}" to it.keyformBindingIndex }

			for ((subject, bindingIndex) in walk) {
				if (bindingIndex == 0 || !seen.add(bindingIndex)) {
					continue
				}

				if (bindingIndex < highestSoFar) {
					failures.add(
						"${file.name}: $subject introduces binding $bindingIndex after $highestSoFar - " +
							"the lowering ran out of order",
					)
				}

				highestSoFar = maxOf(highestSoFar, bindingIndex)
			}
		}

		assertTrue(covered > 0, "no corpus model to check binding order against")
		println("[export-order] $covered models, binding numbering follows lowering order")
		assertEquals(emptyList(), failures.take(25), "export binding order diverged")
	}

	@Test
	fun offscreenKeyformRowsComeFromTheOwnerPartsBundle() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping offscreen row gate")
		}

		val failures = ArrayList<String>()
		var withOffscreens = 0
		var withMultiRowOffscreens = 0

		for (file in files) {
			val source = Moc3.decode(MocCodec.read(file.readBytes()))
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			val exported = Moc3Export.toMocDocument(puppet, source.version).document

			if (exported.offscreens.isEmpty()) {
				continue
			}

			withOffscreens++

			for ((offscreenIndex, offscreen) in exported.offscreens.withIndex()) {
				val ownerPart = exported.parts.getOrNull(offscreen.ownerPartIndex)

				if (ownerPart == null) {
					failures.add("${file.name}: offscreen $offscreenIndex names part ${offscreen.ownerPartIndex}, which does not exist")

					continue
				}

				if (ownerPart.drawOrderKeyforms.size > 1) {
					withMultiRowOffscreens++
				}

				if (offscreen.keyforms.size != ownerPart.drawOrderKeyforms.size) {
					failures.add(
						"${file.name}: offscreen on ${ownerPart.id} has ${offscreen.keyforms.size} rows but its " +
							"owner part's grid has ${ownerPart.drawOrderKeyforms.size} - the part bundle did not reach it",
					)
				}
			}
		}

		assertTrue(withOffscreens > 0, "no corpus model carries an offscreen")
		// Static owners collapse to one row regardless of bundle hand-off, so require a multi-row owner.
		assertTrue(
			withMultiRowOffscreens > 0,
			"every offscreen owner in this run was static - the part-bundle hand-off was not actually exercised",
		)
		println("[export-order] $withOffscreens models with offscreens, $withMultiRowOffscreens multi-row owners")
		assertEquals(emptyList(), failures.take(25), "offscreen keyform rows diverged from the owner part")
	}
}