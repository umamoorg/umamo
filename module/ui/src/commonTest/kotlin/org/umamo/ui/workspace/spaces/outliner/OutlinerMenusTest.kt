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
 * Pins a row's context menu: the entries each kind of row offers, in order, and that each entry runs the
 * very callback handed in.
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

	/** The calls a menu made, by the name of the callback, with the cascade flag a delete carried. */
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
	 * The entries' labels in order, a separator as null.
	 *
	 * @param List items The menu.
	 * @return List<String?> The labels.
	 */
	private fun labelsOf(items: List<MenuItem>): List<String?> = items.map { item -> (item as? MenuItem.Action)?.label }

	/**
	 * The action labelled [label].
	 *
	 * @param List   items The menu.
	 * @param String label The label.
	 * @return MenuItem.Action The entry.
	 */
	private fun actionOf(items: List<MenuItem>, label: String): MenuItem.Action =
		items.filterIsInstance<MenuItem.Action>().first { action -> action.label == label }

	/** A part offers every entry: the clipboard, both toggles, and a delete that ungroups beside one that cascades. */
	@Test
	fun aPartOffersEveryEntryInOrder() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete", "Delete Hierarchy"),
			labelsOf(itemsFor(part)),
		)
	}

	/** A drawable has no hierarchy, so it has the single Delete; it can be put under a new bone or wrapped in a new warp. */
	@Test
	fun aDrawableHasASingleDelete() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete"),
			labelsOf(itemsFor(drawable)),
		)
	}

	/** A deformer's menu has the visibility entry like any row's; it can be put under a new bone or wrapped in a new warp. */
	@Test
	fun aDeformerHasAVisibilityEntry() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete"),
			labelsOf(itemsFor(deformer)),
		)
	}

	/** Add Warp Deformer dispatches its command, and is enabled exactly when the command is. */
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

	/** Add Bone dispatches its command, and is enabled exactly when the command is. */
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

	/** The clipboard rows act on what the menu acts on. */
	@Test
	fun theClipboardRowsAreGivenTheObjects() {
		val objects = Selection(setOf(part, drawable), part)
		actionOf(itemsFor(part, objects = objects), "Copy").onSelect()

		assertEquals(listOf("copy:$objects"), calls)
	}

	/** A selected row stands for the whole selection, itself as the active one; any other row for itself alone. */
	@Test
	fun aSelectedRowsMenuActsOnTheWholeSelection() {
		val selection = Selection(linkedSetOf(part, drawable), drawable)

		assertEquals(Selection(linkedSetOf(part, drawable), part), outlinerMenuObjects(part, selection))
		assertEquals(selection, outlinerMenuObjects(drawable, selection))
		assertEquals(Selection(setOf(deformer), deformer), outlinerMenuObjects(deformer, selection))
		assertEquals(Selection(setOf(part), part), outlinerMenuObjects(part, Selection()))
	}

	/** Delete Hierarchy is there when any of the objects is a part, whichever row the menu is opened on. */
	@Test
	fun deleteHierarchyIsListedWhenAPartIsAmongTheObjects() {
		assertTrue("Delete Hierarchy" in labelsOf(itemsFor(drawable, objects = Selection(setOf(part, drawable), drawable))))
		assertFalse("Delete Hierarchy" in labelsOf(itemsFor(drawable, objects = Selection(setOf(deformer, drawable), drawable))))
	}

	/** The clipboard and creating a deformer are Object mode's: no other mode lists them, on any row. */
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

	/** Select Hierarchy dispatches the objects through the registry, so the palette shares the edit. */
	@Test
	fun selectHierarchyDispatchesTheObjectsThroughTheRegistry() {
		val registry = CommandRegistry()
		var received: Any? = null
		registry.registerAll(listOf(Command("outliner.selectHierarchy", title = null) { argument -> received = argument }))

		actionOf(itemsFor(part, registry), "Select Hierarchy").onSelect()

		assertEquals(Selection(setOf(part), part), received)
	}

	/** Each inline entry runs the very callback handed in; Delete ungroups and Delete Hierarchy cascades. */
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