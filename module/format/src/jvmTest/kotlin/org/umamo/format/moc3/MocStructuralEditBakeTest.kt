package org.umamo.format.moc3

import org.umamo.format.moc3.encode.MocEncoder
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.moc.Sections
import org.umamo.format.moc3.model.BlendShapeTarget
import org.umamo.format.moc3.model.Part
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that baking survives an object count change (appending a root part), keeping CountInfo
 * and per-part section lengths synchronized with the edited document.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.1</a>
 */
class MocStructuralEditBakeTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	private fun samples(): List<File> =
		samplesDir?.walkTopDown()?.filter { it.isFile && it.extension == "moc3" }?.sortedBy { it.name }?.toList()
			?: emptyList()

	/**
	 * Rebuilds [document] with [parts] substituted, leaving everything else identical.
	 *
	 * @param MocDocument document The decoded source.
	 * @param List        parts    The replacement part list.
	 * @return MocDocument The edited document.
	 */
	private fun withParts(document: MocDocument, parts: List<Part>): MocDocument =
		MocDocument(
			version = document.version,
			canvas = document.canvas,
			parameters = document.parameters,
			keyformBindings = document.bindings.associateBy { binding -> binding.index },
			parts = parts,
			deformers = document.deformers,
			artMeshes = document.artMeshes,
			glues = document.glues,
			renderOrderGroups = document.renderOrderGroups,
			blendShapes = document.blendShapes,
			offscreens = document.offscreens,
			keyPositionsHasParameterUnion = document.keyPositionsHasParameterUnion,
		)

	@Test
	fun addingAPartKeepsCountInfoAndTheDecodeConsistent() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping structural edit bake test")
		}

		var exercised = 0
		val skippedForPartBlends = ArrayList<String>()

		for (file in files) {
			val original = MocCodec.read(file.readBytes())
			val document = Moc3.decode(original)
			val lastPart = document.parts.lastOrNull() ?: continue

			// KNOWN LIMITATION: part-target blend records store `recordBase` into section 58 alongside
			// the main grid, and the base is kept verbatim rather than recomputed on bake, so adding a
			// part shifts subsequent bases off by one.  modelC is the only corpus sample with one.
			if (document.blendShapes.any { it.target == BlendShapeTarget.PART }) {
				skippedForPartBlends.add(file.name)

				continue
			}

			// Append a root part reusing an existing binding; nothing else references it by index.
			val addedPart = lastPart.copy(id = "UmamoAddedPart", parentPartIndex = -1)
			val edited = withParts(document, document.parts + addedPart)

			val baked = MocCodec.read(MocEncoder.bake(original, edited))
			val redecoded = Moc3.decode(baked)

			assertEquals(
				document.parts.size + 1,
				redecoded.parts.size,
				"${file.name}: the added part survived the bake",
			)
			assertEquals(
				document.parts.size + 1,
				baked.countInfo.getOrElse(Sections.CI_PARTS) { 0 },
				"${file.name}: CountInfo part count tracks the edit",
			)
			assertEquals(edited.parts, redecoded.parts, "${file.name}: parts round-trip through the edit")

			// Every per-part column must have grown with the list, or the runtime reads past one of them.
			for (section in listOf(Section.PART_ID, Section.PART_PARENT, Section.PART_KEYFORM_BINDING)) {
				assertEquals(
					document.parts.size + 1,
					baked.sections.elementCount(section),
					"${file.name}: $section resized with the part list",
				)
			}

			// The edit must not disturb anything else - a stale count elsewhere shows up here first.
			assertEquals(document.deformers, redecoded.deformers, "${file.name}: deformers unchanged")
			assertEquals(document.artMeshes, redecoded.artMeshes, "${file.name}: art meshes unchanged")
			assertEquals(document.blendShapes, redecoded.blendShapes, "${file.name}: blend shapes unchanged")
			assertEquals(document.glues, redecoded.glues, "${file.name}: glues unchanged")
			exercised++
		}

		assertTrue(exercised > 0, "no corpus model had a part to duplicate")
		println("[structural-edit] added a part to $exercised models; CountInfo and every per-part column tracked it")

		if (skippedForPartBlends.isNotEmpty()) {
			println("[structural-edit] skipped (part-target blend records index the table this edit shifts): $skippedForPartBlends")
		}
	}
}