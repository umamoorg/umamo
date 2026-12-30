package org.umamo.edit.mesh

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.Selection
import org.umamo.edit.SelectionOps
import org.umamo.edit.SelectionTarget
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.edit.structure.withObjectsDuplicated
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies topology-edit infrastructure and operators: delta/glue remapping, duplicate, merge, rip,
 * connect, object-mode duplication, and atomic session commits.
 */
class MeshTopologyEditsTest {
	private val paramA = ParameterId("A")

	// A unit-ish quad strip of two triangles sharing edge (1, 2).
	// v0 (0,0), v1 (2,0), v2 (0,2), v3 (2,2).
	private val stripPositions = floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 2f, 2f)
	private val stripUvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
	private val stripIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val stripMesh = DrawableMesh.withLocalEqualToCanvas(stripPositions, stripUvs, stripIndices)

	// Per-vertex deltas 10*(index+1) on x, 0 on y - distinguishable per vertex.
	private fun stripForm(): MeshDeltaForm = MeshDeltaForm(floatArrayOf(10f, 0f, 20f, 0f, 30f, 0f, 40f, 0f))

	private fun stripDrawable(id: String): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = stripMesh,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), stripForm()))),
		)

	private fun model(): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(stripDrawable("d"), stripDrawable("other")),
			rootChildren = listOf(OrgChild.Drawable(DrawableId("d")), OrgChild.Drawable(DrawableId("other"))),
			rootPartId = null,
			glues =
				listOf(
					Glue(
						meshA = DrawableId("d"),
						meshB = DrawableId("other"),
						pairs = listOf(GluePair(1, 1, 0.5f, 0.5f), GluePair(3, 3, 0.5f, 0.5f)),
					),
				),
		)

	/** withMeshTopologyEdit rebuilds keyform deltas per source kind and remaps / drops glue pairs. */
	@Test
	fun topologyEditRemapsDeltasAndGlue() {
		// New mesh: keep v0 and v1, average v2+v3 into a survivor, and add a lerp point on (0, 1).
		val newMesh =
			DrawableMesh.withLocalEqualToCanvas(
				floatArrayOf(0f, 0f, 2f, 0f, 1f, 2f, 1f, 0f),
				FloatArray(8),
				intArrayOf(0, 1, 2),
			)
		val edit =
			MeshTopologyEdit(
				newMesh,
				listOf(
					VertexSource.FromOld(0),
					VertexSource.FromOld(1),
					VertexSource.AverageOf(listOf(2, 3)),
					VertexSource.LerpOf(0, 1, 0.25f),
				),
			)
		val edited = model().withMeshTopologyEdit(DrawableId("d"), edit)
		val editedDrawable = edited.drawables.first { it.id == DrawableId("d") }
		assertSame(newMesh, editedDrawable.mesh, "the replacement mesh swaps in")
		val deltas = editedDrawable.geometryGrid!!.cells.single().form.positionDeltas
		assertEquals(10f, deltas[0], "v0 copies its delta")
		assertEquals(20f, deltas[2], "v1 copies its delta")
		assertEquals(35f, deltas[4], "the merge survivor averages v2 and v3 (30 + 40) / 2")
		assertEquals(12.5f, deltas[6], 1e-4f, "the split point lerps v0 and v1 by t = 0.25")

		// Glue: pair on old v1 remaps to new v1 (same slot); pair on old v3 collapses onto the survivor.
		val glue = edited.glues.single()
		assertEquals(listOf(1, 2), glue.pairs.map { pair -> pair.indexA }, "old v1 keeps its slot; old v3 remaps to the survivor")
		assertEquals(listOf(1, 3), glue.pairs.map { pair -> pair.indexB }, "the other mesh's indices are untouched")

		// A malformed edit (source list size mismatch) is a no-op, never a corruption.
		val malformed = MeshTopologyEdit(newMesh, listOf(VertexSource.FromOld(0)))
		assertSame(model().let { it to it.withMeshTopologyEdit(DrawableId("d"), malformed) }.let { (before, after) -> before === after }, true)
	}

	/** Weighted sources sum old deltas and carry no glue even at weight 1. */
	@Test
	fun weightedSourceSumsOldDeltasAndClaimsNothing() {
		val values = floatArrayOf(-0f, 2f, 4f, 6f, 8f, 10f)
		val remapped =
			remapPerVertex(
				values,
				listOf(VertexSource.Weighted(intArrayOf(0), floatArrayOf(1f)), VertexSource.Weighted(intArrayOf(1, 2), floatArrayOf(0.25f, 0.75f))),
				3,
			)
		assertEquals((-0f).toRawBits(), remapped[0].toRawBits(), "a lone weight of one keeps negative zero")
		assertEquals(2f, remapped[1])
		assertEquals(7f, remapped[2])
		assertEquals(9f, remapped[3])

		val newMesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 2f, 2f), FloatArray(8), intArrayOf(0, 1, 2, 1, 3, 2))
		val sources = List(4) { vertex -> VertexSource.Weighted(intArrayOf(vertex), floatArrayOf(1f)) }
		val edited = model().withMeshTopologyEdit(DrawableId("d"), MeshTopologyEdit(newMesh, sources))
		assertTrue(edited.glues.single().pairs.isEmpty(), "an interpolated vertex carries no glue, even at weight one")
	}

	/** duplicateElements appends copies of the covered vertices plus the faces it is given. */
	@Test
	fun duplicateAppendsCopiesAndFaces() {
		val result = MeshTopologyOps.duplicateElements(stripMesh, setOf(0, 1, 2), intArrayOf(0, 1, 2), intArrayOf())!!
		val mesh = result.edit.newMesh
		assertEquals(7, mesh.vertexCount, "three copies append after the four originals")
		assertEquals(3, mesh.indices.size / 3, "only the given triangle duplicates")
		assertEquals(listOf(4, 5, 6), mesh.indices.toList().subList(6, 9), "the copied face uses the copies")
		assertEquals(0f, mesh.positions[8], "copy of v0 keeps its position x")
		assertEquals(stripUvs[0], mesh.uvs[8], "copy of v0 keeps its uv")
		assertEquals(VertexSource.FromOld(0), result.edit.vertexSources[4], "the copy's deltas copy from its source")
		assertEquals(
			setOf<MeshElement>(MeshElement.Vertex(4), MeshElement.Vertex(5), MeshElement.Vertex(6)),
			result.newElements,
			"the copies are the new selection",
		)
		assertEquals(2, MeshTopologyOps.duplicateElements(stripMesh, setOf(0, 1, 2), intArrayOf(), intArrayOf())!!.edit.newMesh.triangleCount, "covering a face's corners does not copy it")
		assertNull(MeshTopologyOps.duplicateElements(stripMesh, emptySet(), intArrayOf(), intArrayOf()), "nothing covered refuses")
	}

	/** mergeVertices collapses per target, drops degenerate triangles, and keeps the survivor selected. */
	@Test
	fun mergeCollapsesPerTarget() {
		// Merge v1 and v3 (the strip's right edge) at center: survivor at (2, 1).
		val atCenter = MeshTopologyOps.mergeVertices(stripMesh, listOf(1, 3), MergeTarget.AtCenter)!!
		val centerMesh = atCenter.edit.newMesh
		assertEquals(3, centerMesh.vertexCount, "four vertices merge into three")
		val survivor = 2
		assertEquals(2f, centerMesh.positions[survivor * 2], "survivor x is the midpoint")
		assertEquals(1f, centerMesh.positions[survivor * 2 + 1], "survivor y is the midpoint")
		// Triangle (1, 3, 2) held BOTH merged vertices, so it degenerates and drops; (0, 1, 2) survives.
		assertEquals(1, centerMesh.indices.size / 3, "the triangle that held both merged vertices drops")
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(survivor)), atCenter.newElements)
		assertTrue(atCenter.edit.vertexSources[survivor] is VertexSource.AverageOf, "the survivor averages its members")

		// AtFirst keeps v1's position verbatim.
		val atFirst = MeshTopologyOps.mergeVertices(stripMesh, listOf(1, 3), MergeTarget.AtFirst)!!
		assertEquals(2f, atFirst.edit.newMesh.positions[4], "survivor x = v1.x")
		assertEquals(0f, atFirst.edit.newMesh.positions[5], "survivor y = v1.y")
		assertEquals(VertexSource.FromOld(1), atFirst.edit.vertexSources[2])

		// AtLast keeps v3's position.
		val atLast = MeshTopologyOps.mergeVertices(stripMesh, listOf(1, 3), MergeTarget.AtLast)!!
		assertEquals(2f, atLast.edit.newMesh.positions[4])
		assertEquals(2f, atLast.edit.newMesh.positions[5])

		// Merging two corners of ONE triangle degenerates it: only the other triangle survives.
		val degenerate = MeshTopologyOps.mergeVertices(stripMesh, listOf(0, 1), MergeTarget.AtCenter)!!
		assertEquals(1, degenerate.edit.newMesh.indices.size / 3, "the triangle that collapsed drops")

		assertNull(MeshTopologyOps.mergeVertices(stripMesh, listOf(1), MergeTarget.AtCenter), "one vertex refuses")
	}

	/** ripElements duplicates only vertices whose fan splits, re-pointing the marked side. */
	@Test
	fun ripSplitsFanBySidePredicate() {
		// Rip the shared edge's vertices (1, 2), marking triangle 1 as the side that takes the copies.
		val result = MeshTopologyOps.ripElements(stripMesh, setOf(1, 2)) { vertices -> 3 in vertices }!!
		val mesh = result.edit.newMesh
		assertEquals(6, mesh.vertexCount, "both shared vertices duplicate")
		// Triangle 0 keeps the originals; triangle 1 re-points at the copies.
		assertEquals(listOf(0, 1, 2), mesh.indices.toList().subList(0, 3))
		assertEquals(listOf(4, 3, 5), mesh.indices.toList().subList(3, 6), "the marked triangle uses the copies (v1 -> 4, v2 -> 5)")
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(4), MeshElement.Vertex(5)), result.newElements)

		// Every adjacent triangle marked (or none): nothing to split, refused.
		assertNull(MeshTopologyOps.ripElements(stripMesh, setOf(1, 2)) { true }, "a one-sided rip refuses")
	}

	/** connectVertices cuts the crossed shared edge at a lerped vertex and retriangulates both sides. */
	@Test
	fun connectCutsAcrossTheSharedEdge() {
		// Connect v0 (0,0) and v3 (2,2): the diagonal crosses the shared edge (1,2) at its midpoint.
		val result = MeshTopologyOps.connectVertices(stripMesh, 0, 3)!!
		val mesh = result.edit.newMesh
		assertEquals(5, mesh.vertexCount, "one crossing vertex appends")
		assertEquals(1f, mesh.positions[8], 1e-4f, "the crossing sits at the shared edge's midpoint x")
		assertEquals(1f, mesh.positions[9], 1e-4f, "and midpoint y")
		assertEquals(4, mesh.indices.size / 3, "each crossed triangle splits in two")
		val crossingSource = result.edit.vertexSources[4]
		assertTrue(crossingSource is VertexSource.LerpOf && absDiff(crossingSource.fraction, 0.5f) < 1e-4f, "the crossing lerps at t = 0.5")
		assertTrue(MeshElement.Vertex(4) in result.newElements, "the cut path is selected")

		// Already-connected vertices (an existing edge) refuse.
		assertNull(MeshTopologyOps.connectVertices(stripMesh, 1, 2), "an existing edge refuses")
		assertNull(MeshTopologyOps.connectVertices(stripMesh, 0, 0), "a self-connect refuses")
	}

	/**
	 * Separate local positions follow the same [VertexSource] remapping as deltas, while shared
	 * position arrays remain aliased.
	 */
	@Test
	fun theOpsCarryASeparateBaseThroughTheVertexSources() {
		val local = floatArrayOf(0.1f, 0.1f, 0.3f, 0.1f, 0.1f, 0.3f, 0.3f, 0.3f)
		val splitMesh = DrawableMesh(positions = stripPositions, localPositions = local, uvs = stripUvs, indices = stripIndices)

		val merged = MeshTopologyOps.mergeVertices(splitMesh, listOf(1, 3), MergeTarget.AtCenter)!!.edit.newMesh
		assertEquals(listOf(0.1f, 0.1f, 0.1f, 0.3f), merged.localPositions.toList().subList(0, 4), "the kept vertices keep their base")
		assertEquals(0.3f, merged.localPositions[4], 1e-6f, "the survivor's base averages its members' x")
		assertEquals(0.2f, merged.localPositions[5], 1e-6f, "and y")
		assertEquals(2f, merged.positions[4], "the canvas survivor is the op's own")

		val connected = MeshTopologyOps.connectVertices(splitMesh, 0, 3)!!.edit.newMesh
		assertEquals(0.2f, connected.localPositions[8], 1e-6f, "the crossing's base lerps the cut edge's x")
		assertEquals(0.2f, connected.localPositions[9], 1e-6f, "and y")

		val duplicated = MeshTopologyOps.duplicateElements(splitMesh, setOf(0), intArrayOf(), intArrayOf())!!.edit.newMesh
		assertEquals(listOf(0.1f, 0.1f), duplicated.localPositions.toList().subList(8, 10), "the copy takes its source's base")

		val shared = MeshTopologyOps.duplicateElements(stripMesh, setOf(0), intArrayOf(), intArrayOf())!!.edit.newMesh
		assertSame(shared.positions, shared.localPositions, "a shared mesh stays one array")
	}

	/** The default form is renumbered as the base is, through the same [VertexSource]s, and shares its array where it did before. */
	@Test
	fun theOpsCarryTheDefaultFormThroughTheVertexSources() {
		val original = floatArrayOf(0.1f, 0.1f, 0.3f, 0.1f, 0.1f, 0.3f, 0.3f, 0.3f)
		val reshaped = DrawableMesh(stripPositions, stripPositions, stripUvs, stripIndices, defaultPositions = original)
		val untouched = DrawableMesh(stripPositions, original, stripUvs, stripIndices)
		val ops =
			listOf<Pair<String, (DrawableMesh) -> DrawableMesh>>(
				"merge" to { mesh -> MeshTopologyOps.mergeVertices(mesh, listOf(1, 3), MergeTarget.AtCenter)!!.edit.newMesh },
				"connect" to { mesh -> MeshTopologyOps.connectVertices(mesh, 0, 3)!!.edit.newMesh },
				"duplicate" to { mesh -> MeshTopologyOps.duplicateElements(mesh, setOf(0), intArrayOf(), intArrayOf())!!.edit.newMesh },
			)

		for ((name, op) in ops) {
			val expected = op(untouched)

			assertContentEquals(expected.localPositions, op(reshaped).defaultPositions, "$name puts it where it puts a base of the same shape")
			assertSame(expected.localPositions, expected.defaultPositions, "$name leaves an untouched mesh one array")
		}
	}

	/** Duplicates drawable [id] and returns the updated model with the copy's id. */
	private fun duplicated(model: PuppetModel, id: DrawableId): Pair<PuppetModel, DrawableId> {
		val duplicated = model.withObjectsDuplicated(listOf(SelectionTarget.Drawable(id)))!!

		return duplicated.model to duplicated.drawableCopies.getValue(id)
	}

	/** Duplicating a copy increments the base id and name suffix instead of chaining suffixes. */
	@Test
	fun aCopyOfACopyCountsUp() {
		val (once, firstCopy) = duplicated(model(), DrawableId("d"))
		val (twice, secondCopy) = duplicated(once, firstCopy)
		val (thrice, thirdCopy) = duplicated(twice, DrawableId("d"))

		assertEquals(DrawableId("d_002"), secondCopy, "the copy of d_001 is d_002, not d_001_001")
		assertEquals("d.002", twice.drawables.first { drawable -> drawable.id == secondCopy }.name, "and its name counts up too, with the \".\" an id cannot hold")
		assertEquals(DrawableId("d_003"), thirdCopy, "another copy of the source takes the next free number")
		assertEquals(5, thrice.drawables.size)
	}

	/** Verifies Object-mode duplicate creates a unique _001 id, inserts after the source in the org tree, and drops glue to uncopied meshes. */
	@Test
	fun aDuplicatedDrawableGoesRightAfterItsSource() {
		val (edited, copyId) = duplicated(model(), DrawableId("d"))
		assertEquals(DrawableId("d_001"), copyId)
		assertEquals(3, edited.drawables.size)
		assertEquals(
			listOf<OrgChild>(OrgChild.Drawable(DrawableId("d")), OrgChild.Drawable(copyId), OrgChild.Drawable(DrawableId("other"))),
			edited.rootChildren,
			"the copy sits immediately after its source",
		)
		val copy = edited.drawables.first { it.id == copyId }
		val source = edited.drawables.first { it.id == DrawableId("d") }
		assertTrue(copy.mesh!!.positions !== source.mesh!!.positions, "positions are a fresh array")
		assertSame(source.mesh!!.uvs, copy.mesh!!.uvs, "uvs share by reference (COW)")
		assertTrue(edited.glues.single().meshA != copyId && edited.glues.single().meshB != copyId, "the copy joins no glue")
		assertEquals(DrawableId("d"), copy.textureSourceId, "the copy resolves its atlas binding through its source")

		// A second duplicate of the same source lands at _002.
		val (again, secondId) = duplicated(edited, DrawableId("d"))
		assertEquals(DrawableId("d_002"), secondId)
		assertEquals(4, again.drawables.size)

		// Duplicating the COPY still binds the texture through the ORIGINAL (the id the atlas map knows).
		val (chained, chainedId) = duplicated(again, copyId)
		val chainedCopy = chained.drawables.first { it.id == chainedId }
		assertEquals(DrawableId("d"), chainedCopy.textureSourceId, "a copy of a copy inherits the original's atlas binding")
	}

	/** The session commits a topology edit and its result selection as ONE undo step. */
	@Test
	fun sessionCommitsTopologyAtomically() {
		val session = EditorSession(model())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(
			MeshSelectionOps.add(MeshSelectionOps.add(session.meshSelection.value, DrawableId("d"), MeshElement.Vertex(0)), DrawableId("d"), MeshElement.Vertex(1)),
		)

		val stepsBefore = session.historyView.value.steps.size
		session.duplicateSelectedElements()
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "duplicate is one undo step")
		assertEquals(6, session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!.vertexCount, "two copies appended")
		assertEquals(
			setOf<MeshElement>(MeshElement.Vertex(4), MeshElement.Vertex(5)),
			session.meshSelection.value.elementsOf(DrawableId("d")),
			"the copies are selected",
		)
		assertTrue(session.dirty.value, "a topology edit dirties the document")

		session.undo()
		assertEquals(4, session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!.vertexCount, "undo restores the topology")
		assertEquals(
			setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)),
			session.meshSelection.value.elementsOf(DrawableId("d")),
			"undo restores the selection the edit replaced - never torn from the topology",
		)
	}

	/** Face-mode duplicate preserves face mode and selects the new face. */
	@Test
	fun faceModeDuplicateKeepsFaceMode() {
		val session = EditorSession(model())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Face)
		session.setMeshSelection(MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Face(0)))

		session.duplicateSelectedElements()

		// Face 0's three vertices copied to 4..6 plus one new triangle appended at index 2.
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode, "duplicate never switches the select mode")
		assertEquals(
			setOf<MeshElement>(MeshElement.Face(2)),
			session.meshSelection.value.elementsOf(DrawableId("d")),
			"the copied face is selected in face mode",
		)
		assertEquals(
			ActiveMeshElement(ElementOwner.Drawable(DrawableId("d")), MeshElement.Face(2)),
			session.meshSelection.value.activeElement,
			"the copied face becomes active",
		)
	}

	/** An edge-mode duplicate covering a whole face keeps edge mode with the copied edges selected. */
	@Test
	fun edgeModeDuplicateKeepsEdgeMode() {
		val session = EditorSession(model())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Edge)
		// All three edges of face 0, so the whole triangle duplicates.
		var withEdges = MeshSelectionOps.replace(session.meshSelection.value, DrawableId("d"), MeshElement.Edge(0, 1))
		withEdges = MeshSelectionOps.add(withEdges, DrawableId("d"), MeshElement.Edge(1, 2))
		withEdges = MeshSelectionOps.add(withEdges, DrawableId("d"), MeshElement.Edge(0, 2))
		session.setMeshSelection(withEdges)

		session.duplicateSelectedElements()

		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode, "duplicate never switches the select mode")
		assertEquals(
			setOf<MeshElement>(MeshElement.Edge(4, 5), MeshElement.Edge(5, 6), MeshElement.Edge(4, 6)),
			session.meshSelection.value.elementsOf(DrawableId("d")),
			"the copied triangle's edges are selected in edge mode",
		)
		assertEquals(emptyList(), session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!.looseEdges.toList(), "they are the copied triangle's sides")
	}

	/** One edge duplicates as a loose edge whether selected directly or by its endpoints. */
	@Test
	fun oneEdgeDuplicatesAsALooseEdge() {
		for ((selectMode, selected, copied) in listOf(
			Triple(MeshSelectMode.Edge, setOf<MeshElement>(MeshElement.Edge(0, 1)), setOf<MeshElement>(MeshElement.Edge(4, 5))),
			Triple(MeshSelectMode.Vertex, setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), setOf<MeshElement>(MeshElement.Vertex(4), MeshElement.Vertex(5))),
		)) {
			val session = editingD(selectMode, *selected.toTypedArray())

			assertTrue(session.duplicateSelectedElements())

			val mesh = session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!
			assertEquals(listOf(4, 5), mesh.looseEdges.toList(), "in $selectMode mode")
			assertEquals(stripIndices.toList(), mesh.indices.toList())
			assertEquals(selectMode, session.meshSelection.value.selectMode)
			assertEquals(copied, session.meshSelection.value.elementsOf(DrawableId("d")))
		}
	}

	/** Two vertices with no edge between them are copied without one. */
	@Test
	fun verticesApartDuplicateWithoutAnEdge() {
		val session = editingD(MeshSelectMode.Vertex, MeshElement.Vertex(0), MeshElement.Vertex(3))

		assertTrue(session.duplicateSelectedElements())

		assertEquals(emptyList(), session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!.looseEdges.toList())
	}

	/** Two edges covering a triangle's corners do not select or duplicate the face. */
	@Test
	fun twoEdgesOfATriangleDuplicateWithoutItsFace() {
		val session = editingD(MeshSelectMode.Edge, MeshElement.Edge(0, 1), MeshElement.Edge(1, 2))

		assertTrue(session.duplicateSelectedElements())

		val mesh = session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!
		assertEquals(7, mesh.vertexCount)
		assertEquals(stripIndices.toList(), mesh.indices.toList(), "the faces are the ones the mesh had")
		assertEquals(listOf(4, 5, 5, 6), mesh.looseEdges.toList())
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Edge(4, 5), MeshElement.Edge(5, 6)), session.meshSelection.value.elementsOf(DrawableId("d")))
	}

	/** A face surrounded by selected neighbors is not duplicated. */
	@Test
	fun aFaceBetweenSelectedOnesIsNotDuplicated() {
		// Triangle 0 shares an edge with each of the other three.
		val ringed = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 1f, -2f, 2f, 2f, -2f, 1f), FloatArray(12), intArrayOf(0, 1, 2, 1, 0, 3, 2, 1, 4, 0, 2, 5))
		val model = model().let { model -> model.copy(drawables = model.drawables.map { drawable -> drawable.copy(mesh = ringed, geometryGrid = null) }) }
		val session = editingD(MeshSelectMode.Face, MeshElement.Face(1), MeshElement.Face(2), MeshElement.Face(3), model = model)

		assertTrue(session.duplicateSelectedElements())

		val mesh = session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!
		assertEquals(listOf(7, 6, 9, 8, 7, 10, 6, 8, 11), mesh.indices.toList().drop(12), "the three selected faces, in their own order and winding")
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Face(4), MeshElement.Face(5), MeshElement.Face(6)), session.meshSelection.value.elementsOf(DrawableId("d")))
	}

	/** A whole face plus an attached edge duplicates the face and appends the edge as loose. */
	@Test
	fun aFaceAndAnEdgeBesideItAreBothDuplicated() {
		val session = editingD(MeshSelectMode.Edge, MeshElement.Edge(0, 1), MeshElement.Edge(1, 2), MeshElement.Edge(0, 2), MeshElement.Edge(1, 3))

		assertTrue(session.duplicateSelectedElements())

		val mesh = session.model.value.drawables.first { it.id == DrawableId("d") }.mesh!!
		assertEquals(3, mesh.triangleCount, "the one whole face is copied")
		assertEquals(listOf(5, 7), mesh.looseEdges.toList())
		assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Edge(4, 5), MeshElement.Edge(5, 6), MeshElement.Edge(4, 6), MeshElement.Edge(5, 7)), session.meshSelection.value.elementsOf(DrawableId("d")))
	}

	/** Returns an Edit session on drawable "d" with [elements] selected in [selectMode]. */
	private fun editingD(selectMode: MeshSelectMode, vararg elements: MeshElement, model: PuppetModel = model()): EditorSession {
		val session = EditorSession(model)
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(selectMode)
		session.setMeshSelection(elements.fold(session.meshSelection.value) { selection, element -> MeshSelectionOps.add(selection, DrawableId("d"), element) })

		return session
	}

	/** Object-mode duplicateSelectedObjects selects the copies as one undo step. */
	@Test
	fun sessionDuplicatesDrawablesAndSelectsCopies() {
		val session = EditorSession(model())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))

		val stepsBefore = session.historyView.value.steps.size
		val copies = session.duplicateSelectedObjects()
		assertEquals(listOf<SelectionTarget>(SelectionTarget.Drawable(DrawableId("d_001"))), copies)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals(
			setOf<SelectionTarget>(SelectionTarget.Drawable(DrawableId("d_001"))),
			session.selection.value.targets,
			"the copies become the selection",
		)

		session.undo()
		assertEquals(2, session.model.value.drawables.size, "undo removes the copy")
		assertEquals(
			setOf<SelectionTarget>(SelectionTarget.Drawable(DrawableId("d"))),
			session.selection.value.targets,
			"undo restores the prior selection",
		)
	}

	/** Duplication leaves the copy active, making it the remembered drawable for Edit mode. */
	@Test
	fun duplicatedCopyBecomesTheRememberedDrawable() {
		val session = EditorSession(model())
		session.setSelection(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("d"))))
		session.duplicateSelectedObjects()

		// Deselect, then enter Edit mode: the seed falls back to the remembered drawable.
		session.setSelection(Selection())
		session.setMode(EditorMode.Edit)
		assertEquals(DrawableId("d_001"), session.meshSelection.value.activeDrawableId, "Edit mode opens on the copy, not its source")
	}

	private fun absDiff(left: Float, right: Float): Float = if (left > right) left - right else right - left

	/** Mismatched source-list lengths are rejected before constructing a mesh. */
	@Test
	fun editedMeshRefusesASourcePerVertexMismatch() {
		val mesh = DrawableMesh(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(0.1f, 0.1f, 0.2f, 0.1f, 0.1f, 0.2f), FloatArray(6), intArrayOf(0, 1, 2))
		val sources = listOf(VertexSource.FromOld(0), VertexSource.FromOld(1))
		assertNull(editedMesh(mesh, FloatArray(6), FloatArray(6), intArrayOf(0, 1, 2), IntArray(0), sources), "three vertices over two sources")
		val fitted = editedMesh(mesh, FloatArray(4), FloatArray(4), intArrayOf(0, 1, 1), IntArray(0), sources)
		assertEquals(listOf(0.1f, 0.1f, 0.2f, 0.1f), fitted!!.localPositions.toList(), "a fitted source list carries the base")
	}
}