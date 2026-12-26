package org.umamo.edit

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins which edits each kind of Edit session allows: a mesh's topology is free, a lattice's is its rows and columns,
 * and a bone is its head and its tail.
 */
class TopologyEditTest {
	@Test
	fun eachKindOfSessionAllowsItsOwnEdits() {
		val mesh = MeshSelection.editing(listOf(ElementOwner.Drawable(DrawableId("art"))))
		val lattice = MeshSelection.editing(listOf(ElementOwner.Deformer(DeformerId("warp"))))
		val bone = MeshSelection.editing(listOf(ElementOwner.Bone(DeformerId("bone"))))

		assertEquals(setOf(TopologyEdit.Duplicate, TopologyEdit.Merge, TopologyEdit.Rip, TopologyEdit.Connect, TopologyEdit.VertexSlide), allowedBy(mesh))
		assertEquals(setOf(TopologyEdit.VertexSlide, TopologyEdit.SubdivideLattice), allowedBy(lattice))
		assertEquals(setOf(TopologyEdit.Duplicate, TopologyEdit.Extrude, TopologyEdit.ScaleEnvelope), allowedBy(bone))
	}

	/** The inert session of Object mode, and of Pose mode over whole bones, has no elements to edit. */
	@Test
	fun aSessionWithNoOwnerAllowsNone() {
		assertEquals(emptySet(), allowedBy(MeshSelection()))
	}

	private fun allowedBy(selection: MeshSelection): Set<TopologyEdit> = TopologyEdit.entries.filter { edit -> selection.allows(edit) }.toSet()
}