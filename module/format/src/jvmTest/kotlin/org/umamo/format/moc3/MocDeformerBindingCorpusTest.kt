package org.umamo.format.moc3

import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.Section
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Corpus tests for duplicated deformer keyform bindings: MOC3 §5.6 s12 (unified) against s19/s25
 * (per type).  Verifies both decoding and baking keep the two columns consistent.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6 s12</a>
 */
class MocDeformerBindingCorpusTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	private fun samples(): List<File> =
		samplesDir?.walkTopDown()?.filter { it.isFile && it.extension == "moc3" }?.sortedBy { it.name }?.toList()
			?: emptyList()

	/**
	 * Asserts the per-type binding kept by `MocDecoder` matches the unified s12 column.
	 */
	@Test
	fun decodedKeyformBindingMatchesTheUnifiedSection() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping decoded deformer binding test")
		}

		for (file in files) {
			val model = MocCodec.read(file.readBytes())
			val document = Moc3.decode(model)
			val unified = model.sections.intArray(Section.DEFORMER_KEYFORM_BINDING)
			assertEquals(document.deformers.size, unified.size, "${file.name}: s12 covers every deformer")

			for ((deformerIndex, deformer) in document.deformers.withIndex()) {
				assertEquals(
					unified[deformerIndex],
					deformer.keyformBindingIndex,
					"${file.name}: deformer $deformerIndex decoded binding matches s12",
				)
			}
		}
	}

	/**
	 * Reverses deformer order before baking and asserts the unified and per-type binding columns
	 * remain aligned across file order and type-local indices.
	 */
	@Test
	fun bakedKeyformBindingColumnsAgree() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping baked deformer binding test")
		}

		for (file in files) {
			val original = MocCodec.read(file.readBytes())
			val document = Moc3.decode(original)

			if (document.deformers.isEmpty()) {
				continue
			}

			val reordered =
				MocDocument(
					version = document.version,
					canvas = document.canvas,
					parameters = document.parameters,
					keyformBindings = document.bindings.associateBy { binding -> binding.index },
					parts = document.parts,
					deformers = document.deformers.reversed(),
					artMeshes = document.artMeshes,
					glues = document.glues,
					renderOrderGroups = document.renderOrderGroups,
					blendShapes = document.blendShapes,
					offscreens = document.offscreens,
					keyPositionsHasParameterUnion = document.keyPositionsHasParameterUnion,
				)
			val baked = MocCodec.read(Moc3.bake(original, reordered))
			val unified = baked.sections.intArray(Section.DEFORMER_KEYFORM_BINDING)
			val warpBindings = baked.sections.intArray(Section.WARP_KEYFORM_BINDING)
			val rotationBindings = baked.sections.intArray(Section.ROTATION_KEYFORM_BINDING)
			val types = baked.sections.intArray(Section.DEFORMER_TYPE)
			val localIndices = baked.sections.intArray(Section.DEFORMER_LOCAL_INDEX)

			for (deformerIndex in reordered.deformers.indices) {
				// Type 0 is a warp, anything else a rotation; the per-type column is addressed by s18.
				val perType =
					if (types[deformerIndex] == 0) {
						warpBindings[localIndices[deformerIndex]]
					} else {
						rotationBindings[localIndices[deformerIndex]]
					}
				assertEquals(
					reordered.deformers[deformerIndex].keyformBindingIndex,
					unified[deformerIndex],
					"${file.name}: baked deformer $deformerIndex s12 carries the document's binding",
				)
				assertEquals(
					unified[deformerIndex],
					perType,
					"${file.name}: baked deformer $deformerIndex s12 disagrees with its per-type column",
				)
			}
		}
	}
}