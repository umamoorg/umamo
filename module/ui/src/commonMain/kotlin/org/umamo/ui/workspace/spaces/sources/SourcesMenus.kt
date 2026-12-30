package org.umamo.ui.workspace.spaces.sources

import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.workspace.commands.IgnoreLayerRequest
import org.umamo.ui.workspace.commands.ReloadScope
import org.umamo.ui.workspace.commands.ReplaceRequest

/*
 * Menu entry builders shared by Sources rows and their dropdown chips.
 */

/** The command Replace Artwork dispatches; the app picks the file. */
private const val REPLACE_ARTWORK_COMMAND = "sources.replaceArtwork"

/** The command Reload This File dispatches, scoped to the row's file. */
private const val RELOAD_ARTWORK_COMMAND = "document.reloadArtwork"

/** The command the ignore toggle dispatches. */
private const val IGNORE_LAYER_COMMAND = "sources.ignoreLayer"

/**
 * A file row's two actions: Replace Artwork… and Reload This File.
 *
 * @param ArtSourceId     sourceId The file.
 * @param SourcesLabels   labels   The space's localized chrome.
 * @param CommandRegistry commands The registry to dispatch through.
 * @return List<MenuItem> The entries.
 */
internal fun sourceFileMenuItems(sourceId: ArtSourceId, labels: SourcesLabels, commands: CommandRegistry): List<MenuItem> =
	listOf(
		MenuItem.Action(labels.replaceArtwork, onSelect = { commands.invoke(REPLACE_ARTWORK_COMMAND, ReplaceRequest(sourceId)) }),
		MenuItem.Action(labels.reloadFile, onSelect = { commands.invoke(RELOAD_ARTWORK_COMMAND, ReloadScope(setOf(sourceId))) }),
	)

/**
 * An unbound layer row's one action: Ignore Layer, so a reload never mints a drawable for it, while the
 * row is plain unbound, and Stop Ignoring once it is ignored.
 *
 * @param SourceLayerRef  ref      The layer.
 * @param Boolean         ignored  Whether the row is ignored now.
 * @param SourcesLabels   labels   The space's localized chrome.
 * @param CommandRegistry commands The registry to dispatch through.
 * @return List<MenuItem> The entry.
 */
internal fun layerMenuItems(ref: SourceLayerRef, ignored: Boolean, labels: SourcesLabels, commands: CommandRegistry): List<MenuItem> =
	listOf(
		MenuItem.Action(
			if (ignored) labels.stopIgnoring else labels.ignoreLayer,
			onSelect = { commands.invoke(IGNORE_LAYER_COMMAND, IgnoreLayerRequest(ref, ignored = !ignored)) },
		),
	)

/**
 * Builds a review row's proposal menu with the matcher's proposal to accept when there is one, a relink
 * by hand, and an option to leave the binding as it is.  Leaving does nothing but close the menu.
 *
 * @param SourcesLabels labels         The space's localized chrome.
 * @param String?       acceptLabel    The Accept entry naming the proposed layer and its confidence, or null
 *                                     when nothing is proposed, which leaves the entry out.
 * @param Function      onAccept       Accepts the proposal.
 * @param Function      onRelinkByHand Turns the menu to the relink list.
 * @return List<MenuItem> The entries.
 */
internal fun reviewMenuItems(labels: SourcesLabels, acceptLabel: String?, onAccept: () -> Unit, onRelinkByHand: () -> Unit): List<MenuItem> =
	buildList {
		if (acceptLabel != null) {
			add(MenuItem.Action(label = acceptLabel, onSelect = onAccept))
		}

		add(MenuItem.Action(label = labels.relinkByHand, onSelect = onRelinkByHand))
		add(MenuItem.Action(label = labels.leave, onSelect = {}))
	}

/**
 * Builds the searchable relink menu grouped by artwork file, with optional Unbind and Delete Art
 * entries at the top.  The current binding is disabled.
 *
 * @param SourcesLabels     labels        The space's localized chrome.
 * @param List<RelinkGroup> groups        The filtered files and layers.
 * @param SourceLayerRef?   current       The current binding (shown disabled), or null.
 * @param String            query         The search text.
 * @param Function          onQueryChange Called when the search text changes.
 * @param Function?         onUnbind      Clears the binding, or null to hide Unbind.
 * @param Function?         onDelete      Removes the tile, or null to hide Delete Art.
 * @param Function          onPick        Called with the chosen file id and layer key.
 * @return List<MenuItem> The menu items, starting with the search box.
 */
internal fun relinkMenuItems(
	labels: SourcesLabels,
	groups: List<RelinkGroup>,
	current: SourceLayerRef?,
	query: String,
	onQueryChange: (String) -> Unit,
	onUnbind: (() -> Unit)?,
	onDelete: (() -> Unit)?,
	onPick: (sourceId: ArtSourceId, layerKey: String) -> Unit,
): List<MenuItem> =
	buildList {
		add(MenuItem.Search(value = query, onValueChange = onQueryChange, width = SOURCES_RELINK_MENU_WIDTH))

		if (onUnbind != null) {
			add(MenuItem.Action(label = labels.unbind, onSelect = onUnbind))
		}

		if (onDelete != null) {
			add(MenuItem.Action(label = labels.deleteArt, onSelect = onDelete))
		}

		if (onUnbind != null || onDelete != null) {
			add(MenuItem.Separator)
		}

		if (groups.isEmpty()) {
			add(MenuItem.Action(label = labels.noMatches, onSelect = {}, enabled = false))
		}

		for (group in groups) {
			val source = group.source
			add(MenuItem.Heading(source.name))

			for (layer in group.layers) {
				val key = layer.key
				val bound = current?.sourceId == source.id && current.layerKey == key
				add(MenuItem.Action(label = layer.name, enabled = !bound, onSelect = { onPick(source.id, key) }))
			}
		}
	}