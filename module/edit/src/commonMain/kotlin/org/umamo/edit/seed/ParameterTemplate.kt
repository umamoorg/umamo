package org.umamo.edit.seed

import org.umamo.runtime.model.Parameter

/**
 * Initial parameter set seeded into a new model.
 *
 * [key] is persisted in settings; callers creating a model resolve it to [parameters].
 *
 * @property String key Stored value for `import.parameterTemplate`.
 */
enum class ParameterTemplate(val key: String) {
	/** No parameters; the rigger creates every axis by hand. */
	None("none"),

	/** The standard humanoid set every Live2D-compatible runtime and application expects. */
	Humanoid("humanoid"),
	;

	/** The parameters the template seeds, in the order the panel lists them. */
	val parameters: List<Parameter>
		get() =
			when (this) {
				None -> emptyList()
				Humanoid -> HumanoidParameters.list
			}

	companion object {
		/** The template that seeds a new model when nothing else is configured. */
		val Default: ParameterTemplate = Humanoid

		/**
		 * Resolves a stored key, falling back to [Default] for an unknown or absent one so a stale
		 * setting never leaves a new model without a template.
		 *
		 * @param String? key The stored settings value.
		 * @return ParameterTemplate The template.
		 */
		fun fromKey(key: String?): ParameterTemplate = entries.firstOrNull { template -> template.key == key } ?: Default
	}
}