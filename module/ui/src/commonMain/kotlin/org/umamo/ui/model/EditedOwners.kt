package org.umamo.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.edit.EditorSession
import org.umamo.runtime.model.ElementOwner

/**
 * Returns the element owners currently being edited in [session], derived so point-selection
 * changes do not recompose the caller.
 *
 * @param EditorSession? session The open document's session, or null.
 * @return List<ElementOwner> The edited owners, or empty when no document is open or outside element modes.
 */
@Composable
internal fun rememberEditedOwners(session: EditorSession?): List<ElementOwner> {
	val meshSelection = session?.meshSelection?.collectAsState()
	val owners by remember(meshSelection) { derivedStateOf { meshSelection?.value?.owners.orEmpty() } }

	return owners
}