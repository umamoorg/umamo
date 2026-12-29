package org.umamo.interop

import org.umamo.interop.skinning.SkinningCorpus
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies that after lifting skinning chains in the corpus, only authored loose edges remain
 * (neighboring segment triangle sides are no longer counted as loose).  Expects 16 edges in
 * `EricaTamamo` across both editor versions.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class LooseEdgeCorpusTest {
	@Test
	fun joiningTheChainsLeavesOnlyTheEdgesAnAuthorDrew() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the loose edges of the corpus")
		}

		for (file in files) {
			val lifted = file.lifted?.puppet ?: continue
			val edgesById = lifted.drawables.associate { drawable -> drawable.id.raw to (drawable.mesh?.looseEdges?.size ?: 0) / 2 }.filterValues { count -> count > 0 }

			assertEquals(if (file.name.startsWith(EDGED_MODEL)) EDGES_DRAWN else emptyMap(), edgesById, file.name)
		}
	}

	private companion object {
		/** The model with loose edges, saved by two versions of the editor under two names. */
		const val EDGED_MODEL = "EricaTamamo"

		/** How many loose edges each of its drawables has. */
		val EDGES_DRAWN = mapOf("ArtMesh99" to 1, "ArtMesh136" to 1, "Linework1" to 8, "Layer197" to 3, "Layer206" to 3)
	}
}