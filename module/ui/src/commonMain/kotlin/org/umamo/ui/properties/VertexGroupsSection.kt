package org.umamo.ui.properties

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.DEFAULT_VERTEX_GROUP_WEIGHT
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.VertexGroupState
import org.umamo.edit.activeVertexGroup
import org.umamo.edit.lockedVertexGroups
import org.umamo.edit.weight.addVertexGroup
import org.umamo.edit.weight.removeVertexGroup
import org.umamo.edit.weight.setVertexGroupLocked
import org.umamo.edit.weight.vertexGroupCandidates
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.ui.action.CommandButton
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.ObserveForCommands
import org.umamo.ui.action.rememberCommandMenu
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.chip.DropdownChip
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyCheckboxRow
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.kit.field.RELATION_ROW_BUTTON_SIZE
import org.umamo.ui.kit.field.RelationListField
import org.umamo.ui.kit.menu.Menu
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.transform.ExportWeightLossMemo

/*
 * The Data tab's Vertex Groups section for a drawable with a mesh.
 *
 * A drawable has one vertex group for each deformer its vertices are weighted to, and its parent keeps whatever
 * weight the groups leave.  The list shows the parent's share first, then the groups in the skin's order.  One row is
 * the active group, the one Assign, Remove, Select, and Deselect act on, and a group can be locked against the weight
 * tools.  Which group is active, which are locked, the Weight, and Auto Normalize are the weight tools' settings: none
 * of them is an undo step or a change to the document.  Adding and removing a group are.  The last row counts the
 * vertices an export would take weight from, and shows only while there are some.
 */

/** The Vertex Groups list's name in the editor entry's `listHeights` (UMA §7.3). */
private const val VERTEX_GROUPS_LIST_NAME = "vertexGroups"

/** The step of a weight field's chevrons and scrub, the one Assign's own row on the operation strip takes. */
internal const val WEIGHT_FIELD_STEP = 0.01f

/** The section's menu: Remove from All, then the tools over all of a vertex's weights, the locks, and Remove All Groups. */
private val VERTEX_GROUP_MENU_ROWS = listOf(CommandMenuRow.Single("vertexGroup.removeFromAll"), CommandMenuRow.Separator, CommandMenuRow.Members(CommandFamily.Weights))

/**
 * Data (drawable): the drawable's vertex groups, with the controls that set weights in the active one.  Shown for any
 * drawable with a mesh, so a group can be added to one that has none.
 */
internal val VertexGroupsSection =
	PropertySection(
		id = "data.vertexGroups",
		title = Res.string.properties_section_vertex_groups,
		rows = { context ->
			val drawable = context.activeDrawable()?.takeIf { shown -> shown.mesh != null }

			if (drawable == null) {
				emptyList()
			} else {
				listOf(
					PropertyRow(terms = listOf(Res.string.properties_section_vertex_groups, Res.string.properties_vertex_group_add)) { rowContext -> VertexGroupList(drawable, rowContext) },
					PropertyRow(terms = listOf(Res.string.cmd_vertex_group_assign_row, Res.string.cmd_vertex_group_remove_from_row)) { rowContext ->
						VertexGroupButtons(drawable, rowContext, "vertexGroup.assign", "vertexGroup.removeFrom")
					},
					PropertyRow(terms = listOf(Res.string.cmd_vertex_group_select_row, Res.string.cmd_vertex_group_deselect_row)) { rowContext ->
						VertexGroupButtons(drawable, rowContext, "vertexGroup.select", "vertexGroup.deselect")
					},
					PropertyRow(terms = listOf(Res.string.weights_options_weight)) { rowContext -> WeightRow(rowContext) },
					PropertyRow(terms = listOf(Res.string.properties_field_auto_normalize)) { rowContext -> AutoNormalizeRow(rowContext) },
					PropertyRow(terms = listOf(Res.string.menu_weights)) { rowContext -> WeightsMenuRow(drawable, rowContext) },
					PropertyRow(terms = listOf(Res.string.properties_field_over_weight_limit, Res.string.cmd_weights_select_over_limit_row)) { rowContext -> OverWeightLimitRow(drawable, rowContext) },
				)
			}
		},
	)

/**
 * One row of the Vertex Groups list, or one deformer the add field offers.
 *
 * @property VertexGroupRef group The group, which is also the row's stable identity.
 * @property String         name  The display name: the deformer's own, or the parent's label.
 * @property UmamoIcon      icon  The type glyph.
 */
private data class VertexGroupEntry(val group: VertexGroupRef, val name: String, val icon: UmamoIcon)

/**
 * The entry for a deformer's group, named as the rig names the deformer.
 *
 * @param Deformer deformer The deformer.
 * @return VertexGroupEntry The entry.
 */
private fun groupEntryOf(deformer: Deformer): VertexGroupEntry = VertexGroupEntry(VertexGroupRef.OfDeformer(deformer.id), deformer.name.ifBlank { deformer.id.raw }, deformerIcon(deformer))

/**
 * A drawable's vertex groups as list rows: the parent's share, then one row per group in the skin's order.  A drawable
 * with no group lists nothing, since its parent then carries every vertex whole and there is no share to choose.
 *
 * @param Drawable        drawable    The drawable.
 * @param PropertyContext context     The context supplying the model.
 * @param String          parentLabel The parent's row label.
 * @return List<VertexGroupEntry> The rows, top to bottom.
 */
private fun vertexGroupEntriesOf(drawable: Drawable, context: PropertyContext, parentLabel: String): List<VertexGroupEntry> {
	val influences = drawable.skin?.influences.orEmpty()

	if (influences.isEmpty()) {
		return emptyList()
	}

	val parentIcon = drawable.parentDeformerId?.let { parentId -> context.puppet.deformerById[parentId] }?.let(::deformerIcon) ?: LocalUmamoIcons.mesh

	return buildList {
		add(VertexGroupEntry(VertexGroupRef.ParentShare, parentLabel, parentIcon))

		for (influence in influences) {
			// A group whose deformer the model lacks still lists, under its id, so it can be removed.
			add(context.puppet.deformerById[influence.deformerId]?.let(::groupEntryOf) ?: VertexGroupEntry(VertexGroupRef.OfDeformer(influence.deformerId), influence.deformerId.raw, LocalUmamoIcons.bone))
		}
	}
}

/**
 * The list of [drawable]'s vertex groups and the field to add one.  Rows can be activated, locked, or removed
 * (except the parent share).
 *
 * @param Drawable        drawable The shown drawable.
 * @param PropertyContext context  The context supplying the model and the session.
 */
@Composable
private fun VertexGroupList(drawable: Drawable, context: PropertyContext) {
	val session = context.session
	val viewState = LocalPropertiesViewState.current
	val remembered: VertexGroupState? = session?.vertexGroups?.collectAsState()?.value?.get(drawable.id)
	val locked = drawable.lockedVertexGroups(remembered)
	val lockDescription = stringResource(Res.string.properties_vertex_group_lock)
	RelationListField(
		entries = vertexGroupEntriesOf(drawable, context, stringResource(Res.string.properties_vertex_group_parent)),
		candidates = context.puppet.vertexGroupCandidates(drawable.id).map(::groupEntryOf),
		label = { entry -> entry.name },
		keyOf = { entry -> entry.group },
		icon = { entry -> entry.icon },
		onAdd = { entry -> (entry.group as? VertexGroupRef.OfDeformer)?.let { group -> session?.addVertexGroup(drawable.id, group.deformerId) } },
		onRemove = { entry -> (entry.group as? VertexGroupRef.OfDeformer)?.let { group -> session?.removeVertexGroup(drawable.id, group.deformerId) } },
		modifier = Modifier.fillMaxWidth(),
		addPlaceholder = stringResource(Res.string.properties_vertex_group_add),
		emptyLabel = stringResource(Res.string.properties_vertex_groups_empty),
		removeDescription = stringResource(Res.string.properties_vertex_group_remove),
		height = viewState?.listHeights?.get(VERTEX_GROUPS_LIST_NAME),
		onHeightChange = { dragged -> viewState?.listHeights?.set(VERTEX_GROUPS_LIST_NAME, dragged) },
		activeKey = drawable.activeVertexGroup(remembered),
		onActivate = session?.let { live -> { entry -> live.setActiveVertexGroup(drawable.id, entry.group) } },
		removable = { entry -> entry.group is VertexGroupRef.OfDeformer },
		entryControl = { entry ->
			val group = entry.group

			if (group is VertexGroupRef.OfDeformer) {
				val isLocked = group.deformerId in locked
				IconButton(
					icon = if (isLocked) LocalUmamoIcons.locked else LocalUmamoIcons.unlocked,
					onClick = { session?.setVertexGroupLocked(drawable.id, group.deformerId, !isLocked) },
					contentDescription = lockDescription,
					size = RELATION_ROW_BUTTON_SIZE,
					glyphSize = 12.dp,
					active = isLocked,
				)
			}
		},
	)
}

/**
 * Whether vertex group and weight commands target [drawable], observing the state that drives their availability.
 * In Edit mode, commands act on the session's active mesh, so controls are hidden under any other drawable's list.
 *
 * @param Drawable        drawable The shown drawable.
 * @param PropertyContext context  The context supplying the model and the session.
 * @return Boolean False in an Edit session over other meshes than the shown one.
 */
@Composable
private fun weightCommandsActOn(drawable: Drawable, context: PropertyContext): Boolean {
	val session = context.session
	// What the commands read to say whether they apply: the mode, the session's meshes and selected vertices, the
	// active group and the locks, and the model.
	ObserveForCommands(session?.mode?.collectAsState()?.value, session?.meshSelection?.collectAsState()?.value, session?.vertexGroups?.collectAsState()?.value, context.puppet)
	val editedMesh = session?.vertexGroupTarget()?.drawableId

	return editedMesh == null || editedMesh == drawable.id
}

/**
 * Two Vertex Groups commands side by side, hidden when they would target another mesh ([weightCommandsActOn]).
 *
 * @param Drawable        drawable The shown drawable.
 * @param PropertyContext context  The context supplying the model and the session.
 * @param String          first    The left button's command.
 * @param String          second   The right button's command.
 */
@Composable
private fun VertexGroupButtons(drawable: Drawable, context: PropertyContext, first: String, second: String) {
	if (!weightCommandsActOn(drawable, context)) {
		return
	}

	Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		CommandButton(first, modifier = Modifier.weight(1f), underHeading = true)
		CommandButton(second, modifier = Modifier.weight(1f), underHeading = true)
	}
}

/**
 * The Weight field: the weight Assign gives the selected vertices in the active group.
 *
 * @param PropertyContext context The context supplying the session.
 */
@Composable
private fun WeightRow(context: PropertyContext) {
	val session = context.session
	val weight = session?.vertexGroupWeight?.collectAsState()?.value ?: DEFAULT_VERTEX_GROUP_WEIGHT
	PropertyFieldRow(stringResource(Res.string.weights_options_weight), description = stringResource(Res.string.weights_options_weight_description)) {
		NumberField(
			value = weight,
			onValueChange = { value -> session?.setVertexGroupWeight(value) },
			range = 0f..1f,
			modifier = Modifier.fillMaxWidth(),
			decimals = 2,
			step = WEIGHT_FIELD_STEP,
			enabled = session != null,
		)
	}
}

/**
 * The Auto Normalize toggle: whether a weight edit keeps a vertex's bone weights summing to 1.
 *
 * @param PropertyContext context The context supplying the session.
 */
@Composable
private fun AutoNormalizeRow(context: PropertyContext) {
	val session = context.session
	PropertyCheckboxRow(
		checked = session?.autoNormalize?.collectAsState()?.value ?: true,
		onCheckedChange = { checked -> session?.setAutoNormalize(checked) },
		label = stringResource(Res.string.properties_field_auto_normalize),
		description = stringResource(Res.string.properties_field_auto_normalize_description),
		enabled = session != null,
	)
}

/**
 * The Weights dropdown menu ([VERTEX_GROUP_MENU_ROWS]), hidden when it would target another mesh
 * ([weightCommandsActOn]).
 *
 * @param Drawable        drawable The shown drawable.
 * @param PropertyContext context  The context supplying the model and the session.
 */
@Composable
private fun WeightsMenuRow(drawable: Drawable, context: PropertyContext) {
	if (!weightCommandsActOn(drawable, context)) {
		return
	}

	var expanded by remember { mutableStateOf(false) }
	val menu = rememberCommandMenu(VERTEX_GROUP_MENU_ROWS)
	val heading = stringResource(CommandFamily.Weights.heading)
	DropdownChip(
		expanded = expanded,
		onExpandRequest = { expanded = true },
		contentDescription = heading,
		label = heading,
		enabled = context.session != null,
	) {
		// The menu's own dismiss closes the popup, so a row's pick need not toggle `expanded`.
		Menu(items = menu(), onDismissRequest = { expanded = false }, positionProvider = BelowAnchorPositionProvider)
	}
}

/**
 * How many of the drawable's vertices an export would take weight from, with the button that selects them.  Hidden while
 * there are none, and when the button would act on another mesh ([weightCommandsActOn]).
 *
 * @param Drawable        drawable The shown drawable.
 * @param PropertyContext context  The context supplying the model and the session.
 */
@Composable
private fun OverWeightLimitRow(drawable: Drawable, context: PropertyContext) {
	val memo = remember(drawable.id) { ExportWeightLossMemo() }
	val vertexCount = drawable.mesh?.vertexCount ?: return
	val loss = memo.lossOf(context.puppet, drawable) ?: return

	if (!weightCommandsActOn(drawable, context)) {
		return
	}

	Column(modifier = Modifier.fillMaxWidth()) {
		PropertyFieldRow(stringResource(Res.string.properties_field_over_weight_limit), description = stringResource(Res.string.properties_field_over_weight_limit_description)) {
			// Out of the mesh's vertices, since a bare count beside the label reads as the limit itself.
			Text(text = stringResource(Res.string.status_mesh_vertices, loss.vertices.size, vertexCount), style = LocalUmamoTypography.current.bodySmall)
		}

		PropertyFieldRow(label = "") {
			// Asked in here as well: a field row's content recomposes on its own, and the button must follow what this reads.
			if (weightCommandsActOn(drawable, context)) {
				CommandButton("weights.selectOverLimit", modifier = Modifier.fillMaxWidth(), underHeading = true)
			}
		}
	}
}