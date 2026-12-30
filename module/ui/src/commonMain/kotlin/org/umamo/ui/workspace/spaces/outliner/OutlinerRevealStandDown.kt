package org.umamo.ui.workspace.spaces.outliner

import org.umamo.edit.SelectionTarget

/**
 * Prevents the outliner from auto-scrolling to reveal selections initiated by clicking its own rows.
 *
 * Stores the expected active target value instead of a boolean flag so a click that leaves the
 * selection unchanged cannot suppress the next external selection change.
 */
internal class OutlinerRevealStandDown {
	/**
	 * Wrapper distinguishing "no pending mark" from a mark whose active target is null.
	 *
	 * @property SelectionTarget? active The active target after the click.
	 */
	private class Mark(val active: SelectionTarget?)

	private var mark: Mark? = null

	/**
	 * Marks a click inside the outliner, before it sets the selection.
	 *
	 * @param SelectionTarget? producing The active target the click is about to produce.
	 */
	fun clicked(producing: SelectionTarget?) {
		mark = Mark(producing)
	}

	/**
	 * Whether the change of the active selection to [active] is a click's own, which is not revealed.
	 * Takes the mark down either way, so it answers for one change.
	 *
	 * @param SelectionTarget? active The active target the selection changed to.
	 * @return Boolean True when a click inside the outliner produced this change.
	 */
	fun claims(active: SelectionTarget?): Boolean {
		val standing = mark
		mark = null

		return standing != null && standing.active == active
	}
}