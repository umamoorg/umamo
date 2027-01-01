package org.umamo.interop.uma

import org.umamo.format.uma.UmaWriteException

/*
 * The checks every domain entry's export shares for values written inline as JSON (docs/format/UMA.md §4.1).
 */

/**
 * Returns [value], throwing if it is NaN or infinite(which JSON cannot represent).
 *
 * @param Float  value     The value to validate.
 * @param String entryPath The target archive entry path, used in error messages.
 * @param String path      The JSON path within the entry, used in error messages.
 * @return Float The validated finite value.
 * @throws UmaWriteException If [value] is NaN or infinite.
 */
internal fun finiteInline(value: Float, entryPath: String, path: String): Float {
	if (!value.isFinite()) {
		// UMA §4.1: JSON has no NaN or infinity.
		throw UmaWriteException("$entryPath: $path", "$value cannot be written as JSON")
	}

	return value
}

/**
 * Returns [value], throwing if it is NaN or infinite(which JSON cannot represent).
 *
 * @param Double value     The value to validate.
 * @param String entryPath The target archive entry path, used in error messages.
 * @param String path      The JSON path within the entry, used in error messages.
 * @return Double The validated finite value.
 * @throws UmaWriteException If [value] is NaN or infinite.
 */
internal fun finiteInline(value: Double, entryPath: String, path: String): Double {
	if (!value.isFinite()) {
		// UMA §4.1: JSON has no NaN or infinity.
		throw UmaWriteException("$entryPath: $path", "$value cannot be written as JSON")
	}

	return value
}