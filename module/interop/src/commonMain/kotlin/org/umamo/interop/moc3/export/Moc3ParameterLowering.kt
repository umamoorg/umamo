package org.umamo.interop.moc3.export

import org.umamo.format.moc3.moc.ParameterType
import org.umamo.runtime.model.ParameterKind
import org.umamo.format.moc3.moc.MocParameter as MocParameter

/**
 * Lowers every parameter in the plan into its MOC3 record.
 *
 * @param Moc3ExportContext context The export's derived state.
 * @param Moc3ExportIds     ids     Id allocator for parameter ids.
 * @return List<MocParameter> The lowered records in plan order.
 */
internal fun lowerParameters(
	context: Moc3ExportContext,
	ids: Moc3ExportIds,
): List<MocParameter> {
	val version = context.version
	val plan = context.plan

	return plan.parameters.map { parameter ->
		MocParameter(
			id = ids.parameterId(parameter.id),
			minimumValue = parameter.min,
			maximumValue = parameter.max,
			defaultValue = parameter.default,
			// Parameter.Types is MOC 4+; earlier versions omit the section.
			type =
				when {
					version.byteValue < 4 -> null
					parameter.kind == ParameterKind.BLEND_SHAPE -> ParameterType.BLEND_SHAPE
					else -> ParameterType.NORMAL
				},
			repeats = parameter.repeat,
		)
	}
}