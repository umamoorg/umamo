package org.umamo.ui.transform

import org.umamo.edit.ElementTopology
import org.umamo.edit.modifier.subdivideKind
import org.umamo.edit.modifier.subdivideLevels
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.interop.skinning.fitToCubism
import org.umamo.interop.skinning.liftMocSkinning
import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.skinShareWeightsOf
import org.umamo.runtime.modifier.ModifiedPuppet
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierProblemReason
import org.umamo.runtime.modifier.ModifierUse
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier
import org.umamo.runtime.modifier.RestPose
import org.umamo.runtime.modifier.withModifiersApplied
import org.umamo.testkit.skipTest
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The levels each puppet is subdivided to. */
private val probedLevels = listOf(1, 2)

/** The mesh sizes the vertex counts are compared with. */
private val comparedSizes = listOf(65_536L, 100_000L, 250_000L, 500_000L, 1_000_000L)

/** How many runs a timing is the median of. */
private const val TIMED_RUNS = 3

/** How far one of the rigger's own vertices may end up from where it was, in pixels, which is rounding alone. */
private const val OWN_VERTEX_TOLERANCE = 0.01

/** How far a midpoint may be drawn from the middle of its edge at the default pose, in pixels. */
private const val MIDPOINT_TOLERANCE = 0.1

/**
 * Corpus probe that puts Subdivide on every mesh of a real puppet.
 *
 * Checks that no art moves at rest, and that every mesh is either subdivided or reported.  Prints how far the midpoints
 * are from their places, how many vertices an export would take weight from, how long applying takes and what the result
 * weighs, and how large the meshes get.
 *
 * Reads `cmo3.sample` and optional comma-separated `subdivide.samples`, each a CMO3 or a MOC3; skips when neither exists.
 */
class SubdivideCorpusProbeTest {
	/**
	 * How far the art of one drawable moves at rest.
	 *
	 * @property Drawable     drawable  The drawable.
	 * @property String       chain     The kind of deformer chain it is under.
	 * @property List<Double> distances Per new vertex, how far it is drawn from the same point of the mesh as the rigger left it, in pixels.
	 */
	private class Movement(val drawable: Drawable, val chain: String, val distances: List<Double>) {
		val largest: Double = distances.maxOrNull() ?: 0.0
	}

	/** The ends of the vertices each drawable gained, from the last run that placed them. */
	private val endsById = HashMap<DrawableId, IntArray>()

	/** The app's answers for the default pose, keeping the ends of each mesh they are asked about. */
	private val recordingRestPose =
		object : RestPose by EvaluatedRestPose {
			override fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry {
				endsById[drawableId] = midpointEnds

				return EvaluatedRestPose.placeMidpoints(model, drawableId, split, midpointEnds)
			}
		}

	@Test
	fun subdividedPuppetsKeepTheirVerticesAndReportTheRest() {
		val samples =
			(listOfNotNull(System.getProperty("cmo3.sample")) + System.getProperty("subdivide.samples").orEmpty().split(','))
				.map { path -> File(path.trim()) }
				.filter { file -> file.isFile }
				.distinct()

		if (samples.isEmpty()) {
			skipTest("no cmo3.sample or subdivide.samples; skipping the Subdivide probe")
		}

		var subdividedTotal = 0

		for (sample in samples) {
			val model = load(sample)

			if (model.drawables.none { drawable -> drawable.mesh != null }) {
				report("${sample.name}: no meshes")

				continue
			}

			reportSizes(sample.name, model)

			reportLargestMesh(model)

			for (levels in probedLevels) {
				subdividedTotal += probe(sample.name, model, levels)
				endsById.clear()
			}
		}

		assertTrue(subdividedTotal > 0, "the samples must have some mesh to subdivide, or this probe measured nothing")
	}

	/**
	 * Opens a file as the app does, with its skinning chains merged into bone weights.
	 *
	 * @param File sample The CMO3 or MOC3 file.
	 * @return PuppetModel The puppet.
	 */
	private fun load(sample: File): PuppetModel =
		if (sample.extension == "moc3") {
			liftMocSkinning(restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(sample.readBytes()), null))).puppet
		} else {
			Cmo3Import.fromModelSource(Cmo3.read(sample.readBytes()).root as CModelSource, liftSkinning = true)
		}

	/**
	 * Prints how large each level would make the puppet and its meshes.
	 *
	 * @param String      name  The puppet's file name.
	 * @param PuppetModel model The puppet.
	 */
	private fun reportSizes(name: String, model: PuppetModel) {
		val meshes = model.drawables.filter { drawable -> drawable.mesh != null }
		report("$name: canvas ${model.canvasWidth.toInt()}x${model.canvasHeight.toInt()}, ${meshes.size} meshes, ${meshes.count { drawable -> drawable.skin != null }} skinned, ${model.glues.size} glues")

		for (levels in 0..subdivideLevels.range.last) {
			val counts = meshes.map { drawable -> vertexCountAfter(drawable.mesh!!, levels) }
			val keyformBytes = meshes.zip(counts).sumOf { (drawable, count) -> count * keyformCount(drawable) * 2 * Float.SIZE_BYTES }
			val over = comparedSizes.joinToString { size -> "$size: ${counts.count { count -> count > size }}" }
			report("  level $levels: ${counts.sum()} vertices, largest mesh ${counts.maxOrNull() ?: 0}, keyform offsets ${megabytes(keyformBytes)} MB, meshes over $over")
		}
	}

	/**
	 * Prints how long the largest mesh takes on its own at each level, and what it then weighs.
	 *
	 * @param PuppetModel model The puppet.
	 */
	private fun reportLargestMesh(model: PuppetModel) {
		val largest = model.drawables.maxBy { drawable -> drawable.mesh?.vertexCount ?: 0 }

		for (levels in subdivideLevels.range) {
			val stacked = withSubdivideOn(model, levels) { drawable -> drawable.id == largest.id }
			val heapBefore = usedHeap()
			var applied = apply(stacked)
			val heapHeld = usedHeap() - heapBefore
			val times = List(TIMED_RUNS) { timed { applied = apply(stacked) } }
			report("  '${largest.name}' alone at level $levels: ${applied.model.drawables.first { drawable -> drawable.id == largest.id }.mesh?.vertexCount} vertices, ${keyformCount(largest)} keyforms, ${milliseconds(times.sorted()[TIMED_RUNS / 2])} ms, holds ${megabytes(heapHeld)} MB")
			endsById.clear()
		}
	}

	/**
	 * Subdivides every mesh of a puppet and prints the measurements.
	 *
	 * @param String      name   The puppet's file name.
	 * @param PuppetModel model  The puppet.
	 * @param Int         levels The levels.
	 * @return Int How many meshes were subdivided.
	 */
	private fun probe(name: String, model: PuppetModel, levels: Int): Int {
		val stacked = withSubdivideOn(model, levels) { drawable -> drawable.mesh != null }
		val heapBefore = usedHeap()
		val firstStart = System.nanoTime()
		var applied = apply(stacked)
		val firstTime = System.nanoTime() - firstStart
		val heapHeld = usedHeap() - heapBefore
		val wholeTimes =
			List(TIMED_RUNS) {
				endsById.clear()
				timed { applied = apply(stacked) }
			}
		val largest = model.drawables.maxBy { drawable -> drawable.mesh?.vertexCount ?: 0 }
		val nudgedTimes = (1..TIMED_RUNS).map { run -> nudged(stacked, largest.id, run.toFloat()).let { changed -> timed { apply(changed, applied) } } }
		val unchangedTime = timed { apply(stacked, applied) }
		val busiestWarp = stacked.deformers.filterIsInstance<Deformer.Warp>().maxByOrNull { warp -> meshesUnder(stacked, warp) }

		report("  $name at level $levels: first run ${milliseconds(firstTime)} ms, warm ${milliseconds(wholeTimes.sorted()[TIMED_RUNS / 2])} ms, holds ${megabytes(heapHeld)} MB")
		report("    after the largest mesh moved (${largest.mesh?.vertexCount} vertices, ${keyformCount(largest)} keyforms): ${milliseconds(nudgedTimes.sorted()[TIMED_RUNS / 2])} ms; after nothing changed: ${milliseconds(unchangedTime)} ms")

		if (busiestWarp != null) {
			val reshapedTimes = (1..TIMED_RUNS).map { run -> reshaped(stacked, busiestWarp, run * 0.5f).let { changed -> timed { apply(changed, applied) } } }
			report("    after the warp over the most meshes changed (${meshesUnder(stacked, busiestWarp)}): ${milliseconds(reshapedTimes.sorted()[TIMED_RUNS / 2])} ms")
		}

		val reasons = applied.problems.groupingBy { problem -> describe(problem.reason) }.eachCount()
		val subdivided = applied.model.drawables.filter { drawable -> drawable.id in endsById }
		val failures = applied.problems.filter { problem -> problem.reason !is ModifierProblemReason.Refused }
		report("    ${subdivided.size} meshes subdivided, left alone: ${reasons.ifEmpty { "none" }}; glued pairs ${model.glues.sumOf { glue -> glue.pairs.size }} -> ${applied.model.glues.sumOf { glue -> glue.pairs.size }}, uneven seams ${applied.unevenSeams.size}")
		assertTrue(failures.isEmpty(), "$name at level $levels: ${failures.firstOrNull()}")
		assertEquals(model.drawables.count { drawable -> drawable.mesh?.let { mesh -> mesh.indices.isNotEmpty() || mesh.looseEdges.isNotEmpty() } == true }, subdivided.size + applied.problems.size, "$name: every mesh with an edge is subdivided or reported")

		for (drawable in subdivided) {
			assertEquals(vertexCountAfter(model.drawables.first { authored -> authored.id == drawable.id }.mesh!!, levels), drawable.mesh!!.vertexCount.toLong(), "$name: '${drawable.name}' has another vertex count than its edges call for")
		}

		checkMovement(name, model, applied.model)
		reportWeightLoss(model, applied.model)

		return subdivided.size
	}

	/**
	 * Checks that the art of the meshes seen at the default pose does not move, and prints how close it is.
	 *
	 * @param String      name     The puppet's file name.
	 * @param PuppetModel authored The puppet as the rigger left it.
	 * @param PuppetModel modified The subdivided puppet.
	 */
	private fun checkMovement(name: String, authored: PuppetModel, modified: PuppetModel) {
		val drawnBefore = CpuDeformationEvaluator().evaluate(authored, emptyMap())
		val worldAfter = CpuDeformationEvaluator().evaluate(modified, emptyMap()).worldPositions
		val movements = ArrayList<Movement>()

		for (drawable in modified.drawables) {
			val before = drawnBefore.worldPositions[drawable.id] ?: continue
			val after = worldAfter[drawable.id] ?: continue
			val ends = endsById[drawable.id] ?: continue
			val ownCount = before.size / 2

			for (vertexIndex in 0 until ownCount) {
				val moved = hypot((after[vertexIndex * 2] - before[vertexIndex * 2]).toDouble(), (after[vertexIndex * 2 + 1] - before[vertexIndex * 2 + 1]).toDouble())
				assertTrue(moved <= OWN_VERTEX_TOLERANCE, "$name: vertex $vertexIndex of '${drawable.name}' moved $moved px at rest")
			}

			if ((drawnBefore.opacity[drawable.id] ?: 0f) <= 0f) {
				continue
			}

			// Where each vertex would be drawn with the mesh left as it was: halfway along its edge, flat between the ends.
			val flat = before.copyOf(after.size)

			for (component in ends.indices step 2) {
				val target = before.size + component
				flat[target] = (flat[ends[component] * 2] + flat[ends[component + 1] * 2]) / 2
				flat[target + 1] = (flat[ends[component] * 2 + 1] + flat[ends[component + 1] * 2 + 1]) / 2
			}

			val distances = (ownCount until after.size / 2).map { vertexIndex -> hypot((after[vertexIndex * 2] - flat[vertexIndex * 2]).toDouble(), (after[vertexIndex * 2 + 1] - flat[vertexIndex * 2 + 1]).toDouble()) }
			movements.add(Movement(drawable, chainOf(authored, drawable), distances))
		}

		for ((chain, ofChain) in movements.groupBy { movement -> movement.chain }) {
			report("    moved at rest, $chain (${ofChain.size} meshes): ${summary(ofChain.flatMap { movement -> movement.distances })}")
		}

		val furthest = movements.maxByOrNull { movement -> movement.largest } ?: return
		assertTrue(furthest.largest <= MIDPOINT_TOLERANCE, "$name: a midpoint of '${furthest.drawable.name}' (${furthest.chain}) is ${furthest.largest} px off its edge at rest")
	}

	/**
	 * Prints how many vertices an export would take weight from, before and after.
	 *
	 * @param PuppetModel authored The puppet as the rigger left it.
	 * @param PuppetModel modified The subdivided puppet.
	 */
	private fun reportWeightLoss(authored: PuppetModel, modified: PuppetModel) {
		for (before in authored.drawables) {
			if (before.skin == null) {
				continue
			}

			val after = modified.drawables.first { drawable -> drawable.id == before.id }
			report("    weights of '${before.name}': ${weightLoss(authored, before)} -> ${weightLoss(modified, after)}")
		}
	}

	/**
	 * What an export would take from one drawable's weights, in words.
	 *
	 * @param PuppetModel model    The puppet.
	 * @param Drawable    drawable The skinned drawable.
	 * @return String The vertices that lose weight out of all of them, and how much they lose.
	 */
	private fun weightLoss(model: PuppetModel, drawable: Drawable): String {
		val mesh = drawable.mesh ?: return "no mesh"
		val shares = skinShareWeightsOf(model, drawable) ?: return "no shares"
		val before = shares.weights.map { weights -> weights.copyOf() }
		val fit = shares.fitToCubism(mesh.indices)
		val losing = (fit.limitedVertices + fit.reducedVertices).distinct()
		val lost = losing.map { vertexIndex -> shares.weights.indices.sumOf { share -> maxOf(0.0, heldWeight(before[share][vertexIndex]) - heldWeight(shares.weights[share][vertexIndex])) } }

		return "${losing.size} of ${mesh.vertexCount} vertices (over two shares ${fit.limitedVertices.size}, for a triangle ${fit.reducedVertices.size})" +
			if (lost.isEmpty()) "" else ", losing ${summary(lost)}"
	}

	/**
	 * A share's weight on a vertex, 0 where it does not hold the vertex.
	 *
	 * @param Float weight The weight, NaN for none.
	 * @return Double The weight.
	 */
	private fun heldWeight(weight: Float): Double = if (weight.isNaN()) 0.0 else weight.toDouble()

	/**
	 * Applies the puppet's modifiers as the viewport will.
	 *
	 * @param PuppetModel     model    The puppet.
	 * @param ModifiedPuppet? previous The last result, or null for a run over everything.
	 * @return ModifiedPuppet The result.
	 */
	private fun apply(model: PuppetModel, previous: ModifiedPuppet? = null): ModifiedPuppet = model.withModifiersApplied(mapOf(subdivideKind.id to subdivideKind), ModifierUse.Viewport, recordingRestPose, previous)

	/**
	 * Puts one Subdivide on some drawables.
	 *
	 * @param PuppetModel model  The puppet.
	 * @param Int         levels The levels.
	 * @param Function    isIn   Whether a drawable gets one.
	 * @return PuppetModel The puppet with the modifiers.
	 */
	private fun withSubdivideOn(model: PuppetModel, levels: Int, isIn: (Drawable) -> Boolean): PuppetModel {
		val stack = listOf(ObjectModifier(ModifierId("subdivide"), subdivideKind.id, "Subdivide", settings = mapOf(subdivideLevels.name to ModifierValue.Number(levels.toDouble()))))

		return model.copy(drawables = model.drawables.map { drawable -> if (isIn(drawable)) drawable.copy(modifiers = stack) else drawable })
	}

	/**
	 * Moves one mesh's base, as an edit of its vertices does.
	 *
	 * @param PuppetModel model      The puppet.
	 * @param DrawableId  drawableId The drawable.
	 * @param Float       distance   How far to move it.
	 * @return PuppetModel The puppet with that mesh moved.
	 */
	private fun nudged(model: PuppetModel, drawableId: DrawableId, distance: Float): PuppetModel =
		model.copy(
			drawables =
				model.drawables.map { drawable ->
					val mesh = drawable.mesh

					if (drawable.id == drawableId && mesh != null) {
						val moved = FloatArray(mesh.positions.size) { component -> mesh.positions[component] + distance }
						drawable.copy(mesh = DrawableMesh(moved, mesh.localPositions, mesh.uvs, mesh.indices, mesh.looseEdges, mesh.defaultPositions))
					} else {
						drawable
					}
				},
		)

	/**
	 * How many meshes have a deformer among those above them.
	 *
	 * @param PuppetModel model    The puppet.
	 * @param Deformer    deformer The deformer.
	 * @return Int The number of drawables.
	 */
	private fun meshesUnder(model: PuppetModel, deformer: Deformer): Int = model.drawables.count { drawable -> drawable.parentDeformerId?.let { parentId -> model.deformerChain(parentId) }.orEmpty().any { above -> above.id == deformer.id } }

	/**
	 * Moves the first lattice point of a warp in all its keyforms.
	 *
	 * @param PuppetModel   model    The puppet.
	 * @param Deformer.Warp warp     The warp.
	 * @param Float         distance How far to move it.
	 * @return PuppetModel The puppet with that warp changed.
	 */
	private fun reshaped(model: PuppetModel, warp: Deformer.Warp, distance: Float): PuppetModel {
		val grid = warp.geometryGrid ?: return model
		val moved = KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(cell.form.controlPoints.copyOf().also { points -> points[0] += distance })) })

		return model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == warp.id) warp.copy(geometryGrid = moved) else deformer })
	}

	/**
	 * How many vertices a mesh has after some levels, whatever the limit.
	 *
	 * @param DrawableMesh mesh   The mesh.
	 * @param Int          levels The levels.
	 * @return Long The vertex count.
	 */
	private fun vertexCountAfter(mesh: DrawableMesh, levels: Int): Long {
		var vertices = mesh.vertexCount.toLong()
		var edges = ElementTopology.ofMesh(mesh).edgeEndpoints.size / 2L
		var triangles = mesh.indices.size / 3L

		repeat(levels) {
			vertices += edges
			edges = edges * 2 + triangles * 3
			triangles *= 4
		}

		return vertices
	}

	/**
	 * How many sets of vertex offsets a drawable keeps.
	 *
	 * @param Drawable drawable The drawable.
	 * @return Int Its keyforms and the forms of its blend shapes.
	 */
	private fun keyformCount(drawable: Drawable): Int = (drawable.geometryGrid?.cells?.size ?: 0) + drawable.blendShapes.sumOf { binding -> binding.forms.count { form -> form != null } }

	/**
	 * The kind of deformer chain a drawable is under.
	 *
	 * @param PuppetModel model    The puppet.
	 * @param Drawable    drawable The drawable.
	 * @return String "skinned", "under a warp", "under bones", or "under nothing".
	 */
	private fun chainOf(model: PuppetModel, drawable: Drawable): String {
		val above = drawable.parentDeformerId?.let { parentId -> model.deformerChain(parentId) }.orEmpty()

		return when {
			drawable.skin != null -> "skinned"
			above.any { deformer -> deformer is Deformer.Warp } -> "under a warp"
			above.isNotEmpty() -> "under bones"
			else -> "under nothing"
		}
	}

	/**
	 * Why a modifier left a mesh alone.
	 *
	 * @param ModifierProblemReason reason The reason.
	 * @return String The reason in short.
	 */
	private fun describe(reason: ModifierProblemReason): String = if (reason is ModifierProblemReason.Refused) reason.messageKey.substringAfterLast('.') else reason.toString()

	/**
	 * How many there are, their median, 99th percentile, and largest.
	 *
	 * @param List<Double> values The values.
	 * @return String The summary.
	 */
	private fun summary(values: List<Double>): String {
		if (values.isEmpty()) {
			return "n 0"
		}

		val sorted = values.sorted()
		val percentile = { fraction: Double -> sorted[((sorted.size - 1) * fraction).toInt()] }

		return String.format(Locale.ROOT, "n %d, p50 %.3f, p99 %.3f, max %.3f", sorted.size, percentile(0.5), percentile(0.99), sorted.last())
	}

	/**
	 * Times one action.
	 *
	 * @param Function action What to time.
	 * @return Long The nanoseconds it took.
	 */
	private fun timed(action: () -> Unit): Long {
		val start = System.nanoTime()
		action()

		return System.nanoTime() - start
	}

	/**
	 * The heap in use once garbage is collected.
	 *
	 * @return Long The bytes.
	 */
	private fun usedHeap(): Long {
		repeat(3) { System.gc() }

		return Runtime.getRuntime().let { runtime -> runtime.totalMemory() - runtime.freeMemory() }
	}

	/**
	 * Formats a time.
	 *
	 * @param Long nanoseconds The time.
	 * @return String The milliseconds.
	 */
	private fun milliseconds(nanoseconds: Long): String = String.format(Locale.ROOT, "%.1f", nanoseconds / 1e6)

	/**
	 * Formats a size.
	 *
	 * @param Long bytes The size.
	 * @return String The megabytes.
	 */
	private fun megabytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f", bytes / 1e6)

	/**
	 * Prints one line of the report.
	 *
	 * @param String line The line.
	 */
	private fun report(line: String) = println("[subdivide] $line")
}