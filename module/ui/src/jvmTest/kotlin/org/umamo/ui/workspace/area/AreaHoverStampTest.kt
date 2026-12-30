package org.umamo.ui.workspace.area

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseInjectionScope
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.HoveredSurfaceTracker
import org.umamo.ui.workspace.LocalHoveredSurfaceTracker
import org.umamo.ui.workspace.LocalSpaceRegistry
import org.umamo.ui.workspace.SpaceDescriptor
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceRegistry
import org.umamo.ui.workspace.hostsOperationStrip
import org.umamo.ui.workspace.layout.LeafArea
import org.umamo.ui.workspace.shell.defaultSpaceRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Verifies the area tree's hovered-surface stamping under real pointer input and Compose dispatch:
 * full kind coverage, space switches, drag isolation, and disposal cleanup.
 */
class AreaHoverStampTest {
	/**
	 * Returns a registry preserving every real space kind's metadata with an empty body so leaves
	 * compose without a puppet or renderer.
	 *
	 * @return SpaceRegistry The stub registry.
	 */
	private fun stubRegistry(): SpaceRegistry =
		SpaceRegistry(
			defaultSpaceRegistry().all.associate { descriptor ->
				descriptor.kind to
					SpaceDescriptor(
						kind = descriptor.kind,
						title = descriptor.title,
						icon = descriptor.icon,
						content = { Box(modifier = Modifier.fillMaxSize()) },
					)
			},
		)

	/**
	 * Composes one leaf of [kind] under a tracker, drives [interact] against it, and returns what the
	 * tracker ended up holding.
	 *
	 * @param SpaceKind kind     The space the leaf hosts.
	 * @param Function  read     Which stamp to report; the last-touched surface by default.
	 * @param Function  interact The pointer input to drive.
	 * @return HoveredSurface? The stamped surface, or null if nothing stamped.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun stampAfter(
		kind: SpaceKind,
		read: (HoveredSurfaceTracker) -> HoveredSurface? = { tracker -> tracker.lastTouched },
		interact: MouseInjectionScope.() -> Unit,
	): HoveredSurface? {
		var result: HoveredSurface? = null
		runComposeUiTest {
			val tracker = HoveredSurfaceTracker()
			setContent {
				UmamoTheme {
					CompositionLocalProvider(
						LocalSpaceRegistry provides stubRegistry(),
						LocalHoveredSurfaceTracker provides tracker,
					) {
						Box(modifier = Modifier.size(400.dp, 300.dp).testTag("leaf")) {
							AreaLeaf(area = LeafArea("area-1", kind), onCommand = {})
						}
					}
				}
			}
			onNodeWithTag("leaf").performMouseInput(interact)
			result = read(tracker)
		}

		return result
	}

	/**
	 * Only work surfaces hosting an operation settings strip stamp `lastTouchedStripHost`; panels do not.
	 */
	@Test
	fun onlyWorkSurfacesStampTheStripHost() {
		for (kind in SpaceKind.entries) {
			val expected = if (kind.hostsOperationStrip) HoveredSurface("area-1", kind) else null
			assertEquals(
				expected,
				stampAfter(kind, { tracker -> tracker.lastTouchedStripHost }) { moveTo(Offset(200f, 200f)) },
				"${kind.name} stamped the strip host wrongly",
			)
		}
	}

	/** Every [SpaceKind] stamps its own area because the stamp lives on the leaf. */
	@Test
	fun everySpaceKindStampsItsOwnArea() {
		for (kind in SpaceKind.entries) {
			assertEquals(
				HoveredSurface("area-1", kind),
				stampAfter(kind) { moveTo(Offset(200f, 200f)) },
				"${kind.name} did not stamp the hovered surface",
			)
		}
	}

	/** The area header stamps the area too, so interacting with header controls updates the last-touched space. */
	@Test
	fun theHeaderStampsAsWellAsTheBody() {
		// The header band is the leaf's top 28dp; 8px in is inside it and clear of the body.
		assertEquals(
			HoveredSurface("area-1", SpaceKind.Outliner),
			stampAfter(SpaceKind.Outliner) { moveTo(Offset(200f, 8f)) },
			"hovering the header must claim the area",
		)
	}

	/** Leaving an area does not clear the stamp - it means "last touched", which keeps shortcuts alive over chrome. */
	@Test
	fun leavingAnAreaKeepsTheStamp() {
		assertEquals(
			HoveredSurface("area-1", SpaceKind.Properties),
			stampAfter(SpaceKind.Properties) {
				moveTo(Offset(200f, 200f))
				moveTo(Offset(-50f, -50f))
			},
			"an Exit must not clear the stamp",
		)
	}

	/**
	 * Switching a leaf's space kind updates its stamp even though the leaf keeps the same id and
	 * pointer-input node survives composition.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theStampFollowsASpaceChange() =
		runComposeUiTest {
			val tracker = HoveredSurfaceTracker()
			var switchToLogs: (() -> Unit)? = null
			setContent {
				var space by remember { mutableStateOf(SpaceKind.Outliner) }
				switchToLogs = { space = SpaceKind.Logs }
				UmamoTheme {
					CompositionLocalProvider(
						LocalSpaceRegistry provides stubRegistry(),
						LocalHoveredSurfaceTracker provides tracker,
					) {
						Box(modifier = Modifier.size(400.dp, 300.dp).testTag("leaf")) {
							AreaLeaf(area = LeafArea("area-1", space), onCommand = {})
						}
					}
				}
			}
			onNodeWithTag("leaf").performMouseInput { moveTo(Offset(200f, 200f)) }
			assertEquals(HoveredSurface("area-1", SpaceKind.Outliner), tracker.lastTouched)

			switchToLogs?.invoke()
			waitForIdle()
			onNodeWithTag("leaf").performMouseInput { moveTo(Offset(210f, 200f)) }
			assertEquals(
				HoveredSurface("area-1", SpaceKind.Logs),
				tracker.lastTouched,
				"the leaf kept its id across the switch, so a stamp keyed only on the id would still say Outliner",
			)
		}

	/**
	 * Switching a work surface to a panel releases its strip-host claim immediately and updates the
	 * general stamp without waiting for a pointer event.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aSpaceChangeReleasesTheStripHostWithoutAPointerEvent() =
		runComposeUiTest {
			val tracker = HoveredSurfaceTracker()
			var switchToLogs: (() -> Unit)? = null
			setContent {
				var space by remember { mutableStateOf(SpaceKind.Viewport2D) }
				switchToLogs = { space = SpaceKind.Logs }
				UmamoTheme {
					CompositionLocalProvider(
						LocalSpaceRegistry provides stubRegistry(),
						LocalHoveredSurfaceTracker provides tracker,
					) {
						Box(modifier = Modifier.size(400.dp, 300.dp).testTag("leaf")) {
							AreaLeaf(area = LeafArea("area-1", space), onCommand = {})
						}
					}
				}
			}
			onNodeWithTag("leaf").performMouseInput { moveTo(Offset(200f, 200f)) }
			assertEquals(HoveredSurface("area-1", SpaceKind.Viewport2D), tracker.lastTouchedStripHost)

			switchToLogs?.invoke()
			waitForIdle()
			assertNull(tracker.lastTouchedStripHost, "the strip-host claim is released by the switch itself")
			assertEquals(HoveredSurface("area-1", SpaceKind.Logs), tracker.lastTouched, "the general stamp takes the new kind with no pointer event")
			assertEquals(SpaceKind.Logs, tracker.observedKind, "and display chrome observes it")

			onNodeWithTag("leaf").performMouseInput { moveTo(Offset(210f, 200f)) }
			assertEquals(HoveredSurface("area-1", SpaceKind.Logs), tracker.lastTouched)
			assertNull(tracker.lastTouchedStripHost, "a panel never re-claims the strip host")
		}

	/**
	 * A drag that begins in one area and crosses into another does not restamp, relying on Compose
	 * retaining the press-time pointer path.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aDragDoesNotStampTheAreaItCrossesInto() =
		runComposeUiTest {
			val tracker = HoveredSurfaceTracker()
			setContent {
				UmamoTheme {
					CompositionLocalProvider(
						LocalSpaceRegistry provides stubRegistry(),
						LocalHoveredSurfaceTracker provides tracker,
					) {
						Row(modifier = Modifier.size(400.dp, 300.dp).testTag("pair")) {
							Box(modifier = Modifier.size(200.dp, 300.dp)) {
								AreaLeaf(area = LeafArea("left", SpaceKind.Outliner), onCommand = {})
							}
							Box(modifier = Modifier.size(200.dp, 300.dp)) {
								AreaLeaf(area = LeafArea("right", SpaceKind.Logs), onCommand = {})
							}
						}
					}
				}
			}
			// 300f is inside the right leaf (the pair is 400px wide, split at 200f).
			onNodeWithTag("pair").performMouseInput {
				moveTo(Offset(100f, 200f))
				press()
				moveTo(Offset(300f, 200f))
			}
			assertEquals(
				HoveredSurface("left", SpaceKind.Outliner),
				tracker.lastTouched,
				"a pressed pointer keeps its captured path, so the right leaf must not claim it",
			)

			onNodeWithTag("pair").performMouseInput {
				release()
				moveTo(Offset(310f, 200f))
			}
			assertEquals(
				HoveredSurface("right", SpaceKind.Logs),
				tracker.lastTouched,
				"once released, an ordinary move stamps normally",
			)
		}

	/** A disposed area clears its stamp so closed or joined areas stop claiming the pointer. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aDisposedAreaReleasesTheStamp() =
		runComposeUiTest {
			val tracker = HoveredSurfaceTracker()
			var closeArea: (() -> Unit)? = null
			setContent {
				var present by remember { mutableStateOf(true) }
				closeArea = { present = false }
				UmamoTheme {
					CompositionLocalProvider(
						LocalSpaceRegistry provides stubRegistry(),
						LocalHoveredSurfaceTracker provides tracker,
					) {
						Box(modifier = Modifier.size(400.dp, 300.dp).testTag("host")) {
							if (present) {
								AreaLeaf(area = LeafArea("area-1", SpaceKind.History), onCommand = {})
							}
						}
					}
				}
			}
			onNodeWithTag("host").performMouseInput { moveTo(Offset(200f, 200f)) }
			assertEquals(HoveredSurface("area-1", SpaceKind.History), tracker.lastTouched)

			closeArea?.invoke()
			waitForIdle()
			assertNull(tracker.lastTouched, "a closed area must not keep claiming the pointer")
		}
}