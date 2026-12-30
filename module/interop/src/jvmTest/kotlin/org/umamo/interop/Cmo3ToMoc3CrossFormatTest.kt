package org.umamo.interop

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.fidelity.DivergenceAspect
import org.umamo.interop.fidelity.FidelityGate
import org.umamo.interop.fidelity.FidelityLedger
import org.umamo.interop.fidelity.MocAttribute
import org.umamo.interop.fidelity.MocObjectKind
import org.umamo.interop.fidelity.compareMocDocuments
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.partByDrawable
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Compares Umamo's CMO3-to-MOC3 export against the official Cubism Editor's own bake across corpus
 * twins (same model saved as `.cmo3` and baked to `.moc3`).
 *
 * Both documents are matched by id and compared via `compareMocDocuments`.  Texture page indices
 * are excluded because CMO3 stores no per-drawable page index; UVs are still compared.  Object
 * order is ignored.
 *
 * Gated on `cmo3.probe` and `moc3.samples`, paired by base name; skips when no pair exists.
 */
class Cmo3ToMoc3CrossFormatTest {
	/**
	 * The corpus twins, keyed by base name.
	 *
	 * @return List Each (base name, cmo3, moc3) triple the corpus can pair.
	 */
	private fun twins(): List<Triple<String, File, File>> {
		val cmo3Files =
			System.getProperty("cmo3.probe")
				?.split(',')
				?.map { path -> File(path.trim()) }
				?.filter { file -> file.isFile }
				?.associateBy { file -> file.nameWithoutExtension }
				.orEmpty()
		val moc3Files =
			System.getProperty("moc3.samples")
				?.let(::File)
				?.takeIf { directory -> directory.isDirectory }
				?.walkTopDown()
				?.filter { file -> file.isFile && file.extension == "moc3" && file.parentFile?.name != "work" }
				?.associateBy { file -> file.nameWithoutExtension }
				.orEmpty()

		return cmo3Files.keys
			.intersect(moc3Files.keys)
			.sorted()
			.map { name -> Triple(name, cmo3Files.getValue(name), moc3Files.getValue(name)) }
	}

	/**
	 * Exports [cmo3File]'s rig at [baked]'s own version, so the comparison is version-for-version, and
	 * reads the written file back.
	 *
	 * @param File        cmo3File The source CMO3.
	 * @param MocDocument baked    The editor's bake of the same model.
	 * @return Pair The imported rig, and our lowering of it as written.
	 */
	private fun exportedFrom(cmo3File: File, baked: MocDocument): Pair<PuppetModel, MocDocument> {
		val model = Cmo3.read(cmo3File)
		val root = model.root as? CModelSource ?: error("${cmo3File.name}: root is not a CModelSource")
		val imported = Cmo3Import.fromModelSource(root)

		return imported to Moc3.read(Moc3.write(Moc3Export.toMocDocument(imported, baked.version).document))
	}

	@Test
	fun everyTwinLowersToTheSameStructure() {
		val twins = twins()

		if (twins.isEmpty()) {
			skipTest("no cmo3/moc3 twins in the corpus; skipping cross-format comparison")
		}

		val failures = ArrayList<String>()
		val ledger = FidelityLedger(FidelityGate.CMO3_TO_MOC3_VS_EDITOR)
		val differentRevisions = ArrayList<String>()
		var compared = 0

		for ((name, cmo3File, moc3File) in twins) {
			val baked = Moc3.read(moc3File.readBytes())
			val (source, ours) =
				runCatching { exportedFrom(cmo3File, baked) }.getOrElse { failure ->
					failures.add("$name: the CMO3 would not lower to a moc ($failure)")

					continue
				}
			// Skip twin pairs baked from different revisions of the same project.
			val bakedMeshIds = baked.artMeshes.map { it.id }.toSet()
			val missingMeshes = bakedMeshIds - ours.artMeshes.map { it.id }.toSet()

			if (missingMeshes.size > bakedMeshIds.size / 10) {
				differentRevisions.add("$name (${missingMeshes.size}/${bakedMeshIds.size} art meshes absent)")

				continue
			}

			compared++
			// The official bake omits hidden objects by default; Moc3Export's default keeps them with the
			// visibility flag clear, so extra ids are allowed only when hidden in the source.
			val hiddenParts = source.parts.filterNot { part -> part.isVisible }.mapTo(HashSet()) { it.id.raw }
			val hiddenDrawables =
				source.drawables
					.filterNot { drawable -> drawable.isVisible }
					.mapTo(HashSet()) { drawable -> drawable.id.raw }
			val partByDrawable = source.partByDrawable()
			val hiddenByPart =
				source.drawables
					.filter { drawable -> partByDrawable[drawable.id]?.raw in hiddenParts }
					.mapTo(HashSet()) { drawable -> drawable.id.raw }
			val divergences =
				compareMocDocuments(baked, ours, ignoredAttributes = setOf(MocAttribute.TEXTURE)).filterNot { divergence ->
					divergence.aspect == DivergenceAspect.Extra &&
						(
							(divergence.kind == MocObjectKind.ART_MESH && (divergence.id in hiddenDrawables || divergence.id in hiddenByPart)) ||
								(divergence.kind == MocObjectKind.PART && divergence.id in hiddenParts)
						)
				}
			ledger.record(name, divergences)
		}

		assertTrue(compared > 0, "no twin could be lowered")
		assertTrue(
			differentRevisions.size < twins.size / 2,
			"most corpus twins are no longer the same revision, so this gate has stopped testing anything: " +
				differentRevisions,
		)
		ledger.tallyLines().forEach(::println)
		failures.addAll(ledger.problems())
		println(
			"[cross-format] $compared cmo3/moc3 twins compared, ${failures.size} divergences" +
				(if (differentRevisions.isEmpty()) "" else "; skipped as different revisions: $differentRevisions"),
		)
		assertEquals(emptyList(), failures.take(25), "our lowering disagrees with the editor's bake")
	}
}