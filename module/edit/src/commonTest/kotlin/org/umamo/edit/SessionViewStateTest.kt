package org.umamo.edit

import org.umamo.edit.modifier.activeModifierOf
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.withDerivedRenderRoot
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ObjectModifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests restoring and gathering [SessionViewState] (docs/format/UMA.md § 7.4): restored state forms
 * the session baseline without creating undo steps or dirtying the document, and missing ids are
 * pruned against the model.
 */
class SessionViewStateTest {
	/**
	 * A drawable with or without a mesh.
	 *
	 * @param String  id     The drawable id.
	 * @param Boolean meshed Whether it carries a one-triangle mesh.
	 * @return Drawable The drawable.
	 */
	private fun drawable(id: String, meshed: Boolean): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = if (meshed) DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f), FloatArray(6), intArrayOf(0, 1, 2)) else null,
			geometryGrid = null,
		)

	/**
	 * A model of one part, the given drawables at the root, and one parameter.
	 *
	 * @param List drawables The model's drawables.
	 * @return PuppetModel The model.
	 */
	private fun model(drawables: List<Drawable>): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(ParameterId("ParamAngleX"), "Angle X", -30f, 30f, 0f)),
			parts = listOf(Part(PartId("face"), "Face", children = emptyList())),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = listOf(OrgChild.Part(PartId("face"))) + drawables.map { drawable -> OrgChild.Drawable(drawable.id) },
			rootPartId = null,
		).withDerivedRenderRoot()

	private val meshedModel = model(listOf(drawable("a", meshed = true), drawable("b", meshed = true)))

	/** A restored selection, parameter target, and tool state are the session's opening state, not steps on top of it. */
	@Test
	fun aSavedStateIsWhereTheHistoryStarts() {
		val saved =
			SessionViewState(
				selection = Selection(setOf(SelectionTarget.Drawable(DrawableId("a")), SelectionTarget.Part(PartId("face"))), SelectionTarget.Drawable(DrawableId("a"))),
				parameterSelection = ParameterSelection(setOf(ParameterId("ParamAngleX")), ParameterId("ParamAngleX")),
				cursor2d = Cursor2d(12f, -8f),
				uvCursor = UvCursor(0.25f, 0.75f),
				pivotMode = TransformPivotMode.Cursor,
				proportionalEnabled = true,
				proportionalSettings = ProportionalEditState(ProportionalFalloff.Sharp, 64f, connectedOnly = true),
				parameterControls = mapOf(ParameterId("ParamAngleX") to ParameterControl.Dial),
			)

		val session = EditorSession(meshedModel, initialViewState = saved)

		assertEquals(saved.selection, session.selection.value)
		assertEquals(saved.parameterSelection, session.parameterSelection.value)
		assertEquals(Cursor2d(12f, -8f), session.cursor2d.value)
		assertEquals(UvCursor(0.25f, 0.75f), session.uvCursor.value)
		assertEquals(TransformPivotMode.Cursor, session.pivotMode.value)
		assertEquals(ProportionalEditState(ProportionalFalloff.Sharp, 64f, connectedOnly = true), session.proportionalEdit.value)
		assertEquals(mapOf(ParameterId("ParamAngleX") to ParameterControl.Dial), session.parameterControls.value)
		assertFalse(session.canUndo.value, "nothing restored is an undo step")
		assertFalse(session.dirty.value, "and nothing restored is a change to the document")
		assertNull(session.notice.value, "and nothing restored posts a notice")
		assertEquals(saved, session.viewState(), "what the session gathers is what it opened with")
	}

	/** Proportional editing saved off keeps the configuration restored on toggle. */
	@Test
	fun aDisabledProportionalConfigurationComesBackOnToggle() {
		val saved = SessionViewState(proportionalSettings = ProportionalEditState(ProportionalFalloff.Root, 48f))

		val session = EditorSession(meshedModel, initialViewState = saved)
		assertNull(session.proportionalEdit.value)
		session.toggleProportionalEdit()

		assertEquals(ProportionalEditState(ProportionalFalloff.Root, 48f), session.proportionalEdit.value)
	}

	/** A saved id the model no longer has is dropped, and the active falls to a target that survived. */
	@Test
	fun referencesTheModelLacksAreDropped() {
		val saved =
			SessionViewState(
				selection = Selection(setOf(SelectionTarget.Drawable(DrawableId("a")), SelectionTarget.Drawable(DrawableId("gone"))), SelectionTarget.Drawable(DrawableId("gone"))),
				parameterSelection = ParameterSelection(setOf(ParameterId("ParamGone")), ParameterId("ParamGone")),
				parameterControls = mapOf(ParameterId("ParamGone") to ParameterControl.Dial, ParameterId("ParamAngleX") to ParameterControl.Slider),
			)

		val session = EditorSession(meshedModel, initialViewState = saved)

		assertEquals(Selection(setOf(SelectionTarget.Drawable(DrawableId("a"))), SelectionTarget.Drawable(DrawableId("a"))), session.selection.value)
		assertTrue(session.parameterSelection.value.isEmpty)
		assertEquals(mapOf(ParameterId("ParamAngleX") to ParameterControl.Slider), session.parameterControls.value)
	}

	/** Picking a parameter's control is no undo step and no change to the document, and following again clears it. */
	@Test
	fun aParameterControlIsNeitherAStepNorAChange() {
		val session = EditorSession(meshedModel)
		val angleX = ParameterId("ParamAngleX")
		val published = session.parameterControls.value

		session.setParameterControl(angleX, null)
		assertSame(published, session.parameterControls.value, "following a parameter that already follows publishes nothing")

		session.setParameterControl(angleX, ParameterControl.Dial)
		assertEquals(mapOf(angleX to ParameterControl.Dial), session.parameterControls.value)
		assertEquals(mapOf(angleX to ParameterControl.Dial), session.viewState().parameterControls, "a save gathers it")

		val picked = session.parameterControls.value
		session.setParameterControl(angleX, ParameterControl.Dial)
		assertSame(picked, session.parameterControls.value, "picking the same control again publishes nothing")

		session.setParameterControl(angleX, null)
		assertTrue(session.parameterControls.value.isEmpty(), "following the preference again leaves no entry")
		assertFalse(session.canUndo.value, "a pick is no undo step")
		assertFalse(session.dirty.value, "and no change to the document")
	}

	/**
	 * The weight tools' state opens as saved, fitted to the groups each drawable has, and is gathered back for the next
	 * save.  Drawable a has a group of the bone; drawable b has none.
	 */
	@Test
	fun theWeightToolsStateOpensAsSavedFittedToTheGroupsThereAre() {
		val bone = DeformerId("bone")
		val ghost = DeformerId("ghost")
		val grouped = drawable("a", meshed = true).copy(skin = SkinBinding(listOf(SkinInfluence(bone, IntArray(0), FloatArray(0), FloatArray(0)))))
		val groupedModel = model(listOf(grouped, drawable("b", meshed = true)))
		val saved =
			SessionViewState(
				vertexGroupWeight = 0.25f,
				autoNormalize = false,
				vertexGroups =
					mapOf(
						DrawableId("a") to VertexGroupState(VertexGroupRef.OfDeformer(bone), setOf(bone, ghost)),
						DrawableId("b") to VertexGroupState(VertexGroupRef.ParentShare, setOf(bone)),
						DrawableId("gone") to VertexGroupState(VertexGroupRef.ParentShare),
					),
			)

		val session = EditorSession(groupedModel, initialViewState = saved)
		val fitted =
			mapOf(
				DrawableId("a") to VertexGroupState(VertexGroupRef.OfDeformer(bone), setOf(bone)),
				DrawableId("b") to VertexGroupState(VertexGroupRef.ParentShare),
			)

		assertEquals(0.25f, session.vertexGroupWeight.value)
		assertFalse(session.autoNormalize.value)
		assertEquals(fitted, session.vertexGroups.value, "a lock of a deformer with no group, and a drawable the model lacks, are dropped")
		assertEquals(saved.copy(vertexGroups = fitted, proportionalSettings = DEFAULT_PROPORTIONAL_EDIT_STATE), session.viewState(), "what the session gathers is what it opened with")
		assertFalse(session.canUndo.value)
		assertFalse(session.dirty.value)

		val ungrouped = EditorSession(groupedModel, initialViewState = SessionViewState(vertexGroupWeight = 7f, vertexGroups = mapOf(DrawableId("b") to VertexGroupState(VertexGroupRef.OfDeformer(bone), setOf(bone)))))

		assertEquals(1f, ungrouped.vertexGroupWeight.value, "a saved weight is held to 0 through 1")
		assertTrue(ungrouped.vertexGroups.value.isEmpty(), "a drawable left with nothing remembered has no entry")
	}

	/** The weight tools' settings are neither undo steps nor changes to the document, and a write of what is held publishes nothing. */
	@Test
	fun aWeightToolSettingIsNeitherAStepNorAChange() {
		val session = EditorSession(meshedModel)
		val drawableId = DrawableId("a")

		assertEquals(DEFAULT_VERTEX_GROUP_WEIGHT, session.vertexGroupWeight.value)
		assertTrue(session.autoNormalize.value, "Auto Normalize is on until it is turned off")

		session.setVertexGroupWeight(0.5f)
		session.setVertexGroupWeight(Float.NaN)
		assertEquals(0.5f, session.vertexGroupWeight.value, "a weight that is not a number is ignored")
		session.setVertexGroupWeight(-3f)
		assertEquals(0f, session.vertexGroupWeight.value)
		session.setAutoNormalize(false)
		session.setActiveVertexGroup(drawableId, VertexGroupRef.ParentShare)
		session.setLockedVertexGroups(drawableId, setOf(DeformerId("bone")))

		val held = session.vertexGroups.value

		assertEquals(mapOf(drawableId to VertexGroupState(VertexGroupRef.ParentShare, setOf(DeformerId("bone")))), held)

		session.setActiveVertexGroup(drawableId, VertexGroupRef.ParentShare)
		session.setLockedVertexGroups(drawableId, setOf(DeformerId("bone")))

		assertSame(held, session.vertexGroups.value, "writing what is held publishes nothing")
		assertEquals(SessionViewState(proportionalSettings = DEFAULT_PROPORTIONAL_EDIT_STATE, vertexGroupWeight = 0f, autoNormalize = false, vertexGroups = held), session.viewState(), "a save gathers them")
		assertFalse(session.canUndo.value, "none of it is an undo step")
		assertFalse(session.dirty.value, "and none of it is a change to the document")
	}

	/** A saved slot reopens with the session, and one the model or the slot range lacks is dropped. */
	@Test
	fun savedControllerSlotsReopenFittedToTheModel() {
		val saved = SessionViewState(controllerSlots = mapOf(ParameterId("ParamAngleX") to 3, ParameterId("ParamGone") to 4))

		val session = EditorSession(meshedModel, initialViewState = saved)

		assertEquals(mapOf(ParameterId("ParamAngleX") to 3), session.controllerSlots.value, "the slot of a parameter the model lacks is dropped")
		assertEquals(mapOf(ParameterId("ParamAngleX") to 3), session.viewState().controllerSlots, "a save gathers it")
		assertFalse(session.canUndo.value, "the restore is no undo step")

		for (outOfRange in listOf(0, CONTROLLER_SLOT_COUNT + 1)) {
			val reopened = EditorSession(meshedModel, initialViewState = SessionViewState(controllerSlots = mapOf(ParameterId("ParamAngleX") to outOfRange)))

			assertTrue(reopened.controllerSlots.value.isEmpty(), "slot $outOfRange is no slot")
		}
	}

	/** Putting a parameter on a slot is no undo step and no change to the document, and None takes it off. */
	@Test
	fun aControllerSlotIsNeitherAStepNorAChange() {
		val session = EditorSession(meshedModel)
		val angleX = ParameterId("ParamAngleX")
		val published = session.controllerSlots.value

		session.setControllerSlot(angleX, null)
		assertSame(published, session.controllerSlots.value, "taking a parameter off no slot publishes nothing")

		session.setControllerSlot(angleX, CONTROLLER_SLOT_COUNT)
		assertEquals(mapOf(angleX to CONTROLLER_SLOT_COUNT), session.controllerSlots.value)
		assertEquals(setOf(angleX), session.claimedParameterIds, "its id is spoken for")

		session.setControllerSlot(angleX, null)
		assertTrue(session.controllerSlots.value.isEmpty(), "None leaves no entry")
		assertFalse(session.canUndo.value, "a slot is no undo step")
		assertFalse(session.dirty.value, "and no change to the document")
		assertFailsWith<IllegalArgumentException>("a slot past the last is refused") { session.setControllerSlot(angleX, CONTROLLER_SLOT_COUNT + 1) }
	}

	/** A saved Edit mode opens the session in Edit over the restored selection, with the saved select mode. */
	@Test
	fun aSavedEditModeOpensOverTheRestoredSelection() {
		val saved =
			SessionViewState(
				selection = Selection(setOf(SelectionTarget.Drawable(DrawableId("b"))), SelectionTarget.Drawable(DrawableId("b"))),
				mode = EditorMode.Edit,
				selectMode = MeshSelectMode.Face,
			)

		val session = EditorSession(meshedModel, initialViewState = saved)

		assertEquals(EditorMode.Edit, session.mode.value)
		assertEquals(listOf(DrawableId("b")), session.meshSelection.value.drawableIds)
		assertEquals(DrawableId("b"), session.meshSelection.value.activeDrawableId)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode)
		assertFalse(session.canUndo.value, "opening in Edit is not a mode-change step")

		session.setMode(EditorMode.Object)
		assertTrue(session.canUndo.value, "leaving it is an ordinary step")
		session.undo()
		assertEquals(EditorMode.Edit, session.mode.value, "and undo returns to the mode the document opened in")
	}

	/** A saved Edit mode that opens over a bone selects by its points whatever select mode was saved, as Tab on it does. */
	@Test
	fun aSavedEditModeOverABoneSelectsByItsPoints() {
		val bone = SelectionTarget.Deformer(PoseBoneTestRig.spine)
		val saved = SessionViewState(selection = Selection(setOf(bone), bone), mode = EditorMode.Edit, selectMode = MeshSelectMode.Face)

		val session = EditorSession(PoseBoneTestRig.model(), initialViewState = saved)

		assertEquals(EditorMode.Edit, session.mode.value)
		assertTrue(session.meshSelection.value.editsBones, "precondition: the session opened on the bone")
		assertEquals(MeshSelectMode.Vertex, session.meshSelection.value.selectMode)
	}

	/** The select mode is saved and opened in Object mode too, so the next Edit entry selects in it. */
	@Test
	fun theSelectModeHoldsInObjectMode() {
		val editing = EditorSession(meshedModel)
		editing.setSelection(Selection(setOf(SelectionTarget.Drawable(DrawableId("b"))), SelectionTarget.Drawable(DrawableId("b"))))
		editing.setMode(EditorMode.Edit)
		editing.setMeshSelectMode(MeshSelectMode.Edge)
		editing.setMode(EditorMode.Object)
		assertEquals(MeshSelectMode.Edge, editing.viewState().selectMode, "a save made in Object mode keeps it")

		val saved =
			SessionViewState(
				selection = Selection(setOf(SelectionTarget.Drawable(DrawableId("b"))), SelectionTarget.Drawable(DrawableId("b"))),
				selectMode = MeshSelectMode.Face,
			)
		val opened = EditorSession(meshedModel, initialViewState = saved)
		assertEquals(EditorMode.Object, opened.mode.value)

		opened.setMode(EditorMode.Edit)
		assertEquals(MeshSelectMode.Face, opened.meshSelection.value.selectMode)
	}

	/** A saved Edit mode the model cannot satisfy opens in Object, the refusal setMode makes. */
	@Test
	fun anEditModeWithNothingEditableOpensInObject() {
		val session = EditorSession(model(listOf(drawable("flat", meshed = false))), initialViewState = SessionViewState(mode = EditorMode.Edit))

		assertEquals(EditorMode.Object, session.mode.value)
		assertTrue(session.meshSelection.value.drawableIds.isEmpty())
	}

	/** A saved Pose mode opens in Pose over a model with a deformer, and undo has no step to take back. */
	@Test
	fun aSavedPoseModeOpensInPose() {
		val warp = Deformer.Warp(DeformerId("w"), "W", parent = null, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null)
		val session = EditorSession(meshedModel.copy(deformers = listOf(warp)), initialViewState = SessionViewState(mode = EditorMode.Pose))

		assertEquals(EditorMode.Pose, session.mode.value)
		assertFalse(session.canUndo.value, "the opening mode is where the history starts")
	}

	/** A saved Pose mode whose selection holds no warp opens on the first warp the pose draws, selected as entry selects it. */
	@Test
	fun aSavedPoseModeSelectsTheWarpItFallsBackTo() {
		val saved = SessionViewState(selection = SelectionOps.replace(SelectionTarget.Drawable(PoseLatticeTestRig.art)), mode = EditorMode.Pose)

		val session = EditorSession(PoseLatticeTestRig.model(), initialViewState = saved)

		assertEquals(EditorMode.Pose, session.mode.value)
		assertEquals(SelectionOps.replace(SelectionTarget.Deformer(PoseLatticeTestRig.cage)), session.selection.value)
		assertFalse(session.canUndo.value, "the opening selection is where the history starts")
	}

	/** A saved Edit mode whose selection holds no mesh opens on the topmost one, selected as entry selects it. */
	@Test
	fun aSavedEditModeSelectsTheDrawableItFallsBackTo() {
		val saved = SessionViewState(selection = SelectionOps.replace(SelectionTarget.Part(PartId("face"))), mode = EditorMode.Edit)

		val session = EditorSession(meshedModel, initialViewState = saved)

		assertEquals(EditorMode.Edit, session.mode.value)
		assertEquals(SelectionOps.replace(SelectionTarget.Drawable(DrawableId("a"))), session.selection.value)
	}

	/** A saved Pose mode the model cannot satisfy - nothing to pose - opens in Object, the refusal setMode makes. */
	@Test
	fun aPoseModeWithNoDeformerOpensInObject() {
		val session = EditorSession(meshedModel, initialViewState = SessionViewState(mode = EditorMode.Pose))

		assertEquals(EditorMode.Object, session.mode.value)
	}

	/** A plain open is untouched: no saved state means the defaults the session always had. */
	@Test
	fun aPlainOpenKeepsTheDefaults() {
		val session = EditorSession(meshedModel)

		assertEquals(SessionViewState(proportionalSettings = DEFAULT_PROPORTIONAL_EDIT_STATE), session.viewState())
	}

	/** A saved active modifier reopens with the session on each kind of object, and one the object lacks is dropped. */
	@Test
	fun savedActiveModifiersReopenFittedToTheModel() {
		val first = ObjectModifier(ModifierId("first"), ModifierKindId("test.kind"), "First")
		val second = first.copy(id = ModifierId("second"))
		val stack = listOf(first, second)
		val bone = Deformer.Rotation(DeformerId("bone"), "bone", null, null, 0f, null, modifiers = stack)
		val modified =
			meshedModel.copy(
				parts = meshedModel.parts.map { part -> part.copy(modifiers = stack) },
				deformers = listOf(bone),
				drawables = meshedModel.drawables.map { drawable -> if (drawable.id == DrawableId("a")) drawable.copy(modifiers = stack) else drawable },
			)
		val present = mapOf(ModifierOwner.Part(PartId("face")) to second.id, ModifierOwner.Deformer(bone.id) to second.id, ModifierOwner.Drawable(DrawableId("a")) to second.id)
		val stale = mapOf(ModifierOwner.Drawable(DrawableId("b")) to second.id, ModifierOwner.Part(PartId("gone")) to second.id)

		val session = EditorSession(modified, initialViewState = SessionViewState(activeModifiers = present + stale))

		assertEquals<Map<out ModifierOwner, ModifierId>>(present, session.activeModifiers.value)
		assertEquals<Map<out ModifierOwner, ModifierId>>(present, session.viewState().activeModifiers, "a save gathers it")
		assertFalse(session.canUndo.value, "the restore is no undo step")
		assertFalse(session.dirty.value, "and no change to the document")
		assertEquals(second, assertNotNull(session.activeModifierOf(ModifierOwner.Deformer(bone.id))))

		val renamed = EditorSession(modified, initialViewState = SessionViewState(activeModifiers = mapOf(ModifierOwner.Deformer(bone.id) to ModifierId("removed"))))
		assertEquals(first, renamed.activeModifierOf(ModifierOwner.Deformer(bone.id)), "an entry for a modifier that is gone leaves the first one active")
		assertTrue(renamed.activeModifiers.value.isEmpty())
	}
}