package org.umamo.edit.atlas

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.composeAffine
import org.umamo.runtime.model.placementAffine
import org.umamo.runtime.model.rotationAboutAffine
import org.umamo.runtime.model.scaleAboutAffine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/*
 * Model-space math for the placement gizmo that composes a page-space gesture affine onto a tile's
 * placement and resolving which tiles a selection covers.  Every affine uses the runtime's 2x3
 * row-major form (m00, m01, m02, m10, m11, m12) over page pixels, y down.
 */

/**
 * How far from orthogonal a composed affine's axes may be (normalized) before it stops being a
 * translation / rotation / scale and becomes a shear no placement can express.
 */
private const val PLACEMENT_SHEAR_TOLERANCE = 1e-4f

/**
 * Returns this placement with [pageAffine] applied on top (`pageAffine . placementAffine(this)`),
 * or null when the product is degenerate or introduces shear.
 *
 * Scale signs follow the receiver's so mirrored imports stay mirrored; rotation is normalized to (-180, 180].
 *
 * @param FloatArray pageAffine The gesture's transform in page pixels, applied after the placement.
 * @return AtlasPlacement? The composed placement, or null when the product is not TRS-expressible or
 *                         degenerate.
 */
fun AtlasPlacement.composedWith(pageAffine: FloatArray): AtlasPlacement? {
	val composed = composeAffine(pageAffine, placementAffine(this))
	val columnX0 = composed[0]
	val columnX1 = composed[3]
	val columnY0 = composed[1]
	val columnY1 = composed[4]
	val lengthX = hypot(columnX0, columnX1)
	val lengthY = hypot(columnY0, columnY1)

	if (lengthX == 0f || lengthY == 0f) {
		return null
	}

	// The two columns are the rotated, scaled unit axes; a placement keeps them perpendicular.
	val shear = abs(columnX0 * columnY0 + columnX1 * columnY1) / (lengthX * lengthY)

	if (shear > PLACEMENT_SHEAR_TOLERANCE) {
		return null
	}

	// The rotation is read off the x axis, negated back when that axis carries a mirror so the
	// receiver's sign convention survives; the y scale is then the y axis projected onto the rotated
	// y direction, which carries its own sign.
	val signX = if (scaleX < 0f) -1f else 1f
	val radians = atan2(columnX1 * signX, columnX0 * signX)
	val cosine = cos(radians)
	val sine = sin(radians)
	val scaleYSigned = columnY1 * cosine - columnY0 * sine

	return AtlasPlacement(
		pageIndex = pageIndex,
		positionX = composed[2],
		positionY = composed[5],
		scaleX = lengthX * signX,
		scaleY = scaleYSigned,
		rotationDegrees = (radians * 180.0 / PI).toFloat(),
	)
}

/**
 * Builds the page-space scale by ([factorX], [factorY]) about ([pivotX], [pivotY]) along
 * [placement]'s own axes: `T(P) . R(rotation) . diag(factorX, factorY) . R(-rotation) . T(-P)`.
 *
 * @param AtlasPlacement placement The placement whose axes the factors follow.
 * @param Float          pivotX    The pivot's x in page pixels.
 * @param Float          pivotY    The pivot's y in page pixels.
 * @param Float          factorX   The factor along the tile's x axis.
 * @param Float          factorY   The factor along the tile's y axis.
 * @return FloatArray The affine.
 */
fun localAxisScaleAboutAffine(
	placement: AtlasPlacement,
	pivotX: Float,
	pivotY: Float,
	factorX: Float,
	factorY: Float,
): FloatArray {
	val radians = (placement.rotationDegrees.toDouble() * PI / 180.0).toFloat()
	val intoTileAxes = rotationAboutAffine(pivotX, pivotY, -radians)
	val scaled = scaleAboutAffine(pivotX, pivotY, factorX, factorY)
	val outOfTileAxes = rotationAboutAffine(pivotX, pivotY, radians)

	return composeAffine(outOfTileAxes, composeAffine(scaled, intoTileAxes))
}

/**
 * Returns every packed tile under [selection], pinned or not, in document order.
 *
 * @param Selection selection The session's object selection.
 * @return Set<AtlasTileId> The placed tiles the selection covers, empty when there are none.
 */
fun PuppetModel.placementSelectedTileIds(selection: Selection): Set<AtlasTileId> {
	val selectedIds = selection.targets.mapNotNullTo(HashSet()) { target -> (target as? SelectionTarget.Drawable)?.id }

	if (selectedIds.isEmpty()) {
		return emptySet()
	}

	val tileIds = LinkedHashSet<AtlasTileId>()

	for (drawable in drawables) {
		if (drawable.id !in selectedIds) {
			continue
		}

		val tileId = drawable.atlasTileId ?: continue

		if (atlas.tileById[tileId]?.placement == null) {
			continue
		}

		tileIds.add(tileId)
	}

	return tileIds
}

/**
 * Returns the unpinned packed tiles under [selection] that a placement gesture moves.
 *
 * @param Selection selection The session's object selection.
 * @return Set<AtlasTileId> The movable placed tiles the selection covers, empty when there are none.
 */
fun PuppetModel.placementDragTileIds(selection: Selection): Set<AtlasTileId> =
	placementSelectedTileIds(selection).filterTo(LinkedHashSet()) { tileId -> atlas.tileById[tileId]?.pinned != true }