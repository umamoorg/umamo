package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.interop.ExportFormat
import org.umamo.interop.ExportReport
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.storage.platformFileFromSavedPath
import kotlin.io.path.createDirectories
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Tests [existingBundleFiles] and [writeMoc3Bundle] against a real temporary directory to exercise
 * FileKit path resolution.
 */
class Moc3DocumentWriterTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	/**
	 * A bundle whose family is a moc, a manifest, and one subfoldered texture page.
	 *
	 * @param String basename The family base name.
	 * @return Bundle The bundle; only the names matter here.
	 */
	private fun bundleOf(basename: String): Moc3Sidecars.Bundle {
		val mocFileName = "$basename.moc3"

		return Moc3Sidecars.Bundle(
			files =
				listOf(
					Moc3Sidecars.BundleFile(mocFileName, byteArrayOf(1)),
					Moc3Sidecars.BundleFile("$basename.model3.json", byteArrayOf(2)),
					Moc3Sidecars.BundleFile("$basename.2048/texture_00.png", byteArrayOf(3)),
				),
			mocFileName = mocFileName,
			report = ExportReport(ExportFormat.Moc3, emptyList()),
		)
	}

	@Test
	fun anEmptyDestinationReportsNothingToOverwrite() {
		val directory = temporaryFolder.root.toPath()
		val destination = platformFileFromSavedPath(directory.resolve("Model.moc3").toString())

		assertEquals(emptyList(), existingBundleFiles(destination, bundleOf("Model")))
	}

	@Test
	fun everyExistingFamilyFileIsReported() {
		// Includes a subfoldered texture, which the native save dialog does not warn about.
		val directory = temporaryFolder.root.toPath()
		directory.resolve("Model.moc3").writeBytes(byteArrayOf(9))
		directory.resolve("Model.model3.json").writeBytes(byteArrayOf(9))
		directory.resolve("Model.2048").createDirectories()
		directory.resolve("Model.2048/texture_00.png").writeBytes(byteArrayOf(9))
		val destination = platformFileFromSavedPath(directory.resolve("Model.moc3").toString())

		assertEquals(
			listOf("Model.moc3", "Model.model3.json", "Model.2048/texture_00.png"),
			existingBundleFiles(destination, bundleOf("Model")),
			"every colliding family member is named, in bundle order",
		)
	}

	@Test
	fun anUnrelatedNeighborIsNotReported() {
		val directory = temporaryFolder.root.toPath()
		directory.resolve("Other.model3.json").writeBytes(byteArrayOf(9))
		val destination = platformFileFromSavedPath(directory.resolve("Model.moc3").toString())

		assertEquals(emptyList(), existingBundleFiles(destination, bundleOf("Model")))
	}

	@Test
	fun aWrittenFamilyLeavesNothingOut() =
		runBlocking {
			val directory = temporaryFolder.root.toPath()
			val destination = platformFileFromSavedPath(directory.resolve("Model.moc3").toString())
			val bundle = bundleOf("Model")

			assertEquals(emptyList(), writeMoc3Bundle(destination, bundle))

			for (file in bundle.files) {
				assertContentEquals(file.bytes, directory.resolve(file.name).readBytes(), file.name)
			}
		}

	@Test
	fun aSiblingThatCannotBeWrittenIsNamedAndTheOthersStillLand() =
		runBlocking {
			val directory = temporaryFolder.root.toPath()
			// A file where the texture folder goes, so the folder cannot be created.
			directory.resolve("Model.2048").writeBytes(byteArrayOf(9))
			val destination = platformFileFromSavedPath(directory.resolve("Model.moc3").toString())

			assertEquals(listOf("Model.2048/texture_00.png"), writeMoc3Bundle(destination, bundleOf("Model")))

			assertContentEquals(byteArrayOf(1), directory.resolve("Model.moc3").readBytes())
			assertContentEquals(byteArrayOf(2), directory.resolve("Model.model3.json").readBytes())
		}
}