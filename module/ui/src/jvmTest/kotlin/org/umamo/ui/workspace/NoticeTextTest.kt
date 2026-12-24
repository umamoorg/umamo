package org.umamo.ui.workspace

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.change.WeightChange
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.history_unknown
import org.umamo.ui.resources.notice_edit_skin_weights_differ
import org.umamo.ui.resources.notice_import_skinning_kept
import org.umamo.ui.resources.notice_mesh_skinned
import org.umamo.ui.resources.notice_unknown
import org.umamo.ui.resources.notice_weights_group_not_drawn
import org.umamo.ui.resources.weights_options_limit
import org.umamo.ui.resources.weights_options_lock_active
import org.umamo.ui.resources.weights_options_weight
import org.umamo.ui.workspace.operationstrip.operatorParameterLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Pins that the notices a skinned mesh raises read their own messages: the refusal of a topology edit across
 * vertices weighted to different bones, Generate Mesh's count of the skinned drawables it skipped, and an import's
 * count of the glued meshes it could not merge.  A key the table does not map reads the generic message, which says
 * nothing of why.  The weight edits' notice, History labels, and strip row labels are pinned the same way.
 */
@OptIn(ExperimentalTestApi::class)
class NoticeTextTest {
	@Test
	fun theSkinNoticesReadTheirOwnMessages() =
		runComposeUiTest {
			var weightsDiffer = ""
			var weightsDifferMessage = ""
			var skinned = ""
			var skinnedMessage = ""
			var skinningKept = ""
			var skinningKeptMessage = ""
			var unknown = ""

			setContent {
				weightsDiffer = noticeText("notice.edit.skinWeightsDiffer")
				weightsDifferMessage = stringResource(Res.string.notice_edit_skin_weights_differ)
				skinned = noticeText("notice.mesh.skinned", listOf("3", "2"))
				skinnedMessage = stringResource(Res.string.notice_mesh_skinned, 3, 2)
				skinningKept = noticeText("notice.import.skinningKept", listOf("2"))
				skinningKeptMessage = stringResource(Res.string.notice_import_skinning_kept, 2)
				unknown = stringResource(Res.string.notice_unknown)
			}

			waitForIdle()

			assertEquals(weightsDifferMessage, weightsDiffer, "the topology refusal")
			assertEquals(skinnedMessage, skinned, "the Generate Mesh skip, with its two counts")
			assertEquals(skinningKeptMessage, skinningKept, "the import's unmerged chains, with their count")
			assertNotEquals(unknown, weightsDiffer, "probe sanity: not the generic message")
			assertNotEquals(unknown, skinned)
			assertNotEquals(unknown, skinningKept)
			assertNotEquals("", unknown, "probe sanity: the resources loaded")
		}

	/** The notice names the deformer it is handed, every weight edit has a History label of its own, and each strip row reads its own label. */
	@Test
	fun theWeightEditsReadTheirOwnNoticeHistoryLabelsAndStripRows() =
		runComposeUiTest {
			val drawableId = DrawableId("strip")
			val deformerId = DeformerId("bone")
			val changes =
				listOf(
					WeightChange.AddGroup(drawableId, deformerId),
					WeightChange.RemoveGroup(drawableId, deformerId),
					WeightChange.Assign(drawableId, VertexGroupRef.ParentShare),
					WeightChange.RemoveFromGroup(drawableId, deformerId),
					WeightChange.RemoveFromAllGroups(listOf(drawableId)),
					WeightChange.NormalizeAll(listOf(drawableId)),
					WeightChange.LimitTotal(listOf(drawableId)),
				)
			var notDrawn = ""
			var notDrawnMessage = ""
			var notDrawnOther = ""
			var unknownLabel = ""
			var labels = emptyList<String>()
			var rowLabels = emptyList<String>()
			var rowTexts = emptyList<String>()

			setContent {
				notDrawn = noticeText("notice.weights.groupNotDrawn", listOf("Tail Warp"))
				notDrawnMessage = stringResource(Res.string.notice_weights_group_not_drawn, "Tail Warp")
				notDrawnOther = noticeText("notice.weights.groupNotDrawn", listOf("Another"))
				unknownLabel = stringResource(Res.string.history_unknown)
				labels = changes.map { change -> changeLabel(change.labelKey) }
				rowLabels = listOf(WeightParameterKeys.WEIGHT, WeightParameterKeys.LIMIT, WeightParameterKeys.LOCK_ACTIVE).map { labelKey -> operatorParameterLabel(labelKey) }
				rowTexts = listOf(stringResource(Res.string.weights_options_weight), stringResource(Res.string.weights_options_limit), stringResource(Res.string.weights_options_lock_active))
			}

			waitForIdle()

			assertEquals(notDrawnMessage, notDrawn)
			assertTrue("Tail Warp" in notDrawn, "the notice names the deformer")
			assertNotEquals(notDrawn, notDrawnOther, "and names whichever it is handed")
			assertEquals(changes.size, labels.size)
			assertTrue(labels.none { label -> label == unknownLabel || label.isEmpty() }, "every weight edit has a label: $labels")
			assertEquals(labels.size, labels.distinct().size, "and no two share one: $labels")
			assertEquals(rowTexts, rowLabels, "Weight, Limit, and Lock Active each read their own label")
			assertEquals(rowLabels.size, rowLabels.distinct().size, "and no two share one: $rowLabels")
		}
}