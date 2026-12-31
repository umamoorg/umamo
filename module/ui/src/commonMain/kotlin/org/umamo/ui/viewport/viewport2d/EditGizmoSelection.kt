package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.render.ViewportCamera
import org.umamo.render.pick.deformerHitsAt
import org.umamo.render.puppet.DeformerRole
import org.umamo.render.puppet.DeformerShape
import org.umamo.render.puppet.bonePointsBetween
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.OverlayOpacity
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.gizmo.HIT_RADIUS_PX
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.MeshPickController
import org.umamo.ui.viewport.gizmo.OwnerBodyHit
import org.umamo.ui.viewport.gizmo.meshMarquee

/**
 * How this area's picks treat what faces away, by how its overlays draw it: front first where the area dims the back,
 * front only where it dims the back to nothing, and plain where it does not dim.  No area state (a standalone shell)
 * dims at the default opacity, as a fresh area does.
 *
 * @return BackFacingPick The area's rule.
 */
internal fun ViewportOverlayState?.backFacingPick(): BackFacingPick =
	when {
		this == null -> BackFacingPick.FrontFirst
		!shows(OverlayToggle.DimBackFacing) -> BackFacingPick.Plain
		this[OverlayOpacity.BackFacing] <= 0f -> BackFacingPick.FrontOnly
		else -> BackFacingPick.FrontFirst
	}

/**
 * The marquee (box + circle) machinery over the session's meshes (see meshMarquee).  The overlay holds one
 * per area, so every callback reads [geometries] when it runs.  A circle stroke publishes what it has
 * painted as the session's mesh preview, which the renderer's mesh overlay shows until the release commits
 * it.
 *
 * @param EditorSession                  session        The session owning the mesh selection and the armed tool.
 * @param BrushSettingsStore             brushSettings  The application's brush settings.
 * @param State<List<EditOwnerGeometry>> geometries     The session owners' live geometry.
 * @param Function                       backFacingPick How the area picks what faces away, read when a box lands or a brush paints.
 * @return MarqueeSelectController<MeshSelection> The marquee.
 */
internal fun editMarquee(
	session: EditorSession,
	brushSettings: BrushSettingsStore,
	geometries: State<List<EditOwnerGeometry>>,
	backFacingPick: () -> BackFacingPick,
): MarqueeSelectController<MeshSelection> =
	meshMarquee(
		session = session,
		brushSettings = brushSettings,
		geometries = {
			val pick = backFacingPick()
			geometries.value.map { geometry -> geometry.gizmoFor(pick) }
		},
		previewStroke = { stroke -> session.setMeshPreviewSelection(stroke) },
	)

/**
 * The element pick and box select over the session's meshes (see MeshPickController), placing the
 * viewport's 2D cursor.  The overlay holds one per area, so the geometry is read when a press lands.
 *
 * @param EditorSession                          session        The session owning the mesh selection and the cursor.
 * @param MarqueeSelectController<MeshSelection> marquee        The area's marquee.
 * @param State<List<EditOwnerGeometry>>         geometries     The session owners' live geometry.
 * @param Function                               backFacingPick How the area picks what faces away, read when a press lands.
 * @return MeshPickController The controller.
 */
internal fun editMeshPick(
	session: EditorSession,
	marquee: MarqueeSelectController<MeshSelection>,
	geometries: State<List<EditOwnerGeometry>>,
	backFacingPick: () -> BackFacingPick,
): MeshPickController =
	MeshPickController(
		session = session,
		marquee = marquee,
		geometries = {
			val pick = backFacingPick()
			geometries.value.map { geometry -> geometry.gizmoFor(pick) }
		},
		placeCursor = session::setCursor2d,
		bodyUnder = { pointer, camera, size -> boneBodyUnder(geometries.value, pointer, camera, size) },
	)

/**
 * The session bone whose kite lies under [pointer], with the head and the tail a press on it takes: a bone is drawn
 * as its body, so a press anywhere on the body that misses both of its points selects the whole bone.  The nearest
 * line wins over a fill, and the bone later in the session wins a tie, as the whole-bone pick ranks them.
 *
 * @param List<EditOwnerGeometry> geometries The session owners' live geometry.
 * @param Offset                  pointer    The press in screen pixels.
 * @param ViewportCamera          camera     The area camera.
 * @param IntSize                 size       The area size in pixels.
 * @return OwnerBodyHit? The bone and its two points, or null when the press is on no bone's body.
 */
internal fun boneBodyUnder(
	geometries: List<EditOwnerGeometry>,
	pointer: Offset,
	camera: ViewportCamera,
	size: IntSize,
): OwnerBodyHit? {
	val shapes = LinkedHashMap<DeformerId, DeformerShape>()

	for (geometry in geometries) {
		val bone = geometry as? EditBoneGeometry ?: continue
		val world = bone.worldPosed
		shapes[bone.worldGeometry.boneId] = bonePointsBetween(world[0], world[1], world[2], world[3]).shapeFor(DeformerRole.Idle)
	}

	if (shapes.isEmpty()) {
		return null
	}

	val boneId = deformerHitsAt(shapes, pointer.x, pointer.y, HIT_RADIUS_PX, DEFORMER_LINE_HIT_RADIUS_PX, camera, size.width, size.height).firstOrNull() ?: return null

	return OwnerBodyHit(ElementOwner.Bone(boneId), listOf(MeshElement.Vertex(BONE_HEAD_VERTEX), MeshElement.Vertex(BONE_TAIL_VERTEX)))
}