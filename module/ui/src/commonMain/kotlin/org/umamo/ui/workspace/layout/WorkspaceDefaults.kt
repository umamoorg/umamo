package org.umamo.ui.workspace.layout

import org.umamo.ui.workspace.SpaceKind
import kotlin.random.Random

/**
 * Mints a fresh random area id.  Random rather than a global counter so tests stay order-independent.
 *
 * @return String A new area id.
 */
fun newAreaId(): String = "area-" + Random.nextLong().toULong().toString(16)

/**
 * Mints a fresh, locale-free random workspace id.  Display names live in [Workspace.name].
 *
 * @return String A new workspace id.
 */
fun newWorkspaceId(): String = "ws-" + Random.nextLong().toULong().toString(16)

/**
 * Deep-copies an area tree with fresh leaf ids so the copy does not collide with the source's Compose
 * keys or per-area render resources.
 *
 * @param AreaNode node The tree to clone.
 * @return AreaNode A structurally identical tree with all-fresh leaf ids.
 */
fun cloneAreaTree(node: AreaNode): AreaNode =
	when (node) {
		is LeafArea -> LeafArea(newAreaId(), node.space)
		is SplitNode -> node.copy(first = cloneAreaTree(node.first), second = cloneAreaTree(node.second))
	}

/**
 * Returns [base] if unused by [existing]'s explicit [Workspace.name]s, otherwise appends the lowest
 * free " N" suffix starting at 2.  Built-ins (name == null) are ignored.
 *
 * @param String base     The desired base name.
 * @param List   existing The current workspaces to avoid colliding with.
 * @return String A name not already used by any existing workspace.
 */
fun uniqueWorkspaceName(base: String, existing: List<Workspace>): String {
	val takenNames = existing.mapNotNull { workspace -> workspace.name }.toSet()

	if (base !in takenNames) {
		return base
	}

	var candidateSuffix = 2

	while ("$base $candidateSuffix" in takenNames) {
		candidateSuffix++
	}

	return "$base $candidateSuffix"
}

/**
 * The default three-workspace layout ("Modelling", "Texture", "Physics"), with Modelling active.
 * Each built-in leaves [Workspace.name] null so its tab title stays localized.
 *
 * @return InterfaceLayout The default three-workspace layout.
 */
fun defaultLayout(): InterfaceLayout {
	val modelling =
		Workspace(
			id = "modelling",
			root =
				SplitNode(
					orientation = SplitOrientation.Horizontal,
					ratio = 0.75f,
					first =
						SplitNode(
							orientation = SplitOrientation.Horizontal,
							ratio = 0.2f,
							first = LeafArea(newAreaId(), SpaceKind.Parameters),
							second =
								SplitNode(
									orientation = SplitOrientation.Vertical,
									ratio = 0.6f,
									first = LeafArea(newAreaId(), SpaceKind.Viewport2D),
									second = LeafArea(newAreaId(), SpaceKind.KeyformSheet),
								),
						),
					second =
						SplitNode(
							orientation = SplitOrientation.Vertical,
							ratio = 0.5f,
							first = LeafArea(newAreaId(), SpaceKind.Outliner),
							second = LeafArea(newAreaId(), SpaceKind.Properties),
						),
				),
		)
	val texture =
		Workspace(
			id = "texture",
			root =
				SplitNode(
					orientation = SplitOrientation.Horizontal,
					ratio = 0.35f,
					first =
						SplitNode(
							orientation = SplitOrientation.Vertical,
							ratio = 0.5f,
							first = LeafArea(newAreaId(), SpaceKind.UvEditor),
							second = LeafArea(newAreaId(), SpaceKind.UvEditor),
						),
					second =
						SplitNode(
							orientation = SplitOrientation.Horizontal,
							ratio = 0.65f,
							first = LeafArea(newAreaId(), SpaceKind.Viewport2D),
							second =
								SplitNode(
									orientation = SplitOrientation.Vertical,
									ratio = 0.65f,
									first =
										SplitNode(
											orientation = SplitOrientation.Vertical,
											ratio = 0.65f,
											first = LeafArea(newAreaId(), SpaceKind.Sources),
											second = LeafArea(newAreaId(), SpaceKind.Outliner),
										),
									second = LeafArea(newAreaId(), SpaceKind.Properties),
								),
						),
				),
		)
	val physics =
		Workspace(
			id = "physics",
			root = LeafArea(newAreaId(), SpaceKind.Viewport2D),
		)

	return InterfaceLayout(
		activeWorkspaceId = "modelling",
		workspaces = listOf(modelling, texture, physics),
	)
}