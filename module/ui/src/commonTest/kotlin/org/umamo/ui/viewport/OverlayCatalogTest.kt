package org.umamo.ui.viewport

import org.umamo.render.ZeroWeights
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the overlay catalog and the state behind it: which settings each surface offers and where they sit, what each
 * starts at, that each is held and reset on its own, and that the Show Overlays master gates every overlay while
 * leaving each toggle as set.  The expected settings, sections, and defaults are written out rather than read back
 * from the catalog, so a change to any of them shows here.
 */
class OverlayCatalogTest {
	/**
	 * The 2D viewport offers every setting; the UV editor every one but the axes, the selection tint, the deformers, the
	 * wireframe, the weights, and the lattice cage's, which its surface has none of.  Both offer the wireframe's opacity,
	 * which fades the UV editor's islands.
	 */
	@Test
	fun eachSurfaceOffersItsSettingsInCatalogOrder() {
		assertEquals(
			listOf(
				OverlayToggle.Grid,
				OverlayToggle.Axes,
				OverlayToggle.Cursor,
				OverlayToggle.Info,
				OverlayToggle.SelectionTint,
				OverlayToggle.Warps,
				OverlayToggle.Bones,
				OverlayToggle.BoneEnvelopes,
				OverlayToggle.Wireframe,
				OverlayToggle.CullHidden,
				OverlayToggle.Weights,
				OverlayToggle.WeightWarnings,
				OverlayToggle.DimBackFacing,
				OverlayOpacity.Deformers,
				OverlayOpacity.Wireframe,
				OverlayOpacity.Weights,
				OverlayOpacity.BackFacing,
				OverlayZeroWeights,
			),
			overlaySettingsFor(OverlaySurface.Viewport2D),
		)
		assertEquals(
			listOf(OverlayToggle.Grid, OverlayToggle.Cursor, OverlayToggle.Info, OverlayOpacity.Wireframe),
			overlaySettingsFor(OverlaySurface.UvEditor),
		)
	}

	/** Each section of the popover, in display order, over the settings it heads: its toggles, then the values they draw by. */
	@Test
	fun eachSectionHeadsItsSettings() {
		val settings = overlaySettingsFor(OverlaySurface.Viewport2D)
		assertEquals(
			listOf(
				OverlaySection.Guides to listOf(OverlayToggle.Grid, OverlayToggle.Axes, OverlayToggle.Cursor),
				OverlaySection.Text to listOf(OverlayToggle.Info),
				OverlaySection.Objects to listOf(OverlayToggle.SelectionTint, OverlayToggle.Warps, OverlayToggle.Bones, OverlayToggle.BoneEnvelopes, OverlayOpacity.Deformers),
				OverlaySection.Geometry to listOf(OverlayToggle.Wireframe, OverlayToggle.CullHidden, OverlayOpacity.Wireframe),
				OverlaySection.Weight to listOf(OverlayToggle.Weights, OverlayToggle.WeightWarnings, OverlayOpacity.Weights, OverlayZeroWeights),
				OverlaySection.Lattice to listOf(OverlayToggle.DimBackFacing, OverlayOpacity.BackFacing),
			),
			OverlaySection.entries.map { section -> section to settings.filter { setting -> setting.section == section } },
		)
	}

	/** Every overlay starts shown but the wireframe, the weights, the two kinds of deformer, and the bone envelopes. */
	@Test
	fun theDefaultsAreTheOnesAFreshAreaShows() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)

		assertEquals(
			setOf(OverlayToggle.Wireframe, OverlayToggle.Warps, OverlayToggle.Bones, OverlayToggle.BoneEnvelopes, OverlayToggle.Weights),
			OverlayToggle.entries.filterNot { toggle -> state[toggle] }.toSet(),
		)
		assertEquals(1f, state[OverlayOpacity.Deformers])
		assertEquals(1f, state[OverlayOpacity.Wireframe])
		assertEquals(0.75f, state[OverlayOpacity.Weights])
		assertEquals(0.3f, state[OverlayOpacity.BackFacing])
		assertEquals(ZeroWeights.Active, state[OverlayZeroWeights])
		assertTrue(state.showOverlays && state.isAtDefaults)
	}

	/** A setting changes itself and no other, counts as a deviation the area saves, and a reset returns it. */
	@Test
	fun eachSettingIsHeldAndResetOnItsOwn() {
		for (surface in OverlaySurface.entries) {
			val settings = overlaySettingsFor(surface)

			for (setting in settings) {
				val state = ViewportOverlayState(surface)
				state.deviate(setting)

				assertNotEquals<Any>(setting.default, state[setting], "$setting on $surface takes the value")
				assertEquals(emptyList(), settings.filter { other -> other != setting && state[other] != other.default }, "$setting on $surface leaves the rest alone")
				assertFalse(state.isAtDefaults, "$setting off its default on $surface is a deviation")

				state.reset()
				assertEquals<Any>(setting.default, state[setting], "a reset returns $setting on $surface")
				assertTrue(state.isAtDefaults)
			}
		}
	}

	/** The master hides every overlay and keeps every toggle, so switching it back restores the set. */
	@Test
	fun theMasterHidesEveryOverlayAndKeepsEachToggle() {
		for (surface in OverlaySurface.entries) {
			val state = ViewportOverlayState(surface)
			val offered = OverlayToggle.entries.filter { toggle -> surface in toggle.surfaces }

			for (toggle in offered) {
				state[toggle] = true
			}

			state.showOverlays = false
			assertEquals(emptyList(), OverlayToggle.entries.filter { toggle -> state.shows(toggle) }, "the master hides everything on $surface")
			assertTrue(offered.all { toggle -> state[toggle] }, "and the toggles keep what the rigger set")
			assertFalse(state.isAtDefaults, "the master off is a deviation itself")

			state.showOverlays = true
			assertEquals(offered, OverlayToggle.entries.filter { toggle -> state.shows(toggle) }, "back on, $surface shows what it offers and nothing else")
		}
	}

	/** An overlay that is off draws nothing, whatever the master says. */
	@Test
	fun anOverlayThatIsOffIsNotShown() {
		val state = ViewportOverlayState(OverlaySurface.Viewport2D)

		for (toggle in OverlayToggle.entries) {
			state[toggle] = false
			assertFalse(state.shows(toggle), "$toggle is off")
		}
	}

	/** A UV editor reads a setting it does not offer at its default, never draws it, never flips it, and refuses a value for it. */
	@Test
	fun aSettingTheSurfaceDoesNotOfferCannotBeSet() {
		val state = ViewportOverlayState(OverlaySurface.UvEditor)
		assertTrue(state[OverlayToggle.Axes], "the default")
		assertFalse(state.shows(OverlayToggle.Axes), "though a UV editor has no axes to draw")

		state.flip(OverlayToggle.Axes)

		assertTrue(state[OverlayToggle.Axes], "a flip does nothing")
		assertTrue(state.isAtDefaults, "so a save writes nothing for it")
		assertFailsWith<IllegalStateException> { state[OverlayToggle.Axes] = false }
	}

	/** A flip turns an offered toggle over, and over again. */
	@Test
	fun aFlipTurnsAToggleOver() {
		val state = ViewportOverlayState(OverlaySurface.UvEditor)

		state.flip(OverlayToggle.Cursor)
		assertFalse(state[OverlayToggle.Cursor])

		state.flip(OverlayToggle.Cursor)
		assertTrue(state[OverlayToggle.Cursor])
	}

	/** Each setting is saved under a name of its own, none of them a name the block already uses. */
	@Test
	fun theSavedNamesAreDistinct() {
		val names = overlaySettingsFor(OverlaySurface.Viewport2D).map { setting -> setting.key } + listOf("all", "gridGeometry")

		assertEquals(names.distinct(), names)
	}

	/** The area's grid is its own over the application's, whole on both surfaces, each surface seeded with its own default. */
	@Test
	fun theGridIsTheAreasOwnOverTheApplications() {
		val application = GridConfig(100f, 10)
		val viewport = ViewportOverlayState(OverlaySurface.Viewport2D)
		assertEquals(application, viewport.grid, "a fresh 2D viewport resolves the world grid's default, 100 in 10")
		assertEquals(application, viewport.gridOver(application), "following, the application's grid")

		viewport.gridGeometry = GridConfig(50f, 4)
		assertEquals(GridConfig(50f, 4), viewport.gridOver(application), "its own replaces it whole")
		viewport.applicationGrid = application
		assertEquals(GridConfig(50f, 4), viewport.grid, "and is what the area's readers resolve")
		assertFalse(viewport.isAtDefaults, "an own grid is a deviation")
		viewport.reset()
		assertNull(viewport.gridGeometry, "a reset returns the area to following")
		assertTrue(viewport.isAtDefaults)

		val uvEditor = ViewportOverlayState(OverlaySurface.UvEditor)
		assertEquals(GridConfig(256f, 8), uvEditor.grid, "a fresh UV editor resolves the UV grid's default, 256 texels in 8")
		assertTrue(uvEditor.isAtDefaults, "which is following, not an own grid")
		uvEditor.gridGeometry = GridConfig(50f, 4)
		assertEquals(GridConfig(50f, 4), uvEditor.gridOver(application), "a UV editor's own grid is its own whole, the scale in texels")
	}
}