package org.umamo.ui.viewport

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.workspace.commands.inMemorySettings

/**
 * The application's brush settings at their bundled values, for a case that is not about storing them: its scope is
 * over, so no change is ever written.
 *
 * @return BrushSettingsStore The store.
 */
internal fun bundledBrushSettings(): BrushSettingsStore =
	BrushSettingsStore(inMemorySettings(runBlocking { defaultSettingsJson() }), CoroutineScope(Job().apply { cancel() }))