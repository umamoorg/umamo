package org.umamo.ui.workspace.commands

import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginCircleSelect
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.choiceKey
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.KEYMAP_PRESET_IDS
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.action.bindableCommands
import org.umamo.ui.action.keymapPresetSpecs
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.menu_select_kind_drawables
import org.umamo.ui.resources.menu_select_kind_parts
import org.umamo.ui.resources.menu_select_kind_rotations
import org.umamo.ui.resources.menu_select_kind_warps
import org.umamo.ui.resources.menu_uv_mirror_x
import org.umamo.ui.resources.menu_uv_mirror_y
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.falloffLabelResource
import org.umamo.ui.workspace.AreaOverlayHub
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies command table membership, family/section completeness, and single-table ownership per group.
 */
class CommandGroupTableTest {
	/** Registry populated with every command table. */
	private fun registryOverEveryTable(): CommandRegistry = CommandRegistry().also { registry -> everyCommandTable().forEach { command -> registry.register(command) } }

	@Test
	fun everyCommandBelongsToATable() {
		val outsideEveryTable = everyCommandTable().filter { command -> command.table == null }

		assertEquals(emptyList(), outsideEveryTable.map { command -> command.id }, "a table function returns its list through commandTable")
	}

	@Test
	fun everyTableAndEveryFamilyHasMembers() {
		val registry = registryOverEveryTable()

		for (table in CommandTable.entries) {
			assertTrue(registry.inGroup(table).isNotEmpty(), "no table function places its commands in $table")
		}

		for (family in CommandFamily.entries) {
			assertTrue(registry.inGroup(family).isNotEmpty(), "no command names $family")
		}

		for (section in CommandSection.entries) {
			assertTrue(registry.inGroup(section).isNotEmpty(), "no command names $section")
		}
	}

	/** Sectioned families contain only their declared sections' members in declaration order. */
	@Test
	fun aSectionedFamilyIsExactlyItsSections() {
		val registry = registryOverEveryTable()
		val sectioned =
			mapOf(
				CommandFamily.File to listOf(CommandSection.FileDocument, CommandSection.FileSession),
				CommandFamily.FileImport to listOf(CommandSection.ImportArtwork, CommandSection.ImportPuppet),
				CommandFamily.FileExport to listOf(CommandSection.ExportPuppet, CommandSection.ExportImage),
				CommandFamily.Edit to listOf(CommandSection.EditHistory, CommandSection.EditClipboard, CommandSection.EditSettings),
				CommandFamily.Select to listOf(CommandSection.SelectEverything, CommandSection.SelectByKind),
				CommandFamily.Workspace to
					listOf(CommandSection.WorkspaceSwitch, CommandSection.WorkspaceManage, CommandSection.WorkspaceTab, CommandSection.WorkspaceFiles),
				CommandFamily.Help to
					listOf(CommandSection.HelpLinks, CommandSection.HelpSetup, CommandSection.HelpUpdates, CommandSection.HelpLogs, CommandSection.HelpAbout),
				CommandFamily.ViewportTool to listOf(CommandSection.ToolSelect, CommandSection.ToolTransform, CommandSection.ToolBrush),
				CommandFamily.Snap to listOf(CommandSection.SnapCursor, CommandSection.SnapSelection),
				CommandFamily.UvSnap to listOf(CommandSection.UvSnapSelection, CommandSection.UvSnapCursor),
				CommandFamily.Parent to listOf(CommandSection.ParentSet, CommandSection.ParentClear),
				CommandFamily.Relation to listOf(CommandSection.RelationSelect, CommandSection.RelationBind, CommandSection.RelationRemove, CommandSection.RelationCopy),
				CommandFamily.Weights to listOf(CommandSection.WeightTools, CommandSection.WeightLocks, CommandSection.WeightGroups),
			)
		assertEquals(CommandSection.entries.map { section -> section.parent }.toSet(), sectioned.keys, "every sectioned family is pinned here")

		for ((family, sections) in sectioned) {
			assertEquals(CommandSection.entries.filter { section -> section.parent == family }, sections, "$family declares its sections in this order")
			assertEquals(emptyList(), registry.membersOf(family).map { command -> command.id }, "$family has a command in none of its sections")
			assertEquals(
				sections.flatMap { section -> registry.inGroup(section) }.map { command -> command.id },
				registry.inGroup(family).map { command -> command.id },
				"$family lists its sections in this order",
			)
		}
	}

	/** Each family or section comes from at most one table function so registration order stays deterministic. */
	@Test
	fun eachFamilysOwnCommandsComeFromOneTableFunction() {
		val functions = everyCommandTableFunction()
		val listings = CommandFamily.entries + CommandSection.entries

		for (listing in listings) {
			val feeding = functions.filter { function -> function.any { command -> command.group == listing } }

			assertTrue(feeding.size <= 1, "$listing is fed by ${feeding.size} table functions: ${feeding.map { function -> function.first().id }}")
		}
	}

	/** Unruled sections merge visually into the preceding menu block. */
	@Test
	fun theSectionsThatJoinTheBlockBeforeThemAreExactlyThese() {
		assertEquals(
			listOf(CommandSection.ImportPuppet, CommandSection.ExportImage, CommandSection.HelpUpdates, CommandSection.HelpLogs, CommandSection.ToolTransform, CommandSection.ToolBrush),
			CommandSection.entries.filter { section -> !section.ruled },
		)
	}

	/** Submenu families sit inside their declared parent sections. */
	@Test
	fun theSubmenusSitInTheirBlocks() {
		assertEquals(
			mapOf(
				CommandFamily.FileImport to CommandSection.FileDocument,
				CommandFamily.FileExport to CommandSection.FileDocument,
				CommandFamily.SelectAllOfKind to CommandSection.SelectByKind,
				CommandFamily.InvertSelectionOfKind to CommandSection.SelectByKind,
				CommandFamily.Brush to CommandSection.ToolBrush,
			),
			CommandFamily.entries.filter { family -> family.parent != null }.associateWith { family -> family.parent },
		)
	}

	/** The Select family combines its whole-selection rows with the two by-kind submenus. */
	@Test
	fun theSelectFamilyHoldsItsRowsAndItsByKindSubmenus() {
		val registry = registryOverEveryTable()

		assertEquals(listOf("select.all", "select.invert"), registry.membersOf(CommandSection.SelectEverything).map { command -> command.id })
		assertEquals(emptyList(), registry.membersOf(CommandSection.SelectByKind), "the second block is submenus alone")
		assertEquals(
			listOf(CommandFamily.SelectAllOfKind, CommandFamily.InvertSelectionOfKind),
			CommandFamily.entries.filter { family -> family.parent == CommandSection.SelectByKind },
			"the submenus, in the order they are declared",
		)
		assertEquals(
			listOf("select.all", "select.invert") +
				registry.inGroup(CommandFamily.SelectAllOfKind).map { command -> command.id } +
				registry.inGroup(CommandFamily.InvertSelectionOfKind).map { command -> command.id },
			registry.inGroup(CommandFamily.Select).map { command -> command.id },
		)
	}

	/** Tables partition the registry with no duplicates or omissions. */
	@Test
	fun theTablesPartitionTheRegistry() {
		val registry = registryOverEveryTable()
		val byTable = CommandTable.entries.flatMap { table -> registry.inGroup(table) }

		assertEquals(registry.all().size, byTable.size)
		assertEquals(registry.all().map { command -> command.id }.toSet(), byTable.map { command -> command.id }.toSet())
	}

	/** A table group matches the registration order of its table function. */
	@Test
	fun aTablesGroupListsWhatItsFunctionRegisters() {
		val registry = registryOverEveryTable()

		assertEquals(
			overlayCommands(AreaOverlayHub(), CommandRouting { null }, viewportPresent = false).map { command -> command.id },
			registry.inGroup(CommandTable.Overlay).map { command -> command.id },
		)
	}

	@Test
	fun theByKindFamiliesListTheirKindsInMenuOrderUnderTheKindAlone() {
		val registry = registryOverEveryTable()
		val kindLabels =
			listOf(
				Res.string.menu_select_kind_parts,
				Res.string.menu_select_kind_drawables,
				Res.string.menu_select_kind_warps,
				Res.string.menu_select_kind_rotations,
			)
		val selectAll = registry.inGroup(CommandFamily.SelectAllOfKind)
		val invert = registry.inGroup(CommandFamily.InvertSelectionOfKind)

		assertEquals(listOf("select.all.parts", "select.all.drawables", "select.all.warps", "select.all.rotations"), selectAll.map { command -> command.id })
		assertEquals(listOf("select.invert.parts", "select.invert.drawables", "select.invert.warps", "select.invert.rotations"), invert.map { command -> command.id })
		assertEquals(kindLabels, selectAll.map { command -> command.rowLabel })
		assertEquals(kindLabels, invert.map { command -> command.rowLabel })
		assertTrue(selectAll.all { command -> command.title != command.rowLabel }, "the palette title still names what the command does")
	}

	/** Mirror commands use short axis labels; key commands reuse their titles. */
	@Test
	fun theMirrorAndKeyPairsListTheirTwoCommandsUnderTheLabelsTheirMenusShow() {
		val registry = registryOverEveryTable()
		val mirrors = registry.inGroup(CommandFamily.UvMirror)
		val keys = registry.inGroup(CommandFamily.KeyformKey)

		assertEquals(listOf("uv.mirrorU", "uv.mirrorV"), mirrors.map { command -> command.id })
		assertEquals(listOf(Res.string.menu_uv_mirror_x, Res.string.menu_uv_mirror_y), mirrors.map { command -> command.rowLabel })
		assertTrue(mirrors.all { command -> command.title != command.rowLabel }, "the palette title still says which UVs and which way")
		assertEquals(listOf("keyform.insert", "keyform.delete"), keys.map { command -> command.id })
		assertEquals(keys.map { command -> command.title }, keys.map { command -> command.rowLabel })
	}

	/** Family membership is independent of table membership; family members remain in their table. */
	@Test
	fun aFamilysMembersAreStillInTheirTable() {
		val registry = registryOverEveryTable()
		val selectTable = registry.inGroup(CommandTable.Select).map { command -> command.id }

		for (family in listOf(CommandFamily.SelectAllOfKind, CommandFamily.InvertSelectionOfKind)) {
			assertTrue(selectTable.containsAll(registry.inGroup(family).map { command -> command.id }), "$family")
		}

		assertTrue("mesh.selectLinked" in selectTable, "beside the commands no family shows")
		assertTrue(registry.inGroup(CommandFamily.Select).none { command -> command.id == "mesh.selectLinked" })
	}

	@Test
	fun aTablePlacesItselfOnEveryCommandAndKeepsTheOrder() {
		val bare = Command("test.bare", title = null) {}
		val member = Command("test.member", title = null, group = CommandFamily.SelectAllOfKind, groupLabel = Res.string.menu_select_kind_parts) {}

		val table = commandTable(CommandTable.Overlay, member, bare)

		assertEquals(listOf("test.member", "test.bare"), table.map { command -> command.id })
		assertEquals(listOf(CommandTable.Overlay, CommandTable.Overlay), table.map { command -> command.table })
		assertEquals(CommandFamily.SelectAllOfKind, table[0].group, "the family a command is shown in is its own to name, whichever table holds it")
		assertNull(table[1].group, "and a command that names none is shown in none")
		assertSame(bare.handler, table[1].handler, "placing a command changes nothing else about it")
	}

	/** Choice families report exactly one active command reflecting the session's current setting. */
	@Test
	fun aChoiceFamilyHasTheSessionsChoiceInEffect() {
		val session = commandFixtureSession(EditorMode.Edit)
		val registry = CommandRegistry().also { registry -> everyCommandTable(session).forEach { command -> registry.register(command) } }
		val inEffect = { family: CommandFamily -> registry.inGroup(family).filter { command -> command.isOn() }.map { command -> command.id } }

		assertEquals(listOf("mode.edit"), inEffect(CommandFamily.EditorMode))
		assertEquals(listOf("mesh.selectMode.vertex"), inEffect(CommandFamily.SelectMode))
		assertEquals(listOf("transform.pivot.median"), inEffect(CommandFamily.PivotMode))
		assertEquals(listOf("mesh.proportional.falloff.${session.proportionalSettings.value.falloff.choiceKey}"), inEffect(CommandFamily.ProportionalFalloff))

		session.setMeshSelectMode(MeshSelectMode.Face)
		session.setPivotMode(TransformPivotMode.Cursor)
		session.setProportionalFalloff(ProportionalFalloff.Sharp)

		assertEquals(listOf("mesh.selectMode.face"), inEffect(CommandFamily.SelectMode), "read live, never sampled at registration")
		assertEquals(listOf("transform.pivot.cursor"), inEffect(CommandFamily.PivotMode))
		assertEquals(listOf("mesh.proportional.falloff.sharp"), inEffect(CommandFamily.ProportionalFalloff))

		assertEquals(emptyList(), inEffect(CommandFamily.BrushFalloff), "no brush is armed")
		session.beginBrush(BrushKind.Grab, "area")
		assertEquals(listOf("brush.falloff.${bundledBrushSettings()[BrushKind.Grab].falloff.choiceKey}"), inEffect(CommandFamily.BrushFalloff))
	}

	/** Without an open document, pivot and mode report initial defaults; select mode and falloff report none. */
	@Test
	fun withNoDocumentThePivotAndTheModeReadAsASessionsFirst() {
		val registry = registryOverEveryTable()
		val inEffect = { family: CommandFamily -> registry.inGroup(family).filter { command -> command.isOn() }.map { command -> command.id } }

		assertEquals(listOf("transform.pivot.median"), inEffect(CommandFamily.PivotMode))
		assertEquals(listOf("mode.object"), inEffect(CommandFamily.EditorMode))
		assertEquals(emptyList(), inEffect(CommandFamily.SelectMode))
		assertEquals(emptyList(), inEffect(CommandFamily.ProportionalFalloff))
		assertEquals(emptyList(), inEffect(CommandFamily.BrushFalloff))
	}

	/** Keybindings list includes titled commands callable from a chord or value input. */
	@Test
	fun theKeybindingsListHoldsTheTitledCommandsABindCanRun() {
		val commands = everyCommandTable()
		val listed = bindableCommands(commands).map { command -> command.id }

		assertEquals(commands.filter { command -> command.title != null && (!command.needsArgument || command.input == CommandInput.Value) }.map { command -> command.id }, listed)
		assertTrue("file.save" in listed)
		assertTrue("controller.slot.1" in listed, "a slot needs its position, which the knob bound to it supplies")
		assertFalse("file.openPath" in listed, "untitled")
		assertFalse("parameter.toggleRepeat" in listed, "titled, and only ever run with a parameter")

		for (rowOnly in listOf("sources.relink", "sources.replaceArtwork", "sources.deleteArt")) {
			assertFalse(rowOnly in listed, "$rowOnly is titled, and only ever run with the row or drop it acts on")
		}
	}

	/** Every command bound by a built-in preset appears on the keybindings page. */
	@Test
	fun theKeybindingsListHoldsEveryCommandAPresetBinds() {
		val listed = bindableCommands(everyCommandTable()).map { command -> command.id }.toSet()

		for (presetId in KEYMAP_PRESET_IDS) {
			val missing = keymapPresetSpecs(presetId).values.toSet() - listed

			assertEquals(emptySet(), missing, "commands the $presetId preset binds that the page leaves out")
		}

		assertTrue("palette.toggle" in listed)
		assertFalse("area.dragCancel" in listed, "the ladder runs it on Escape")
	}

	/** Every listed command maps to a named category, and every named category is non-empty. */
	@Test
	fun theKeybindingsListFilesEveryCommandUnderANamedCategory() {
		val listed = bindableCommands(everyCommandTable())
		val categoryById = listed.associate { command -> command.id to command.shownKeymapCategory }

		assertEquals(emptyList(), listed.filter { command -> command.shownKeymapCategory == KeymapCategory.Other }.map { command -> command.id })

		for (category in KeymapCategory.entries - KeymapCategory.Other) {
			assertTrue(category in categoryById.values, "no listed command sits under $category")
		}

		assertEquals(KeymapCategory.Select, categoryById["select.clear"], "registered by the mode table")
		assertEquals(KeymapCategory.Transform, categoryById["transform.pivot.cursor"], "registered by the snap table")
		assertEquals(KeymapCategory.Mesh, categoryById["vertexGroup.assign"], "registered by the vertex group table")
		assertEquals(KeymapCategory.Artwork, categoryById["file.importArtwork"], "registered by the file table")
		assertEquals(KeymapCategory.Edit, categoryById["edit.preferences"], "registered by the chrome table")
		assertEquals(KeymapCategory.Edit, categoryById["palette.toggle"], "registered by the chrome table")
		assertEquals(KeymapCategory.Workspace, categoryById["workspace.next"], "registered by the chrome table")
		assertEquals(KeymapCategory.Help, categoryById["help.about"])
		assertEquals(KeymapCategory.File, categoryById["file.save"])
	}

	/** Button-rendered families provide an icon for every member. */
	@Test
	fun theFamiliesShownAsButtonsHaveAGlyphPerMember() {
		val registry = registryOverEveryTable()

		for (family in listOf(CommandFamily.SelectMode, CommandFamily.PivotMode, CommandFamily.ProportionalFalloff, CommandFamily.BrushFalloff, CommandFamily.EditorMode, CommandFamily.ViewportTool)) {
			assertEquals(emptyList(), registry.inGroup(family).filter { command -> command.icon == null }.map { command -> command.id }, "$family")
		}
	}

	/** Single-button commands provide an icon. */
	@Test
	fun theCommandsAButtonStandsForHaveAGlyph() {
		val byId = everyCommandTable().associateBy { command -> command.id }
		val buttons = listOf("file.importArtwork", "sources.matchAutomatically", "document.reloadArtwork", "logs.export", "mesh.proportional.toggle")

		assertEquals(emptyList(), buttons.filter { commandId -> byId.getValue(commandId).icon == null })
	}

	/** Viewport toolbar tools highlight while armed or active. */
	@Test
	fun theToolbarsToolsAreLitWhileArmedOrInFlight() {
		val session = commandFixtureSession(EditorMode.Object)
		val registry = CommandRegistry().also { registry -> everyCommandTable(session).forEach { command -> registry.register(command) } }
		val lit = { registry.inGroup(CommandFamily.ViewportTool).filter { command -> command.isOn() }.map { command -> command.id } }

		assertEquals(
			listOf("mesh.boxSelect", "mesh.circleSelect", "mesh.grab", "mesh.rotate", "mesh.scale", "brush.grab", "brush.push", "brush.smooth", "brush.pinch"),
			registry.inGroup(CommandFamily.ViewportTool).map { command -> command.id },
		)
		assertEquals(emptyList(), lit(), "nothing is armed")

		session.beginBoxSelect("area")
		assertEquals(listOf("mesh.boxSelect"), lit())

		session.beginCircleSelect("area")
		assertEquals(listOf("mesh.circleSelect"), lit())

		session.clearSelectTool()
		session.beginObjectOperator(MeshOperatorKind.Rotate, "area")
		assertEquals(listOf("mesh.rotate"), lit())

		session.clearObjectOperator()
		assertEquals(emptyList(), lit())

		session.setMode(EditorMode.Edit)
		session.beginBrush(BrushKind.Grab, "area")
		assertEquals(listOf("brush.grab"), lit())

		session.beginBrush(BrushKind.Push, "area")
		assertEquals(listOf("brush.push"), lit())

		session.beginBrush(BrushKind.Smooth, "area")
		assertEquals(listOf("brush.smooth"), lit())

		session.beginBrush(BrushKind.Pinch, "area")
		assertEquals(listOf("brush.pinch"), lit())
	}

	/** The proportional editing toggle reflects live session state. */
	@Test
	fun theProportionalToggleIsOnWhileTheToolIs() {
		val session = commandFixtureSession(EditorMode.Edit)
		val toggle = everyCommandTable(session).first { command -> command.id == "mesh.proportional.toggle" }

		val before = toggle.isOn()

		assertEquals(session.proportionalEdit.value != null, before)

		toggle.handler.run(null)

		assertEquals(!before, toggle.isOn(), "read live, never sampled at registration")
		assertEquals(session.proportionalEdit.value != null, toggle.isOn())
		assertFalse(everyCommandTable().first { command -> command.id == "mesh.proportional.toggle" }.isOn(), "and off with no document")
	}

	/** Each falloff family's entries match [ProportionalFalloff.entries] order and short labels. */
	@Test
	fun theFalloffFamiliesListEveryCurveUnderItsShortName() {
		for ((family, idPrefix) in listOf(CommandFamily.ProportionalFalloff to "mesh.proportional.falloff.", CommandFamily.BrushFalloff to "brush.falloff.")) {
			val curves = registryOverEveryTable().inGroup(family)

			assertEquals(ProportionalFalloff.entries.map { falloff -> idPrefix + falloff.choiceKey }, curves.map { command -> command.id })
			assertEquals(ProportionalFalloff.entries.map { falloff -> falloffLabelResource(falloff) }, curves.map { command -> command.rowLabel })
			assertTrue(curves.all { command -> command.title != command.rowLabel }, "the palette title still says whose falloff it is: $family")
		}
	}
}