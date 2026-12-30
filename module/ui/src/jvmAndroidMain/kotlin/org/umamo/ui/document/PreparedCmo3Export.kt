package org.umamo.ui.document

import org.umamo.format.cmo3.Cmo3Model
import org.umamo.interop.ExportReport

/**
 * A CMO3 export ready to serialize alongside its lowering report.
 *
 * [model] is always owned solely by this export (a working copy for CMO3-origin documents or a
 * freshly synthesized graph for others), leaving the open document untouched.
 *
 * @property Cmo3Model    model  The model to serialize.
 * @property ExportReport report Unrepresentable items surfaced to the user.
 */
class PreparedCmo3Export(val model: Cmo3Model, val report: ExportReport)