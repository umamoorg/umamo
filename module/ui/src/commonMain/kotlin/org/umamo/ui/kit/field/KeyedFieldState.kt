package org.umamo.ui.kit.field

import androidx.compose.ui.graphics.Color
import org.umamo.ui.theme.UmamoColors

/*
 * Keyed state and tint colors for editable fields, distinguishing keyed, unkeyed-between-keys, and
 * modified-unkeyed edits when manual keying is active.
 */

/** The keyed state of a field, in the order a rigger encounters them. */
enum class KeyedFieldState {
	/** The channel carries no track at all; the field edits a plain static and behaves like any other. */
	None,

	/** The channel is keyed and the pose sits exactly on one of its keys - editing writes that key. */
	OnKey,

	/**
	 * The channel is keyed but the pose is not sitting on one of its keys - an edit here needs an explicit
	 * key to survive.  What matters is the TRACK's own axes, not which parameter happens to be targeted:
	 * targeting decides where an insert lands, the track decides whether the value is stored.
	 */
	BetweenKeys,

	/** An edit has been made and not keyed; it is showing in the viewport and dies on the next scrub. */
	ModifiedUnkeyed,
}

/**
 * The tint for this state, or null for [KeyedFieldState.None] (the field keeps its ordinary colors).
 *
 * @param UmamoColors colors The active scheme.
 * @return Color? The tint, or null when the field is not keyed.
 */
fun KeyedFieldState.tint(colors: UmamoColors): Color? =
	when (this) {
		KeyedFieldState.None -> null
		KeyedFieldState.OnKey -> colors.keyedOnKey
		KeyedFieldState.BetweenKeys -> colors.keyedBetween
		KeyedFieldState.ModifiedUnkeyed -> colors.keyedModified
	}

/**
 * Returns the background fill tint for this state, or null for [KeyedFieldState.None].
 *
 * Used by text controls; controls whose fill already carries meaning keep the [tint] outline.
 *
 * @param UmamoColors colors The active scheme.
 * @return Color? The fill tint, or null when the field is not keyed.
 */
fun KeyedFieldState.backgroundTint(colors: UmamoColors): Color? =
	when (this) {
		KeyedFieldState.None -> null
		KeyedFieldState.OnKey -> colors.keyedOnKeyBackground
		KeyedFieldState.BetweenKeys -> colors.keyedBetweenBackground
		KeyedFieldState.ModifiedUnkeyed -> colors.keyedModifiedBackground
	}