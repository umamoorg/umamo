package org.umamo.edit.change

import org.umamo.edit.MeshOperatorKind
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.RuntimeTarget

/** Changes to document-wide properties that live on the model root rather than on any one entity. */
sealed interface DocumentChange : Change {
	/**
	 * Sets the document canvas size in world units.
	 *
	 * @property Float width  The new canvas width.
	 * @property Float height The new canvas height.
	 */
	data class SetCanvasSize(val width: Float, val height: Float) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.canvasSize"
	}

	/**
	 * Sets the world origin in world space.
	 *
	 * @property Float x The new world-origin x.
	 * @property Float z The new world-origin z (up).
	 */
	data class SetWorldOrigin(val x: Float, val z: Float) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.worldOrigin"
	}

	/**
	 * Sets the document's runtime-compatibility target.
	 *
	 * @property RuntimeTarget target The new runtime target.
	 */
	data class SetRuntimeTarget(val target: RuntimeTarget) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.runtimeTarget"
	}

	/**
	 * Switches the puppet between displaying from its source artwork and from the packed atlas.
	 *
	 * @property Boolean fromSourceLayers True to display from the source artwork, false from the atlas.
	 */
	data class SetSourceLayerDisplay(val fromSourceLayers: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.sourceLayerDisplay"
	}

	/**
	 * Moves one or more atlas tiles on their pages and re-maps every drawable over them.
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
	 * Pins or unpins one or more atlas tiles so repacking preserves or may move their placements.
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
	 * Repacks the atlas and re-maps every bound drawable onto the new pages.
	 *
	 * @property Int tileCount The number of tiles placed onto the new pages.
	 * @property Int pageCount The number of pages the repack produced.
	 */
	data class RepackAtlas(val tileCount: Int, val pageCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.atlasRepack"
	}

	/**
	 * Rebinds an atlas tile to another layer of a listed artwork file, or unbinds it.
	 *
	 * @property AtlasTileId tileId The tile rebound.
	 * @property Boolean     bound  True when a layer was bound, false when the tile was unbound.
	 */
	data class SetTileSource(val tileId: AtlasTileId, val bound: Boolean) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (bound) "change.document.tileSource" else "change.document.tileUnbind"
	}

	/**
	 * Removes an unreferenced tile from the atlas, optionally marking its bound layer ignored.
	 *
	 * @property AtlasTileId tileId       The tile removed.
	 * @property Boolean     ignoredLayer Whether the tile's layer was marked ignored with it.
	 */
	data class DeleteTile(val tileId: AtlasTileId, val ignoredLayer: Boolean = false) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (ignoredLayer) "change.document.deleteTileIgnore" else "change.document.deleteTile"
	}

	/**
	 * Marks or clears the ignore flag on a layer of a listed artwork file.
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
	 * Adds an artwork file's source record, tiles, drawables, and parts to the document.
	 *
	 * @property String sourceName    The file's display name.
	 * @property Int    drawableCount How many drawables it added.
	 */
	data class AddArtwork(val sourceName: String, val drawableCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.importArtwork"
	}

	/**
	 * Reloads the document's artwork files, updating changed tiles, bindings, new layers, and visibility in one step.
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
	 * Rebinds a tile to another source layer and pulls in that layer's art.
	 *
	 * @property AtlasTileId tileId The tile that was rebound (its id before the replacement).
	 */
	data class RelinkArtwork(val tileId: AtlasTileId) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.relinkArtwork"
	}

	/**
	 * Rebinds unresolved tiles to confident layer matches and packs their new art in one step.
	 *
	 * @property Int matchedCount   How many tiles were rebound.
	 * @property Int remainingCount How many bindings are still left for review.
	 */
	data class MatchArtwork(val matchedCount: Int, val remainingCount: Int) : DocumentChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.document.matchArtwork"
	}

	/**
	 * Repoints an artwork record at another file, reloading matching bindings and flagging the rest for review.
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