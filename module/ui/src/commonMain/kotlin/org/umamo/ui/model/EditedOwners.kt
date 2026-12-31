package org.umamo.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.edit.EditorSession
import org.umamo.runtime.model.ElementOwner

/**
 * The meshes, lattices, or bones [session] is editing, for what depends on their kind alone: selecting among their
 * points does not recompose the caller.
 *
 * @param EditorSession? session The open document's session, or null.
 * @return List<ElementOwner> What is being edited; empty with no document and outside the element modes.
 */
@Composable
internal fun rememberEditedOwners(session: EditorSession?): List<ElementOwner> {
	val meshSelection = session?.meshSelection?.collectAsState()
	val owners by remember(meshSelection) { derivedStateOf { meshSelection?.value?.owners.orEmpty() } }

	return owners
}