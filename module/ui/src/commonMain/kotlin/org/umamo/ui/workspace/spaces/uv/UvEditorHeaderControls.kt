package org.umamo.ui.workspace.spaces.uv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.chip.DropdownChip
import org.umamo.ui.kit.container.OverflowRowScope
import org.umamo.ui.kit.menu.Menu
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalPuppetTextures
import org.umamo.ui.model.documentIsOpen
import org.umamo.ui.resources.*
import org.umamo.ui.viewport.uv.atlasPageIndexFor
import org.umamo.ui.viewport.uv.uvProportionalRadiusRange
import org.umamo.ui.viewport.uv.uvProportionalRadiusSeed
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.spaces.MeshSelectModeButtons
import org.umamo.ui.workspace.spaces.OverlaysHeaderControl
import org.umamo.ui.workspace.spaces.PivotModeDropdown
import org.umamo.ui.workspace.spaces.ProportionalEditControls
import org.umamo.ui.workspace.spaces.ProportionalSizeField
import org.umamo.ui.workspace.spaces.SnapDropdown
import org.umamo.ui.workspace.spaces.SnapMenuKind

/**
 * Adds the texture selector, layer picker, and shared edit controls to the UV editor area header.
 *
 * Edit-mode controls drive the shared session selection, while the texture selector, proportional
 * size, and overlays read and write the area's own [UvEditorViewState].
 *
 * @param AreaScope scope The hosting area's scope carrying the shared view state.
 */
internal fun OverflowRowScope.uvEditorHeaderControls(scope: AreaScope) {
	val viewState = scope.spaceState(UV_EDITOR_VIEW_STATE_KEY) { UvEditorViewState() }
	item("textureSelector") {
		// Gate on documentIsOpen so empty items collapse the strip when no document is loaded.
		if (documentIsOpen()) {
			UvTextureSelectorDropdown(viewState)
		}
	}
	item("layerPicker") {
		// Only worth offering when the document retains artwork to search.
		if (LocalPuppet.current?.atlas?.tiles?.isNotEmpty() == true) {
			UvLayerPickerChip()
		}
	}
	// The UV editor is view-only in Pose mode, so its element controls show in Edit mode alone.
	item("selectMode") { MeshSelectModeButtons(shownIn = { mode, _ -> mode == EditorMode.Edit }) }
	flexibleSpace()
	item("pivot") { PivotModeDropdown() }
	item("snap") { SnapDropdown(SnapMenuKind.UvEditor) }
	item("proportional") { ProportionalEditControls(size = uvProportionalSizeField(viewState.proportionalRadii), shownIn = { mode, _ -> mode == EditorMode.Edit }) }
	flexibleSpace()
	item("overlays") {
		if (documentIsOpen()) {
			OverlaysHeaderControl(viewState.overlays)
		}
	}
}

/**
 * Dropdown choosing between Follow Selection, the source-layer view, and individual atlas pages.
 * Writes [UvEditorViewState] directly as per-area view state.
 *
 * @param UvEditorViewState viewState The area's shared texture-selection state.
 */
@Composable
private fun UvTextureSelectorDropdown(viewState: UvEditorViewState) {
	val model = LocalPuppet.current ?: return
	val textures = LocalPuppetTextures.current
	val atlases = textures?.atlases.orEmpty()
	val hasSourceArt = model.atlas.tiles.isNotEmpty()
	val storedSelection = viewState.textureSelection
	// Resolve against available pages and artwork so the chip always displays the active view.
	val effectiveSelection =
		when {
			storedSelection is UvTextureSelection.PinnedPage && storedSelection.pageIndex in atlases.indices -> storedSelection
			storedSelection is UvTextureSelection.SourceLayer && hasSourceArt -> storedSelection
			else -> UvTextureSelection.FollowSelection
		}
	val currentLabel =
		when (effectiveSelection) {
			is UvTextureSelection.PinnedPage -> stringResource(Res.string.uv_texture_selector_page, effectiveSelection.pageIndex + 1)
			UvTextureSelection.SourceLayer -> stringResource(Res.string.uv_texture_selector_layer)
			UvTextureSelection.FollowSelection -> stringResource(Res.string.uv_texture_selector_follow)
		}
	// Resolve through atlasPageIndexFor so session-created duplicates sharing a source are counted.
	val meshedCountByPage =
		remember(model, textures) {
			val counts = IntArray(atlases.size)

			if (textures != null) {
				for (drawable in model.drawables) {
					if (drawable.mesh != null) {
						val pageIndex = atlasPageIndexFor(drawable, textures)

						if (pageIndex != null && pageIndex in counts.indices) {
							counts[pageIndex] = counts[pageIndex] + 1
						}
					}
				}
			}

			counts
		}
	var expanded by remember { mutableStateOf(false) }
	// Menu dismiss closes the popup automatically, so onSelect does not need to toggle expanded.
	val followRow =
		MenuItem.Action(
			label = stringResource(Res.string.uv_texture_selector_follow),
			onSelect = { viewState.textureSelection = UvTextureSelection.FollowSelection },
		)
	val pageRows =
		atlases.mapIndexed { pageIndex, page ->
			MenuItem.Action(
				label =
					pluralStringResource(
						Res.plurals.uv_texture_selector_page_row,
						meshedCountByPage[pageIndex],
						pageIndex + 1,
						page.width,
						page.height,
						meshedCountByPage[pageIndex],
					),
				onSelect = { viewState.textureSelection = UvTextureSelection.PinnedPage(pageIndex) },
			)
		}
	// Offered only when the document retains source artwork; a MOC3 origin has none.
	val layerRow =
		if (hasSourceArt) {
			MenuItem.Action(
				label = stringResource(Res.string.uv_texture_selector_layer),
				onSelect = { viewState.textureSelection = UvTextureSelection.SourceLayer },
			)
		} else {
			null
		}
	DropdownChip(
		expanded = expanded,
		onExpandRequest = { expanded = true },
		contentDescription = currentLabel,
		label = currentLabel,
	) {
		Menu(
			items = listOfNotNull(followRow, layerRow) + pageRows,
			onDismissRequest = { expanded = false },
			positionProvider = BelowAnchorPositionProvider,
		)
	}
}

/**
 * Builds the Proportional Size field for the area's current surface in texels, seeded from surface
 * size before any gesture resizes it.
 *
 * @param UvProportionalRadii radii The area's per-surface radii.
 * @return ProportionalSizeField? The field, or null when no surface is shown.
 */
@Composable
private fun uvProportionalSizeField(radii: UvProportionalRadii): ProportionalSizeField? {
	val surface = radii.shownSurface ?: return null
	val radiusState = radii.stateFor(surface)

	return ProportionalSizeField(
		value = radiusState.value ?: uvProportionalRadiusSeed(surface.displayWidth, surface.displayHeight),
		onValueChange = { radius -> radiusState.value = radius },
		range = uvProportionalRadiusRange(surface.displayWidth, surface.displayHeight),
	)
}