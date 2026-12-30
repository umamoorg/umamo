package org.umamo.ui.l10n

import android.content.res.Resources

/**
 * Returns the device's preferred UI language tags from `Resources.getSystem()`, which ignores
 * `Locale.setDefault` and per-app overrides.
 *
 * @return List<String> The preferred language tags, most preferred first.
 */
actual fun systemLanguageTags(): List<String> {
	val locales = Resources.getSystem().configuration.locales

	return (0 until locales.size()).map { localeIndex -> locales.get(localeIndex).toLanguageTag() }
}