package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.mesh.withMeshUvs
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.selectAllObjects
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.RotationAngleTracker
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.applyOperator
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.format.moc3.Moc3
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.ContentBounds
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.puppet.MeshOverlaySizes
import org.umamo.render.puppet.OverlayColor
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.atlasKeyByDrawable
import org.umamo.runtime.model.drawableNameByDrawable
import org.umamo.runtime.model.partNameByDrawable
import org.umamo.runtime.model.pickableIndicesByDrawable
import org.umamo.runtime.model.pickableUvsByDrawable
import org.umamo.runtime.model.visibleDrawableIds
import org.umamo.testkit.skipTest
import org.umamo.ui.graphics.RgbaAlphaType
import org.umamo.ui.graphics.rgbaToImageBitmap
import org.umamo.ui.model.thumbnails.DrawableThumbnailer
import org.umamo.ui.transform.DrawableWorldGeometry
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.OwnerWorldGeometry
import org.umamo.ui.transform.computeMeshDrive
import org.umamo.ui.transform.meshDriveJobs
import org.umamo.ui.viewport.UvSceneContent
import org.umamo.ui.viewport.gizmo.EditMeshOverlayProducer
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.ModalDriveWorker
import org.umamo.ui.viewport.gizmo.TransformGestureFrame
import org.umamo.ui.viewport.gizmo.gestureParameters
import org.umamo.ui.viewport.uv.UvEditOverlayProducer
import org.umamo.ui.viewport.uv.UvObjectOverlayProducer
import org.umamo.ui.viewport.uv.UvPlacementScene
import org.umamo.ui.viewport.uv.UvShownScene
import org.umamo.ui.viewport.uv.restFrontRank
import org.umamo.ui.workspace.spaces.uv.UvGizmoGeometryCache
import org.umamo.ui.workspace.spaces.uv.shownSurfaceDrawables
import java.io.File
import kotlin.test.Test

/** The output prefix every row carries, so the rows grep out of a verbose test log. */
private const val PROBE_TAG = "[edit-grab-perf]"

/** The area the latches and the modal transforms are keyed on. */
private const val PROBE_AREA_ID = "edit-grab-perf"

/** The label column width, so the numbers line up across rows. */
private const val LABEL_WIDTH = 86

/**
 * Print-only Edit-mode and Object-mode Grab perf probe on the moc3.perfSample model (modelF by default: 1330
 * drawables, 220k vertices): the wall time of each stage of the UI-thread work a whole-selection Grab does -
 * the per-commit geometry capture, the mesh overlay's derive (cold on Edit entry, warm when a commit moved
 * positions only, with one mesh's selection changed, and as the wireframe of every shown mesh), the latch, the per-pointer-event drive and its
 * halves, the per-push picker rebuild, and the frame image conversion - plus the Object-mode latch and drive
 * over the same rig.  The overlay's draw is the renderer's, measured by the render-side probe.  Pins
 * nothing.  Skips without the corpus.  Standard streams are off in the build, so the rows show with --info
 * or in build/test-results.
 */
class EditGrabPerfProbeTest {
	private val areaWidth = 1600
	private val areaHeight = 900
	private val rounds = 8
	private val sample: File? = System.getProperty("moc3.perfSample")?.let(::File)?.takeIf { it.isFile }

	/** Every stage of a whole-selection Grab over one session: Object mode first, then Edit mode. */
	@Test
	fun probeWholeSelectionGrabStages() {
		val mocFile = sample

		if (mocFile == null) {
			skipTest("moc3.perfSample not present; skipping perf probe")
		}

		val loadStart = System.nanoTime()
		val model = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(mocFile.readBytes()), null))
		report("load ${mocFile.name}: ${millisSince(loadStart)} ms")
		describeModel(model)
		val camera = fitCamera(model)
		val size = IntSize(areaWidth, areaHeight)
		report("camera: fit zoom=${camera.zoom} center=(${camera.centerX}, ${camera.centerY}) area=${areaWidth}x$areaHeight")

		val session = EditorSession(model)
		val pushed = ArrayList<PuppetModel>()
		probeObjectMode(session, camera, size, pushed)
		probeEditMode(session, model, camera, size, pushed)
	}

	/**
	 * The UV Edit wireframe's derive over every meshed drawable shown on one 4096-texel surface, the most a
	 * UV area can show (modelF's own pages split it): the area's geometry cache and the overlay producer,
	 * each cold, warm, with one mesh moved (a one-mesh UV Grab's drive), and with every mesh moved (a
	 * whole-selection UV Grab's drive).  The moved rows alternate between two models, so every round
	 * re-derives what moved.  Then the Object-mode islands' derive over the same surface: cold, warm, and
	 * with the object selection changed.
	 */
	@Test
	fun probeUvSceneDerive() {
		val mocFile = sample

		if (mocFile == null) {
			skipTest("moc3.perfSample not present; skipping perf probe")
		}

		val model = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(mocFile.readBytes()), null))
		val session = EditorSession(model)
		session.selectAllObjects()
		session.setMode(EditorMode.Edit)

		if (session.mode.value != EditorMode.Edit) {
			report("could not enter Edit mode; skipping the UV rows")

			return
		}

		session.selectAllMeshElements()
		val selection = session.meshSelection.value
		val shown = shownSurfaceDrawables(model, EditorMode.Edit, selection) { true }
		val side = 4096
		report("UV surface: ${side}x$side, shown meshes=${shown.size}, vertices=${shown.sumOf { drawable -> drawable.mesh!!.uvs.size / 2 }}")
		val firstId = shown.first().id
		val movedOne = model.withMeshUvs(firstId, shiftedUvs(shown.first().mesh!!.uvs))
		val movedAll = shown.fold(model) { moving, drawable -> moving.withMeshUvs(drawable.id, shiftedUvs(drawable.mesh!!.uvs)) }

		/**
		 * The area's geometry through [cache] over [source].
		 *
		 * @param UvGizmoGeometryCache cache  The cache.
		 * @param PuppetModel          source The model.
		 * @return List<GizmoMeshGeometry> The geometry.
		 */
		fun geometriesOf(cache: UvGizmoGeometryCache, source: PuppetModel): List<GizmoMeshGeometry> {
			val drawables = shownSurfaceDrawables(source, EditorMode.Edit, selection) { true }

			return cache.geometries(drawables, cache.surfaceUvs(drawables, source, null), side, side)
		}

		timed("U1 UV geometry cache, cold (every mesh's edges and display positions) [on a surface switch]", 3) { geometriesOf(UvGizmoGeometryCache(), model) }
		val cache = UvGizmoGeometryCache()
		val geometries = geometriesOf(cache, model)
		val warm = timed("U1w UV geometry cache, warm (nothing moved) [per UV area recomposition]") { geometriesOf(cache, model) }
		report("U1w kept every geometry: ${warm.indices.all { geometryIndex -> warm[geometryIndex] === geometries[geometryIndex] }}")
		timed("U1o UV geometry cache, one mesh moved [per drive, one-mesh UV Grab]") { round -> geometriesOf(cache, if (round % 2 == 0) movedOne else model) }
		timed("U1a UV geometry cache, every mesh moved [per drive, whole-selection UV Grab]") { round -> geometriesOf(cache, if (round % 2 == 0) movedAll else model) }
		val oneGeometries = geometriesOf(UvGizmoGeometryCache(), movedOne)
		val allGeometries = geometriesOf(UvGizmoGeometryCache(), movedAll)

		val sizes = MeshOverlaySizes(3.5f, 1f, 2.5f)
		val content = UvSceneContent.AtlasPage(0)
		val noScrim = OverlayColor(0f, 0f, 0f, 0f)
		timed("U2 UV overlay derive, cold (every mesh's edges and flags) [on Edit entry]", 3) {
			UvEditOverlayProducer().produce(EditorMode.Edit, selection, UvShownScene(content, null, model, geometries, emptyMap(), noScrim), sizes)
		}
		val producer = UvEditOverlayProducer()
		val first = producer.produce(EditorMode.Edit, selection, UvShownScene(content, null, model, geometries, emptyMap(), noScrim), sizes)
		val again = timed("U2w UV overlay derive, warm (same geometry) [per positions-only commit]") { producer.produce(EditorMode.Edit, selection, UvShownScene(content, null, model, geometries, emptyMap(), noScrim), sizes) }
		report("U2w handed back the same instance: ${again === first}")
		timed("U2o UV overlay derive, one mesh moved [per drive, one-mesh UV Grab]") { round ->
			producer.produce(EditorMode.Edit, selection, UvShownScene(content, null, model, if (round % 2 == 0) oneGeometries else geometries, emptyMap(), noScrim), sizes)
		}
		timed("U2a UV overlay derive, every mesh moved [per drive, whole-selection UV Grab]") { round ->
			producer.produce(EditorMode.Edit, selection, UvShownScene(content, null, model, if (round % 2 == 0) allGeometries else geometries, emptyMap(), noScrim), sizes)
		}

		// The Object-mode islands over the same surface: every island back to front in its role.  A placement
		// drive cannot be measured here: a MOC3 origin has no tiles to place.
		val islandScene = UvShownScene(content, null, model, geometries, restFrontRank(model), noScrim)
		val everyObject = Selection(shown.mapTo(HashSet()) { drawable -> SelectionTarget.Drawable(drawable.id) }, SelectionTarget.Drawable(firstId))
		val oneObject = Selection(setOf(SelectionTarget.Drawable(firstId)), SelectionTarget.Drawable(firstId))
		val noPlacement = UvPlacementScene(null, null)
		timed("U3 UV islands derive, cold (every island's edges, style, and order) [on Object entry]", 3) {
			UvObjectOverlayProducer().produce(everyObject, islandScene, noPlacement, model.atlas, sizes)
		}
		val islandProducer = UvObjectOverlayProducer()
		val firstIslands = islandProducer.produce(everyObject, islandScene, noPlacement, model.atlas, sizes).islands
		val warmIslands = timed("U3w UV islands derive, warm (nothing changed)") { islandProducer.produce(everyObject, islandScene, noPlacement, model.atlas, sizes).islands }
		report("U3w handed back the same instance: ${warmIslands === firstIslands}")
		timed("U3s UV islands derive, a selection change (every island re-styled) [per click]") { round ->
			islandProducer.produce(if (round % 2 == 0) oneObject else everyObject, islandScene, noPlacement, model.atlas, sizes)
		}
	}

	/**
	 * Texture coordinates moved a quarter texel of a 4096 surface right and up, in a new array.
	 *
	 * @param FloatArray uvs The coordinates.
	 * @return FloatArray The moved copy.
	 */
	private fun shiftedUvs(uvs: FloatArray): FloatArray = FloatArray(uvs.size) { componentIndex -> uvs[componentIndex] + if (componentIndex % 2 == 0) 1f / 16384 else -1f / 16384 }

	/**
	 * The Object-mode rows: the whole-selection latch (one capture per eligible drawable) and the drive.
	 *
	 * @param EditorSession            session The session, in Object mode at the neutral pose.
	 * @param ViewportCamera           camera  The area camera.
	 * @param IntSize                  size    The area size in pixels.
	 * @param MutableList<PuppetModel> pushed  Where the drives' preview models land.
	 */
	private fun probeObjectMode(session: EditorSession, camera: ViewportCamera, size: IntSize, pushed: MutableList<PuppetModel>) {
		session.selectAllObjects()
		session.beginObjectOperator(MeshOperatorKind.Grab, PROBE_AREA_ID)

		if (session.activeObjectOperator.value?.areaId != PROBE_AREA_ID) {
			report("Object-mode Grab did not latch; skipping the O rows")

			return
		}

		val objectTransform = ObjectModalTransform(PROBE_AREA_ID, session, pushPreview = { folded -> pushed.add(folded) })
		timed("O1 ObjectModalTransform.begin (captureDrawableWorld per eligible drawable) [once per gesture]", 1) {
			objectTransform.begin(MeshOperatorKind.Grab)
		}
		val capture = objectTransform.gesture.capture

		if (capture == null) {
			report("Object-mode capture is empty; skipping O2")
		} else {
			timed("O2 ObjectModalTransform.drivePreview, no worker (inline; also a confirm's settle)") { round ->
				objectTransform.drivePreview(pointerFor(round), camera, size)
			}
			timedRequests("O2r drivePreview, worker attached: the request alone [per pointer event, UI thread]", objectTransform.drive) { round ->
				objectTransform.drivePreview(pointerFor(round), camera, size)
			}
			val jobs = meshDriveJobs(capture.transform, capture.geometryByOwner, wholeMeshes = true)
			probeComputes("O2", MeshDriveRequest(MeshOperatorKind.Grab, grabParameters(capture.transform, camera, size), jobs, null, session.model.value))
		}

		session.clearObjectOperator()
		objectTransform.end()
	}

	/**
	 * The Edit-mode rows: the per-commit capture, the mesh overlay's derive, the latch, the drive and its
	 * halves, the per-push rebuilds, and the frame image conversion.
	 *
	 * @param EditorSession            session The session, about to enter Edit mode.
	 * @param PuppetModel              model   The committed model.
	 * @param ViewportCamera           camera  The area camera.
	 * @param IntSize                  size    The area size in pixels.
	 * @param MutableList<PuppetModel> pushed  Where the drives' preview models land.
	 */
	private fun probeEditMode(session: EditorSession, model: PuppetModel, camera: ViewportCamera, size: IntSize, pushed: MutableList<PuppetModel>) {
		session.setMode(EditorMode.Edit)

		if (session.mode.value != EditorMode.Edit) {
			report("could not enter Edit mode; skipping the Edit rows")

			return
		}

		session.selectAllMeshElements()
		val meshSelection = session.meshSelection.value
		val drawableIds = meshSelection.drawableIds
		report("session: edit meshes=${drawableIds.size} selectedElements=${drawableIds.sumOf { drawableId -> meshSelection.elementsOf(drawableId).size }}")

		val liveGeometry = timed("A1 editMeshGeometries [once per commit; also the latch's input]", 3) { editMeshGeometries(model, drawableIds) }
		probeOverlayDerive(model, meshSelection)

		val modalTransform = EditModalTransform(PROBE_AREA_ID, session, { folded -> pushed.add(folded) })
		session.beginMeshOperator(MeshOperatorKind.Grab, PROBE_AREA_ID)
		timed("B1 EditModalTransform.begin [once per gesture]", 1) { modalTransform.begin(MeshOperatorKind.Grab, liveGeometry, meshSelection, ElementEditStage.Rest) }
		val capture = modalTransform.gesture.capture

		if (capture == null) {
			report("Edit-mode capture is empty; skipping the drive rows")
			session.clearMeshOperator()

			return
		}

		val bystanderCount = capture.transform.entries.count { entry -> entry.coveredIndices.isEmpty() }
		report("capture: entries=${capture.transform.entries.size} bystanders=$bystanderCount groups=${capture.transform.entries.sumOf { entry -> entry.groups.size }} pivotMode=${session.pivotMode.value}")

		val firstPreview = pushed.size
		timed("C1 drivePreview, no worker (inline; also a confirm's settle)") { round -> modalTransform.drivePreview(pointerFor(round), camera, size) }
		val previews = ArrayList(pushed.subList(firstPreview, pushed.size))
		timedRequests("C1r drivePreview, worker attached: the request alone [per pointer event, UI thread]", modalTransform.drive) { round ->
			modalTransform.drivePreview(pointerFor(round), camera, size)
		}
		val jobs = meshDriveJobs(capture.transform, capture.geometryByOwner, wholeMeshes = false)
		probeComputes("C1", MeshDriveRequest(MeshOperatorKind.Grab, grabParameters(capture.transform, camera, size), jobs, null, model))

		if (previews.isEmpty()) {
			report("no preview was pushed; skipping the per-push and per-frame rows")
			session.clearMeshOperator()

			return
		}

		probeDriveHalves(capture.transform, capture.geometryByOwner, model, camera, size)
		probePushRebuilds(model, previews)
		probeFrameImage()
		session.clearMeshOperator()
		modalTransform.end()
	}

	/**
	 * The stages of one drive, each timed on its own over the drive's own jobs (a bystander the halo does not
	 * reach has none): the operator over the frozen world shapes, the inverse back onto the rest arrays, and the
	 * fold of the new rest arrays into a preview model (one drawable at a time, and as the drive's one batch).
	 *
	 * @param ModalTransformCapture                 transform       The gesture's shared capture.
	 * @param Map<ElementOwner, OwnerWorldGeometry> geometryByOwner Each captured mesh's world geometry, a bystander's
	 *   included.
	 * @param PuppetModel                           model           The committed model the fold starts from.
	 * @param ViewportCamera                        camera          The area camera.
	 * @param IntSize                               size            The area size in pixels.
	 */
	private fun probeDriveHalves(
		transform: ModalTransformCapture,
		geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
		model: PuppetModel,
		camera: ViewportCamera,
		size: IntSize,
	) {
		val frame = TransformGestureFrame(transform.anchor, Offset.Zero, Offset(40f, 20f), null, camera, size)
		val parameters = gestureParameters(MeshOperatorKind.Grab, frame, transform.rotationTracker)
		val jobs = meshDriveJobs(transform, geometryByOwner, wholeMeshes = false)
		val transformedById = HashMap<DrawableId, FloatArray>()
		timed("C1a   applyOperator (translate + weighted pass) over every job") {
			for (job in jobs) {
				transformedById[checkNotNull(job.drawableId)] = applyOperator(MeshOperatorKind.Grab, job.positions, job.groups, parameters, job.influence)
			}
		}
		val newBaseById = HashMap<DrawableId, MeshRestPositions>()
		timed("C1b   worldToRest (deformer inverse + movementOnto + canvas move) over every job") {
			for (job in jobs) {
				val drawableId = checkNotNull(job.drawableId)
				val geometry = job.geometry as DrawableWorldGeometry
				newBaseById[drawableId] = geometry.worldToRest(transformedById.getValue(drawableId), job.movedIndices)
			}
		}
		timed("C1c   withMeshPositions fold over every job, one drawable at a time") {
			var working = model

			for (job in jobs) {
				val drawableId = checkNotNull(job.drawableId)
				working = working.withMeshPositions(drawableId, newBaseById.getValue(drawableId))
			}

			working
		}
		timed("C1c'  withMeshPositions batch fold over every job (the drive's fold)") { model.withMeshPositions(newBaseById) }
	}

	/**
	 * The drive's two computes over one request, each timed on its own: the sequential one a confirm's
	 * settle runs on the UI thread, and the parallel one the worker runs on the default dispatcher.
	 *
	 * @param String           prefix  The row prefix (C1 for Edit mode, O2 for Object mode).
	 * @param MeshDriveRequest request The request, as the transform would submit it.
	 */
	private fun probeComputes(prefix: String, request: MeshDriveRequest) {
		timed("${prefix}w   computeMeshDrive, sequential (a confirm's settle)") { computeMeshDrive(request) }
		timed("${prefix}p   computeMeshDriveParallel on Dispatchers.Default [the worker, off the UI thread]") {
			runBlocking(Dispatchers.Default) { computeMeshDriveParallel(request) }
		}
	}

	/**
	 * The parameters a Grab resolves for the probe's fixed pointer frame, on a throwaway tracker so the
	 * gesture's own stays untouched.
	 *
	 * @param ModalTransformCapture transform The gesture's capture (its anchor).
	 * @param ViewportCamera        camera    The area camera.
	 * @param IntSize               size      The area size in pixels.
	 * @return TransformGestureParameters The parameters.
	 */
	private fun grabParameters(transform: ModalTransformCapture, camera: ViewportCamera, size: IntSize): TransformGestureParameters {
		val frame = TransformGestureFrame(transform.anchor, Offset.Zero, Offset(40f, 20f), null, camera, size)

		return gestureParameters(MeshOperatorKind.Grab, frame, RotationAngleTracker())
	}

	/**
	 * Times [drive] with [worker] attached on a scheduler that never runs: each call resolves its request and
	 * hands it over, and nothing computes, which is what a pointer event costs the UI thread.  The worker is
	 * detached again afterwards.
	 *
	 * @param String           label  The row label.
	 * @param ModalDriveWorker worker The transform's drive.
	 * @param Function         drive  One pointer event, handed the round ordinal.
	 */
	@OptIn(ExperimentalCoroutinesApi::class)
	private fun timedRequests(label: String, worker: ModalDriveWorker<*, *>, drive: (Int) -> Unit) {
		val scheduler = TestCoroutineScheduler()
		val uiDispatcher = StandardTestDispatcher(scheduler)
		val job = CoroutineScope(uiDispatcher).launch { worker.run(uiDispatcher) }
		scheduler.runCurrent()

		try {
			timed(label) { round -> drive(round) }
		} finally {
			job.cancel()
			scheduler.runCurrent()
		}
	}

	/**
	 * What the desktop service rebuilds on a preview push: the picker's lookups, which a positions-only push
	 * such as a Grab's skips, and the thumbnailer, which every push updates.
	 *
	 * @param PuppetModel       model    The committed model.
	 * @param List<PuppetModel> previews The drives' preview models, oldest first.
	 */
	private fun probePushRebuilds(model: PuppetModel, previews: List<PuppetModel>) {
		timed("C2 picker query rebuild (indices, uvs, names, atlas keys) [per push, UI thread]") { round ->
			val preview = previews[round % previews.size]
			preview.pickableIndicesByDrawable()
			preview.pickableUvsByDrawable()
			preview.partNameByDrawable()
			preview.drawableNameByDrawable()
			preview.atlasKeyByDrawable()
		}
		val thumbnailer = DrawableThumbnailer(model, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false))
		timed("C3 DrawableThumbnailer.updateModel [per push, UI thread]") { round -> thumbnailer.updateModel(previews[round % previews.size]) }
	}

	/**
	 * The mesh overlay's derive over the whole selection: a fresh producer (every mesh's edges and flags,
	 * as on Edit entry), the same inputs again (a commit that moved positions only, which must hand back
	 * the same instance), and one mesh's selection changing back and forth (a click or a brush stamp).  Then
	 * the wireframe's derive over every shown mesh: a fresh producer in Object mode, the same inputs again,
	 * and a fresh producer in Edit mode over one mesh's cage with the wireframe of every other shown mesh.
	 *
	 * @param PuppetModel   model         The committed model.
	 * @param MeshSelection meshSelection The whole-selection mesh selection.
	 */
	private fun probeOverlayDerive(model: PuppetModel, meshSelection: MeshSelection) {
		val sizes = MeshOverlaySizes(3.5f, 1f, 2.5f)
		timed("A2 mesh overlay derive, cold (every mesh's edges and flags) [on Edit entry]", 3) {
			EditMeshOverlayProducer().produce(EditorMode.Edit, meshSelection, model, sizes)
		}
		val producer = EditMeshOverlayProducer()
		val first = producer.produce(EditorMode.Edit, meshSelection, model, sizes)
		val warm = timed("A2w mesh overlay derive, warm (nothing it shows changed) [per positions-only commit]") { producer.produce(EditorMode.Edit, meshSelection, model, sizes) }
		report("A2w handed back the same instance: ${warm === first}")
		val firstId = meshSelection.drawableIds.first()
		val trimmed = meshSelection.copy(elementsByOwner = meshSelection.elementsByOwner + (ElementOwner.Drawable(firstId) to meshSelection.elementsOf(firstId).drop(1).toSet()))
		timed("A2s mesh overlay derive, one mesh's selection changed [per click or brush stamp]") { round ->
			producer.produce(EditorMode.Edit, if (round % 2 == 0) trimmed else meshSelection, model, sizes)
		}

		val shown = model.visibleDrawableIds()
		timed("A3 wireframe derive, cold (every shown mesh's edges, Object mode) [on the first area asking]", 3) {
			EditMeshOverlayProducer().produce(EditorMode.Object, meshSelection, model, sizes, wireframeOver = shown)
		}
		val wireframeProducer = EditMeshOverlayProducer()
		val firstWireframe = wireframeProducer.produce(EditorMode.Object, meshSelection, model, sizes, wireframeOver = shown)
		val warmWireframe = timed("A3w wireframe derive, warm (nothing it shows changed) [per commit in Object mode]") { wireframeProducer.produce(EditorMode.Object, meshSelection, model, sizes, wireframeOver = shown) }
		report("A3w handed back the same instance: ${warmWireframe === firstWireframe}")
		val oneMesh = MeshSelection(listOf(ElementOwner.Drawable(firstId)), ElementOwner.Drawable(firstId), meshSelection.selectMode, mapOf(ElementOwner.Drawable(firstId) to meshSelection.elementsOf(firstId)), null)
		timed("A3e one mesh's cage plus the wireframe of every other shown mesh, cold [on Edit entry with an area asking]", 3) {
			EditMeshOverlayProducer().produce(EditorMode.Edit, oneMesh, model, sizes, wireframeOver = shown)
		}
	}

	/** The frame image conversion every rendered frame pays on the render thread. */
	private fun probeFrameImage() {
		val rgba = ByteArray(areaWidth * areaHeight * 4)
		timed("F1 rgbaToImageBitmap ${areaWidth}x$areaHeight [per rendered frame, render thread]") {
			rgbaToImageBitmap(rgba, areaWidth, areaHeight, RgbaAlphaType.Opaque)
		}
	}

	/**
	 * Prints the rig's size: what the rows below are over.
	 *
	 * @param PuppetModel model The loaded model.
	 */
	private fun describeModel(model: PuppetModel) {
		val meshed = model.drawables.filter { drawable -> drawable.mesh != null }
		val warpIds = model.deformers.filterIsInstance<Deformer.Warp>().map { deformer -> deformer.id }.toSet()
		val rotationIds = model.deformers.filterIsInstance<Deformer.Rotation>().map { deformer -> deformer.id }.toSet()
		report(
			"model: drawables=${model.drawables.size} meshed=${meshed.size} " +
				"vertices=${meshed.sumOf { drawable -> drawable.mesh!!.positions.size / 2 }} " +
				"triangles=${meshed.sumOf { drawable -> drawable.mesh!!.indices.size / 3 }} " +
				"deformers=${model.deformers.size} warpParented=${meshed.count { drawable -> drawable.parentDeformerId in warpIds }} " +
				"rotationParented=${meshed.count { drawable -> drawable.parentDeformerId in rotationIds }} " +
				"unparented=${meshed.count { drawable -> drawable.parentDeformerId == null }} " +
				"keyed=${meshed.count { drawable -> drawable.geometryGrid != null }}",
		)
	}

	/**
	 * A camera that fits every rest mesh into the area, in the renderer's world frame (model y negated),
	 * so the drive rows run under the camera an area showing the whole rig would have.
	 *
	 * @param PuppetModel model The loaded model.
	 * @return ViewportCamera The fitted camera.
	 */
	private fun fitCamera(model: PuppetModel): ViewportCamera {
		var minX = Float.MAX_VALUE
		var minWorldZ = Float.MAX_VALUE
		var maxX = -Float.MAX_VALUE
		var maxWorldZ = -Float.MAX_VALUE

		for (drawable in model.drawables) {
			val positions = drawable.mesh?.positions ?: continue
			var slot = 0

			while (slot + 1 < positions.size) {
				val worldZ = -positions[slot + 1]
				minX = minOf(minX, positions[slot])
				maxX = maxOf(maxX, positions[slot])
				minWorldZ = minOf(minWorldZ, worldZ)
				maxWorldZ = maxOf(maxWorldZ, worldZ)
				slot += 2
			}
		}

		return ViewportCamera.fit(ContentBounds(minX, minWorldZ, maxX - minX, maxWorldZ - minWorldZ), areaWidth, areaHeight)
	}

	/**
	 * The virtual pointer for one drive round: a different landing per round, so no drive is a no-op.
	 *
	 * @param Int round The round ordinal.
	 * @return Offset The pointer in area pixels.
	 */
	private fun pointerFor(round: Int): Offset = Offset(12f * (round + 1), 7f * (round + 1))

	/**
	 * Runs [block] [count] times, each timed, prints the row, and returns the last result.
	 *
	 * @param String   label The row label.
	 * @param Int      count How many timed runs; at least one.
	 * @param Function block The work, handed the round ordinal.
	 * @return TResult The last run's result.
	 */
	private fun <TResult> timed(label: String, count: Int = rounds, block: (Int) -> TResult): TResult {
		val times = ArrayList<Long>(count)
		var start = System.nanoTime()
		var last = block(0)
		times.add(System.nanoTime() - start)

		for (round in 1 until count) {
			start = System.nanoTime()
			last = block(round)
			times.add(System.nanoTime() - start)
		}

		stats(label, times)

		return last
	}

	/**
	 * Prints one row: the label with the min, median, and max over [nanos]; an empty list prints n=0.
	 *
	 * @param String     label The row label.
	 * @param List<Long> nanos The timed runs in nanoseconds.
	 */
	private fun stats(label: String, nanos: List<Long>) {
		if (nanos.isEmpty()) {
			report("%-${LABEL_WIDTH}s (n=0)".format(label))

			return
		}

		val sorted = nanos.sorted()
		report(
			"%-${LABEL_WIDTH}s min %8.1f ms  median %8.1f ms  max %8.1f ms  (n=%d)".format(
				label,
				sorted.first() / 1e6,
				sorted[sorted.size / 2] / 1e6,
				sorted.last() / 1e6,
				sorted.size,
			),
		)
	}

	/**
	 * Milliseconds elapsed since a nanoTime stamp, formatted for a row.
	 *
	 * @param Long startNanos The stamp.
	 * @return String The elapsed milliseconds with one decimal.
	 */
	private fun millisSince(startNanos: Long): String = "%.1f".format((System.nanoTime() - startNanos) / 1e6)

	/**
	 * Prints one tagged line.
	 *
	 * @param String line The line.
	 */
	private fun report(line: String) {
		println("$PROBE_TAG $line")
	}
}