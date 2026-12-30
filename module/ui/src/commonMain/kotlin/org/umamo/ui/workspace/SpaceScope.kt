package org.umamo.ui.workspace

/**
 * The set of editor spaces a command, sidebar panel, or work-surface rule applies to.
 */
sealed interface SpaceScope {
	/**
	 * Reports whether something with this scope belongs to a surface of [kind].
	 *
	 * @param SpaceKind? kind The space in question, or null when there is none (the pointer has touched no
	 *                        surface yet).
	 * @return Boolean True when [kind] is in the scope.
	 */
	fun appliesIn(kind: SpaceKind?): Boolean

	/** Belongs to every space, and to no space at all - the scope of a command that routes by nothing. */
	data object Everywhere : SpaceScope {
		/**
		 * Always applies.
		 *
		 * @param SpaceKind? kind The space in question, or null when there is none.
		 * @return Boolean Always true.
		 */
		override fun appliesIn(kind: SpaceKind?): Boolean = true
	}

	/**
	 * Belongs to the listed spaces alone.
	 *
	 * @property Set<SpaceKind> kinds The spaces in the scope; never empty, so a scope that is allowed nowhere
	 *                                cannot be declared.
	 */
	data class Only(val kinds: Set<SpaceKind>) : SpaceScope {
		init {
			require(kinds.isNotEmpty()) { "A scope over no space could never be shown; use Everywhere or name a space" }
		}

		/**
		 * Applies when [kind] is one of [kinds]; a null kind matches nothing.
		 *
		 * @param SpaceKind? kind The space in question, or null when there is none.
		 * @return Boolean True when [kind] is listed.
		 */
		override fun appliesIn(kind: SpaceKind?): Boolean = kind != null && kind in kinds
	}

	companion object {
		/** The kinds behind [WorkSurfaces], held once so every set built on the work surfaces follows it. */
		private val workSurfaceKinds = setOf(SpaceKind.Viewport2D, SpaceKind.UvEditor)

		/** The 2D viewport alone (world space). */
		val Viewport2D: SpaceScope = Only(setOf(SpaceKind.Viewport2D))

		/** The UV editor alone (a page or source layer's texture coordinates). */
		val UvEditor: SpaceScope = Only(setOf(SpaceKind.UvEditor))

		/** The 2D viewport and UV editor (the camera-bearing work surfaces). */
		val WorkSurfaces: SpaceScope = Only(workSurfaceKinds)

		/** The work surfaces plus the keyform sheet (for commands like Frame All and Box Select). */
		val WorkSurfacesAndSheet: SpaceScope = Only(workSurfaceKinds + SpaceKind.KeyformSheet)

		/** Surfaces showing keyable items: the keyform sheet, Properties, and the 2D viewport. */
		val KeyableSurfaces: SpaceScope = Only(setOf(SpaceKind.KeyformSheet, SpaceKind.Properties, SpaceKind.Viewport2D))

		/**
		 * Builds a scope whose spaces match none of the named sets.
		 *
		 * @param SpaceKind kinds The spaces in the scope; at least one.
		 * @return SpaceScope The scope over exactly those spaces.
		 */
		fun of(vararg kinds: SpaceKind): SpaceScope = Only(kinds.toSet())
	}
}