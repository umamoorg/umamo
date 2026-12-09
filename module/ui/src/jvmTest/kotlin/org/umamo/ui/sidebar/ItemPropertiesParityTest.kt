package org.umamo.ui.sidebar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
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
import org.umamo.ui.LocalSettings
import org.umamo.ui.properties.LocalPropertyTabRegistry
import org.umamo.ui.properties.PROPERTIES_VIEW_STATE_KEY
import org.umamo.ui.properties.PropertiesViewState
import org.umamo.ui.properties.PropertyTabId
import org.umamo.ui.properties.defaultPropertyTabRegistry
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.properties_field_head_x
import org.umamo.ui.resources.properties_field_head_z
import org.umamo.ui.resources.properties_field_length
import org.umamo.ui.resources.properties_field_tail_x
import org.umamo.ui.resources.properties_field_tail_z
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.commands.inMemorySettings
import org.umamo.ui.workspace.sidebar.SidebarState
import org.umamo.ui.workspace.spaces.properties.PropertiesSpace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Drawable a, a 100 px square centered on world (450, -350). */
private val DRAWABLE_A = SelectionTarget.Drawable(DrawableId("a"))

/** Drawable b, a 100 px square centered on world (650, -350). */
private val DRAWABLE_B = SelectionTarget.Drawable(DrawableId("b"))

/** Part p, holding a and b: 300 x 100 centered on world (550, -350). */
private val PART_P = SelectionTarget.Part(PartId("p"))

/** Warp w, its lattice 40 x 60 centered on world (120, -230). */
private val WARP_W = SelectionTarget.Deformer(DeformerId("w"))

/** Bone r, its head at world (30, -70), base angle 10, 40 long. */
private val ROTATION_R = SelectionTarget.Deformer(DeformerId("r"))

/** The parameter r is keyed on: at 0 r turns 5 more at scale 1, at 1 it turns 45 more at scale 2. */
private val PARAMETER = ParameterId("P")

/**
 * The sidebar's Item tab and the Properties panel's Object tab show the same item by the same rule and edit
 * it through the same writes: a value typed in one shows in the other, both keep the item after a deselect,
 * and both show the active item among several selected.  A part's box shows read-only in both and follows the
 * pose; a warp's lattice box edits in both; and a bone's rows write what the mode gives them, from either panel.
 */
class ItemPropertiesParityTest {
	/**
	 * A model with drawables a and b, two 100 px squares side by side in part p, a root warp w, and a root
	 * bone r keyed on P.
	 *
	 * @return PuppetModel The model.
	 */
	private fun model(): PuppetModel {
		/**
		 * A square drawable spanning canvas x from [left] to [left] + 100 and canvas y 300 to 400.
		 *
		 * @param String id The drawable's id.
		 * @param Float left The square's left edge on the canvas.
		 * @return Drawable The drawable.
		 */
		fun square(id: String, left: Float): Drawable {
			val corners = floatArrayOf(left, 300f, left + 100f, 300f, left + 100f, 400f, left, 400f)

			return Drawable(
				id = DrawableId(id),
				name = id,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = DrawableMesh.withLocalEqualToCanvas(corners, FloatArray(corners.size), intArrayOf(0, 1, 2, 0, 2, 3)),
				geometryGrid = null,
			)
		}

		val warp =
			Deformer.Warp(
				DeformerId("w"),
				"w",
				null,
				null,
				1,
				1,
				true,
				KeyformGrid(
					listOf(KeyformAxis(ParameterId("unposed"), floatArrayOf(0f))),
					listOf(KeyformCell(intArrayOf(0), WarpLatticeForm(floatArrayOf(100f, 200f, 140f, 200f, 100f, 260f, 140f, 260f)))),
				),
			)
		val rotation =
			Deformer.Rotation(
				DeformerId("r"),
				"r",
				null,
				null,
				10f,
				KeyformGrid(
					listOf(KeyformAxis(PARAMETER, floatArrayOf(0f, 1f))),
					listOf(
						KeyformCell(intArrayOf(0), RotationPivotForm(30f, 70f, 5f, 1f)),
						KeyformCell(intArrayOf(1), RotationPivotForm(30f, 70f, 45f, 2f)),
					),
				),
				length = 40f,
			)

		return PuppetModel(
			parameters = listOf(Parameter(PARAMETER, "P", min = 0f, max = 1f, default = 0f)),
			parts = listOf(Part(PartId("p"), "p", children = listOf(OrgChild.Drawable(DrawableId("a")), OrgChild.Drawable(DrawableId("b"))))),
			deformers = listOf(warp, rotation),
			drawables = listOf(square("a", 400f), square("b", 600f)),
			rootChildren = listOf(OrgChild.Part(PartId("p"))),
			rootPartId = null,
		)
	}

	/**
	 * Drawable a's horizontal center in canvas pixels, which with the world origin at the canvas origin is its
	 * world x.
	 *
	 * @param EditorSession session The session holding the model.
	 * @return Float The center.
	 */
	private fun worldCenterX(session: EditorSession): Float {
		val positions = session.model.value.drawables.first { drawable -> drawable.id == DRAWABLE_A.id }.mesh!!.positions
		val xs = positions.filterIndexed { coordinateIndex, _ -> coordinateIndex % 2 == 0 }

		return (xs.min() + xs.max()) / 2f
	}

	/**
	 * Mounts the Properties panel on its Object tab beside an open sidebar on its Item tab, both over
	 * [session], at density 1.
	 *
	 * @param EditorSession session The session both panels read and write.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun ComposeUiTest.mountBoth(session: EditorSession) {
		val settings = inMemorySettings()
		val propertiesScope = AreaScope("properties")
		propertiesScope.spaceState(PROPERTIES_VIEW_STATE_KEY) { PropertiesViewState() }.activeTab = PropertyTabId.Object
		val sidebarRegistry = builtInSidebarRegistry()
		setContent {
			UmamoTheme {
				ProvideSidebarLocals(
					session,
					sidebarRegistry,
					LocalDensity provides Density(1f),
					LocalSettings provides settings,
					LocalPropertyTabRegistry provides defaultPropertyTabRegistry(),
				) {
					Row {
						Box(modifier = Modifier.size(360.dp, 500.dp)) {
							PropertiesSpace(propertiesScope)
						}
						SidebarDrawerInArea("area-1", SidebarState(), width = 420.dp, height = 500.dp)
					}
				}
			}
		}
		waitForIdle()
	}

	/**
	 * Types [typed] into the field showing [shown], the [index]th such field in composition order (the
	 * Properties panel's before the sidebar's).
	 *
	 * @param String shown The text the field shows.
	 * @param Int index Which of the fields showing it.
	 * @param String typed What to type.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun ComposeUiTest.typeInto(shown: String, index: Int, typed: String) {
		onAllNodesWithText(shown)[index].performMouseInput { click() }
		waitForIdle()
		onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
		waitForIdle()
	}

	/**
	 * Selects [target] alone and mounts both panels over a fresh session.
	 *
	 * @param SelectionTarget target The item to show.
	 * @return EditorSession The session.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun ComposeUiTest.mountShowing(target: SelectionTarget): EditorSession {
		val session = EditorSession(model())
		session.setSelection(Selection(setOf(target), target))
		mountBoth(session)

		return session
	}

	/**
	 * Clicks the [index]th field showing [shown] and asserts no text entry opened: the field is read-only.
	 *
	 * @param String shown The text the field shows.
	 * @param Int index Which of the fields showing it.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun ComposeUiTest.assertReadOnly(shown: String, index: Int) {
		onAllNodesWithText(shown)[index].performMouseInput { click() }
		waitForIdle()
		onAllNodes(hasSetTextAction() and isFocused()).assertCountEquals(0)
	}

	/** A Position X typed in either panel shows in both. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun anEditInEitherPanelShowsInBoth() =
		runComposeUiTest {
			val session = EditorSession(model())
			session.setSelection(Selection(setOf(DRAWABLE_A), DRAWABLE_A))
			mountBoth(session)
			onAllNodesWithText("450.0").assertCountEquals(2)
			typeInto("450.0", index = 1, typed = "137")
			onAllNodesWithText("137.0").assertCountEquals(2)
			typeInto("137.0", index = 0, typed = "251")
			onAllNodesWithText("251.0").assertCountEquals(2)
			runOnIdle { assertEquals(251f, worldCenterX(session), 0.01f) }
		}

	/** After a deselect both panels still show the item last made active. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun bothKeepTheItemAfterADeselect() =
		runComposeUiTest {
			val session = EditorSession(model())
			session.setSelection(Selection(setOf(DRAWABLE_A), DRAWABLE_A))
			mountBoth(session)
			runOnIdle { session.setSelection(Selection()) }
			waitForIdle()
			onAllNodesWithText("450.0").assertCountEquals(2)
		}

	/** Among several selected, both panels show the active item. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun bothShowTheActiveItemAmongSeveral() =
		runComposeUiTest {
			val session = EditorSession(model())
			session.setSelection(Selection(setOf(DRAWABLE_A, DRAWABLE_B), DRAWABLE_B))
			mountBoth(session)
			onAllNodesWithText("650.0").assertCountEquals(2)
			onAllNodesWithText("450.0").assertCountEquals(0)
		}

	/** A part shows the box around what it holds in both panels, read-only. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aPartShowsItsBoundsReadOnlyInBoth() =
		runComposeUiTest {
			mountShowing(PART_P)
			onAllNodesWithText("550.0").assertCountEquals(2)
			onAllNodesWithText("-350.0").assertCountEquals(2)
			onAllNodesWithText("300.0").assertCountEquals(2)
			onAllNodesWithText("100.0").assertCountEquals(2)
			assertReadOnly("550.0", index = 1)
		}

	/** A warp shows its lattice's box in both panels, and a Size typed in one resizes the whole warp in both. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aWarpsLatticeBoxShowsAndEditsInBoth() =
		runComposeUiTest {
			mountShowing(WARP_W)
			onAllNodesWithText("120.0").assertCountEquals(2)
			onAllNodesWithText("-230.0").assertCountEquals(2)
			onAllNodesWithText("40.0").assertCountEquals(2)
			onAllNodesWithText("60.0").assertCountEquals(2)

			typeInto("40.0", index = 0, typed = "80")
			onAllNodesWithText("80.0").assertCountEquals(2)
			onAllNodesWithText("120.0").assertCountEquals(2)
		}

	/**
	 * The shown bone's first key: the pivot the default pose draws it at.
	 *
	 * @param EditorSession session The session.
	 * @return RotationPivotForm The pivot.
	 */
	private fun firstKeyOf(session: EditorSession): RotationPivotForm {
		val bone = session.model.value.deformers.first { deformer -> deformer.id == ROTATION_R.id } as Deformer.Rotation

		return bone.geometryGrid!!.cells.first().form as RotationPivotForm
	}

	private fun boneOf(session: EditorSession): Deformer.Rotation = session.model.value.deformers.first { deformer -> deformer.id == ROTATION_R.id } as Deformer.Rotation

	/**
	 * In Object mode at the default pose a bone's Head, Length, Scale, and Base Angle write from either panel, each
	 * showing in both, while its Tail and its own Angle only show.  The Head and the Scale move every key; the tail is
	 * 40 from the head along the bone, which at 15 degrees leans to the right of straight up: 40 sin 15 across and 40
	 * cos 15 up.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun inObjectModeABonesHeadLengthScaleAndBaseAngleWriteInBoth() =
		runComposeUiTest {
			val session = mountShowing(ROTATION_R)

			for (label in listOf(Res.string.properties_field_head_x, Res.string.properties_field_head_z, Res.string.properties_field_tail_x, Res.string.properties_field_tail_z, Res.string.properties_field_length)) {
				onAllNodesWithText(getString(label), useUnmergedTree = true).assertCountEquals(2)
			}

			onAllNodesWithText("30.0").assertCountEquals(2)
			onAllNodesWithText("-70.0").assertCountEquals(2)
			onAllNodesWithText("40.4").assertCountEquals(2)
			onAllNodesWithText("-31.4").assertCountEquals(2)
			onAllNodesWithText("40.0").assertCountEquals(2)
			onAllNodesWithText("15.0").assertCountEquals(2)
			onAllNodesWithText("1.00").assertCountEquals(2)
			assertReadOnly("15.0", index = 1)
			assertReadOnly("40.4", index = 1)

			typeInto("30.0", index = 1, typed = "50")
			onAllNodesWithText("50.0").assertCountEquals(2)
			onAllNodesWithText("60.4").assertCountEquals(2)
			runOnIdle { assertTrue(boneOf(session).geometryGrid!!.cells.all { cell -> (cell.form as RotationPivotForm).originX == 50f }, "every key moved with the head") }

			typeInto("40.0", index = 0, typed = "60")
			onAllNodesWithText("60.0").assertCountEquals(2)
			runOnIdle { assertEquals(60f, boneOf(session).length) }

			typeInto("1.00", index = 1, typed = "2")
			onAllNodesWithText("2.00").assertCountEquals(2)
			runOnIdle { assertEquals(2f, firstKeyOf(session).scale, 1e-5f) }

			typeInto("10.0", index = 1, typed = "20")
			runOnIdle { assertEquals(20f, boneOf(session).baseAngle) }
			onAllNodesWithText("25.0").assertCountEquals(2)
		}

	/**
	 * While a bone is posed its Head, Angle, and Scale pose it unkeyed from either panel, each showing in both, and
	 * the document is left alone; its Tail, Length, and Base Angle only show.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun whileABoneIsPosedItsHeadAngleAndScalePoseItUnkeyedInBoth() =
		runComposeUiTest {
			val session = mountShowing(ROTATION_R)
			runOnIdle { session.togglePoseMode() }
			waitForIdle()
			val model = runOnIdle { session.model.value }
			assertReadOnly("40.0", index = 1)
			assertReadOnly("10.0", index = 1)
			assertReadOnly("40.4", index = 1)

			typeInto("15.0", index = 1, typed = "33")
			onAllNodesWithText("33.0").assertCountEquals(2)
			typeInto("30.0", index = 0, typed = "45")
			onAllNodesWithText("45.0").assertCountEquals(2)
			typeInto("1.00", index = 0, typed = "1.5")
			onAllNodesWithText("1.50").assertCountEquals(2)

			runOnIdle {
				val held = assertNotNull(session.pendingDeformerForms.value.pivots[ROTATION_R.id], "the bone holds the pose unkeyed")
				assertEquals(45f, held.originX, 1e-3f)
				assertEquals(23f, held.angle, 1e-3f, "the key's own angle, under the base angle's 10")
				assertEquals(1.5f, held.scale, 1e-5f)
				assertSame(model, session.model.value, "and the document is as it was")
			}
		}

	/**
	 * In Edit mode a bone's Tail edits its rest from the Properties panel, the head staying, while its own Angle and
	 * Scale only show.  The sidebar shows the bone's points there, so the rows are the Properties panel's alone.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun inEditModeABonesRowsEditItsRestInTheProperties() =
		runComposeUiTest {
			val session = mountShowing(ROTATION_R)
			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			runOnIdle { assertTrue(session.meshSelection.value.editsBones) }
			onAllNodesWithText("40.4").assertCountEquals(1)
			assertReadOnly("15.0", index = 0)
			assertReadOnly("1.00", index = 0)

			typeInto("40.4", index = 0, typed = "50")

			onAllNodesWithText("50.0").assertCountEquals(1)
			onAllNodesWithText("30.0").assertCountEquals(1)
			runOnIdle {
				assertEquals(30f, firstKeyOf(session).originX, 1e-3f, "the head stays where it was")
				assertTrue(boneOf(session).baseAngle > 10f, "the bone leans further to reach the tail")
				assertEquals("change.bone.move", session.historyView.value.steps.last().labelKey)
			}
		}

	/**
	 * A bone posed whole shows in both: Pose mode on a bone holds no elements, so the sidebar shows the item as the
	 * Properties panel does and not the element median.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aPosedBoneShowsInBoth() =
		runComposeUiTest {
			val session = mountShowing(ROTATION_R)
			runOnIdle { session.togglePoseMode() }
			waitForIdle()
			runOnIdle {
				assertEquals(EditorMode.Pose, session.mode.value)
				assertEquals(0, session.meshSelection.value.owners.size)
			}
			onAllNodesWithText("30.0").assertCountEquals(2)
			onAllNodesWithText("-70.0").assertCountEquals(2)
			onAllNodesWithText("15.0").assertCountEquals(2)
		}

	/**
	 * The read-only values are measured at the pose, so moving it moves them in both panels: at 35 degrees and a
	 * scale of 1.5 the tail is 60 from the head, 60 sin 35 across and 60 cos 35 up, while the Length stays the
	 * bone's own 40.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theReadOnlyValuesFollowThePose() =
		runComposeUiTest {
			val session = mountShowing(ROTATION_R)
			runOnIdle { session.commitPose(ParameterChange.SetValue(listOf(PARAMETER)), mapOf(PARAMETER to 0.5f)) }
			waitForIdle()
			onAllNodesWithText("35.0").assertCountEquals(2)
			onAllNodesWithText("1.50").assertCountEquals(2)
			onAllNodesWithText("64.4").assertCountEquals(2)
			onAllNodesWithText("-20.9").assertCountEquals(2)
			onAllNodesWithText("40.0").assertCountEquals(2)
		}
}