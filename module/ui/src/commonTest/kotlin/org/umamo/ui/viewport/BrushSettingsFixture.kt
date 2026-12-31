package org.umamo.ui.viewport

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.workspace.commands.inMemorySettings

/**
 * Returns a [BrushSettingsStore] seeded with the bundled defaults on a cancelled scope so writes are never persisted.
 *
 * @return BrushSettingsStore The store.
 */
internal fun bundledBrushSettings(): BrushSettingsStore =
	BrushSettingsStore(inMemorySettings(runBlocking { defaultSettingsJson() }), CoroutineScope(Job().apply { cancel() }))