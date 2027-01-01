package org.umamo.edit.modifier

import org.umamo.edit.EditorSession
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ModifierUse
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Tests each modifier edit on each type of object, its undo step, the edits that record none, and the active modifier. */
class ModifierEditsTest {
	private val part = ModifierOwner.Part(PartId("body"))
	private val drawable = ModifierOwner.Drawable(DrawableId("arm"))
	private val warp = ModifierOwner.Deformer(DeformerId("cage"))
	private val bone = ModifierOwner.Deformer(DeformerId("upper"))
	private val owners = listOf(part, drawable, warp, bone)
	private val subdivide = ModifierKindId("umamo.subdivide")
	private val smooth = ModifierKindId("plugin.author.smooth")

	private val rig =
		PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(part.id, "body", listOf(OrgChild.Drawable(drawable.id))), Part(PartId("other"), "other", emptyList())),
			deformers =
				listOf(
					Deformer.Warp(warp.id, "cage", null, null, 1, 1, true, geometryGrid = null),
					Deformer.Rotation(bone.id, "upper", warp.id, null, baseAngle = 0f, geometryGrid = null),
				),
			drawables =
				listOf(
					Drawable(drawable.id, "arm", bone.id, BlendMode.Normal, emptyList(), mesh = null, geometryGrid = null),
					Drawable(DrawableId("leg"), "leg", null, BlendMode.Normal, emptyList(), mesh = null, geometryGrid = null),
				),
			rootChildren = listOf(OrgChild.Part(part.id), OrgChild.Part(PartId("other")), OrgChild.Drawable(DrawableId("leg"))),
			rootPartId = null,
		)

	/** Three modifiers, [first], [second], and [third]. */
	private val first = ObjectModifier(ModifierId("first"), subdivide, "First")
	private val second = ObjectModifier(ModifierId("second"), ModifierKindId("unknown.kind"), "Second", settings = mapOf("amount" to ModifierValue.Number(2.0)))
	private val third = ObjectModifier(ModifierId("third"), smooth, "Third")
	private val stack = listOf(first, second, third)

	private fun sessionWith(owner: ModifierOwner, modifiers: List<ObjectModifier> = stack): EditorSession = EditorSession(rig.withModifiers(owner) { modifiers })

	private fun EditorSession.modifiersOn(owner: ModifierOwner): List<ObjectModifier> = model.value.modifiersOf(owner).orEmpty()

	private fun EditorSession.stepCount(): Int = historyView.value.steps.size

	/**
	 * Runs [edit] on each type of object, checks that it is one undo step of the given label that changes nothing but
	 * that object's modifiers, and that undo takes it back.
	 */
	private fun assertOneStep(labelKey: String, expected: List<ObjectModifier>, edit: EditorSession.(ModifierOwner) -> Unit) {
		for (owner in owners) {
			val session = sessionWith(owner)
			val before = session.model.value
			val stepsBefore = session.stepCount()
			session.edit(owner)

			assertEquals(expected, session.modifiersOn(owner), "$owner")
			assertEquals(before, session.model.value.withModifiers(owner) { stack }, "nothing else changes: $owner")
			assertEquals(stepsBefore + 1, session.stepCount(), "$owner")
			assertEquals(labelKey, session.historyView.value.steps.last().labelKey)
			assertTrue(session.dirty.value)

			session.undo()

			assertSame(before, session.model.value, "$owner")
		}
	}

	/** Checks that [edit] leaves the model alone and records no step. */
	private fun assertNoStep(what: String, edit: EditorSession.(ModifierOwner) -> Unit) {
		for (owner in owners) {
			val session = sessionWith(owner)
			val before = session.model.value
			val stepsBefore = session.stepCount()
			session.edit(owner)

			assertSame(before, session.model.value, "$what: $owner")
			assertEquals(stepsBefore, session.stepCount(), "$what: $owner")
			assertFalse(session.dirty.value, "$what: $owner")
		}
	}

	// The edits.

	@Test
	fun anAddedModifierGoesLastWithEverythingAtItsDefault() {
		assertOneStep("change.modifier.add", stack + ObjectModifier(ModifierId("subdivide"), subdivide, "Subdivide")) { owner ->
			assertEquals(ModifierId("subdivide"), addModifier(owner, subdivide, "Subdivide"))
		}
	}

	@Test
	fun aModifierIsRemoved() {
		assertOneStep("change.modifier.remove", listOf(first, third)) { owner -> removeModifier(owner, second.id) }
	}

	@Test
	fun aModifierIsRenamedToWhatWasTyped() {
		assertOneStep("change.modifier.rename", listOf(first, second.copy(name = "Third"), third)) { owner -> renameModifier(owner, second.id, "  Third ") }
	}

	@Test
	fun aModifierIsMoved() {
		assertOneStep("change.modifier.move", listOf(third, first, second)) { owner -> moveModifier(owner, third.id, 0) }
		assertOneStep("change.modifier.move", listOf(second, first, third)) { owner -> moveModifier(owner, first.id, 1) }
		assertOneStep("change.modifier.move", listOf(second, third, first)) { owner -> moveModifier(owner, first.id, 99) }
		assertOneStep("change.modifier.move", listOf(second, first, third)) { owner -> moveModifier(owner, second.id, -1) }
	}

	@Test
	fun eachSwitchIsItsOwn() {
		assertOneStep("change.modifier.viewport", listOf(first, second.copy(isInViewport = false), third)) { owner -> setModifierSwitch(owner, second.id, ModifierUse.Viewport, isOn = false) }
		assertOneStep("change.modifier.export", listOf(first, second.copy(isInExport = false), third)) { owner -> setModifierSwitch(owner, second.id, ModifierUse.Export, isOn = false) }
	}

	@Test
	fun aSettingIsStoredBesideTheOthers() {
		val amount = ModifierValue.Number(2.0)
		val on = ModifierValue.Toggle(true)

		assertOneStep("change.modifier.setting", listOf(first, second.copy(settings = mapOf("amount" to amount, "even" to on)), third)) { owner -> setModifierSetting(owner, second.id, "even", on) }
		assertOneStep("change.modifier.setting", listOf(first, second.copy(settings = mapOf("amount" to on)), third)) { owner -> setModifierSetting(owner, second.id, "amount", on) }
	}

	@Test
	fun anEditThatChangesNothingIsNoStep() {
		assertNoStep("a blank name") { owner -> renameModifier(owner, first.id, "  ") }
		assertNoStep("the name it has") { owner -> renameModifier(owner, first.id, "First") }
		assertNoStep("the place it has") { owner -> moveModifier(owner, second.id, 1) }
		assertNoStep("the end it is at") { owner -> moveModifier(owner, third.id, 99) }
		assertNoStep("the switch it has") { owner -> setModifierSwitch(owner, first.id, ModifierUse.Viewport, isOn = true) }
		assertNoStep("the value it has") { owner -> setModifierSetting(owner, second.id, "amount", ModifierValue.Number(2.0)) }
	}

	@Test
	fun aModifierThatIsNotThereIsNoStep() {
		val missing = ModifierId("missing")

		assertNoStep("remove") { owner -> removeModifier(owner, missing) }
		assertNoStep("rename") { owner -> renameModifier(owner, missing, "Name") }
		assertNoStep("move") { owner -> moveModifier(owner, missing, 0) }
		assertNoStep("switch") { owner -> setModifierSwitch(owner, missing, ModifierUse.Export, isOn = false) }
		assertNoStep("setting") { owner -> setModifierSetting(owner, missing, "amount", ModifierValue.Number(1.0)) }
	}

	@Test
	fun anObjectThatIsNotThereTakesNoModifier() {
		for (owner in listOf(ModifierOwner.Part(PartId("gone")), ModifierOwner.Drawable(DrawableId("gone")), ModifierOwner.Deformer(DeformerId("gone")))) {
			assertNoStep("$owner") { _ -> assertNull(addModifier(owner, subdivide, "Subdivide")) }
			assertNoStep("$owner") { _ -> moveModifier(owner, first.id, 0) }
			assertNull(rig.modifiersOf(owner))
			assertNull(EditorSession(rig).activeModifierOf(owner))
		}
	}

	// Ids and names.

	@Test
	fun aSecondModifierOfAKindIsNumbered() {
		val session = EditorSession(rig)

		assertEquals(ModifierId("subdivide"), session.addModifier(part, subdivide, "Subdivide"))
		assertEquals(ModifierId("subdivide_001"), session.addModifier(part, subdivide, "Subdivide"))
		assertEquals(ModifierId("subdivide_002"), session.addModifier(part, subdivide, "Subdivide"))
		assertEquals(ModifierId("smooth"), session.addModifier(part, smooth, "Smooth"), "the id is the last part of the kind's")
		assertEquals(listOf("Subdivide", "Subdivide.001", "Subdivide.002", "Smooth"), session.modifiersOn(part).map { modifier -> modifier.name })
		assertEquals(ModifierId("subdivide"), session.addModifier(bone, subdivide, "Subdivide"), "another object numbers its own")
	}

	@Test
	fun anIdAndANameAreNumberedApart() {
		val session = sessionWith(part, listOf(first.copy(name = "Subdivide")))
		session.addModifier(part, subdivide, "Subdivide")
		val added = session.modifiersOn(part).last()

		assertEquals(ModifierId("subdivide"), added.id)
		assertEquals("Subdivide.001", added.name)
	}

	// The active modifier.

	@Test
	fun theFirstModifierIsActiveUntilOneIsChosen() {
		val session = sessionWith(part)

		assertEquals(first, session.activeModifierOf(part))
		assertNull(session.activeModifierOf(drawable), "an object with none has no active one")

		session.setActiveModifier(part, third.id)

		assertEquals(third, session.activeModifierOf(part))
		assertFalse(session.dirty.value)
		assertEquals(1, session.stepCount(), "choosing is no step")
	}

	@Test
	fun anAddedModifierIsActiveWhileItIsThere() {
		val session = sessionWith(part)
		session.setActiveModifier(part, second.id)
		val added = session.addModifier(part, subdivide, "Subdivide")

		assertEquals(added, session.activeModifierOf(part)?.id)

		session.undo()
		assertEquals(first, session.activeModifierOf(part), "the remembered one is gone, so the first stands in")

		session.redo()
		assertEquals(added, session.activeModifierOf(part)?.id, "and it is active again once it is back")
	}

	@Test
	fun removingTheActiveModifierMakesItsSuccessorActive() {
		fun activeAfterRemoving(active: ObjectModifier, removed: ObjectModifier): ObjectModifier? {
			val session = sessionWith(part)
			session.setActiveModifier(part, active.id)
			session.removeModifier(part, removed.id)

			return session.activeModifierOf(part)
		}

		assertEquals(third, activeAfterRemoving(active = second, removed = second), "the one that takes its place")
		assertEquals(second, activeAfterRemoving(active = third, removed = third), "the last one left")
		assertEquals(third, activeAfterRemoving(active = third, removed = first), "another one's removal leaves it")
	}

	@Test
	fun removingTheOnlyModifierLeavesNoneActiveUntilItIsBack() {
		val session = sessionWith(part, listOf(second))
		session.removeModifier(part, second.id)

		assertNull(session.activeModifierOf(part))

		session.undo()

		assertEquals(second, session.activeModifierOf(part))
	}
}