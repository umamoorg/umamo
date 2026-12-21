package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CRotationDeformerSource
import org.umamo.interop.cmo3.idStrOf
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.Cmo3ImportContext
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.testkit.skipTest
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Measures where a rotation deformer's handle points and how long it is, against the one thing the corpus offers to
 * compare it with: the next joint.  A bone's tail is its head plus its length along one of its own axes, and the
 * editor stores only the length (`CRotationDeformerSource.handleLengthOnCanvas`), so which axis is the handle's has to
 * be read off the data.  For every rotation deformer with exactly one child rotation deformer, the probe puts a handle
 * along each of the four candidate axes and reports how many point at the child's pivot, and how the handle's length
 * compares with the distance to it.
 *
 * It reports figures and asserts only that every stored length is a usable number: a rigger may point a handle
 * anywhere, so no distribution is a failure.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no sample.
 */
class BoneHandleProbeTest {
	/**
	 * A candidate for the axis a handle runs along, as a unit step in the deformer's own space, whose y grows down
	 * the canvas.
	 *
	 * @property String label The axis as the report names it.
	 * @property Float  stepX The step's x.
	 * @property Float  stepY The step's y.
	 */
	private enum class HandleAxis(val label: String, val stepX: Float, val stepY: Float) {
		Up("up (0, -1)", 0f, -1f),
		Down("down (0, 1)", 0f, 1f),
		Right("right (1, 0)", 1f, 0f),
		Left("left (-1, 0)", -1f, 0f),
	}

	/**
	 * One bone measured against its one child bone.
	 *
	 * @property Boolean                inChain       Whether the bone carries a segment of a skinning chain.
	 * @property Map<HandleAxis, Float> degreesByAxis The angle between each candidate handle and the direction to the
	 *   child's pivot, in degrees.
	 * @property Float                  lengthRatio   The distance to the child's pivot over the handle's length as the rest pose draws it.
	 */
	private class Measured(val inChain: Boolean, val degreesByAxis: Map<HandleAxis, Float>, val lengthRatio: Float)

	/**
	 * What one file's rotation deformers came to.
	 *
	 * @property String         name         The file name without its extension.
	 * @property Int            rotations    Its rotation deformers.
	 * @property Int            zeroLength   Those whose stored handle length is zero.
	 * @property Int            hiddenAtRest Those the rest pose does not draw, which have no handle to measure.
	 * @property Int            oneChild     Those with exactly one child rotation deformer.
	 * @property List<Measured> measured     The ones measured.
	 * @property List<Float>    lengths      Every stored handle length.
	 */
	private class FileFigures(
		val name: String,
		val rotations: Int,
		val zeroLength: Int,
		val hiddenAtRest: Int,
		val oneChild: Int,
		val measured: List<Measured>,
		val lengths: List<Float>,
	)

	@Test
	fun measuresEachHandleAgainstTheNextJoint() {
		val files = SkinningCorpus.cmo3Files

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no readable samples; skipping the bone handle probe")
		}

		val figures = ArrayList<FileFigures>()

		for (file in files) {
			val root = Cmo3.read(file).root as? CModelSource ?: continue
			figures.add(figuresOf(file.nameWithoutExtension, root))
		}

		val report = StringBuilder("## Bone handles, per file\n\n| File | Rotations | Zero length | Hidden at rest | One child bone | Measured | Length min / median / max |\n| --- | --- | --- | --- | --- | --- | --- |\n")

		for (file in figures) {
			val sorted = file.lengths.sorted()
			val spread = if (sorted.isEmpty()) "none" else "${sorted.first()} / ${sorted[sorted.size / 2]} / ${sorted.last()}"
			report.append("| ${file.name} | ${file.rotations} | ${file.zeroLength} | ${file.hiddenAtRest} | ${file.oneChild} | ${file.measured.size} | $spread |\n")
		}

		val measured = figures.flatMap { file -> file.measured }
		report.append("\n## Bone handles, which axis points at the next joint\n\n")
		report.append(axisTable("Every bone with one child bone", measured))
		report.append(axisTable("Bones carrying a skinning segment", measured.filter { bone -> bone.inChain }))
		report.append(axisTable("Other bones", measured.filter { bone -> !bone.inChain }))
		report.append(ratioLine("Every bone with one child bone", measured))
		report.append(ratioLine("Bones carrying a skinning segment", measured.filter { bone -> bone.inChain }))
		println(report)

		for (file in figures) {
			assertTrue(file.lengths.all { length -> length.isFinite() && length >= 0f }, "${file.name}: a stored handle length is negative or not a number")
		}
	}

	/**
	 * Surveys one file's rotation deformers.
	 *
	 * @param String       name The file name without its extension.
	 * @param CModelSource root The parsed model root.
	 * @return FileFigures The file's figures.
	 */
	private fun figuresOf(name: String, root: CModelSource): FileFigures {
		val context = Cmo3ImportContext(root)
		val puppet = Cmo3Import.fromModelSource(root)
		// CMO3: CRotationDeformerSource field handleLengthOnCanvas.
		val lengthById =
			context.deformerSources
				.filterIsInstance<CRotationDeformerSource>()
				.mapNotNull { source -> idStrOf(source.id)?.let { idStr -> DeformerId(idStr) to source.handleLengthOnCanvas } }
				.toMap()
		val rotations = puppet.deformers.filterIsInstance<Deformer.Rotation>()
		val childBones = rotations.groupBy { rotation -> rotation.parent }
		val chainBones = chainBonesOf(root, puppet)
		val measured = ArrayList<Measured>()
		var hiddenAtRest = 0
		var oneChild = 0

		for (rotation in rotations) {
			val length = lengthById[rotation.id] ?: continue
			val space = parentSpaceAt(puppet, rotation.id)

			if (space == null) {
				hiddenAtRest++

				continue
			}

			val child = childBones[rotation.id]?.singleOrNull() ?: continue
			oneChild++

			if (length <= 0f) {
				continue
			}

			val childHead = parentSpaceAt(puppet, child.id)?.localToWorld(floatArrayOf(0f, 0f)) ?: continue
			val local = FloatArray(2 + HandleAxis.entries.size * 2)

			for (axis in HandleAxis.entries) {
				local[2 + axis.ordinal * 2] = axis.stepX * length
				local[3 + axis.ordinal * 2] = axis.stepY * length
			}

			val world = space.localToWorld(local)
			val towardChildX = childHead[0] - world[0]
			val towardChildZ = childHead[1] - world[1]
			val distance = hypot(towardChildX, towardChildZ)

			if (distance < COINCIDENT_PIVOTS) {
				continue
			}

			val degreesByAxis =
				HandleAxis.entries.associateWith { axis ->
					degreesBetween(world[2 + axis.ordinal * 2] - world[0], world[3 + axis.ordinal * 2] - world[1], towardChildX, towardChildZ)
				}
			val drawnLength = hypot(world[2] - world[0], world[3] - world[1])
			measured.add(Measured(rotation.id in chainBones, degreesByAxis, distance / drawnLength))
		}

		return FileFigures(name, rotations.size, lengthById.values.count { length -> length == 0f }, hiddenAtRest, oneChild, measured, lengthById.values.toList())
	}

	/**
	 * The bones that carry a segment of one of the file's skinning chains: each segment's nearest rotation deformer.
	 *
	 * @param CModelSource root   The parsed model root.
	 * @param PuppetModel  puppet The imported puppet.
	 * @return Set<DeformerId> The bones.
	 */
	private fun chainBonesOf(root: CModelSource, puppet: PuppetModel): Set<DeformerId> {
		val parentByDrawable = puppet.drawables.associate { drawable -> drawable.id to drawable.parentDeformerId }
		val bones = HashSet<DeformerId>()

		for (chain in surveySkinning(root).chains) {
			for (segmentId in chain.segmentIds) {
				val parentId = parentByDrawable[segmentId] ?: continue
				puppet.deformerChain(parentId).firstOrNull { deformer -> deformer is Deformer.Rotation }?.let { bone -> bones.add(bone.id) }
			}
		}

		return bones
	}

	/**
	 * One table of how each candidate axis did over [bones].
	 *
	 * @param String         title The table's heading.
	 * @param List<Measured> bones The measured bones.
	 * @return String The table, or a line saying there were none.
	 */
	private fun axisTable(title: String, bones: List<Measured>): String {
		if (bones.isEmpty()) {
			return "### $title\n\nNone.\n\n"
		}

		val table = StringBuilder("### $title (${bones.size})\n\n| Axis | Within 1 degree | Within 5 degrees | Within 15 degrees | Median degrees |\n| --- | --- | --- | --- | --- |\n")

		for (axis in HandleAxis.entries) {
			val degrees = bones.map { bone -> bone.degreesByAxis.getValue(axis) }.sorted()
			table.append("| ${axis.label} | ${degrees.count { angle -> angle <= 1f }} | ${degrees.count { angle -> angle <= 5f }} | ${degrees.count { angle -> angle <= 15f }} | ${degrees[degrees.size / 2]} |\n")
		}

		return table.append('\n').toString()
	}

	/**
	 * One line on how the distance to the next joint compares with the handle's length over [bones].
	 *
	 * @param String         title What the line covers.
	 * @param List<Measured> bones The measured bones.
	 * @return String The line.
	 */
	private fun ratioLine(title: String, bones: List<Measured>): String {
		if (bones.isEmpty()) {
			return "- $title: none.\n"
		}

		val ratios = bones.map { bone -> bone.lengthRatio }.sorted()
		val near = ratios.count { ratio -> ratio in 0.95f..1.05f }

		return "- $title: next joint distance over handle length, min ${ratios.first()}, median ${ratios[ratios.size / 2]}, max ${ratios.last()}; $near of ${ratios.size} within 5% of 1.\n"
	}

	/**
	 * The angle between two vectors, in degrees from 0 to 180.
	 *
	 * @param Float firstX  The first vector's x.
	 * @param Float firstZ  The first vector's z.
	 * @param Float secondX The second vector's x.
	 * @param Float secondZ The second vector's z.
	 * @return Float The angle in degrees.
	 */
	private fun degreesBetween(firstX: Float, firstZ: Float, secondX: Float, secondZ: Float): Float {
		val cosine = (firstX * secondX + firstZ * secondZ) / (hypot(firstX, firstZ) * hypot(secondX, secondZ))

		return (acos(cosine.coerceIn(-1f, 1f).toDouble()) * 180.0 / PI).toFloat()
	}

	private companion object {
		/** How near two pivots must be, in canvas units, for the direction between them to mean nothing. */
		const val COINCIDENT_PIVOTS = 0.01f
	}
}