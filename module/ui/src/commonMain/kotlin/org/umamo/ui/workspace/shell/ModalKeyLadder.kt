package org.umamo.ui.workspace.shell

import androidx.compose.ui.input.key.Key
import org.umamo.edit.SelectionOps
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.editsElements
import org.umamo.edit.selectsObjects
import org.umamo.edit.transform.putDownSelectTool
import org.umamo.ui.action.KeyChord
import org.umamo.ui.action.keyName
import org.umamo.ui.workspace.commands.gestureRuns
import org.umamo.ui.workspace.commands.pieMenuEntriesFor

/*
 * Shell modal key precedence run in the root's onPreviewKeyEvent before keymap dispatch.
 * Arms are ordered by UI stacking; ModalKeyLadderTest pins this order.
 */

/** The commands that run during a brush stroke, which change nothing but the size of the brush. */
private val COMMANDS_DURING_A_STROKE = setOf("mesh.circleSelect.grow", "mesh.circleSelect.shrink")

/**
 * Routes a key event through the shell's modal precedence, falling through to the keymap when unclaimed.
 *
 * @param ShellKeyStroke  stroke Decoded key press.
 * @param ShellModalState state  Modal and dispatch state consulted by the ladder.
 * @return Boolean True when the event was consumed.
 */
internal fun handleModalKeyLadder(stroke: ShellKeyStroke, state: ShellModalState): Boolean =
	with(state) {
		val closeOpenMenu = menuBarController.closeOpenMenu
		val cancelInlineEdit = inlineEditController.cancel
		val cancelScrub = scrubCancel.cancel
		val isEscapeDown = stroke.isDown && stroke.key == Key.Escape
		val isEnter = stroke.key == Key.Enter || stroke.key == Key.NumPadEnter
		val isEnterDown = stroke.isDown && isEnter

		// Record Enter strokes before dispatch so a dialog raised by Enter starts with enterArmed=false.
		if (isEnter) {
			overlays.noteEnterStroke(stroke.isDown)
		}

		// Ordered to match ShellOverlayState.topmostModalAlert (painted in reverse by ShellModalOverlays).
		// Armed-Enter gating prevents an already-held Enter auto-repeat from immediately dismissing a new alert.
		val isArmedEnterDown = isEnterDown && overlays.enterArmed

		when {
			// Confirm dialog owns the keyboard so shortcuts (like Space for palette) cannot fire behind it.
			overlays.pendingConfirm != null -> {
				if (isArmedEnterDown) {
					overlays.confirmPending()
				} else if (isEscapeDown) {
					overlays.cancelPending()
				}

				true
			}

			// Open file-failure alert swallows all keys except the copy chord for its selectable message text.
			overlays.openFailure != null -> {
				if (isEscapeDown || isArmedEnterDown) {
					overlays.dismissOpenFailure()
				}

				!isCopyChord(stroke)
			}

			// App-layer alert (read-only open, failed save).
			overlays.pendingAlert != null -> {
				if (isEscapeDown || isArmedEnterDown) {
					overlays.dismissAlert()
				}

				!isCopyChord(stroke)
			}

			// Export-report alert.
			overlays.exportReport != null -> {
				if (isEscapeDown || isArmedEnterDown) {
					overlays.dismissExportReport()
				}

				!isCopyChord(stroke)
			}

			// Repack-refusal alert.
			overlays.repackReport != null -> {
				if (isEscapeDown || isArmedEnterDown) {
					overlays.dismissRepackReport()
				}

				!isCopyChord(stroke)
			}

			// Open menu bar dropdowns are non-focusable for hover sweep, so this ladder sees keys before the bar.
			closeOpenMenu != null -> {
				if (isEscapeDown) {
					closeOpenMenu()
					true
				} else {
					false
				}
			}

			// Chord capture owns all keys so Escape cancels capture without closing its host overlay.
			keyCapture.active -> {
				false
			}

			// Scrubbed number fields are unfocused; intercept Escape so it aborts the scrub instead of closing its host overlay.
			isEscapeDown && cancelScrub != null -> {
				cancelScrub()
				true
			}

			// Self-focused overlays (preferences, Help dialogs, palette) claim Escape and yield other keys to their content.
			overlays.selfFocusedOverlayOpen -> {
				if (isEscapeDown) {
					overlays.closeTopmostSelfFocused()
					true
				} else {
					false
				}
			}

			// Inline editor (workspace rename) claims Escape and lets typing fall through.
			cancelInlineEdit != null -> {
				if (isEscapeDown) {
					cancelInlineEdit()
					true
				} else {
					false
				}
			}

			// A held brush stroke takes every key: Escape drops it, and only the brush's size can change under it.
			stroke.isDown && editorSession?.brushStrokeRunning?.value == true -> {
				if (isEscapeDown) {
					editorSession.requestMeshGestureCancel()
				} else {
					handleShellKey(stroke, state)
				}

				true
			}

			// Cancel an active modal operator (mesh, object, or UV) before any selection clear.
			isEscapeDown && editorSession?.activeOperator != null -> {
				editorSession.clearActiveOperator()
				true
			}

			// Confirm an active modal operator.
			isEnterDown && editorSession?.activeOperator != null -> {
				editorSession.requestMeshConfirm()
				true
			}

			// Open pie menu consumes all keys; a digit invokes the entry that shows it.
			editorSession?.activePieMenu?.value != null && stroke.isDown -> {
				val openPie = editorSession.activePieMenu.value

				if (stroke.key == Key.Escape) {
					editorSession.closePieMenu()
				} else if (openPie != null) {
					val digit =
						when (stroke.key) {
							Key.One, Key.NumPad1 -> 1
							Key.Two, Key.NumPad2 -> 2
							Key.Three, Key.NumPad3 -> 3
							Key.Four, Key.NumPad4 -> 4
							Key.Five, Key.NumPad5 -> 5
							Key.Six, Key.NumPad6 -> 6
							Key.Seven, Key.NumPad7 -> 7
							Key.Eight, Key.NumPad8 -> 8
							Key.Nine, Key.NumPad9 -> 9
							else -> 0
						}
					val entry = pieMenuEntriesFor(openPie, commandRegistry).getOrNull(pieMenuNumbering.slotOf(digit))

					if (entry != null && entry.enabled) {
						// Invoke-then-close, matching the pointer pick's order.
						commandRegistry.invoke(entry.commandId, entry.argument)
						editorSession.closePieMenu()
					}
				}

				true
			}

			// Bare X / Z toggles axis lock during modal Grab / Scale and depth rotation axis during Pose Rotate.
			stroke.isDown && stroke.key == Key.X && !stroke.hasModifier && editorSession?.activeOperator != null -> {
				editorSession.toggleAxisConstraint(TransformAxisConstraint.AxisX)
				true
			}

			stroke.isDown && stroke.key == Key.Z && !stroke.hasModifier && editorSession?.activeOperator != null -> {
				editorSession.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
				true
			}

			// Bare T cycles the depth surface during Pose-mode Rotate.
			stroke.isDown &&
				stroke.key == Key.T &&
				!stroke.hasModifier &&
				editorSession?.activeMeshOperator?.value?.let { operator -> editorSession.meshOperatorRotatesInDepth(operator.kind) } == true -> {
				editorSession.cycleDepthSurface(announce = editorSession.axisConstraint.value == null)
				true
			}

			// Cancel any in-flight gesture before disarming so a queued pointer release cannot commit.
			(isEscapeDown || isEnterDown) && editorSession?.activeSelectTool?.value != null -> {
				editorSession.putDownSelectTool()
				true
			}

			// Armed keyform-sheet marquee hides the OS cursor, so Escape must disarm it.
			isEscapeDown && keyformSheets.armedBoxSelect() != null -> {
				keyformSheets.armedBoxSelect()?.disarmBoxSelect?.invoke()
				true
			}

			// An armed relation pick cancels on any bindable key press.
			stroke.isDown && relationPick.request != null && keyName(stroke.key) != null -> {
				relationPick.cancel()
				true
			}

			// Disarm Zoom Region before object-selection clear.
			isEscapeDown && editorSession?.zoomRegionArmedArea?.value != null -> {
				editorSession.disarmZoomRegion()
				true
			}

			// An in-flight drag of a panel or tab owns Escape.
			isEscapeDown && rowDragCancel.cancel != null -> {
				commandRegistry.invoke("row.dragCancel")
				true
			}

			// Active splitter drag lives inside SplitContainer, separate from AreaDragController.
			isEscapeDown && splitterDragCancel.cancel != null -> {
				commandRegistry.invoke("area.dragCancel")
				true
			}

			// Active area corner drag (split or join).
			isEscapeDown && dragController.isDragging -> {
				commandRegistry.invoke("area.dragCancel")
				true
			}

			// Cancel active box/circle drag without clearing selection.
			isEscapeDown && editorSession?.viewportGestureActive?.value == true -> {
				editorSession.requestMeshGestureCancel()
				true
			}

			// Put an armed brush down.  Whatever else runs over the brush has taken Escape above.
			(isEscapeDown || isEnterDown) && editorSession?.armedBrush?.value != null && !editorSession.viewportGestureActive.value -> {
				editorSession.clearBrush()
				true
			}

			// In element modes, Escape cancels an in-flight drag and leaves selection intact.
			isEscapeDown && editorSession != null && !editorSession.selectsObjects -> {
				editorSession.requestMeshGestureCancel()
				true
			}

			// Clear object selection only when whole objects are selected (Object mode or bone Pose mode).
			isEscapeDown &&
				editorSession?.selectsObjects != false &&
				selection?.selection?.isEmpty == false -> {
				selection.set(SelectionOps.clear())
				true
			}

			else -> {
				handleShellKey(stroke, state)
			}
		}
	}

/**
 * Returns true when a modal state blocks ordinary command input (checked by non-keyboard dispatchers such as MIDI).
 * ModalKeyLadderTest keeps this list aligned with [handleModalKeyLadder].
 *
 * @param ShellModalState state Modal state consulted by the ladder.
 * @return Boolean True while a modal holds input.
 */
internal fun shellHoldsInput(state: ShellModalState): Boolean =
	with(state) {
		overlays.topmostModalAlert != null ||
			menuBarController.closeOpenMenu != null ||
			keyCapture.active ||
			overlays.selfFocusedOverlayOpen ||
			inlineEditController.cancel != null ||
			editorSession?.activePieMenu?.value != null ||
			relationPick.request != null
	}

/**
 * Returns true when a held brush stroke keeps a command from running, so that nothing edits what it is painting over.
 *
 * @param ShellModalState state     Modal state consulted by the ladder.
 * @param String          commandId The command a key or a controller asks for.
 * @return Boolean True when the command has to wait for the release.
 */
internal fun strokeHoldsCommand(state: ShellModalState, commandId: String): Boolean =
	state.editorSession?.brushStrokeRunning?.value == true && commandId !in COMMANDS_DURING_A_STROKE

/**
 * Returns true when a gesture capturing the initial pose is active (modal transform, select drag, or scrub).
 *
 * @param ShellModalState state Modal state consulted by the ladder.
 * @return Boolean True while a pose-capturing gesture runs.
 */
internal fun gestureHoldsPose(state: ShellModalState): Boolean = gestureRuns(state.editorSession, state.scrubCancel)

/**
 * Translates a key press into a [KeyChord] and invokes its bound command, unless a held brush stroke keeps it from
 * running ([strokeHoldsCommand]).
 *
 * @param ShellKeyStroke  stroke Decoded key press.
 * @param ShellModalState state  The keymap to look in and the registry to dispatch into.
 * @return Boolean True when a bound command ran.
 */
private fun handleShellKey(stroke: ShellKeyStroke, state: ShellModalState): Boolean {
	if (!stroke.isDown) {
		return false
	}

	val pressedKeyName = keyName(stroke.key) ?: return false
	val chord =
		KeyChord(
			keyName = pressedKeyName,
			primaryModifier = stroke.primaryModifier,
			shift = stroke.shift,
			alt = stroke.alt,
			controlKey = stroke.controlKey,
		)
	val commandId = state.keymap.commandForPress(chord) ?: return false

	return !strokeHoldsCommand(state, commandId) && state.commandRegistry.invoke(commandId)
}

/**
 * Returns true when [stroke] is the platform copy chord (allowed through alerts for selectable text).
 *
 * @param ShellKeyStroke stroke Key stroke to inspect.
 * @return Boolean True when it copies.
 */
private fun isCopyChord(stroke: ShellKeyStroke): Boolean =
	stroke.key == Key.Copy || (stroke.key == Key.C && (stroke.primaryModifier || stroke.controlKey))