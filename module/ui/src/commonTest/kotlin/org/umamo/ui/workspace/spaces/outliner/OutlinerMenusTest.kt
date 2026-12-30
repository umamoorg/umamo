package org.umamo.ui.workspace.spaces.outliner

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.menu.MenuItem
import org.umamo.ui.workspace.commands.registerAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies Outliner row context menu items, ordering, availability, and callback dispatch.
 */
class OutlinerMenusTest {
	private val labels =
		OutlinerLabels(
			root = "Puppet",
			deformers = "Deformers",
			expand = "Expand",
			collapse = "Collapse",
			selectHierarchy = "Select Hierarchy",
			visibility = "Toggle Visibility",
			selectable = "Toggle Selectability",
			rename = "Rename",
			delete = "Delete",
			deleteHierarchy = "Delete Hierarchy",
			addBone = "Add Bone",
			addWarp = "Add Warp Deformer",
		)
	private val part = SelectionTarget.Part(PartId("head"))
	private val drawable = SelectionTarget.Drawable(DrawableId("eye"))
	private val deformer = SelectionTarget.Deformer(DeformerId("warp"))

	/** Recorded callback invocations in order. */
	private val calls = mutableListOf<String>()

	private fun itemsFor(target: SelectionTarget, registry: CommandRegistry = CommandRegistry(), inObjectMode: Boolean = true, objects: Selection = Selection(setOf(target), target)): List<MenuItem> =
		outlinerRowMenuItems(
			objects,
			labels,
			registry,
			clipboardMenu = { argument -> listOf(MenuItem.Action("Copy", onSelect = { calls += "copy:$argument" })) },
			inObjectMode,
			onToggleVisibility = { calls += "visibility" },
			onToggleSelectable = { calls += "selectable" },
			onStartRename = { calls += "rename" },
			onRequestDelete = { cascade -> calls += "delete:$cascade" },
		)

	/**
	 * Menu labels in order, with null for separators.
	 *
	 * @param List items The menu items.
	 * @return List<String?> The entry labels.
	 */
	private fun labelsOf(items: List<MenuItem>): List<String?> = items.map { item -> (item as? MenuItem.Action)?.label }

	/**
	 * Action entry with label [label].
	 *
	 * @param List   items The menu items.
	 * @param String label The label to find.
	 * @return MenuItem.Action The matching action.
	 */
	private fun actionOf(items: List<MenuItem>, label: String): MenuItem.Action =
		items.filterIsInstance<MenuItem.Action>().first { action -> action.label == label }

	/** Part rows include clipboard, toggles, deformer creation, and both Delete variants. */
	@Test
	fun aPartOffersEveryEntryInOrder() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete", "Delete Hierarchy"),
			labelsOf(itemsFor(part)),
		)
	}

	/** Drawable rows omit Delete Hierarchy. */
	@Test
	fun aDrawableHasASingleDelete() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete"),
			labelsOf(itemsFor(drawable)),
		)
	}

	/** Deformer rows include visibility and omit Delete Hierarchy. */
	@Test
	fun aDeformerHasAVisibilityEntry() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete"),
			labelsOf(itemsFor(deformer)),
		)
	}

	/** Add Warp Deformer dispatches `deformer.addWarp` and mirrors its availability. */
	@Test
	fun createWarpDispatchesItsCommandAndFollowsItsAvailability() {
		val registry = CommandRegistry()
		var created = 0
		var available = false
		registry.registerAll(listOf(Command("deformer.addWarp", title = null, availability = CommandAvailability { available }) { created++ }))

		assertFalse(actionOf(itemsFor(drawable, registry), "Add Warp Deformer").enabled)
		available = true
		val action = actionOf(itemsFor(drawable, registry), "Add Warp Deformer")
		assertTrue(action.enabled)
		action.onSelect()

		assertEquals(1, created)
	}

	/** Add Bone dispatches `deformer.addBone` and mirrors its availability. */
	@Test
	fun createBoneDispatchesItsCommandAndFollowsItsAvailability() {
		val registry = CommandRegistry()
		var created = 0
		var available = false
		registry.registerAll(listOf(Command("deformer.addBone", title = null, availability = CommandAvailability { available }) { created++ }))

		assertFalse(actionOf(itemsFor(drawable, registry), "Add Bone").enabled)
		available = true
		val action = actionOf(itemsFor(drawable, registry), "Add Bone")
		assertTrue(action.enabled)
		action.onSelect()

		assertEquals(1, created)
	}

	/** Clipboard menu entries receive the menu's target selection. */
	@Test
	fun theClipboardRowsAreGivenTheObjects() {
		val objects = Selection(setOf(part, drawable), part)
		actionOf(itemsFor(part, objects = objects), "Copy").onSelect()

		assertEquals(listOf("copy:$objects"), calls)
	}

	/** Selected rows act on the full selection with the clicked row active; unselected rows act alone. */
	@Test
	fun aSelectedRowsMenuActsOnTheWholeSelection() {
		val selection = Selection(linkedSetOf(part, drawable), drawable)

		assertEquals(Selection(linkedSetOf(part, drawable), part), outlinerMenuObjects(part, selection))
		assertEquals(selection, outlinerMenuObjects(drawable, selection))
		assertEquals(Selection(setOf(deformer), deformer), outlinerMenuObjects(deformer, selection))
		assertEquals(Selection(setOf(part), part), outlinerMenuObjects(part, Selection()))
	}

	/** Delete Hierarchy appears whenever any target object is a part. */
	@Test
	fun deleteHierarchyIsListedWhenAPartIsAmongTheObjects() {
		assertTrue("Delete Hierarchy" in labelsOf(itemsFor(drawable, objects = Selection(setOf(part, drawable), drawable))))
		assertFalse("Delete Hierarchy" in labelsOf(itemsFor(drawable, objects = Selection(setOf(deformer, drawable), drawable))))
	}

	/** Clipboard and deformer-creation entries appear only in Object mode. */
	@Test
	fun theClipboardAndCreatingADeformerAreListedOnlyInObjectMode() {
		val registry = CommandRegistry()
		registry.registerAll(listOf(Command("deformer.addBone", title = null) {}, Command("deformer.addWarp", title = null) {}))

		assertEquals(
			listOf("Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Delete"),
			labelsOf(itemsFor(drawable, registry, inObjectMode = false)),
		)
		assertEquals(
			listOf("Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Delete"),
			labelsOf(itemsFor(deformer, registry, inObjectMode = false)),
		)
		assertEquals(
			listOf("Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Delete", "Delete Hierarchy"),
			labelsOf(itemsFor(part, registry, inObjectMode = false)),
		)
	}

	/** Select Hierarchy dispatches `outliner.selectHierarchy` with the target selection. */
	@Test
	fun selectHierarchyDispatchesTheObjectsThroughTheRegistry() {
		val registry = CommandRegistry()
		var received: Any? = null
		registry.registerAll(listOf(Command("outliner.selectHierarchy", title = null) { argument -> received = argument }))

		actionOf(itemsFor(part, registry), "Select Hierarchy").onSelect()

		assertEquals(Selection(setOf(part), part), received)
	}

	/** Each inline entry invokes its corresponding callback. */
	@Test
	fun eachEntryRunsItsCallback() {
		val items = itemsFor(part)

		actionOf(items, "Toggle Visibility").onSelect()
		actionOf(items, "Toggle Selectability").onSelect()
		actionOf(items, "Rename").onSelect()
		actionOf(items, "Delete").onSelect()
		actionOf(items, "Delete Hierarchy").onSelect()

		assertEquals(listOf("visibility", "selectable", "rename", "delete:false", "delete:true"), calls)
	}
}