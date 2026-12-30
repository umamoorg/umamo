package org.umamo.ui.workspace.spaces.sources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.stringResource
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.chip.DropdownChip
import org.umamo.ui.kit.chip.DropdownChipStyle
import org.umamo.ui.kit.menu.Menu
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.artwork.percentOf
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons

/*
 * Trailing dropdown chips for Sources rows.  Each chip builds its Menu entries only while open,
 * reusing the builders in SourcesMenus.kt.
 */

/**
 * A row's actions chip, displaying the same entries as the row's context menu.
 *
 * @param String   contentDescription The chip's accessible name.
 * @param Function items              Builds the menu entries while the chip is open.
 */
@Composable
internal fun SourcesActionsChip(contentDescription: String, items: () -> List<MenuItem>) {
	val icons = LocalUmamoIcons
	var open by remember { mutableStateOf(false) }
	DropdownChip(
		expanded = open,
		onExpandRequest = { open = true },
		contentDescription = contentDescription,
		icon = icons.dots,
		style = DropdownChipStyle.Compact,
	) {
		Menu(items = items(), onDismissRequest = { open = false }, positionProvider = BelowAnchorPositionProvider)
	}
}

/**
 * A review row's chip for accepting the matcher's proposal, switching to manual relinking, or leaving unchanged.
 *
 * @param SourcesNode    node     The review row, carrying its optional suggestion.
 * @param SourceLayerRef ref      The lost binding the row represents.
 * @param SourcesLabels  labels   The space's localized chrome.
 * @param Function       onRelink Rebinds tiles as one step (null unbinds), retiring the listed tiles.
 */
@Composable
internal fun ReviewChip(
	node: SourcesNode,
	ref: SourceLayerRef,
	labels: SourcesLabels,
	onRelink: (List<AtlasTileId>, SourceLayerRef?, List<AtlasTileId>) -> Unit,
) {
	val colors = LocalUmamoColors.current
	val icons = LocalUmamoIcons
	var open by remember { mutableStateOf(false) }
	var byHand by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	// The tiles under review are the row's own list: every tile bound to the lost key, by (file, key),
	// whatever a search leaves listed under the row.
	val boundTiles = node.tileIds
	val suggestion = node.suggestion
	val relinkAll: (SourceLayerRef?, List<AtlasTileId>) -> Unit = { target, retire ->
		if (boundTiles.isNotEmpty()) {
			onRelink(boundTiles, target, retire)
		}
	}
	DropdownChip(
		expanded = open,
		onExpandRequest = {
			open = true
			byHand = false
		},
		contentDescription = labels.review,
		icon = icons.linked,
		style = DropdownChipStyle.Compact,
		iconTint = colors.signalCaution,
	) {
		val puppet = LocalPuppet.current
		val tiles = puppet?.atlas?.tiles.orEmpty()

		if (byHand) {
			val sources = puppet?.sources.orEmpty()
			val groups = remember(sources, query) { relinkGroups(sources, query) }
			Menu(
				items =
					relinkMenuItems(
						labels = labels,
						groups = groups,
						current = ref,
						query = query,
						onQueryChange = { updated -> query = updated },
						onUnbind = null,
						onDelete = null,
						onPick = { sourceId, layerKey -> relinkAll(relinkTargetRef(tiles, sourceId, layerKey), emptyList()) },
					),
				onDismissRequest = {
					open = false
					byHand = false
				},
				positionProvider = BelowAnchorPositionProvider,
			)
		} else {
			val acceptLabel =
				suggestion?.let { proposal ->
					val wording = if (proposal.retires.isEmpty()) Res.string.sources_suggestion_accept else Res.string.sources_suggestion_accept_merge
					stringResource(wording, proposal.candidateName, percentOf(proposal.score))
				}
			// Flip to the relink list inside the same open chip; onDismiss checks byHand so the menu stays open.
			Menu(
				items =
					reviewMenuItems(
						labels = labels,
						acceptLabel = acceptLabel,
						onAccept = {
							if (suggestion != null) {
								relinkAll(relinkTargetRef(tiles, ref.sourceId, suggestion.candidateKey), suggestion.retires)
							}
						},
						onRelinkByHand = { byHand = true },
					),
				onDismissRequest = {
					if (!byHand) {
						open = false
					}
				},
				positionProvider = BelowAnchorPositionProvider,
			)
		}
	}
}

/**
 * A tile row's relink chip, opening a searchable picker grouped by file with optional Unbind and
 * Delete Art actions.
 *
 * @param AtlasTileId     tileId    The tile the chip rebinds.
 * @param SourceLayerRef? current   The tile's current binding, or null.
 * @param Boolean         canDelete Whether the tile may be removed (no drawable samples it).
 * @param SourcesLabels   labels    The space's localized chrome.
 * @param Function        onRelink  Rebinds tiles to one layer (null unbinds).
 * @param Function        onDelete  Removes the tile from the atlas.
 */
@Composable
internal fun RelinkChip(
	tileId: AtlasTileId,
	current: SourceLayerRef?,
	canDelete: Boolean,
	labels: SourcesLabels,
	onRelink: (List<AtlasTileId>, SourceLayerRef?, List<AtlasTileId>) -> Unit,
	onDelete: () -> Unit,
) {
	val icons = LocalUmamoIcons
	var open by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	DropdownChip(
		expanded = open,
		onExpandRequest = { open = true },
		contentDescription = labels.relink,
		icon = if (current != null) icons.linked else icons.unlinked,
		// The row is 22.dp; the Header face would overflow it.
		style = DropdownChipStyle.Compact,
	) {
		val puppet = LocalPuppet.current
		val sources = puppet?.sources.orEmpty()
		val tiles = puppet?.atlas?.tiles.orEmpty()
		val groups = remember(sources, query) { relinkGroups(sources, query) }
		val unbind: (() -> Unit)? = if (current != null) ({ onRelink(listOf(tileId), null, emptyList()) }) else null
		Menu(
			items =
				relinkMenuItems(
					labels = labels,
					groups = groups,
					current = current,
					query = query,
					onQueryChange = { updated -> query = updated },
					onUnbind = unbind,
					onDelete = onDelete.takeIf { canDelete },
					onPick = { sourceId, layerKey -> onRelink(listOf(tileId), relinkTargetRef(tiles, sourceId, layerKey), emptyList()) },
				),
			onDismissRequest = { open = false },
			positionProvider = BelowAnchorPositionProvider,
		)
	}
}