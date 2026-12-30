package org.umamo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.umamo.settings.Settings

/**
 * Reactive, write-through binding to a string setting.  Writes persist immediately via [Settings.setString].
 *
 * @param String key     The dotted settings key (e.g. "interface.theme").
 * @param String default Fallback value if [key] is absent.
 * @return MutableState State reflecting the merged value and persisting writes to the user layer.
 */
@Composable
fun rememberStringSetting(key: String, default: String): MutableState<String> {
	val settings = LocalSettings.current
	val backing = remember(settings, key) { mutableStateOf(settings.getString(key) ?: default) }
	// Keep in sync with writes made from other controls or commands.
	LaunchedEffect(settings, key) {
		settings.changes.collect { changedKey ->
			if (changedKey == key) {
				backing.value = settings.getString(key) ?: default
			}
		}
	}

	return remember(settings, key, backing) { WriteThroughSettingState(settings, key, backing) }
}

/**
 * [MutableState] returned by [rememberStringSetting].  Updates [backing] immediately on write
 * before persisting through [Settings.setString].
 *
 * @property Settings     settings The settings instance to persist into.
 * @property String       key      The dotted key being bound.
 * @property MutableState backing  The local state mirroring the merged value.
 */
private class WriteThroughSettingState(
	private val settings: Settings,
	private val key: String,
	private val backing: MutableState<String>,
) : MutableState<String> {
	override var value: String
		get() = backing.value
		set(newValue) {
			backing.value = newValue
			settings.setString(key, newValue)
		}

	override fun component1(): String = value

	override fun component2(): (String) -> Unit = { newValue -> value = newValue }
}

/**
 * Reactive, write-through binding to an integer setting.  Writes persist immediately via [Settings.setInt].
 *
 * @param String key     The dotted settings key (e.g. "viewport.zoomStepPercent").
 * @param Int    default Fallback value if [key] is absent.
 * @return MutableState State reflecting the merged value and persisting writes to the user layer.
 */
@Composable
fun rememberIntSetting(key: String, default: Int): MutableState<Int> {
	val settings = LocalSettings.current
	val backing = remember(settings, key) { mutableStateOf(settings.getInt(key) ?: default) }
	// Keep in sync with writes made from other controls or commands.
	LaunchedEffect(settings, key) {
		settings.changes.collect { changedKey ->
			if (changedKey == key) {
				backing.value = settings.getInt(key) ?: default
			}
		}
	}

	return remember(settings, key, backing) { WriteThroughIntSettingState(settings, key, backing) }
}

/**
 * [MutableState] returned by [rememberIntSetting].  Updates [backing] immediately on write
 * before persisting through [Settings.setInt].
 *
 * @property Settings     settings The settings instance to persist into.
 * @property String       key      The dotted key being bound.
 * @property MutableState backing  The local state mirroring the merged value.
 */
private class WriteThroughIntSettingState(
	private val settings: Settings,
	private val key: String,
	private val backing: MutableState<Int>,
) : MutableState<Int> {
	override var value: Int
		get() = backing.value
		set(newValue) {
			backing.value = newValue
			settings.setInt(key, newValue)
		}

	override fun component1(): Int = value

	override fun component2(): (Int) -> Unit = { newValue -> value = newValue }
}

/**
 * Reactive, write-through binding to a double setting.  Writes persist immediately via [Settings.setDouble].
 *
 * @param String key     The dotted settings key.
 * @param Double default Fallback value if [key] is absent.
 * @return MutableState State reflecting the merged value and persisting writes to the user layer.
 */
@Composable
fun rememberDoubleSetting(key: String, default: Double): MutableState<Double> {
	val settings = LocalSettings.current
	val backing = remember(settings, key) { mutableStateOf(settings.getDouble(key) ?: default) }
	// Keep in sync with writes made from other controls or commands.
	LaunchedEffect(settings, key) {
		settings.changes.collect { changedKey ->
			if (changedKey == key) {
				backing.value = settings.getDouble(key) ?: default
			}
		}
	}

	return remember(settings, key, backing) { WriteThroughDoubleSettingState(settings, key, backing) }
}

/**
 * [MutableState] returned by [rememberDoubleSetting].  Updates [backing] immediately on write
 * before persisting through [Settings.setDouble].
 *
 * @property Settings     settings The settings instance to persist into.
 * @property String       key      The dotted key being bound.
 * @property MutableState backing  The local state mirroring the merged value.
 */
private class WriteThroughDoubleSettingState(
	private val settings: Settings,
	private val key: String,
	private val backing: MutableState<Double>,
) : MutableState<Double> {
	override var value: Double
		get() = backing.value
		set(newValue) {
			backing.value = newValue
			settings.setDouble(key, newValue)
		}

	override fun component1(): Double = value

	override fun component2(): (Double) -> Unit = { newValue -> value = newValue }
}

/**
 * Reactive, write-through binding to a boolean setting.  Writes persist immediately via [Settings.setBoolean].
 *
 * @param String  key     The dotted settings key (e.g. "viewport.rendering.supersample").
 * @param Boolean default Fallback value if [key] is absent.
 * @return MutableState State reflecting the merged value and persisting writes to the user layer.
 */
@Composable
fun rememberBooleanSetting(key: String, default: Boolean): MutableState<Boolean> {
	val settings = LocalSettings.current
	val backing = remember(settings, key) { mutableStateOf(settings.getBoolean(key) ?: default) }
	// Keep in sync with writes made from other controls or commands.
	LaunchedEffect(settings, key) {
		settings.changes.collect { changedKey ->
			if (changedKey == key) {
				backing.value = settings.getBoolean(key) ?: default
			}
		}
	}

	return remember(settings, key, backing) { WriteThroughBooleanSettingState(settings, key, backing) }
}

/**
 * [MutableState] returned by [rememberBooleanSetting].  Updates [backing] immediately on write
 * before persisting through [Settings.setBoolean].
 *
 * @property Settings     settings The settings instance to persist into.
 * @property String       key      The dotted key being bound.
 * @property MutableState backing  The local state mirroring the merged value.
 */
private class WriteThroughBooleanSettingState(
	private val settings: Settings,
	private val key: String,
	private val backing: MutableState<Boolean>,
) : MutableState<Boolean> {
	override var value: Boolean
		get() = backing.value
		set(newValue) {
			backing.value = newValue
			settings.setBoolean(key, newValue)
		}

	override fun component1(): Boolean = value

	override fun component2(): (Boolean) -> Unit = { newValue -> value = newValue }
}