package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.Side
import org.umamo.runtime.model.SideMarkForm
import org.umamo.runtime.model.flippedSideName
import org.umamo.runtime.model.sideMarkOf
import org.umamo.runtime.model.sideOf
import org.umamo.runtime.model.unsuffixed
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reports corpus side-naming patterns against `SideNames.kt` and near misses the rule ignores.
 * Asserts that no model rests more matched L/R pairs with R further to +X, confirming L denotes the character's left.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no sample.
 */
class SideNameProbeTest {
	/** A way a name looks sided that the rule does not read. */
	private enum class NearMiss(val pattern: Regex) {
		/** A separated letter with digits after it: arm_L2. */
		LetterBeforeDigits(Regex("""[._\- ][lLrR]\d+$""")),

		/** A separated letter in the middle of the name: eye_L_open. */
		LetterInside(Regex("""[._\- ][lLrR][._\- ]""")),

		/** A capital L or R after a lower-case letter, before a capital, a digit, or the end: ArmL, EyeLOpen. */
		LetterNoSeparator(Regex("""[a-z][LR]($|[A-Z0-9])""")),

		/** The word left or right anywhere the rule does not look. */
		WordInside(Regex("""left|right""", RegexOption.IGNORE_CASE)),

		/** 左 or 右 anywhere the rule does not look. */
		CharacterInside(Regex("""[左右]""")),

		/** A side written another way: in kana, or as a full-width letter. */
		OtherScript(Regex("""ひだり|みぎ|[ＬＲ]""")),
	}

	/**
	 * What one kind of name holds across the corpus.
	 *
	 * @property String label The kind, as the report names it.
	 */
	private class Tally(val label: String) {
		var total = 0
		val byForm = IntArray(SideMarkForm.entries.size)
		val byNearMiss = IntArray(NearMiss.entries.size)
		val nearMissExamples = LinkedHashMap<NearMiss, LinkedHashSet<String>>()
		val wordExamples = LinkedHashSet<String>()

		/** How many names the rule reads. */
		val marked: Int get() = byForm.sum()

		/** How many names look sided and are not read. */
		val nearMisses: Int get() = byNearMiss.sum()

		/**
		 * Counts one name.
		 *
		 * @param String name The name or id.
		 */
		fun count(name: String) {
			total++
			val mark = sideMarkOf(name)

			if (mark != null) {
				byForm[mark.form.ordinal]++

				if (mark.form == SideMarkForm.Word) {
					wordExamples.add(name)
				}

				return
			}

			val stem = unsuffixed(name)
			val nearMiss = NearMiss.entries.firstOrNull { candidate -> candidate.pattern.containsMatchIn(stem) } ?: return
			byNearMiss[nearMiss.ordinal]++
			nearMissExamples.getOrPut(nearMiss) { LinkedHashSet() }.add(name)
		}

		/**
		 * The tally as one report line.
		 *
		 * @return String The line.
		 */
		fun line(): String {
			val forms = SideMarkForm.entries.joinToString { form -> "${form.name} ${byForm[form.ordinal]}" }
			val misses = NearMiss.entries.joinToString { nearMiss -> "${nearMiss.name} ${byNearMiss[nearMiss.ordinal]}" }

			return "$label: $total, $marked read ($forms), $nearMisses near misses ($misses)"
		}
	}

	@Test
	fun theCorpusNamesItsSidesAndRestsThemOnTheHalfTheRuleExpects() {
		val files = SkinningCorpus.cmo3Files

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no sample; the side names of the corpus are not counted")
		}

		val kinds = listOf("bone names", "deformer names", "deformer ids", "drawable names", "drawable ids", "part names", "part ids", "parameter names", "parameter ids")
		val totals = kinds.associateWith { kind -> Tally(kind) }
		var leftOnPlusX = 0
		var leftOnMinusX = 0
		var rightOnPlusX = 0
		var rightOnMinusX = 0
		var pairsLeftOnPlusX = 0
		var pairsLeftOnMinusX = 0
		var modelsAgreeing = 0
		var modelsDisagreeing = 0

		for (file in files) {
			val puppet = Cmo3Import.fromModelSource(Cmo3.read(file.readBytes()).root as? CModelSource ?: continue)
			val perFile = kinds.associateWith { kind -> Tally(kind) }
			val count = { kind: String, name: String ->
				totals.getValue(kind).count(name)
				perFile.getValue(kind).count(name)
			}

			puppet.deformers.forEach { deformer ->
				count("deformer names", deformer.name)
				count("deformer ids", deformer.id.raw)

				if (deformer is Deformer.Rotation) {
					count("bone names", deformer.name)
				}
			}
			puppet.drawables.forEach { drawable ->
				count("drawable names", drawable.name)
				count("drawable ids", drawable.id.raw)
			}
			puppet.parts.forEach { part ->
				count("part names", part.name)
				count("part ids", part.id.raw)
			}
			puppet.parameters.forEach { parameter ->
				count("parameter names", parameter.name)
				count("parameter ids", parameter.id.raw)
			}

			val halves = halvesOf(puppet)
			leftOnPlusX += halves[0]
			leftOnMinusX += halves[1]
			rightOnPlusX += halves[2]
			rightOnMinusX += halves[3]
			val pairs = pairsOf(puppet)
			pairsLeftOnPlusX += pairs[0]
			pairsLeftOnMinusX += pairs[1]

			if (pairs[0] > pairs[1]) {
				modelsAgreeing++
			} else if (pairs[1] > pairs[0]) {
				modelsDisagreeing++
			}

			val marked = perFile.values.sumOf { tally -> tally.marked }
			val nearMisses = perFile.values.sumOf { tally -> tally.nearMisses }
			println(
				"[side-names] ${file.nameWithoutExtension}: $marked read, $nearMisses near misses; marked art rests L on +X ${halves[0]}, L on -X ${halves[1]}, " +
					"R on +X ${halves[2]}, R on -X ${halves[3]}; of its pairs the L one is further to +X in ${pairs[0]} and the R one in ${pairs[1]}",
			)

			for (tally in perFile.values) {
				if (tally.marked > 0 || tally.nearMisses > 0) {
					println("[side-names]   ${tally.line()}")
				}

				for ((nearMiss, examples) in tally.nearMissExamples) {
					println("[side-names]     ${tally.label} ${nearMiss.name}: ${examples.take(EXAMPLES_SHOWN)}")
				}

				if (tally.wordExamples.isNotEmpty()) {
					println("[side-names]     ${tally.label} read as a word: ${tally.wordExamples.take(EXAMPLES_SHOWN)}")
				}
			}
		}

		println("[side-names] ${files.size} files")
		totals.values.forEach { tally -> println("[side-names] ${tally.line()}") }
		println("[side-names] marked art with a mesh: L on +X $leftOnPlusX, L on -X $leftOnMinusX, R on +X $rightOnPlusX, R on -X $rightOnMinusX")
		println("[side-names] pairs of marked art: the L one is further to +X in $pairsLeftOnPlusX and the R one in $pairsLeftOnMinusX; $modelsAgreeing models put L on +X, $modelsDisagreeing put it on -X")
		assertTrue(totals.values.sumOf { tally -> tally.total } > 0, "the corpus holds names")
		assertEquals(0, modelsDisagreeing, "no model rests more of its pairs with the R one to +X: a rig's L is the character's own left")
	}

	/**
	 * Counts matched L/R drawable pairs where the L drawable or R drawable rests further to +X.
	 *
	 * @param PuppetModel puppet The imported model.
	 * @return IntArray Counts for `[leftFurtherPlusX, rightFurtherPlusX]`.
	 */
	private fun pairsOf(puppet: PuppetModel): IntArray {
		val pairs = IntArray(2)
		val centers = HashMap<String, MutableList<Float>>()

		for (drawable in puppet.drawables) {
			val center = centerXOf(drawable.mesh?.positions) ?: continue
			centers.getOrPut(drawable.name) { ArrayList() }.add(center)
		}

		for ((name, ownCenters) in centers) {
			if (sideOf(name) != Side.Left || ownCenters.size != 1) {
				continue
			}

			val other = centers[flippedSideName(name)]?.singleOrNull() ?: continue

			if (ownCenters.single() > other) {
				pairs[0]++
			} else if (ownCenters.single() < other) {
				pairs[1]++
			}
		}

		return pairs
	}

	/**
	 * The mean x of a mesh's points.
	 *
	 * @param FloatArray? positions The interleaved points, or null for no mesh.
	 * @return Float? The mean x, or null with no points.
	 */
	private fun centerXOf(positions: FloatArray?): Float? {
		if (positions == null || positions.isEmpty()) {
			return null
		}

		var sum = 0.0

		for (componentIndex in positions.indices step 2) {
			sum += positions[componentIndex]
		}

		return (sum / (positions.size / 2)).toFloat()
	}

	/**
	 * Counts sided drawables on each half of the canvas, excluding those within [ON_THE_LINE_SHARE] of the origin.
	 *
	 * @param PuppetModel puppet The imported model.
	 * @return IntArray Counts for `[leftPlusX, leftMinusX, rightPlusX, rightMinusX]`.
	 */
	private fun halvesOf(puppet: PuppetModel): IntArray {
		val halves = IntArray(4)
		val onTheLine = puppet.canvasWidth * ON_THE_LINE_SHARE

		for (drawable in puppet.drawables) {
			val side = sideOf(drawable.name) ?: continue
			val offset = (centerXOf(drawable.mesh?.positions) ?: continue) - puppet.worldOriginX

			if (offset > onTheLine) {
				halves[if (side == Side.Left) 0 else 2]++
			} else if (offset < -onTheLine) {
				halves[if (side == Side.Left) 1 else 3]++
			}
		}

		return halves
	}

	private companion object {
		/** How many example names a report line lists. */
		const val EXAMPLES_SHOWN = 12

		/** How near the canvas's middle, as a share of its width, art counts as on the line. */
		const val ON_THE_LINE_SHARE = 0.01f
	}
}