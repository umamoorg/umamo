package org.umamo.ui.workspace.spaces.sources

import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.StringResource
import org.umamo.ui.resources.*
import org.umamo.ui.theme.UmamoColors
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.theme.UmamoIcons

/**
 * How a row's leading icon reads: the glyph, its tint, and the status word the glyph's tooltip carries.
 *
 * @property UmamoIcon       icon        The glyph.
 * @property Color           tint        The glyph's color.
 * @property StringResource? statusLabel The row's status as a tooltip, or null for a row with none.
 */
internal class SourcesRowVisual(
	val icon: UmamoIcon,
	val tint: Color,
	val statusLabel: StringResource?,
)

/**
 * Maps a Sources tree row to its leading icon, status tint, and tooltip label.
 *
 * The glyph identifies the row kind while the tint signals binding status (settled, caution,
 * missing/unbound, or ignored).  Pure, so the mapping is testable without a composition.
 *
 * @param SourcesNode node   The row.
 * @param UmamoIcons  icons  The icon set.
 * @param UmamoColors colors The palette.
 * @return SourcesRowVisual The glyph, tint, and tooltip.
 */
internal fun sourcesRowVisual(node: SourcesNode, icons: UmamoIcons, colors: UmamoColors): SourcesRowVisual =
	when (node.kind) {
		is SourcesNodeKind.Source -> {
			when (node.status) {
				SourcesStatus.Missing -> SourcesRowVisual(icons.missingFile, colors.signalBad, Res.string.sources_status_missing)
				SourcesStatus.Unknown -> SourcesRowVisual(icons.sources, colors.text, Res.string.sources_status_unknown)
				else -> SourcesRowVisual(icons.sources, colors.text, Res.string.sources_status_present)
			}
		}

		is SourcesNodeKind.Layer -> {
			when (node.status) {
				SourcesStatus.Unbound -> SourcesRowVisual(icons.unlinked, colors.signalBad, Res.string.sources_status_unbound)

				SourcesStatus.BoundByName -> SourcesRowVisual(icons.linked, colors.signalCaution, Res.string.sources_status_bound_unstable)

				// Bound to a layer its file no longer lists.
				SourcesStatus.NeedsReview -> SourcesRowVisual(icons.unlinked, colors.signalCaution, Res.string.sources_status_needs_review)

				// Bound to a layer the file still lists, but with no pixels left.
				SourcesStatus.Emptied -> SourcesRowVisual(icons.unlinked, colors.signalCaution, Res.string.sources_status_emptied)

				// Bound to a key the replacement file does not mint.
				SourcesStatus.SourceReplaced -> SourcesRowVisual(icons.unlinked, colors.signalCaution, Res.string.sources_status_replaced)

				// Excluded from the rig by choice; muted because no decision is pending.
				SourcesStatus.Ignored -> SourcesRowVisual(icons.unlinked, colors.textMuted, Res.string.sources_status_ignored)

				else -> SourcesRowVisual(icons.linked, colors.signalGood, Res.string.sources_status_bound)
			}
		}

		is SourcesNodeKind.Tile -> {
			when (node.status) {
				SourcesStatus.Unplaced -> SourcesRowVisual(icons.spaceTexture, colors.signalCaution, Res.string.sources_status_unplaced)

				// Bound to a file the document does not list.
				SourcesStatus.SourceNotListed -> SourcesRowVisual(icons.spaceTexture, colors.signalCaution, Res.string.sources_status_source_not_listed)

				else -> SourcesRowVisual(icons.spaceTexture, colors.text, null)
			}
		}

		is SourcesNodeKind.Drawable -> {
			SourcesRowVisual(icons.mesh, colors.outlinerObjectTint, null)
		}

		// All tiles under this group are unbound or missing a listed source; the heading carries their status.
		SourcesNodeKind.UnboundGroup -> {
			SourcesRowVisual(icons.unlinked, colors.signalBad, Res.string.sources_status_unbound)
		}
	}