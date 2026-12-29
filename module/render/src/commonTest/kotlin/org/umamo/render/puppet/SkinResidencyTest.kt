package org.umamo.render.puppet

import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.MeshCreated
import org.umamo.render.device.MeshPositionsUpdated
import org.umamo.render.device.RecordedBarrier
import org.umamo.render.device.RecordedCapturePass
import org.umamo.render.device.RecordedMeshDraw
import org.umamo.render.device.RecordedTarget
import org.umamo.render.device.RecordingRenderDevice
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.ScissorRect
import org.umamo.render.device.StoreCreated
import org.umamo.render.device.StoreDestroyed
import org.umamo.render.device.StorePositionsUpdated
import org.umamo.render.device.TextureFormat
import org.umamo.render.device.WorldToNdc
import org.umamo.render.eval.SKIN_RIG_CAGE_RESTS
import org.umamo.render.eval.SKIN_RIG_ELBOW
import org.umamo.render.eval.SKIN_RIG_ELBOW_RESTS
import org.umamo.render.eval.SKIN_RIG_SPINE_RESTS
import org.umamo.render.eval.SKIN_RIG_STRIP
import org.umamo.render.eval.applyCpuDeform
import org.umamo.render.eval.preparePose
import org.umamo.render.eval.skinRigDrawable
import org.umamo.render.eval.skinRigModel
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins how a skinned drawable reaches the screen: its region of the position store is written from the CPU
 * with the positions its skin blends, before the frame begins and once per pose, and it is drawn from that
 * region through the pipeline a glue mesh uses, with no deform capture of its own.
 *
 * The oracle is the CPU evaluator: what [applyCpuDeform] gives the drawable at the pose, before any weld,
 * is what the store must hold.  Every position array is fresh per model, so a mesh is identified by the
 * array it was uploaded from.
 */
class SkinResidencyTest {
	private val viewportSize = 64
	private val anchorId = DrawableId("anchor")
	private val secondId = DrawableId("second")
	private val turned = mapOf(BONE_RIG_TURN to 0.3f)

	/** Its region is written before the frame with the blended positions, and it draws from there. */
	@Test
	fun aSkinnedMeshIsFilledBeforeTheFrameAndDrawnFromTheStore() {
		val source = skinRigModel(listOf(wholeStrip()))
		val (device, renderer, target) = rendered(source, emptyMap())

		renderAt(renderer, target, turned)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertEquals(0, update.vertexOffset)
		assertContentEquals(blended(source, SKIN_RIG_STRIP, turned), update.positions, "the store takes the positions the skin blends")
		assertTrue(device.capturePasses().isEmpty(), "no deform capture runs for a skinned mesh")
		assertTrue(device.steps.none { step -> step is RecordedBarrier }, "and nothing orders a read after one")
		val draw = stripDraw(device, source)
		assertTrue(draw.fromStore, "it draws through the store pipeline")
		assertSame(update.store, draw.store)
		assertEquals(0, draw.storeVertexOffset)
		assertEquals(4, assertNotNull(draw.store).vertexCapacity, "the store holds its four vertices")
		assertNull(draw.deltaTexture, "and deforms nothing in the draw")
		val weld = assertNotNull(draw.mesh.spec.glueAttributes, "a mesh in the store uploads weld attributes")
		assertContentEquals(intArrayOf(0, 1, 2, 3), weld.partnerIndex, "each vertex welds to itself")
		assertContentEquals(intArrayOf(-1, -1, -1, -1), weld.glueIndex)
		assertContentEquals(FloatArray(4), weld.weldWeight)

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.isEmpty(), "a second frame of the same pose writes nothing, but ${device.resourceEvents}")
		assertTrue(stripDraw(device, source).fromStore)
	}

	/** A glued skinned mesh is filled by its skin, before the weld, while its partner is captured as ever. */
	@Test
	fun aGluedSkinnedMeshIsFilledWhileItsPartnerIsCaptured() {
		val strip = wholeStrip()
		val anchor = skinRigDrawable(anchorId, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(strip, anchor), listOf(Glue(anchorId, SKIN_RIG_STRIP, listOf(GluePair(1, 0, 0f, 1f)))))
		val (device, renderer, target) = rendered(source, emptyMap())

		renderAt(renderer, target, turned)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertEquals(4, update.vertexOffset, "the skinned mesh sits after the captured one, though it is first in the model")
		assertContentEquals(blended(source, SKIN_RIG_STRIP, turned), update.positions, "the store takes the positions before the weld, which the draw applies")
		val capture = device.capturePasses().single().captures.single()
		assertSame(anchor.mesh!!.localPositions, capture.mesh.restPositions, "the partner alone is captured")
		assertEquals(0, capture.destinationVertexOffset)
		assertTrue(device.steps.first() is RecordedCapturePass, "the capture comes first in the frame")
		val draw = stripDraw(device, source)
		assertEquals(4, draw.storeVertexOffset)
		assertEquals(1f, draw.glueIntensities[0], "both sides are posed, so the weld is on")
		val planned = planPositionStoreLayout(source).attributesById.getValue(SKIN_RIG_STRIP)
		val uploaded = assertNotNull(draw.mesh.spec.glueAttributes)
		assertContentEquals(planned.partnerIndex, uploaded.partnerIndex, "the skinned mesh welds by the plan")
		assertEquals(1, uploaded.partnerIndex[0], "its first vertex points at the anchor's second")
		assertContentEquals(planned.weldWeight, uploaded.weldWeight)
		assertTrue(device.meshDrawsOf(anchor.mesh!!.localPositions).single().fromStore, "the partner draws from the store too")
	}

	/** A pose that hides one of its influences writes nothing and draws nothing; the next pose brings it back. */
	@Test
	fun aPoseThatHidesAnInfluenceWritesAndDrawsNothing() {
		val skin =
			SkinBinding(
				listOf(
					SkinInfluence(BONE_RIG_SPINE, intArrayOf(1, 2, 3), floatArrayOf(1f, 1f, 1f), SKIN_RIG_SPINE_RESTS.copyOfRange(2, 8)),
					SkinInfluence(BONE_RIG_RANGED, intArrayOf(0), floatArrayOf(1f), floatArrayOf(0f, 0f)),
				),
			)
		val source = skinRigModel(listOf(skinRigDrawable(SKIN_RIG_STRIP, null, FloatArray(8), skin = skin)))
		val (device, renderer, target) = rendered(source, emptyMap())

		renderAt(renderer, target, mapOf(BONE_RIG_RANGE to 0.8f))

		assertTrue(device.resourceEvents.isEmpty(), "nothing is written for a mesh the pose hides, but ${device.resourceEvents}")
		assertTrue(device.meshDraws().isEmpty(), "and it is not drawn")

		device.clearLog()
		val shown = mapOf(BONE_RIG_RANGE to 0.2f)
		renderAt(renderer, target, shown)

		assertContentEquals(blended(source, SKIN_RIG_STRIP, shown), device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions)
		assertTrue(stripDraw(device, source).fromStore)
	}

	/** A push that moved the base mesh alone keeps the pose, and the next frame refills from the moved mesh. */
	@Test
	fun aPositionsOnlyPushRefillsWithoutAPose() {
		val strip = partialStrip()
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, turned)
		val mesh = strip.mesh!!
		val movedPositions = FloatArray(mesh.localPositions.size) { componentIndex -> mesh.localPositions[componentIndex] + 0.125f }
		val edited = source.copy(drawables = listOf(strip.copy(mesh = DrawableMesh(mesh.positions, movedPositions, mesh.uvs, mesh.indices))))

		assertEquals(ModelUpdateKind.PositionsOnly, renderer.updateModel(edited))
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.none { event -> event is MeshCreated }, "the mesh is kept")
		assertSame(movedPositions, device.resourceEvents.filterIsInstance<MeshPositionsUpdated>().single().positions, "its base is updated in place")
		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(blended(edited, SKIN_RIG_STRIP, turned), update.positions, "the refill reads the moved mesh at the kept pose")
		assertFalse(update.positions.contentEquals(blended(source, SKIN_RIG_STRIP, turned)), "probe sanity: the move shows where the parent keeps weight")
	}

	/**
	 * A push that moved where a skin's members rest keeps the pose too: nothing is uploaded, the next frame refills
	 * from the moved rest positions, and a pick reads them.
	 */
	@Test
	fun aPushThatMovedASkinsRestPositionsRefillsWithoutAPose() {
		val strip = wholeStrip()
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, turned)
		val skin = assertNotNull(strip.skin)
		val rested = skin.withRestPositions(skin.influences.map { influence -> FloatArray(influence.restPositions.size) { componentIndex -> influence.restPositions[componentIndex] + 0.25f } })
		val edited = source.copy(drawables = listOf(strip.copy(skin = rested)))

		assertEquals(ModelUpdateKind.PositionsOnly, renderer.updateModel(edited), "rest positions alone keep the pose")
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.none { event -> event is MeshCreated || event is MeshPositionsUpdated }, "the mesh is kept, and its own base did not move")
		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(blended(edited, SKIN_RIG_STRIP, turned), update.positions, "the refill reads the moved rest positions at the kept pose")
		assertFalse(update.positions.contentEquals(blended(source, SKIN_RIG_STRIP, turned)), "probe sanity: the move shows at this pose")
		assertContentEquals(blended(edited, SKIN_RIG_STRIP, turned), assertNotNull(renderer.pickGeometry()).worldPositions[SKIN_RIG_STRIP], "a pick reads them too")
	}

	/** After such a push an isolated part's layer work is confined to where the moved members put the strip. */
	@Test
	fun aCompositeFollowsASkinsMovedRestPositionsWithoutAPose() {
		val partId = PartId("fx")
		val part = Part(id = partId, name = "fx", children = listOf(OrgChild.Drawable(SKIN_RIG_STRIP)), groupMode = PartGroupMode.Isolated, composite = PartComposite(opacity = 0.5f))
		val strip = wholeStrip()
		val source = skinRigModel(listOf(strip)).copy(parts = listOf(part), rootChildren = listOf(OrgChild.Part(partId))).withDerivedRenderRoot()
		val skin = assertNotNull(strip.skin)
		// Every member rests 60 further along its bone, which takes the strip well clear of where it was drawn.
		val rested = skin.withRestPositions(skin.influences.map { influence -> FloatArray(influence.restPositions.size) { componentIndex -> influence.restPositions[componentIndex] + if (componentIndex % 2 == 0) 60f else 0f } })
		val edited = source.copy(drawables = listOf(strip.copy(skin = rested)))
		val size = 512
		val before = blended(source, SKIN_RIG_STRIP, turned)
		val after = blended(edited, SKIN_RIG_STRIP, turned)
		val everyX = (before + after).filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }
		val everyY = (before + after).filterIndexed { componentIndex, _ -> componentIndex % 2 == 1 }
		val camera = ViewportCamera((everyX.min() + everyX.max()) / 2f, (everyY.min() + everyY.max()) / 2f, 1f)
		val transform = camera.worldToNdc(size, size)
		val affine = WorldToNdc(transform[0], transform[1], transform[2], transform[3])
		val xs = after.filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }
		val ys = after.filterIndexed { componentIndex, _ -> componentIndex % 2 == 1 }
		val moved = assertNotNull(scissorRectOf(PosedAabb(xs.min(), ys.min(), xs.max(), ys.max()), affine, size, size, 1f), "probe sanity: the camera frames the moved strip")
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		renderer.setCamera(camera)
		val target = device.createRenderTarget(RenderTargetSpec(size, size, TextureFormat.Rgba8, sampled = true)) as RecordedTarget
		renderer.setPose(turned)
		renderer.render(target, size, size)
		val scissorBefore = assertNotNull(device.passOf(device.compositeDraws().single()).spec.scissor)
		assertFalse(holds(scissorBefore, moved), "probe sanity: the scissor of the strip as it was does not hold it where it goes")
		device.clearLog()

		assertEquals(ModelUpdateKind.PositionsOnly, renderer.updateModel(edited))
		renderer.render(target, size, size)

		val scissorAfter = assertNotNull(device.passOf(device.compositeDraws().single()).spec.scissor, "the composite is scissored")
		assertTrue(holds(scissorAfter, moved), "the scissor $scissorAfter holds the moved strip $moved")
	}

	/** A drawable that gains a skin is re-uploaded into the store, and one that loses it is re-uploaded out of it. */
	@Test
	fun gainingOrLosingASkinReuploadsTheMesh() {
		val plain = skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(plain))
		val skinned = source.copy(drawables = listOf(plain.copy(skin = twoBoneSkin())))
		val (device, renderer, target) = rendered(source, turned)
		renderer.render(target, viewportSize, viewportSize)
		assertFalse(stripDraw(device, source).fromStore, "precondition: a mesh with no skin and no glue deforms in its draw")
		device.clearLog()

		renderer.updateModel(skinned)
		renderAt(renderer, target, turned)

		assertNotNull(device.resourceEvents.filterIsInstance<MeshCreated>().single().mesh.spec.glueAttributes, "the mesh is re-created with weld attributes")
		assertEquals(listOf(4), device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store.vertexCapacity }, "a store is made for it")
		assertContentEquals(blended(skinned, SKIN_RIG_STRIP, turned), device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions)
		assertTrue(stripDraw(device, skinned).fromStore)

		device.clearLog()
		renderer.updateModel(source)
		renderAt(renderer, target, turned)

		assertNull(device.resourceEvents.filterIsInstance<MeshCreated>().single().mesh.spec.glueAttributes, "the mesh is re-created with none")
		assertEquals(1, device.resourceEvents.filterIsInstance<StoreDestroyed>().size, "and the store is freed")
		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "nothing is left to fill")
		assertFalse(stripDraw(device, source).fromStore)
	}

	/** A skin that weights differently moves nothing on the device, and the next pose fills from the new weights. */
	@Test
	fun aReweightedSkinUploadsNothingAndTheNextPoseFillsFromIt() {
		val strip = wholeStrip()
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, turned)
		val reweighted =
			SkinBinding(
				listOf(
					SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.25f, 0.75f), SKIN_RIG_SPINE_RESTS.copyOf(6)),
					SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(1, 2, 3), floatArrayOf(0.75f, 0.25f, 1f), SKIN_RIG_ELBOW_RESTS.copyOfRange(2, 8)),
				),
			)
		val edited = source.copy(drawables = listOf(strip.copy(skin = reweighted)))

		assertEquals(ModelUpdateKind.Structural, renderer.updateModel(edited))

		assertTrue(device.resourceEvents.isEmpty(), "no device call, but ${device.resourceEvents}")

		renderAt(renderer, target, turned)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(blended(edited, SKIN_RIG_STRIP, turned), update.positions, "the pose that follows fills from the new weights")
		assertFalse(update.positions.contentEquals(blended(source, SKIN_RIG_STRIP, turned)), "probe sanity: the weights show at this pose")
		assertTrue(device.resourceEvents.none { event -> event is MeshCreated }, "the mesh is kept")
	}

	/** A store the layout outgrew is replaced, and the mesh still posed is written into the new one at once. */
	@Test
	fun aStoreTheLayoutOutgrewIsRefilledForTheMeshStillPosed() {
		val source = skinRigModel(listOf(wholeStrip()))
		val (device, renderer, target) = rendered(source, turned)
		val second = skinRigDrawable(secondId, null, FloatArray(8), skin = twoBoneSkin())
		val edited = skinRigModel(listOf(source.drawables.single(), second))

		renderer.updateModel(edited)
		renderer.render(target, viewportSize, viewportSize)

		assertEquals(listOf(4), device.resourceEvents.filterIsInstance<StoreDestroyed>().map { event -> event.store.vertexCapacity }, "the outgrown store is freed")
		val grown = device.resourceEvents.filterIsInstance<StoreCreated>().single().store
		assertEquals(8, grown.vertexCapacity, "and one that fits both is made")
		assertSame(second.mesh!!.localPositions, device.resourceEvents.filterIsInstance<MeshCreated>().single().mesh.spec.restPositions, "the added mesh alone is uploaded")
		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertSame(grown, update.store, "the kept mesh is written into the new store with no pose in between")
		assertEquals(0, update.vertexOffset)
		assertContentEquals(blended(source, SKIN_RIG_STRIP, turned), update.positions)

		device.clearLog()
		renderAt(renderer, target, turned)

		assertEquals(listOf(0, 4), device.resourceEvents.filterIsInstance<StorePositionsUpdated>().map { event -> event.vertexOffset }, "the next pose fills both")
	}

	/** An overlay over a skinned mesh takes the same positions into its own store, and captures only what deforms on its own. */
	@Test
	fun anOverlayOverASkinnedMeshIsFilledNotCaptured() {
		val plain = skinRigDrawable(anchorId, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(wholeStrip(), plain))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		// The plain mesh first, so the skinned one sits past the overlay store's start.
		renderer.setMeshOverlay(wireframeOver(listOf(anchorId, SKIN_RIG_STRIP)))

		renderAt(renderer, target, turned)

		val stores = device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store }
		assertEquals(listOf(4, 8), stores.map { store -> store.vertexCapacity }, "the puppet's store holds the skinned mesh, the overlay's both")
		val updates = device.resourceEvents.filterIsInstance<StorePositionsUpdated>()
		assertEquals(stores, updates.map { update -> update.store }, "the puppet's store is written first, then the overlay's")
		assertSame(updates[0].positions, updates[1].positions, "the overlay takes the very positions the puppet's store took")
		assertEquals(listOf(0, 4), updates.map { update -> update.vertexOffset }, "each at the skinned mesh's own place in that store")
		val capture = device.capturePasses().single()
		assertSame(stores[1], capture.store, "the one capture is the overlay's")
		assertSame(plain.mesh!!.localPositions, capture.captures.single().mesh.restPositions, "and it deforms the plain mesh alone")
		assertEquals(0, capture.captures.single().destinationVertexOffset)
		assertTrue(device.overlayDraws().isNotEmpty(), "the overlay draws")

		device.clearLog()
		renderer.setMeshOverlay(wireframeOver(listOf(SKIN_RIG_STRIP)))
		renderAt(renderer, target, turned)

		assertTrue(device.capturePasses().isEmpty(), "an overlay of skinned meshes alone captures nothing")
		assertEquals(2, device.resourceEvents.filterIsInstance<StorePositionsUpdated>().size, "and both stores are still written")
		assertTrue(device.overlayDraws().isNotEmpty())

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "a second frame of the same pose writes neither store")
	}

	/**
	 * A wireframe over a glued skinned mesh takes the positions its art is drawn at, welded, where the puppet's
	 * store keeps the blend the weld starts from.  A cage over it takes that blend, the mesh's own vertices.
	 */
	@Test
	fun aWireframeOverAGluedSkinnedMeshIsWrittenWelded() {
		val anchor = skinRigDrawable(anchorId, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		// The anchor's second vertex sits off the strip's first, and the weld pulls the strip's first onto it.
		val source = skinRigModel(listOf(wholeStrip(), anchor), listOf(Glue(anchorId, SKIN_RIG_STRIP, listOf(GluePair(1, 0, 0f, 1f)))))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(wireframeOver(listOf(SKIN_RIG_STRIP)))

		renderAt(renderer, target, turned)

		val stores = device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store }
		val updates = device.resourceEvents.filterIsInstance<StorePositionsUpdated>()
		assertEquals(stores, updates.map { update -> update.store }, "the puppet's store is written first, then the overlay's")
		val blend = blended(source, SKIN_RIG_STRIP, turned)
		val weld = assertNotNull(applyCpuDeform(source, preparePose(source, turned)).worldPositions[SKIN_RIG_STRIP])
		assertFalse(blend.contentEquals(weld), "probe sanity: the weld moves the strip at this pose")
		assertContentEquals(blend, updates[0].positions, "the puppet's store keeps the blend, which its draw welds")
		assertContentEquals(weld, updates[1].positions, "the wires take the welded positions")
		assertSame(stores[0], device.capturePasses().single().store, "the one capture is the puppet's, of the anchor")

		device.clearLog()
		renderer.setMeshOverlay(cageOver(SKIN_RIG_STRIP))
		renderAt(renderer, target, turned)

		val cageUpdates = device.resourceEvents.filterIsInstance<StorePositionsUpdated>()
		assertSame(cageUpdates[0].positions, cageUpdates[1].positions, "a cage takes the very blend the puppet's store took")
		assertContentEquals(blend, cageUpdates[1].positions)
	}

	/**
	 * A skinned mesh's cage is held while the overlay for an edit's new vertices is on its way: the mesh's own store takes
	 * its new positions, and the overlay's is left with the ones the cage was drawn from.
	 */
	@Test
	fun aHeldCageOverASkinnedMeshIsNotRefilled() {
		val source = skinRigModel(listOf(wholeStrip()))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderer.setMeshOverlay(cageOver(SKIN_RIG_STRIP))
		renderAt(renderer, target, turned)
		val overlayStore = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().last().store
		val drawsBefore = device.overlayDraws().size
		val edited = skinRigModel(listOf(skinRigDrawable(SKIN_RIG_STRIP, null, FloatArray(10), skin = twoBoneSkin())))
		device.clearLog()

		renderer.updateModel(edited)
		renderAt(renderer, target, turned)

		val updates = device.resourceEvents.filterIsInstance<StorePositionsUpdated>()
		assertEquals(listOf(10), updates.map { update -> update.positions.size }, "the mesh's five vertices are written once, for the art")
		assertTrue(updates.none { update -> update.store === overlayStore }, "and not over the cage's")
		assertEquals(drawsBefore, device.overlayDraws().size, "which still draws")
	}

	/**
	 * An isolated part's layer work is confined to where its skinned drawable's deformers put it, not where its base
	 * mesh rests: under its bones alone, and under its parent and a bone together.
	 */
	@Test
	fun aCompositeOverASkinnedMeshIsScissoredToWhereItsDeformersPutIt() {
		for ((label, strip) in listOf("carried whole by its bones" to wholeStrip(), "partly held by its parent" to partialStrip())) {
			val partId = PartId("fx")
			val part = Part(id = partId, name = "fx", children = listOf(OrgChild.Drawable(SKIN_RIG_STRIP)), groupMode = PartGroupMode.Isolated, composite = PartComposite(opacity = 0.5f))
			val source = skinRigModel(listOf(strip)).copy(parts = listOf(part), rootChildren = listOf(OrgChild.Part(partId))).withDerivedRenderRoot()
			val positions = blended(source, SKIN_RIG_STRIP, turned)
			val xs = positions.filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }
			val ys = positions.filterIndexed { componentIndex, _ -> componentIndex % 2 == 1 }
			val size = 512
			val camera = ViewportCamera((xs.min() + xs.max()) / 2f, (ys.min() + ys.max()) / 2f, 1f)
			val transform = camera.worldToNdc(size, size)
			val drawn =
				assertNotNull(
					scissorRectOf(PosedAabb(xs.min(), ys.min(), xs.max(), ys.max()), WorldToNdc(transform[0], transform[1], transform[2], transform[3]), size, size, 1f),
					"$label, probe sanity: the camera frames the strip",
				)
			val device = RecordingRenderDevice()
			val renderer = rendererOver(source, device)
			renderer.setCamera(camera)
			val target = device.createRenderTarget(RenderTargetSpec(size, size, TextureFormat.Rgba8, sampled = true)) as RecordedTarget

			renderer.setPose(turned)
			renderer.render(target, size, size)

			val composite = device.compositeDraws().single()
			val bounds = assertNotNull(device.passOf(composite).spec.scissor, "$label: the composite is scissored")
			assertTrue(holds(bounds, drawn), "$label: the scissor $bounds holds the blended strip $drawn")
			assertTrue(bounds.width < size && bounds.height < size, "$label: the scissor is smaller than the viewport, got $bounds")
		}
	}

	/**
	 * Whether one scissor rectangle holds another entirely.
	 *
	 * @param ScissorRect outer The rectangle that should hold the other.
	 * @param ScissorRect inner The rectangle held.
	 * @return Boolean True when [inner] lies inside [outer].
	 */
	private fun holds(outer: ScissorRect, inner: ScissorRect): Boolean =
		min(outer.x, inner.x) == outer.x &&
			min(outer.y, inner.y) == outer.y &&
			max(outer.x + outer.width, inner.x + inner.width) == outer.x + outer.width &&
			max(outer.y + outer.height, inner.y + inner.height) == outer.y + outer.height

	/**
	 * The strip's one art draw in the recorded frame.
	 *
	 * @param RecordingRenderDevice device The device.
	 * @param PuppetModel           model  The model the frame shows.
	 * @return RecordedMeshDraw The draw.
	 */
	private fun stripDraw(device: RecordingRenderDevice, model: PuppetModel): RecordedMeshDraw =
		device.meshDrawsOf(model.drawables.single { drawable -> drawable.id == SKIN_RIG_STRIP }.mesh!!.localPositions).single()

	/**
	 * A drawable's world positions at a pose as the CPU evaluator blends them, before any weld.
	 *
	 * @param PuppetModel             model The model.
	 * @param DrawableId              id    The drawable.
	 * @param Map<ParameterId, Float> pose  The pose.
	 * @return FloatArray The positions, interleaved x,y.
	 */
	private fun blended(model: PuppetModel, id: DrawableId, pose: Map<ParameterId, Float>): FloatArray {
		val unwelded = model.copy(glues = emptyList())

		return assertNotNull(applyCpuDeform(unwelded, preparePose(unwelded, pose)).worldPositions[id], "the oracle gives $id geometry at the pose")
	}

	/**
	 * A skin weighting vertex 0 to the spine, vertex 3 to the elbow, and the two between to both, so the parent
	 * keeps no weight.
	 *
	 * @return SkinBinding A fresh binding over fresh arrays.
	 */
	private fun twoBoneSkin(): SkinBinding =
		SkinBinding(
			listOf(
				SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.75f, 0.25f), SKIN_RIG_SPINE_RESTS.copyOf(6)),
				SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(1, 2, 3), floatArrayOf(0.25f, 0.75f, 1f), SKIN_RIG_ELBOW_RESTS.copyOfRange(2, 8)),
			),
		)

	/**
	 * The strip with no parent, carried whole by the spine and the elbow.
	 *
	 * @return Drawable A fresh drawable.
	 */
	private fun wholeStrip(): Drawable = skinRigDrawable(SKIN_RIG_STRIP, null, FloatArray(8), skin = twoBoneSkin())

	/**
	 * The strip under the cage warp with half of its first two vertices on the spine, so the parent keeps weight
	 * on every vertex.
	 *
	 * @return Drawable A fresh drawable.
	 */
	private fun partialStrip(): Drawable =
		skinRigDrawable(
			SKIN_RIG_STRIP,
			BONE_RIG_CAGE,
			SKIN_RIG_CAGE_RESTS.copyOf(),
			skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f), SKIN_RIG_SPINE_RESTS.copyOf(4)))),
		)

	/**
	 * An Object-mode wireframe over the given quads, every flag idle.
	 *
	 * @param List<DrawableId> ids The quads, in layout order.
	 * @return MeshOverlay The overlay.
	 */
	private fun wireframeOver(ids: List<DrawableId>): MeshOverlay =
		MeshOverlay(
			MeshOverlayKind.ObjectWireframe,
			MeshOverlaySelectMode.Vertex,
			ids.map { id -> MeshOverlayMesh(ElementOwner.Drawable(id), 4, intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3), ByteArray(4), ByteArray(5), ByteArray(2), null, null, null) },
			MeshOverlaySizes(3.5f, 1f, 2.5f),
		)

	/**
	 * An Edit overlay's cage over one quad, every flag idle.
	 *
	 * @param DrawableId id The quad.
	 * @return MeshOverlay The overlay.
	 */
	private fun cageOver(id: DrawableId): MeshOverlay =
		MeshOverlay(
			MeshOverlayKind.Edit,
			MeshOverlaySelectMode.Vertex,
			listOf(MeshOverlayMesh(ElementOwner.Drawable(id), 4, intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3), ByteArray(4), ByteArray(5), ByteArray(2), null, null, null)),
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
	 * A renderer over [source] that has posed at [pose] and drawn one frame, with the log cleared after it, so
	 * the device records only what follows.
	 *
	 * @param PuppetModel             source The model.
	 * @param Map<ParameterId, Float> pose   The first pose.
	 * @return Triple<RecordingRenderDevice, PuppetRenderer, RecordedTarget> The device, the renderer, and its
	 *   target.
	 */
	private fun rendered(source: PuppetModel, pose: Map<ParameterId, Float>): Triple<RecordingRenderDevice, PuppetRenderer, RecordedTarget> {
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		renderAt(renderer, target, pose)
		device.clearLog()

		return Triple(device, renderer, target)
	}

	/**
	 * Poses at [pose] and renders one frame, as the engine does after a pose change or a structural push.
	 *
	 * @param PuppetRenderer          renderer The renderer.
	 * @param RecordedTarget          target   The frame target.
	 * @param Map<ParameterId, Float> pose     The pose.
	 */
	private fun renderAt(renderer: PuppetRenderer, target: RecordedTarget, pose: Map<ParameterId, Float>) {
		renderer.setPose(pose)
		renderer.render(target, viewportSize, viewportSize)
	}
}