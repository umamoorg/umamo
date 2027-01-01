package org.umamo.ui.viewport.viewport2d

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.umamo.edit.ArmedBrush
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.beginBrush
import org.umamo.render.PuppetTextures
import org.umamo.settings.Settings
import org.umamo.ui.LocalSettings
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalPuppetTextures
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.LiveMeshPreview
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.LocalLiveMeshPreview
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.ViewportRegionOverlay
import org.umamo.ui.viewport.areaNavigationLoop
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.gizmo.HeldDriveDispatcher
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.LocalModalDriveDispatcher
import org.umamo.ui.viewport.gizmo.RIGHT_AREA
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.viewport.tracksAreaPointer
import org.umamo.ui.workspace.LocalRelationPick
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.commands.inMemorySettings
import kotlin.test.assertEquals

/*
 * Mounts the viewport gizmo overlays (plus Zoom Region and relation-pick overlays) side by side
 * in two areas sharing one session and one stub render service, so tests can verify that gestures
 * stay scoped to their starting area.  Density is 1 so dp equals pixels and screen coordinates
 * match the pointer helpers in gizmo/GizmoPointerInputHelpers.kt.
 *
 * Pointer moves stay well inside an area and never cross into the other: a modal overlay drives
 * on Exit as well as Move, and moving within WRAP_MARGIN_PX of an edge would warp the real cursor.
 */

/** A constant-falloff brush at full strength with a 40 px (10 world unit) radius. */
internal val EVEN_BRUSH = BrushSettings(size = 40f, strength = 1f, falloff = ProportionalFalloff.Constant)

/** What the fixture holds for a case to inspect. */
internal class GizmoOverlayFixture(
	/** The session both areas run over. */
	val session: EditorSession,
) {
	/** The render service both areas share. */
	val service = StubPuppetViewportService()

	/** The settings the gizmo colors read. */
	val settings: Settings = inMemorySettings()

	/** Optional atlas textures for the fixture rig (null by default). */
	val textures = mutableStateOf<PuppetTextures?>(null)

	/** The brush settings, which hold the circle's size. */
	val brushSettings = bundledBrushSettings()

	/** The drive dispatcher every overlay computes on: open (in place) unless a case holds it. */
	val driveDispatcher = HeldDriveDispatcher()

	/** The live mesh preview both areas' Edit transforms publish to, as the shell provides one per window. */
	val livePreview = LiveMeshPreview()

	/** The pose hand-off a scrub previews into, starting at the session's pose. */
	val liveParams = LiveParams(session.pose.value)

	/** The handle the panels scrub and read the pose through, as the shell provides one per document. */
	val liveParamsHandle = LiveParamsAdapter(liveParams, session)

	/** Every overlap picker an overlay asked for, as the area, the anchor, and the candidates. */
	val overlapRequests = ArrayList<Triple<String, Offset, List<ObjectPickCandidate>>>()

	/**
	 * Every overlap picker the whole-object overlay asked for from Alt+Q while bones are posed, whose row switches
	 * what is posed, where an Alt click's row ([overlapRequests]) selects.
	 */
	val switchOverlapRequests = ArrayList<Triple<String, Offset, List<ObjectPickCandidate>>>()

	/** The shared camera for both areas. */
	val camera = mutableStateOf(RIG_CAMERA)

	/** The relation-pick slot the pick overlays read, as the shell provides one per window. */
	val relationPick = RelationPickController()

	/**
	 * The areas whose overlays are mounted.  Taking an area out unmounts its overlays mid-gesture the way
	 * a mode switch or a closing area does, while the area's box, its tag, and the host's pointer record
	 * stay, so input can go on after it.
	 */
	val mountedAreas = mutableStateOf(setOf(LEFT_AREA, RIGHT_AREA))
}

/**
 * Mounts the Edit and Object gizmo overlays in the two areas over [session].
 *
 * @param EditorSession         session  The session to run the overlays over.
 * @param ViewportOverlayState? overlays What both areas show, for a case about an overlay setting; null for the defaults.
 * @param Function?             beside   A surface to mount to the right of the two areas, under the same locals, for a case
 *                                       that watches the overlays from outside them; null for none.
 * @return GizmoOverlayFixture What the case inspects.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.mountGizmoOverlays(session: EditorSession, overlays: ViewportOverlayState? = null, beside: (@Composable () -> Unit)? = null): GizmoOverlayFixture {
	val fixture = GizmoOverlayFixture(session)
	setContent {
		CompositionLocalProvider(
			LocalSettings provides fixture.settings,
			LocalBrushSettings provides fixture.brushSettings,
			LocalAreaOverlays provides overlays,
			LocalModalDriveDispatcher provides fixture.driveDispatcher,
			LocalLiveMeshPreview provides fixture.livePreview,
			LocalLiveParams provides fixture.liveParamsHandle,
			LocalRelationPick provides fixture.relationPick,
			LocalPuppetTextures provides fixture.textures.value,
		) {
			UmamoTheme {
				// The model as the document publishes it, per commit, for the overlays that read the local.
				val puppet by session.model.collectAsState()
				CompositionLocalProvider(LocalDensity provides Density(1f), LocalPuppet provides puppet) {
					Row {
						for (areaId in listOf(LEFT_AREA, RIGHT_AREA)) {
							key(areaId) {
								// The host's own pointer record, kept the way PuppetViewportBinding keeps it.
								val areaPointer = remember { mutableStateOf(Offset.Zero) }
								Box(
									modifier =
										Modifier
											.size(RIG_AREA_WIDTH.dp, RIG_AREA_HEIGHT.dp)
											.testTag(gizmoAreaTag(areaId))
											.tracksAreaPointer(areaId, areaPointer)
											// Beneath the overlays, as the binding mounts it.
											.pointerInput(areaId) { areaNavigationLoop(fixture.service, areaId, session, pickArmed = { fixture.relationPick.request != null }) },
								) {
									if (areaId in fixture.mountedAreas.value) {
										ViewportEditGizmoOverlay(
											areaId = areaId,
											service = fixture.service,
											session = session,
											camera = fixture.camera.value,
											widthPx = RIG_AREA_WIDTH,
											heightPx = RIG_AREA_HEIGHT,
											areaPointer = areaPointer,
											onOverlapRequest = { anchor, candidates -> fixture.overlapRequests.add(Triple(areaId, anchor, candidates)) },
										)
										ViewportObjectGizmoOverlay(
											areaId = areaId,
											service = fixture.service,
											session = session,
											camera = fixture.camera.value,
											widthPx = RIG_AREA_WIDTH,
											heightPx = RIG_AREA_HEIGHT,
											areaPointer = areaPointer,
											onOverlapRequest = { anchor, candidates -> fixture.overlapRequests.add(Triple(areaId, anchor, candidates)) },
											onSwitchOverlapRequest = { anchor, candidates -> fixture.switchOverlapRequests.add(Triple(areaId, anchor, candidates)) },
										)
										// Above the gizmos, as the binding mounts it; inert unless Zoom Region is armed here.
										ViewportRegionOverlay(
											areaId = areaId,
											service = fixture.service,
											session = session,
											camera = fixture.camera.value,
											widthPx = RIG_AREA_WIDTH,
											heightPx = RIG_AREA_HEIGHT,
										)
										// Topmost, as the binding mounts it; inert unless a relation pick is armed.
										ViewportPickOverlay(
											areaId = areaId,
											service = fixture.service,
											onOverlapRequest = { anchor, candidates -> fixture.overlapRequests.add(Triple(areaId, anchor, candidates)) },
										)
									}
								}
							}

							beside?.invoke()
						}
					}
				}
			}
		}
	}
	waitForIdle()

	return fixture
}

/**
 * Mounts the overlays with a brush armed in the left area.
 *
 * @param EditorSession         session  The session, in a mode that takes a brush.
 * @param BrushSettings         settings The brush's settings.
 * @param ViewportOverlayState? overlays What both areas show; null for the defaults.
 * @param BrushKind             brush    The brush to arm.
 * @return GizmoOverlayFixture What the case inspects.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.mountBrushing(session: EditorSession, settings: BrushSettings = EVEN_BRUSH, overlays: ViewportOverlayState? = null, brush: BrushKind = BrushKind.Grab): GizmoOverlayFixture {
	val fixture = mountGizmoOverlays(session, overlays)
	fixture.brushSettings.update(brush) { settings }
	session.beginBrush(brush, LEFT_AREA)
	waitForIdle()
	assertEquals(ArmedBrush(brush, LEFT_AREA), session.armedBrush.value, "fixture: the brush is armed")

	return fixture
}