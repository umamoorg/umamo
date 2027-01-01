package org.umamo.ui.viewport.viewport2d

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.BrushMesh
import org.umamo.edit.brush.BrushPass
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.brush.brushCoverage
import org.umamo.edit.brush.grabInfluences
import org.umamo.edit.brush.grabParameters
import org.umamo.edit.brush.nearestPiece
import org.umamo.edit.brush.pushed
import org.umamo.edit.brush.unfinishedStep
import org.umamo.edit.hasRelaxMethods
import org.umamo.edit.selectAllObjects
import org.umamo.edit.transform.applyOperator
import org.umamo.edit.transform.atlasPageEditFrame
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.format.moc3.Moc3
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.ContentBounds
import org.umamo.render.ViewportCamera
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.computeMeshDrive
import org.umamo.ui.transform.meshDriveJobs
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.gizmo.BrushCapture
import org.umamo.ui.viewport.gizmo.BrushGesture
import org.umamo.ui.viewport.gizmo.BrushStrokeRequest
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.circleSelection
import org.umamo.ui.viewport.gizmo.computeBrushStroke
import org.umamo.ui.viewport.gizmo.computeBrushStrokeParallel
import org.umamo.ui.viewport.gizmo.mapInBalancedChunks
import org.umamo.ui.viewport.uv.UvBrushTarget
import java.io.File
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test

/** Output prefix for grepping probe rows from test logs. */
private const val BRUSH_PROBE_TAG = "[brush-perf]"

/** The viewport the probe transforms in. */
private const val PROBE_AREA = "brush-perf"

/** The side in texels of the page the probe lays every mesh's UVs over. */
private const val PROBE_PAGE_SIDE = 4096

/**
 * Print-only timing probe for brush evaluation and Circle select on `moc3.perfSample` (modelF by default), centered on the
 * densest vertex cluster.  Skips without the corpus; run with `--info` or read `build/test-results` for the rows.
 */
class BrushPerfProbeTest {
	private val rounds = 40
	private val sample: File? = System.getProperty("moc3.perfSample")?.let(::File)?.takeIf { it.isFile }

	/** Times a single pointer event for Grab and Push strokes at default and large radii. */
	@Test
	fun probeOneEventOfAStroke() {
		val model = restModel()
		val worlds = captureDrawableWorlds(model, emptyMap(), model.drawables.map { drawable -> drawable.id })
		val meshByDrawable = model.drawables.associate { drawable -> drawable.id to drawable.mesh }
		val topologies = worlds.map { capture -> ElementTopology.ofMesh(meshByDrawable.getValue(capture.drawableId)!!) }

		fun build(): List<BrushMesh> = worlds.mapIndexed { meshIndex, capture -> BrushMesh(capture.world, topologies[meshIndex]) }
		val meshes = build()
		val worldPerPixel = 1f / fitZoom(meshes)
		report("${sample?.name}: ${meshes.size} meshes, ${meshes.sumOf { mesh -> mesh.positions.size / 2 }} points, one pixel is $worldPerPixel world units")
		timed("meshes for a stroke, at the press") { build() }

		for (radiusPx in listOf(40f, 200f)) {
			val radius = radiusPx * worldPerPixel
			val (x, y) = thickestPlace(meshes, radius)
			val reached = brushCoverage(meshes, x, y, radius, ProportionalFalloff.Smooth)
			report("$radiusPx px: ${reached.sumOf { coverage -> coverage.vertexIndices.size }} points in ${reached.size} meshes under the brush")
			timed("$radiusPx px, nearest piece, at the press") { nearestPiece(meshes, x, y) }

			val press = BrushSample(x, y, radius)

			for (connectedOnly in listOf(false, true)) {
				val suffix = if (connectedOnly) ", Connected Only" else ""
				val grab = BrushStroke(listOf(press, BrushSample(x + radius, y, radius)), 1f, ProportionalFalloff.Smooth, connectedOnly)
				timed("$radiusPx px, Grab, one event$suffix") {
					grab.grabInfluences(meshes).mapIndexed { meshIndex, influences -> if (influences.isEmpty()) null else applyOperator(MeshOperatorKind.Grab, meshes[meshIndex].positions, emptyList(), grab.grabParameters(), influences) }
				}

				val piece = if (connectedOnly) nearestPiece(meshes, x, y) else null

				for (movePx in listOf(20f, 500f)) {
					val push = BrushStroke(listOf(press, BrushSample(x + movePx * worldPerPixel, y, radius)), 1f, ProportionalFalloff.Smooth, connectedOnly)
					timed("$radiusPx px, Push, one event of $movePx px, ${push.dabs().size} dabs$suffix") {
						val dabs = push.dabs()
						push.pushed(meshes, dabs + listOfNotNull(push.unfinishedStep(dabs)), piece)
					}

					if (!connectedOnly) {
						timed("$radiusPx px, Push, one event of $movePx px, in parallel") {
							val dabs = push.dabs()
							val steps = dabs + listOfNotNull(push.unfinishedStep(dabs))
							runBlocking(Dispatchers.Default) { mapInBalancedChunks(meshes, { mesh -> mesh.positions.size / 2 }) { mesh -> push.pushed(listOf(mesh), steps).single() } }
						}
					}
				}
			}
		}

		val long = BrushStroke(List(10_000) { sampleIndex -> BrushSample(sampleIndex * 0.5f, 0f, 40f) }, 1f, ProportionalFalloff.Smooth)
		timed("dabs of a stroke of 10,000 samples") { long.dabs() }
	}

	/** Times a Grab brush stroke across all meshes alongside an equivalent proportional Grab operator. */
	@Test
	fun probeAGrabStrokeBesideAGrab() {
		val session = EditorSession(restModel())
		session.selectAllObjects()
		session.setMode(EditorMode.Edit)
		check(session.mode.value == EditorMode.Edit) { "the sample's meshes must be editable" }
		val model = session.model.value
		timed("capture, every mesh, at a press before the overlay has recomposed") { captureEditGeometry(session) }
		val captured = captureEditGeometry(session)
		val pressed = brushCaptureOf(captured)
		val meshes = pressed.meshes
		val worldPerPixel = 1f / fitZoom(meshes)
		val camera = ViewportCamera(0f, 0f, 1f / worldPerPixel)

		for (radiusPx in listOf(40f, 200f)) {
			val radius = radiusPx * worldPerPixel
			val (x, y) = thickestPlace(meshes, radius)
			val press = BrushSample(x, y, radius)

			/** A stroke held at its press. */
			fun begun() = BrushGesture(BrushKind.Grab, pressed, BrushStroke(listOf(press), 1f, ProportionalFalloff.Smooth), radiusPx, camera)
			timed("$radiusPx px, the press, geometry at hand") { begun() }
			val stroke = begun()
			var isLarger = false
			timed("$radiusPx px, a new size, UI thread") {
				isLarger = !isLarger
				stroke.follow(press.copy(radius = if (isLarger) radius * 1.05f else radius), radiusPx)
			}
			val held = begun()
			held.follow(press.copy(x = x + radius), radiusPx)
			report("$radiusPx px: ${computeBrushStroke(held.request(model)).moved.sumOf { mesh -> mesh.moved.size }} points in ${computeBrushStroke(held.request(model)).moved.size} meshes")
			timed("$radiusPx px, Grab brush, compute and fold, in place (a release)") { computeBrushStroke(held.request(model)) }
			timed("$radiusPx px, Grab brush, compute and fold, the worker") { runBlocking(Dispatchers.Default) { computeBrushStrokeParallel(held.request(model)) } }

			val nearest = checkNotNull(nearestPoint(captured, x, y))
			session.setMeshSelection(MeshSelectionOps.add(MeshSelectionOps.clear(session.meshSelection.value), nearest.first, MeshElement.Vertex(nearest.second)))
			session.setProportionalEdit(ProportionalEditState(ProportionalFalloff.Smooth, radius))
			val transform = EditModalTransform(PROBE_AREA, session, {})
			session.beginMeshOperator(MeshOperatorKind.Grab, PROBE_AREA)
			timed("$radiusPx px, G with proportional editing, its start") { transform.begin(MeshOperatorKind.Grab, captured.geometries, session.meshSelection.value, captured.stage) }
			val capture = checkNotNull(transform.gesture.capture)
			val jobs = meshDriveJobs(capture.transform, capture.geometryByOwner, wholeMeshes = false)
			val grabbed = MeshDriveRequest(MeshOperatorKind.Grab, held.stroke.grabParameters(), jobs, null, model)
			report("$radiusPx px: G moves ${jobs.sumOf { job -> job.movedIndices.size }} points in ${jobs.size} meshes")
			timed("$radiusPx px, G, compute and fold, in place") { computeMeshDrive(grabbed) }
			timed("$radiusPx px, G, compute and fold, the worker") { runBlocking(Dispatchers.Default) { computeMeshDriveParallel(grabbed) } }
			session.clearMeshOperator()
			transform.end()
		}
	}

	/** Times the first and one late event of a long stroke that builds up, with its landing, and one change on the strip afterward. */
	@Test
	fun probeALongStrokeThatBuildsUp() {
		val session = EditorSession(restModel())
		session.selectAllObjects()
		session.setMode(EditorMode.Edit)
		val model = session.model.value

		val painted =
			(BrushKind.entries - BrushKind.Grab).flatMap { brush ->
				(if (brush.hasRelaxMethods) RelaxMethod.entries else listOf(RelaxMethod.Laplacian)).flatMap { method -> listOf(10f, 40f, 200f).map { radiusPx -> Triple(brush, method, radiusPx) } }
			}

		for ((brush, method, radiusPx) in painted) {
			// Captured anew, so the first event works out everything a fresh press does.
			timeALongStroke(brush, method, radiusPx, brushCaptureOf(captureEditGeometry(session)), model)
		}
	}

	/** Times the same long stroke over the UVs of every mesh, as if all of them were on one page, with what its press captures. */
	@Test
	fun probeALongStrokeOverUvs() {
		val session = EditorSession(restModel())
		session.selectAllObjects()
		session.setMode(EditorMode.Edit)
		val model = session.model.value
		val frame = atlasPageEditFrame(PROBE_PAGE_SIDE, PROBE_PAGE_SIDE)
		val geometries =
			model.drawables.mapNotNull { drawable ->
				drawable.mesh?.let { mesh -> GizmoMeshGeometry(ElementOwner.Drawable(drawable.id), ElementTopology.ofMesh(mesh), frame.displayPositions(mesh.uvs)) }
			}
		val target = UvBrushTarget(session, { geometries }, { frame }, { null })
		timed("UVs, what a press captures") { target.capture(BrushSettings(40f, 1f, ProportionalFalloff.Smooth)) }

		for (brush in BrushKind.entries) {
			for (method in if (brush.hasRelaxMethods) RelaxMethod.entries else listOf(RelaxMethod.Laplacian)) {
				for (radiusPx in listOf(40f, 200f)) {
					timeALongStroke(brush, method, radiusPx, target.capture(BrushSettings(radiusPx, 1f, ProportionalFalloff.Smooth)), model, surface = "UVs, ")
				}
			}
		}
	}

	/** Times every event of a long stroke of [brush] over [pressed], then its landing and the strip's rerun. */
	private fun <TShare : Any, TResult : Any> timeALongStroke(brush: BrushKind, method: RelaxMethod, radiusPx: Float, pressed: BrushCapture<TShare, TResult>, model: PuppetModel, surface: String = "") {
		val name = surface + if (brush.hasRelaxMethods) "$brush by $method" else "$brush"
		val meshes = pressed.meshes
		val worldPerPixel = 1f / fitZoom(meshes)
		val camera = ViewportCamera(0f, 0f, 1f / worldPerPixel)
		val radius = radiusPx * worldPerPixel
		val (x, y) = thickestPlace(meshes, radius)
		// Ten passes of 300 px, 20 px apart, reported every 10 px.
		val samples = List(300) { sampleIndex -> BrushSample(x + (if (sampleIndex / 30 % 2 == 0) sampleIndex % 30 else 29 - sampleIndex % 30) * 10f * worldPerPixel, y + sampleIndex / 30 * 20f * worldPerPixel, radius) }
		timed("$radiusPx px, $name, the press, geometry at hand") { BrushGesture(brush, pressed, BrushStroke(samples.take(1), 1f, ProportionalFalloff.Smooth, relaxMethod = method), radiusPx, camera) }
		val gesture = BrushGesture(brush, pressed, BrushStroke(samples.take(1), 1f, ProportionalFalloff.Smooth, relaxMethod = method), radiusPx, camera)
		val eventTimes =
			samples.dropLast(1).mapIndexed { sampleIndex, sample ->
				// The press is the first request, as it is for a brush that works in place.
				if (sampleIndex > 0) {
					gesture.follow(sample, radiusPx)
				}

				val request = gesture.request(model)
				val start = System.nanoTime()
				val result = runBlocking(Dispatchers.Default) { computeBrushStrokeParallel(request) }
				val elapsed = System.nanoTime() - start
				gesture.advanceTo(result)
				elapsed
			}
		val sorted = eventTimes.sorted()
		report("$radiusPx px, $name, every event of ${samples.size}, the worker: first %.2f ms, median %.2f ms, slowest %.2f ms, last %.2f ms".format(eventTimes.first() / 1e6, sorted[sorted.size / 2] / 1e6, sorted.last() / 1e6, eventTimes.last() / 1e6))
		gesture.follow(samples.last(), radiusPx)

		// A request works its dabs out once, so every timed run takes a fresh one.
		fun last() = gesture.request(model)

		fun whole() = BrushStrokeRequest(BrushPass(brush, gesture.stroke, meshes), pressed, model)
		report("$radiusPx px: ${gesture.stroke.dabs().size} dabs moved ${computeBrushStroke(last()).moved.sumOf { mesh -> mesh.moved.size }} points in ${computeBrushStroke(last()).moved.size} meshes")
		timed("$radiusPx px, $name, the last event, the worker") { runBlocking(Dispatchers.Default) { computeBrushStrokeParallel(last()) } }
		timed("$radiusPx px, $name, the last event, in place (a release)") { computeBrushStroke(last()) }
		timed("$radiusPx px, $name, the whole stroke, in place (the strip)") { computeBrushStroke(whole()) }
		timed("$radiusPx px, $name, the whole stroke, the worker") { runBlocking(Dispatchers.Default) { computeBrushStrokeParallel(whole()) } }
	}

	/** Finds the vertex nearest to `(x, y)` and its owning element container. */
	private fun nearestPoint(captured: EditGeometryCapture, x: Float, y: Float): Pair<ElementOwner, Int>? =
		captured.geometries
			.flatMap { owner -> List(owner.worldPosed.size / 2) { vertexIndex -> Triple(owner.owner, vertexIndex, hypot(owner.worldPosed[2 * vertexIndex] - x, owner.worldPosed[2 * vertexIndex + 1] - y)) } }
			.filter { (_, _, distance) -> distance.isFinite() }
			.minByOrNull { (_, _, distance) -> distance }
			?.let { (owner, vertexIndex) -> owner to vertexIndex }

	/** Times a single Circle select stroke event from an empty selection for each element domain. */
	@Test
	fun probeOneEventOfACircleStroke() {
		val model = restModel()
		val meshByDrawable = model.drawables.associate { drawable -> drawable.id to drawable.mesh }
		val geometries =
			captureDrawableWorlds(model, emptyMap(), model.drawables.map { drawable -> drawable.id })
				.map { capture -> GizmoMeshGeometry(ElementOwner.Drawable(capture.drawableId), ElementTopology.ofMesh(meshByDrawable.getValue(capture.drawableId)!!), capture.world) }
		val meshes = geometries.map { geometry -> BrushMesh(geometry.positions, geometry.topology) }
		val worldPerPixel = 1f / fitZoom(meshes)
		val (x, y) = thickestPlace(meshes, 40f * worldPerPixel)

		for (selectMode in MeshSelectMode.entries) {
			val seed = MeshSelection(owners = geometries.map { geometry -> geometry.owner }, selectMode = selectMode)

			for ((radiusPx, movePx) in listOf(40f to 0f, 40f to 20f, 40f to 500f, 5f to 0f, 5f to 500f)) {
				val press = BrushSample(x, y, radiusPx * worldPerPixel)
				// On the diagonal, where the box around the whole move holds the most it does not touch.
				val offset = movePx * worldPerPixel / sqrt(2f)
				val dabs = BrushStroke(listOf(press, press.copy(x = x + offset, y = y + offset)), 1f, ProportionalFalloff.Constant).dabs()
				timed("$radiusPx px, Circle, $selectMode, one event of $movePx px, ${dabs.size} dabs, ${circleSelection(seed, false, dabs, geometries).size} hit") { circleSelection(seed, false, dabs, geometries) }
			}
		}
	}

	/** The sample model with its meshes at rest in canvas space, or a skip when it is not there. */
	private fun restModel(): PuppetModel {
		val mocFile = sample ?: skipTest("moc3.perfSample not present; skipping perf probe")

		return restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(mocFile.readBytes()), null))
	}

	/** Returns the sampled vertex position with the most vertices inside [radius]. */
	private fun thickestPlace(meshes: List<BrushMesh>, radius: Float): Pair<Float, Float> {
		val places = meshes.map { mesh -> mesh.positions[0] to mesh.positions[1] }.filter { (x, y) -> x.isFinite() && y.isFinite() }

		return places.maxBy { (x, y) -> brushCoverage(meshes, x, y, radius, ProportionalFalloff.Constant).sumOf { coverage -> coverage.vertexIndices.size } }
	}

	/** The zoom that fits every mesh in a 1600 by 900 viewport. */
	private fun fitZoom(meshes: List<BrushMesh>): Float {
		val xs = meshes.flatMap { mesh -> mesh.positions.filterIndexed { slot, _ -> slot % 2 == 0 } }.filter { x -> x.isFinite() }
		val zs = meshes.flatMap { mesh -> mesh.positions.filterIndexed { slot, _ -> slot % 2 == 1 } }.filter { z -> z.isFinite() }

		return ViewportCamera.fit(ContentBounds(xs.min(), zs.min(), xs.max() - xs.min(), zs.max() - zs.min()), 1600, 900).zoom
	}

	/** Runs [block] for [rounds] iterations and prints min, median, and max durations. */
	private fun timed(label: String, block: () -> Any?) {
		val times =
			List(rounds) {
				val start = System.nanoTime()
				block()
				System.nanoTime() - start
			}.sorted()
		report("%-72s min %7.2f ms  median %7.2f ms  max %7.2f ms".format(label, times.first() / 1e6, times[times.size / 2] / 1e6, times.last() / 1e6))
	}

	/** Prints one tagged line. */
	private fun report(line: String) {
		println("$BRUSH_PROBE_TAG $line")
	}
}