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

/** Output prefix for grepping probe rows from test logs. */
private const val PROBE_TAG = "[edit-grab-perf]"

/** Area ID used to key latches and modal transforms. */
private const val PROBE_AREA_ID = "edit-grab-perf"

/** Label column width for aligned timing rows. */
private const val LABEL_WIDTH = 86

/**
 * Print-only Edit-mode and Object-mode Grab performance probe on `moc3.perfSample` (modelF by default).
 * Measures UI-thread stage timings and skips without the corpus; run with `--info` or inspect
 * `build/test-results` to view output.
 */
class EditGrabPerfProbeTest {
	private val areaWidth = 1600
	private val areaHeight = 900
	private val rounds = 8
	private val sample: File? = System.getProperty("moc3.perfSample")?.let(::File)?.takeIf { it.isFile }

	/** Probes whole-selection Grab stages in Object mode and Edit mode. */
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

	/** Probes UV geometry cache, Edit overlay derive, and Object-mode island derive on a 4096-texel surface. */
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

		// Placement drive is omitted because MOC3 imports have no source tiles to place.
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
	 * Returns a copy of [uvs] shifted by a quarter texel of a 4096 surface.
	 *
	 * @param FloatArray uvs Source UV coordinates.
	 * @return FloatArray Shifted copy.
	 */
	private fun shiftedUvs(uvs: FloatArray): FloatArray = FloatArray(uvs.size) { componentIndex -> uvs[componentIndex] + if (componentIndex % 2 == 0) 1f / 16384 else -1f / 16384 }

	/**
	 * Probes Object-mode latch and drive timings.
	 *
	 * @param EditorSession            session Session in Object mode at neutral pose.
	 * @param ViewportCamera           camera  Area camera.
	 * @param IntSize                  size    Area size in pixels.
	 * @param MutableList<PuppetModel> pushed  Collects pushed preview models.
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
	 * Probes Edit-mode capture, overlay derive, latch, drive, rebuilds, and frame conversion timings.
	 *
	 * @param EditorSession            session Session before entering Edit mode.
	 * @param PuppetModel              model   Committed model.
	 * @param ViewportCamera           camera  Area camera.
	 * @param IntSize                  size    Area size in pixels.
	 * @param MutableList<PuppetModel> pushed  Collects pushed preview models.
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
	 * Times each stage of a single Edit-mode drive: operator application, inverse transform, and model fold.
	 *
	 * @param ModalTransformCapture                 transform       Shared gesture capture.
	 * @param Map<ElementOwner, OwnerWorldGeometry> geometryByOwner Captured world geometry per owner.
	 * @param PuppetModel                           model           Committed base model.
	 * @param ViewportCamera                        camera          Area camera.
	 * @param IntSize                               size            Area size in pixels.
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
	 * Times sequential and parallel [computeMeshDrive] variants for [request].
	 *
	 * @param String           prefix  Row label prefix (C1 for Edit mode, O2 for Object mode).
	 * @param MeshDriveRequest request Drive request.
	 */
	private fun probeComputes(prefix: String, request: MeshDriveRequest) {
		timed("${prefix}w   computeMeshDrive, sequential (a confirm's settle)") { computeMeshDrive(request) }
		timed("${prefix}p   computeMeshDriveParallel on Dispatchers.Default [the worker, off the UI thread]") {
			runBlocking(Dispatchers.Default) { computeMeshDriveParallel(request) }
		}
	}

	/**
	 * Builds Grab gesture parameters for a fixed pointer frame using a fresh rotation tracker.
	 *
	 * @param ModalTransformCapture transform Gesture capture supplying the anchor.
	 * @param ViewportCamera        camera    Area camera.
	 * @param IntSize               size      Area size in pixels.
	 * @return TransformGestureParameters Computed gesture parameters.
	 */
	private fun grabParameters(transform: ModalTransformCapture, camera: ViewportCamera, size: IntSize): TransformGestureParameters {
		val frame = TransformGestureFrame(transform.anchor, Offset.Zero, Offset(40f, 20f), null, camera, size)

		return gestureParameters(MeshOperatorKind.Grab, frame, RotationAngleTracker())
	}

	/**
	 * Times [drive] with [worker] attached to an unrun scheduler to measure UI-thread submission overhead.
	 *
	 * @param String           label  Row label.
	 * @param ModalDriveWorker worker Modal drive worker.
	 * @param Function         drive  Pointer event step given the round index.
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
	 * Times picker lookup rebuilds and thumbnail updates triggered by a preview push.
	 *
	 * @param PuppetModel       model    Committed model.
	 * @param List<PuppetModel> previews Preview models to cycle through.
	 */
	private fun probePushRebuilds(model: PuppetModel, previews: List<PuppetModel>) {
		timed("C2 picker query rebuild (indices, uvs, names, drawables) [per push, UI thread]") { round ->
			val preview = previews[round % previews.size]
			preview.pickableIndicesByDrawable()
			preview.pickableUvsByDrawable()
			preview.partNameByDrawable()
			preview.drawableNameByDrawable()
			preview.drawables.associateBy { drawable -> drawable.id }
		}
		val thumbnailer = DrawableThumbnailer(model, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false))
		timed("C3 DrawableThumbnailer.updateModel [per push, UI thread]") { round -> thumbnailer.updateModel(previews[round % previews.size]) }
	}

	/**
	 * Times [EditMeshOverlayProducer] cold, warm, selection-change, and wireframe derivations.
	 *
	 * @param PuppetModel   model         Committed model.
	 * @param MeshSelection meshSelection Whole-selection mesh selection.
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

	/** Times per-frame RGBA-to-ImageBitmap conversion on the render thread. */
	private fun probeFrameImage() {
		val rgba = ByteArray(areaWidth * areaHeight * 4)
		timed("F1 rgbaToImageBitmap ${areaWidth}x$areaHeight [per rendered frame, render thread]") {
			rgbaToImageBitmap(rgba, areaWidth, areaHeight, RgbaAlphaType.Opaque)
		}
	}

	/**
	 * Prints summary counts for [model].
	 *
	 * @param PuppetModel model Loaded model.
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
	 * Fits a camera to all rest meshes in world coordinates (model y negated).
	 *
	 * @param PuppetModel model Loaded model.
	 * @return ViewportCamera Fitted camera.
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
	 * Returns a distinct pointer position for [round].
	 *
	 * @param Int round Round index.
	 * @return Offset Pointer position in area pixels.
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