package org.umamo.interop.skinning

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode
import org.umamo.runtime.model.skinProblems
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The lift over every MOC3 of the corpus that holds glue: a bake of a skinned project lifts the chains its project
 * holds, each under the id its part names with that part gone, as its project lifts them; a bake with only
 * hand-placed glue lifts nothing and reports nothing; and each lifted mesh lands where the bake's own segments and
 * glue put their copies.
 *
 * Corpus-gated: skips when `moc3.samples` holds no MOC3 with glue.
 */
class MocSkinLiftCorpusTest {
	@Test
	fun everyBakedChainLifts() {
		val mocFiles = SkinningCorpus.mocFiles

		if (mocFiles.isEmpty()) {
			skipTest("moc3.samples holds no MOC3 with glue; skipping the MOC3 lift")
		}

		val cmo3ByName = SkinningCorpus.files.associateBy { file -> file.name }
		val report =
			StringBuilder(
				"## Lifted bakes, per file\n\n" +
					"| File | CMO3 twin's chains | Chains lifted | Chains refused | Parts taken out | Under the project's id | Drawables | Glues | Poses | Copies compared | Worst ULP, pre-weld scale | Worst px |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		val liftedByFile = LinkedHashMap<String, Int>()
		val partsTakenOutByFile = LinkedHashMap<String, Int>()
		val underProjectIdByFile = LinkedHashMap<String, Int>()
		var overallWorstUlp = 0.0

		for (mocFile in mocFiles) {
			val puppet = mocFile.puppet
			val lift = liftMocSkinning(puppet)
			val lifted = lift.puppet
			val twin = cmo3ByName[mocFile.name]
			val segmentCount = lift.lifted.sumOf { chain -> chain.segmentIds.size }
			liftedByFile[mocFile.name] = lift.lifted.size

			for (refused in lift.refused) {
				failures.add("${mocFile.name}: ${refused.segmentIds.first().raw} is refused: ${refused.violations.take(3).map { violation -> violation.description }}")
			}

			// A bake holds its project's chains: the same segments, root first, glue by glue.
			if (twin != null && lift.lifted.map { chain -> chain.segmentIds }.toSet() != twin.survey.chains.map { chain -> chain.segmentIds }.toSet()) {
				failures.add("${mocFile.name}: lifts ${lift.lifted.size} chains where its project holds ${twin.survey.chains.size}, or other segments")
			}

			if (lifted.drawables.size != puppet.drawables.size - segmentCount + lift.lifted.size) {
				failures.add("${mocFile.name}: ${lifted.drawables.size} drawables after the lift")
			}

			if (lifted.glues.size != puppet.glues.size - (segmentCount - lift.lifted.size)) {
				failures.add("${mocFile.name}: ${lifted.glues.size} glues after the lift")
			}

			// A lifted drawable named after its segments' part stands in that part's place, and no other part leaves.
			val takenOut = lift.lifted.mapNotNull { chain -> chain.removedPartId }
			partsTakenOutByFile[mocFile.name] = takenOut.size

			if (lifted.parts.map { part -> part.id } != puppet.parts.map { part -> part.id }.filterNot { partId -> partId in takenOut }) {
				failures.add("${mocFile.name}: the lift changed the bake's parts beyond the ${takenOut.size} it took out")
			}

			for (chain in lift.lifted) {
				val removedPartId = chain.removedPartId ?: continue

				if (removedPartId.raw != chain.drawableId.raw + "_Skinning") {
					failures.add("${mocFile.name}: ${chain.drawableId.raw} took out ${removedPartId.raw}, which does not name it")
				}
			}

			// The same chain lifted from the project is the same drawable, by id.
			val projectIds = twin?.lifted?.liftedChains?.mapTo(HashSet()) { chain -> chain.drawableId }.orEmpty()
			val underProjectId = lift.lifted.count { chain -> chain.drawableId in projectIds }
			underProjectIdByFile[mocFile.name] = underProjectId

			val drawableIds = lifted.drawables.map { drawable -> drawable.id }
			val placedByParts = (lifted.parts.flatMap { part -> part.children } + lifted.rootChildren).filterIsInstance<OrgChild.Drawable>().map { child -> child.id }
			val placedByOrder = renderedIds(lifted.renderRoot)

			if (placedByParts.sortedBy { id -> id.raw } != drawableIds.sortedBy { id -> id.raw }) {
				failures.add("${mocFile.name}: the part tree places ${placedByParts.size} drawables of ${drawableIds.size}")
			}

			// The stored order placed every drawable of the bake once, and still does.
			if (renderedIds(puppet.renderRoot).size == puppet.drawables.size && placedByOrder.sortedBy { id -> id.raw } != drawableIds.sortedBy { id -> id.raw }) {
				failures.add("${mocFile.name}: the stored order places ${placedByOrder.size} drawables of ${drawableIds.size}")
			}

			if (lifted.drawables.any { drawable -> drawable.maskedBy.any { maskId -> maskId !in drawableIds } }) {
				failures.add("${mocFile.name}: a mask names a drawable that left")
			}

			val problems = lifted.drawables.flatMap { drawable -> drawable.skinProblems() }

			if (problems.isNotEmpty()) {
				failures.add("${mocFile.name}: ${problems.size} skin problems, first ${problems.first()}")
			}

			if (lift.lifted.isEmpty()) {
				report.append("| ${mocFile.name} | ${twin?.survey?.chains?.size ?: "no twin"} | 0 | ${lift.refused.size} | 0 | | ${puppet.drawables.size} | ${puppet.glues.size} | | | | |\n")

				if (lifted !== puppet) {
					failures.add("${mocFile.name}: nothing lifted, and the puppet changed")
				}

				continue
			}

			val poses = probePoses(puppet, drivingKeys(puppet, lift.lifted.flatMap { chain -> chain.segmentIds }), RANDOM_POSES, RANDOM_SEED)
			val parity = skinParityOf(puppet, lifted, lift.lifted, poses, PARITY_ULPS)
			overallWorstUlp = maxOf(overallWorstUlp, parity.worstUlp)
			report.append(
				"| ${mocFile.name} | ${twin?.survey?.chains?.size ?: "no twin"} | ${lift.lifted.size} | ${lift.refused.size} | ${takenOut.size} | ${if (twin == null) "no twin" else underProjectId} | ${puppet.drawables.size} -> ${lifted.drawables.size} | ${puppet.glues.size} -> ${lifted.glues.size} | " +
					"${poses.size} | ${parity.compared} | ${"%.2f".format(parity.worstUlp)} | ${parity.worstPixels} |\n",
			)

			if (parity.compared == 0 || parity.overBound > 0 || parity.oneBoneBitMismatches > 0 || parity.oneSided > 0) {
				failures.add("${mocFile.name}: ${parity.compared} copies compared, ${parity.overBound} over $PARITY_ULPS ULP, ${parity.oneBoneBitMismatches} one-bone coordinates off by a bit, ${parity.oneSided} shown on one side only")
			}
		}

		println(report)
		println("## Lifted bakes, worst parity\n\n- ${"%.2f".format(overallWorstUlp)} ULP against a bound of $PARITY_ULPS")
		assertTrue(failures.isEmpty(), "the MOC3 lift:\n" + failures.joinToString("\n"))

		if (!liftedByFile.keys.containsAll(EXPECTED_CHAINS.keys)) {
			skipTest("moc3.samples lacks some of the measured bakes; the per-file checks passed, the corpus totals were not checked")
		}

		assertEquals(EXPECTED_CHAINS, liftedByFile.filterValues { chains -> chains > 0 }, "the bakes that lift, and how many chains each")
		assertEquals(EXPECTED_PARTS_TAKEN_OUT, partsTakenOutByFile.filterKeys { name -> name in EXPECTED_CHAINS }, "the parts that leave with their chains")

		if (!cmo3ByName.keys.containsAll(EXPECTED_UNDER_PROJECT_ID.keys)) {
			skipTest("cmo3.probe lacks some of the measured projects; the bakes passed, and were not set beside their projects")
		}

		assertEquals(EXPECTED_UNDER_PROJECT_ID, underProjectIdByFile.filterKeys { name -> name in EXPECTED_UNDER_PROJECT_ID }, "the lifted drawables that carry the id their project's lift gives them")
	}

	/**
	 * The drawables a render tree places, in tree order.
	 *
	 * @param RenderGroup root The tree's root.
	 * @return List<DrawableId> The drawables.
	 */
	private fun renderedIds(root: RenderGroup): List<DrawableId> {
		val placed = ArrayList<DrawableId>()

		/**
		 * Collects a node's drawables.
		 *
		 * @param RenderNode node The node.
		 */
		fun collect(node: RenderNode) {
			when (node) {
				is RenderDrawable -> placed.add(node.id)
				is RenderGroup -> node.children.forEach(::collect)
			}
		}
		collect(root)

		return placed
	}

	private companion object {
		/** The bound, in units in the last place of the larger pre-weld copy, a skin vertex may sit from each welded copy. */
		const val PARITY_ULPS = 4.0

		/** The random poses added to the keyed ones. */
		const val RANDOM_POSES = 8

		/** The random poses' seed, fixed so a run repeats. */
		const val RANDOM_SEED = 0x5EED

		/** The bakes that hold skinning chains, and how many each holds; every other bake with glue lifts none. */
		val EXPECTED_CHAINS =
			mapOf(
				"EricaTamamo" to 2,
				"miku" to 3,
				"miku_verycursed" to 3,
				"modelD" to 4,
				"modelE" to 5,
				// No project of modelG is in the corpus to check its chain against.
				"modelG" to 1,
			)

		/**
		 * How many of each bake's chains took their part out.  miku_verycursed's bake still holds each chain's hidden
		 * original under the id the part names, so its three keep their parts.
		 */
		val EXPECTED_PARTS_TAKEN_OUT =
			mapOf(
				"EricaTamamo" to 2,
				"miku" to 3,
				"miku_verycursed" to 0,
				"modelD" to 4,
				"modelE" to 5,
				"modelG" to 1,
			)

		/**
		 * How many of each bake's lifted drawables carry the id the project's lift gives the same chain.
		 * miku_verycursed's project lifts each chain as its original, whose id the bake's lift finds taken.  One chain
		 * of modelE's project lifts as its root segment, its out-of-step original holding the id that the bake, which
		 * dropped that original, leaves free.
		 */
		val EXPECTED_UNDER_PROJECT_ID =
			mapOf(
				"EricaTamamo" to 2,
				"miku" to 3,
				"miku_verycursed" to 0,
				"modelD" to 4,
				"modelE" to 4,
			)
	}
}