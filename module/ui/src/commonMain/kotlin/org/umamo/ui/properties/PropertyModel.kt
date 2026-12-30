package org.umamo.ui.properties

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.theme.UmamoIcon

/**
 * Immutable snapshot passed to property tabs and sections, rebuilt each recomposition from composition locals.
 *
 * @property PuppetModel      puppet       The open document's model.
 * @property Selection        selection    The current object-mode selection.
 * @property SelectionTarget? activeTarget The item driving per-item tabs (see `shownTargetOf`), or null.
 * @property EditorSession?   session      The session for editable controls, or null when no document is open.
 */
class PropertyContext(
	val puppet: PuppetModel,
	val selection: Selection,
	val activeTarget: SelectionTarget?,
	val session: EditorSession?,
) {
	/**
	 * Memoized bounds cache shared by a part's two Transform rows so the subtree capture runs once per pose
	 * (see [PartBoundsMemo]).
	 */
	internal val partBoundsMemo = PartBoundsMemo()
}

/**
 * The active target as a [Drawable], resolved against the model, or null when the active target is not a
 * drawable (or no longer exists in the model).
 *
 * @return Drawable? The shown drawable, or null.
 */
fun PropertyContext.activeDrawable(): Drawable? {
	val target = activeTarget as? SelectionTarget.Drawable ?: return null

	return puppet.drawables.firstOrNull { drawable -> drawable.id == target.id }
}

/**
 * The active target as a [Deformer], resolved against the model, or null when the active target is not a
 * deformer (or no longer exists in the model).
 *
 * @return Deformer? The shown deformer, or null.
 */
fun PropertyContext.activeDeformer(): Deformer? {
	val target = activeTarget as? SelectionTarget.Deformer ?: return null

	return puppet.deformers.firstOrNull { deformer -> deformer.id == target.id }
}

/**
 * The active target as a [Part], resolved against the model, or null when the active target is not a part
 * (or no longer exists in the model).
 *
 * @return Part? The shown part, or null.
 */
fun PropertyContext.activePart(): Part? {
	val target = activeTarget as? SelectionTarget.Part ?: return null

	return puppet.parts.firstOrNull { part -> part.id == target.id }
}

/** Stable identity of a property tab, keyed in [PropertyTabRegistry]. */
enum class PropertyTabId {
	/** Document-wide properties (canvas, runtime compatibility) - always shown. */
	Document,

	/** The shown item's universal properties (transform, relations) - shown while there is an item to show. */
	Object,

	/** The shown item's type-specific data - icon and sections resolve from the item's kind. */
	Data,
}

/**
 * One searchable row within a section.  Stacked field groups share one row with all their labels in
 * [terms] so filtering keeps the group intact.
 *
 * @property List     terms   The localized labels exposed to header search (arg-free).
 * @property Function content The composable drawing this row.
 */
class PropertyRow(
	val terms: List<StringResource>,
	val content: @Composable (PropertyContext) -> Unit,
)

/**
 * One collapsible section within a tab.  [id] must be stable and unique across the catalog; search
 * terms derive from the union of [rows]'s terms.
 *
 * @property String         id    The stable, catalog-unique section key.
 * @property StringResource title The localized section heading.
 * @property Function       rows  The section's rows for the given context, top to bottom.
 */
class PropertySection(
	val id: String,
	val title: StringResource,
	val rows: (PropertyContext) -> List<PropertyRow>,
)

/**
 * One tab in the Properties icon strip.  [icon] and [sections] take [PropertyContext] so tabs like Data
 * can adapt to the active item's type.
 *
 * @property PropertyTabId  id        The tab's stable identity.
 * @property StringResource title     The localized tab label (tooltip / accessibility name).
 * @property Function       icon      The tab's glyph for the context.
 * @property Function       isVisible Whether the tab appears for the context.
 * @property Function       sections  The tab's sections for the context, top to bottom.
 */
class PropertyTab(
	val id: PropertyTabId,
	val title: StringResource,
	val icon: (PropertyContext) -> UmamoIcon,
	val isVisible: (PropertyContext) -> Boolean,
	val sections: (PropertyContext) -> List<PropertySection>,
)