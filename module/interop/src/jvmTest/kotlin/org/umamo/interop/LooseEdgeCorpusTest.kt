package org.umamo.interop

import org.umamo.interop.skinning.SkinningCorpus
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The loose edges of the corpus files that hold skinning chains, which are all the files whose meshes list an edge that
 * is a side of no triangle of their own.  Almost every one of those is a side in a neighboring segment, so once the chains
 * are joined what is left is what an author drew: 16 edges in one model, in either version of its file.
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