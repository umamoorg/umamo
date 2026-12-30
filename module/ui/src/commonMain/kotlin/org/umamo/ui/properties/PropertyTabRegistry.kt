package org.umamo.ui.properties

import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.properties_tab_data
import org.umamo.ui.resources.properties_tab_document
import org.umamo.ui.resources.properties_tab_object
import org.umamo.ui.theme.LocalUmamoIcons

/**
 * Active [PropertyTabRegistry] for the composition, used by the Properties space for its tab strip
 * and search index.  Extensions layer tabs via `withOverrides`.
 */
val LocalPropertyTabRegistry =
	staticCompositionLocalOf<PropertyTabRegistry> {
		error("LocalPropertyTabRegistry not provided — wrap the shell in a PropertyTabRegistry provider")
	}

/**
 * Resolves a [PropertyContext] to the ordered list of tabs shown in the Properties panel.
 *
 * @property List tabs The registered tabs, in strip order.
 */
class PropertyTabRegistry(private val tabs: List<PropertyTab>) {
	/**
	 * The tabs to show for [context], in strip order - those whose visibility predicate holds.
	 *
	 * @param PropertyContext context The current context.
	 * @return List The visible tabs, top to bottom.
	 */
	fun visibleTabs(context: PropertyContext): List<PropertyTab> = tabs.filter { tab -> tab.isVisible(context) }

	/**
	 * The tab with the given [id], or null when none is registered under it.
	 *
	 * @param PropertyTabId id The tab identity to resolve.
	 * @return PropertyTab? The matching tab, or null.
	 */
	fun tab(id: PropertyTabId): PropertyTab? = tabs.firstOrNull { tab -> tab.id == id }

	/**
	 * Returns a new registry with [extra] layered on top: matching ids replace in place and new ids append.
	 *
	 * @param List extra The overriding / additional tabs.
	 * @return PropertyTabRegistry The merged registry.
	 */
	fun withOverrides(extra: List<PropertyTab>): PropertyTabRegistry {
		val overrideById = extra.associateBy { tab -> tab.id }
		val replaced = tabs.map { tab -> overrideById[tab.id] ?: tab }
		val appended = extra.filter { tab -> tabs.none { existing -> existing.id == tab.id } }

		return PropertyTabRegistry(replaced + appended)
	}
}

/**
 * The default Properties tab set: Document, Object, and type-adaptive Data.
 *
 * @return PropertyTabRegistry The base registry.
 */
fun defaultPropertyTabRegistry(): PropertyTabRegistry =
	PropertyTabRegistry(
		listOf(
			PropertyTab(
				id = PropertyTabId.Document,
				title = Res.string.properties_tab_document,
				icon = { LocalUmamoIcons.puppetRoot },
				isVisible = { true },
				sections = { listOf(CanvasSection, DisplaySection, RuntimeSection) },
			),
			PropertyTab(
				id = PropertyTabId.Object,
				title = Res.string.properties_tab_object,
				icon = { LocalUmamoIcons.editorModeObject },
				isVisible = { context -> context.activeTarget != null },
				sections = { listOf(TransformSection, RelationsSection) },
			),
			PropertyTab(
				id = PropertyTabId.Data,
				title = Res.string.properties_tab_data,
				icon = { context -> dataTabIcon(context) },
				isVisible = { context -> context.activeTarget != null },
				sections = { context -> dataTabSections(context) },
			),
		),
	)