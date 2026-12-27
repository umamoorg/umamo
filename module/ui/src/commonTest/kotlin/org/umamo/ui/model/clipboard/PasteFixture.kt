package org.umamo.ui.model.clipboard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.umamo.edit.EditorSession
import org.umamo.render.SourceArtRasters
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.model.repack.AtlasRepackReport

/**
 * What a paste into [session] lands through, with no page resolver and no progress.
 *
 * @param EditorSession    session The session.
 * @param CoroutineScope   scope   Where a pack launches.
 * @param SourceArtRasters art     The document's art; none by default, for a paste that packs nothing.
 * @param Function         report  Takes a pack's refusals, which fail the test unless it expects them.
 * @return AtlasRepackHost The host.
 */
internal fun pasteHost(
	session: EditorSession,
	scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
	art: SourceArtRasters = SourceArtRasters { null },
	report: (AtlasRepackReport) -> Unit = { refused -> error("the pack must not refuse: ${refused.refusals.joinToString { refusal -> refusal.tileName }}") },
): AtlasRepackHost =
	AtlasRepackHost(
		session = session,
		artRasters = art,
		sessionAtlasPages = null,
		premultipliedAlpha = false,
		scope = scope,
		report = report,
		rememberOptions = { _, _ -> },
	)