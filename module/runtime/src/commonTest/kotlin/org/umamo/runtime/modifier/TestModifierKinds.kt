package org.umamo.runtime.modifier

import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm

/** How many times [halveKind] bisects. */
internal val halveTimes = ModifierSetting.Whole("times", default = 1)

/** Bisects every loose edge [halveTimes] times, recording the midpoints' ends. */
internal val halveKind =
	ModifierKind(ModifierKindId("test.halve"), ModifierOwnerKind.entries.toSet(), listOf(halveTimes)) { input ->
		var mesh = input.geometry.mesh
		val ends = ArrayList<Int>()

		repeat(halveTimes.readFrom(input.settings)) {
			val edges = mesh.looseEdges.toList().chunked(2)
			val halves = edges.withIndex().flatMap { (edge, pair) -> pair.flatMap { end -> listOf(end, mesh.vertexCount + edge) } }
			val positions = mesh.localPositions.withMiddles(edges)
			ends.addAll(edges.flatten())
			mesh = DrawableMesh(positions, positions, mesh.uvs.withMiddles(edges), mesh.indices, halves.toIntArray())
		}

		ModifierResult.Modified(input.geometry.copy(mesh = mesh), ends.toIntArray())
	}

/** Appends one vertex on no edge, away from the test meshes, without recording midpoint ends. */
internal val appendKind = ModifierKind(ModifierKindId("test.append"), ModifierOwnerKind.entries.toSet()) { input -> ModifierResult.Modified(input.geometry.withVertex(x = 50f)) }

/** Returns this geometry with one vertex appended at ([x], 0) and zero deltas added to every keyform and blend shape. */
internal fun DrawableGeometry.withVertex(firstUv: Float = 0f, x: Float = 0f): DrawableGeometry {
	val added = floatArrayOf(x, 0f)

	return copy(
		mesh = DrawableMesh(mesh.positions + added, mesh.localPositions + added, mesh.uvs + floatArrayOf(firstUv, 0f), mesh.indices, mesh.looseEdges),
		geometryGrid = geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(cell.form.positionDeltas + floatArrayOf(0f, 0f))) }) },
		blendShapes = blendShapes.map { binding -> binding.copy(forms = binding.forms.map { form -> form?.let { MeshForm(form.positionDeltas + floatArrayOf(0f, 0f)) } }) },
	)
}

/** Returns this per-vertex array of pairs with the middle of each of [edges] appended. */
private fun FloatArray.withMiddles(edges: List<List<Int>>): FloatArray = this + edges.flatMap { (first, second) -> (0..1).map { axis -> (this[first * 2 + axis] + this[second * 2 + axis]) / 2f } }