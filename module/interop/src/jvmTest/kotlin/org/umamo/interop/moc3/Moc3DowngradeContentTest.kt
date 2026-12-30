package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.encode.MocEncoder
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.model.ArtMesh
import org.umamo.format.moc3.model.RotationDeformer
import org.umamo.format.moc3.model.WarpDeformer
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that downgrading exports omit every section and field unsupported by the target MOC3
 * version (MOC3.md section table floors).
 *
 * Skips when `moc3.samples` is absent.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §version gating</a>
 */
class Moc3DowngradeContentTest {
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
	fun aDowngradedExportCarriesNothingItsVersionCannotHold() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping downgrade content gate")
		}

		val failures = ArrayList<String>()
		var covered = 0

		for (file in files) {
			val source = Moc3.decode(MocCodec.read(file.readBytes()))
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)

			for (targetVersion in listOf(MocVersion.V30, MocVersion.V42)) {
				if (targetVersion.byteValue >= source.version.byteValue) {
					continue
				}

				val label = "${file.name} → ${targetVersion.name}"
				val exported = Moc3Export.toMocDocument(puppet, targetVersion).document
				covered++

				// Blend shapes arrived at moc v4, offscreen rendering at v6.
				if (targetVersion.byteValue < 4 && exported.blendShapes.isNotEmpty()) {
					failures.add("$label: carries ${exported.blendShapes.size} blend shapes below their v4 floor")
				}

				if (targetVersion.byteValue < 6 && exported.offscreens.isNotEmpty()) {
					failures.add("$label: carries ${exported.offscreens.size} offscreens below their v6 floor")
				}

				// Multiply/screen color tables arrived at v4; below v4 keyforms must store null.
				if (targetVersion.byteValue < 4) {
					val coloredObject =
						exported.deformers.firstOrNull { deformer ->
							when (deformer) {
								is WarpDeformer -> deformer.keyforms.any { it.multiplyColor != null || it.screenColor != null }
								is RotationDeformer -> deformer.keyforms.any { it.multiplyColor != null || it.screenColor != null }
							}
						}?.id
							?: exported.artMeshes.firstOrNull { mesh ->
								mesh.keyforms.any { it.multiplyColor != null || it.screenColor != null }
							}?.id

					if (coloredObject != null) {
						failures.add("$label: $coloredObject keeps a color channel below the v4 color floor")
					}

					val typedParameter = exported.parameters.firstOrNull { it.type != null }

					if (typedParameter != null) {
						failures.add("$label: parameter ${typedParameter.id} keeps a type below the v4 Parameter.Types floor")
					}
				}

				// The packed extended blend is v6-only (MOC3 v6 §5.6 s153).
				if (targetVersion.byteValue < 6) {
					val extended: ArtMesh? = exported.artMeshes.firstOrNull { it.extendedBlend != 0 }

					if (extended != null) {
						failures.add("$label: art mesh ${extended.id} keeps extendedBlend=${extended.extendedBlend} below its v6 floor")
					}
				}

				// Verify the downgraded document survives re-reading.
				MocCodec.read(MocEncoder.bakeFresh(targetVersion, exported))
			}
		}

		// Fail if no corpus model was above V30/V42 to exercise the downgrade path.
		assertTrue(covered > 0, "no export in this run actually downgraded - no corpus model was above V30/V42")
		println("[downgrade] $covered downgrading exports checked across ${files.size} models")
		assertEquals(emptyList(), failures.take(25), "a downgraded export kept what its version cannot hold")
	}
}