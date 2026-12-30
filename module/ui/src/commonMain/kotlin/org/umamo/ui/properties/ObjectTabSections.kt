package org.umamo.ui.properties

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.relation.RelationSlot
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Part
import org.umamo.ui.kit.field.AspectLockFieldPair
import org.umamo.ui.model.rememberShownPlacement
import org.umamo.ui.resources.*
import org.umamo.ui.transform.ItemWorldTransform
import org.umamo.ui.transform.drawableWorldTransform
import org.umamo.ui.transform.moved
import org.umamo.ui.transform.previewDrawableWorldCenter
import org.umamo.ui.transform.previewDrawableWorldSize
import org.umamo.ui.transform.previewWarpWorldCenter
import org.umamo.ui.transform.previewWarpWorldSize
import org.umamo.ui.transform.setDrawableWorldCenterAdjustable
import org.umamo.ui.transform.setDrawableWorldSizeAdjustable
import org.umamo.ui.transform.setWarpWorldCenterAdjustable
import org.umamo.ui.transform.setWarpWorldSizeAdjustable
import org.umamo.ui.transform.warpWorldTransform
import org.umamo.ui.workspace.operationstrip.LocalOperationStripArea

/*
 * Object tab sections for the shown item's universal placement and relation properties.
 */

/**
 * Object > Transform: world-space placement of the shown item (X right, Z up, Y into screen).
 *
 * Drawables and warps edit their world bounds through the deformer chain; bones edit via
 * BoneTransformRows.kt; parts display read-only bounds.  Items without transformable geometry emit
 * no rows so the section hides itself.
 */
internal val TransformSection =
	PropertySection(
		id = "object.transform",
		title = Res.string.properties_section_transform,
		rows = { context ->
			val drawable = context.activeDrawable()
			val deformer = context.activeDeformer()
			val part = context.activePart()
			val session = context.session
			val mesh = drawable?.mesh

			if (drawable != null && mesh != null && mesh.vertexCount > 0) {
				listOf(
					PropertyRow(
						terms = listOf(Res.string.properties_field_position_x, Res.string.properties_field_position_z),
					) { rowContext ->
						DrawableTransformRows(rowContext, drawable.id, showSize = false)
					},
					PropertyRow(
						terms = listOf(Res.string.properties_field_size_x, Res.string.properties_field_size_z),
					) { rowContext ->
						DrawableTransformRows(rowContext, drawable.id, showSize = true)
					},
				)
			} else if (deformer is Deformer.Rotation) {
				listOf(
					PropertyRow(
						terms = listOf(Res.string.properties_field_head_x, Res.string.properties_field_head_z),
					) { rowContext ->
						BoneTransformRows(rowContext, deformer.id, BoneTransformRow.Head)
					},
					PropertyRow(
						terms = listOf(Res.string.properties_field_tail_x, Res.string.properties_field_tail_z),
					) { rowContext ->
						BoneTransformRows(rowContext, deformer.id, BoneTransformRow.Tail)
					},
					PropertyRow(terms = listOf(Res.string.properties_field_length)) { rowContext ->
						BoneTransformRows(rowContext, deformer.id, BoneTransformRow.Length)
					},
					PropertyRow(
						terms = listOf(Res.string.properties_field_angle, Res.string.properties_field_scale),
					) { rowContext ->
						BoneTransformRows(rowContext, deformer.id, BoneTransformRow.AngleAndScale)
					},
					PropertyRow(terms = listOf(Res.string.properties_field_base_angle)) { _ ->
						DeformerBaseAngleField(deformer, session)
					},
				)
			} else if (deformer is Deformer.Warp) {
				listOf(
					PropertyRow(
						terms = listOf(Res.string.properties_field_position_x, Res.string.properties_field_position_z),
					) { rowContext ->
						WarpTransformRows(rowContext, deformer.id, showSize = false)
					},
					PropertyRow(
						terms = listOf(Res.string.properties_field_size_x, Res.string.properties_field_size_z),
					) { rowContext ->
						WarpTransformRows(rowContext, deformer.id, showSize = true)
					},
				)
			} else if (part != null) {
				listOf(
					PropertyRow(
						terms = listOf(Res.string.properties_field_position_x, Res.string.properties_field_position_z),
					) { rowContext ->
						PartTransformRows(rowContext, part.id, showSize = false)
					},
					PropertyRow(
						terms = listOf(Res.string.properties_field_size_x, Res.string.properties_field_size_z),
					) { rowContext ->
						PartTransformRows(rowContext, part.id, showSize = true)
					},
				)
			} else {
				// Empty rows hide the section card.
				emptyList()
			}
		},
	)

/** A drawable's Transform row descriptions. */
private val DRAWABLE_ROW_DESCRIPTIONS =
	TransformRowDescriptions(
		Res.string.properties_field_size_x_description,
		Res.string.properties_field_size_z_description,
		Res.string.properties_field_position_x_description,
		Res.string.properties_field_position_z_description,
	)

/** A warp's Transform row descriptions. */
private val WARP_ROW_DESCRIPTIONS =
	TransformRowDescriptions(
		Res.string.properties_warp_size_x_description,
		Res.string.properties_warp_size_z_description,
		Res.string.properties_warp_position_x_description,
		Res.string.properties_warp_position_z_description,
	)

/** Object > Relations: Parent part, parent deformer, masks/children of the shown item. */
internal val RelationsSection =
	PropertySection(
		id = "object.relations",
		title = Res.string.properties_section_relations,
		rows = { context ->
			val drawable = context.activeDrawable()
			val deformer = context.activeDeformer()
			val part = context.activePart()

			// Slot definitions supply both eligible candidates (excluding self subtrees) and writes.
			val owner =
				when {
					drawable != null -> SelectionTarget.Drawable(drawable.id)
					deformer != null -> SelectionTarget.Deformer(deformer.id)
					part != null -> SelectionTarget.Part(part.id)
					else -> null
				}

			if (owner == null) {
				emptyList()
			} else {
				buildList {
					add(
						PropertyRow(terms = listOf(Res.string.properties_part_ref)) { _ ->
							// Clearing a part's parent moves it back to the root.
							PartRelationRow(
								labelRes = Res.string.properties_part_ref,
								descriptionRes = Res.string.properties_part_ref_description,
								context = context,
								slot = RelationSlot.ParentPart(owner),
							)
						},
					)

					if (owner !is SelectionTarget.Part) {
						add(
							PropertyRow(terms = listOf(Res.string.properties_parent_deformer)) { _ ->
								DeformerRelationRow(
									labelRes = Res.string.properties_parent_deformer,
									descriptionRes = Res.string.properties_parent_deformer_description,
									context = context,
									slot = RelationSlot.ParentDeformer(owner),
								)
							},
						)
					}
				}
			}
		},
	)

/**
 * World-space Transform row operations for a drawable or warp.
 *
 * @property Function commitCenter  Moves the item's bounds center to (x, z), registering the strip in the area.
 * @property Function previewCenter Previews that move on the given [FieldScrubPreview].
 * @property Function commitSize    Resizes the item's bounds to (width, height), registering the strip in the area.
 * @property Function previewSize   Previews that resize on the given [FieldScrubPreview].
 */
private class TransformRowWrites(
	val commitCenter: EditorSession.(Float, Float, String?) -> Unit,
	val previewCenter: EditorSession.(FieldScrubPreview, Float, Float) -> Unit,
	val commitSize: EditorSession.(Float, Float, String?) -> Unit,
	val previewSize: EditorSession.(FieldScrubPreview, Float, Float) -> Unit,
)

/**
 * The four field descriptions of one item kind's Transform rows.
 *
 * @property StringResource sizeX     The Size X description.
 * @property StringResource sizeZ     The Size Z description.
 * @property StringResource positionX The Position X description.
 * @property StringResource positionZ The Position Z description.
 */
private class TransformRowDescriptions(
	val sizeX: StringResource,
	val sizeZ: StringResource,
	val positionX: StringResource,
	val positionZ: StringResource,
)

/**
 * The editor mode the Transform rows read, collected so a mode switch reaches them; Object mode with no session.
 *
 * @param PropertyContext context The row's context.
 * @return EditorMode The mode.
 */
@Composable
internal fun rememberRowMode(context: PropertyContext): EditorMode = context.session?.mode?.collectAsState()?.value ?: EditorMode.Object

/**
 * One of a drawable's two Transform rows - Position X/Z, or Size X/Z with its aspect lock - over its art's world box
 * ([TransformRows]).  A drawable without a mesh has no rows.
 *
 * @param PropertyContext context    The row's context (its session supplies what is shown and the mode).
 * @param DrawableId      drawableId The shown drawable.
 * @param Boolean         showSize   False for the Position pair, true for the Size pair.
 */
@Composable
private fun DrawableTransformRows(context: PropertyContext, drawableId: DrawableId, showSize: Boolean) {
	val shown = rememberShownPlacement(context.session, context.puppet)
	val mode = rememberRowMode(context)
	// Keyed to avoid re-evaluating the deformer chain on unrelated recompositions.
	val transform = remember(context.puppet, shown, mode, drawableId) { drawableWorldTransform(context.puppet, shown, drawableId, mode) } ?: return
	val writes =
		remember(drawableId) {
			TransformRowWrites(
				commitCenter = { centerX, centerZ, areaId -> setDrawableWorldCenterAdjustable(drawableId, centerX, centerZ, areaId) },
				previewCenter = { scrub, centerX, centerZ -> scrub.preview(previewDrawableWorldCenter(drawableId, centerX, centerZ)) },
				commitSize = { width, height, areaId -> setDrawableWorldSizeAdjustable(drawableId, width, height, areaId) },
				previewSize = { scrub, width, height -> scrub.preview(previewDrawableWorldSize(drawableId, width, height)) },
			)
		}

	TransformRows(context, transform, DRAWABLE_ROW_DESCRIPTIONS, writes, showSize)
}

/**
 * One of a warp's two Transform rows over its lattice's world box ([TransformRows]).  An edit moves the warp as a
 * whole, every form it carries, so its art follows.  When the pose does not draw the warp there is no box: the
 * Position row shows one note for the pair.
 *
 * @param PropertyContext context    The row's context (its session supplies what is shown and the mode).
 * @param DeformerId      deformerId The shown warp.
 * @param Boolean         showSize   False for the Position pair, true for the Size pair.
 */
@Composable
private fun WarpTransformRows(context: PropertyContext, deformerId: DeformerId, showSize: Boolean) {
	val shown = rememberShownPlacement(context.session, context.puppet)
	val mode = rememberRowMode(context)
	val transform = remember(context.puppet, shown, mode, deformerId) { warpWorldTransform(context.puppet, shown, deformerId, mode) }

	if (transform == null) {
		// One note for the pair of rows, not one each.
		if (!showSize) {
			MutedNote(Res.string.properties_transform_unavailable)
		}

		return
	}

	val writes =
		remember(deformerId) {
			TransformRowWrites(
				commitCenter = { centerX, centerZ, areaId -> setWarpWorldCenterAdjustable(deformerId, centerX, centerZ, areaId) },
				previewCenter = { scrub, centerX, centerZ -> scrub.previewPose(previewWarpWorldCenter(deformerId, centerX, centerZ)) },
				commitSize = { width, height, areaId -> setWarpWorldSizeAdjustable(deformerId, width, height, areaId) },
				previewSize = { scrub, width, height -> scrub.previewPose(previewWarpWorldSize(deformerId, width, height)) },
			)
		}

	TransformRows(context, transform, WARP_ROW_DESCRIPTIONS, writes, showSize)
}

/**
 * Shared world-bounds Position or Size row for drawables and warps.
 *
 * Resolves in composition so values follow pose scrubs, pending poses, and mode switches.
 *
 * @param PropertyContext          context      The row's context.
 * @param ItemWorldTransform       transform    The item's world box and whether the rows may write it.
 * @param TransformRowDescriptions descriptions The fields' descriptions.
 * @param TransformRowWrites       writes       The item's writes.
 * @param Boolean                  showSize     False for the Position pair, true for the Size pair.
 */
@Composable
private fun TransformRows(
	context: PropertyContext,
	transform: ItemWorldTransform,
	descriptions: TransformRowDescriptions,
	writes: TransformRowWrites,
	showSize: Boolean,
) {
	val session = context.session
	val bounds = transform.bounds
	val editable = session != null && transform.editable
	val scrub = rememberFieldScrubPreview(editable)
	// Evaluated at commit time so the strip reflects the pointer's area on release.
	val stripArea = LocalOperationStripArea.current

	if (showSize) {
		// Zero-extent axes have no aspect ratio, so locked edits adjust only the changed axis.
		AspectLockFieldPair(
			firstLabel = stringResource(Res.string.properties_field_size_x),
			firstDescription = stringResource(descriptions.sizeX),
			firstValue = bounds.width,
			secondLabel = stringResource(Res.string.properties_field_size_z),
			secondDescription = stringResource(descriptions.sizeZ),
			secondValue = bounds.height,
			range = DRAWABLE_EXTENT_RANGE,
			decimals = 1,
			enabled = editable,
			onCommit = { newWidth, newHeight ->
				scrub.commit { session?.let { live -> writes.commitSize(live, newWidth, newHeight, stripArea()) } }
			},
			onPreview = { newWidth, newHeight ->
				session?.let { live -> writes.previewSize(live, scrub, newWidth, newHeight) }
			},
			onScrubCancel = { scrub.end() },
		)
	} else {
		WorldPositionFields(
			puppet = context.puppet,
			worldX = bounds.centerX,
			worldZ = bounds.centerY,
			xDescription = descriptions.positionX,
			zDescription = descriptions.positionZ,
			enabled = editable,
			onCommit = { axis, worldValue ->
				val (centerX, centerZ) = axis.moved(worldValue, bounds.centerX, bounds.centerY)
				scrub.commit { session?.let { live -> writes.commitCenter(live, centerX, centerZ, stripArea()) } }
			},
			onPreview = { axis, worldValue ->
				val (centerX, centerZ) = axis.moved(worldValue, bounds.centerX, bounds.centerY)
				session?.let { live -> writes.previewCenter(live, scrub, centerX, centerZ) }
			},
			onScrubCancel = { scrub.end() },
		)
	}
}