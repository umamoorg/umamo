package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.PieMenuKind
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandListing
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.kit.menu.PieMenuEntry

/**
 * What one pie kind draws: a command family, or one section of one.  Its members are the pie's choices, and the
 * family's heading is the pie's title.
 *
 * @param PieMenuKind kind The pie.
 * @return CommandListing The pie's family or section.
 */
fun pieListingOf(kind: PieMenuKind): CommandListing =
	when (kind) {
		PieMenuKind.PivotMode -> CommandFamily.PivotMode

		PieMenuKind.Snap -> CommandFamily.Snap

		PieMenuKind.UvSnap -> CommandFamily.UvSnap

		PieMenuKind.MergeTarget -> CommandFamily.MergeTarget

		PieMenuKind.InsertKey -> CommandFamily.InsertKey

		PieMenuKind.Add -> CommandFamily.Add

		// One section, since the family also holds Clear Parent, which this pie does not offer.
		PieMenuKind.Parent -> CommandSection.ParentSet

		PieMenuKind.VertexGroups -> CommandFamily.VertexGroups
	}

/**
 * The entry ring for one pie kind: its listing's registered members in the listing's order, which the ring lays out
 * clockwise from West, each enabled exactly when its command is available.  Shared by the shell-level pie host's
 * rendering (ShellCursorOverlays.kt) and the shell's 1..N digit shortcuts, so the picked ordinal always matches the
 * drawn number; the 2D viewport's context menu lists those members too, so a grayed chip is a grayed row.  A member
 * with no icon renders the placeholder square.
 *
 * @param PieMenuKind     kind     The open pie.
 * @param CommandRegistry commands The registry the listing is read from and the entries dispatch through.
 * @return List<PieMenuEntry> The pie's entries; none while its listing has no registered member.
 */
fun pieMenuEntriesFor(
	kind: PieMenuKind,
	commands: CommandRegistry,
): List<PieMenuEntry> =
	commands.inGroup(pieListingOf(kind)).mapNotNull { member ->
		member.rowLabel?.let { label -> PieMenuEntry(member.id, label, enabled = member.isAvailable(), icon = member.icon, labelArguments = member.labelArguments) }
	}

/**
 * The center title for one pie kind (Blender names its pies the same way).
 *
 * @param PieMenuKind kind The open pie.
 * @return StringResource The localized title.
 */
fun pieMenuTitleFor(kind: PieMenuKind): StringResource =
	when (val listing = pieListingOf(kind)) {
		is CommandFamily -> listing.heading
		is CommandSection -> listing.parent.heading
	}