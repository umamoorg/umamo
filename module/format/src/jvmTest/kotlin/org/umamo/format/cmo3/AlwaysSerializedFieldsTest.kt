package org.umamo.format.cmo3

import org.umamo.format.cmo3.model.gen.ACLayerEntry
import org.umamo.format.cmo3.model.gen.ACParameterControllableSource
import org.umamo.format.cmo3.model.gen.CPartForm
import org.umamo.format.cmo3.model.gen.CPartSource
import org.umamo.format.cmo3.serialize.annotations.DontSerializeIfDefault
import kotlin.reflect.KClass
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.findAnnotation
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Guards generated fields that must always serialize.
 *
 * `@DontSerializeIfDefault` indicates a field is omitted in some older corpus samples, but Cubism's
 * custom deserializers dereference these fields unconditionally (e.g. CPartForm.opacity) and throw
 * NPEs at load time if they are absent.
 */
class AlwaysSerializedFieldsTest {
	/** The generated properties the editor reads unconditionally, as (owner, property name). */
	private val alwaysSerialized: List<Pair<KClass<*>, String>> =
		listOf(
			ACLayerEntry::class to "isTransparencyShapesLayer",
			ACParameterControllableSource::class to "internalColor_direct_argb",
			CPartSource::class to "useOffscreen",
			CPartSource::class to "invertClippingMask",
			CPartForm::class to "opacity",
		)

	@Test
	fun theEditorsMandatoryFieldsAreNeverConditionallySerialized() {
		val violations = ArrayList<String>()

		for ((owner, propertyName) in alwaysSerialized) {
			val property =
				owner.declaredMemberProperties.firstOrNull { candidate -> candidate.name == propertyName }

			if (property == null) {
				violations.add("${owner.simpleName}.$propertyName no longer exists")

				continue
			}

			if (property.findAnnotation<DontSerializeIfDefault>() != null) {
				violations.add(
					"${owner.simpleName}.$propertyName carries @DontSerializeIfDefault - the official editor " +
						"NPEs when the field is absent (docs/format/CMO3.md, Created-Entity Conventions)",
				)
			}
		}

		// A class-level annotation suppresses every property on the class.
		for (owner in alwaysSerialized.map { (ownerClass, _) -> ownerClass }.distinct()) {
			if (owner.findAnnotation<DontSerializeIfDefault>() != null) {
				violations.add("${owner.simpleName} carries a CLASS-level @DontSerializeIfDefault")
			}
		}

		assertTrue(violations.isEmpty(), "mandatory fields became conditional:\n" + violations.joinToString("\n"))
	}
}