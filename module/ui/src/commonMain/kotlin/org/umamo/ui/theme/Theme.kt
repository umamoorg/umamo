package org.umamo.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.LocalSettings

/** The settings key (and built-in fallback) for the UI theme mode: "dark" | "light" | "system". */
private const val THEME_SETTING_KEY = "interface.theme"
private const val DEFAULT_THEME_MODE = "dark"

/**
 * The active theme mode ("dark", "light", or "system") for the composition.
 * Defaults to "dark" when settings are absent; app entrypoints populate it via [ProvideAppThemeFromSettings].
 */
val LocalThemeMode = staticCompositionLocalOf { DEFAULT_THEME_MODE }

/**
 * Resolves the color palette per [LocalThemeMode] and provides [LocalUmamoColors],
 * [LocalUmamoTypography], and [LocalUmamoShapes].
 *
 * @param Function content The UI to render under the theme.
 */
@Composable
fun UmamoTheme(content: @Composable () -> Unit) {
	val useDarkScheme =
		when (LocalThemeMode.current) {
			"light" -> false
			"system" -> isSystemInDarkTheme()
			else -> true
		}
	CompositionLocalProvider(
		LocalUmamoColors provides if (useDarkScheme) umamoDarkColors else umamoLightColors,
		LocalUmamoTypography provides umamoTypography(),
		LocalUmamoShapes provides umamoShapes,
		content = content,
	)
}

/**
 * Reads the theme mode from [LocalSettings] and provides it via [LocalThemeMode], updating on changes.
 *
 * @param Function content The subtree to render under the resolved theme mode.
 */
@Composable
fun ProvideAppThemeFromSettings(content: @Composable () -> Unit) {
	val settings = LocalSettings.current
	var themeMode by remember { mutableStateOf(settings.getString(THEME_SETTING_KEY) ?: DEFAULT_THEME_MODE) }
	LaunchedEffect(settings) {
		settings.changes.collect { changedKey ->
			if (changedKey == THEME_SETTING_KEY) {
				themeMode = settings.getString(THEME_SETTING_KEY) ?: DEFAULT_THEME_MODE
			}
		}
	}
	CompositionLocalProvider(LocalThemeMode provides themeMode, content = content)
}