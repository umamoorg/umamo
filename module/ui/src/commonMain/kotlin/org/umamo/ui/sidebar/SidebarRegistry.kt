package org.umamo.ui.sidebar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The window's sidebar registry, or null outside an editor shell (previews, tests), where a sidebar shows no tabs.
 */
val LocalSidebarRegistry = staticCompositionLocalOf<SidebarRegistry?> { null }

/**
 * A registered tab or panel with the order it was registered in, which breaks ties in its declared order.
 *
 * @property ItemT item     The tab or panel.
 * @property Long  sequence When it was registered, relative to every other registration in the registry.
 */
private class Registered<ItemT>(val item: ItemT, val sequence: Long)

/**
 * Window-scoped registry of sidebar tabs and panels; call on the main thread.
 */
class SidebarRegistry {
	/** The registered tabs by id. */
	private val tabsById = mutableStateMapOf<String, Registered<SidebarTab>>()

	/** The registered panels by id. */
	private val panelsById = mutableStateMapOf<String, Registered<SidebarPanel>>()

	/** The next registration's sequence. */
	private var nextSequence = 0L

	/**
	 * Registers [tab], replacing a tab registered under the same id.
	 *
	 * @param SidebarTab tab The tab.
	 * @return SidebarRegistration The handle that withdraws this tab, and only this one.
	 */
	fun register(tab: SidebarTab): SidebarRegistration {
		val registered = Registered(tab, nextSequence++)
		tabsById[tab.id] = registered

		return SidebarRegistration {
			if (tabsById[tab.id] === registered) {
				tabsById.remove(tab.id)
			}
		}
	}

	/**
	 * Registers [panel], replacing a panel registered under the same id.
	 *
	 * @param SidebarPanel panel The panel.
	 * @return SidebarRegistration The handle that withdraws this panel, and only this one.
	 */
	fun register(panel: SidebarPanel): SidebarRegistration {
		val registered = Registered(panel, nextSequence++)
		panelsById[panel.id] = registered

		return SidebarRegistration {
			if (panelsById[panel.id] === registered) {
				panelsById.remove(panel.id)
			}
		}
	}

	/**
	 * Returns visible tabs for [context] in rail order, each with its visible panels in stack order.
	 *
	 * @param SidebarContext context The sidebar's context.
	 * @return List The tabs to show, top to bottom.
	 */
	fun tabsFor(context: SidebarContext): List<ResolvedSidebarTab> {
		val visiblePanelsByTab =
			panelsById.values
				.filter { registered ->
					val panel = registered.item
					panel.tabId in tabsById && panel.spaces.appliesIn(context.space) && panel.isVisible(context)
				}
				.sortedWith(compareBy({ registered -> registered.item.order }, { registered -> registered.sequence }))
				.groupBy({ registered -> registered.item.tabId }, { registered -> registered.item })

		return tabsById.values
			.filter { registered -> registered.item.id in visiblePanelsByTab }
			.sortedWith(compareBy({ registered -> registered.item.order }, { registered -> registered.sequence }))
			.map { registered -> ResolvedSidebarTab(registered.item, visiblePanelsByTab.getValue(registered.item.id)) }
	}
}

/**
 * Remembers a [SidebarRegistry] populated with the built-in tabs and panels for the caller's lifetime.
 *
 * @return SidebarRegistry The registry.
 */
@Composable
fun rememberSidebarRegistry(): SidebarRegistry = remember { SidebarRegistry().also { registry -> registerBuiltInSidebar(registry) } }