package org.umamo.ui.viewport

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.BrushKind
import org.umamo.edit.DepthSurface
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.selectsObjects
import org.umamo.edit.toSelectionTarget
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.partNameByDrawable
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.titleInEffect
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.field.formatDecimals
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.workspace.LocalOperationStripInset
import kotlin.math.roundToInt

/** How wide each active-mesh info row may get before it ellipsizes, so one long name cannot cover the art. */
private val ACTIVE_MESH_INFO_MAX_WIDTH = 260.dp

/** Decimal places used when formatting strength in [BrushBadge], matching the strength field. */
private const val BRUSH_BADGE_STRENGTH_DECIMALS = 2

/**
 * The top-left active-object info chip shared by the 2D viewport and the UV editor, displaying part, name,
 * and parent deformer verbatim (never localized) capped at [ACTIVE_MESH_INFO_MAX_WIDTH].
 *
 * @param EditorSession session        The editor session.
 * @param Modifier      modifier       The layout modifier.
 * @param Boolean       showsDeformers Whether to show a chip for active deformers.
 */
@Composable
internal fun ActiveMeshInfoLabel(
	session: EditorSession,
	modifier: Modifier = Modifier,
	showsDeformers: Boolean = false,
) {
	val editorMode by session.mode.collectAsState()
	val meshSelection by session.meshSelection.collectAsState()
	val objectSelection by session.selection.collectAsState()
	val model by session.model.collectAsState()
	// Every lookup walks the whole model, so they are remembered per model instance - above the
	// resolution null-gates, so a selection change that toggles the chip never recomputes them.
	val partNameOfDrawable = remember(model) { model.partNameByDrawable() }
	val partNameById = remember(model) { model.parts.associate { part -> part.id to part.name } }
	val deformerById = model.deformerById
	// Where whole objects are selected the active one is the object selection's, a posed bone included; otherwise it
	// is the item whose elements the session holds.
	val activeTarget = (if (editorMode.selectsObjects(meshSelection)) objectSelection.active else meshSelection.activeOwner?.toSelectionTarget()) ?: return
	val (nameRow, deformerName) =
		when (activeTarget) {
			is SelectionTarget.Drawable -> {
				val activeDrawable = model.drawables.firstOrNull { drawable -> drawable.id == activeTarget.id } ?: return
				val partName = partNameOfDrawable[activeDrawable.id]
				infoRowOf(partName, activeDrawable.name) to activeDrawable.parentDeformerId?.let { deformerId -> deformerById[deformerId]?.name }
			}

			is SelectionTarget.Deformer -> {
				// The lattice Edit mode shapes names itself whether or not the area shows every deformer; a posed one shows
				// where deformers do (the UV editor is view-only in Pose mode).
				val activeDeformer = deformerById[activeTarget.id]?.takeIf { showsDeformers || editorMode == EditorMode.Edit } ?: return
				val partName = activeDeformer.partId?.let { partId -> partNameById[partId] }
				infoRowOf(partName, activeDeformer.name) to activeDeformer.parent?.let { parentId -> deformerById[parentId]?.name }
			}

			is SelectionTarget.Part -> {
				return
			}
		}
	val hudColors = LocalUmamoColors.current
	Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
		// One chip holding both rows (never two chips): one background reads as one fact about one object.
		Column(
			modifier =
				Modifier
					.padding(8.dp)
					.background(hudColors.viewportBadgeBackground, RoundedCornerShape(4.dp))
					.padding(horizontal = 8.dp, vertical = 3.dp),
		) {
			Text(
				text = nameRow,
				style = LocalUmamoTypography.current.labelMedium,
				color = hudColors.viewportBadgeText,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				modifier = Modifier.widthIn(max = ACTIVE_MESH_INFO_MAX_WIDTH),
			)

			if (deformerName != null) {
				Text(
					text = deformerName,
					style = LocalUmamoTypography.current.labelSmall,
					color = hudColors.viewportBadgeText,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.widthIn(max = ACTIVE_MESH_INFO_MAX_WIDTH),
				)
			}
		}
	}
}

/**
 * The chip's first row: "Part | Name", or the name alone for an object no part owns.
 *
 * @param String? partName The owning part's name, or null.
 * @param String  name     The object's own name.
 * @return String The row.
 */
private fun infoRowOf(partName: String?, name: String): String = if (partName != null) "$partName | $name" else name

/**
 * The bottom-left zoom readout shared by the 2D viewport and the UV editor.  Reads the live service camera
 * rather than the displayed frame's so the readout tracks scroll wheel gestures without lag.
 *
 * @param ViewportCamera? camera   The live service camera, or null before the first fit.
 * @param Modifier        modifier The layout modifier.
 */
@Composable
internal fun ViewportZoomBadge(
	camera: ViewportCamera?,
	modifier: Modifier = Modifier,
) {
	if (camera == null) {
		return
	}

	val hudColors = LocalUmamoColors.current
	// The operation settings strip owns the bottom-left while it shows; the badge lifts above it.
	val stripInset = LocalOperationStripInset.current
	Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
		Text(
			text = "${(camera.zoom * 100f).roundToInt()}%",
			color = hudColors.viewportBadgeText,
			style = LocalUmamoTypography.current.labelSmall,
			modifier =
				Modifier
					.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 8.dp + stripInset)
					.background(hudColors.viewportBadgeBackground, RoundedCornerShape(4.dp))
					.padding(horizontal = 6.dp, vertical = 2.dp),
		)
	}
}

/**
 * The name a modal operator goes by while it runs: the badge over the viewport and the sidebar's Active Tool
 * panel both show it.
 *
 * @return StringResource The operator's display name.
 */
internal fun MeshOperatorKind.labelResource(): StringResource =
	when (this) {
		MeshOperatorKind.Grab -> Res.string.status_bind_grab
		MeshOperatorKind.Scale -> Res.string.status_bind_scale
		MeshOperatorKind.Rotate -> Res.string.status_bind_rotate
		MeshOperatorKind.VertexSlide -> Res.string.cmd_mesh_vertex_slide
		MeshOperatorKind.EnvelopeRadius -> Res.string.status_bind_envelope_radius
		MeshOperatorKind.EnvelopeFalloff -> Res.string.status_bind_envelope_falloff
	}

/**
 * The top-center modal status badge showing the active operator name, axis lock, and optional proportional
 * editing state.
 *
 * @param MeshOperatorKind         operatorKind       The active operator.
 * @param TransformAxisConstraint? axisConstraint     The axis lock, or null when unconstrained.
 * @param ProportionalEditState?   proportionalState  The proportional state, or null to hide it.
 * @param Int?                     proportionalRadius The rounded influence radius in caller units, or null to hide.
 * @param String                   detail             Optional trailing text appended after the segments.
 * @param Modifier                 modifier           The layout modifier.
 */
@Composable
internal fun ModalOperatorBadge(
	operatorKind: MeshOperatorKind,
	axisConstraint: TransformAxisConstraint?,
	proportionalState: ProportionalEditState?,
	proportionalRadius: Int?,
	detail: String = "",
	modifier: Modifier = Modifier,
) {
	val operatorLabel = stringResource(operatorKind.labelResource())
	// A locked Rotate rotates about its axis in depth; a locked Grab or Scale runs along it.
	val rotatesAbout = operatorKind == MeshOperatorKind.Rotate
	val axisSuffix =
		when (axisConstraint) {
			TransformAxisConstraint.AxisX -> "  ${stringResource(if (rotatesAbout) Res.string.hud_about_x else Res.string.hud_along_x)}"
			TransformAxisConstraint.AxisZ -> "  ${stringResource(if (rotatesAbout) Res.string.hud_about_z else Res.string.hud_along_z)}"
			null -> ""
		}
	val proportionalSuffix =
		if (proportionalState != null && proportionalRadius != null) {
			val connectedSuffix = if (proportionalState.connectedOnly) "  ${stringResource(Res.string.hud_connected)}" else ""
			"  ${stringResource(Res.string.hud_proportional, falloffLabel(proportionalState.falloff), proportionalRadius)}$connectedSuffix"
		} else {
			""
		}
	ToolStatusChip(text = operatorLabel + axisSuffix + proportionalSuffix + detail, modifier = modifier)
}

/**
 * Displays the top-center HUD badge for an armed brush, showing its name, radius, and strength.
 *
 * @param BrushKind brush    The armed brush.
 * @param Modifier  modifier The layout modifier.
 */
@Composable
internal fun BrushBadge(brush: BrushKind, modifier: Modifier = Modifier) {
	val brushName = LocalCommands.current.titleInEffect(CommandFamily.Brush) ?: return
	// Read brush settings here so scrolling the wheel recomposes only this badge.
	val settings = LocalBrushSettings.current[brush]
	ToolStatusChip(
		text = stringResource(Res.string.hud_brush, brushName, settings.size.roundToInt(), formatDecimals(settings.strength, BRUSH_BADGE_STRENGTH_DECIMALS)),
		modifier = modifier,
	)
}

/**
 * Displays the top-center HUD badge showing Circle select's name and radius in the area where it is armed.
 *
 * @param EditorSession session  The session holding the active select tool.
 * @param String        areaId   The area hosting this badge.
 * @param Modifier      modifier The layout modifier.
 */
@Composable
internal fun CircleSelectBadge(session: EditorSession, areaId: String, modifier: Modifier = Modifier) {
	val selectTool by session.activeSelectTool.collectAsState()

	if ((selectTool as? ActiveSelectTool.Circle)?.areaId != areaId) {
		return
	}

	val size = LocalBrushSettings.current.circleSelectSize
	ToolStatusChip(text = stringResource(Res.string.hud_circle_select, stringResource(Res.string.cmd_mesh_circle_select), size.roundToInt()), modifier = modifier)
}

/**
 * Renders a top-center status chip describing the active tool in a viewport or UV editor.
 *
 * @param String   text     The localized status text.
 * @param Modifier modifier The layout modifier.
 */
@Composable
private fun ToolStatusChip(text: String, modifier: Modifier) {
	val hudColors = LocalUmamoColors.current
	Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
		Text(
			text = text,
			style = LocalUmamoTypography.current.labelMedium,
			color = hudColors.viewportBadgeText,
			modifier =
				Modifier
					.padding(top = 8.dp)
					.background(hudColors.viewportBadgeBackground, RoundedCornerShape(4.dp))
					.padding(horizontal = 8.dp, vertical = 3.dp),
		)
	}
}

/**
 * The short name of a proportional falloff curve: the one mapping the modal status badge, the operation strip, and
 * the falloff commands' labels among the curves all read (the palette commands carry their own longer titles).
 *
 * @param ProportionalFalloff falloff The falloff curve.
 * @return StringResource The falloff name.
 */
internal fun falloffLabelResource(falloff: ProportionalFalloff): StringResource =
	when (falloff) {
		ProportionalFalloff.Smooth -> Res.string.falloff_smooth
		ProportionalFalloff.Sphere -> Res.string.falloff_sphere
		ProportionalFalloff.Root -> Res.string.falloff_root
		ProportionalFalloff.InverseSquare -> Res.string.falloff_inverse_square
		ProportionalFalloff.Sharp -> Res.string.falloff_sharp
		ProportionalFalloff.Linear -> Res.string.falloff_linear
		ProportionalFalloff.Constant -> Res.string.falloff_constant
		ProportionalFalloff.Random -> Res.string.falloff_random
	}

/**
 * The localized short name of a proportional falloff curve.
 *
 * @param ProportionalFalloff falloff The falloff curve.
 * @return String The localized falloff name.
 */
@Composable
internal fun falloffLabel(falloff: ProportionalFalloff): String = stringResource(falloffLabelResource(falloff))

/**
 * The localized name of one of the Relax brush's methods, for the Tool tab and the operation strip.
 *
 * @param RelaxMethod method The method.
 * @return String The localized method name.
 */
@Composable
internal fun relaxMethodLabel(method: RelaxMethod): String =
	when (method) {
		RelaxMethod.Laplacian -> stringResource(Res.string.brush_method_laplacian)
		RelaxMethod.Hc -> stringResource(Res.string.brush_method_hc)
		RelaxMethod.Geometry -> stringResource(Res.string.brush_method_geometry)
	}

/**
 * The localized name of a depth surface, for the depth inset's readout and the operation strip's Surface row.
 *
 * @param DepthSurface surface The surface.
 * @return String The localized surface name.
 */
@Composable
internal fun depthSurfaceLabel(surface: DepthSurface): String =
	when (surface) {
		DepthSurface.Unchanged -> stringResource(Res.string.transform_depth_surface_unchanged)
		DepthSurface.Flat -> stringResource(Res.string.transform_depth_surface_flat)
		DepthSurface.Cylinder -> stringResource(Res.string.transform_depth_surface_cylinder)
		DepthSurface.Sphere -> stringResource(Res.string.transform_depth_surface_sphere)
	}