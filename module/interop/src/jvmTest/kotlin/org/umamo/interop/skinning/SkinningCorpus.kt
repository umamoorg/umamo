package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.Cmo3ImportedDocument
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.PuppetModel
import java.io.File

/*
 * The corpus the skinning probe runs over, read once and shared by its test classes.  It reads files and
 * system properties, so the other support files see only the parsed graphs and puppets.
 */

/**
 * One CMO3 of the corpus after detection.
 *
 * @property String                name   The file name without its extension.
 * @property SkinningSurvey        survey What the detector found.
 * @property PuppetModel?          puppet The puppet imported as the file stores it, kept only for a file that holds a chain.
 * @property Cmo3ImportedDocument? lifted The same file imported with its chains lifted, for a file that holds one.
 */
class SkinningCorpusFile(val name: String, val survey: SkinningSurvey, val puppet: PuppetModel?, val lifted: Cmo3ImportedDocument?)

/**
 * One MOC3 of the corpus, imported with its rest meshes in canvas space.
 *
 * @property String      name   The file name without its extension.
 * @property PuppetModel puppet The imported puppet.
 */
class SkinningMocFile(val name: String, val puppet: PuppetModel)

/**
 * The shared corpus: every `cmo3.probe` file surveyed, and every MOC3 under `moc3.samples` that holds glue.
 */
object SkinningCorpus {
	/** Every readable CMO3 the `cmo3.probe` property lists, sorted by name. */
	val cmo3Files: List<File> by lazy {
		System.getProperty("cmo3.probe")
			?.split(',')
			?.map { entry -> File(entry.trim()) }
			?.filter { file -> file.isFile }
			?.sortedBy { file -> file.name }
			.orEmpty()
	}

	/** Every CMO3, surveyed, with the puppet kept for the files that hold a chain. */
	val files: List<SkinningCorpusFile> by lazy {
		cmo3Files.mapNotNull { file ->
			val root = Cmo3.read(file).root as? CModelSource ?: return@mapNotNull null
			val survey = surveySkinning(root)
			val puppet = if (survey.chains.isNotEmpty()) Cmo3Import.fromModelSource(root) else null
			val lifted = if (survey.chains.isNotEmpty()) Cmo3Import.importModelSource(root, liftSkinning = true) else null
			SkinningCorpusFile(file.nameWithoutExtension, survey, puppet, lifted)
		}
	}

	/** The files that hold at least one chain. */
	val skinnedFiles: List<SkinningCorpusFile> by lazy { files.filter { file -> file.puppet != null } }

	/** Every MOC3 under the `moc3.samples` tree that holds glue, outside `work/`, by name. */
	val mocFiles: List<SkinningMocFile> by lazy {
		val root = System.getProperty("moc3.samples")?.let(::File)?.takeIf { directory -> directory.isDirectory } ?: return@lazy emptyList()

		root.walkTopDown()
			.filter { file -> file.isFile && file.extension == "moc3" && file.parentFile?.name != "work" }
			.sortedBy { file -> file.nameWithoutExtension }
			.mapNotNull { file ->
				val imported = Moc3Import.fromMocDocument(Moc3.read(file.readBytes()), null)

				if (imported.glues.isEmpty()) {
					return@mapNotNull null
				}

				SkinningMocFile(file.nameWithoutExtension, restMeshesToCanvasSpace(imported))
			}.toList()
	}
}