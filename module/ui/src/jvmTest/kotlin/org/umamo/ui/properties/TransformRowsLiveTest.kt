package org.umamo.ui.properties

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Pose
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.kit.field.LocalScrubCancel
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.viewport.MirrorSessionIntoLiveParams
import org.umamo.ui.viewport.uv.RecordingPuppetRenderSync
import org.umamo.ui.workspace.operationstrip.LocalOperationStripArea
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Transform rows against what the viewport shows, not what the session last committed: a parameter scrub moves a
 * drawable's, a part's, a warp's, and a bone's numbers with each frame and commits the pose once; an undo moves them
 * back; an unkeyed pose moves a bone's numbers and those of the art under it; a gesture's preview moves them over
 * that; and Edit mode shows the rig at rest whatever was scrubbed.
 *
 * Driven through a composition with the hand-off and its mirror the document shell provides, because the three
 * sources a row reads meet only there: the pose in the live hand-off, the unkeyed forms in the session, and a
 * gesture's forms in the hand-off again.
 */
@OptIn(ExperimentalTestApi::class)
class TransformRowsLiveTest {
	private val parameter = ParameterId("Sway")
	private val spine = DeformerId("spine")
	private val cage = DeformerId("cage")
	private val art = DrawableId("art")
	private val group = PartId("group")

	/** What a mounted case scrubs and previews through. */
	private class Mounted(session: EditorSession) {
		val liveParams = LiveParams(session.pose.value)
		val handle = LiveParamsAdapter(liveParams, session)
	}

	/**
	 * A bone whose pivot sits on canvas (12, -7) and moves 30 right at the parameter's maximum, with a 10 x 10 quad
	 * of art under it centered 5 right of the pivot, in a part of its own; and a warp over canvas x 100..200 that
	 * moves 40 right at the maximum.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		val axis = listOf(KeyformAxis(parameter, floatArrayOf(-1f, 0f, 1f)))
		val pivots = listOf(12f, 12f, 42f).mapIndexed { keyIndex, originX -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(originX, -7f, 0f, 1f)) }
		val lattices =
			listOf(100f, 100f, 140f).mapIndexed { keyIndex, left ->
				KeyformCell(intArrayOf(keyIndex), WarpLatticeForm(floatArrayOf(left, 100f, left + 100f, 100f, left, 200f, left + 100f, 200f)))
			}

		return PuppetModel(
			parameters = listOf(Parameter(parameter, "Sway", min = -1f, max = 1f, default = 0f)),
			parts = listOf(Part(group, "Group", listOf(OrgChild.Drawable(art)))),
			deformers =
				listOf(
					Deformer.Rotation(id = spine, name = "spine", parent = null, partId = null, baseAngle = 0f, length = 20f, geometryGrid = KeyformGrid(axis, pivots)),
					Deformer.Warp(id = cage, name = "cage", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = KeyformGrid(axis, lattices)),
				),
			drawables =
				listOf(
					Drawable(
						id = art,
						name = "art",
						parentDeformerId = spine,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, -10f, 10f, -10f, 10f, 0f, 0f, 0f), FloatArray(8), intArrayOf(0, 1, 2, 0, 2, 3)),
						geometryGrid = null,
					),
				),
			rootChildren = listOf(OrgChild.Part(group)),
			rootPartId = null,
		)
	}

	private fun sessionSelecting(target: SelectionTarget, pose: Pose = emptyMap()): EditorSession {
		val session = EditorSession(model(), initialPose = pose)
		session.setSelection(Selection(setOf(target), target))

		return session
	}

	/**
	 * Mounts the Transform section's rows for [target] with the live hand-off and its mirror, as the document shell
	 * provides them.
	 *
	 * @param EditorSession   session The session.
	 * @param SelectionTarget target  The shown item.
	 * @return Mounted The hand-off the case drives.
	 */
	private fun ComposeUiTest.mountRows(session: EditorSession, target: SelectionTarget): Mounted {
		val mounted = Mounted(session)
		setContent {
			UmamoTheme {
				val puppet by session.model.collectAsState()
				MirrorSessionIntoLiveParams(mounted.liveParams, session)
				CompositionLocalProvider(
					LocalPuppet provides puppet,
					LocalEditorSession provides session,
					LocalLiveParams provides mounted.handle,
					LocalPuppetRenderSync provides RecordingPuppetRenderSync(),
					LocalScrubCancel provides ScrubCancelController(),
					LocalOperationStripArea provides { "viewport-1" },
					// A keyable row's menu reads its commands from the registry.
					LocalCommands provides CommandRegistry(),
					LocalKeymap provides defaultKeymap(),
				) {
					Column(modifier = Modifier.size(width = 400.dp, height = 400.dp)) {
						val context = PropertyContext(puppet, Selection(setOf(target), target), target, session)

						for (row in TransformSection.rows(context)) {
							row.content(context)
						}
					}
				}
			}
		}
		waitForIdle()

		return mounted
	}

	/**
	 * Scrubs the parameter to its maximum over [target]'s rows and checks that [count] fields run from [rest] to
	 * [posed] before anything is committed, hold through the commit, and return on undo.
	 *
	 * @param SelectionTarget target The shown item.
	 * @param String          rest   What the fields read at the default pose.
	 * @param String          posed  What they read at the parameter's maximum.
	 * @param Int             count  How many fields read it.
	 */
	private fun followsAScrub(target: SelectionTarget, rest: String, posed: String, count: Int) =
		runComposeUiTest {
			val session = sessionSelecting(target)
			val mounted = mountRows(session, target)
			val committed = session.pose.value
			onAllNodesWithText(rest).assertCountEquals(count)

			runOnIdle { mounted.handle.preview(parameter, 1f) }
			waitForIdle()

			onAllNodesWithText(posed).assertCountEquals(count)
			onAllNodesWithText(rest).assertCountEquals(0)
			assertEquals(committed, session.pose.value, "the scrub has committed nothing yet")

			runOnIdle { mounted.handle.commit(setOf(parameter)) }
			waitForIdle()
			onAllNodesWithText(posed).assertCountEquals(count)
			assertEquals(1f, session.pose.value[parameter])

			runOnIdle { session.undo() }
			waitForIdle()
			onAllNodesWithText(rest).assertCountEquals(count)
			onAllNodesWithText(posed).assertCountEquals(0)
		}

	@Test
	fun aDrawablesNumbersFollowAScrub() = followsAScrub(SelectionTarget.Drawable(art), "17.0", "47.0", count = 1)

	@Test
	fun aPartsNumbersFollowAScrub() = followsAScrub(SelectionTarget.Part(group), "17.0", "47.0", count = 1)

	@Test
	fun aWarpsNumbersFollowAScrub() = followsAScrub(SelectionTarget.Deformer(cage), "150.0", "190.0", count = 1)

	/** A bone's Head X and Tail X both move: it points straight up, so the two share an x. */
	@Test
	fun aBonesNumbersFollowAScrub() = followsAScrub(SelectionTarget.Deformer(spine), "12.0", "42.0", count = 2)

	/**
	 * Publishes a drag of the art to a quad centered on world x 60 over [target]'s rows, as an Object-mode gesture's
	 * frame does, and checks that the field reading 17 reads 60 and reads 17 again once the gesture ends.
	 *
	 * @param SelectionTarget target The shown item: the art, or the part holding it.
	 */
	private fun followsADragOfTheArt(target: SelectionTarget) =
		runComposeUiTest {
			val session = sessionSelecting(target)
			val mounted = mountRows(session, target)
			onAllNodesWithText("17.0").assertCountEquals(1)

			runOnIdle { mounted.liveParams.drawablePreview = mapOf(art to floatArrayOf(55f, 0f, 65f, 0f, 65f, 10f, 55f, 10f)) }
			waitForIdle()
			onAllNodesWithText("60.0").assertCountEquals(1)
			onAllNodesWithText("17.0").assertCountEquals(0)

			runOnIdle { mounted.liveParams.drawablePreview = emptyMap() }
			waitForIdle()
			onAllNodesWithText("17.0").assertCountEquals(1)
		}

	/** An Object-mode drag of a drawable moves its numbers while it runs, before it lands. */
	@Test
	fun aDrawablesNumbersFollowAnObjectModeDragOfIt() = followsADragOfTheArt(SelectionTarget.Drawable(art))

	/** The part holding that drawable follows the same drag. */
	@Test
	fun aPartsNumbersFollowAnObjectModeDragOfItsArt() = followsADragOfTheArt(SelectionTarget.Part(group))

	/** An unkeyed pose moves a bone's numbers, a gesture's preview moves them over it, and its end leaves the pose. */
	@Test
	fun anUnkeyedPoseAndAGesturesPreviewMoveABonesNumbers() =
		runComposeUiTest {
			val target = SelectionTarget.Deformer(spine)
			val session = sessionSelecting(target)
			val mounted = mountRows(session, target)
			onAllNodesWithText("12.0").assertCountEquals(2)

			runOnIdle { session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(spine), MeshOperatorKind.Grab), pivotAt(21f)) }
			waitForIdle()
			onAllNodesWithText("21.0").assertCountEquals(2)

			runOnIdle { mounted.liveParams.formPreview = pivotAt(33f) }
			waitForIdle()
			onAllNodesWithText("33.0").assertCountEquals(2)
			onAllNodesWithText("21.0").assertCountEquals(0)

			runOnIdle { mounted.liveParams.formPreview = DeformerFormOverrides.Empty }
			waitForIdle()
			onAllNodesWithText("21.0").assertCountEquals(2)
		}

	/**
	 * Poses the bone unkeyed over [target]'s rows and checks that the field reading 17 reads 26, where the pose puts
	 * the art, and reads 17 again once the pose is cleared.
	 *
	 * @param SelectionTarget target The shown item: the art under the bone, or the part holding it.
	 */
	private fun followsAnUnkeyedPose(target: SelectionTarget) =
		runComposeUiTest {
			val session = sessionSelecting(target)
			mountRows(session, target)
			onAllNodesWithText("17.0").assertCountEquals(1)

			runOnIdle { session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(spine), MeshOperatorKind.Grab), pivotAt(21f)) }
			waitForIdle()

			onAllNodesWithText("26.0").assertCountEquals(1)
			onAllNodesWithText("17.0").assertCountEquals(0)

			runOnIdle { session.undo() }
			waitForIdle()
			onAllNodesWithText("17.0").assertCountEquals(1)
		}

	/** The art under a bone holding an unkeyed pose shows where that pose puts it. */
	@Test
	fun anUnkeyedPoseMovesTheNumbersOfTheArtUnderTheBone() = followsAnUnkeyedPose(SelectionTarget.Drawable(art))

	/** So does the part holding that art, at the pose it was already measured at. */
	@Test
	fun anUnkeyedPoseMovesTheNumbersOfThePartHoldingThatArt() = followsAnUnkeyedPose(SelectionTarget.Part(group))

	/** Edit mode shows the rig at rest and takes no scrub; leaving it shows the pose again. */
	@Test
	fun editModeShowsTheRigAtRestWhateverWasScrubbed() =
		runComposeUiTest {
			val target = SelectionTarget.Drawable(art)
			val session = sessionSelecting(target, mapOf(parameter to 1f))
			val mounted = mountRows(session, target)
			onAllNodesWithText("47.0").assertCountEquals(1)

			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			assertEquals(EditorMode.Edit, session.mode.value)
			onAllNodesWithText("17.0").assertCountEquals(1)

			runOnIdle { mounted.handle.preview(parameter, -1f) }
			waitForIdle()
			onAllNodesWithText("17.0").assertCountEquals(1)

			runOnIdle { session.setMode(EditorMode.Object) }
			waitForIdle()
			onAllNodesWithText("47.0").assertCountEquals(1)
		}

	/**
	 * The bone's pivot at ([originX], -7) with its keys' turn and size.
	 *
	 * @param Float originX The pivot's x.
	 * @return DeformerFormOverrides The form, for the bone alone.
	 */
	private fun pivotAt(originX: Float): DeformerFormOverrides = DeformerFormOverrides(pivots = mapOf(spine to RotationPivotForm(originX, -7f, 0f, 1f)))
}