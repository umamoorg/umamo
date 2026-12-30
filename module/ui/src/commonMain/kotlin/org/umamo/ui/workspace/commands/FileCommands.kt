package org.umamo.ui.workspace.commands

import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandChoice
import org.umamo.ui.action.CommandChoices
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.document.fileDisplayName
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons

/*
 * Document file, import, and export command tables.
 *
 * The app registers the document tables because their handlers depend on the document loader and CMO3
 * codec above the shell; the shell registers [fileArtworkCommands] and [fileImageExportCommands]
 * because they need hovered-area routing at dispatch time.
 *
 * Open / Save handle native UMA documents only; CMO3 and MOC3 use Import / Export.
 */

/**
 * Commands that create, open, save, replace, or exit the document.
 *
 * Split from [fileExportCommands] because these read the live document through app holders, while
 * export closes over the open document.
 *
 * @param Function onNew        Starts a new, empty document (dirty-confirm first).
 * @param Function onOpen       Opens a `.uma` (picker, dirty-confirm, load).
 * @param Function onSave       Saves to the document's `.uma`, asking where on the first save.
 * @param Function onSaveAs     Asks where to save.
 * @param Function canSave      Whether the open document can be saved, queried live (gates Save and Save As).
 * @param Function onImportCmo3 Runs the CMO3 import (picker, dirty-confirm, load).
 * @param Function onImportMoc3 Runs the MOC3 import.
 * @param Function onOpenPath   Opens the file at a stored path or uri, by what the file is (dirty-confirm, load).
 * @param Function recentFiles  Reads the recent files' paths, most recent first, queried live: Open Recent's rows.
 * @param Function onExit       Closes the application (dirty-confirm first).
 * @return List<Command> The commands to register.
 */
internal fun fileCommands(
	onNew: () -> Unit,
	onOpen: () -> Unit,
	onSave: () -> Unit,
	onSaveAs: () -> Unit,
	canSave: () -> Boolean,
	onImportCmo3: () -> Unit,
	onImportMoc3: () -> Unit,
	onOpenPath: (path: String) -> Unit,
	recentFiles: () -> List<String>,
	onExit: () -> Unit,
): List<Command> =
	commandTable(
		CommandTable.File,
		Command(
			"file.new",
			title = Res.string.cmd_file_new,
			group = CommandSection.FileDocument,
			groupLabel = Res.string.menu_file_new,
		) { onNew() },
		Command(
			"file.open",
			title = Res.string.cmd_file_open,
			group = CommandSection.FileDocument,
			groupLabel = Res.string.menu_file_open,
		) { onOpen() },
		// Untitled because it requires a path; backs Open Recent in the File menu and carries the dirty gate.
		Command(
			"file.openPath",
			title = null,
			group = CommandSection.FileDocument,
			groupLabel = Res.string.menu_open_recent,
			choices = CommandChoices { recentFiles().map { path -> CommandChoice(fileDisplayName(path), path) } },
		) { argument ->
			val path = argument as? String ?: return@Command
			onOpenPath(path)
		},
		Command(
			"file.save",
			title = Res.string.cmd_file_save,
			availability = CommandAvailability { canSave() },
			group = CommandSection.FileDocument,
			groupLabel = Res.string.menu_file_save,
		) { onSave() },
		Command(
			"file.saveAs",
			title = Res.string.cmd_file_save_as,
			availability = CommandAvailability { canSave() },
			group = CommandSection.FileDocument,
			groupLabel = Res.string.menu_file_save_as,
		) { onSaveAs() },
		Command(
			"file.importCmo3",
			title = Res.string.cmd_import_cmo3,
			group = CommandSection.ImportPuppet,
			groupLabel = Res.string.menu_import_cmo3,
		) { onImportCmo3() },
		// Separate row from CMO3 import to keep source-project and baked-runtime imports distinct.
		Command(
			"file.importMoc3",
			title = Res.string.cmd_import_moc3,
			group = CommandSection.ImportPuppet,
			groupLabel = Res.string.menu_import_moc3,
		) { onImportMoc3() },
		Command(
			"file.exit",
			title = Res.string.menu_exit,
			group = CommandSection.FileSession,
		) { onExit() },
	)

/**
 * A request to rebind one or more tiles to one layer, the payload of the sources.relink command: one
 * tile from the tile chip or a drop, every tile bound to a lost key from a review row, so those land
 * as one step.
 *
 * @property List<AtlasTileId> tileIds The tiles.
 * @property SourceLayerRef?   ref     The binding they take, or null to unbind.
 * @property List<AtlasTileId> retire  The tiles bound to the target layer that go with the move, as the
 *                                     accepted proposal named them (a fresh drawable a reload minted for the layer); empty otherwise.
 */
class RelinkRequest(
	val tileIds: List<AtlasTileId>,
	val ref: SourceLayerRef?,
	val retire: List<AtlasTileId> = emptyList(),
) {
	/**
	 * The one-tile form.
	 *
	 * @param AtlasTileId     tileId The tile.
	 * @param SourceLayerRef? ref    The binding it takes, or null to unbind.
	 */
	constructor(tileId: AtlasTileId, ref: SourceLayerRef?) : this(listOf(tileId), ref)
}

/**
 * A request to add named artwork files to the open document, the optional payload of the
 * file.importArtwork command: the files a drop handed over, in the order they were dropped.  Invoked
 * without one, the command asks for a file instead.
 *
 * @property List<String> paths The artwork files' stored paths.
 */
class ImportArtworkRequest(
	val paths: List<String>,
)

/**
 * A request to remove one piece of source art from the atlas, the payload of the sources.deleteArt
 * command: a tile no drawable samples, which otherwise lingers on a page and in the Sources table.
 *
 * @property AtlasTileId tileId The tile to remove.
 */
class DeleteArtRequest(
	val tileId: AtlasTileId,
)

/**
 * A request to repoint one artwork record at another file, the payload of the sources.replaceArtwork
 * command; the app picks the file.
 *
 * @property ArtSourceId sourceId The record to repoint.
 */
class ReplaceRequest(
	val sourceId: ArtSourceId,
)

/**
 * A request to mark or clear the ignore on one layer of a listed artwork file, the payload of the
 * sources.ignoreLayer command: while marked, a reload leaves the layer out of the rig.
 *
 * @property SourceLayerRef ref     The file and layer key.
 * @property Boolean        ignored True to mark, false to clear.
 */
class IgnoreLayerRequest(
	val ref: SourceLayerRef,
	val ignored: Boolean,
)

/**
 * Which listed files a reload covers, the optional payload of the document.reloadArtwork command: the
 * watcher names the files that changed, so the rest are not re-read; a press of Reload passes none
 * and covers every present file.
 *
 * @property Set<ArtSourceId> sourceIds The files to re-read.
 */
class ReloadScope(
	val sourceIds: Set<ArtSourceId>,
)

/**
 * The app's artwork orchestrations the shell's table dispatches to: each reads files the way only the
 * app can (the picker, a path on the platform's file system) and lands the result on the session.
 * Every one takes the area its operation strip shows in, resolved by the shell at dispatch.
 *
 * @property Function importArtwork  Adds the named artwork files to the open document, or picks one when
 *                                   handed no request.
 * @property Function reloadArtwork  Re-reads the listed files that are present - those the scope names,
 *                                   or every one when it is null - and reloads the document from them.
 * @property Function relinkArtwork  Rebinds a tile, pulling the layer's art in when its file can be read.
 * @property Function matchArtwork   Reads every file it can and rebinds the unresolved bindings the matcher is confident about.
 * @property Function replaceArtwork Picks a file and repoints the named record at it.
 * @property Function deleteArt      Removes a tile no drawable samples from the atlas (and, under the import
 *                                   setting, marks its layer ignored with it).
 * @property Function ignoreLayer    Marks or clears the ignore on one layer, so a reload leaves it out or mints it again.
 * @property Function canReload      Whether any listed file could be re-read, queried live.
 * @property Function canAddArtwork  Whether the open document can take added artwork, queried live: one whose
 *                                   drawables render from baked atlas pages, as a puppet made from a MOC3 does, cannot.
 */
class ArtworkOperations(
	val importArtwork: (request: ImportArtworkRequest?, areaId: String?) -> Unit,
	val reloadArtwork: (areaId: String?, scope: ReloadScope?) -> Unit,
	val relinkArtwork: (request: RelinkRequest, areaId: String?) -> Unit,
	val matchArtwork: (areaId: String?) -> Unit,
	val replaceArtwork: (request: ReplaceRequest, areaId: String?) -> Unit,
	val deleteArt: (request: DeleteArtRequest) -> Unit,
	val ignoreLayer: (request: IgnoreLayerRequest) -> Unit,
	val canReload: () -> Boolean,
	val canAddArtwork: () -> Boolean,
)

/**
 * Artwork commands on the open document, registered by the shell so operation-strip placement can use
 * hovered-area routing at dispatch time.
 *
 * @param CommandRouting routing The hovered-area resolver, read at dispatch.
 * @param Function       artwork Supplies the current orchestrations, or null when no document can take artwork.
 * @return List<Command> The commands to register.
 */
internal fun fileArtworkCommands(routing: CommandRouting, artwork: () -> ArtworkOperations?): List<Command> =
	commandTable(
		CommandTable.File,
		// Adds layers to the open document as one undo step; accepts an optional ImportArtworkRequest for drops.
		Command(
			"file.importArtwork",
			title = Res.string.cmd_import_artwork,
			keymapCategory = KeymapCategory.Artwork,
			availability = CommandAvailability { artwork()?.canAddArtwork?.invoke() == true },
			group = CommandSection.ImportArtwork,
			groupLabel = Res.string.menu_import_artwork,
			icon = LocalUmamoIcons.addFile,
		) { argument -> artwork()?.importArtwork?.invoke(argument as? ImportArtworkRequest, routing.operationStripArea()) },
		Command(
			"document.reloadArtwork",
			title = Res.string.cmd_document_reload_artwork,
			keymapCategory = KeymapCategory.Artwork,
			availability = CommandAvailability { artwork()?.canReload?.invoke() == true },
			icon = LocalUmamoIcons.refresh,
		) { argument -> artwork()?.reloadArtwork?.invoke(routing.operationStripArea(), argument as? ReloadScope) },
		// Requires a RelinkRequest payload; needsArgument hides it from keybindings and the palette.
		Command(
			"sources.relink",
			title = Res.string.cmd_sources_rebind,
			keymapCategory = KeymapCategory.Artwork,
			availability = CommandAvailability { artwork() != null },
			needsArgument = true,
		) { argument ->
			val request = argument as? RelinkRequest ?: return@Command
			artwork()?.relinkArtwork?.invoke(request, routing.operationStripArea())
		},
		Command(
			"sources.matchAutomatically",
			title = Res.string.cmd_sources_match_automatically,
			keymapCategory = KeymapCategory.Artwork,
			availability = CommandAvailability { artwork() != null },
			icon = LocalUmamoIcons.wand,
		) { artwork()?.matchArtwork?.invoke(routing.operationStripArea()) },
		// Requires a ReplaceRequest payload from a Sources row; needsArgument hides it from keybindings and the palette.
		Command(
			"sources.replaceArtwork",
			title = Res.string.cmd_sources_replace_artwork,
			keymapCategory = KeymapCategory.Artwork,
			availability = CommandAvailability { artwork() != null },
			needsArgument = true,
		) { argument ->
			val request = argument as? ReplaceRequest ?: return@Command
			artwork()?.replaceArtwork?.invoke(request, routing.operationStripArea())
		},
		// Requires a DeleteArtRequest payload from a Sources row.
		Command(
			"sources.deleteArt",
			title = Res.string.cmd_sources_delete_art,
			keymapCategory = KeymapCategory.Artwork,
			availability = CommandAvailability { artwork() != null },
			needsArgument = true,
		) { argument ->
			val request = argument as? DeleteArtRequest ?: return@Command
			artwork()?.deleteArt?.invoke(request)
		},
		// Untitled argument-only command dispatched from Sources rows.
		Command(
			"sources.ignoreLayer",
			title = null,
			availability = CommandAvailability { artwork() != null },
		) { argument ->
			val request = argument as? IgnoreLayerRequest ?: return@Command
			artwork()?.ignoreLayer?.invoke(request)
		},
	)

/**
 * Builds the Export Image command, which captures the posed puppet from the viewport renderer as a PNG.
 *
 * Registered by the shell so framing can read the target 2D viewport via [routing].
 *
 * @param CommandRouting routing     The hovered-area resolver, read at dispatch.
 * @param Function       exportImage Supplies the export, handed the 2D viewport area to frame (or null), or
 *                                   null when nothing can be captured.
 * @return List<Command> The commands to register.
 */
internal fun fileImageExportCommands(routing: CommandRouting, exportImage: () -> ((viewportAreaId: String?) -> Unit)?): List<Command> =
	commandTable(
		CommandTable.File,
		Command(
			"file.exportImage",
			title = Res.string.cmd_export_image,
			availability = CommandAvailability { exportImage() != null },
			group = CommandSection.ExportImage,
			groupLabel = Res.string.menu_export_image,
		) { exportImage()?.invoke(routing.framedViewportArea()) },
	)

/**
 * Format export commands, available while a puppet document is open.  Neither carries a default chord.
 *
 * @param Function canExport    Whether the open document can be exported, queried live.
 * @param Function onExportCmo3 Runs the CMO3 export (picker, reconcile, write, report).
 * @param Function onExportMoc3 Runs the MOC3 export (picker, lower, write the family, report).
 * @return List<Command> The commands to register.
 * @note Keyed on both the document and the session so an export cannot pair one model's rig with
 *       another's atlas pages.
 */
internal fun fileExportCommands(
	canExport: () -> Boolean,
	onExportCmo3: () -> Unit,
	onExportMoc3: () -> Unit,
): List<Command> =
	commandTable(
		CommandTable.File,
		Command(
			"file.exportCmo3",
			title = Res.string.cmd_export_cmo3,
			availability = CommandAvailability { canExport() },
			group = CommandSection.ExportPuppet,
			groupLabel = Res.string.menu_export_cmo3,
		) { onExportCmo3() },
		Command(
			"file.exportMoc3",
			title = Res.string.cmd_export_moc3,
			availability = CommandAvailability { canExport() },
			group = CommandSection.ExportPuppet,
			groupLabel = Res.string.menu_export_moc3,
		) { onExportMoc3() },
	)