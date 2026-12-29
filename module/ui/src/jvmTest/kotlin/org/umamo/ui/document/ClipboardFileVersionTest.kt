package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.render.SourceArtRasters
import org.umamo.ui.model.clipboard.UnreadableCopyException
import org.umamo.ui.model.clipboard.copiedObjectsOf
import org.umamo.ui.model.clipboard.documentOf
import org.umamo.ui.model.clipboard.objectsIn
import org.umamo.ui.transform.StructureTestRig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Two running editors need not be of the same version. */
class ClipboardFileVersionTest {
	private val rig = StructureTestRig

	/** What this version would drop could be what the objects need, so none of them is pasted. */
	@Test
	fun copiedObjectsThisVersionCannotReadInFullAreRefused() =
		runBlocking {
			val objects = assertNotNull(rig.model().objectCopyOf(listOf(rig.drawable("left"))))
			val copied = copiedObjectsOf(objects)
			val document = documentOf(objects, SourceArtRasters { null })
			assertEquals(objects.targets, objectsIn(document, copied).first.targets, "probe: without the entry it is read")

			val failure = assertFailsWith<UnreadableCopyException> { objectsIn(withUnknownRequiredEntry(document), copied) }

			assertTrue("future/thing.json" in failure.message.orEmpty(), "${failure.message}")
		}
}