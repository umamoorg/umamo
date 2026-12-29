package org.umamo.editor.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.init
import org.umamo.storage.androidAppStorage
import org.umamo.ui.ProvideSettings
import org.umamo.ui.app.EditorApp
import org.umamo.ui.app.HostOpenRequests
import org.umamo.ui.app.rememberDocumentFileFor
import org.umamo.ui.app.rememberEditorSessionFor
import org.umamo.ui.app.rememberExitGuard
import org.umamo.ui.document.Document
import org.umamo.ui.document.newBlankDocument
import org.umamo.ui.theme.ProvideAppThemeFromSettings
import org.umamo.ui.theme.UmamoTheme

/**
 * Android entrypoint mounting the shared [EditorApp] shell over Android storage and settings.
 * Viewport areas currently render placeholders (`viewportServiceFactory = null`) until the GLES render service lands.
 */
class MainActivity : ComponentActivity() {
	/**
	 * Queue of documents handed over via VIEW intents (for example, opening a `.uma` from a file manager).
	 * Held on the activity so [onNewIntent] delivers to the running shell.
	 */
	private val openRequests = HostOpenRequests()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		// Read the launching intent only on a fresh start so recreation does not reopen it over the current document.
		if (savedInstanceState == null) {
			openFrom(intent)
		}

		// FileKit registers its activity-result launcher here, so initialize it before any file dialog runs.
		FileKit.init(this)
		val storage = androidAppStorage(this)
		setContent {
			// Settings load asynchronously on Android because there is no zero-window exit hazard.
			// Wrap content in UmamoTheme so LocalUmamoColors resolves to the active scheme.
			ProvideSettings(storage) {
				ProvideAppThemeFromSettings {
					UmamoTheme {
						// The editor always has a document: it starts in a new, empty one.
						var document by remember { mutableStateOf<Document?>(newBlankDocument()) }
						val session = rememberEditorSessionFor(document)
						val documentFile = rememberDocumentFileFor(document)
						val exitGuard = rememberExitGuard()
						// Route Back through the exit guard while dirty or while a save/export is in flight.
						// Android 8 to 11 destroy the root activity on Back.
						val dirty = session?.dirty?.collectAsState()?.value == true
						BackHandler(enabled = dirty || documentFile?.saving == true || exitGuard.workRunning) {
							exitGuard.request { finish() }
						}
						EditorApp(
							document = document,
							session = session,
							documentFile = documentFile,
							onOpen = { document = it },
							onExit = { finish() },
							exitGuard = exitGuard,
							// Placeholder viewports until the GLES puppet render service lands.
							viewportServiceFactory = null,
							openRequests = openRequests,
							storage = storage,
						)
					}
				}
			}
		}
	}

	/**
	 * Handles a VIEW intent delivered to the running singleTask activity through the shell's unsaved-changes guard.
	 *
	 * @param Intent intent The new intent.
	 */
	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		openFrom(intent)
	}

	/**
	 * Forwards a VIEW intent's document URI to the shell in the same format used by the recent-files list.
	 * URI grants are typically read-only and non-persistable, so Save may fail (use Save As).
	 *
	 * @param Intent? intent The intent to read.
	 */
	private fun openFrom(intent: Intent?) {
		if (intent?.action == Intent.ACTION_VIEW) {
			intent.data?.let { documentUri -> openRequests.request(documentUri.toString()) }
		}
	}
}