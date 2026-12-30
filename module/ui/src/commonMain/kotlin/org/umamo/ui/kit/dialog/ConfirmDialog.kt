package org.umamo.ui.kit.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.Surface
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.button.Button
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.dialog_cancel
import org.umamo.ui.resources.dialog_confirm
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography

/**
 * An extra button beside a dialog's own - "Don't Save" beside a confirmation's Save and Cancel, "Don't Show
 * Again" beside an alert's OK.
 *
 * @property String   label    The already-localized button label.
 * @property Function onSelect Called when the user picks it.
 */
class DialogChoice(
	val label: String,
	val onSelect: () -> Unit,
)

/**
 * A modal confirmation dialog with a scrim, centered message card, cancel/confirm buttons, and an
 * optional third [alternative] button on the left.  The caller owns the visible state and actions.
 *
 * @param String        message      The already-localized prompt shown in the card.
 * @param Function      onConfirm    Called when the user confirms the action.
 * @param Function      onCancel     Called when the user cancels (Cancel button or scrim click).
 * @param Modifier      modifier     Layout modifier for the scrim.
 * @param String?       confirmLabel An already-localized confirm button label; null uses the default "Confirm".
 * @param String?       cancelLabel  An already-localized cancel button label; null uses the default "Cancel".
 * @param DialogChoice? alternative  A third choice shown at the left, or null for a two-button dialog.
 */
@Composable
fun ConfirmDialog(
	message: String,
	onConfirm: () -> Unit,
	onCancel: () -> Unit,
	modifier: Modifier = Modifier,
	confirmLabel: String? = null,
	cancelLabel: String? = null,
	alternative: DialogChoice? = null,
) {
	val colors = LocalUmamoColors.current
	Box(
		// Suppress default hover/press indication across the scrim.
		modifier =
			modifier
				.fillMaxSize()
				.background(colors.overlayScrim)
				.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel),
		contentAlignment = Alignment.Center,
	) {
		Surface(
			// The card swallows clicks (enabled = false) so a press on it is not read as a scrim dismissal.
			modifier = Modifier.widthIn(min = 280.dp, max = 420.dp).clickable(enabled = false, onClick = {}),
			color = colors.panelBackground,
			shape = LocalUmamoShapes.current.medium,
			border = BorderStroke(1.dp, colors.panelBorder),
			shadowElevation = 8.dp,
		) {
			Column(modifier = Modifier.padding(20.dp)) {
				Text(text = message, style = LocalUmamoTypography.current.bodyMedium)
				Row(
					modifier = Modifier.padding(top = 20.dp).fillMaxWidth(),
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					alternative?.let { choice -> Button(label = choice.label, onClick = choice.onSelect, primary = false) }
					Spacer(modifier = Modifier.weight(1f))
					Button(label = cancelLabel ?: stringResource(Res.string.dialog_cancel), onClick = onCancel, primary = false)
					Button(label = confirmLabel ?: stringResource(Res.string.dialog_confirm), onClick = onConfirm, primary = true)
				}
			}
		}
	}
}