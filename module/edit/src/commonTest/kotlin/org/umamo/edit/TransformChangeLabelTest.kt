package org.umamo.edit

import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.MeshChange
import org.umamo.edit.change.Undoability
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies history label keys for object, mesh, and UV transforms across every [MeshOperatorKind],
 * plus lattice steps across every [ElementEditKind].  Separate namespaces keep domains distinct in
 * the history panel, and unmapped keys silently degrade to "Edit".
 */
class TransformChangeLabelTest {
	private val drawableIds = listOf(DrawableId("a"))
	private val vertexIndices = mapOf(DrawableId("a") to listOf(0, 1))

	/** Edit mode names all four of its operators, Vertex Slide included, To Shape, both resets, and the brushes. */
	@Test
	fun meshTransformLabelsPerOperator() {
		assertEquals("change.mesh.move", MeshChange.TransformVertices(vertexIndices, ElementEditKind.Grab).labelKey)
		assertEquals("change.mesh.scale", MeshChange.TransformVertices(vertexIndices, ElementEditKind.Scale).labelKey)
		assertEquals("change.mesh.rotate", MeshChange.TransformVertices(vertexIndices, ElementEditKind.Rotate).labelKey)
		assertEquals("change.mesh.slide", MeshChange.TransformVertices(vertexIndices, ElementEditKind.VertexSlide).labelKey)
		assertEquals("change.mesh.toShape", MeshChange.TransformVertices(vertexIndices, ElementEditKind.ToShape).labelKey)
		assertEquals("change.mesh.resetToDefault", MeshChange.TransformVertices(vertexIndices, ElementEditKind.ResetToDefault).labelKey)
		assertEquals("change.mesh.resetToUvShape", MeshChange.TransformVertices(vertexIndices, ElementEditKind.ResetToUvShape).labelKey)
		assertEquals("change.mesh.grabBrush", MeshChange.TransformVertices(vertexIndices, ElementEditKind.GrabBrush).labelKey)
		assertEquals("change.mesh.pushBrush", MeshChange.TransformVertices(vertexIndices, ElementEditKind.PushBrush).labelKey)
		assertEquals("change.mesh.relaxBrush", MeshChange.TransformVertices(vertexIndices, ElementEditKind.RelaxBrush).labelKey)
		assertEquals("change.mesh.pinchBrush", MeshChange.TransformVertices(vertexIndices, ElementEditKind.PinchBrush).labelKey)
	}

	/** A rest reshape and a posed lattice name every edit kind, each in its own namespace. */
	@Test
	fun latticeLabelsPerEditKind() {
		val deformerIds = listOf(DeformerId("w"))

		for (kind in ElementEditKind.entries) {
			val rest = DeformerChange.ReshapeLattice(deformerIds, kind).labelKey
			val posed = DeformerChange.PoseLattice(deformerIds, kind).labelKey
			assertTrue(rest.startsWith("change.lattice."), "$kind rest: $rest")
			assertTrue(posed.startsWith("change.pose."), "$kind posed: $posed")
		}

		assertEquals("change.lattice.toShape", DeformerChange.ReshapeLattice(deformerIds, ElementEditKind.ToShape).labelKey)
		assertEquals("change.pose.toShape", DeformerChange.PoseLattice(deformerIds, ElementEditKind.ToShape).labelKey)
		assertEquals("change.lattice.resetToDefault", DeformerChange.ReshapeLattice(deformerIds, ElementEditKind.ResetToDefault).labelKey)
		assertEquals("change.pose.resetToDefault", DeformerChange.PoseLattice(deformerIds, ElementEditKind.ResetToDefault).labelKey)
		assertEquals("change.lattice.grabBrush", DeformerChange.ReshapeLattice(deformerIds, ElementEditKind.GrabBrush).labelKey)
		assertEquals("change.pose.grabBrush", DeformerChange.PoseLattice(deformerIds, ElementEditKind.GrabBrush).labelKey)
		assertEquals("change.lattice.pushBrush", DeformerChange.ReshapeLattice(deformerIds, ElementEditKind.PushBrush).labelKey)
		assertEquals("change.pose.pushBrush", DeformerChange.PoseLattice(deformerIds, ElementEditKind.PushBrush).labelKey)
		assertEquals("change.lattice.relaxBrush", DeformerChange.ReshapeLattice(deformerIds, ElementEditKind.RelaxBrush).labelKey)
		assertEquals("change.lattice.pinchBrush", DeformerChange.ReshapeLattice(deformerIds, ElementEditKind.PinchBrush).labelKey)
		assertEquals("change.pose.pinchBrush", DeformerChange.PoseLattice(deformerIds, ElementEditKind.PinchBrush).labelKey)
		assertEquals("change.pose.relaxBrush", DeformerChange.PoseLattice(deformerIds, ElementEditKind.RelaxBrush).labelKey)
	}

	/** Every modal operator files its step under the edit kind of the same name, and the scale of an envelope reads as a Scale. */
	@Test
	fun everyOperatorHasItsEditKind() {
		for (kind in MeshOperatorKind.entries) {
			assertEquals(if (kind.scalesEnvelope) "Scale" else kind.name, kind.editKind.name)
		}
	}

	/** Object mode has no Vertex Slide of its own, so a slide reads as a plain move rather than an unmapped key. */
	@Test
	fun objectTransformLabelsPerOperator() {
		assertEquals("change.object.move", MeshChange.TransformObjects(drawableIds, MeshOperatorKind.Grab).labelKey)
		assertEquals("change.object.scale", MeshChange.TransformObjects(drawableIds, MeshOperatorKind.Scale).labelKey)
		assertEquals("change.object.rotate", MeshChange.TransformObjects(drawableIds, MeshOperatorKind.Rotate).labelKey)
		assertEquals("change.object.move", MeshChange.TransformObjects(drawableIds, MeshOperatorKind.VertexSlide).labelKey)
	}

	/** The UV editor's slide is unimplemented and maps to the move label. */
	@Test
	fun uvTransformLabelsPerOperator() {
		assertEquals("change.uv.move", MeshChange.TransformUvs(vertexIndices, ElementEditKind.Grab).labelKey)
		assertEquals("change.uv.scale", MeshChange.TransformUvs(vertexIndices, ElementEditKind.Scale).labelKey)
		assertEquals("change.uv.rotate", MeshChange.TransformUvs(vertexIndices, ElementEditKind.Rotate).labelKey)
		assertEquals("change.uv.move", MeshChange.TransformUvs(vertexIndices, ElementEditKind.VertexSlide).labelKey)
		assertEquals("change.uv.grabBrush", MeshChange.TransformUvs(vertexIndices, ElementEditKind.GrabBrush).labelKey)
		assertEquals("change.uv.pushBrush", MeshChange.TransformUvs(vertexIndices, ElementEditKind.PushBrush).labelKey)
		assertEquals("change.uv.relaxBrush", MeshChange.TransformUvs(vertexIndices, ElementEditKind.RelaxBrush).labelKey)
		assertEquals("change.uv.pinchBrush", MeshChange.TransformUvs(vertexIndices, ElementEditKind.PinchBrush).labelKey)
	}

	/** No two domains share a key for the same operator. */
	@Test
	fun theThreeDomainsNeverShareALabelKey() {
		for (kind in MeshOperatorKind.entries) {
			val keys =
				setOf(
					MeshChange.TransformVertices(vertexIndices, kind.editKind).labelKey,
					MeshChange.TransformObjects(drawableIds, kind).labelKey,
					MeshChange.TransformUvs(vertexIndices, kind.editKind).labelKey,
				)
			assertEquals(3, keys.size, "$kind produced a shared label key across domains: $keys")
		}
	}

	/** Mirror keeps its own key in the UV namespace. */
	@Test
	fun mirrorKeepsItsOwnUvKey() {
		assertEquals("change.uv.mirror", MeshChange.MirrorUvs(drawableIds, mirrorU = true).labelKey)
		assertEquals("change.uv.mirror", MeshChange.MirrorUvs(drawableIds, mirrorU = false).labelKey)
	}

	/** Every transform label is undoable. */
	@Test
	fun everyTransformIsUndoable() {
		for (kind in MeshOperatorKind.entries) {
			assertTrue(MeshChange.TransformVertices(vertexIndices, kind.editKind).undoability == Undoability.Undoable, "$kind vertices")
			assertTrue(MeshChange.TransformObjects(drawableIds, kind).undoability == Undoability.Undoable, "$kind drawables")
			assertTrue(MeshChange.TransformUvs(vertexIndices, kind.editKind).undoability == Undoability.Undoable, "$kind uvs")
		}
	}
}