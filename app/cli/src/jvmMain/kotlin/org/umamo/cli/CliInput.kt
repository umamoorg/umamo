package org.umamo.cli

import org.umamo.format.FormatRegistry
import org.umamo.format.art.ArtReader
import org.umamo.format.art.SourceArt
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.json.Cdi3Json
import org.umamo.format.moc3.json.Model3Json
import org.umamo.format.raster.RasterCodec
import org.umamo.format.raster.rasterToSourceArt
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.PuppetModel
import java.io.File
import java.util.Locale

/*
 * Input routing shared by every subcommand: read a file, detect its format through the same
 * FormatRegistry the app uses, and (for moc3) discover the sibling family files through the
 * model3.json manifest.
 */

/** Canvas pixels past which a preview image is skipped rather than allocated. */
internal const val PREVIEW_PIXEL_CAP = 128_000_000

/** A loaded input file, branched by detected format. */
internal sealed interface LoadedInput {
	/** A CMO3 editor document. */
	class Cmo3Input(val model: Cmo3Model, val bytes: ByteArray) : LoadedInput

	/** A MOC3 runtime document plus whatever family files sat beside it. */
	class Moc3Input(val document: MocDocument, val family: Moc3Family) : LoadedInput

	/**
	 * Layered or flat source artwork: PSD, CLIP, KRA, or any of the flat raster formats read as a
	 * single-layer document.  It carries no rig, and the CLI never runs the source-art to PuppetModel
	 * bridge over it, so only the artwork-side commands (atlas, mesh) accept it.
	 */
	class SourceArtInput(val art: SourceArt, val file: File) : LoadedInput
}

/**
 * The MOC3 family files discovered around a moc: the manifest (when present), the display-info
 * sidecar, the texture files the manifest references, and the pass-through sidecar texts.
 *
 * @property File        mocFile      The .moc3 file itself.
 * @property Model3Json? manifest     The parsed model3.json, or null when none was found.
 * @property Cdi3Json?   displayInfo  The parsed cdi3.json, or null when absent.
 * @property List        textureFiles The manifest's texture files, resolved against its directory.
 * @property List        sidecars     Physics/pose/userdata texts, carried through verbatim.
 */
internal class Moc3Family(
	val mocFile: File,
	val manifest: Model3Json?,
	val displayInfo: Cdi3Json?,
	val textureFiles: List<File>,
	val sidecars: List<Moc3Sidecars.PassThroughSidecar>,
)

/**
 * Reads and format-detects one input file.  A .model3.json path is accepted as a moc3 input, with
 * the MOC3 resolved through the manifest's own file reference.
 *
 * @param String path The input file path.
 * @return LoadedInput The loaded, format-branched input.
 */
internal fun loadInput(path: String): LoadedInput {
	val inputFile = File(path)

	if (!inputFile.isFile) {
		throw CliUsageException("No such file: $path")
	}

	if (inputFile.name.lowercase(Locale.ROOT).endsWith(".model3.json")) {
		val manifest = Moc3.readModel3(inputFile.readText())
		val mocFile = File(inputFile.parentFile, manifest.fileReferences.moc)

		if (!mocFile.isFile) {
			throw CliUsageException("Manifest references a missing MOC3: ${mocFile.path}")
		}

		return loadMoc3(mocFile, manifestFile = inputFile, manifest = manifest)
	}

	val bytes = inputFile.readBytes()

	return when (val codec = FormatRegistry.detect(bytes, inputFile.name)) {
		Cmo3 -> LoadedInput.Cmo3Input(Cmo3.read(bytes), bytes)

		Moc3 -> loadMoc3(inputFile, manifestFile = null, manifest = null)

		is ArtReader -> LoadedInput.SourceArtInput(codec.read(bytes), inputFile)

		// A flat raster becomes a one-layer document, which is what makes `atlas cover.png` mean
		// something rather than being rejected for lacking layers.
		is RasterCodec -> LoadedInput.SourceArtInput(rasterToSourceArt(codec.read(bytes), inputFile.nameWithoutExtension), inputFile)

		else -> throw CliUsageException("Unsupported input format: $path (expected cmo3, moc3, model3.json, or source artwork)")
	}
}

/**
 * Loads a moc3 and discovers its family.  Without an explicit manifest the sibling
 * `<basename>.model3.json` is tried first, then any manifest in the directory whose moc reference
 * names this file.
 *
 * @param File        mocFile      The .moc3 file.
 * @param File?       manifestFile The manifest file, when the caller already has it.
 * @param Model3Json? manifest     The parsed manifest, when the caller already has it.
 * @return LoadedInput The moc3 input with its family.
 */
private fun loadMoc3(mocFile: File, manifestFile: File?, manifest: Model3Json?): LoadedInput.Moc3Input {
	val document = Moc3.read(mocFile.readBytes())
	val resolvedManifestFile =
		manifestFile
			?: File(mocFile.parentFile, Moc3Sidecars.basenameFor(mocFile.name) + ".model3.json").takeIf { candidate -> candidate.isFile }
			?: mocFile.parentFile
				?.listFiles { _, name -> name.lowercase(Locale.ROOT).endsWith(".model3.json") }
				?.firstOrNull { candidate ->
					runCatching { Moc3.readModel3(candidate.readText()).fileReferences.moc == mocFile.name }.getOrDefault(false)
				}
	val resolvedManifest = manifest ?: resolvedManifestFile?.let { file -> Moc3.readModel3(file.readText()) }
	// The same lookup the app's document loader runs, so both import a family with the same names, groups,
	// and links.  Without a manifest the sibling is still read from beside the moc.
	val familyDirectory = if (resolvedManifest != null) resolvedManifestFile?.parentFile else mocFile.parentFile
	val displayInfo =
		Moc3Sidecars.readDisplayInfo(
			resolvedManifest?.fileReferences?.displayInfo,
			Moc3Sidecars.basenameFor(mocFile.name),
			{ reference -> File(familyDirectory, reference).takeIf { file -> file.isFile }?.readBytes() },
		) { reference, failure ->
			System.err.println("Warning: ignoring unparseable $reference: ${failure.message}")
		}

	if (resolvedManifest == null) {
		return LoadedInput.Moc3Input(document, Moc3Family(mocFile, null, displayInfo, emptyList(), emptyList()))
	}

	val references = resolvedManifest.fileReferences
	val textureFiles = references.textures.map { reference -> File(familyDirectory, reference) }
	val sidecars =
		buildList {
			/**
			 * Adds a sidecar the manifest names to the list, when its file exists.
			 *
			 * @param Moc3Sidecars.SidecarKind kind      The sidecar's kind.
			 * @param String?                  reference The manifest's path to it, or null when the manifest names none.
			 */
			fun passThrough(kind: Moc3Sidecars.SidecarKind, reference: String?) {
				val file = reference?.let { relative -> File(familyDirectory, relative) } ?: return

				if (file.isFile) {
					add(Moc3Sidecars.PassThroughSidecar(kind, file.name, file.readText()))
				}
			}
			passThrough(Moc3Sidecars.SidecarKind.Physics, references.physics)
			passThrough(Moc3Sidecars.SidecarKind.Pose, references.pose)
			passThrough(Moc3Sidecars.SidecarKind.UserData, references.userData)
		}

	return LoadedInput.Moc3Input(document, Moc3Family(mocFile, resolvedManifest, displayInfo, textureFiles, sidecars))
}

/**
 * Imports a loaded input to the runtime PuppetModel - the exact import path the editor uses.
 *
 * A MOC3-origin puppet gets restMeshesToCanvasSpace (its rest meshes arrive in parent-deformer
 * space); a CMO3-origin one authors directly in canvas pixels and must NOT be rebased.
 *
 * @param LoadedInput loaded The loaded input.
 * @return PuppetModel The imported puppet, in canvas space.
 */
internal fun importPuppet(loaded: LoadedInput): PuppetModel =
	when (loaded) {
		is LoadedInput.Cmo3Input -> {
			Cmo3Import.fromModelSource(loaded.model.root as CModelSource)
		}

		is LoadedInput.Moc3Input -> {
			// Names, the parameter panel's groups, and the linked pairs live only in the cdi3, so an import
			// without one silently loses them all unless the operator is told.
			if (loaded.family.displayInfo == null) {
				System.err.println(
					"Warning: no readable cdi3.json for ${loaded.family.mocFile.name}; importing without display names, parameter groups, or linked parameters",
				)
			}

			restMeshesToCanvasSpace(Moc3Import.fromMocDocument(loaded.document, loaded.family.displayInfo))
		}

		is LoadedInput.SourceArtInput -> {
			throw CliUsageException(
				"${loaded.file.name} is source artwork, which carries no rig; try `atlas` or `mesh`",
			)
		}
	}

/**
 * One command line split into positionals, boolean flags, and valued options.
 *
 * @property List positionals The non-flag arguments, in order.
 * @property Set  flags       The boolean flags present, with their leading dashes.
 * @property Map  options     The `--key=value` options, keyed with their leading dashes.
 */
internal class CliArguments(
	val positionals: List<String>,
	val flags: Set<String>,
	val options: Map<String, String>,
) {
	/**
	 * Reads one valued option as an integer.
	 *
	 * @param String name         The option name, with its leading dashes.
	 * @param Int    defaultValue The value to use when the option is absent.
	 * @return Int The parsed value.
	 */
	fun intOption(name: String, defaultValue: Int): Int {
		val raw = options[name] ?: return defaultValue

		return raw.toIntOrNull() ?: throw CliUsageException("$name expects a whole number, got '$raw'")
	}

	/**
	 * Reads one valued option as a decimal number.
	 *
	 * @param String name         The option name, with its leading dashes.
	 * @param Double defaultValue The value to use when the option is absent.
	 * @return Double The parsed value.
	 */
	fun doubleOption(name: String, defaultValue: Double): Double {
		val raw = options[name] ?: return defaultValue

		return raw.toDoubleOrNull() ?: throw CliUsageException("$name expects a number, got '$raw'")
	}
}

/**
 * Resolves a command's output subdirectory, named after the input file.
 *
 * @param File    inputFile       The input file.
 * @param String? parentDirectory The caller's directory argument, when given.
 * @param String  suffix          Appended to the input's name, so two commands' outputs never mix.
 * @return File The directory the command writes into.
 */
internal fun resolveOutputDirectory(inputFile: File, parentDirectory: String?, suffix: String = ""): File {
	val parent = if (parentDirectory != null) File(parentDirectory) else (inputFile.parentFile ?: File("."))
	val directory = File(parent, inputFile.nameWithoutExtension + suffix)

	if (directory.exists()) {
		System.err.println("Note: ${directory.path} already exists; its matching files will be overwritten.")
	}

	return directory
}

/**
 * Splits a command line, rejecting anything the caller did not declare.
 *
 * Unknown flags are a usage error rather than being ignored, so a mistyped option cannot silently
 * produce output the operator believes was generated some other way.
 *
 * @param List arguments    The subcommand's raw arguments.
 * @param Set  knownFlags   The boolean flags this subcommand accepts, with leading dashes.
 * @param Set  knownOptions The `--key=value` options this subcommand accepts, with leading dashes.
 * @return CliArguments The split command line.
 */
internal fun parseArguments(arguments: List<String>, knownFlags: Set<String>, knownOptions: Set<String>): CliArguments {
	val positionals = mutableListOf<String>()
	val flags = mutableSetOf<String>()
	val options = mutableMapOf<String, String>()

	for (argument in arguments) {
		if (!argument.startsWith("--")) {
			positionals.add(argument)

			continue
		}

		val separatorIndex = argument.indexOf('=')

		if (separatorIndex < 0) {
			if (argument !in knownFlags) {
				throw CliUsageException("unknown flag '$argument'")
			}

			flags.add(argument)

			continue
		}

		val name = argument.substring(0, separatorIndex)

		if (name !in knownOptions) {
			throw CliUsageException("unknown option '$name'")
		}

		options[name] = argument.substring(separatorIndex + 1)
	}

	return CliArguments(positionals, flags, options)
}

/**
 * Formats a float like C's printf %.6g (what dump_model.c prints), so dump output stays diffable
 * against the relive harness.  Java's %g keeps trailing zeros where C strips them, hence the trim.
 *
 * @param Float value The value to format.
 * @return String The %.6g-formatted text with C's trailing-zero trimming.
 */
internal fun formatSixSignificant(value: Float): String {
	val raw = String.format(Locale.ROOT, "%.6g", value.toDouble())
	val exponentIndex = raw.indexOfFirst { character -> character == 'e' || character == 'E' }
	val mantissa = if (exponentIndex >= 0) raw.substring(0, exponentIndex) else raw
	val exponent = if (exponentIndex >= 0) raw.substring(exponentIndex) else ""
	val trimmed = if (mantissa.contains('.')) mantissa.trimEnd('0').trimEnd('.') else mantissa

	return trimmed + exponent
}