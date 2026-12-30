package org.umamo.ui.l10n

import java.util.Locale

/**
 * Sets the JVM default locale so Compose Multiplatform resolves string catalogs to [languageTag].
 * Does not change the Android configuration locale used by platform resources.
 *
 * @param String languageTag The BCP-47 language tag to apply.
 */
actual fun applyAppLocale(languageTag: String) {
	Locale.setDefault(Locale.forLanguageTag(languageTag))
}