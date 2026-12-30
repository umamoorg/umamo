package org.umamo.ui.document

import org.umamo.format.uma.UmaWriterInfo
import org.umamo.ui.help.ProjectInfo

/**
 * Returns the writer record stamped into saved `.uma` manifests.  Keep `"Umamo"` verbatim rather than
 * localizing it through `app_name`.
 *
 * @return UmaWriterInfo The application name and version record.
 */
fun umamoWriterInfo(): UmaWriterInfo = UmaWriterInfo("Umamo", ProjectInfo.VERSION)