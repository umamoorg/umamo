package org.umamo.ui.viewport.viewport2d

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.property.setRuntimeTarget
import org.umamo.edit.weight.WeightVertex
import org.umamo.edit.weight.assignVertexWeights
import org.umamo.edit.weight.previewVertexWeight
import org.umamo.edit.weight.setVertexWeight
import org.umamo.render.puppet.MeshOverlay
import org.umamo.render.puppet.MeshOverlayKind
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.MeshStyle
import org.umamo.render.puppet.OVERLAY_WEIGHT_UNHELD
import org.umamo.render.puppet.overlayFlagIsWarning
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.viewport.drawableOwnerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what the binding publishes to the render service as the session changes: the cage follows the mode
 * in and out, a Grab's confirm publishes nothing (it commits positions, which the overlay does not carry),
 * a selection change publishes once, the brush stroke's preview shows before its commit and the commit
 * settles without another publish, a size change republishes the same meshes, the wireframe follows
 * the areas' demand - over every shown drawable in Object mode, over those outside the edit under the cage
 * in Edit mode, and not at all while no area shows it - the weights follow theirs, the active group, and each
 * weight edit, and the marks of what an export would take from the weights follow theirs and each preview.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MeshOverlayPublishTest {
	private val sizes = MeshOverlaySizes(3.5f, 1f, 2.5f)

	@Test
	fun theOverlayFollowsTheModeInAndOut() =
		runTest {
			val session = gizmoObjectSession()
			val service = publishing(session)
			assertEquals(listOf<MeshOverlay?>(null), service.pushedOverlays, "Object mode publishes no overlay")

			session.setMode(EditorMode.Edit)
			runCurrent()
			assertEquals(2, service.pushedOverlays.size, "entering Edit publishes the overlay")
			assertEquals(listOf(RIG_QUAD), assertNotNull(service.pushedOverlays.last()).meshes.map { mesh -> mesh.drawableOwnerId })

			session.setMode(EditorMode.Object)
			runCurrent()
			assertEquals(3, service.pushedOverlays.size, "leaving Edit publishes once more")
			assertNull(service.pushedOverlays.last(), "and takes the overlay down")
		}

	@Test
	fun aGrabConfirmPublishesNothing() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))
			val service = publishing(session)
			val published = service.pushedOverlays.size
			val modelBefore = session.model.value

			session.commitMeshPositions(
				MeshChange.TransformVertices(mapOf(RIG_QUAD to listOf(0)), ElementEditKind.Grab),
				mapOf(RIG_QUAD to MeshRestPositions.shared(floatArrayOf(5f, 5f, 20f, 0f, 20f, 20f, 0f, 20f))),
			)
			runCurrent()

			assertNotSame(modelBefore, session.model.value, "the confirm committed a new model")
			assertEquals(published, service.pushedOverlays.size, "and published no overlay: it holds no positions")
		}

	@Test
	fun aSelectionChangePublishesOnce() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))
			val service = publishing(session)
			val before = service.pushedOverlays.last()

			session.setMeshSelection(MeshSelectionOps.add(session.meshSelection.value, RIG_QUAD, MeshElement.Vertex(1)))
			runCurrent()

			assertEquals(2, service.pushedOverlays.size, "one publish at start, one for the change")
			val after = assertNotNull(service.pushedOverlays.last())
			assertNotSame(before, after)
			assertEquals(1, after.meshes.single().vertexFlags[0].toInt(), "vertex 0 stays selected")
			assertEquals(2, after.meshes.single().vertexFlags[1].toInt(), "vertex 1 joins, active")
		}

	@Test
	fun theBrushPreviewPublishesAndItsCommitSettles() =
		runTest {
			val session = gizmoEditSession()
			val service = publishing(session)
			val stroke = MeshSelectionOps.add(session.meshSelection.value, RIG_QUAD, MeshElement.Vertex(2))

			session.setMeshPreviewSelection(stroke)
			runCurrent()
			assertEquals(2, service.pushedOverlays.size, "the live stroke publishes")
			assertEquals(2, assertNotNull(service.pushedOverlays.last()).meshes.single().vertexFlags[2].toInt(), "showing what it painted")
			assertEquals(0, session.meshSelection.value.size, "while nothing is committed yet")

			// The brush commits, then clears its preview: the committed selection is the stroke itself, so the
			// overlay it shows does not change.
			session.setMeshSelection(stroke)
			session.setMeshPreviewSelection(null)
			runCurrent()
			assertEquals(2, service.pushedOverlays.size, "the commit settles without another publish")
		}

	@Test
	fun aSizeChangeRepublishesTheSameMeshes() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)))
			val sizeFlow = MutableStateFlow(sizes)
			val service = StubPuppetViewportService()
			backgroundScope.launch { publishMeshOverlay(service, session, sizeFlow, OverlayDemand(), deriveDispatcher = StandardTestDispatcher(testScheduler)) }
			runCurrent()
			val before = assertNotNull(service.pushedOverlays.last())

			sizeFlow.value = MeshOverlaySizes(7f, 2f, 5f)
			runCurrent()

			val after = assertNotNull(service.pushedOverlays.last())
			assertEquals(MeshOverlaySizes(7f, 2f, 5f), after.sizes, "a density change republishes at the new sizes")
			assertSame(before.meshes.single(), after.meshes.single(), "over the same mesh entries")
		}

	/** The wireframe is published while some area asks and taken down when none does, over every shown drawable. */
	@Test
	fun theWireframeFollowsTheAreasDemand() =
		runTest {
			val session = gizmoObjectSession()
			val demand = OverlayDemand()
			val service = publishing(session, demand)
			assertEquals(listOf<MeshOverlay?>(null), service.pushedOverlays, "Object mode with no area asking publishes no overlay")

			demand.set("area", setOf(OverlayToggle.Wireframe))
			runCurrent()
			val wireframe = assertNotNull(service.pushedOverlays.last(), "an area asking publishes the wireframe")
			assertEquals(MeshOverlayKind.ObjectWireframe, wireframe.kind)
			assertEquals(listOf(RIG_QUAD, RIG_OTHER, RIG_HIDDEN), wireframe.meshes.map { mesh -> mesh.drawableOwnerId }, "over every shown drawable, in the model's order")
			assertTrue(wireframe.meshes.all { mesh -> mesh.style == MeshStyle.Wireframe && mesh.vertexFlags.isEmpty() }, "each a plain wireframe")

			demand.set("area", emptySet())
			runCurrent()
			assertEquals(3, service.pushedOverlays.size, "the last area no longer asking publishes once more")
			assertNull(service.pushedOverlays.last(), "and takes the wireframe down")
		}

	/** In Edit mode the wireframe covers the shown drawables outside the edit, ahead of the cage, and leaves with the demand. */
	@Test
	fun inEditModeTheWireframeCoversWhatIsOutsideTheEditUnderTheCage() =
		runTest {
			val session = gizmoObjectSession()
			val demand = demandFor(OverlayToggle.Wireframe)
			val service = publishing(session, demand)
			assertEquals(MeshOverlayKind.ObjectWireframe, assertNotNull(service.pushedOverlays.last()).kind)

			session.setMode(EditorMode.Edit)
			runCurrent()
			val edit = assertNotNull(service.pushedOverlays.last())
			assertEquals(MeshOverlayKind.Edit, edit.kind, "entering Edit publishes the cage")
			assertEquals(listOf(RIG_OTHER, RIG_HIDDEN, RIG_QUAD), edit.meshes.map { mesh -> mesh.drawableOwnerId }, "with the wireframe of what is outside the edit ahead of it")
			assertEquals(listOf(true, true, false), edit.meshes.map { mesh -> mesh.style == MeshStyle.Wireframe }, "the cage alone carries flags")

			demand.set("area", emptySet())
			runCurrent()
			assertEquals(listOf(RIG_QUAD), assertNotNull(service.pushedOverlays.last()).meshes.map { mesh -> mesh.drawableOwnerId }, "no area asking leaves the cage alone")

			demand.set("area", setOf(OverlayToggle.Wireframe))
			session.setMode(EditorMode.Object)
			runCurrent()
			assertEquals(MeshOverlayKind.ObjectWireframe, assertNotNull(service.pushedOverlays.last()).kind, "leaving Edit brings the wireframe back")
		}

	/** An object selection is no part of the wireframe, so changing it publishes nothing. */
	@Test
	fun anObjectSelectionChangePublishesNoNewWireframe() =
		runTest {
			val session = gizmoObjectSession()
			val service = publishing(session, demandFor(OverlayToggle.Wireframe))
			val published = service.pushedOverlays.size
			val wireframe = assertNotNull(service.pushedOverlays.last())

			session.setSelection(Selection(setOf(SelectionTarget.Drawable(RIG_OTHER)), SelectionTarget.Drawable(RIG_OTHER)))
			runCurrent()

			assertEquals(published, service.pushedOverlays.size, "the selection is not part of the wireframe")
			assertSame(wireframe, service.pushedOverlays.last())
		}

	/** A drawable under a hidden part is not shown, so the wireframe leaves it out, as the renderer does the art. */
	@Test
	fun aDrawableUnderAHiddenPartIsLeftOutOfTheWireframe() =
		runTest {
			val folder = PartId("folder")
			val rig = gizmoRigModel()
			val model =
				rig.copy(
					parts = listOf(Part(id = folder, name = "folder", children = listOf(OrgChild.Drawable(RIG_OTHER)), isVisible = false)),
					rootChildren = listOf(OrgChild.Drawable(RIG_QUAD), OrgChild.Part(folder), OrgChild.Drawable(RIG_HIDDEN)),
				)
			val service = publishing(EditorSession(model), demandFor(OverlayToggle.Wireframe))

			assertEquals(listOf(RIG_QUAD, RIG_HIDDEN), assertNotNull(service.pushedOverlays.last()).meshes.map { mesh -> mesh.drawableOwnerId })
		}

	/** The cage carries the active group's weights while some area shows them, and choosing a group publishes nothing while none does. */
	@Test
	fun theWeightsFollowTheAreasDemandAndTheActiveGroup() =
		runTest {
			val session = gizmoEditSession(model = skinnedGizmoRigModel())
			val demand = OverlayDemand()
			val service = publishing(session, demand)
			assertNull(assertNotNull(service.pushedOverlays.last()).meshes.single().vertexWeights, "no area shows them")

			session.setActiveVertexGroup(RIG_QUAD, VertexGroupRef.OfDeformer(RIG_LOWER_BONE))
			runCurrent()
			assertEquals(1, service.pushedOverlays.size, "so the active group changes nothing")

			demand.set("area", setOf(OverlayToggle.Weights))
			runCurrent()
			assertEquals(listOf(0f, 0.25f, 1f, OVERLAY_WEIGHT_UNHELD), shownWeights(service), "an area showing them brings the active group's")

			session.setActiveVertexGroup(RIG_QUAD, VertexGroupRef.ParentShare)
			runCurrent()
			assertEquals(listOf(0f, 0.25f, 0f, 1f), shownWeights(service), "another group brings its own")

			val published = service.pushedOverlays.size
			session.setLockedVertexGroups(RIG_QUAD, setOf(RIG_UPPER_BONE))
			runCurrent()
			assertEquals(published, service.pushedOverlays.size, "a lock shows nothing here")

			demand.set("area", emptySet())
			runCurrent()
			assertNull(assertNotNull(service.pushedOverlays.last()).meshes.single().vertexWeights, "and they leave with the last area showing them")
		}

	/** An Assign, its undo, and its redo each publish the weights as they then stand, over the flags the cage had. */
	@Test
	fun aWeightEditPublishesTheNewWeights() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(1)), model = skinnedGizmoRigModel())
			val service = publishing(session, demandFor(OverlayToggle.Weights))
			assertEquals(listOf(1f, 0.5f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service))
			val flags = assertNotNull(service.pushedOverlays.last()).meshes.single().vertexFlags

			assertTrue(session.assignVertexWeights(RIG_QUAD, VertexGroupRef.OfDeformer(RIG_UPPER_BONE), intArrayOf(1), 0.8f, null))
			runCurrent()
			assertEquals(listOf(1f, 0.8f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service))
			assertSame(flags, assertNotNull(service.pushedOverlays.last()).meshes.single().vertexFlags, "with the flags as they were")

			session.undo()
			runCurrent()
			assertEquals(listOf(1f, 0.5f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service))

			session.redo()
			runCurrent()
			assertEquals(listOf(1f, 0.8f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service))
		}

	/** While an edit is previewed its weights show in place of the committed ones, and go when the preview does. */
	@Test
	fun thePreviewedWeightsShowBeforeTheyLand() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(1)), model = skinnedGizmoRigModel())
			val previewed = MutableStateFlow<PuppetModel?>(null)
			val service = publishing(session, demandFor(OverlayToggle.Weights), previewed)
			val vertex = WeightVertex(RIG_QUAD, 1)
			val committed = session.model.value

			previewed.value = assertNotNull(session.previewVertexWeight(vertex, RIG_UPPER_BONE, 0.75f))
			runCurrent()
			assertEquals(listOf(1f, 0.75f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service))
			assertSame(committed, session.model.value, "nothing is committed yet")

			previewed.value = null
			runCurrent()
			assertEquals(listOf(1f, 0.5f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service), "a dropped preview puts the committed weights back")

			// A scrub's release commits the frame it last previewed, then drops the preview.
			previewed.value = session.previewVertexWeight(vertex, RIG_UPPER_BONE, 0.75f)
			runCurrent()
			val published = service.pushedOverlays.size
			session.setVertexWeight(vertex, RIG_UPPER_BONE, 0.75f)
			previewed.value = null
			runCurrent()
			assertEquals(listOf(1f, 0.75f, 0f, OVERLAY_WEIGHT_UNHELD), shownWeights(service))
			assertEquals(published, service.pushedOverlays.size, "so the weights it lands on are already on screen")
		}

	/** The marks come and go with the demand and with the weights, a preview's included, and choosing a group changes none. */
	@Test
	fun theMarksOfAWeightLossFollowTheAreasDemandAndThePreview() =
		runTest {
			val session = gizmoEditSession(model = skinnedGizmoRigModel())
			val demand = OverlayDemand()
			val previewed = MutableStateFlow<PuppetModel?>(null)
			val service = publishing(session, demand, previewed)
			assertEquals(emptyList(), markedVertices(service), "no area shows them")

			demand.set("area", setOf(OverlayToggle.WeightWarnings))
			runCurrent()
			assertEquals(listOf(1), markedVertices(service), "the vertex under both bones and the parent")
			assertNull(assertNotNull(service.pushedOverlays.last()).meshes.single().vertexWeights, "with no weights beside them")

			val published = service.pushedOverlays.size
			session.setActiveVertexGroup(RIG_QUAD, VertexGroupRef.OfDeformer(RIG_LOWER_BONE))
			runCurrent()
			assertEquals(published, service.pushedOverlays.size, "the active group has no part in it")

			previewed.value = assertNotNull(session.previewVertexWeight(WeightVertex(RIG_QUAD, 1), RIG_UPPER_BONE, 0.75f))
			runCurrent()
			assertEquals(emptyList(), markedVertices(service), "previewed, the bones carry the vertex whole")

			previewed.value = null
			runCurrent()
			assertEquals(listOf(1), markedVertices(service))

			session.setRuntimeTarget(RuntimeTarget.NoTarget)
			runCurrent()
			assertEquals(emptyList(), markedVertices(service), "no runtime to fit")

			session.undo()
			runCurrent()
			assertEquals(listOf(1), markedVertices(service))

			demand.set("area", emptySet())
			runCurrent()
			assertEquals(emptyList(), markedVertices(service), "and they leave with the last area showing them")
		}

	/** While no area shows the weights, a preview reaches the overlay not at all. */
	@Test
	fun aPreviewPublishesNothingWhileNoAreaShowsTheWeights() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(1)), model = skinnedGizmoRigModel())
			val previewed = MutableStateFlow<PuppetModel?>(null)
			val service = publishing(session, previewed = previewed)
			val published = service.pushedOverlays.size

			previewed.value = assertNotNull(session.previewVertexWeight(WeightVertex(RIG_QUAD, 1), RIG_UPPER_BONE, 0.75f))
			runCurrent()

			assertEquals(published, service.pushedOverlays.size)
		}

	/** A move of a skinned mesh commits a new skin with the weights it had, so the shown weights publish nothing. */
	@Test
	fun aGrabConfirmPublishesNothingWithTheWeightsShown() =
		runTest {
			val session = gizmoEditSession(elements = listOf(MeshElement.Vertex(0)), model = skinnedGizmoRigModel())
			val service = publishing(session, demandFor(OverlayToggle.Weights))
			val published = service.pushedOverlays.size
			val skinBefore = session.model.value.drawables.first().skin

			session.commitMeshPositions(
				MeshChange.TransformVertices(mapOf(RIG_QUAD to listOf(0)), ElementEditKind.Grab),
				mapOf(RIG_QUAD to MeshRestPositions.shared(floatArrayOf(5f, 5f, 20f, 0f, 20f, 20f, 0f, 20f), listOf(floatArrayOf(5f, 5f, 20f, 0f), floatArrayOf(20f, 0f, 20f, 20f)))),
			)
			runCurrent()

			assertNotSame(skinBefore, session.model.value.drawables.first().skin, "the confirm committed a new skin")
			assertEquals(published, service.pushedOverlays.size, "and published no overlay")
		}

	/**
	 * The weights the last publish carries for its one mesh.
	 *
	 * @param StubPuppetViewportService service The stub recording the publishes.
	 * @return List<Float>? One value per vertex, or null for none.
	 */
	private fun shownWeights(service: StubPuppetViewportService): List<Float>? = assertNotNull(service.pushedOverlays.last()).meshes.single().vertexWeights?.toList()

	/**
	 * The vertices the last publish marks on its one mesh.
	 *
	 * @param StubPuppetViewportService service The stub recording the publishes.
	 * @return List<Int> The vertices.
	 */
	private fun markedVertices(service: StubPuppetViewportService): List<Int> =
		assertNotNull(service.pushedOverlays.last()).meshes.single().vertexFlags.let { flags -> flags.indices.filter { vertexIndex -> overlayFlagIsWarning(flags[vertexIndex]) } }

	/**
	 * The demand of one area that shows one overlay.
	 *
	 * @param OverlayToggle shown The overlay it shows.
	 * @return OverlayDemand The demand.
	 */
	private fun demandFor(shown: OverlayToggle): OverlayDemand = OverlayDemand().also { demand -> demand.set("area", setOf(shown)) }

	/**
	 * Starts the publish over [session] into a fresh stub, on the test's scheduler, and lets it settle.
	 *
	 * @param EditorSession      session   The session.
	 * @param OverlayDemand      demand    Which overlays any area shows; none by default.
	 * @param Flow<PuppetModel?> previewed The model an edit in flight is previewing; none by default.
	 * @return StubPuppetViewportService The stub recording the publishes.
	 */
	private fun TestScope.publishing(
		session: EditorSession,
		demand: OverlayDemand = OverlayDemand(),
		previewed: Flow<PuppetModel?> = flowOf(null),
	): StubPuppetViewportService {
		val service = StubPuppetViewportService()
		backgroundScope.launch { publishMeshOverlay(service, session, flowOf(sizes), demand, previewed, StandardTestDispatcher(testScheduler)) }
		runCurrent()

		return service
	}
}