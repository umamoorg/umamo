package org.umamo.ui.sidebar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.activeVertexGroup
import org.umamo.edit.lockedVertexGroups
import org.umamo.edit.weight.WeightVertex
import org.umamo.edit.weight.activeWeightVertexOf
import org.umamo.edit.weight.hasOtherSelectedVertices
import org.umamo.edit.weight.previewVertexWeight
import org.umamo.edit.weight.removeVerticesFromGroup
import org.umamo.edit.weight.setVertexWeight
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.weightsAt
import org.umamo.ui.action.CommandButton
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.ObserveForCommands
import org.umamo.ui.kit.StackAxis
import org.umamo.ui.kit.StackPosition
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.button.IconButtonAppearance
import org.umamo.ui.kit.field.FIELD_CONTROL_HEIGHT
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.roundToDecimals
import org.umamo.ui.kit.stackedShape
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.properties.WEIGHT_FIELD_STEP
import org.umamo.ui.properties.rememberFieldScrubPreview
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.transform.copyVertexWeightToSelected

/*
 * The Item tab's Vertex Weights panel: what the active vertex gives its parent and each vertex group it is in.
 *
 * A row names a group and holds the vertex's weight in it, to type or to scrub.  Beside the weight, one button copies
 * it to the other selected vertices and one takes the vertex out of the group.  The parent's row comes first and only
 * shows, since the parent keeps whatever the groups leave.  Setting a weight moves the others by the same rule Assign
 * follows, so while one is scrubbed the other rows move with it.
 */

/** The decimals a weight shows, and is set to. */
private const val VERTEX_WEIGHT_DECIMALS = 3

/** The part of a row its group's name takes; the weight and its buttons take the rest. */
private const val GROUP_NAME_SHARE = 0.45f

/** The seam between a weight and the buttons beside it. */
private val WEIGHT_ROW_SEAM = 1.dp

/** One of the buttons beside a weight, as tall as the field. */
private val WEIGHT_ROW_BUTTON_SIZE = DpSize(20.dp, FIELD_CONTROL_HEIGHT)

/**
 * Whether the Vertex Weights panel has a vertex to show: the active element of an Edit session is a vertex, and its
 * drawable has a vertex group.
 *
 * @param SidebarContext context The sidebar's context.
 * @return Boolean True when the panel shows.
 */
internal fun showsVertexWeights(context: SidebarContext): Boolean = context.mode == EditorMode.Edit && activeWeightVertexOf(context.puppet, context.meshSelection) != null

/**
 * The Vertex Weights panel's rows: the parent's share, a row per vertex group the active vertex is in, then the
 * commands over all of its weights.
 *
 * @param SidebarContext context The sidebar's context.
 */
@Composable
internal fun VertexWeightsPanel(context: SidebarContext) {
	val session = context.session ?: return
	val vertex = activeWeightVertexOf(context.puppet, context.meshSelection) ?: return
	val drawable = context.puppet.drawables.firstOrNull { candidate -> candidate.id == vertex.drawableId } ?: return
	val committedSkin = drawable.skin ?: return
	// A scrub of one weight moves the others, so the weights are read from the model it previews.
	val previewed = LocalPuppetRenderSync.current?.preview?.value
	val shownSkin = previewed?.drawables?.firstOrNull { candidate -> candidate.id == vertex.drawableId }?.skin ?: committedSkin
	val remembered = session.vertexGroups.collectAsState().value[vertex.drawableId]
	val activeGroup = drawable.activeVertexGroup(remembered)
	val locked = drawable.lockedVertexGroups(remembered)
	val canCopy = session.hasOtherSelectedVertices(vertex)
	val shownWeights = shownSkin.weightsAt(vertex.vertexIndex).associate { held -> held.deformerId to held.weight }

	WeightRow(
		name = stringResource(Res.string.properties_vertex_group_parent),
		active = activeGroup == VertexGroupRef.ParentShare,
		onActivate = { session.setActiveVertexGroup(vertex.drawableId, VertexGroupRef.ParentShare) },
	) {
		NumberField(
			value = shownSkin.parentWeightAt(vertex.vertexIndex),
			onValueChange = {},
			range = 0f..1f,
			modifier = Modifier.weight(1f),
			decimals = VERTEX_WEIGHT_DECIMALS,
			enabled = false,
		)
		Spacer(modifier = Modifier.width(WEIGHT_ROW_BUTTON_SIZE.width * 2 + WEIGHT_ROW_SEAM))
	}

	for ((deformerId1, weight) in committedSkin.weightsAt(vertex.vertexIndex)) {
		// Keyed on the vertex too: a value half typed for one vertex must never land on the next one clicked.
		key(vertex, deformerId1) {
			GroupWeightRow(
				session = session,
				vertex = vertex,
				deformerId = deformerId1,
				name = context.puppet.deformerById[deformerId1]?.name?.takeIf { name -> name.isNotBlank() } ?: deformerId1.raw,
				committedWeight = weight,
				shownWeight = shownWeights[deformerId1] ?: weight,
				active = activeGroup == VertexGroupRef.OfDeformer(deformerId1),
				locked = deformerId1 in locked,
				canCopy = canCopy,
			)
		}
	}

	// What the footer's commands read to say whether they apply: the active vertex and the vertices selected with it,
	// the locks, and the weights.
	ObserveForCommands(context.meshSelection, remembered, context.puppet)
	Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		for (command in LocalCommands.current.inGroup(CommandFamily.VertexWeights)) {
			CommandButton(command.id, modifier = Modifier.weight(1f), underHeading = true)
		}
	}
}

/**
 * The active vertex's row for one vertex group: the group's name, the weight, and the two buttons that act on it.  A
 * locked group's row only shows, with the lock where the remove button was.
 *
 * @param EditorSession session         The session.
 * @param WeightVertex  vertex          The active vertex.
 * @param DeformerId    deformerId      The deformer the group is of.
 * @param String        name            The deformer's display name.
 * @param Float         committedWeight The vertex's weight in the group.
 * @param Float         shownWeight     The weight to show, which a scrub of any row moves before it lands.
 * @param Boolean       active          Whether this is the drawable's active group.
 * @param Boolean       locked          Whether the group is locked.
 * @param Boolean       canCopy         Whether another vertex is selected for the weight to be copied to.
 */
@Composable
private fun GroupWeightRow(
	session: EditorSession,
	vertex: WeightVertex,
	deformerId: DeformerId,
	name: String,
	committedWeight: Float,
	shownWeight: Float,
	active: Boolean,
	locked: Boolean,
	canCopy: Boolean,
) {
	val icons = LocalUmamoIcons
	val shapes = LocalUmamoShapes.current
	val scrub = rememberFieldScrubPreview(enabled = !locked)
	WeightRow(name = name, active = active, onActivate = { session.setActiveVertexGroup(vertex.drawableId, VertexGroupRef.OfDeformer(deformerId)) }) {
		NumberField(
			value = shownWeight,
			onValueChange = { weight ->
				scrub.commit {
					// A field left as it was still hands back the rounded number it shows, which is not an edit.
					if (weight != roundToDecimals(committedWeight, VERTEX_WEIGHT_DECIMALS)) {
						session.setVertexWeight(vertex, deformerId, weight)
					}
				}
			},
			onPreview = { weight -> scrub.preview(session.previewVertexWeight(vertex, deformerId, weight)) },
			onScrubCancel = { scrub.end() },
			range = 0f..1f,
			modifier = Modifier.weight(1f),
			decimals = VERTEX_WEIGHT_DECIMALS,
			step = WEIGHT_FIELD_STEP,
			enabled = !locked,
			stackPosition = StackPosition.First,
			stackAxis = StackAxis.Horizontal,
		)
		IconButton(
			icon = icons.copy,
			onClick = { session.copyVertexWeightToSelected(vertex, deformerId) },
			contentDescription = stringResource(Res.string.sidebar_vertex_weight_copy),
			appearance = IconButtonAppearance.Segment(stackedShape(shapes.small, StackPosition.Middle, StackAxis.Horizontal)),
			size = WEIGHT_ROW_BUTTON_SIZE,
			glyphSize = 12.dp,
			enabled = canCopy && !locked,
		)
		IconButton(
			icon = if (locked) icons.locked else icons.close,
			onClick = { session.removeVerticesFromGroup(vertex.drawableId, deformerId, intArrayOf(vertex.vertexIndex)) },
			contentDescription = stringResource(if (locked) Res.string.sidebar_vertex_weight_locked else Res.string.sidebar_vertex_weight_remove),
			appearance = IconButtonAppearance.Segment(stackedShape(shapes.small, StackPosition.Last, StackAxis.Horizontal)),
			size = WEIGHT_ROW_BUTTON_SIZE,
			glyphSize = 12.dp,
			enabled = !locked,
		)
	}
}

/**
 * One row of the panel: a name that makes its group the active one, filled while it is, then the weight's controls.
 *
 * @param String   name       The group's name.
 * @param Boolean  active     Whether this is the drawable's active group.
 * @param Function onActivate Makes it the active group.
 * @param Function controls   The weight and what stands beside it, a hairline apart.
 */
@Composable
private fun WeightRow(name: String, active: Boolean, onActivate: () -> Unit, controls: @Composable RowScope.() -> Unit) {
	val colors = LocalUmamoColors.current
	val interaction = remember { MutableInteractionSource() }
	val hovered by interaction.collectIsHoveredAsState()
	val background =
		when {
			active -> colors.selection
			hovered -> colors.rowHover
			else -> Color.Transparent
		}
	Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
		// The sidebar is narrow, so the name in full is the hover text.
		Tooltip(text = name, modifier = Modifier.weight(GROUP_NAME_SHARE)) {
			Text(
				text = name,
				style = LocalUmamoTypography.current.bodySmall,
				color = if (active) colors.selectionText else colors.text,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier =
					Modifier
						.fillMaxWidth()
						.background(background, LocalUmamoShapes.current.small)
						.semantics { selected = active }
						// Not focusable: a click here must leave the keyboard with the shell root.
						.focusProperties { canFocus = false }
						.clickable(interactionSource = interaction, indication = null, onClick = onActivate)
						.padding(horizontal = 4.dp, vertical = 2.dp),
			)
		}
		Row(
			modifier = Modifier.weight(1f - GROUP_NAME_SHARE),
			horizontalArrangement = Arrangement.spacedBy(WEIGHT_ROW_SEAM),
			verticalAlignment = Alignment.CenterVertically,
			content = controls,
		)
	}
}