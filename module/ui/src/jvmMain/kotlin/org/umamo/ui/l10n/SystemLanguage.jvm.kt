package org.umamo.ui.l10n

/**
 * Returns the desktop JVM's single OS language tag from the `user.*` startup properties, which
 * `Locale.setDefault` does not modify.  Prefers `.display` variants when set.
 *
 * @return List<String> The system language tag, or empty when the JVM reports none.
 */
actual fun systemLanguageTags(): List<String> {
	val language = systemProperty("user.language.display") ?: systemProperty("user.language") ?: return emptyList()
	val script = systemProperty("user.script.display") ?: systemProperty("user.script")
	val region = systemProperty("user.country.display") ?: systemProperty("user.country") ?: systemProperty("user.region")

	return listOf(listOfNotNull(language, script, region).joinToString("-"))
}

/**
 * Reads one system property, treating a blank value as unset.
 *
 * @param String name The property name.
 * @return String? The value, or null when it is unset or blank.
 */
private fun systemProperty(name: String): String? = System.getProperty(name)?.takeIf { value -> value.isNotBlank() }