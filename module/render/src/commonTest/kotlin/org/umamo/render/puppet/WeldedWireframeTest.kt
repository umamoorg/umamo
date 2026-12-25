package org.umamo.render.puppet

import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RecordedStore
import org.umamo.render.device.RecordedTarget
import org.umamo.render.device.RecordingRenderDevice
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.StoreCreated
import org.umamo.render.device.StorePositionsUpdated
import org.umamo.render.device.TextureFormat
import org.umamo.render.eval.applyCpuDeform
import org.umamo.render.eval.preparePose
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
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins where the mesh overlay draws over a glued mesh.  A wireframe takes the positions the mesh's art is
 * drawn at, welded: they are written into the overlay's store from the CPU before the frame begins, and the
 * overlay's capture leaves the mesh alone.  A cage takes the mesh's own vertices from the overlay's capture,
 * unwelded, where the edit tools find them.
 *
 * The oracle is the CPU evaluator: what [applyCpuDeform] gives the mesh at the pose, welds applied.  The
 * fixture is an index-less anchor and a quad whose left edge is pulled fully onto the anchor's right edge.
 * Every position array is fresh per model, so a mesh is identified by the array it was uploaded from.
 */
class WeldedWireframeTest {
	private val paramA = ParameterId("A")
	private val viewportSize = 64
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val quadEdges = intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3)
	private val anchorId = DrawableId("anchor")
	private val weldedId = DrawableId("welded")
	private val plainId = DrawableId("plain")
	private val rest = emptyMap<ParameterId, Float>()

	/** A wireframe over the welded quad is written where the weld puts the quad, once per pose, and never captured. */
	@Test
	fun aWireframeOverAGluedMeshIsWrittenWelded() {
		val source = pairModel()
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(weldedId)))

		renderAt(renderer, target, rest)

		val (puppetStore, overlayStore) = storesOf(device)
		assertEquals(listOf(8, 4), listOf(puppetStore.vertexCapacity, overlayStore.vertexCapacity), "the puppet's store holds both glue meshes, the overlay's the quad")
		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertSame(overlayStore, update.store, "the overlay's store is the one written")
		assertEquals(0, update.vertexOffset)
		assertContentEquals(welded(source, weldedId, rest), update.positions, "the wires take the positions the quad is drawn at")
		assertEquals(listOf(-10f, -10f), listOf(update.positions[0], update.positions[4]), "probe sanity: the weld moves the left edge from 10 onto the anchor")
		assertSame(puppetStore, device.capturePasses().single().store, "the one capture is the puppet's: the overlay's has no mesh to deform")
		assertTrue(device.overlayDraws().isNotEmpty(), "the overlay draws")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "a second frame of the same pose writes nothing")
		assertTrue(device.capturePasses().isEmpty(), "and captures nothing")
		assertTrue(device.overlayDraws().isNotEmpty())
	}

	/** A mesh no glue names keeps its capture beside a welded one, each in its own region of the overlay's store. */
	@Test
	fun aPlainMeshBesideAGluedOneIsStillCaptured() {
		val plain = drawable(plainId, floatArrayOf(40f, -10f, 60f, -10f, 40f, 10f, 60f, 10f), quadIndices)
		val source = pairModel(extra = listOf(plain))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		// The plain mesh first, so the welded one sits past the overlay store's start.
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(plainId, weldedId)))

		renderAt(renderer, target, rest)

		val (puppetStore, overlayStore) = storesOf(device)
		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertSame(overlayStore, update.store)
		assertEquals(4, update.vertexOffset, "the welded quad is written at its own place in the overlay's store")
		assertContentEquals(welded(source, weldedId, rest), update.positions)
		assertEquals(listOf(puppetStore, overlayStore), device.capturePasses().map { pass -> pass.store }, "the puppet's capture, then the overlay's")
		val overlayCapture = device.capturePasses().last().captures.single()
		assertSame(plain.mesh!!.localPositions, overlayCapture.mesh.restPositions, "the overlay's capture deforms the plain mesh alone")
		assertEquals(0, overlayCapture.destinationVertexOffset)
	}

	/** A weld at part of its intensity moves the wires as far as it moves the art. */
	@Test
	fun aWeldAtPartIntensityMovesTheWiresPartWay() {
		val source = pairModel(intensity = 0.25f)
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(weldedId)))

		renderAt(renderer, targetOn(device), rest)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(welded(source, weldedId, rest), update.positions)
		assertEquals(5f, update.positions[0], "probe sanity: a quarter of the way from 10 to -10")
	}

	/** While the pose hides the partner the wires stay on the quad's own edge, and they weld once it shows. */
	@Test
	fun aWeldToAPartnerThePoseHidesLeavesTheWiresUnwelded() {
		// The anchor is keyed over [0.5, 1] alone, so the rest pose leaves it unposed.
		val source = pairModel(anchorGrid = keyedOver(0.5f, 1f))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(weldedId)))

		renderAt(renderer, target, rest)

		val unwelded = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(welded(source, weldedId, rest), unwelded.positions)
		assertEquals(10f, unwelded.positions[0], "probe sanity: the left edge is where the quad rests")

		device.clearLog()
		val shown = mapOf(paramA to 0.75f)
		renderAt(renderer, target, shown)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(welded(source, weldedId, shown), update.positions)
		assertEquals(-10f, update.positions[0], "probe sanity: the left edge is on the anchor")
	}

	/** A glued mesh the pose hides is written nothing, though an earlier pose showed it; the pose that shows it writes it. */
	@Test
	fun aGluedMeshThePoseHidesIsNotWritten() {
		// The quad is keyed over [0.5, 1] alone, so the rest pose leaves it unposed.
		val source = pairModel(weldedGrid = keyedOver(0.5f, 1f))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(weldedId)))
		val shown = mapOf(paramA to 0.75f)

		renderAt(renderer, target, shown)
		assertContentEquals(welded(source, weldedId, shown), device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions, "probe sanity: in its range the quad is written")

		device.clearLog()
		renderAt(renderer, target, rest)

		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "at rest the hidden quad is written nothing")
		assertTrue(device.overlayDraws().isEmpty(), "and nothing of it draws")

		device.clearLog()
		renderAt(renderer, target, shown)

		assertContentEquals(welded(source, weldedId, shown), device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions, "back in its range it is written again")
	}

	/** An Edit overlay's cage over the welded quad is captured, unwelded, and nothing is written for it. */
	@Test
	fun aCageOverAGluedMeshIsCapturedUnwelded() {
		val source = pairModel()
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.Edit, listOf(weldedId)))

		renderAt(renderer, targetOn(device), rest)

		val (puppetStore, overlayStore) = storesOf(device)
		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "the CPU writes nothing for a cage")
		assertEquals(listOf(puppetStore, overlayStore), device.capturePasses().map { pass -> pass.store }, "the puppet's capture, then the overlay's")
		val overlayCapture = device.capturePasses().last().captures.single()
		assertSame(source.drawables[1].mesh!!.localPositions, overlayCapture.mesh.restPositions, "the overlay's capture deforms the quad itself")
	}

	/** An Edit overlay's plain wireframe mesh, drawn outside the edit, is written welded like an object wireframe's. */
	@Test
	fun anEditOverlaysWireframeMeshIsWrittenWelded() {
		val source = pairModel()
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.Edit, listOf(weldedId), style = MeshStyle.Wireframe))

		renderAt(renderer, targetOn(device), rest)

		val (puppetStore, overlayStore) = storesOf(device)
		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertSame(overlayStore, update.store)
		assertContentEquals(welded(source, weldedId, rest), update.positions)
		assertSame(puppetStore, device.capturePasses().single().store, "the overlay captures nothing")
	}

	/** A push that moved the glued mesh keeps the pose, and the next frame writes the wires from the moved mesh. */
	@Test
	fun aPositionsOnlyPushRewritesTheWiresWithoutAPose() {
		val source = pairModel()
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(weldedId)))
		renderAt(renderer, target, rest)
		device.clearLog()
		// The right edge moves out to 34; the left edge stays welded onto the anchor.
		val quad = source.drawables[1]
		val moved = quad.copy(mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(10f, -10f, 34f, -10f, 10f, 10f, 34f, 10f), quad.mesh!!.uvs, quad.mesh!!.indices))
		val edited = source.copy(drawables = listOf(source.drawables[0], moved))

		assertEquals(ModelUpdateKind.PositionsOnly, renderer.updateModel(edited), "a moved glue mesh is a positions-only push")
		renderer.render(target, viewportSize, viewportSize)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(welded(edited, weldedId, rest), update.positions, "the wires follow the moved mesh")
		assertEquals(listOf(-10f, 34f), listOf(update.positions[0], update.positions[2]), "probe sanity: the welded edge and the moved one")
	}

	/** An intensity edit moves no weld attribute, and the next pose writes the wires at the new intensity. */
	@Test
	fun anIntensityEditMovesTheWires() {
		val source = pairModel()
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(overlayOver(MeshOverlayKind.ObjectWireframe, listOf(weldedId)))
		renderAt(renderer, target, rest)
		device.clearLog()
		val edited = source.copy(glues = listOf(source.glues.single().copy(intensity = 0.5f)))

		assertEquals(ModelUpdateKind.Structural, renderer.updateModel(edited))
		renderAt(renderer, target, rest)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(welded(edited, weldedId, rest), update.positions)
		assertEquals(0f, update.positions[0], "probe sanity: half of the way from 10 to -10")
	}

	/**
	 * A drawable's world positions at a pose as the CPU evaluator welds them.
	 *
	 * @param PuppetModel             model The model.
	 * @param DrawableId              id    The drawable.
	 * @param Map<ParameterId, Float> pose  The pose.
	 * @return FloatArray The positions, interleaved x,y.
	 */
	private fun welded(model: PuppetModel, id: DrawableId, pose: Map<ParameterId, Float>): FloatArray =
		assertNotNull(applyCpuDeform(model, preparePose(model, pose)).worldPositions[id], "the oracle gives $id geometry at the pose")

	/**
	 * The puppet's store and the overlay's, in the order the device made them.
	 *
	 * @param RecordingRenderDevice device The device.
	 * @return Pair<RecordedStore, RecordedStore> The puppet's store, then the overlay's.
	 */
	private fun storesOf(device: RecordingRenderDevice): Pair<RecordedStore, RecordedStore> {
		val stores = device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store }
		assertEquals(2, stores.size, "the puppet's store and the overlay's")

		return stores[0] to stores[1]
	}

	/**
	 * An overlay over the given quads, every flag idle.
	 *
	 * @param MeshOverlayKind  kind  The overlay's kind.
	 * @param List<DrawableId> ids   The quads, in layout order.
	 * @param MeshStyle        style Every mesh's style.
	 * @return MeshOverlay The overlay.
	 */
	private fun overlayOver(kind: MeshOverlayKind, ids: List<DrawableId>, style: MeshStyle = MeshStyle.Plain): MeshOverlay =
		MeshOverlay(
			kind,
			MeshOverlaySelectMode.Vertex,
			ids.map { id -> MeshOverlayMesh(ElementOwner.Drawable(id), 4, quadEdges, ByteArray(4), ByteArray(5), ByteArray(2), null, null, null, style) },
			MeshOverlaySizes(3.5f, 1f, 2.5f),
		)

	/**
	 * A renderer over [source], uploaded behind the fixed 1:1 camera, with no pose yet.
	 *
	 * @param PuppetModel           source The model.
	 * @param RecordingRenderDevice device The device to record on.
	 * @return PuppetRenderer The renderer.
	 */
	private fun rendererOver(source: PuppetModel, device: RecordingRenderDevice): PuppetRenderer {
		val renderer = PuppetRenderer(source, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
		renderer.initGl()
		renderer.setCamera(ViewportCamera(0f, 0f, 1f))

		return renderer
	}

	/**
	 * The surface a test renders into.
	 *
	 * @param RecordingRenderDevice device The device to allocate on.
	 * @return RecordedTarget The target.
	 */
	private fun targetOn(device: RecordingRenderDevice): RecordedTarget =
		device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true)) as RecordedTarget

	/**
	 * Poses and renders one frame.
	 *
	 * @param PuppetRenderer          renderer The renderer.
	 * @param RecordedTarget          target   The frame target.
	 * @param Map<ParameterId, Float> pose     The pose.
	 */
	private fun renderAt(renderer: PuppetRenderer, target: RecordedTarget, pose: Map<ParameterId, Float>) {
		renderer.setPose(pose)
		renderer.render(target, viewportSize, viewportSize)
	}

	/**
	 * A two-key zero-delta grid over A from [low] to [high], so a quad is posed exactly while A is in range.
	 *
	 * @param Float low  The lower key.
	 * @param Float high The upper key.
	 * @return KeyformGrid<MeshDeltaForm> A fresh grid.
	 */
	private fun keyedOver(low: Float, high: Float): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			listOf(KeyformAxis(paramA, floatArrayOf(low, high))),
			listOf(
				KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(8))),
				KeyformCell(intArrayOf(1), MeshDeltaForm(FloatArray(8))),
			),
		)

	/**
	 * A flat quad over [positions], keyed over A's whole range unless [grid] says otherwise.
	 *
	 * @param DrawableId                 id        The drawable.
	 * @param FloatArray                 positions The rest positions.
	 * @param IntArray                   indices   The triangle indices; empty for a weld anchor.
	 * @param KeyformGrid<MeshDeltaForm> grid      Its keyform grid.
	 * @return Drawable The drawable.
	 */
	private fun drawable(id: DrawableId, positions: FloatArray, indices: IntArray, grid: KeyformGrid<MeshDeltaForm> = keyedOver(-1f, 1f)): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), indices),
			geometryGrid = grid,
		)

	/**
	 * The anchor (x from -30 to -10; vertices 1 and 3 are its right edge) and the welded quad (x from 10 to 30;
	 * vertices 0 and 2 are its left edge), glued so that the quad's left edge moves onto the anchor's right.
	 *
	 * @param Float                      intensity  The glue's intensity.
	 * @param KeyformGrid<MeshDeltaForm> anchorGrid The anchor's keyform grid.
	 * @param KeyformGrid<MeshDeltaForm> weldedGrid The welded quad's keyform grid.
	 * @param List<Drawable>             extra      Drawables to add after the pair.
	 * @return PuppetModel The model, over fresh arrays.
	 */
	private fun pairModel(
		intensity: Float = 1f,
		anchorGrid: KeyformGrid<MeshDeltaForm> = keyedOver(-1f, 1f),
		weldedGrid: KeyformGrid<MeshDeltaForm> = keyedOver(-1f, 1f),
		extra: List<Drawable> = emptyList(),
	): PuppetModel {
		val drawables =
			buildList {
				add(drawable(anchorId, floatArrayOf(-30f, -10f, -10f, -10f, -30f, 10f, -10f, 10f), IntArray(0), anchorGrid))
				add(drawable(weldedId, floatArrayOf(10f, -10f, 30f, -10f, 10f, 10f, 30f, 10f), quadIndices, weldedGrid))
				addAll(extra)
			}

		return PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
			glues = listOf(Glue(anchorId, weldedId, listOf(GluePair(1, 0, 0f, 1f), GluePair(3, 2, 0f, 1f)), intensity = intensity)),
		)
	}
}