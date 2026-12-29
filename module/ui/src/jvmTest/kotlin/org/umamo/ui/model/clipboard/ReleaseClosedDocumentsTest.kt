package org.umamo.ui.model.clipboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.DocumentKey
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.render.SourceArtRasters
import org.umamo.ui.transform.StructureTestRig
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/** Verifies that [ReleaseClosedDocuments] releases a document's art only when another document replaces it. */
@OptIn(ExperimentalTestApi::class)
class ReleaseClosedDocumentsTest {
	@Test
	fun aDocumentIsLetGoOfAsAnotherTakesItsPlace() =
		runComposeUiTest {
			val session = EditorSession(StructureTestRig.model())
			val art = SourceArtRasters { null }
			val objects = assertNotNull(session.model.value.objectCopyOf(listOf<SelectionTarget>(StructureTestRig.drawable("left"))))
			val clipboard = EditorClipboard()
			var open: DocumentKey? by mutableStateOf(session.documentKey)
			var unrelated by mutableStateOf(0)
			setContent {
				unrelated
				ReleaseClosedDocuments(open, clipboard, rememberCoroutineScope())
			}
			clipboard.content = ClipboardContent.Objects(objects, session.documentKey, art)
			unrelated++
			waitForIdle()
			assertSame(art, assertIs<ClipboardContent.Objects>(clipboard.content).art, "the document is still open")

			open = DocumentKey()
			waitUntil { assertIs<ClipboardContent.Objects>(clipboard.content).art !== art }
			assertNotSame(art, assertIs<ClipboardContent.Objects>(clipboard.content).art)
			assertSame(objects, assertIs<ClipboardContent.Objects>(clipboard.content).objects)
		}
}