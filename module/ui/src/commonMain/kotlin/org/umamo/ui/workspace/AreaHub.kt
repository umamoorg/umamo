package org.umamo.ui.workspace

/**
 * Registry mapping area ids to live per-area values, read by shell commands at dispatch time.
 * Spaces register on mount and unregister on unmount; missing ids return null.
 *
 * @param T The value a space registers for its area.
 */
internal class AreaHub<T : Any> {
	private val valuesByArea = mutableMapOf<String, T>()

	/**
	 * Registers one area's value (replacing any prior registration for the id).
	 *
	 * @param String areaId The leaf's area id.
	 * @param T      value  The area's live value.
	 */
	fun register(areaId: String, value: T) {
		valuesByArea[areaId] = value
	}

	/**
	 * Removes one area's registration (the area died or switched space).
	 *
	 * @param String areaId The leaf's area id.
	 */
	fun unregister(areaId: String) {
		valuesByArea.remove(areaId)
	}

	/**
	 * The live value of an area, or null when none is registered under the id.
	 *
	 * @param String areaId The leaf's area id.
	 * @return T? The area's value, or null.
	 */
	fun forArea(areaId: String): T? = valuesByArea[areaId]
}