package org.umamo.ui.workspace

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.notice_edit_skin_weights_differ
import org.umamo.ui.resources.notice_mesh_skinned
import org.umamo.ui.resources.notice_unknown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Pins that the notices a skinned mesh raises read their own messages: the refusal of a topology edit across
 * vertices weighted to different bones, and Generate Mesh's count of the skinned drawables it skipped.  A key
 * the table does not map reads the generic message, which says nothing of why.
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
			var unknown = ""

			setContent {
				weightsDiffer = noticeText("notice.edit.skinWeightsDiffer")
				weightsDifferMessage = stringResource(Res.string.notice_edit_skin_weights_differ)
				skinned = noticeText("notice.mesh.skinned", listOf("3", "2"))
				skinnedMessage = stringResource(Res.string.notice_mesh_skinned, 3, 2)
				unknown = stringResource(Res.string.notice_unknown)
			}

			waitForIdle()

			assertEquals(weightsDifferMessage, weightsDiffer, "the topology refusal")
			assertEquals(skinnedMessage, skinned, "the Generate Mesh skip, with its two counts")
			assertNotEquals(unknown, weightsDiffer, "probe sanity: not the generic message")
			assertNotEquals(unknown, skinned)
			assertNotEquals("", unknown, "probe sanity: the resources loaded")
		}
}