package org.umamo.ui.document

import org.umamo.format.uma.UmaWriterInfo
import org.umamo.ui.help.ProjectInfo

/**
 * The writer record this application stamps into every `.uma` it saves: the manifest's `writer` names
 * the app and the version, which is what a later reader shows for "made by a newer Umamo".
 * Do NOT attempt to localize the "Umamo" application name or pull in the app_name string.
 *
 * @return UmaWriterInfo The record.
 */
fun umamoWriterInfo(): UmaWriterInfo = UmaWriterInfo("Umamo", ProjectInfo.VERSION)