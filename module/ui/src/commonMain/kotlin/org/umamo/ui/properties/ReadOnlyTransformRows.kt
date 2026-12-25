package org.umamo.ui.properties

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.Pose
import org.umamo.edit.transform.MeshBounds
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.kit.field.FieldStack
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.model.rememberShownPlacement
import org.umamo.ui.resources.*
import org.umamo.ui.transform.ShownPlacement
import org.umamo.ui.transform.partWorldBounds

/*
 * The Transform rows of a part: where the viewport shows what it holds, read-only until a part can be moved from the
 * panel.  A part is placed by the drawables it holds, as Position and Size like a drawable.  Like the drawable rows,
 * each row resolves what is shown in the composition (rememberShownPlacement), so a pose scrub, an unkeyed pose, a
 * drag of a warp or a bone, or a mode switch moves the numbers without the model changing.
 */

/** A part's descriptions: the bounds of what it holds. */
private val PART_BOUNDS_TEXT =
	BoundsRowText(
		Res.string.properties_part_position_x_description,
		Res.string.properties_part_position_z_description,
		Res.string.properties_part_size_x_description,
		Res.string.properties_part_size_z_description,
	)

/**
 * The descriptions of one read-only Position / Size pair, which say what the numbers measure for its kind.
 *
 * @property StringResource positionX Position X's description.
 * @property StringResource positionZ Position Z's description.
 * @property StringResource sizeX     Size X's description.
 * @property StringResource sizeZ     Size Z's description.
 */
private class BoundsRowText(
	val positionX: StringResource,
	val positionZ: StringResource,
	val sizeX: StringResource,
	val sizeZ: StringResource,
)

/**
 * One read-only field: its label, its description, and the value it shows.
 *
 * @property StringResource  label       The field's label.
 * @property StringResource  description The field's description.
 * @property Float           value       The value shown.
 * @property Int             decimals    The decimals shown.
 * @property StringResource? unitSuffix  The unit after the value, or null with none.
 */
private class ReadOnlyField(
	val label: StringResource,
	val description: StringResource,
	val value: Float,
	val decimals: Int = 1,
	val unitSuffix: StringResource? = null,
)

/**
 * One of a part's two Transform rows: the Position pair or the Size pair of everything it holds.
 *
 * @param PropertyContext context  The row's context (its session supplies what is shown).
 * @param PartId          partId   The shown part.
 * @param Boolean         showSize False for the Position pair, true for the Size pair.
 */
@Composable
internal fun PartTransformRows(context: PropertyContext, partId: PartId, showSize: Boolean) {
	val shown = rememberShownPlacement(context.session, context.puppet)
	// Keyed, because this captures every drawable the part holds through the deformer chain; the context's memo
	// lets the Position row and the Size row share that one capture.
	val bounds = remember(context.puppet, shown, partId) { context.partBoundsMemo.boundsOf(context.puppet, shown, partId) }
	ReadOnlyBoundsRows(context.puppet, bounds, showSize, PART_BOUNDS_TEXT)
}

/**
 * The Position pair or the Size pair of a read-only box, Position measured from the world axes.
 *
 * @param PuppetModel   puppet   The model, whose world origin Position is measured from.
 * @param MeshBounds?   bounds   The box (x across, y up, the panel's Z), or null when there is none to show.
 * @param Boolean       showSize False for the Position pair, true for the Size pair.
 * @param BoundsRowText text     What the fields measure for this kind.
 */
@Composable
private fun ReadOnlyBoundsRows(puppet: PuppetModel, bounds: MeshBounds?, showSize: Boolean, text: BoundsRowText) {
	if (bounds == null) {
		// One note for the pair of rows, not one each.
		if (!showSize) {
			MutedNote(Res.string.properties_transform_unavailable)
		}

		return
	}

	if (showSize) {
		ReadOnlyFieldStack(
			ReadOnlyField(Res.string.properties_field_size_x, text.sizeX, bounds.width),
			ReadOnlyField(Res.string.properties_field_size_z, text.sizeZ, bounds.height),
		)
	} else {
		WorldPositionFields(
			puppet = puppet,
			worldX = bounds.centerX,
			worldZ = bounds.centerY,
			xDescription = text.positionX,
			zDescription = text.positionZ,
			enabled = false,
		)
	}
}

/**
 * A joined stack of dimmed fields that show a value and take no input.
 *
 * @param ReadOnlyField fields The fields, top to bottom.
 */
@Composable
private fun ReadOnlyFieldStack(vararg fields: ReadOnlyField) {
	FieldStack(
		fields.map { field ->
			{ position ->
				PropertyFieldRow(stringResource(field.label), description = stringResource(field.description)) {
					NumberField(
						value = field.value,
						onValueChange = {},
						modifier = Modifier.fillMaxWidth(),
						range = UNBOUNDED_RANGE,
						decimals = field.decimals,
						unitSuffix = field.unitSuffix?.let { suffix -> stringResource(suffix) },
						enabled = false,
						stackPosition = position,
					)
				}
			}
		},
	)
}

/**
 * A single-slot cache of the last part bounds a Transform row measured, held on the [PropertyContext] both of a
 * part's rows are handed, so the Position row and the Size row share one capture of everything the part holds.
 * Each row recomposes on its own when what is shown moves, and keeps the context it was given, so the second row
 * to ask for the same model, placement, and part gets the first one's answer.
 */
internal class PartBoundsMemo {
	private var model: PuppetModel? = null
	private var pose: Pose? = null
	private var forms: DeformerFormOverrides? = null
	private var drawableWorld: Map<DrawableId, FloatArray>? = null
	private var partId: PartId? = null
	private var bounds: MeshBounds? = null

	/**
	 * The world bounds of everything [partId] holds where [shown] has it (see partWorldBounds), measured again only
	 * when the model, the pose, the forms, the moved drawables, or the part differs from the last call's.  The pose and
	 * the forms compare by value: each row resolves a placement of its own, and the two hold the same one.  The moved
	 * drawables compare as the one map a gesture's frame published, which both rows are handed.
	 *
	 * @param PuppetModel    model  The document model.
	 * @param ShownPlacement shown  Where the rig is shown.
	 * @param PartId         partId The part to measure.
	 * @return MeshBounds? The bounds, or null when nothing the part holds is on screen.
	 */
	fun boundsOf(model: PuppetModel, shown: ShownPlacement, partId: PartId): MeshBounds? {
		if (model === this.model && partId == this.partId && shown.pose == pose && shown.forms == forms && shown.drawableWorld === drawableWorld) {
			return bounds
		}

		val measured = partWorldBounds(model, shown, partId)
		this.model = model
		pose = shown.pose
		forms = shown.forms
		drawableWorld = shown.drawableWorld
		this.partId = partId
		bounds = measured

		return measured
	}
}