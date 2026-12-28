package org.umamo.ui.workspace.layout

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.umamo.ui.workspace.SpaceKind

/*
 * The workspace layout as data: the area tree (this file), the workspaces that hold one each
 * (Workspace.kt), the structural edits and their pure reducer (WorkspaceReducer.kt), the seeded defaults
 * (WorkspaceDefaults.kt), the controller owning the live layout (WorkspaceLayoutController.kt), and
 * persistence to settings and to files (LayoutPersistence.kt, LayoutSavePacer.kt,
 * WorkspaceLayoutFiles.kt).  No composable lives here - the tree is drawn by org.umamo.ui.workspace.area
 * - so the whole package tests without a composition.
 */

/** The smallest fraction either child of a split may shrink to. */
internal const val MIN_RATIO = 0.05f

/**
 * How a [SplitNode] divides its space.  Horizontal lays the two children side by side (the divider is
 * a vertical bar you drag left/right); Vertical stacks them top over bottom (a horizontal divider).
 * Named for the axis the children occupy, and labelled in the UI by the visual result
 * ("Split Left/Right" vs "Split Top/Bottom") to avoid the ambiguous "split horizontally" wording.
 */
@Serializable
enum class SplitOrientation {
	Horizontal,
	Vertical,
}

/**
 * A node in a workspace's recursive area tree: A [SplitNode] or a [LeafArea].  Serialized with a
 * "type" discriminator matching each subtype's [SerialName] (see [LayoutJson]).
 */
@Serializable
sealed interface AreaNode

/**
 * An internal split dividing two child nodes along [orientation].  Only leaves carry stable ids;
 * splits are addressed structurally by the leaves they contain.
 *
 * @property SplitOrientation orientation The division axis.
 * @property Float            ratio       The first child's fraction of the axis (0..1).
 * @property AreaNode         first       The leading child (left or top).
 * @property AreaNode         second      The trailing child (right or bottom).
 */
@Serializable
@SerialName("split")
data class SplitNode(
	val orientation: SplitOrientation,
	val ratio: Float,
	val first: AreaNode,
	val second: AreaNode,
) : AreaNode

/**
 * A leaf area hosting one editor [space].  Its [id] is minted once, never reused, and independent of
 * tree position, so per-area view state and render resources survive splits and closes.
 *
 * @property String    id    The stable, never-reused area identity.
 * @property SpaceKind space The editor space currently shown here.
 */
@Serializable
@SerialName("leaf")
data class LeafArea(
	val id: String,
	val space: SpaceKind,
) : AreaNode

/**
 * The first leaf under this node matching [predicate] in tree order (first child before second), or
 * null when none matches.
 *
 * @param Function predicate Whether a leaf qualifies.
 * @return LeafArea? The first qualifying leaf, or null.
 */
fun AreaNode.firstLeafOrNull(predicate: (LeafArea) -> Boolean): LeafArea? =
	when (this) {
		is LeafArea -> if (predicate(this)) this else null
		is SplitNode -> first.firstLeafOrNull(predicate) ?: second.firstLeafOrNull(predicate)
	}

/**
 * Every leaf's id under this node in tree order, matching the order a saved document lists areas in
 * (docs/format/UMA.md §7.5).
 *
 * @return List<String> The leaf ids.
 */
fun AreaNode.leafAreaIds(): List<String> =
	when (this) {
		is LeafArea -> listOf(id)
		is SplitNode -> first.leafAreaIds() + second.leafAreaIds()
	}