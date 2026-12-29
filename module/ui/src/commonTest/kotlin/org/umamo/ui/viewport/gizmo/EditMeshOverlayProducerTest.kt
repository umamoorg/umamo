package org.umamo.ui.viewport.gizmo

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.EditorMode
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.VertexGroupState
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlayMesh
import org.umamo.render.puppet.MeshOverlaySelectMode
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.OVERLAY_WEIGHT_UNHELD
import org.umamo.render.puppet.overlayFlagIsWarning
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.ui.viewport.drawableOwnerId
import org.umamo.ui.viewport.viewport2d.RIG_HIDDEN
import org.umamo.ui.viewport.viewport2d.RIG_LOWER_BONE
import org.umamo.ui.viewport.viewport2d.RIG_OTHER
import org.umamo.ui.viewport.viewport2d.RIG_QUAD
import org.umamo.ui.viewport.viewport2d.RIG_UPPER_BONE
import org.umamo.ui.viewport.viewport2d.gizmoRigModel
import org.umamo.ui.viewport.viewport2d.skinnedGizmoRigModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins the Edit overlay's derive: which meshes it lists, the flags each select mode lights (the same
 * derive-up and flush-down rules the selection uses), that flag 2 and the active ordinal always agree
 * (the renderer draws a flag-2 primitive only through the ordinal), that elements outside a mesh drop
 * rather than throw, and what it keeps by identity from one call to the next - which is what spares the
 * renderer its uploads.
 *
 * The rig's quad is two triangles, 0-1-2 and 0-2-3, so its edges in first-encounter order are (0,1),
 * (1,2), (0,2), (2,3), (0,3); edges are read here through [flagOf] rather than by ordinal, so these pins
 * stand whatever order the edge list takes.
 */
class EditMeshOverlayProducerTest {
	private val sizes = MeshOverlaySizes(3.5f, 1f, 2.5f)

	@Test
	fun outsideEditModeThereIsNoOverlay() {
		assertNull(EditMeshOverlayProducer().produce(EditorMode.Object, MeshSelection.editingDrawables(listOf(RIG_QUAD)), gizmoRigModel(), sizes))
	}

	@Test
	fun anEmptySelectionListsEverySessionMeshWithEmptyFlags() {
		val overlay = assertNotNull(produce(MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_OTHER))))
		assertEquals(listOf(RIG_QUAD, RIG_OTHER), overlay.meshes.map { mesh -> mesh.drawableOwnerId }, "every session mesh, in the session's order")
		assertEquals(MeshOverlaySelectMode.Vertex, overlay.selectMode)

		for (mesh in overlay.meshes) {
			assertTrue(mesh.vertexFlags.isEmpty() && mesh.edgeFlags.isEmpty() && mesh.faceFlags.isEmpty(), "${mesh.drawableOwnerId} has no flags")
			assertNull(mesh.activeVertex ?: mesh.activeEdge ?: mesh.activeFace, "${mesh.drawableOwnerId} has no active element")
		}

		assertEquals(5, overlay.meshes.first().edgeCount, "the quad's five unique edges")
	}

	/** A surface showing only some session meshes narrows the list to them, still in the session's order. */
	@Test
	fun shownIdsRestrictTheEntries() {
		val producer = EditMeshOverlayProducer()
		val selection = MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_OTHER))

		val narrowed = assertNotNull(producer.produce(EditorMode.Edit, selection, gizmoRigModel(), sizes, shownIds = setOf(RIG_OTHER)))
		assertEquals(listOf(RIG_OTHER), narrowed.meshes.map { mesh -> mesh.drawableOwnerId }, "only the shown session mesh")
		assertNull(producer.produce(EditorMode.Edit, selection, gizmoRigModel(), sizes, shownIds = emptySet()), "a surface showing none of them shows no overlay")
		val unnarrowed = assertNotNull(producer.produce(EditorMode.Edit, selection, gizmoRigModel(), sizes, shownIds = null))
		assertEquals(listOf(RIG_QUAD, RIG_OTHER), unnarrowed.meshes.map { mesh -> mesh.drawableOwnerId }, "no shown set lists every session mesh")
	}

	@Test
	fun anUnprojectableSessionMeshIsListedForTheRendererToSkip() {
		val overlay = assertNotNull(produce(MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_HIDDEN))))
		assertEquals(listOf(RIG_QUAD, RIG_HIDDEN), overlay.meshes.map { mesh -> mesh.drawableOwnerId }, "the renderer, not the derive, skips what it cannot pose")
	}

	@Test
	fun vertexModeFlagsTheSelectionAndDerivesEdgesAndFaces() {
		val quad = quadEntry(selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2))))
		assertEquals(listOf(1, 1, 2, 0), quad.vertexFlags.map { flag -> flag.toInt() }, "the selected vertices, the last one active")
		assertEquals(2, quad.activeVertex)
		assertEquals(1, flagOf(quad, 0, 1), "an edge with both endpoints selected")
		assertEquals(1, flagOf(quad, 1, 2))
		assertEquals(1, flagOf(quad, 0, 2))
		assertEquals(0, flagOf(quad, 2, 3), "an edge with one endpoint selected")
		assertEquals(0, flagOf(quad, 0, 3))
		assertEquals(listOf(1, 0), quad.faceFlags.map { flag -> flag.toInt() }, "the face whose three vertices are all selected")
	}

	@Test
	fun edgeModeFlagsTheEdgesAndTheFacesTheyClose() {
		val quad =
			quadEntry(
				selectionOf(
					MeshSelectMode.Edge,
					listOf(MeshElement.Edge.of(0, 1), MeshElement.Edge.of(1, 2), MeshElement.Edge.of(0, 2)),
				),
			)
		assertEquals(1, flagOf(quad, 0, 1))
		assertEquals(1, flagOf(quad, 1, 2))
		assertEquals(2, flagOf(quad, 0, 2), "the last edge is the active one")
		assertEquals(0, flagOf(quad, 2, 3))
		assertEquals(0, flagOf(quad, 0, 3))
		assertEquals(listOf(1, 0), quad.faceFlags.map { flag -> flag.toInt() }, "the face its three edges close")
		assertTrue(quad.vertexFlags.all { flag -> flag.toInt() == 0 }, "no vertex lights in Edge mode")
	}

	@Test
	fun faceModeFlagsTheFacesAndFlushesTheirEdges() {
		val quad = quadEntry(selectionOf(MeshSelectMode.Face, listOf(MeshElement.Face(1))))
		assertEquals(listOf(0, 2), quad.faceFlags.map { flag -> flag.toInt() }, "the selected face, active")
		assertEquals(1, quad.activeFace)
		assertEquals(1, flagOf(quad, 0, 2), "the face's own edges light")
		assertEquals(1, flagOf(quad, 2, 3))
		assertEquals(1, flagOf(quad, 0, 3))
		assertEquals(0, flagOf(quad, 0, 1), "the other face's edges do not")
		assertEquals(0, flagOf(quad, 1, 2))
	}

	@Test
	fun flagTwoAndTheActiveOrdinalAlwaysAgree() {
		val selections =
			listOf(
				selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(3), MeshElement.Vertex(1))),
				selectionOf(MeshSelectMode.Edge, listOf(MeshElement.Edge.of(2, 3), MeshElement.Edge.of(0, 3))),
				selectionOf(MeshSelectMode.Face, listOf(MeshElement.Face(0), MeshElement.Face(1))),
			)

		for (selection in selections) {
			val quad = quadEntry(selection)
			assertEquals(listOfNotNull(quad.activeVertex), activePositions(quad.vertexFlags), "vertices in ${selection.selectMode} mode")
			assertEquals(listOfNotNull(quad.activeEdge), activePositions(quad.edgeFlags), "edges in ${selection.selectMode} mode")
			assertEquals(listOfNotNull(quad.activeFace), activePositions(quad.faceFlags), "faces in ${selection.selectMode} mode")
			assertEquals(1, listOfNotNull(quad.activeVertex, quad.activeEdge, quad.activeFace).size, "one active element, in the mode's own domain")
		}
	}

	@Test
	fun anElementOutsideTheMeshIsDroppedAndAnOutOfRangeActiveIsNull() {
		val vertexQuad = quadEntry(selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(1), MeshElement.Vertex(9))))
		assertEquals(listOf(0, 1, 0, 0), vertexQuad.vertexFlags.map { flag -> flag.toInt() }, "vertex 9 is not the quad's")
		assertNull(vertexQuad.activeVertex, "an active vertex the quad lacks is no active vertex")

		val edgeQuad = quadEntry(selectionOf(MeshSelectMode.Edge, listOf(MeshElement.Edge.of(1, 3))))
		assertTrue(edgeQuad.edgeFlags.all { flag -> flag.toInt() == 0 }, "(1, 3) is not one of the quad's edges")
		assertNull(edgeQuad.activeEdge)

		val faceQuad = quadEntry(selectionOf(MeshSelectMode.Face, listOf(MeshElement.Face(5))))
		assertTrue(faceQuad.faceFlags.all { flag -> flag.toInt() == 0 }, "triangle 5 is not the quad's")
		assertNull(faceQuad.activeFace)
	}

	@Test
	fun aMalformedMeshIsLeftOutRatherThanThrown() {
		val broken = withQuadMesh(gizmoRigModel()) { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 1, 7, 0, 2, 3)) }
		val producer = EditMeshOverlayProducer()
		assertNull(producer.produce(EditorMode.Edit, MeshSelection.editingDrawables(listOf(RIG_QUAD)), broken, sizes), "the only session mesh is left out")
		val overlay = assertNotNull(producer.produce(EditorMode.Edit, MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_OTHER)), broken, sizes))
		assertEquals(listOf(RIG_OTHER), overlay.meshes.map { mesh -> mesh.drawableOwnerId }, "the well-formed mesh stays")
	}

	@Test
	fun anUnchangedInputReturnsTheSameOverlay() {
		val producer = EditMeshOverlayProducer()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val model = gizmoRigModel()
		val first = producer.produce(EditorMode.Edit, selection, model, MeshOverlaySizes(3.5f, 1f, 2.5f))
		val second = producer.produce(EditorMode.Edit, selection, model, MeshOverlaySizes(3.5f, 1f, 2.5f))
		assertSame(first, second, "equal sizes and the same selection and model hand back the same overlay")
	}

	@Test
	fun aPositionsOnlyModelKeepsEveryMesh() {
		val producer = EditMeshOverlayProducer()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val model = gizmoRigModel()
		val before = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes))
		val moved = withQuadMesh(model) { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions.map { coordinate -> coordinate + 5f }.toFloatArray(), mesh.uvs, mesh.indices) }
		val after = producer.produce(EditorMode.Edit, selection, moved, sizes)
		assertSame(before, after, "a Grab's commit moves positions only, which the overlay does not carry")
	}

	@Test
	fun aSelectionChangeOnOneMeshKeepsTheOtherMeshes() {
		val producer = EditMeshOverlayProducer()
		val model = gizmoRigModel()
		// The quad's vertex goes in last, so the active element stays on the quad through the change below and
		// the other mesh is untouched in every respect.
		val seeded =
			MeshSelectionOps.add(
				MeshSelectionOps.add(MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_OTHER)), RIG_OTHER, MeshElement.Vertex(1)),
				RIG_QUAD,
				MeshElement.Vertex(0),
			)
		val before = assertNotNull(producer.produce(EditorMode.Edit, seeded, model, sizes))
		val after = assertNotNull(producer.produce(EditorMode.Edit, MeshSelectionOps.add(seeded, RIG_QUAD, MeshElement.Vertex(2)), model, sizes))
		assertNotSame(before, after, "a selection change is a new overlay")
		assertSame(before.meshes[1], after.meshes[1], "the untouched mesh keeps its entry, flags and all")
		assertNotSame(before.meshes[0], after.meshes[0], "the touched mesh is rebuilt")
		assertSame(before.meshes[0].edgeEndpoints, after.meshes[0].edgeEndpoints, "over the same edge list")
	}

	@Test
	fun aTopologyChangeRebuildsOnlyThatMeshsEdges() {
		val producer = EditMeshOverlayProducer()
		val model = gizmoRigModel()
		val selection = MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_OTHER))
		val before = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes))
		val flipped = withQuadMesh(model) { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 1, 3, 1, 2, 3)) }
		val after = assertNotNull(producer.produce(EditorMode.Edit, selection, flipped, sizes))
		assertNotSame(before.meshes[0].edgeEndpoints, after.meshes[0].edgeEndpoints, "the re-triangulated quad gets a new edge list")
		assertTrue(flagOf(after.meshes[0], 1, 3) >= 0, "with the new diagonal")
		assertSame(before.meshes[1], after.meshes[1], "the other mesh keeps its entry")
	}

	/** An edge added between vertices the mesh already had leaves its triangle list as it was, and is still drawn and selected. */
	@Test
	fun aLooseEdgeAddedIsInTheCage() {
		val producer = EditMeshOverlayProducer()
		val model = gizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Edge, listOf(MeshElement.Edge.of(1, 3)))
		val before = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes)).meshes.first()
		val edged = withQuadMesh(model) { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, intArrayOf(1, 3)) }
		val after = assertNotNull(producer.produce(EditorMode.Edit, selection, edged, sizes)).meshes.first()

		assertEquals(before.edgeCount + 1, after.edgeCount)
		assertEquals(2, flagOf(after, 1, 3), "the selected edge, active")
	}

	/** A mesh of edges alone has a wireframe, and one whose edge names a vertex it lacks is left out like any malformed mesh. */
	@Test
	fun aMeshOfLooseEdgesAloneHasAWireframe() {
		val model = gizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))

		/** The quad's object wireframe with its triangles gone and the given edges in their place. */
		fun wireframeWith(vararg looseEdges: Int): MeshOverlay? {
			val edgesAlone = withQuadMesh(model) { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, IntArray(0), looseEdges) }

			return EditMeshOverlayProducer().produce(EditorMode.Object, selection, edgesAlone, sizes, wireframeOver = setOf(RIG_QUAD))
		}

		assertEquals(2, assertNotNull(wireframeWith(0, 1, 1, 2)).meshes.single().edgeCount)
		assertNull(wireframeWith(), "nothing to draw")
		assertNull(wireframeWith(0, 9))
	}

	/** In Edit mode the shown drawables outside the session join ahead of the cage as plain wireframes; the session mesh is the cage alone. */
	@Test
	fun theWireframeOfWhatIsOutsideTheEditGoesAheadOfTheCage() {
		val overlay = assertNotNull(produce(selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0))), wireframeOver = setOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN)))

		assertEquals(MeshOverlayKind.Edit, overlay.kind)
		assertEquals(listOf(RIG_OTHER, RIG_HIDDEN, RIG_QUAD), overlay.meshes.map { mesh -> mesh.drawableOwnerId })
		assertEquals(listOf(true, true, false), overlay.meshes.map { mesh -> mesh.style == MeshStyle.Wireframe })
		val other = overlay.meshes.first()
		assertTrue(other.vertexFlags.isEmpty() && other.edgeFlags.isEmpty() && other.faceFlags.isEmpty(), "a wireframe entry carries no flags")
		assertEquals(3, other.edgeCount, "and the triangle's three edges")
		assertEquals(2, overlay.meshes.last().vertexFlags[0].toInt(), "the cage keeps its flags")
	}

	/** Outside Edit mode the wireframe set gives an object wireframe over its meshed drawables in model order, and nothing without one. */
	@Test
	fun outsideEditModeTheWireframeSetGivesAnObjectWireframe() {
		val producer = EditMeshOverlayProducer()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		assertNull(producer.produce(EditorMode.Object, selection, gizmoRigModel(), sizes), "no wireframe set, no overlay")

		val overlay = assertNotNull(producer.produce(EditorMode.Object, selection, gizmoRigModel(), sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN)))

		assertEquals(MeshOverlayKind.ObjectWireframe, overlay.kind)
		assertEquals(listOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN), overlay.meshes.map { mesh -> mesh.drawableOwnerId })
		assertTrue(overlay.meshes.all { mesh -> mesh.style == MeshStyle.Wireframe && mesh.vertexFlags.isEmpty() })
		assertNull(producer.produce(EditorMode.Object, selection, gizmoRigModel(), sizes, wireframeOver = setOf(DrawableId("absent"))), "a set naming nothing meshed gives nothing")
	}

	/** The wireframe comes back as the same instance while its set and topologies stand, and as a new one over kept entries when the set grows. */
	@Test
	fun anUnchangedWireframeSetReturnsTheSameOverlay() {
		val producer = EditMeshOverlayProducer()
		val model = gizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val first = assertNotNull(producer.produce(EditorMode.Object, selection, model, sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER)))

		assertSame(first, producer.produce(EditorMode.Object, selection, model, sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER)))
		val widened = assertNotNull(producer.produce(EditorMode.Object, selection, model, sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN)))
		assertNotSame(first, widened)
		assertSame(first.meshes[0], widened.meshes[0], "the entries it kept are the same instances")
		assertSame(first.meshes[1], widened.meshes[1])
	}

	/** A cage derive between two wireframe derives keeps every topology, so the wireframe entries come back as the same instances. */
	@Test
	fun anEditDeriveBetweenTwoWireframeDerivesKeepsTheEntries() {
		val producer = EditMeshOverlayProducer()
		val model = gizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val before = assertNotNull(producer.produce(EditorMode.Object, selection, model, sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER)))

		val cage = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER)))
		assertEquals(listOf(RIG_OTHER, RIG_QUAD), cage.meshes.map { mesh -> mesh.drawableOwnerId })
		assertSame(before.meshes[1], cage.meshes[0], "the other's wireframe entry is the one the object wireframe used")
		val after = assertNotNull(producer.produce(EditorMode.Object, selection, model, sizes, wireframeOver = setOf(RIG_QUAD, RIG_OTHER)))

		assertEquals(MeshOverlayKind.ObjectWireframe, after.kind)
		assertSame(before.meshes[0], after.meshes[0], "the quad's entry survived the cage derive")
		assertSame(before.meshes[1], after.meshes[1], "and so did the other's")
	}

	/** Each session mesh carries its own active group's weights, the first group's before one is chosen, and none without the group states. */
	@Test
	fun eachSessionMeshCarriesItsActiveGroupsWeights() {
		val producer = EditMeshOverlayProducer()
		val model = skinnedGizmoRigModel()
		val selection = MeshSelection.editingDrawables(listOf(RIG_QUAD, RIG_OTHER))

		val chosen = mapOf(RIG_QUAD to VertexGroupState(active = VertexGroupRef.OfDeformer(RIG_LOWER_BONE)))
		val overlay = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = chosen))
		assertEquals(listOf(0f, 0.25f, 1f, OVERLAY_WEIGHT_UNHELD), overlay.meshes[0].vertexWeights?.toList(), "the chosen group's")
		assertEquals(List(3) { OVERLAY_WEIGHT_UNHELD }, overlay.meshes[1].vertexWeights?.toList(), "and a mesh with no group is held by none")

		val unchosen = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = emptyMap()))
		assertEquals(listOf(1f, 0.5f, 0f, OVERLAY_WEIGHT_UNHELD), unchosen.meshes[0].vertexWeights?.toList(), "the first group's before one is chosen")

		val plain = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes))
		assertTrue(plain.meshes.all { mesh -> mesh.vertexWeights == null }, "no group states, no weights")
	}

	/** The weights are the cage's alone: a mesh outside the edit carries none, and neither does an object wireframe. */
	@Test
	fun onlyTheCageCarriesWeights() {
		val producer = EditMeshOverlayProducer()
		val model = skinnedGizmoRigModel()
		val everyMesh = setOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN)

		val outside = assertNotNull(producer.produce(EditorMode.Edit, MeshSelection.editingDrawables(listOf(RIG_OTHER)), model, sizes, wireframeOver = everyMesh, vertexGroups = emptyMap()))
		assertEquals(listOf(RIG_QUAD, RIG_HIDDEN, RIG_OTHER), outside.meshes.map { mesh -> mesh.drawableOwnerId })
		assertEquals(listOf(false, false, true), outside.meshes.map { mesh -> mesh.vertexWeights != null })

		val wireframe = assertNotNull(producer.produce(EditorMode.Object, MeshSelection.editingDrawables(listOf(RIG_QUAD)), model, sizes, wireframeOver = everyMesh, vertexGroups = emptyMap()))
		assertTrue(wireframe.meshes.all { mesh -> mesh.vertexWeights == null })
	}

	/**
	 * Buffers compared by identity by the renderer keep their instances when unchanged: the overlay for equal input
	 * or a position-only move, the weights across a selection change, and the flags across a weight change.
	 */
	@Test
	fun theWeightsAndTheFlagsAreKeptApart() {
		val producer = EditMeshOverlayProducer()
		val model = skinnedGizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val first = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = emptyMap()))
		assertSame(first, producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = emptyMap()), "unchanged input")

		val moved =
			withQuadSkin(model) { skin -> SkinBinding(skin.influences.map { influence -> influence.copy(restPositions = FloatArray(influence.restPositions.size) { coordinate -> influence.restPositions[coordinate] + 5f }) }) }
		assertSame(first, producer.produce(EditorMode.Edit, selection, moved, sizes, vertexGroups = emptyMap()), "a move keeps every weight")

		val reselected = assertNotNull(producer.produce(EditorMode.Edit, selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(2))), moved, sizes, vertexGroups = emptyMap()))
		assertNotSame(first.meshes.single().vertexFlags, reselected.meshes.single().vertexFlags)
		assertSame(first.meshes.single().vertexWeights, reselected.meshes.single().vertexWeights, "a selection change keeps the weights")

		val lower = mapOf(RIG_QUAD to VertexGroupState(active = VertexGroupRef.OfDeformer(RIG_LOWER_BONE)))
		val switched = assertNotNull(producer.produce(EditorMode.Edit, selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(2))), moved, sizes, vertexGroups = lower))
		assertNotSame(reselected.meshes.single().vertexWeights, switched.meshes.single().vertexWeights, "another group is other weights")
		assertEquals(1, switched.meshes.size)
	}

	/** A weight edit reaches the entry over the flags it had, and taking the weights away gives the plain cage back. */
	@Test
	fun aWeightEditKeepsTheFlags() {
		val producer = EditMeshOverlayProducer()
		val model = skinnedGizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val plain = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes))
		val before = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = emptyMap()))
		assertSame(plain.meshes.single().vertexFlags, before.meshes.single().vertexFlags, "weights join the cage as it is")

		val edited =
			withQuadSkin(model) { skin ->
				SkinBinding(skin.influences.map { influence -> if (influence.deformerId == RIG_UPPER_BONE) influence.copy(weights = floatArrayOf(1f, 0.75f)) else influence })
			}
		val after = assertNotNull(producer.produce(EditorMode.Edit, selection, edited, sizes, vertexGroups = emptyMap()))
		assertEquals(listOf(1f, 0.75f, 0f, OVERLAY_WEIGHT_UNHELD), after.meshes.single().vertexWeights?.toList())
		assertSame(before.meshes.single().vertexFlags, after.meshes.single().vertexFlags, "and an edit re-flags nothing")

		assertSame(plain.meshes.single(), assertNotNull(producer.produce(EditorMode.Edit, selection, edited, sizes)).meshes.single(), "without the weights it is the cage again")
	}

	/**
	 * The rig's second vertex is under both bones and the parent, over what a file holds.  It is marked over whatever flag it
	 * has, on the cage alone, and only for a surface that asks.
	 */
	@Test
	fun aVertexAnExportWouldTakeWeightFromIsMarked() {
		val producer = EditMeshOverlayProducer()
		val model = skinnedGizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0), MeshElement.Vertex(1)))
		val everyMesh = setOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN)

		val marked = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, marksLoss = true)).meshes.single()
		assertEquals(listOf<Byte>(1, 10, 0, 0), marked.vertexFlags.toList(), "the active vertex, and marked")
		assertTrue(marked.faceFlags.none(::overlayFlagIsWarning), "its triangles have a deformer in common")

		val nothingSelected = assertNotNull(producer.produce(EditorMode.Edit, MeshSelection.editingDrawables(listOf(RIG_QUAD)), model, sizes, wireframeOver = everyMesh, marksLoss = true))
		assertEquals(listOf(false, false, true), nothingSelected.meshes.map { mesh -> mesh.vertexFlags.any(::overlayFlagIsWarning) }, "the cage's mesh alone, with nothing selected too")

		assertTrue(assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes)).meshes.single().vertexFlags.none(::overlayFlagIsWarning), "no surface asks")
		val objectMode = assertNotNull(producer.produce(EditorMode.Object, selection, model, sizes, wireframeOver = everyMesh, marksLoss = true))
		assertTrue(objectMode.meshes.all { mesh -> mesh.vertexFlags.isEmpty() }, "the Object-mode wireframe marks none")
	}

	/** The marks keep the arrays the renderer compares by identity, and go once the weights fit. */
	@Test
	fun theMarksAreKeptUntilTheLossOrTheSelectionChanges() {
		val producer = EditMeshOverlayProducer()
		val model = skinnedGizmoRigModel()
		val selection = selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(0)))
		val first = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = emptyMap(), marksLoss = true))
		assertSame(first, producer.produce(EditorMode.Edit, selection, model, sizes, vertexGroups = emptyMap(), marksLoss = true), "unchanged input")

		val moved =
			withQuadSkin(model) { skin -> SkinBinding(skin.influences.map { influence -> influence.copy(restPositions = FloatArray(influence.restPositions.size) { coordinate -> influence.restPositions[coordinate] + 5f }) }) }
		assertSame(first, producer.produce(EditorMode.Edit, selection, moved, sizes, vertexGroups = emptyMap(), marksLoss = true), "a move changes no weight")

		val stillOver = withUpperWeights(model, 0.6f)
		val edited = assertNotNull(producer.produce(EditorMode.Edit, selection, stillOver, sizes, vertexGroups = emptyMap(), marksLoss = true))
		assertNotSame(first.meshes.single().vertexWeights, edited.meshes.single().vertexWeights)
		assertSame(first.meshes.single().vertexFlags, edited.meshes.single().vertexFlags, "a weight edit that leaves the same vertex over the limit re-flags nothing")

		val reselected = assertNotNull(producer.produce(EditorMode.Edit, selectionOf(MeshSelectMode.Vertex, listOf(MeshElement.Vertex(2))), stillOver, sizes, vertexGroups = emptyMap(), marksLoss = true))
		assertEquals(listOf<Byte>(0, 8, 2, 0), reselected.meshes.single().vertexFlags.toList(), "another selection keeps the mark")

		// The two bones carry the vertex whole, so the parent lets go and nothing is over the limit.
		val fitting = withUpperWeights(model, 0.75f)
		val plain = assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes))
		assertSame(plain.meshes.single(), assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, previewed = fitting, marksLoss = true)).meshes.single(), "a preview that fits shows the cage as it is")
		assertEquals(listOf<Byte>(2, 8, 0, 0), assertNotNull(producer.produce(EditorMode.Edit, selection, model, sizes, marksLoss = true)).meshes.single().vertexFlags.toList(), "and the marks are back once it is dropped")
	}

	/**
	 * The rig with another weight for its second vertex in the upper bone's group.
	 *
	 * @param PuppetModel model  The rig.
	 * @param Float       weight The weight.
	 * @return PuppetModel The edited rig.
	 */
	private fun withUpperWeights(model: PuppetModel, weight: Float): PuppetModel =
		withQuadSkin(model) { skin -> SkinBinding(skin.influences.map { influence -> if (influence.deformerId == RIG_UPPER_BONE) influence.copy(weights = floatArrayOf(1f, weight)) else influence }) }

	/**
	 * One fresh derive in Edit mode.
	 *
	 * @param MeshSelection    selection     The selection.
	 * @param Set<DrawableId>? wireframeOver The shown drawables to wireframe, or null for none.
	 * @return MeshOverlay? The overlay.
	 */
	private fun produce(selection: MeshSelection, wireframeOver: Set<DrawableId>? = null): MeshOverlay? =
		EditMeshOverlayProducer().produce(EditorMode.Edit, selection, gizmoRigModel(), sizes, wireframeOver = wireframeOver)

	/**
	 * The quad's entry for a selection over the quad alone.
	 *
	 * @param MeshSelection selection The selection.
	 * @return MeshOverlayMesh The quad's entry.
	 */
	private fun quadEntry(selection: MeshSelection): MeshOverlayMesh = assertNotNull(produce(selection)).meshes.single()

	/**
	 * A selection over the quad alone in [selectMode] holding [elements], the last one active; written
	 * directly, so elements the quad lacks can be named.
	 *
	 * @param MeshSelectMode    selectMode The select mode.
	 * @param List<MeshElement> elements   The elements, the last active.
	 * @return MeshSelection The selection.
	 */
	private fun selectionOf(selectMode: MeshSelectMode, elements: List<MeshElement>): MeshSelection =
		MeshSelection(
			owners = listOf(ElementOwner.Drawable(RIG_QUAD)),
			activeOwner = ElementOwner.Drawable(RIG_QUAD),
			selectMode = selectMode,
			elementsByOwner = mapOf(ElementOwner.Drawable(RIG_QUAD) to elements.toSet()),
			activeElement = ActiveMeshElement(ElementOwner.Drawable(RIG_QUAD), elements.last()),
		)

	/**
	 * The flag an entry gives the edge between two vertices, found through its edge list; an entry with no
	 * edge flags reads as all idle.
	 *
	 * @param MeshOverlayMesh mesh The entry.
	 * @param Int             low  One endpoint.
	 * @param Int             high The other endpoint.
	 * @return Int The flag, or -1 when the entry has no such edge.
	 */
	private fun flagOf(mesh: MeshOverlayMesh, low: Int, high: Int): Int {
		for (edgeOrdinal in 0 until mesh.edgeCount) {
			val from = mesh.edgeEndpoints[edgeOrdinal * 2]
			val to = mesh.edgeEndpoints[edgeOrdinal * 2 + 1]

			if ((from == low && to == high) || (from == high && to == low)) {
				return if (mesh.edgeFlags.isEmpty()) 0 else mesh.edgeFlags[edgeOrdinal].toInt()
			}
		}

		return -1
	}

	/**
	 * Where a flag array holds the active flag.
	 *
	 * @param ByteArray flags The flags.
	 * @return List<Int> The positions holding 2.
	 */
	private fun activePositions(flags: ByteArray): List<Int> = flags.indices.filter { position -> flags[position].toInt() == 2 }

	/**
	 * The model with the quad's skin replaced.
	 *
	 * @param PuppetModel model   The model.
	 * @param Function    replace The quad's new skin from its old one.
	 * @return PuppetModel The edited model.
	 */
	private fun withQuadSkin(model: PuppetModel, replace: (SkinBinding) -> SkinBinding): PuppetModel =
		model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == RIG_QUAD) drawable.copy(skin = replace(drawable.skin!!)) else drawable })

	/**
	 * The model with the quad's mesh replaced.
	 *
	 * @param PuppetModel model   The model.
	 * @param Function    replace The quad's new mesh from its old one.
	 * @return PuppetModel The edited model.
	 */
	private fun withQuadMesh(model: PuppetModel, replace: (DrawableMesh) -> DrawableMesh): PuppetModel =
		model.copy(
			drawables =
				model.drawables.map { drawable ->
					if (drawable.id == RIG_QUAD) {
						drawable.copy(mesh = replace(drawable.mesh!!))
					} else {
						drawable
					}
				},
		)
}