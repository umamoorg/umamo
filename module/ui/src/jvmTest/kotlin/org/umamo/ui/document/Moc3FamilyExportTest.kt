package org.umamo.ui.document

import org.umamo.format.moc3.Moc3
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Tests that an exported MOC3 family re-imports cleanly through [buildMoc3Document]: manifest
 * references, atlas page paths, cdi3 display names, and retained sidecars.
 *
 * Runs in memory via `readRelative`.  Gated on `-Dmoc3.sample`; self-skips without it.
 */
class Moc3FamilyExportTest {
	private val sample: File? = System.getProperty("moc3.sample")?.let(::File)?.takeIf { it.isFile }

	/**
	 * Imports the sample, exports its family, and re-imports the bundle.
	 *
	 * @param String basename The base name to export under.
	 * @return Pair The source and re-imported documents.  Skips the test when the sample is absent.
	 */
	private fun roundTrip(basename: String): Pair<Moc3Document, Moc3Document> {
		val sampleFile = sample ?: skipTest("moc3.sample not present")
		val directory = sampleFile.parentFile
		val sourceName = sampleFile.name
		val source =
			buildMoc3Document(sampleFile.path, sourceName, sampleFile.readBytes()) { reference ->
				File(directory, reference).takeIf { it.isFile }?.readBytes()
			}
		val loaded = assertIs<DocumentLoad.Loaded>(source).document as Moc3Document

		// Run through the production export policy to test its actual rules.
		val bundle = prepareMoc3Export(loaded, loaded.puppet, loaded.textures, "$basename.moc3")
		val byName = bundle.files.associate { file -> file.name to file.bytes }
		val reimported =
			buildMoc3Document("$basename.moc3", "$basename.moc3", byName.getValue("$basename.moc3")) { reference ->
				byName[reference]
			}

		return loaded to (assertIs<DocumentLoad.Loaded>(reimported).document as Moc3Document)
	}

	@Test
	fun theExportedFamilyReimports() {
		val (source, reimported) = roundTrip("Exported")
		assertEquals(source.puppet.drawables.size, reimported.puppet.drawables.size, "drawable count")
		assertEquals(source.puppet.parts.size, reimported.puppet.parts.size, "part count")
		assertEquals(source.puppet.deformers.size, reimported.puppet.deformers.size, "deformer count")
		assertEquals(source.puppet.parameters.size, reimported.puppet.parameters.size, "parameter count")
		assertEquals(source.atlasPages.size, reimported.atlasPages.size, "atlas page count")
	}

	@Test
	fun displayNamesSurviveTheFamily() {
		val (source, reimported) = roundTrip("Exported")
		// Compare by id because export re-orders parts (pre-order) and deformers (parent-first).
		assertEquals(
			source.puppet.drawables.associate { it.id to it.name },
			reimported.puppet.drawables.associate { it.id to it.name },
			"art-mesh display names - the cdi3's ArtMeshes array is the only thing carrying these",
		)
		assertEquals(
			source.puppet.parts.associate { it.id to it.name },
			reimported.puppet.parts.associate { it.id to it.name },
			"part names",
		)
		assertEquals(
			source.puppet.parameters.associate { it.id to it.name },
			reimported.puppet.parameters.associate { it.id to it.name },
			"parameter names",
		)
		assertEquals(
			source.puppet.parameterLinks,
			reimported.puppet.parameterLinks,
			"combined-parameter pairs",
		)
	}

	@Test
	fun retainedSidecarsAreReemittedVerbatim() {
		val (source, reimported) = roundTrip("Exported")
		// Key by (kind, fileName) to verify both value equality and manifest section classification.
		assertEquals(
			source.sidecars.associate { sidecar -> (sidecar.kind to sidecar.fileName) to sidecar.text },
			reimported.sidecars.associate { sidecar -> (sidecar.kind to sidecar.fileName) to sidecar.text },
			"the sidecars must come back byte-identical, under the same manifest sections",
		)
	}

	@Test
	fun theManifestNamesOnlyFilesTheBundleContains() {
		val sampleFile = sample ?: skipTest("moc3.sample not present")
		val directory = sampleFile.parentFile
		val loaded =
			assertIs<DocumentLoad.Loaded>(
				buildMoc3Document(sampleFile.path, sampleFile.name, sampleFile.readBytes()) { reference ->
					File(directory, reference).takeIf { it.isFile }?.readBytes()
				},
			).document as Moc3Document
		val bundle = prepareMoc3Export(loaded, loaded.puppet, loaded.textures, "Exported.moc3")
		val names = bundle.files.map { file -> file.name }.toSet()
		val manifest = Moc3.readModel3(bundle.files.first { it.name == "Exported.model3.json" }.bytes.decodeToString())
		val references =
			buildList {
				add(manifest.fileReferences.moc)
				addAll(manifest.fileReferences.textures)
				manifest.fileReferences.pose?.let(::add)
				manifest.fileReferences.physics?.let(::add)
				manifest.fileReferences.userData?.let(::add)
				manifest.fileReferences.displayInfo?.let(::add)
				manifest.fileReferences.expressions?.forEach { expression -> add(expression.file) }
				manifest.fileReferences.motions?.values?.forEach { motions ->
					motions.forEach { motion -> add(motion.file) }
				}
			}
		assertTrue(references.isNotEmpty(), "the manifest must reference something")

		for (reference in references) {
			assertContains(names, reference, "the manifest names $reference, which the bundle does not contain")
		}

		// Non-file sections have no PuppetModel representation and must survive the round trip.
		assertEquals(loaded.manifest.groups, manifest.groups, "auto-wiring groups")
		assertEquals(loaded.manifest.hitAreas, manifest.hitAreas, "hit areas")
	}
}