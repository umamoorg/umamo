package org.umamo.render.eval

import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel

/**
 * Parameter lookups for one pose evaluation: resolved pose values (via `wrapOrClamp`) and raw
 * defaults (the neutral pose blend shapes measure deltas from).
 *
 * @param List<Parameter> definitions The rig's parameters.
 * @param Map             pose        Parameter id -> value (partial; the rest default).
 */
internal class PoseParameters(definitions: List<Parameter>, pose: Map<ParameterId, Float>) {
	/**
	 * The lookups for [model]'s parameters at [pose].
	 *
	 * @param PuppetModel model The rig.
	 * @param Map         pose  Parameter id -> value (partial; the rest default).
	 */
	constructor(model: PuppetModel, pose: Map<ParameterId, Float>) : this(model.parameters, pose)

	private val defaults: Map<ParameterId, Float> = definitions.associate { parameter -> parameter.id to parameter.default }

	/** A parameter's value at the pose, else its default, resolved into its range; else zero. */
	val paramValue: (ParameterId) -> Float = poseValueLookup(definitions, pose)

	/** A parameter's default, raw, else zero: the neutral pose blend shapes measure from. */
	val defaultValue: (ParameterId) -> Float = { parameterId -> defaults[parameterId] ?: 0f }
}