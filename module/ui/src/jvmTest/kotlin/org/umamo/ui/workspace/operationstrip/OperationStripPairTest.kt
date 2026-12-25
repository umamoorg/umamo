package org.umamo.ui.workspace.operationstrip

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.floatValue
import org.umamo.edit.transform.IndividualOriginScope
import org.umamo.edit.transform.MeshBounds
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.buildModalTransformCapture
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.common_lock_aspect_ratio
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.transform.BoneLanding
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.ObjectDriveRequest
import org.umamo.ui.transform.ShownPlacement
import org.umamo.ui.transform.boneHeadSources
import org.umamo.ui.transform.boneMovesOf
import org.umamo.ui.transform.captureBonePoses
import org.umamo.ui.transform.computeObjectDrive
import org.umamo.ui.transform.drawableWorldTransform
import org.umamo.ui.transform.elementEditStage
import org.umamo.ui.transform.registerBonePoseAdjustment
import org.umamo.ui.transform.setDrawableWorldSizeAdjustable
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBoneChain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The strip's Scale rows as one aspect-lockable pair, under real input: after a Size edit registers its Scale, a
 * typed Scale X carries Scale Z along while the lock is on and leaves it alone while it is off, and either way
 * the adjustment re-lands the drawable over the same step.  A Scale that moved a bone is one number: its lock is held
 * on, and either row sets both.
 */
@OptIn(ExperimentalTestApi::class)
class OperationStripPairTest {
	private val drawableId = DrawableId("d")

	/**
	 * A 100 x 100 square centered on canvas (500, 500).
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		val square = floatArrayOf(450f, 450f, 550f, 450f, 550f, 550f, 450f, 550f)

		return PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "d",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(square, FloatArray(square.size), intArrayOf(0, 1, 2, 0, 2, 3)),
						geometryGrid = null,
					),
				),
			rootChildren = emptyList(),
			rootPartId = null,
		)
	}

	/**
	 * A session whose last operation is a Size edit to 50 x 25: a Scale registered with factors 0.5 and 0.25.
	 *
	 * @return EditorSession The session.
	 */
	private fun sessionAfterASizeEdit(): EditorSession {
		val session = EditorSession(model())
		session.setDrawableWorldSizeAdjustable(drawableId, 50f, 25f, STRIP_AREA)
		assertNotNull(session.adjustableOperation.value, "precondition: the Size edit registered the strip")

		return session
	}

	/**
	 * Mounts the strip for [session]'s adjustable operation, expanded.
	 *
	 * @param EditorSession session The session.
	 */
	private fun ComposeUiTest.mountStrip(session: EditorSession) {
		setContent {
			UmamoTheme {
				val strip = remember { OperationStripState().also { state -> state.expanded = true } }
				val record = session.adjustableOperation.collectAsState().value
				CompositionLocalProvider(LocalOperationStrip provides strip) {
					if (record != null) {
						OperationStrip(record, session)
					}
				}
			}
		}
		waitForIdle()
	}

	/**
	 * A session whose last operation is a Pose-mode Scale of the lattice rig's root bone by 1.5, registered on the
	 * strip as a finished gesture registers it.
	 *
	 * @return EditorSession The session, in Pose mode with the bone holding the pose.
	 */
	private fun sessionAfterABoneScale(): EditorSession {
		val session = EditorSession(latticeRigModelWithBoneChain())
		val bone = SelectionTarget.Deformer(LATTICE_RIG_TURN)
		session.setSelection(Selection(setOf(bone), bone))
		session.setMode(EditorMode.Pose)
		val poses = captureBonePoses(session.model.value, listOf(LATTICE_RIG_TURN), session.elementEditStage())
		val transform =
			assertNotNull(
				buildModalTransformCapture(boneHeadSources(poses), TransformPivotMode.MedianPoint, IndividualOriginScope.WholeMesh, MeshOperatorKind.Scale, activeAnchor = null, cursorAnchor = null),
			)
		val landed = TransformGestureParameters(0f, 0f, 1.5f, 1.5f, 0f)
		val request = ObjectDriveRequest(MeshDriveRequest(MeshOperatorKind.Scale, landed, emptyList(), null, session.model.value), emptyMap(), boneMovesOf(transform, MeshOperatorKind.Scale, landed, poses), BoneLanding.Pose)
		val pivots = computeObjectDrive(request).bonePivots
		session.commitPendingDeformerForms(DeformerChange.PoseBone(pivots.keys.toList(), MeshOperatorKind.Scale), DeformerFormOverrides(pivots = pivots))
		assertNotNull(registerBonePoseAdjustment(session, STRIP_AREA, transform, poses, landed), "precondition: the Scale registered the strip")

		return session
	}

	/**
	 * Types [typed] into one of the fields showing [shown].
	 *
	 * @param String shown      The text the field shows.
	 * @param String typed      What to type.
	 * @param Int    fieldIndex Which of the fields showing [shown], from the top.
	 */
	private fun ComposeUiTest.typeInto(shown: String, typed: String, fieldIndex: Int = 0) {
		onAllNodesWithText(shown)[fieldIndex].performMouseInput {
			advanceEventTime(GESTURE_GAP_MILLIS)
			click()
		}
		waitForIdle()
		onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
		waitForIdle()
	}

	/**
	 * The drawable's world bounds in [session]'s model.
	 *
	 * @param EditorSession session The session.
	 * @return MeshBounds The bounds.
	 */
	private fun boundsOf(session: EditorSession): MeshBounds = assertNotNull(drawableWorldTransform(session.model.value, ShownPlacement(emptyMap()), drawableId, EditorMode.Object)).bounds

	/** Locked, a typed Scale X scales Scale Z by the same factor, and the drawable re-lands at both. */
	@Test
	fun aLockedScaleRowCarriesItsPartner() =
		runComposeUiTest {
			val session = sessionAfterASizeEdit()
			val stepsBefore = session.historyView.value.steps.size
			mountStrip(session)
			onNodeWithContentDescription(LOCK_ASPECT).performClick()
			waitForIdle()

			typeInto("0.50", "1")

			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(1f, record.parameters.floatValue(TransformParameterKeys.SCALE_X, Float.NaN))
			assertEquals(0.5f, record.parameters.floatValue(TransformParameterKeys.SCALE_Z, Float.NaN), "the locked partner keeps the ratio")
			assertEquals(TransformParameterKeys.SCALE_X, record.adjustedKey, "the pair adjusts as one setting, named by its first row")
			assertEquals(100f, boundsOf(session).width, 1e-3f)
			assertEquals(50f, boundsOf(session).height, 1e-3f)
			assertEquals(stepsBefore, session.historyView.value.steps.size, "the adjustment amends the Size edit's step")
		}

	/** Unlocked, a typed Scale X leaves Scale Z where the Size edit put it. */
	@Test
	fun anUnlockedScaleRowLeavesItsPartner() =
		runComposeUiTest {
			val session = sessionAfterASizeEdit()
			mountStrip(session)

			typeInto("0.50", "1")

			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(1f, record.parameters.floatValue(TransformParameterKeys.SCALE_X, Float.NaN))
			assertEquals(0.25f, record.parameters.floatValue(TransformParameterKeys.SCALE_Z, Float.NaN))
			assertEquals(100f, boundsOf(session).width, 1e-3f)
			assertEquals(25f, boundsOf(session).height, 1e-3f)
		}

	/** A bone's scale is one number: the lock shows on and cannot be released, and a typed Scale Z sets Scale X too. */
	@Test
	fun aBonesScaleIsOneNumberOnBothRows() =
		runComposeUiTest {
			val session = sessionAfterABoneScale()
			val stepsBefore = session.historyView.value.steps.size
			mountStrip(session)
			onNodeWithContentDescription(getString(Res.string.common_lock_aspect_ratio)).assertIsNotEnabled()

			typeInto("1.50", "2", fieldIndex = 1)

			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(2f, record.parameters.floatValue(TransformParameterKeys.SCALE_Z, Float.NaN))
			assertEquals(2f, record.parameters.floatValue(TransformParameterKeys.SCALE_X, Float.NaN), "the other row takes the same number")
			assertEquals(2f, assertNotNull(session.pendingDeformerForms.value.pivots[LATTICE_RIG_TURN]).scale, 1e-4f, "and the bone is posed at it")
			assertEquals(stepsBefore, session.historyView.value.steps.size, "the adjustment amends the gesture's step")
		}

	private companion object {
		const val STRIP_AREA = "viewport-1"
		const val GESTURE_GAP_MILLIS = 1000L
		const val LOCK_ASPECT = "Lock Aspect Ratio"
	}
}