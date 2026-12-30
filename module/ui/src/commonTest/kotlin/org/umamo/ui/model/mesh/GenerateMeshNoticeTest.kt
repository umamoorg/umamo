package org.umamo.ui.model.mesh

import org.umamo.interop.art.mesh.MeshFit
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies [generateMeshNoticeOf] priority order: actionable skips first, then glued-throughout,
 * then skinned, then other skips; and notices for raised budget or filled holes.
 */
class GenerateMeshNoticeTest {
	@Test
	fun drawablesGlueHoldsThroughoutAreNamedAfterTheActionableSkips() {
		val glued = DrawableId("glued")
		val over = DrawableId("over")
		val missing = DrawableId("missing")

		assertEquals(
			GenerateMeshNotice("notice.mesh.gluedThroughout", listOf("0", "1")),
			generateMeshNoticeOf(GenerateMeshOutcome.NothingGenerated(mapOf(glued to GenerateMeshSkipReason.GluedThroughout))),
		)
		assertEquals(
			GenerateMeshNotice("notice.mesh.overBudget", listOf("0", "1")),
			generateMeshNoticeOf(GenerateMeshOutcome.NothingGenerated(mapOf(glued to GenerateMeshSkipReason.GluedThroughout, over to GenerateMeshSkipReason.OverBudget))),
		)
		assertEquals(
			GenerateMeshNotice("notice.mesh.gluedThroughout", listOf("0", "1")),
			generateMeshNoticeOf(GenerateMeshOutcome.NothingGenerated(mapOf(glued to GenerateMeshSkipReason.GluedThroughout, missing to GenerateMeshSkipReason.NoRaster))),
		)
	}

	@Test
	fun drawablesWithBoneWeightsAreNamedAfterTheGluedOnes() {
		val skinned = DrawableId("skinned")
		val glued = DrawableId("glued")
		val missing = DrawableId("missing")

		assertEquals(
			GenerateMeshNotice("notice.mesh.skinned", listOf("0", "1")),
			generateMeshNoticeOf(GenerateMeshOutcome.NothingGenerated(mapOf(skinned to GenerateMeshSkipReason.Skinned))),
		)
		assertEquals(
			GenerateMeshNotice("notice.mesh.skinned", listOf("0", "1")),
			generateMeshNoticeOf(GenerateMeshOutcome.NothingGenerated(mapOf(skinned to GenerateMeshSkipReason.Skinned, missing to GenerateMeshSkipReason.NoRaster))),
			"a skip the rigger can do nothing about does not hide the one they can read",
		)
		assertEquals(
			GenerateMeshNotice("notice.mesh.gluedThroughout", listOf("0", "1")),
			generateMeshNoticeOf(GenerateMeshOutcome.NothingGenerated(mapOf(skinned to GenerateMeshSkipReason.Skinned, glued to GenerateMeshSkipReason.GluedThroughout))),
		)
	}

	@Test
	fun meshesThatNeededARaisedBudgetOrFilledHolesAreNamed() {
		val webbed = DrawableId("webbed")
		val empty = PuppetModel(parameters = emptyList(), parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList(), rootPartId = null)
		val refit = GenerateMeshOutcome.Generated(empty, null, listOf(webbed), emptyMap(), emptySet(), emptyMap(), mapOf(webbed to MeshFit(budget = null, holesFilled = true)))

		assertEquals(GenerateMeshNotice("notice.mesh.generatedRefit", listOf("1", "1")), generateMeshNoticeOf(refit))
	}
}