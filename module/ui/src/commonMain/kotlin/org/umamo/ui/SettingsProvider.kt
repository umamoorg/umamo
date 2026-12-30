package org.umamo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.settings.Settings
import org.umamo.storage.AppStorage
import org.umamo.ui.l10n.LOCALE_SETTINGS_KEY
import org.umamo.ui.l10n.UI_LANGUAGE_ENDONYMS
import org.umamo.ui.l10n.matchUiLanguage
import org.umamo.ui.l10n.systemLanguageTags
import org.umamo.ui.resources.Res

/**
 * App-wide settings provided at the Compose root by [ProvideSettings].  Static because the [Settings]
 * instance lives for the app's lifetime; individual values update via [Settings.changes].
 */
val LocalSettings = staticCompositionLocalOf<Settings> { error("LocalSettings not provided — wrap content in ProvideSettings") }

/**
 * Loads [Settings] over [storage] asynchronously and provides it as [LocalSettings] to [content].
 * Renders [content] once loading completes.
 *
 * @param AppStorage storage The platform storage (config directory and IO).
 * @param Function   content The app content that may read [LocalSettings].
 */
@Composable
fun ProvideSettings(storage: AppStorage, content: @Composable () -> Unit) {
	val settings by produceState<Settings?>(initialValue = null, storage) {
		value = loadAppSettings(storage)
	}
	settings?.let { loaded ->
		CompositionLocalProvider(LocalSettings provides loaded, content = content)
	}
}

/**
 * Reads the bundled `defaultSettings.json` Compose resource as UTF-8 text.
 *
 * @return String The default settings JSON.
 */
suspend fun defaultSettingsJson(): String = Res.readBytes("files/defaultSettings.json").decodeToString()

/**
 * Loads app settings from bundled defaults overlaid with the user file, and seeds first-run choices.
 * Used directly by desktop (before opening its window) and by [ProvideSettings] on Android.
 *
 * @param AppStorage storage The platform storage (config directory and IO).
 * @return Settings The loaded, first-run-seeded settings.
 */
suspend fun loadAppSettings(storage: AppStorage): Settings = Settings.load(storage, defaultSettingsJson()).also { settings -> seedFirstRunSettings(settings) }

/**
 * Seeds the UI language from [systemTags] on first launch.  Writes the match even for English so
 * the user file is created and subsequent launches skip first-run seeding.
 *
 * @param Settings settings   The freshly loaded settings.
 * @param List     systemTags The operating system's preferred language tags, most preferred first.
 */
fun seedFirstRunSettings(settings: Settings, systemTags: List<String> = systemLanguageTags()) {
	if (settings.foundUserFile) {
		return
	}

	settings.setString(LOCALE_SETTINGS_KEY, matchUiLanguage(systemTags, UI_LANGUAGE_ENDONYMS.keys))
}