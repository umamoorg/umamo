package org.umamo.ui.model.clipboard

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.storage.OkioAppStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Pins when an editor looks for what another one copied: as it starts, and each time its window gets the focus. */
@OptIn(ExperimentalTestApi::class)
class FollowSharedClipboardTest {
	private class FocusableWindow : WindowInfo {
		override var isWindowFocused: Boolean by mutableStateOf(false)
	}

	private val storage = OkioAppStorage(FakeFileSystem(), "/config".toPath(), "/data".toPath(), "/cache".toPath())
	private val files = ClipboardFiles(storage)

	private fun idOf(number: Int): String = number.toString().padStart(32, '0')

	private fun copyElsewhere(number: Int) = files.writeIndex(ClipboardIndex(idOf(number), CopiedKind.Objects))

	private val EditorClipboard.heldId: String? get() = content?.let { held -> assertIs<ClipboardContent.InFile>(held).index.id }

	@Test
	fun itLooksAsItStartsAndWhenItsWindowGetsTheFocus() =
		runComposeUiTest {
			val window = FocusableWindow()
			val clipboard = EditorClipboard(ClipboardSharing(files, CoroutineScope(Dispatchers.Unconfined)))
			copyElsewhere(1)
			setContent {
				CompositionLocalProvider(LocalWindowInfo provides window) { FollowSharedClipboard(clipboard) }
			}
			waitUntil { clipboard.heldId == idOf(1) }

			copyElsewhere(2)
			waitForIdle()
			assertEquals(idOf(1), clipboard.heldId, "nothing is pasted in a window without the focus")
			window.isWindowFocused = true
			waitUntil { clipboard.heldId == idOf(2) }

			window.isWindowFocused = false
			waitForIdle()
			copyElsewhere(3)
			window.isWindowFocused = true
			waitUntil { clipboard.heldId == idOf(3) }
		}
}