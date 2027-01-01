package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.TargetShape
import org.umamo.edit.editsElements
import org.umamo.edit.selectsObjects
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.beginUvOperator
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentState
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.workspace.SpaceScope

/**
 * Modal transform commands (Grab, Rotate, Scale), their cancel signal, and To Shape wrap commands.
 *
 * Each binding dispatches by hovered surface and active mode; session methods enforce their own
 * preconditions.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting      routing       Resolves which area the pointer means at dispatch time.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun transformCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.Transform,
		// Toolbar transforms, active while their corresponding operator is running.
		Command(
			"mesh.grab",
			title = Res.string.cmd_mesh_grab,
			availability = availability.hasDocument,
			availableFor = availability.toolsWorkThere,
			spaces = SpaceScope.WorkSurfaces,
			hint = CommandHint(Res.string.status_bind_grab),
			group = CommandSection.ToolTransform,
			icon = LocalUmamoIcons.toolGrab,
			stateFor = operatorState(editorSession, MeshOperatorKind.Grab),
		) { argument ->
			beginTransform(editorSession, MeshOperatorKind.Grab, routing.aimedAt(argument))
		},
		Command(
			"mesh.rotate",
			title = Res.string.cmd_mesh_rotate,
			availability = availability.hasDocument,
			availableFor = availability.toolsWorkThere,
			spaces = SpaceScope.WorkSurfaces,
			hint = CommandHint(Res.string.status_bind_rotate),
			group = CommandSection.ToolTransform,
			icon = LocalUmamoIcons.toolRotate,
			stateFor = operatorState(editorSession, MeshOperatorKind.Rotate),
		) { argument ->
			beginTransform(editorSession, MeshOperatorKind.Rotate, routing.aimedAt(argument))
		},
		Command(
			"mesh.scale",
			title = Res.string.cmd_mesh_scale,
			availability = availability.hasDocument,
			availableFor = availability.toolsWorkThere,
			spaces = SpaceScope.WorkSurfaces,
			hint = CommandHint(Res.string.status_bind_scale),
			group = CommandSection.ToolTransform,
			icon = LocalUmamoIcons.toolScale,
			stateFor = operatorState(editorSession, MeshOperatorKind.Scale),
		) { argument ->
			beginTransform(editorSession, MeshOperatorKind.Scale, routing.aimedAt(argument))
		},
		// Cleanup signal clearing whichever of the three modal operator latches is live.
		Command(
			"mesh.modalCancel",
			title = null,
		) {
			editorSession?.clearMeshOperator()
			editorSession?.clearObjectOperator()
			editorSession?.clearUvOperator()
		},
		Command(
			"mesh.toShape.cylinder",
			title = Res.string.cmd_mesh_to_shape_cylinder,
			availability = availability.posingLattices,
			spaces = SpaceScope.Viewport2D,
		) {
			editorSession?.requestToShape(TargetShape.Cylinder, routing.viewportArea())
		},
		Command(
			"mesh.toShape.sphere",
			title = Res.string.cmd_mesh_to_shape_sphere,
			availability = availability.posingLattices,
			spaces = SpaceScope.Viewport2D,
		) {
			editorSession?.requestToShape(TargetShape.Sphere, routing.viewportArea())
		},
	)

/**
 * Returns the command state indicating whether a modal transform of [kind] is running (scoped to a toolbar button's
 * area when invoked with a surface argument).
 *
 * @param EditorSession?   editorSession The open document's session, or null.
 * @param MeshOperatorKind kind          The transform operator kind.
 * @return CommandArgumentState The state of the command that begins [kind].
 */
private fun operatorState(editorSession: EditorSession?, kind: MeshOperatorKind): CommandArgumentState =
	CommandArgumentState { argument ->
		editorSession?.activeOperator?.let { operator -> operator.kind == kind && isActiveFor(argument, operator.areaId) } == true
	}

/**
 * Begins a modal transform of [kind] on the hovered surface: a UV operator in a UV editor, or an
 * object/element operator in a 2D viewport.
 *
 * @param EditorSession?   session The active session, or null when no document is open.
 * @param MeshOperatorKind kind    The operator to begin (Grab / Scale / Rotate).
 * @param CommandRouting   routing Resolves the target surface at dispatch time.
 * @note The UV branch does not fall back to a viewport when [EditorSession.beginUvOperator] refuses.
 */
private fun beginTransform(session: EditorSession?, kind: MeshOperatorKind, routing: CommandRouting) {
	if (session == null) {
		return
	}

	when (val target = routing.transformTarget()) {
		is TransformTarget.Uv -> {
			session.beginUvOperator(kind, target.areaId)
		}

		is TransformTarget.Viewport -> {
			if (session.selectsObjects) {
				session.beginObjectOperator(kind, target.areaId)
			} else {
				session.beginMeshOperator(kind, target.areaId)
			}
		}

		// The pointer has never touched a viewport and is not over a UV editor: nowhere to run it.
		null -> {}
	}
}