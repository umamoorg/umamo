package org.umamo.render.puppet

import org.umamo.render.device.OverlayBuffersCreated
import org.umamo.render.device.OverlayBuffersDestroyed
import org.umamo.render.device.OverlayFlagsUpdated
import org.umamo.render.device.OverlayWeightsUpdated
import org.umamo.render.device.RecordingRenderDevice
import org.umamo.render.device.ResourceEvent
import org.umamo.render.device.StoreCreated
import org.umamo.render.device.StoreDestroyed
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what the overlay residency asks the device for on each kind of change: a first value uploads
 * everything, a flags-only value uploads flags and nothing else (by array identity), a weights-only value
 * the weights and nothing else, a repeated value
 * nothing, a new edge list or a replaced resident re-creates that mesh alone, a reorder re-uploads
 * nothing, the store grows but never shrinks, and null frees the buffers but keeps the store.  A mesh whose
 * resident has moved on to other vertices keeps its buffers and its place until a value that fits arrives.
 */
class MeshOverlayResidencyTest {
	private val paramA = ParameterId("A")
	private val first = DrawableId("first")
	private val second = DrawableId("second")
	private val third = DrawableId("third")
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val quadEdges = intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3)
	private val sizes = MeshOverlaySizes(3.5f, 1f, 2.5f)

	/**
	 * A cage mesh's entry says how far apart its vertices sit in its rest shape, and its face dots nearer than that;
	 * a mesh that draws no dots, in the Edit overlay's wireframe or in an object wireframe, says nothing.
	 */
	@Test
	fun aCageMeshCarriesItsRestSpacingAndAWireframeMeshNone() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val wireframe = MeshOverlayMesh(ElementOwner.Drawable(second), 4, quadEdges, ByteArray(4), ByteArray(quadEdges.size / 2), ByteArray(2), null, null, null, style = MeshStyle.Wireframe)

		residency.apply(overlay(mesh(first), wireframe), residents, model)

		assertEquals(listOf(10f, null), residency.entries.map { resident -> resident.entry.dotSpacing }, "the cage mesh's quad is 10 a side")
		assertEquals(10f * TRIANGLE_CENTROID_GAP_SHARE, residency.entries.first().entry.faceDotSpacing, "and two triangles' centroids sit nearer than two of its vertices")

		residency.apply(MeshOverlay(MeshOverlayKind.ObjectWireframe, MeshOverlaySelectMode.Vertex, listOf(mesh(first)), sizes), residents, model)

		assertNull(residency.entries.single().entry.dotSpacing, "an object wireframe draws no dots to size")
	}

	@Test
	fun theFirstValueUploadsTheStoreAndOneBufferSetPerPairedMesh() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))

		residency.apply(value, residents, model)

		val stores = device.eventsOf<StoreCreated>()
		assertEquals(1, stores.size, "one store for the overlay")
		assertEquals(8, stores.single().store.vertexCapacity, "sized to the two quads")
		val created = device.eventsOf<OverlayBuffersCreated>()
		assertEquals(listOf(first, second), residency.entries.map { entry -> entry.mesh.drawableOwnerId })
		assertEquals(2, created.size, "one buffer set per paired mesh")
		assertSame(value.meshes[0].edgeEndpoints, created[0].buffers.spec.edgeEndpoints, "the edge list is uploaded as shipped")
		assertSame(model.drawables.first { drawable -> drawable.id == first }.mesh!!.indices, created[0].buffers.spec.faceCorners, "the triangles are the model's own indices")
		assertEquals(listOf(0, 4), residency.entries.map { entry -> entry.baseOffset })
		assertTrue(residency.storeStale, "a fresh placement needs a capture")
		assertSame(value, residency.applied)
	}

	@Test
	fun aFlagsOnlyValueUploadsFlagsAndNothingElse() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		val firstBuffers = device.eventsOf<OverlayBuffersCreated>()[0].buffers
		device.clearLog()
		residency.storeStale = false

		val reflagged = overlay(mesh(first, vertexFlags = byteArrayOf(1, 0, 0, 0)), value.meshes[1])
		residency.apply(reflagged, residents, model)

		val update = assertNotNull(device.resourceEvents.singleOrNull() as? OverlayFlagsUpdated, "exactly one flag upload, got ${device.resourceEvents.map { event -> event::class.simpleName }}")
		assertSame(firstBuffers, update.buffers, "the flags land on the mesh that changed")
		assertFalse(residency.storeStale, "a selection change moves no position")

		// Identity, not content: a fresh array with the same bytes still uploads, so a producer that keeps
		// its arrays is what avoids the upload.
		device.clearLog()
		residency.apply(overlay(mesh(first, vertexFlags = byteArrayOf(1, 0, 0, 0)), value.meshes[1]), residents, model)
		assertEquals(1, device.eventsOf<OverlayFlagsUpdated>().size, "a new array instance is an upload")
	}

	/**
	 * A mesh's weights go up as one weight per triangle corner, for that mesh alone, and again only when its array is
	 * another one: a selection change beside the same weights uploads the flags and no weight.
	 */
	@Test
	fun aWeightsOnlyValueUploadsWeightsAndNothingElse() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		assertTrue(device.eventsOf<OverlayWeightsUpdated>().isEmpty(), "a mesh that shows no weights uploads none")
		assertEquals(listOf(false, false), residency.entries.map { resident -> resident.entry.weighted })
		val secondBuffers = device.eventsOf<OverlayBuffersCreated>()[1].buffers
		device.clearLog()
		residency.storeStale = false
		val weights = floatArrayOf(0f, 0.25f, 0.5f, OVERLAY_WEIGHT_UNHELD)
		val weighted = value.meshes[1].withVertexWeights(weights)

		residency.apply(overlay(value.meshes[0], weighted), residents, model)

		val update = assertNotNull(device.resourceEvents.singleOrNull() as? OverlayWeightsUpdated, "exactly one weight upload, got ${device.resourceEvents.map { event -> event::class.simpleName }}")
		assertSame(secondBuffers, update.buffers, "the weights land on the mesh that carries them")
		assertEquals(listOf(0f, 0.25f, 0.5f, 0.25f, OVERLAY_WEIGHT_UNHELD, 0.5f), update.cornerWeights.toList(), "one weight per corner of the triangles 0 1 2 and 1 3 2")
		assertEquals(listOf(false, true), residency.entries.map { resident -> resident.entry.weighted })
		assertFalse(residency.storeStale, "a weight moves no position here")
		device.clearLog()

		residency.apply(overlay(value.meshes[0], mesh(second, vertexFlags = byteArrayOf(1, 0, 0, 0), weights = weights)), residents, model)
		assertTrue(device.eventsOf<OverlayWeightsUpdated>().isEmpty(), "the same array beside new flags is not uploaded again")
		assertEquals(1, device.eventsOf<OverlayFlagsUpdated>().size)
		device.clearLog()

		residency.apply(overlay(value.meshes[0], weighted.withVertexWeights(weights.copyOf())), residents, model)
		assertEquals(1, device.eventsOf<OverlayWeightsUpdated>().size, "another array is, whatever it holds")
		device.clearLog()

		residency.apply(overlay(value.meshes[0], value.meshes[1]), residents, model)
		assertTrue(device.eventsOf<OverlayWeightsUpdated>().isEmpty(), "a mesh that stops showing weights uploads nothing")
		assertEquals(listOf(false, false), residency.entries.map { resident -> resident.entry.weighted }, "and is drawn without them")
	}

	/** Buffers created anew start without weights, so a mesh that shows some gives them to every fresh set. */
	@Test
	fun freshBuffersGetTheirWeightsWithTheSameArray() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val weights = floatArrayOf(0f, 0.25f, 0.5f, 1f)

		residency.apply(overlay(mesh(first, weights = weights)), residents, model)
		assertSame(device.eventsOf<OverlayBuffersCreated>().single().buffers, device.eventsOf<OverlayWeightsUpdated>().single().buffers, "the first value uploads them with the buffers")
		device.clearLog()

		residency.apply(overlay(mesh(first, edges = quadEdges.copyOf(), weights = weights)), residents, model)
		assertSame(device.eventsOf<OverlayBuffersCreated>().single().buffers, device.eventsOf<OverlayWeightsUpdated>().single().buffers, "and a new edge list, whose buffers are new, uploads them again")
	}

	@Test
	fun theSameValueTwiceAsksForNothing() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		device.clearLog()

		residency.apply(value, residents, model)

		assertTrue(device.resourceEvents.isEmpty(), "an applied value is applied, got ${device.resourceEvents.map { event -> event::class.simpleName }}")
	}

	@Test
	fun aNewEdgeListRecreatesThatMeshAlone() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		val secondBuffers = device.eventsOf<OverlayBuffersCreated>()[1].buffers
		device.clearLog()
		residency.storeStale = false

		residency.apply(overlay(value.meshes[0], mesh(second, edges = quadEdges.copyOf())), residents, model)

		assertSame(secondBuffers, device.eventsOf<OverlayBuffersDestroyed>().single().buffers, "the old buffers of the changed mesh are freed")
		assertEquals(1, device.eventsOf<OverlayBuffersCreated>().size, "and replaced; the other mesh is untouched")
		assertTrue(device.eventsOf<OverlayFlagsUpdated>().isEmpty())
		assertFalse(residency.storeStale, "the positions did not move")
	}

	@Test
	fun aReorderedMeshSetUploadsNothingButRecaptures() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		device.clearLog()
		residency.storeStale = false

		residency.apply(overlay(value.meshes[1], value.meshes[0]), residents, model)

		assertTrue(device.resourceEvents.isEmpty(), "local indices make a reorder free, got ${device.resourceEvents.map { event -> event::class.simpleName }}")
		assertEquals(listOf(second to 0, first to 4), residency.entries.map { entry -> entry.mesh.drawableOwnerId to entry.baseOffset })
		assertTrue(residency.storeStale, "the store layout moved, so the capture must run again")
	}

	@Test
	fun theStoreGrowsAndNeverShrinks() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		device.clearLog()

		residency.apply(overlay(value.meshes[0], value.meshes[1], mesh(third)), residents, model)
		assertEquals(1, device.eventsOf<StoreDestroyed>().size, "the outgrown store is freed")
		assertEquals(12, device.eventsOf<StoreCreated>().single().store.vertexCapacity, "and replaced by one that fits")
		assertEquals(1, device.eventsOf<OverlayBuffersCreated>().size, "only the new mesh uploads")
		device.clearLog()

		residency.apply(overlay(value.meshes[0]), residents, model)
		assertTrue(device.eventsOf<StoreDestroyed>().isEmpty() && device.eventsOf<StoreCreated>().isEmpty(), "a smaller overlay keeps the store")
		assertEquals(2, device.eventsOf<OverlayBuffersDestroyed>().size, "the meshes that left are freed")
	}

	@Test
	fun aMeshWhoseResidentDisagreesGetsNoBuffers() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)

		residency.apply(overlay(mesh(first, vertexCount = 5, edges = IntArray(0), vertexFlags = ByteArray(5), edgeFlags = ByteArray(0)), mesh(second)), residents, model)

		assertEquals(listOf(second), residency.entries.map { entry -> entry.mesh.drawableOwnerId }, "the mismatched mesh is left out")
		assertEquals(1, device.eventsOf<OverlayBuffersCreated>().size)
		assertEquals(4, device.eventsOf<StoreCreated>().single().store.vertexCapacity, "the store is sized to what paired")
	}

	@Test
	fun nullFreesTheBuffersAndKeepsTheStore() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, residents, model)
		device.clearLog()

		residency.apply(null, residents, model)
		assertEquals(2, device.eventsOf<OverlayBuffersDestroyed>().size)
		assertTrue(device.eventsOf<StoreDestroyed>().isEmpty(), "the store stays for the next overlay")
		assertNotNull(residency.store)
		assertNull(residency.applied)
		device.clearLog()

		residency.apply(value, residents, model)
		assertEquals(2, device.eventsOf<OverlayBuffersCreated>().size, "the buffers come back")
		assertTrue(device.eventsOf<StoreCreated>().isEmpty(), "over the kept store")
	}

	@Test
	fun aReplacedResidentRecreatesItsBuffers() {
		val model = model()
		val device = RecordingRenderDevice()
		val drawableResidency = DrawableResidency(device)
		drawableResidency.uploadAll(model, model.parameters) { null }
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.apply(value, drawableResidency.residents, model)
		// A topology edit of the first quad: the reconcile frees its resident and uploads a new one.
		val remeshed =
			model.copy(
				drawables =
					model.drawables.map { drawable ->
						if (drawable.id == first) {
							drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(drawable.mesh!!.positions, drawable.mesh!!.uvs, quadIndices.copyOf()))
						} else {
							drawable
						}
					},
			)
		drawableResidency.reconcile(model, remeshed) { null }
		device.clearLog()
		residency.residencyChanged = true

		residency.apply(value, drawableResidency.residents, remeshed)

		assertEquals(1, device.eventsOf<OverlayBuffersDestroyed>().size, "the replaced resident's buffers are freed")
		assertEquals(1, device.eventsOf<OverlayBuffersCreated>().size, "and rebuilt over the new resident")
		assertTrue(residency.storeStale, "a new resident needs a capture")
		assertFalse(residency.residencyChanged, "the re-pairing consumed the flag")
	}

	/** An edit adds vertices to one mesh: its cage stays as drawn beside the other's, then the value built for it replaces it. */
	@Test
	fun aMeshWhoseResidentGainedVerticesIsHeldUntilItsValueArrives() {
		val model = model()
		val device = RecordingRenderDevice()
		val drawableResidency = DrawableResidency(device)
		drawableResidency.uploadAll(model, model.parameters) { null }
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first), mesh(second))
		residency.applyAndDraw(value, drawableResidency.residents, model)
		val drawn = residency.entries.first()
		val edited = model.withVertexAdded(first)
		drawableResidency.reconcile(model, edited) { null }
		drawableResidency.residents.values.forEach { resident -> resident.visible = true }
		residency.residencyChanged = true
		device.clearLog()

		residency.apply(value, drawableResidency.residents, edited)

		assertEquals(listOf(true, false), residency.entries.map { entry -> entry.held })
		assertSame(drawn.entry, residency.entries.first().entry, "the same draw, from the same buffers and place")
		assertEquals(4, residency.entries.last().baseOffset, "and the mesh after it keeps its own place")
		assertTrue(device.resourceEvents.isEmpty(), "nothing is uploaded or freed, got ${device.resourceEvents.map { event -> event::class.simpleName }}")

		residency.applyAndDraw(overlay(mesh(first), value.meshes[1]), drawableResidency.residents, edited)
		assertEquals(listOf(true, false), residency.entries.map { entry -> entry.held }, "a late value for the old vertices leaves it held")

		residency.apply(overlay(mesh(first, vertexCount = 5, vertexFlags = ByteArray(5)), value.meshes[1]), drawableResidency.residents, edited)
		assertEquals(listOf(false, false), residency.entries.map { entry -> entry.held })
		assertSame(drawn.buffers, device.eventsOf<OverlayBuffersDestroyed>().single().buffers, "the held buffers are freed once, by the value that fits")
		assertTrue(residency.storeStale, "and its positions have to be captured")
	}

	/** Nothing is held that the store does not hold: an undrawn mesh, one its last pose hid, or any mesh once the store grows. */
	@Test
	fun onlyWhatTheStoreHoldsIsHeld() {
		val model = model()
		val edited = model.withVertexAdded(first)
		val value = overlay(mesh(first), mesh(second))

		/**
		 * The meshes held after [first] gains a vertex and [next] is applied, having drawn [value] unless told otherwise,
		 * and applied [undrawn] after it with no frame in between.
		 */
		fun heldAfter(next: MeshOverlay = value, drawn: Boolean = true, shown: Boolean = true, undrawn: MeshOverlay = value): List<DrawableId?> {
			val device = RecordingRenderDevice()
			val drawableResidency = DrawableResidency(device)
			drawableResidency.uploadAll(model, model.parameters) { null }
			val residency = MeshOverlayResidency(device)

			if (drawn) {
				residency.applyAndDraw(value, drawableResidency.residents, model)
			} else {
				residency.apply(value, drawableResidency.residents, model)
			}

			residency.apply(undrawn, drawableResidency.residents, model)
			drawableResidency.residents.getValue(first).visible = shown
			drawableResidency.reconcile(model, edited) { null }
			residency.residencyChanged = true
			residency.apply(next, drawableResidency.residents, edited)

			return residency.entries.filter { entry -> entry.held }.map { entry -> entry.mesh.drawableOwnerId }
		}

		assertEquals(listOf<DrawableId?>(first), heldAfter(), "the case the others differ from")
		assertEquals(emptyList(), heldAfter(drawn = false), "its place in the store was never written")
		assertEquals(emptyList(), heldAfter(drawn = false, undrawn = overlay(mesh(first, vertexFlags = byteArrayOf(1, 0, 0, 0)), mesh(second))), "nor by a selection change")
		assertEquals(emptyList(), heldAfter(shown = false), "its cage was not on screen")
		assertEquals(emptyList(), heldAfter(undrawn = overlay(mesh(first), mesh(second), mesh(third))), "the store grew and no frame has filled it since")
		assertEquals(emptyList(), heldAfter(next = overlay(mesh(first), mesh(second), mesh(third))), "a store that grows starts empty")
		assertEquals(emptyList(), heldAfter(next = MeshOverlay(MeshOverlayKind.ObjectWireframe, MeshOverlaySelectMode.Vertex, value.meshes, sizes)), "another kind draws it another way")
	}

	/** A selection made after the last capture moves no position, so the mesh can still be held. */
	@Test
	fun aMeshStaysHoldableThroughASelectionChange() {
		val model = model()
		val device = RecordingRenderDevice()
		val drawableResidency = DrawableResidency(device)
		drawableResidency.uploadAll(model, model.parameters) { null }
		val residency = MeshOverlayResidency(device)
		residency.applyAndDraw(overlay(mesh(first)), drawableResidency.residents, model)
		val selected = overlay(mesh(first, vertexFlags = byteArrayOf(1, 0, 0, 0)))
		residency.apply(selected, drawableResidency.residents, model)
		assertFalse(residency.storeStale, "probe sanity: no capture follows the selection")
		val edited = model.withVertexAdded(first)
		drawableResidency.reconcile(model, edited) { null }
		residency.residencyChanged = true

		residency.apply(selected, drawableResidency.residents, edited)

		assertTrue(residency.entries.single().held)
		assertSame(selected.meshes.single(), residency.entries.single().mesh, "with the selection it was drawn with")
	}

	/**
	 * A value for vertices the model does not have yet holds the mesh too, and going back to a value that fits captures
	 * it again: the pose may have moved it while it was held.
	 */
	@Test
	fun aHeldMeshIsCapturedAgainOnceItFitsTheSameResident() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		val value = overlay(mesh(first))
		residency.applyAndDraw(value, residents, model)
		residency.applyAndDraw(overlay(mesh(first, vertexCount = 5, vertexFlags = ByteArray(5))), residents, model)
		assertTrue(residency.entries.single().held, "probe sanity: the early value holds it")
		assertFalse(residency.storeStale, "probe sanity: and leaves the store as it is")

		residency.apply(value, residents, model)

		assertFalse(residency.entries.single().held)
		assertTrue(residency.storeStale)
	}

	@Test
	fun disposeFreesTheBuffersAndTheStore() {
		val model = model()
		val (device, residents) = residentsOver(model)
		val residency = MeshOverlayResidency(device)
		residency.apply(overlay(mesh(first), mesh(second)), residents, model)
		device.clearLog()

		residency.dispose()

		assertEquals(2, device.eventsOf<OverlayBuffersDestroyed>().size)
		assertEquals(1, device.eventsOf<StoreDestroyed>().size)
		assertNull(residency.store)
		assertTrue(residency.entries.isEmpty())
	}

	/**
	 * Applies a value and marks the store as a frame that shows every mesh would.
	 *
	 * @param MeshOverlay                  overlay   The value.
	 * @param Map<DrawableId, GpuDrawable> residents The residents, all made visible.
	 * @param PuppetModel                  model     The model they reflect.
	 */
	private fun MeshOverlayResidency.applyAndDraw(overlay: MeshOverlay, residents: Map<DrawableId, GpuDrawable>, model: PuppetModel) {
		residents.values.forEach { resident -> resident.visible = true }
		apply(overlay, residents, model)
		markStoreWritten()
	}

	/**
	 * This model with one more vertex on a quad, on no face.
	 *
	 * @param DrawableId id The quad.
	 * @return PuppetModel The edited model.
	 */
	private fun PuppetModel.withVertexAdded(id: DrawableId): PuppetModel =
		copy(
			drawables =
				drawables.map { drawable ->
					if (drawable.id == id) {
						val positions = drawable.mesh!!.positions + floatArrayOf(5f, 5f)
						drawable.copy(
							mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), quadIndices),
							geometryGrid = KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size))))),
						)
					} else {
						drawable
					}
				},
		)

	/**
	 * The recorded events of one kind, in order.
	 *
	 * @return List<TEvent> The events.
	 */
	private inline fun <reified TEvent : ResourceEvent> RecordingRenderDevice.eventsOf(): List<TEvent> = resourceEvents.filterIsInstance<TEvent>()

	/**
	 * A keyed quad at the given origin.
	 *
	 * @param DrawableId id      The drawable's id.
	 * @param Float      originX Its left edge.
	 * @return Drawable The drawable.
	 */
	private fun quad(id: DrawableId, originX: Float): Drawable {
		val positions = floatArrayOf(originX, 0f, originX + 10f, 0f, originX, 10f, originX + 10f, 10f)

		return Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), quadIndices),
			geometryGrid = KeyformGrid(listOf(KeyformAxis(paramA, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size))))),
		)
	}

	/**
	 * Three quads side by side.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(quad(first, 0f), quad(second, 20f), quad(third, 40f)),
			rootChildren = listOf(OrgChild.Drawable(first), OrgChild.Drawable(second), OrgChild.Drawable(third)),
			rootPartId = null,
		)

	/**
	 * The model's residents over a fresh recording device, with the upload's events cleared away.
	 *
	 * @param PuppetModel model The model to upload.
	 * @return Pair The device and the residents.
	 */
	private fun residentsOver(model: PuppetModel): Pair<RecordingRenderDevice, Map<DrawableId, GpuDrawable>> {
		val device = RecordingRenderDevice()
		val drawableResidency = DrawableResidency(device)
		drawableResidency.uploadAll(model, model.parameters) { null }
		device.clearLog()

		return device to drawableResidency.residents
	}

	/**
	 * One quad's overlay entry.
	 *
	 * @param DrawableId  id          The drawable.
	 * @param IntArray    edges       Its edge list.
	 * @param ByteArray   vertexFlags Its vertex flags.
	 * @param ByteArray   edgeFlags   Its edge flags.
	 * @param Int         vertexCount The vertex count it claims.
	 * @param FloatArray? weights     The vertex weights it shows, or null.
	 * @return MeshOverlayMesh The entry.
	 */
	private fun mesh(
		id: DrawableId,
		edges: IntArray = quadEdges,
		vertexFlags: ByteArray = ByteArray(4),
		edgeFlags: ByteArray = ByteArray(edges.size / 2),
		vertexCount: Int = 4,
		weights: FloatArray? = null,
	): MeshOverlayMesh = MeshOverlayMesh(ElementOwner.Drawable(id), vertexCount, edges, vertexFlags, edgeFlags, ByteArray(2), null, null, null, vertexWeights = weights)

	/**
	 * An Edit overlay in vertex mode over the given meshes.
	 *
	 * @param MeshOverlayMesh meshes The meshes, in layout order.
	 * @return MeshOverlay The overlay.
	 */
	private fun overlay(vararg meshes: MeshOverlayMesh): MeshOverlay = MeshOverlay(MeshOverlayKind.Edit, MeshOverlaySelectMode.Vertex, meshes.toList(), sizes)
}