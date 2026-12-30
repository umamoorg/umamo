package org.umamo.format.moc3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.ACDeformerSource
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDeformerSourceSet
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CPartSource
import org.umamo.format.cmo3.model.gen.CPartSourceSet
import org.umamo.format.cmo3.model.identity.Id
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.MocModel
import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.moc.Sections
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies which half of each paired MOC3 boolean flag column carries visibility by joining CMO3
 * files against their baked MOC3 twins: parts (s7, s8), deformers (s13, s14), and art meshes
 * (s37, s38).
 *
 * Only the first column of each pair ever deviates from 1 (Azxiana hides 7 of 623 deformers in
 * s13; miku_verycursed hides 3 of 100 art meshes in s37).  The join checks `s37 == 0` implies
 * hidden, since Cubism normally drops hidden objects on bake (e.g. EricaTamamo, modelD, miku) and
 * twins can drift (modelE).  Deformers (Azxiana has no twin) and parts (no twin keeps a hidden
 * part) remain inferred from the art-mesh pair.
 *
 * Umamo exposes dropping hidden parts/drawables via Moc3ExportOptions in :interop, and writes kept
 * hidden objects with their first flag set to 0.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
class PairedVisibilityFlagProbeTest {
	private val cmo3Probes: List<File> =
		System.getProperty("cmo3.probe")?.split(',')?.map(::File)?.filter { it.isFile }.orEmpty()
	private val moc3SamplesDir: File? =
		System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	/** One paired-flag column group: its id column, its two flag columns, and the object count. */
	private data class FlagPair(
		val label: String,
		val countInfoField: Int,
		val idSection: Section,
		val firstFlagSection: Section,
		val secondFlagSection: Section,
	)

	private val flagPairs =
		listOf(
			FlagPair("part", Sections.CI_PARTS, Section.PART_ID, Section.PART_VISIBLE_ARTMESHES, Section.PART_VISIBLE_DEFORMERS),
			FlagPair("deformer", Sections.CI_DEFORMERS, Section.DEFORMER_ID, Section.DEFORMER_IS_VISIBLE, Section.DEFORMER_IS_ENABLED),
			FlagPair("artMesh", Sections.CI_DRAWABLES, Section.ARTMESH_ID, Section.ARTMESH_IS_VISIBLE, Section.ARTMESH_IS_ENABLED),
		)

	/**
	 * Reads a flag column, or null when the file does not carry it for this object kind.
	 *
	 * @param MocModel model   The parsed container.
	 * @param Section  section The flag column.
	 * @param Int      count   The object count the column should cover.
	 * @return IntArray? The values, or null when absent or short.
	 */
	private fun flagColumn(model: MocModel, section: Section, count: Int): IntArray? =
		model.sections.intArray(section).takeIf { it.size == count }

	/**
	 * Flattens a serializer collection payload into its elements.
	 *
	 * @param Any? collection The raw collection field value.
	 * @return List<Any?> The contained elements, empty when absent.
	 */
	private fun elements(collection: Any?): List<Any?> =
		when (collection) {
			is Map<*, *> -> collection.values.toList()
			is Iterable<*> -> collection.toList()
			is Array<*> -> collection.toList()
			else -> emptyList()
		}

	@Test
	fun firstFlagOfEachPairCarriesVisibility() {
		if (cmo3Probes.isEmpty() || moc3SamplesDir == null) {
			skipTest("cmo3.probe / moc3.samples not both present; skipping paired visibility flag probe")
		}

		val mocByName =
			moc3SamplesDir.walkTopDown().filter { it.isFile && it.extension == "moc3" }
				.associateBy { it.nameWithoutExtension }
		val twins = cmo3Probes.mapNotNull { cmo3 -> mocByName[cmo3.nameWithoutExtension]?.let { cmo3 to it } }

		if (twins.isEmpty()) {
			skipTest("no CMO3/MOC3 twins in the corpus; skipping paired visibility flag probe")
		}

		var joinedDeviations = 0

		for ((cmo3File, moc3File) in twins.sortedBy { it.first.name }) {
			val root = Cmo3.read(cmo3File).root as? CModelSource ?: continue
			val model = MocCodec.read(moc3File.readBytes())
			val counts = model.countInfo

			// Each CMO3 source kind keyed by its authored id, which is also what the moc's id section holds.
			val hiddenIdsByKind =
				mapOf(
					"part" to
						elements((root.partSourceSet as? CPartSourceSet)?._sources)
							.filterIsInstance<CPartSource>()
							.filter { !it.isVisible }
							.mapNotNull { (it.id as? Id)?.idstr }
							.toSet(),
					"deformer" to
						elements((root.deformerSourceSet as? CDeformerSourceSet)?._sources)
							.filterIsInstance<ACDeformerSource>()
							.filter { !it.isVisible }
							.mapNotNull { (it.id as? Id)?.idstr }
							.toSet(),
					"artMesh" to
						elements((root.drawableSourceSet as? CDrawableSourceSet)?._sources)
							.filterIsInstance<CArtMeshSource>()
							.filter { !it.isVisible }
							.mapNotNull { (it.id as? Id)?.idstr }
							.toSet(),
				)

			for (pair in flagPairs) {
				val count = counts.getOrElse(pair.countInfoField) { 0 }

				if (count == 0) {
					continue
				}

				val ids = model.sections.idArray(pair.idSection).takeIf { it.size == count } ?: continue
				val firstFlag = flagColumn(model, pair.firstFlagSection, count) ?: continue
				val secondFlag = flagColumn(model, pair.secondFlagSection, count) ?: continue

				// The second column is always 1 across the corpus.
				val secondDeviations = secondFlag.count { it != 1 }
				assertEquals(
					0,
					secondDeviations,
					"${moc3File.name}: ${pair.label} ${pair.secondFlagSection} is not constant 1",
				)

				val flaggedHidden = ids.filterIndexed { index, _ -> firstFlag[index] == 0 }.toSet()
				val cmo3Hidden = hiddenIdsByKind.getValue(pair.label)
				val mocIds = ids.toSet()

				// One-directional: anything flagged 0 in the moc is hidden in the CMO3.
				assertEquals(
					emptySet(),
					flaggedHidden - cmo3Hidden,
					"${moc3File.name}: ${pair.label} ${pair.firstFlagSection} flags an object the CMO3 shows",
				)
				joinedDeviations += flaggedHidden.size

				if (flaggedHidden.isNotEmpty() || cmo3Hidden.isNotEmpty()) {
					println(
						"[flag-probe] ${moc3File.name} ${pair.label}: mocCount=$count " +
							"${pair.firstFlagSection}Zero=${flaggedHidden.size} " +
							"cmo3Hidden=${cmo3Hidden.size} " +
							"keptInMoc=${cmo3Hidden.intersect(mocIds).size} " +
							"droppedByBake=${(cmo3Hidden - mocIds).size}",
					)
				}
			}
		}

		// Guard against a vacuous pass; miku_verycursed exports its 3 hidden art meshes.
		assertEquals(
			3,
			joinedDeviations,
			"the paired-flag split was not exercised (expected miku_verycursed's 3 exported hidden meshes)",
		)
	}

	/**
	 * Checks across every corpus moc that the second column of each flag pair is constant 1 and only
	 * the first columns deviate.  Covers Azxiana's s13 deviation, which has no CMO3 twin.
	 */
	@Test
	fun onlySecondFlagsAreConstantAcrossTheWholeCorpus() {
		val samplesDir = moc3SamplesDir

		if (samplesDir == null) {
			skipTest("moc3.samples not present; skipping paired flag census")
		}

		// Exclude work/ (our own bake outputs) so only editor-written files are checked.
		val files =
			samplesDir
				.walkTopDown()
				.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
				.sortedBy { it.name }
				.toList()

		if (files.isEmpty()) {
			skipTest("no corpus moc3 files; skipping paired flag census")
		}

		val firstColumnDeviations = HashMap<String, Int>()

		for (file in files) {
			val model = MocCodec.read(file.readBytes())
			val counts = model.countInfo

			for (pair in flagPairs) {
				val count = counts.getOrElse(pair.countInfoField) { 0 }

				if (count == 0) {
					continue
				}

				val firstFlag = flagColumn(model, pair.firstFlagSection, count) ?: continue
				val secondFlag = flagColumn(model, pair.secondFlagSection, count) ?: continue
				assertEquals(
					0,
					secondFlag.count { it != 1 },
					"${file.name}: ${pair.label} ${pair.secondFlagSection} is not constant 1",
				)
				val zeros = firstFlag.count { it == 0 }

				if (zeros > 0) {
					firstColumnDeviations["${file.name} ${pair.label} ${pair.firstFlagSection}"] = zeros
					println("[flag-census] ${file.name} ${pair.label}: ${pair.firstFlagSection} zero on $zeros/$count")
				}
			}
		}

		// Pinned corpus deviations; Azxiana is the sole evidence for the deformer pair split.
		assertEquals(
			mapOf(
				"Azxiana.moc3 deformer DEFORMER_IS_VISIBLE" to 7,
				"miku_verycursed.moc3 artMesh ARTMESH_IS_VISIBLE" to 3,
			),
			firstColumnDeviations,
			"corpus flag deviations changed",
		)
	}
}