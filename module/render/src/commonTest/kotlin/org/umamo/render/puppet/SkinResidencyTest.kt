package org.umamo.render.puppet

import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.FloatTextureUpdated
import org.umamo.render.device.MeshCreated
import org.umamo.render.device.MeshDestroyed
import org.umamo.render.device.MeshPositionsUpdated
import org.umamo.render.device.RecordedBarrier
import org.umamo.render.device.RecordedBlendPass
import org.umamo.render.device.RecordedCapturePass
import org.umamo.render.device.RecordedMeshDraw
import org.umamo.render.device.RecordedPass
import org.umamo.render.device.RecordedResolve
import org.umamo.render.device.RecordedStore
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
import org.umamo.runtime.model.DeformerId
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
 * Pins how a skinned drawable reaches the screen.  Its region of the position store is written once per pose
 * and it is drawn from that region through the pipeline a glue mesh uses, with no deform capture of its own.
 *
 * Two routes write the region.  While no vertex sums more than four deformers, the GPU does: each deformer's
 * share of the mesh is captured into the influence store, and a blend pass sums them by weight.  Past four, the
 * CPU blends and uploads the positions before the frame begins.
 *
 * The CPU route's oracle is the CPU evaluator: what [applyCpuDeform] gives the drawable at the pose, before any
 * weld, is what the store must hold.  The GPU route's is the plan ([planSkinBlend]) and the pose's own inputs;
 * `GpuSkinValidationTest` holds its pixels to the same evaluator.  Every position array is fresh per model, so
 * a mesh is identified by the array it was uploaded from.
 */
class SkinResidencyTest {
	private val viewportSize = 64
	private val anchorId = DrawableId("anchor")
	private val secondId = DrawableId("second")
	private val turned = mapOf(BONE_RIG_TURN to 0.3f)

	/** Each influence is captured into the influence store, a blend sums them into the position store, and the mesh draws from there. */
	@Test
	fun aSkinnedMeshIsBlendedOnTheGpuFromItsInfluences() {
		val strip = wholeStrip()
		val skin = strip.skin!!
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, emptyMap())

		renderAt(renderer, target, turned)

		assertTrue(device.resourceEvents.isEmpty(), "the CPU uploads nothing, but ${device.resourceEvents}")
		val draw = stripDraw(device, source)
		val positionStore = assertNotNull(draw.store, "the mesh draws from the position store")
		val capture = device.capturePasses().single()
		val influenceStore = capture.store
		assertEquals(listOf(4, 6), listOf(positionStore.vertexCapacity, influenceStore.vertexCapacity), "four vertices, and three members under each of two bones")
		assertEquals(
			listOf("capture into influences", "barrier on influences", "blend into positions", "barrier on positions", "pass"),
			stepsOf(device, positionStore, influenceStore),
			"the influences are captured and ordered before the blend reads them, and the blend before the draw",
		)
		assertEquals(listOf(skin.influences[0].restPositions to 0, skin.influences[1].restPositions to 3), capture.captures.map { each -> each.mesh.restPositions to each.destinationVertexOffset }, "each influence's members, end to end")
		assertEquals(listOf(3, 3), capture.captures.map { each -> each.vertexCount })
		assertEquals(listOf(1, 1), capture.captures.map { each -> each.parentType }, "each through its bone")
		assertEquals(listOf(1, 1), capture.captures.map { each -> each.cornerCount }, "an unkeyed influence deforms from its rest positions")
		assertEquals(listOf(3, 3), capture.captures.map { each -> each.deltaTexture?.height }, "each from its own delta table, a row per member")
		assertTrue(capture.captures.all { each -> each.warpControlPoints == null })
		val blend = device.blendPasses().single().blends.single()
		assertSame(draw.mesh, blend.mesh, "the blend runs over the mesh's own vertices")
		assertEquals(listOf(0, 0, 4), listOf(blend.sourceVertexOffset, blend.destinationVertexOffset, blend.vertexCount))
		val planned = assertNotNull(planSkinBlend(skin, 4)).attributes
		val uploaded = assertNotNull(draw.mesh.spec.skinAttributes, "the mesh uploads what each vertex sums")
		assertContentEquals(planned.sourceIndex, uploaded.sourceIndex)
		assertContentEquals(planned.sourceWeight, uploaded.sourceWeight)
		assertTrue(draw.fromStore && draw.storeVertexOffset == 0 && draw.deltaTexture == null, "and it deforms nothing in its draw")
		assertContentEquals(intArrayOf(-1, -1, -1, -1), assertNotNull(draw.mesh.spec.glueAttributes).glueIndex, "with weld attributes that weld nothing")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertEquals(listOf("pass"), stepsOf(device, positionStore, influenceStore), "a second frame of the same pose captures and blends nothing")
	}

	/** Where the parent keeps weight, its share of the mesh is captured first, and a base-mesh move re-captures with no pose. */
	@Test
	fun aMeshItsParentPartlyHoldsCapturesItsParentsShareFirst() {
		val strip = partialStrip()
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, turned)
		renderer.render(target, viewportSize, viewportSize)
		val mesh = strip.mesh!!
		val movedPositions = FloatArray(mesh.localPositions.size) { componentIndex -> mesh.localPositions[componentIndex] + 0.125f }
		val edited = source.copy(drawables = listOf(strip.copy(mesh = DrawableMesh(mesh.positions, movedPositions, mesh.uvs, mesh.indices))))

		assertEquals(ModelUpdateKind.PositionsOnly, renderer.updateModel(edited))
		renderer.render(target, viewportSize, viewportSize)

		assertSame(movedPositions, device.resourceEvents.filterIsInstance<MeshPositionsUpdated>().single().positions, "the base is updated in place")
		assertTrue(device.resourceEvents.none { event -> event is MeshCreated || event is StorePositionsUpdated }, "nothing is re-created and the CPU uploads no position")
		val captures = device.capturePasses().single().captures
		assertEquals(listOf(movedPositions to 0, strip.skin!!.influences[0].restPositions to 4), captures.map { each -> each.mesh.restPositions to each.destinationVertexOffset }, "the mesh through its parent, then the influence's two members")
		assertEquals(listOf(4, 2), captures.map { each -> each.vertexCount })
		assertEquals(listOf(2, 1), captures.map { each -> each.parentType }, "the parent is the cage warp, the influence a bone")
		assertNotNull(captures[0].warpControlPoints, "the parent's share reads the cage's control points")
		assertEquals(listOf(0, 0, 4), device.blendPasses().single().blends.single().let { blend -> listOf(blend.sourceVertexOffset, blend.destinationVertexOffset, blend.vertexCount) }, "the push re-blends with no pose in between")
	}

	/** A warp is an influence like a bone: its control points upload once per pose and its capture reads them. */
	@Test
	fun aWarpInfluenceUploadsItsControlPointsEachPose() {
		val skin =
			SkinBinding(
				listOf(
					SkinInfluence(BONE_RIG_CAGE, intArrayOf(0, 1), floatArrayOf(1f, 1f), SKIN_RIG_CAGE_RESTS.copyOf(4)),
					// Bound with no vertex weighted to it yet: it has nothing to upload or capture.
					SkinInfluence(BONE_RIG_ARM, IntArray(0), FloatArray(0), FloatArray(0)),
					SkinInfluence(BONE_RIG_SPINE, intArrayOf(2, 3), floatArrayOf(1f, 1f), SKIN_RIG_SPINE_RESTS.copyOfRange(4, 8)),
				),
			)
		val source = skinRigModel(listOf(skinRigDrawable(SKIN_RIG_STRIP, null, FloatArray(8), skin = skin)))
		val (device, renderer, target) = rendered(source, emptyMap())

		renderAt(renderer, target, turned)

		val captures = device.capturePasses().single().captures
		assertEquals(listOf(2, 1), captures.map { each -> each.parentType }, "the cage's members deform through the lattice, the spine's through the bone, and the memberless arm is not captured")
		assertEquals(listOf(0, 2), captures.map { each -> each.destinationVertexOffset }, "the two regions sit end to end")
		val controlPoints = assertNotNull(captures[0].warpControlPoints, "the warp influence reads its control points")
		assertNull(captures[1].warpControlPoints)
		assertEquals(1, device.resourceEvents.filterIsInstance<FloatTextureUpdated>().count { event -> event.texture === controlPoints }, "uploaded once for the pose")
	}

	/** A glued skinned mesh is blended into its own region while its partner is captured into its region, and one barrier orders both. */
	@Test
	fun aGluedSkinnedMeshIsBlendedWhileItsPartnerIsCaptured() {
		val strip = wholeStrip()
		val anchor = skinRigDrawable(anchorId, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(strip, anchor), listOf(Glue(anchorId, SKIN_RIG_STRIP, listOf(GluePair(1, 0, 0f, 1f)))))
		val (device, renderer, target) = rendered(source, emptyMap())

		renderAt(renderer, target, turned)

		val draw = stripDraw(device, source)
		val positionStore = assertNotNull(draw.store)
		val influenceStore = device.blendPasses().single().source
		assertEquals(
			listOf("capture into influences", "barrier on influences", "blend into positions", "capture into positions", "barrier on positions", "pass"),
			stepsOf(device, positionStore, influenceStore),
		)
		assertEquals(4, device.blendPasses().single().blends.single().destinationVertexOffset, "the skinned mesh sits after the captured one, though it is first in the model")
		val anchorCapture = device.capturePasses().single { pass -> pass.store === positionStore }.captures.single()
		assertSame(anchor.mesh!!.localPositions, anchorCapture.mesh.restPositions, "the partner alone is captured into the position store")
		assertEquals(0, anchorCapture.destinationVertexOffset)
		assertEquals(4, draw.storeVertexOffset)
		assertEquals(1f, draw.glueIntensities[0], "both sides are posed, so the weld is on")
		assertEquals(1, assertNotNull(draw.mesh.spec.glueAttributes).partnerIndex[0], "its first vertex welds to the anchor's second")
		assertNotNull(draw.mesh.spec.skinAttributes, "and it carries its blend attributes beside its weld attributes")
	}

	/** A pose that hides one of its influences captures, blends, and draws nothing; the next pose brings it back. */
	@Test
	fun aPoseThatHidesAnInfluenceBlendsAndDrawsNothing() {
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

		assertTrue(device.capturePasses().isEmpty() && device.blendPasses().isEmpty(), "nothing is captured or blended for a mesh the pose hides")
		assertTrue(device.steps.none { step -> step is RecordedBarrier }, "and nothing orders a read")
		assertTrue(device.meshDraws().isEmpty(), "and it is not drawn")

		device.clearLog()
		renderAt(renderer, target, mapOf(BONE_RIG_RANGE to 0.2f))

		assertEquals(1, device.blendPasses().single().blends.size, "the next pose blends it again")
		assertTrue(stripDraw(device, source).fromStore)
	}

	/** A drawable that gains a skin is re-uploaded with its influences and both stores, and one that loses it frees them all. */
	@Test
	fun gainingOrLosingASkinReuploadsTheMeshAndItsInfluences() {
		val plain = skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(plain))
		val skin = twoBoneSkin()
		val skinned = source.copy(drawables = listOf(plain.copy(skin = skin)))
		val (device, renderer, target) = rendered(source, turned)
		renderer.render(target, viewportSize, viewportSize)
		assertFalse(stripDraw(device, source).fromStore, "precondition: a mesh with no skin and no glue deforms in its draw")
		device.clearLog()

		renderer.updateModel(skinned)
		renderAt(renderer, target, turned)

		val created = device.resourceEvents.filterIsInstance<MeshCreated>().map { event -> event.mesh.spec }
		assertEquals(listOf(plain.mesh!!.localPositions, skin.influences[0].restPositions, skin.influences[1].restPositions), created.map { spec -> spec.restPositions }, "the mesh, then a mesh of each influence's rest positions")
		assertTrue(created[0].glueAttributes != null && created[0].skinAttributes != null, "the mesh is re-created with weld and blend attributes")
		assertTrue(created.drop(1).all { spec -> spec.indices.isEmpty() && spec.glueAttributes == null && spec.skinAttributes == null }, "an influence's mesh is positions alone")
		assertEquals(listOf(4, 6), device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store.vertexCapacity }, "the position store, then the influence store")
		assertEquals(1, device.blendPasses().single().blends.size)
		assertTrue(stripDraw(device, skinned).fromStore)

		device.clearLog()
		renderer.updateModel(source)
		renderAt(renderer, target, turned)

		val recreated = device.resourceEvents.filterIsInstance<MeshCreated>().single().mesh.spec
		assertTrue(recreated.glueAttributes == null && recreated.skinAttributes == null, "the mesh is re-created with neither")
		assertEquals(3, device.resourceEvents.filterIsInstance<MeshDestroyed>().size, "the old mesh and both influence meshes are freed")
		assertEquals(2, device.resourceEvents.filterIsInstance<StoreDestroyed>().size, "and both stores")
		assertTrue(device.blendPasses().isEmpty() && device.capturePasses().isEmpty(), "nothing is left to blend")
		assertFalse(stripDraw(device, source).fromStore)
	}

	/** A skin that weights differently re-uploads the mesh, whose blend attributes hold the weights, and its influences. */
	@Test
	fun aReweightedSkinIsReuploaded() {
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
		renderAt(renderer, target, turned)

		val created = device.resourceEvents.filterIsInstance<MeshCreated>().map { event -> event.mesh.spec }
		assertEquals(3, created.size, "the mesh and both influences are re-created")
		assertEquals(3, device.resourceEvents.filterIsInstance<MeshDestroyed>().size, "and the old ones freed")
		assertContentEquals(assertNotNull(planSkinBlend(reweighted, 4)).attributes.sourceWeight, assertNotNull(created[0].skinAttributes).sourceWeight, "the new mesh sums by the new weights")
		assertTrue(device.resourceEvents.none { event -> event is StoreCreated || event is StoreDestroyed }, "the stores stand: no block changed size")
		assertEquals(1, device.blendPasses().single().blends.size)
	}

	/** A skin whose influence moved its rest positions and nothing else updates that influence's mesh in place. */
	@Test
	fun anInfluencesMovedRestPositionsUpdateInPlace() {
		val strip = wholeStrip()
		val skin = strip.skin!!
		val elbow = skin.influences[1]
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, turned)
		val movedRests = elbow.restPositions.copyOf().also { rests -> rests[0] += 3f }
		val moved = SkinBinding(listOf(skin.influences[0], SkinInfluence(elbow.deformerId, elbow.vertices, elbow.weights, movedRests, elbow.offsetGrid)))
		val edited = source.copy(drawables = listOf(strip.copy(skin = moved)))

		assertEquals(ModelUpdateKind.Structural, renderer.updateModel(edited), "the pose is rebuilt, since its inputs hold the skin")

		val update = device.resourceEvents.single() as MeshPositionsUpdated
		assertSame(movedRests, update.positions, "the one device call re-uploads the moved rest positions")
		assertSame(elbow.restPositions, update.mesh.spec.restPositions, "into the mesh that influence was uploaded as")

		renderAt(renderer, target, turned)

		assertTrue(device.resourceEvents.none { event -> event is MeshCreated || event is MeshDestroyed }, "nothing is re-created")
		assertSame(movedRests, device.capturePasses().single().captures[1].mesh.restPositions, "and the next pose captures the influence from where it rests now")
	}

	/** Two blended meshes' blocks sit end to end in the influence store, and a grown store is re-captured at once for the mesh still posed. */
	@Test
	fun blendedMeshesSitEndToEndAndAGrownStoreIsRecaptured() {
		val source = skinRigModel(listOf(wholeStrip()))
		val (device, renderer, target) = rendered(source, turned)
		val second = skinRigDrawable(secondId, null, FloatArray(8), skin = twoBoneSkin())
		val edited = skinRigModel(listOf(source.drawables.single(), second))

		renderer.updateModel(edited)
		renderer.render(target, viewportSize, viewportSize)

		assertEquals(listOf(4, 6), device.resourceEvents.filterIsInstance<StoreDestroyed>().map { event -> event.store.vertexCapacity }, "both outgrown stores are freed")
		val grown = device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store }
		assertEquals(listOf(8, 12), grown.map { store -> store.vertexCapacity }, "and ones that fit both meshes are made")
		assertEquals(3, device.resourceEvents.filterIsInstance<MeshCreated>().size, "the added mesh and its two influences alone are uploaded")
		val recapture = device.blendPasses().single()
		assertEquals(listOf(grown[1], grown[0]), listOf(recapture.source, recapture.destination), "the kept mesh is blended into the new stores with no pose in between")
		assertEquals(listOf(0 to 0), recapture.blends.map { blend -> blend.sourceVertexOffset to blend.destinationVertexOffset }, "it alone: the added mesh has no pose yet")

		device.clearLog()
		renderAt(renderer, target, turned)

		assertEquals(listOf(0, 3, 6, 9), device.capturePasses().single().captures.map { each -> each.destinationVertexOffset }, "the next pose captures both meshes' influences, one block after the other")
		assertEquals(listOf(0 to 0, 6 to 4), device.blendPasses().single().blends.map { blend -> blend.sourceVertexOffset to blend.destinationVertexOffset }, "and blends each from its block into its region")

		// The second mesh gains a bound influence: its block grows by one, so the influence store alone is outgrown.
		device.clearLog()
		val widerSkin = SkinBinding(second.skin!!.influences + SkinInfluence(BONE_RIG_ARM, intArrayOf(0), floatArrayOf(0f), floatArrayOf(0f, 0f)))
		val widened = skinRigModel(listOf(source.drawables.single(), second.copy(skin = widerSkin)))
		renderer.updateModel(widened)
		renderer.render(target, viewportSize, viewportSize)

		assertEquals(listOf(12), device.resourceEvents.filterIsInstance<StoreDestroyed>().map { event -> event.store.vertexCapacity }, "the influence store alone is replaced")
		assertEquals(listOf(13), device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store.vertexCapacity })
		assertEquals(listOf(0 to 0), device.blendPasses().single().blends.map { blend -> blend.sourceVertexOffset to blend.destinationVertexOffset }, "and the first mesh, which kept its pose, is captured into the new one at once")

		// The first mesh's skin shrinks to one bone: its block shrinks, so the second's block moves with no store replaced.
		renderAt(renderer, target, turned)
		device.clearLog()
		val narrowSkin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), SKIN_RIG_SPINE_RESTS.copyOf())))
		renderer.updateModel(skinRigModel(listOf(source.drawables.single().copy(skin = narrowSkin), widened.drawables[1])))
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.none { event -> event is StoreCreated || event is StoreDestroyed }, "no store is replaced")
		assertEquals(listOf(4, 7, 10), device.capturePasses().single().captures.map { each -> each.destinationVertexOffset }, "the second mesh's influences are captured again where its block now starts")
		assertEquals(listOf(4 to 4), device.blendPasses().single().blends.map { blend -> blend.sourceVertexOffset to blend.destinationVertexOffset }, "and it is blended from there, with no pose in between")
	}

	/** An overlay over a blended mesh blends the same captured positions into its own store, and captures only what deforms on its own. */
	@Test
	fun anOverlayOverABlendedMeshBlendsFromTheSameInfluences() {
		val plain = skinRigDrawable(anchorId, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(wholeStrip(), plain))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
		// The plain mesh first, so the skinned one sits past the overlay store's start.
		renderer.setMeshOverlay(wireframeOver(listOf(anchorId, SKIN_RIG_STRIP)))

		renderAt(renderer, target, turned)

		val stores = device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store }
		assertEquals(listOf(4, 6, 8), stores.map { store -> store.vertexCapacity }, "the position store, the influence store, and the overlay's, which holds both meshes")
		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "the CPU uploads no position")
		assertEquals(
			listOf("capture into influences", "barrier on influences", "blend into positions", "barrier on positions", "blend into overlay", "capture into overlay", "barrier on overlay", "pass"),
			stepsOf(device, stores[0], stores[1], stores[2]),
			"the overlay blends from the influences the puppet's store was blended from",
		)
		val overlayBlend = device.blendPasses().single { pass -> pass.destination === stores[2] }
		assertSame(stores[1], overlayBlend.source)
		assertEquals(listOf(0 to 4), overlayBlend.blends.map { blend -> blend.sourceVertexOffset to blend.destinationVertexOffset }, "into the skinned mesh's own place in the overlay")
		val overlayCapture = device.capturePasses().single { pass -> pass.store === stores[2] }.captures.single()
		assertSame(plain.mesh!!.localPositions, overlayCapture.mesh.restPositions, "the capture deforms the plain mesh alone")
		assertEquals(0, overlayCapture.destinationVertexOffset)
		assertTrue(device.overlayDraws().isNotEmpty(), "the overlay draws")

		device.clearLog()
		renderer.setMeshOverlay(wireframeOver(listOf(SKIN_RIG_STRIP)))
		renderAt(renderer, target, turned)

		assertEquals(
			listOf("capture into influences", "barrier on influences", "blend into positions", "barrier on positions", "blend into overlay", "barrier on overlay", "pass"),
			stepsOf(device, stores[0], stores[1], stores[2]),
			"an overlay of blended meshes alone captures nothing of its own",
		)

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertEquals(listOf("pass"), stepsOf(device, stores[0], stores[1], stores[2]), "a second frame of the same pose writes neither store")
	}

	/** A mesh with a vertex on five deformers is past the blend: the CPU blends it and uploads its region before the frame. */
	@Test
	fun aMeshPastFourDeformersOnAVertexIsFilledFromTheCpu() {
		val source = skinRigModel(listOf(crowdedStrip()))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)

		assertEquals(listOf(4), device.resourceEvents.filterIsInstance<StoreCreated>().map { event -> event.store.vertexCapacity }, "no influence store is made")
		assertEquals(1, device.resourceEvents.filterIsInstance<MeshCreated>().size, "and no influence is uploaded")
		renderAt(renderer, target, emptyMap())
		device.clearLog()
		renderAt(renderer, target, turned)

		val update = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertEquals(0, update.vertexOffset)
		assertContentEquals(blended(source, SKIN_RIG_STRIP, turned), update.positions, "the store takes the positions the evaluator blends")
		assertTrue(device.capturePasses().isEmpty() && device.blendPasses().isEmpty(), "no capture and no blend runs for it")
		assertTrue(device.steps.none { step -> step is RecordedBarrier }, "and nothing orders a read after one")
		val draw = stripDraw(device, source)
		assertTrue(draw.fromStore && draw.store === update.store, "it draws from the region the CPU filled")
		assertNull(draw.mesh.spec.skinAttributes, "with no blend attributes")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.isEmpty(), "a second frame of the same pose writes nothing, but ${device.resourceEvents}")
	}

	/** On the CPU's route too, a hidden pose writes nothing, and a base-mesh move or a moved rest position shows in the next fill. */
	@Test
	fun theCpuFillFollowsThePoseTheBaseMeshAndTheSkin() {
		val strip = crowdedStrip(parent = BONE_RIG_CAGE, parentShare = 0.2f)
		val source = skinRigModel(listOf(strip))
		val (device, renderer, target) = rendered(source, turned)

		renderAt(renderer, target, mapOf(BONE_RIG_RANGE to 0.8f))

		assertTrue(device.resourceEvents.isEmpty() && device.meshDraws().isEmpty(), "a pose that hides an influence writes and draws nothing")

		renderAt(renderer, target, turned)
		device.clearLog()
		val mesh = strip.mesh!!
		val movedPositions = FloatArray(mesh.localPositions.size) { componentIndex -> mesh.localPositions[componentIndex] + 0.125f }
		val movedBase = source.copy(drawables = listOf(strip.copy(mesh = DrawableMesh(mesh.positions, movedPositions, mesh.uvs, mesh.indices))))

		assertEquals(ModelUpdateKind.PositionsOnly, renderer.updateModel(movedBase))
		renderer.render(target, viewportSize, viewportSize)

		val refill = device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single()
		assertContentEquals(blended(movedBase, SKIN_RIG_STRIP, turned), refill.positions, "a base-mesh move refills at the kept pose")
		assertFalse(refill.positions.contentEquals(blended(source, SKIN_RIG_STRIP, turned)), "probe sanity: the move shows where the parent keeps weight")

		device.clearLog()
		val skin = strip.skin!!
		val spine = skin.influences[0]
		val movedRests = spine.restPositions.copyOf().also { rests -> rests[0] += 3f }
		val movedSkin = SkinBinding(listOf(SkinInfluence(spine.deformerId, spine.vertices, spine.weights, movedRests, spine.offsetGrid)) + skin.influences.drop(1))
		val movedRest = movedBase.copy(drawables = listOf(movedBase.drawables.single().copy(skin = movedSkin)))

		renderer.updateModel(movedRest)

		assertTrue(device.resourceEvents.isEmpty(), "a moved rest position has no buffer to update on this route, but ${device.resourceEvents}")

		renderAt(renderer, target, turned)

		assertContentEquals(blended(movedRest, SKIN_RIG_STRIP, turned), device.resourceEvents.filterIsInstance<StorePositionsUpdated>().single().positions, "and the next pose fills from it")
	}

	/** An overlay over a mesh the CPU fills takes the same positions into its own store, and captures only what deforms on its own. */
	@Test
	fun anOverlayOverAMeshTheCpuFillsTakesTheSamePositions() {
		val plain = skinRigDrawable(anchorId, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(crowdedStrip(), plain))
		val device = RecordingRenderDevice()
		val renderer = rendererOver(source, device)
		val target = targetOn(device)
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
		assertTrue(device.blendPasses().isEmpty(), "nothing is blended on the GPU")

		device.clearLog()
		renderer.setMeshOverlay(wireframeOver(listOf(SKIN_RIG_STRIP)))
		renderAt(renderer, target, turned)

		assertTrue(device.capturePasses().isEmpty(), "an overlay of such meshes alone captures nothing")
		assertEquals(2, device.resourceEvents.filterIsInstance<StorePositionsUpdated>().size, "and both stores are still written")

		device.clearLog()
		renderer.render(target, viewportSize, viewportSize)

		assertTrue(device.resourceEvents.none { event -> event is StorePositionsUpdated }, "a second frame of the same pose writes neither store")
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
	 * @param PuppetModel model The model the frame shows.
	 * @return RecordedMeshDraw The draw.
	 */
	private fun stripDraw(device: RecordingRenderDevice, model: PuppetModel): RecordedMeshDraw =
		device.meshDrawsOf(model.drawables.single { drawable -> drawable.id == SKIN_RIG_STRIP }.mesh!!.localPositions).single()

	/**
	 * A drawable's world positions at a pose as the CPU evaluator blends them, before any weld.
	 *
	 * @param PuppetModel model The model.
	 * @param DrawableId id The drawable.
	 * @param Map<ParameterId, Float> pose The pose.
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
	 * The frame's recorded steps as short lines, naming each store by its role.
	 *
	 * @param RecordingRenderDevice device The device.
	 * @param RecordedStore positions The puppet's position store.
	 * @param RecordedStore influences The puppet's influence store.
	 * @param RecordedStore? overlay The mesh overlay's store, or null when the frame has none.
	 * @return List<String> One line per step: a capture or a blend into a store, a barrier on one, or a copy; and one
	 *   line for each run of render passes, since how many passes draw the art and the overlay is not this test's.
	 */
	private fun stepsOf(device: RecordingRenderDevice, positions: RecordedStore, influences: RecordedStore, overlay: RecordedStore? = null): List<String> {
		/**
		 * A store's role.
		 *
		 * @param RecordedStore store The store.
		 * @return String Its role's name.
		 */
		fun roleOf(store: RecordedStore): String =
			when {
				store === positions -> "positions"
				store === influences -> "influences"
				store === overlay -> "overlay"
				else -> "another store"
			}

		val lines =
			device.steps.map { step ->
				when (step) {
					is RecordedCapturePass -> "capture into ${roleOf(step.store)}"
					is RecordedBlendPass -> "blend into ${roleOf(step.destination)}"
					is RecordedBarrier -> "barrier on ${roleOf(step.store)}"
					is RecordedPass -> "pass"
					is RecordedResolve -> "copy"
				}
			}

		return lines.filterIndexed { lineIndex, line -> line != "pass" || lineIndex == 0 || lines[lineIndex - 1] != "pass" }
	}

	/**
	 * The strip with vertex 0 on five deformers, which is one more than the GPU's blend sums: the spine, the arm,
	 * the elbow, the stub, and the ranged bone, a fifth each; or, under a parent that keeps a share of the vertex,
	 * that parent and four of the bones.
	 *
	 * @param DeformerId? parent The strip's parent, or null for none.
	 * @param Float parentShare The weight vertex 0 leaves its parent.
	 * @return Drawable A fresh drawable.
	 */
	private fun crowdedStrip(parent: DeformerId? = null, parentShare: Float = 0f): Drawable {
		val weighted =
			if (parent == null) {
				listOf(BONE_RIG_SPINE, BONE_RIG_ARM, SKIN_RIG_ELBOW, BONE_RIG_STUB, BONE_RIG_RANGED)
			} else {
				listOf(BONE_RIG_SPINE, BONE_RIG_ARM, SKIN_RIG_ELBOW, BONE_RIG_RANGED)
			}
		val share = (1f - parentShare) / weighted.size
		val influences =
			weighted.mapIndexed { boneIndex, bone ->
				// Every bone holds vertex 0; the spine holds the other three whole, unless the parent does.
				if (boneIndex == 0 && parent == null) {
					SkinInfluence(bone, intArrayOf(0, 1, 2, 3), floatArrayOf(share, 1f, 1f, 1f), SKIN_RIG_SPINE_RESTS.copyOf())
				} else {
					SkinInfluence(bone, intArrayOf(0), floatArrayOf(share), floatArrayOf(4f + boneIndex, -6f - boneIndex))
				}
			}

		return skinRigDrawable(SKIN_RIG_STRIP, parent, if (parent == null) FloatArray(8) else SKIN_RIG_CAGE_RESTS.copyOf(), skin = SkinBinding(influences))
	}

	/**
	 * A renderer over [source], uploaded behind the fixed 1:1 camera, with no pose yet.
	 *
	 * @param PuppetModel source The model.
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
	 * @param PuppetModel source The model.
	 * @param Map<ParameterId, Float> pose The first pose.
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
	 * @param PuppetRenderer renderer The renderer.
	 * @param RecordedTarget target The frame target.
	 * @param Map<ParameterId, Float> pose The pose.
	 */
	private fun renderAt(renderer: PuppetRenderer, target: RecordedTarget, pose: Map<ParameterId, Float>) {
		renderer.setPose(pose)
		renderer.render(target, viewportSize, viewportSize)
	}
}