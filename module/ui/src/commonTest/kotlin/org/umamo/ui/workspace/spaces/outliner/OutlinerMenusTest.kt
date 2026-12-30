package org.umamo.ui.workspace.spaces.outliner

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.ui.action.Command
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
		)
	private val part = SelectionTarget.Part(PartId("head"))
	private val drawable = SelectionTarget.Drawable(DrawableId("eye"))
	private val deformer = SelectionTarget.Deformer(DeformerId("warp"))

	/** Recorded callback invocations in order. */
	private val calls = mutableListOf<String>()

	/** Entries standing in for the registry-built ones, each recording the argument it was built for. */
	private val commandMenus =
		OutlinerCommandMenus(
			clipboard = { argument -> listOf(entry("Copy", "copy", argument)) },
			folds = { argument -> listOf(entry("Expand Hierarchy", "expand", argument), entry("Collapse Hierarchy", "collapse", argument)) },
			adds = { argument -> listOf(entry("Add Bone", "addBone", argument), entry("Add Warp Deformer", "addWarp", argument)) },
			delete = { argument -> listOf(entry("Delete", "deleteSelection", argument)) },
		)

	private fun entry(label: String, call: String, argument: Any?): MenuItem = MenuItem.Action(label, onSelect = { calls += "$call:$argument" })

	private fun itemsFor(
		target: SelectionTarget,
		registry: CommandRegistry = CommandRegistry(),
		inObjectMode: Boolean = true,
		objects: Selection = Selection(setOf(target), target),
		selection: Selection = Selection(),
	): List<MenuItem> =
		outlinerRowMenuItems(
			objects,
			selection,
			areaId = "outliner-1",
			labels,
			registry,
			commandMenus,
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
			listOf("Copy", null, "Select Hierarchy", "Expand Hierarchy", "Collapse Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete", "Delete Hierarchy"),
			labelsOf(itemsFor(part)),
		)
	}

	/** Drawable rows omit Delete Hierarchy. */
	@Test
	fun aDrawableHasASingleDelete() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", "Expand Hierarchy", "Collapse Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete"),
			labelsOf(itemsFor(drawable)),
		)
	}

	/** Deformer rows include visibility and omit Delete Hierarchy. */
	@Test
	fun aDeformerHasAVisibilityEntry() {
		assertEquals(
			listOf("Copy", null, "Select Hierarchy", "Expand Hierarchy", "Collapse Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Add Bone", "Add Warp Deformer", null, "Delete"),
			labelsOf(itemsFor(deformer)),
		)
	}

	/** The registry's entries are handed what the menu acts on, or nothing when that is the selection their chords act on. */
	@Test
	fun theRegistryEntriesAreGivenTheObjectsUnlessTheyAreTheSelection() {
		val objects = Selection(setOf(part, drawable), part)
		val run = { selection: Selection ->
			calls.clear()
			listOf("Copy", "Add Bone", "Add Warp Deformer").forEach { label -> actionOf(itemsFor(part, objects = objects, selection = selection), label).onSelect() }

			calls.toList()
		}

		assertEquals(listOf("copy:$objects", "addBone:$objects", "addWarp:$objects"), run(Selection()))
		assertEquals(listOf("copy:$objects", "addBone:$objects", "addWarp:$objects"), run(objects.copy(active = drawable)), "a chord would act beside the other object")
		assertEquals(listOf("copy:null", "addBone:null", "addWarp:null"), run(objects))
	}

	/** The fold entries name the area and the row of every object. */
	@Test
	fun theFoldEntriesNameTheAreaAndTheRows() {
		actionOf(itemsFor(part, objects = Selection(setOf(part, deformer), part)), "Collapse Hierarchy").onSelect()

		assertEquals(listOf("collapse:${OutlinerFoldRequest("outliner-1", setOf("part:head", "deformer:warp"))}"), calls)
	}

	/** Delete is the delete command's own entry only for the selection, in Object mode, with no part in it. */
	@Test
	fun deleteIsTheCommandsOnlyWhereItsChordDoesTheSame() {
		val both = Selection(setOf(drawable, deformer), deformer)
		val withPart = Selection(setOf(drawable, part), drawable)
		val deleted = { items: List<MenuItem> ->
			calls.clear()
			actionOf(items, "Delete").onSelect()

			calls.single()
		}

		assertEquals("deleteSelection:null", deleted(itemsFor(drawable, objects = both.copy(active = drawable), selection = both)))
		assertEquals("delete:false", deleted(itemsFor(drawable, selection = both)), "one row of several")
		assertEquals("delete:false", deleted(itemsFor(drawable, objects = withPart, selection = withPart)), "a part is among them")
		assertEquals("delete:false", deleted(itemsFor(drawable, objects = both, selection = both, inObjectMode = false)))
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
		assertEquals(
			listOf("Select Hierarchy", "Expand Hierarchy", "Collapse Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Delete"),
			labelsOf(itemsFor(drawable, inObjectMode = false)),
		)
		assertEquals(
			listOf("Select Hierarchy", "Expand Hierarchy", "Collapse Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Delete"),
			labelsOf(itemsFor(deformer, inObjectMode = false)),
		)
		assertEquals(
			listOf("Select Hierarchy", "Expand Hierarchy", "Collapse Hierarchy", null, "Toggle Visibility", "Toggle Selectability", "Rename", null, "Delete", "Delete Hierarchy"),
			labelsOf(itemsFor(part, inObjectMode = false)),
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