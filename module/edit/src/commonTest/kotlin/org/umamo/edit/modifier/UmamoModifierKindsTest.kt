package org.umamo.edit.modifier

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindRegistry
import org.umamo.runtime.modifier.ModifierUse
import org.umamo.runtime.modifier.ObjectModifier
import org.umamo.runtime.modifier.withModifiersApplied
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

/** Tests that every modifier kind Umamo ships with registers, and that its default settings give a valid mesh. */
class UmamoModifierKindsTest {
	private val quad =
		Drawable(
			id = DrawableId("quad"),
			name = "quad",
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 8f, 0f, 0f, 8f, 8f, 8f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f), intArrayOf(0, 1, 2, 1, 3, 2)),
			geometryGrid = null,
		)

	@Test
	fun everyKindRegistersAndAppliesWithItsDefaults() {
		val registry = ModifierKindRegistry()
		umamoModifierKinds.forEach { kind -> registry.register(kind) }

		assertEquals(umamoModifierKinds.map { kind -> kind.id }, registry.kinds.keys.toList(), "no two share an id")

		for (kind in umamoModifierKinds) {
			val drawable = quad.copy(modifiers = listOf(ObjectModifier(ModifierId("only"), kind.id, kind.id.raw)))
			val puppet = PuppetModel(emptyList(), emptyList(), emptyList(), listOf(drawable), listOf(OrgChild.Drawable(drawable.id)), rootPartId = null)
			val applied = puppet.withModifiersApplied(registry.kinds, ModifierUse.Viewport, restsOf = { _, _, _ -> null })

			assertEquals(emptyList(), applied.problems, kind.id.raw)
			assertNotSame(quad.mesh, applied.model.drawables.single().mesh, "${kind.id.raw} did something")
		}
	}
}