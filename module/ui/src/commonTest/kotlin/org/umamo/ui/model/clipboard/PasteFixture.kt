package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.umamo.edit.EditorSession
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.model.repack.AtlasRepackReport
import kotlin.test.assertNotNull

/**
 * Creates a repack host for pasting into [session] with no page resolver or progress reporting.
 *
 * @param EditorSession    session The target session.
 * @param CoroutineScope   scope   Scope used to launch repacks.
 * @param SourceArtRasters art     The document's art rasters.
 * @param Function         report  Receives pack refusals; fails the test by default.
 * @return AtlasRepackHost The repack host.
 */
internal fun pasteHost(
	session: EditorSession,
	scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
	art: SourceArtRasters = SourceArtRasters { null },
	report: (AtlasRepackReport) -> Unit = { refused -> error("the pack must not refuse: ${refused.refusals.joinToString { refusal -> refusal.tileName }}") },
): AtlasRepackHost =
	AtlasRepackHost(
		session = session,
		artRasters = art,
		sessionAtlasPages = null,
		premultipliedAlpha = false,
		scope = scope,
		report = report,
		rememberOptions = { _, _ -> },
	)

/** Solid 16×16 RGBA image filled with [value] and full alpha. */
internal fun solidArt(value: Byte) = DecodedImage(ByteArray(16 * 16 * 4) { component -> if (component % 4 == 3) 0xFF.toByte() else value }, 16, 16)

/** Square drawable backed by [tileId], or untiled when null. */
private fun squareOver(id: DrawableId, tileId: AtlasTileId?) =
	Drawable(
		id = id,
		name = id.raw,
		parentDeformerId = null,
		blendMode = BlendMode.Normal,
		maskedBy = emptyList(),
		mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 16f, 0f, 16f, 16f, 0f, 16f), floatArrayOf(0f, 0f, 0.25f, 0f, 0.25f, 0.25f, 0f, 0.25f), intArrayOf(0, 1, 2, 0, 2, 3)),
		geometryGrid = null,
		atlasTileId = tileId,
	)

/** Puppet backed by a single artwork file at [path] with one layer per [drawableIds]. */
internal fun artworkPuppet(path: String, vararg drawableIds: String): PuppetModel {
	val drawables = drawableIds.mapIndexed { index, raw -> squareOver(DrawableId(raw), AtlasTileId("art-0/lyid:${index + 1}")) }
	val file = ArtSourceId("art-0")
	val tiles =
		drawables.mapIndexed { index, drawable ->
			AtlasTile(assertNotNull(drawable.atlasTileId), drawable.name, 16, 16, AtlasPlacement(0, index * 32f, 0f, 1f, 1f, 0f), source = SourceLayerRef(file, "lyid:${index + 1}", true))
		}
	val layers = tiles.map { tile -> ArtSourceLayer(assertNotNull(tile.source).layerKey, tile.name, "", 0, 0, 16, 16, visible = true) }

	return PuppetModel(
		parameters = emptyList(),
		parts = emptyList(),
		deformers = emptyList(),
		drawables = drawables,
		rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
		rootPartId = null,
		atlas = PuppetAtlas(pages = listOf(AtlasPage(64, 64)), tiles = tiles),
		sources = listOf(ArtSource(file, path.substringAfterLast('/'), path, "psd", layers)),
	)
}