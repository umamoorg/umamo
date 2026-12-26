package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.PieMenuKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.property.setRuntimeTarget
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.lockAllVertexGroups
import org.umamo.edit.weight.lockedVertexGroupsOf
import org.umamo.edit.weight.weightEditDrawableId
import org.umamo.edit.weight.weightSubsetOf
import org.umamo.edit.weight.weightsAt
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.skinProblems
import org.umamo.ui.action.Command
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the vertex group commands on the skin rig's strip: availability, vertex assignment and weight tools,
 * the Ctrl+G pie menu, and group locks.
 */
class VertexGroupCommandsTest {
	private val viewportArea = "viewport-1"
	private val strip = SkinTestRig.strip
	private val upper = SkinTestRig.upper
	private val lower = SkinTestRig.lower
	private val groupCommands = listOf("vertexGroup.pie", "vertexGroup.assign", "vertexGroup.removeFrom", "vertexGroup.select", "vertexGroup.deselect")
	private val reworkingTools = listOf("weights.normalize", "weights.invert", "weights.clean", "weights.quantize", "weights.levels", "weights.smooth")
	private val weightTools = listOf("vertexGroup.removeFromAll", "vertexGroup.removeAll", "weights.automatic", "weights.normalizeAll", "weights.limitTotal") + reworkingTools
	private val lockCommands = listOf("vertexGroup.lockAll", "vertexGroup.unlockAll", "vertexGroup.invertLocks")
	private val vertexCommands = setOf("weights.normalizeVertex", "weights.copyVertex")

	/**
	 * A session on the rig with the strip selected.
	 *
	 * @return EditorSession The session, in Object mode.
	 */
	private fun session(): EditorSession {
		val rig = SkinTestRig.model()
		val session = EditorSession(rig.copy(rootChildren = rig.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }))
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(strip)), SelectionTarget.Drawable(strip)))

		return session
	}

	/**
	 * A session in Edit mode over the strip with the given vertices selected.
	 *
	 * @param Int vertices The strip's vertices to select.
	 * @return EditorSession The session.
	 */
	private fun editing(vararg vertices: Int): EditorSession {
		val session = session()
		val owner = ElementOwner.Drawable(strip)
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
		assertEquals(strip, session.weightEditDrawableId(), "the session edits the strip")

		return session
	}

	/**
	 * The vertex group table over a session, with the pointer over a 2D viewport.
	 *
	 * @param EditorSession? session The session.
	 * @return List<Command> The commands.
	 */
	private fun commands(session: EditorSession?): List<Command> = vertexGroupCommands(session, CommandRouting { HoveredSurface(viewportArea, SpaceKind.Viewport2D) })

	private fun List<Command>.run(id: String) {
		first { command -> command.id == id }.handler.run(null)
	}

	private fun List<Command>.available(): Set<String> = filter { command -> command.isAvailable() }.mapTo(LinkedHashSet()) { command -> command.id }

	/**
	 * The strip's skin as the session's model has it.
	 *
	 * @param EditorSession session The session.
	 * @return SkinBinding The skin.
	 */
	private fun skinOf(session: EditorSession): SkinBinding = assertNotNull(session.model.value.drawables.single { drawable -> drawable.id == strip }.skin)

	/**
	 * Each deformer's weight on one of the strip's vertices.
	 *
	 * @param EditorSession session     The session.
	 * @param Int           vertexIndex The vertex.
	 * @return Map<DeformerId, Float> The weights by deformer.
	 */
	private fun weights(session: EditorSession, vertexIndex: Int): Map<DeformerId, Float> = skinOf(session).weightsAt(vertexIndex).associate { entry -> entry.deformerId to entry.weight }

	@Test
	fun theCommandsApplyWhereTheyHaveSomethingToActOn() {
		assertEquals(emptySet(), commands(null).available(), "with no puppet open")

		val nothingSelected = EditorSession(SkinTestRig.model())

		assertEquals(emptySet(), commands(nothingSelected).available(), "with nothing selected")

		val objectMode = session()

		assertEquals((weightTools + lockCommands).toSet(), commands(objectMode).available(), "Object mode has the tools over a whole drawable and its locks, and no vertex to assign")

		val edit = editing()

		assertEquals((groupCommands + weightTools + lockCommands + "weights.selectOverLimit").toSet(), commands(edit).available(), "an Edit session over the mesh has them all")

		val plain = session()
		plain.setSelection(Selection(setOf(SelectionTarget.Drawable(SkinTestRig.parentShare)), SelectionTarget.Drawable(SkinTestRig.parentShare)))

		assertEquals(emptySet(), commands(plain).available(), "a drawable with no group has no weight to work on and no group to lock")
	}

	/** Two of the strip's vertices are under both bones and the cage, over what a file holds, so Limit Total has them to fit. */
	@Test
	fun theVerticesOverTheLimitAreSelectedForLimitTotal() {
		val session = editing(0)
		val table = commands(session)
		val before = session.historyView.value.steps.size

		table.run("weights.selectOverLimit")

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2)), session.meshSelection.value.elementsByOwner[ElementOwner.Drawable(strip)], "they join what was selected")
		assertEquals(before + 1, session.historyView.value.steps.size, "as one step")

		table.run("weights.limitTotal")

		assertFalse("weights.selectOverLimit" in table.available(), "limited, an export takes nothing, so there is nothing to select")
		val steps = session.historyView.value.steps.size
		table.run("weights.selectOverLimit")
		assertEquals(steps, session.historyView.value.steps.size)

		session.undo()

		assertTrue("weights.selectOverLimit" in table.available(), "and the undo brings them back")

		session.setRuntimeTarget(RuntimeTarget.NoTarget)

		assertFalse("weights.selectOverLimit" in table.available(), "a puppet with no runtime target has no limit to be over")
	}

	/** A locked active group grays Assign and Remove, and the parent's share has nothing to remove. */
	@Test
	fun assignAndRemoveFollowTheActiveGroup() {
		val session = editing(1)
		val table = commands(session)

		session.setLockedVertexGroups(strip, setOf(upper))

		assertFalse("vertexGroup.assign" in table.available(), "the active group is locked")
		assertFalse("vertexGroup.removeFrom" in table.available())
		assertTrue("vertexGroup.select" in table.available(), "a locked group can still be selected")

		session.setActiveVertexGroup(strip, VertexGroupRef.ParentShare)

		assertTrue("vertexGroup.assign" in table.available())
		assertFalse("vertexGroup.removeFrom" in table.available(), "the parent's share has no member to take out")
	}

	@Test
	fun theChordOpensThePieAndAPickClosesIt() {
		val session = editing()
		val table = commands(session)

		table.run("vertexGroup.pie")

		assertEquals(PieMenuKind.VertexGroups, session.activePieMenu.value)

		table.run("vertexGroup.select")

		assertNull(session.activePieMenu.value, "the pick closes the pie")
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2)), session.meshSelection.value.elementsByOwner[ElementOwner.Drawable(strip)], "the upper bone's vertices")

		session.setActiveVertexGroup(strip, VertexGroupRef.OfDeformer(lower))
		table.run("vertexGroup.deselect")

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0)), session.meshSelection.value.elementsByOwner[ElementOwner.Drawable(strip)], "less the lower bone's")

		for (pick in listOf("vertexGroup.assign", "vertexGroup.removeFrom", "vertexGroup.select", "vertexGroup.deselect", "vertexGroup.removeFromAll")) {
			val picking = editing(1)
			val ring = commands(picking)
			ring.run("vertexGroup.pie")
			ring.run(pick)

			assertNull(picking.activePieMenu.value, "$pick closes the pie")
		}
	}

	/** Assign gives the session's weight in the active group, joins a vertex that was outside it, and shows its strip where the pointer is. */
	@Test
	fun assignGivesTheSelectedVerticesTheSessionsWeightInTheActiveGroup() {
		val session = editing(2, 3)
		val table = commands(session)
		session.setVertexGroupWeight(0.5f)

		table.run("vertexGroup.assign")

		assertEquals(mapOf(upper to 0.5f, lower to 0.5f), weights(session, 2))
		assertEquals(mapOf(upper to 0.5f, lower to 0.5f), weights(session, 3), "the lower bone's own vertex joined the upper bone's group")
		assertEquals(viewportArea, session.adjustableOperation.value?.areaId, "its strip shows where the pointer is")
		assertEquals("change.weight.assign", session.historyView.value.steps.last().labelKey)
		assertEquals(emptyList(), session.model.value.drawables.single { drawable -> drawable.id == strip }.skinProblems())
	}

	@Test
	fun removeTakesTheSelectedVerticesOutOfTheActiveGroup() {
		val session = editing(1, 3)
		val table = commands(session)
		session.setActiveVertexGroup(strip, VertexGroupRef.OfDeformer(lower))

		table.run("vertexGroup.removeFrom")

		assertEquals(mapOf(upper to 1f), weights(session, 1), "Auto Normalize has the upper bone fill what the vertex gave")
		assertEquals(emptyMap(), weights(session, 3), "the lower bone's own vertex is its parent's again")
		assertEquals("change.weight.removeFromGroup", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun theWeightToolsActOnTheSelectedVerticesAndShowTheirStrips() {
		val normalized = editing(1, 2)
		commands(normalized).run("weights.normalizeAll")

		// Vertices 1 and 2 leave the cage a quarter.  The active group, the upper bone's, is held, so the lower bone fills.
		assertEquals(mapOf(upper to 0.5f, lower to 0.5f), weights(normalized, 1))
		assertEquals(mapOf(upper to 0.25f, lower to 0.75f), weights(normalized, 2))
		assertEquals(viewportArea, normalized.adjustableOperation.value?.areaId)
		assertEquals("change.weight.normalizeAll", normalized.historyView.value.steps.last().labelKey)

		val limited = editing(1, 2)
		commands(limited).run("weights.limitTotal")

		// Each is under both bones and the cage: the smallest of the three goes, and the two kept are scaled to 1.
		assertEquals(setOf(upper), weights(limited, 1).keys, "the lower bone's quarter ties the cage's and is the later share")
		assertEquals(0.5f / 0.75f, weights(limited, 1).getValue(upper), 1e-6f)
		assertEquals(setOf(lower), weights(limited, 2).keys, "and here the upper bone's quarter is")
		assertEquals(0.5f / 0.75f, weights(limited, 2).getValue(lower), 1e-6f)
		assertEquals(viewportArea, limited.adjustableOperation.value?.areaId)
		assertEquals("change.weight.limitTotal", limited.historyView.value.steps.last().labelKey)

		val removed = editing(0, 1)
		commands(removed).run("vertexGroup.removeFromAll")

		assertEquals(emptyMap(), weights(removed, 0))
		assertEquals(emptyMap(), weights(removed, 1))
		assertEquals(mapOf(upper to 0.25f, lower to 0.5f), weights(removed, 2), "a vertex that was not selected keeps its groups")
		assertEquals("change.weight.removeFromAllGroups", removed.historyView.value.steps.last().labelKey)
	}

	/** Automatic Weights starts on every group.  The cage follows no bone, so the bones carry each vertex it works out whole. */
	@Test
	fun automaticWeightsWorksOutEveryGroupOfTheSelectedVertices() {
		val before = SkinTestRig.model().drawables.single { drawable -> drawable.id == strip }.skin
		val edit = editing(1)
		val whole = session()

		for (session in listOf(edit, whole)) {
			commands(session).run("weights.automatic")

			val shown = assertNotNull(session.adjustableOperation.value)

			assertEquals(viewportArea, shown.areaId)
			assertEquals("change.weight.automatic", shown.change.labelKey)
			assertEquals(WeightSubset.AllGroups, weightSubsetOf(shown.parameters, WeightSubset.ActiveGroup))
			assertEquals(1f, weights(session, 1).values.sum(), 1e-6f, "the vertex leaned on the cage by a quarter")
			assertEquals(emptyList(), session.model.value.drawables.single { drawable -> drawable.id == strip }.skinProblems())
		}

		assertEquals(assertNotNull(before).weightsAt(2), skinOf(edit).weightsAt(2), "a vertex that was not selected keeps its weights")
		assertEquals(1f, weights(whole, 2).values.sum(), 1e-6f, "and in Object mode none is left out")
	}

	/** Remove All Groups takes the drawable whole, whichever vertices are selected and whatever is locked. */
	@Test
	fun removeAllGroupsGivesTheDrawableBackToItsParentInEitherMode() {
		for (session in listOf(editing(), session())) {
			val table = commands(session)
			val stepsBefore = session.historyView.value.steps.size
			session.lockAllVertexGroups(strip)

			table.run("vertexGroup.removeAll")

			assertNull(session.model.value.drawables.single { drawable -> drawable.id == strip }.skin)
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
			assertEquals("change.weight.removeAllGroups", session.historyView.value.steps.last().labelKey)
			assertFalse("vertexGroup.removeAll" in table.available(), "and there is no group left to remove")
		}
	}

	/** A tool that finds nothing to change still shows its row where the pointer is, and records no step for it. */
	@Test
	fun aToolThatChangesNothingStillShowsItsStrip() {
		val session = editing(0)
		val steps = session.historyView.value.steps.size

		commands(session).run("weights.limitTotal")

		assertEquals(mapOf(upper to 1f), weights(session, 0), "the first vertex is the upper bone's whole, within any limit")
		assertEquals(steps, session.historyView.value.steps.size, "so there is nothing to undo")

		val shown = assertNotNull(session.adjustableOperation.value, "and the Limit row shows all the same")

		assertEquals(viewportArea, shown.areaId)
		assertEquals("change.weight.limitTotal", shown.change.labelKey)
	}

	/** Each tool that reworks a group's weights starts on the active group alone, at settings its strip shows. */
	@Test
	fun theReworkingToolsStartOnTheActiveGroupAndShowTheirSettings() {
		// Vertices 1 and 2 have a half and a quarter under the upper bone, the active group's, and vertex 3 has none.
		val expected =
			mapOf(
				"weights.normalize" to listOf(1f, 0.5f, null),
				"weights.invert" to listOf(0.5f, 0.75f, 1f),
				"weights.clean" to listOf(0.5f, 0.25f, null),
				"weights.quantize" to listOf(0.5f, 0.25f, null),
				"weights.levels" to listOf(0.5f, 0.25f, null),
				// Vertex 1 has 1, a quarter, and nothing beside it, vertex 2 has 1, a half, and nothing, and vertex 3 those two.
				"weights.smooth" to listOf(0.25f + 0.5f * 1.25f / 3f, 0.125f + 0.5f * 1.5f / 3f, 0.5f * 0.75f / 2f),
			)

		assertEquals(reworkingTools, expected.keys.toList())

		for ((commandId, weights) in expected) {
			val session = editing(1, 2, 3)
			commands(session).run(commandId)

			val shown = assertNotNull(session.adjustableOperation.value, "$commandId shows its settings, though some change nothing at first")

			assertEquals(viewportArea, shown.areaId)
			assertEquals("change.weight." + commandId.removePrefix("weights."), shown.change.labelKey)
			assertEquals(WeightSubset.ActiveGroup, weightSubsetOf(shown.parameters, WeightSubset.AllGroups))

			for ((position, weight) in weights.withIndex()) {
				val held = weights(session, position + 1)[upper]

				assertEquals(weight == null, held == null, "$commandId: vertex ${position + 1} is held at $held")
				assertEquals(weight ?: 0f, held ?: 0f, 1e-6f, "$commandId: vertex ${position + 1}")
			}
		}
	}

	/** The commands over the active vertex need one: an active vertex, and to copy, another selected beside it and none of its groups locked. */
	@Test
	fun theActiveVertexsCommandsFollowTheActiveVertexAndItsLocks() {
		val session = editing(1)
		val table = commands(session)

		assertEquals(emptySet(), table.available().intersect(vertexCommands), "vertices are selected and none is active")

		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, strip, MeshElement.Vertex(1)))

		assertEquals(setOf("weights.normalizeVertex"), table.available().intersect(vertexCommands), "one vertex has no other to copy to")

		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, strip, MeshElement.Vertex(0)))

		assertEquals(vertexCommands, table.available().intersect(vertexCommands), "the first vertex is active beside the second")

		session.setLockedVertexGroups(strip, setOf(lower))

		assertEquals(vertexCommands, table.available().intersect(vertexCommands), "it is not in the locked group")

		session.setLockedVertexGroups(strip, setOf(upper))

		assertEquals(setOf("weights.normalizeVertex"), table.available().intersect(vertexCommands), "and now it is, so the copies could not match it")
	}

	@Test
	fun normalizeAndCopyActOnTheActiveVertex() {
		val session = editing()
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, strip, MeshElement.Vertex(3)))
		session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, strip, MeshElement.Vertex(1)))
		val table = commands(session)

		table.run("weights.normalizeVertex")

		assertEquals(mapOf(upper to 0.5f / 0.75f, lower to 1f - 0.5f / 0.75f), weights(session, 1), "each bone keeps its share of the three quarters they had")
		assertEquals(mapOf(lower to 1f), weights(session, 3))
		assertEquals("change.weight.normalizeVertex", session.historyView.value.steps.last().labelKey)
		assertNull(session.adjustableOperation.value, "the weights are on the panel to set again, so no strip")

		table.run("weights.copyVertex")

		assertEquals(weights(session, 1), weights(session, 3), "the vertex joined the upper bone's group")
		assertEquals(mapOf(upper to 0.25f, lower to 0.5f), weights(session, 2), "a vertex that was not selected keeps its weights")
		assertEquals("change.weight.copyFromVertex", session.historyView.value.steps.last().labelKey)
		assertEquals(emptyList(), session.model.value.drawables.single { drawable -> drawable.id == strip }.skinProblems())
	}

	/** In Object mode the tools take every vertex of the selected drawable. */
	@Test
	fun inObjectModeTheWeightToolsTakeTheWholeDrawable() {
		val session = session()
		commands(session).run("weights.limitTotal")

		for (vertexIndex in 0..3) {
			assertTrue(skinOf(session).weightsAt(vertexIndex).size + (if (skinOf(session).parentWeightAt(vertexIndex) > 0f) 1 else 0) <= 2, "vertex $vertexIndex is under at most two")
		}

		assertEquals("change.weight.limitTotal", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun theLockCommandsLockTheGroupsOfTheDrawableTheSessionShows() {
		val session = session()
		val table = commands(session)
		val stepsBefore = session.historyView.value.steps.size

		table.run("vertexGroup.lockAll")

		assertEquals(setOf(upper, lower), session.lockedVertexGroupsOf(strip))

		session.setLockedVertexGroups(strip, setOf(lower))
		table.run("vertexGroup.invertLocks")

		assertEquals(setOf(upper), session.lockedVertexGroupsOf(strip))

		table.run("vertexGroup.unlockAll")

		assertEquals(emptySet(), session.lockedVertexGroupsOf(strip))
		assertEquals(stepsBefore, session.historyView.value.steps.size, "a lock is no undo step")
	}
}