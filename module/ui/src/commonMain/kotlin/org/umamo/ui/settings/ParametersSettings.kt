package org.umamo.ui.settings

/** Settings keys and defaults for the Parameters panel. */
internal object ParametersSettings {
	const val REPEAT_CONTROL_KEY = "interface.parameters.repeatControl"

	/** The fallback for a missing or unknown value, kept in lockstep with defaultSettings.json. */
	val REPEAT_CONTROL_DEFAULT: RepeatControlSetting = RepeatControlSetting.Dial
}

/**
 * Control widget used for repeating parameters (and pairs containing a repeating member).
 */
internal enum class RepeatControlSetting(val key: String) {
	/** A dial, which loops as the value does. */
	Dial("dial"),

	/** The slider, and for a pair the pad. */
	Slider("slider"),
	;

	companion object {
		/**
		 * The choice a stored key names, or the bundled default for an unknown or missing key.
		 *
		 * @param String? key The stored key.
		 * @return RepeatControlSetting The choice.
		 */
		fun fromKey(key: String?): RepeatControlSetting = entries.firstOrNull { setting -> setting.key == key } ?: ParametersSettings.REPEAT_CONTROL_DEFAULT
	}
}