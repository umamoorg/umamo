package org.umamo.interop.moc3

import kotlinx.serialization.SerializationException
import org.umamo.format.FileKind
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.json.Cdi3Json
import org.umamo.format.moc3.json.DisplayArtMesh
import org.umamo.format.moc3.json.DisplayParameter
import org.umamo.format.moc3.json.DisplayParameterGroup
import org.umamo.format.moc3.json.DisplayPart
import org.umamo.format.moc3.json.FileReferences
import org.umamo.format.moc3.json.Model3Json
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.export.Moc3WrittenIds
import org.umamo.interop.mocVersion
import org.umamo.interop.skinning.StoredChains
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel

/**
 * Builds the whole `.moc3` FILE FAMILY - the moc, its `model3.json` manifest, a `cdi3.json` of
 * display names, the atlas pages, and whatever sidecars the document was imported with.
 *
 * A baked model is a family, not a file: the runtime loads the manifest, and the manifest is what
 * names the atlas pages a moc's texture indices point into.  Writing the moc alone produces something
 * no runtime can open, so the export's unit is this bundle.
 *
 * Everything here is pure - the caller supplies the atlas bytes and the retained sidecar texts, and
 * receives named byte arrays to write wherever it likes.  That keeps the family layout testable
 * without a filesystem, and keeps the IO (and its per-platform limits) in the app layer.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md § Export</a>
 */
object Moc3Sidecars {
	/** The moc extension the family's base name is derived against, dotted for the name strip. */
	private val MOC3_EXTENSION: String = ".${FileKind.Moc3.extension}"

	/**
	 * The family base name for a moc file called [fileName] - every sibling is named off this.
	 *
	 * The strip ignores CASE, so a file spelled `X.MOC3` names its siblings after `X` rather than after an
	 * `X.MOC3.moc3` no write ever produces.  Import and export both derive the name this way, so a
	 * re-export lands the family in the shape the model already used.
	 *
	 * @param String fileName The moc's own file name.
	 * @return String The base name the rest of the family hangs off.
	 */
	fun basenameFor(fileName: String): String =
		if (fileName.endsWith(MOC3_EXTENSION, ignoreCase = true)) {
			fileName.dropLast(MOC3_EXTENSION.length)
		} else {
			fileName
		}

	/**
	 * Reads a family's optional cdi3 display info, so the editor's loader and the CLI find the same file.
	 *
	 * The manifest's DisplayInfo reference is tried first, then the `<basename>.cdi3.json` sibling, and the
	 * first candidate that reads and parses wins.
	 *
	 * @param String?  manifestReference The manifest's DisplayInfo reference, or null when it names none or
	 *   there is no manifest.
	 * @param String   basename          The family's base name ([basenameFor]), for the sibling fallback.
	 * @param Function readRelative      Reads a family-directory-relative reference, or null when missing.
	 * @param Function onUnparseable     Told about each candidate that exists but does not parse, before the
	 *   next one is tried.
	 * @return Cdi3Json? The display info, or null when no candidate reads and parses.
	 */
	fun readDisplayInfo(
		manifestReference: String?,
		basename: String,
		readRelative: (String) -> ByteArray?,
		onUnparseable: (reference: String, failure: Throwable) -> Unit,
	): Cdi3Json? {
		// model3: FileReferences.DisplayInfo names the cdi3 (MOC3.md § 6.1); a manifest may omit it.
		val candidates = listOfNotNull(manifestReference, "$basename.cdi3.json").distinct()

		for (candidate in candidates) {
			val bytes = readRelative(candidate) ?: continue
			val parsed =
				runCatching { Moc3.readCdi3(bytes.decodeToString()) }
					.onFailure { failure -> onUnparseable(candidate, failure) }
					.getOrNull()

			if (parsed != null) {
				return parsed
			}
		}

		return null
	}

	/** The cdi3 schema version the editor writes. */
	private const val CDI3_VERSION: Int = 3

	/** The model3 schema version the editor writes. */
	private const val MODEL3_VERSION: Int = 3

	/**
	 * One file of the exported family.
	 *
	 * @property String    name  The file name, relative to the moc's own directory.
	 * @property ByteArray bytes The contents.
	 */
	class BundleFile(val name: String, val bytes: ByteArray)

	/**
	 * A retained sidecar carried through untouched.
	 *
	 * Pass-through, not synthesis: physics, poses, expressions, and user data are authored elsewhere
	 * and reference parameters and parts by id, which the export preserves - so re-emitting the
	 * original text is both lossless and the only honest option, since Umamo does not model them.
	 *
	 * @property SidecarKind kind     Which sidecar this is, for the manifest wiring below.
	 * @property String      fileName The name to write it under.
	 * @property String      text     The original file's text.
	 */
	class PassThroughSidecar(val kind: SidecarKind, val fileName: String, val text: String)

	/** The sidecar families a MOC3 export carries through from the imported document. */
	enum class SidecarKind {
		Physics,
		Pose,
		UserData,
		Expression,
		Motion,
	}

	/**
	 * One atlas page's bytes and the name to write them under.
	 *
	 * @property String    fileName The page's file name, manifest-relative.
	 * @property ByteArray bytes    The PNG bytes, verbatim from the source when there is one.
	 */
	class AtlasPage(val fileName: String, val bytes: ByteArray)

	/**
	 * The complete export: every file to write, plus the lowering's advisory report.
	 *
	 * @property List         files       The family, moc first.
	 * @property String       mocFileName The moc's own file name.
	 * @property ExportReport report      The notices from the moc lowering, plus one per carried sidecar that names
	 *   parameters the moc does not contain and one per sidecar that names parts it does not.
	 */
	class Bundle(val files: List<BundleFile>, val mocFileName: String, val report: ExportReport)

	/**
	 * Builds the family for [puppet].
	 *
	 * @param PuppetModel       puppet       The rig to export.
	 * @param String            basename     The family's base name (no extension).
	 * @param MocVersion        version      The moc version to bake; the document's runtime target by default.
	 * @param List              pages        The atlas pages, in the drawables' texture-page index order.
	 * @param List              sidecars     The retained sidecars to carry through.
	 * @param Model3Json?       source       The imported manifest, whose non-file sections carry through.
	 * @param Moc3ExportOptions options      What the rigger chose to include; the default is the
	 *   options-less behavior.
	 * @param StoredChains?     storedChains The file [puppet]'s skins were merged from, so the bake holds each
	 *   as that file does, or null; see [Moc3Export.toMocDocument].
	 * @return Bundle The files to write, which of them is the moc, and the report.
	 */
	fun bundle(
		puppet: PuppetModel,
		basename: String,
		version: MocVersion = puppet.runtimeTarget.mocVersion(),
		pages: List<AtlasPage>,
		sidecars: List<PassThroughSidecar> = emptyList(),
		source: Model3Json? = null,
		options: Moc3ExportOptions = Moc3ExportOptions.Default,
		storedChains: StoredChains? = null,
	): Bundle {
		// Lowered rather than written outright, because the cdi3 below has to name the objects by the ids
		// the MOC actually got: an id the record width forced short is not the id the model carries.
		val lowered = Moc3Export.toMocDocument(puppet, version, options, storedChains)
		val mocBytes = Moc3.write(lowered.document)
		val report = lowered.report
		val mocFileName = "$basename$MOC3_EXTENSION"
		// Null when the rigger opted the cdi3 out: the file and the manifest's reference to it must
		// move together, or the manifest names a file the bundle does not contain.
		val displayInfoName = "$basename.cdi3.json".takeIf { options.includeDisplayInfo }
		val files = ArrayList<BundleFile>(pages.size + sidecars.size + 3)
		files.add(BundleFile(mocFileName, mocBytes))

		if (displayInfoName != null) {
			files.add(
				// The rig as written: a skin is in the file as its segments and their part, which this lists.
				BundleFile(displayInfoName, Moc3.writeCdi3(displayInfo(lowered.puppet, lowered.writtenIds)).encodeToByteArray()),
			)
		}

		for (page in pages) {
			files.add(BundleFile(page.fileName, page.bytes))
		}

		for (sidecar in sidecars) {
			files.add(BundleFile(sidecar.fileName, sidecar.text.encodeToByteArray()))
		}

		val manifest =
			Model3Json(
				version = MODEL3_VERSION,
				fileReferences =
					FileReferences(
						moc = mocFileName,
						textures = pages.map { page -> page.fileName },
						pose = sidecars.firstOrNull { it.kind == SidecarKind.Pose }?.fileName,
						physics = sidecars.firstOrNull { it.kind == SidecarKind.Physics }?.fileName,
						userData = sidecars.firstOrNull { it.kind == SidecarKind.UserData }?.fileName,
						displayInfo = displayInfoName,
						// Expression and motion entries carry their own fade times and group names, so the
						// source's own entries are re-emitted rather than rebuilt from the file list - the
						// files themselves ride along in `sidecars` under those same relative names.
						expressions = source?.fileReferences?.expressions,
						motions = source?.fileReferences?.motions,
					),
				// Auto-wiring groups (EyeBlink / LipSync) and hit areas are USER DATA that lives only in
				// the manifest.  Nothing in PuppetModel holds them, so dropping them here would quietly
				// delete a rigger's eye-blink wiring on the first MOC3 round trip.
				groups = source?.groups,
				hitAreas = source?.hitAreas,
			)
		files.add(BundleFile("$basename.model3.json", Moc3.writeModel3(manifest).encodeToByteArray()))
		val sidecarNotices = sidecars.flatMap { sidecar -> unwrittenIdNotices(sidecar, lowered.writtenIds) }

		return Bundle(files, mocFileName, if (sidecarNotices.isEmpty()) report else report.copy(notices = report.notices + sidecarNotices))
	}

	/**
	 * The parameter and part ids one sidecar names.
	 *
	 * @property List parameterIds The parameter ids, in file order, repeats included.
	 * @property List partIds      The part ids, in file order, repeats included.
	 */
	private class NamedIds(val parameterIds: List<String>, val partIds: List<String>)

	/**
	 * The notices for a sidecar carried through verbatim that names ids the moc does not contain - deleted since
	 * the import, or written under a shortened id.  A sidecar that cannot be read raises nothing: it is carried as
	 * it is either way, and its runtime reader has the last word on it.
	 *
	 * @param PassThroughSidecar sidecar    The sidecar.
	 * @param Moc3WrittenIds     writtenIds The ids the moc was written with.
	 * @return List<ExportNotice> The notices, at most one per id kind.
	 */
	private fun unwrittenIdNotices(sidecar: PassThroughSidecar, writtenIds: Moc3WrittenIds): List<ExportNotice> {
		val named = runCatching { namedIdsOf(sidecar) }.getOrNull() ?: return emptyList()
		val writtenParameters = writtenIds.writtenParameterIds()
		val writtenParts = writtenIds.writtenPartIds()
		val missingParameters = named.parameterIds.filter { id -> id !in writtenParameters }.distinct()
		val missingParts = named.partIds.filter { id -> id !in writtenParts }.distinct()
		val notices = ArrayList<ExportNotice>(2)

		if (missingParameters.isNotEmpty()) {
			notices.add(ExportNotice.UnsupportedChange(ExportEntityCategory.Document, sidecar.fileName, ExportNoticeReason.SidecarNamesUnwrittenParameters(sidecar.fileName, missingParameters)))
		}

		if (missingParts.isNotEmpty()) {
			notices.add(ExportNotice.UnsupportedChange(ExportEntityCategory.Document, sidecar.fileName, ExportNoticeReason.SidecarNamesUnwrittenParts(sidecar.fileName, missingParts)))
		}

		return notices
	}

	/**
	 * The ids [sidecar] names, read by its kind's format.  User data names only art meshes, and an entry for a
	 * mesh the moc lacks matches nothing and drives nothing, so it is not read here.
	 *
	 * @param PassThroughSidecar sidecar The sidecar.
	 * @return NamedIds The ids it names.
	 * @throws SerializationException When the text is not the kind's shape.
	 */
	private fun namedIdsOf(sidecar: PassThroughSidecar): NamedIds =
		when (sidecar.kind) {
			SidecarKind.Physics -> {
				// physics3: PhysicsSettings[].Input[].Source and Output[].Destination, a (Target, Id) pair whose
				// Target is "Parameter" for a parameter (MOC3.md § 6.2).
				val physics = Moc3.readPhysics3(sidecar.text)
				val targets = physics.physicsSettings.flatMap { setting -> setting.input.map { input -> input.source } + setting.output.map { output -> output.destination } }
				NamedIds(targets.filter { target -> target.target == "Parameter" }.map { target -> target.id }, emptyList())
			}

			SidecarKind.Expression -> {
				// exp3: Parameters[].Id, the parameter each entry sets (MOC3.md § 6.5).
				NamedIds(Moc3.readExp3(sidecar.text).parameters.map { parameter -> parameter.id }, emptyList())
			}

			SidecarKind.Motion -> {
				// motion3: Curves[].Target and Id - a "Parameter" curve drives a parameter, a "PartOpacity" curve a
				// part, and a "Model" curve a model-level channel that names no object (MOC3.md § 6.6).
				val curves = Moc3.readMotion3(sidecar.text).curves
				NamedIds(
					curves.filter { curve -> curve.target == "Parameter" }.map { curve -> curve.id },
					curves.filter { curve -> curve.target == "PartOpacity" }.map { curve -> curve.id },
				)
			}

			SidecarKind.Pose -> {
				// pose3: Groups[][].Id and Link[], every one a part (MOC3.md § 6.7).
				NamedIds(emptyList(), Moc3.readPose3(sidecar.text).groups.flatten().flatMap { entry -> listOf(entry.id) + entry.link.orEmpty() })
			}

			SidecarKind.UserData -> {
				NamedIds(emptyList(), emptyList())
			}
		}

	/**
	 * The `cdi3.json` for [puppet]: parameter, group, part, and art-mesh display names.
	 *
	 * Written whenever [Moc3ExportOptions.includeDisplayInfo] allows it, even when every name equals its
	 * id, so the rigger's choice may shape the family but the data in it may not.
	 *
	 * Every id is the one the MOC was written with ([writtenIds]): the runtime joins the two files on that
	 * string, so a shortened id taken from the model would strand its display name, group placement, and
	 * combined-parameter pairing.  Parameter GROUP ids stay verbatim, since they exist only in this file.
	 * Parts and art meshes are filtered to the ones the lowering WROTE: a dropped object claims no id, so
	 * an over-long id could shorten onto exactly its string and leave two entries under one id.
	 *
	 * @param PuppetModel    puppet     The rig.
	 * @param Moc3WrittenIds writtenIds What the lowering wrote each object's id as.
	 * @return Cdi3Json The display info.
	 */
	fun displayInfo(
		puppet: PuppetModel,
		writtenIds: Moc3WrittenIds,
	): Cdi3Json {
		val groupIdByParameter = HashMap<String, String>()
		val groups = ArrayList<DisplayParameterGroup>()

		/**
		 * Walks the parameter tree, recording each group and the group every parameter belongs to.
		 *
		 * @param List   nodes         The nodes at this level.
		 * @param String parentGroupId The enclosing group's id, empty at the root.
		 */
		fun walk(nodes: List<ParameterNode>, parentGroupId: String) {
			for (node in nodes) {
				when (node) {
					is ParameterNode.Param -> {
						groupIdByParameter[node.id.raw] = parentGroupId
					}

					is ParameterNode.Group -> {
						groups.add(DisplayParameterGroup(id = node.id.raw, groupId = parentGroupId, name = node.name))
						walk(node.children, node.id.raw)
					}
				}
			}
		}
		walk(puppet.parameterTree, "")

		return Cdi3Json(
			version = CDI3_VERSION,
			parameters =
				puppet.parameters.map { parameter ->
					DisplayParameter(
						id = writtenIds.parameterId(parameter.id),
						// Keyed by the MODEL id: the group walk above indexed the parameter tree, which
						// holds model ids like everything else in the rig.
						groupId = groupIdByParameter[parameter.id.raw] ?: "",
						name = parameter.name,
					)
				},
			parameterGroups = groups,
			parts =
				puppet.parts
					.filter { part -> writtenIds.wrotePart(part.id) }
					.map { part -> DisplayPart(id = writtenIds.partId(part.id), name = part.name) },
			// cdi3: ArtMeshes (MOC3.md § 6.3), the art-mesh display names a moc has no field for.
			artMeshes =
				puppet.drawables
					.filter { drawable -> writtenIds.wroteDrawable(drawable.id) }
					.map { drawable ->
						DisplayArtMesh(id = writtenIds.drawableId(drawable.id), name = drawable.name)
					}
					.takeIf { meshes -> meshes.isNotEmpty() },
			// The pair order is the same one the import reads back: horizontal first, then vertical.
			combinedParameters =
				puppet.parameterLinks
					.map { link ->
						listOf(writtenIds.parameterId(link.horizontal), writtenIds.parameterId(link.vertical))
					}
					.takeIf { links -> links.isNotEmpty() },
		)
	}
}