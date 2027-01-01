package org.umamo.edit.brush

/** Target selection method used by the Relax brush. */
enum class RelaxMethod {
	/** Moves vertices toward the average of their neighbors, evening out spacing. */
	Laplacian,

	/** Subtracts the average neighbor displacement from the Laplacian step, relaxing without shrinking the mesh. */
	Hc,

	/** Preserves each vertex's relative position within its reference shape, counteracting stretching. */
	Geometry,
}

/** The method's name in the settings file and in the operation strip's Method row. */
val RelaxMethod.choiceKey: String
	get() = name.lowercase()

/**
 * Resolves the [RelaxMethod] matching a stored [RelaxMethod.choiceKey].
 *
 * @param String key The method's [RelaxMethod.choiceKey].
 * @return RelaxMethod? The matching method, or null if unknown.
 */
fun relaxMethodOf(key: String): RelaxMethod? = RelaxMethod.entries.firstOrNull { method -> method.choiceKey == key }