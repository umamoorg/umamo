package org.umamo.edit.change

import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.RuntimeTarget

/** Changes to document-wide properties that live on the model root rather than on any one entity. */
sealed interface DocumentChange : Change {
	/**
	 * Sets the document canvas size in world units.  Document content, so it marks the document dirty.
	 *
	 * @property Float width  The new canvas width.
	 * @property Float height The new canvas height.
	 */
	data class SetCanvasSize(val width: Float, val height: Float) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.canvasSize"
	}

	/**
	 * Sets the world origin (where the viewport axis lines cross, in world space).  Document content, so
	 * it marks the document dirty.
	 *
	 * @property Float x The new world-origin x.
	 * @property Float z The new world-origin z (up).
	 */
	data class SetWorldOrigin(val x: Float, val z: Float) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.worldOrigin"
	}

	/**
	 * Sets the document's runtime-compatibility target.  Document content, so it marks the document
	 * dirty.
	 *
	 * @property RuntimeTarget target The new runtime target.
	 */
	data class SetRuntimeTarget(val target: RuntimeTarget) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.runtimeTarget"
	}

	/**
	 * Switches the puppet between displaying from its source artwork and from the packed atlas.
	 * Document content - the source formats author it - so it marks the document dirty.
	 *
	 * @property Boolean fromSourceLayers True to display from the source artwork, false from the atlas.
	 */
	data class SetSourceLayerDisplay(val fromSourceLayers: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.sourceLayerDisplay"
	}

	/**
	 * Moves one or more pieces of source art to new spots on their pages, re-mapping every drawable
	 * over them - one step for a whole placement gesture, however many tiles it carried.  Document
	 * content - a pack is authored - so it marks the document dirty.
	 *
	 * The label names the operator that ran, so the history panel and the operation settings strip
	 * read Rotate or Scale when that is what happened; a placement written by no gesture at all (a
	 * property edit, a test) reads as a move.
	 *
	 * @property List<AtlasTileId> tileIds The tiles that moved.
	 * @property MeshOperatorKind? kind    The placement operator that produced the move, or null.
	 */
	data class SetAtlasPlacement(
		val tileIds: List<AtlasTileId>,
		val kind: MeshOperatorKind? = null,
	) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String =
			when (kind) {
				MeshOperatorKind.Rotate -> "change.document.atlasPlacement.rotate"

				MeshOperatorKind.Scale -> "change.document.atlasPlacement.scale"

				// A placement has no slide and no envelope; one arriving under such a kind can only have moved.
				MeshOperatorKind.Grab, MeshOperatorKind.VertexSlide, MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff, null -> "change.document.atlasPlacement"
			}
	}

	/**
	 * Pins or unpins one or more pieces of packed source art, so a repack keeps (or may move) their
	 * placements.  Editor state on the model, undoable like any other edit; it marks the document
	 * dirty because the native format will carry it.
	 *
	 * @property List<AtlasTileId> tileIds The tiles pinned or unpinned.
	 * @property Boolean           pinned  True to pin, false to unpin.
	 */
	data class SetAtlasPin(
		val tileIds: List<AtlasTileId>,
		val pinned: Boolean,
	) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (pinned) "change.document.atlasPin" else "change.document.atlasUnpin"
	}

	/**
	 * Repacks the whole atlas: a new page inventory, every tile placed anew, every bound drawable
	 * re-mapped over it.  Document content - the pack is authored - so it marks the document dirty.
	 *
	 * @property Int tileCount The number of tiles placed onto the new pages.
	 * @property Int pageCount The number of pages the repack produced.
	 */
	data class RepackAtlas(val tileCount: Int, val pageCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.atlasRepack"
	}

	/**
	 * Rebinds one piece of source art to another layer of a listed artwork file, or unbinds it.
	 * Document content the native format carries, so it marks the document dirty.
	 *
	 * @property AtlasTileId tileId The tile rebound.
	 * @property Boolean     bound  True when a layer was bound, false when the tile was unbound.
	 */
	data class SetTileSource(val tileId: AtlasTileId, val bound: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (bound) "change.document.tileSource" else "change.document.tileUnbind"
	}

	/**
	 * Removes one piece of source art from the atlas: a tile no drawable samples (its drawables were
	 * deleted, or it never had any), so it stops taking a page slot and a Sources row.  Its pixels stay
	 * in the document's raster store, so undo shows it again.  Document content, so it marks the
	 * document dirty.  With [ignoredLayer] the layer the tile was bound to is marked ignored in the same
	 * step, so a reload does not mint the art back (Settings > Import decides).
	 *
	 * @property AtlasTileId tileId       The tile removed.
	 * @property Boolean     ignoredLayer Whether the tile's layer was marked ignored with it.
	 */
	data class DeleteTile(val tileId: AtlasTileId, val ignoredLayer: Boolean = false) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (ignoredLayer) "change.document.deleteTileIgnore" else "change.document.deleteTile"
	}

	/**
	 * Marks or clears the ignore on one layer of a listed artwork file: while marked, a reload leaves the
	 * layer out of the rig instead of minting a drawable for it.  Document content the native format
	 * carries, so it marks the document dirty.
	 *
	 * @property ArtSourceId sourceId The file.
	 * @property String      layerKey The layer's key within it.
	 * @property Boolean     ignored  True when the layer was marked, false when the mark was cleared.
	 */
	data class SetLayerIgnored(val sourceId: ArtSourceId, val layerKey: String, val ignored: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (ignored) "change.document.layerIgnore" else "change.document.layerUnignore"
	}

	/**
	 * Adds an artwork file to the document: its source record and layer inventory, one tile and one
	 * drawable per layer with art, one part per folder, packed onto the pages beside the existing art.
	 * Document content, so it marks the document dirty.
	 *
	 * @property String sourceName    The file's display name.
	 * @property Int    drawableCount How many drawables it added.
	 */
	data class AddArtwork(val sourceName: String, val drawableCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.importArtwork"
	}

	/**
	 * Reloads the document's artwork files: every changed layer's tile replaced with its new art, a lost
	 * layer's tile rebound to the layer that re-created it, the layers the files gained added, the untouched
	 * drawables following their layers' eye toggles, the inventories refreshed, and the changed tiles packed
	 * beside the existing art - one step for however many files were read.  Document content, so it marks
	 * the document dirty.
	 *
	 * @property Int fileCount       How many files were re-read.
	 * @property Int replacedCount   How many tiles took new art (the rebound ones among them).
	 * @property Int addedCount      How many drawables the files' new layers added.
	 * @property Int matchedCount    How many tiles the matcher rebound to a re-created layer.
	 * @property Int missingCount    How many bound layers the files no longer have (left for review).
	 * @property Int visibilityCount How many drawables followed their layer's eye toggle in the file.
	 */
	data class ReloadArtwork(
		val fileCount: Int,
		val replacedCount: Int,
		val addedCount: Int,
		val matchedCount: Int,
		val missingCount: Int,
		val visibilityCount: Int = 0,
	) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.reloadArtwork"
	}

	/**
	 * Rebinds a tile to another source layer with that layer's art pulled in: the tile replaced, its
	 * drawables carried over it, the file's inventory refreshed.  Document content, so it marks the
	 * document dirty.  A rebinding that could not pull the art (the file missing) is a
	 * [SetTileSource] instead.
	 *
	 * @property AtlasTileId tileId The tile that was rebound (its id before the replacement).
	 */
	data class RelinkArtwork(val tileId: AtlasTileId) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.relinkArtwork"
	}

	/**
	 * Matches the bindings the files no longer resolve to the layers the matcher is confident about:
	 * every accepted tile rebound with its layer's art pulled in and packed beside the existing art,
	 * the inventories refreshed - one step for however many files were scored.  Document content, so it
	 * marks the document dirty.
	 *
	 * @property Int matchedCount   How many tiles were rebound.
	 * @property Int remainingCount How many bindings are still left for review.
	 */
	data class MatchArtwork(val matchedCount: Int, val remainingCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.matchArtwork"
	}

	/**
	 * Repoints one artwork record at another file: the record's name, path, and format rewritten, every
	 * binding the new file resolves by key reloaded, the confident matches rebound, and the rest flagged
	 * for review with the file's layers left as their candidates.  Document content, so it marks the
	 * document dirty.
	 *
	 * @property String sourceName   The new file's display name.
	 * @property Int    matchedCount How many bindings the new file resolved by key (changed or not).
	 * @property Int    reboundCount How many bindings the matcher rebound to the new file's layers.
	 * @property Int    missingCount How many bindings neither resolved, left for review.
	 */
	data class ReplaceArtwork(val sourceName: String, val matchedCount: Int, val reboundCount: Int, val missingCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.replaceArtwork"
	}
}