package org.umamo.ui.workspace.editorstate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.umamo.edit.Cursor2d
import org.umamo.edit.DEFAULT_PROPORTIONAL_EDIT_STATE
import org.umamo.edit.DepthSurface
import org.umamo.edit.EditorMode
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.ParameterControl
import org.umamo.edit.ParameterSelection
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SessionViewState
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.UvCursor
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.VertexGroupState
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ObjectModifier
import org.umamo.ui.viewport.initialLiveParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the editor entry's session block (docs/format/UMA.md §7.4): round-tripping, default-only
 * null output, pose deviation filtering and clamping, and skipping malformed members.
 */
class SessionStateJsonTest {
	private val angleX = ParameterId("ParamAngleX")
	private val angleY = ParameterId("ParamAngleY")
	private val model =
		PuppetModel(
			parameters = listOf(Parameter(angleX, "Angle X", -30f, 30f, 0f), Parameter(angleY, "Angle Y", -30f, 30f, 5f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
		)
	private val defaultPose = mapOf(angleX to 0f, angleY to 5f)

	@Test
	fun aSessionAtItsDefaultsWritesOnlyNulls() {
		val tree = sessionStateJson(SessionViewState(proportionalSettings = DEFAULT_PROPORTIONAL_EDIT_STATE), defaultPose, model)

		assertTrue(tree.values.all { value -> value is JsonNull }, "nothing deviates: $tree")
		assertEquals(SessionViewState(), sessionViewStateOf(JsonObject(emptyMap())), "and an empty block reads as the defaults")
		assertNull(sessionViewStateOf(null), "while no block at all is no saved state")
	}

	/**
	 * A model of three drawables: `strip` with groups of the bones `upper` and `lower`, `plain` with none, and
	 * `other` with one of `upper`.
	 *
	 * @return PuppetModel The model.
	 */
	private fun groupedModel(): PuppetModel {
		/**
		 * A drawable with a group of each given deformer and no vertex in any.
		 *
		 * @param String id     The drawable's id.
		 * @param String groups The deformers it has a group of.
		 * @return Drawable The drawable.
		 */
		fun drawable(id: String, vararg groups: String): Drawable =
			Drawable(
				id = DrawableId(id),
				name = id,
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = null,
				geometryGrid = null,
				skin = if (groups.isEmpty()) null else SkinBinding(groups.map { deformer -> SkinInfluence(DeformerId(deformer), IntArray(0), FloatArray(0), FloatArray(0)) }),
			)

		return model.copy(drawables = listOf(drawable("strip", "upper", "lower"), drawable("plain"), drawable("other", "upper")))
	}

	/** The weight tools' settings come back as saved, each drawable's active group and locks with them. */
	@Test
	fun theWeightToolsSettingsRoundTrip() {
		val grouped = groupedModel()
		val saved =
			SessionViewState(
				vertexGroupWeight = 0.25f,
				autoNormalize = false,
				vertexGroups =
					linkedMapOf(
						DrawableId("strip") to VertexGroupState(VertexGroupRef.OfDeformer(DeformerId("lower")), linkedSetOf(DeformerId("upper"), DeformerId("lower"))),
						DrawableId("plain") to VertexGroupState(VertexGroupRef.ParentShare),
						DrawableId("other") to VertexGroupState(null, setOf(DeformerId("upper"))),
					),
			)
		val tree = sessionStateJson(saved, defaultPose, grouped)
		val weights = tree["weights"] as JsonObject
		val strip = (weights["groups"] as JsonArray).first() as JsonObject

		assertEquals("strip", strip["drawable"]?.jsonPrimitive?.content)
		assertEquals("deformer:lower", strip["active"]?.jsonPrimitive?.content, "a deformer's group is an object reference")
		assertEquals("parent", ((weights["groups"] as JsonArray)[1] as JsonObject)["active"]?.jsonPrimitive?.content, "and the parent's share is named")
		assertEquals(saved.copy(proportionalSettings = null), sessionViewStateOf(tree))
	}

	/** A save leaves out what names nothing the model has: a drawable that is gone, and a group the drawable lacks. */
	@Test
	fun aSaveWritesOnlyWhatNamesAGroupTheDrawableHas() {
		val saved =
			SessionViewState(
				vertexGroups =
					mapOf(
						DrawableId("strip") to VertexGroupState(VertexGroupRef.OfDeformer(DeformerId("gone")), setOf(DeformerId("gone"), DeformerId("upper"))),
						DrawableId("plain") to VertexGroupState(VertexGroupRef.OfDeformer(DeformerId("upper")), setOf(DeformerId("upper"))),
						DrawableId("other") to VertexGroupState(VertexGroupRef.OfDeformer(DeformerId("gone"))),
						DrawableId("absent") to VertexGroupState(VertexGroupRef.ParentShare),
					),
			)
		val tree = sessionStateJson(saved, defaultPose, groupedModel())
		val weights = tree["weights"] as JsonObject
		val reopened = sessionViewStateOf(tree)

		assertEquals(JsonNull, weights["weight"], "the weight at its default is left out")
		assertEquals(JsonNull, weights["autoNormalize"], "and so is Auto Normalize while it is on")
		assertEquals(1, (weights["groups"] as JsonArray).size, "a drawable with nothing left to remember has no entry")
		assertEquals(mapOf(DrawableId("strip") to VertexGroupState(null, setOf(DeformerId("upper")))), reopened?.vertexGroups)
		assertEquals(1f, reopened?.vertexGroupWeight, "the weight at its default is not written, and reads back as it")
		assertEquals(true, reopened?.autoNormalize)
	}

	/** A weights member of the wrong shape reads as the defaults, entry by entry. */
	@Test
	fun aMalformedWeightsMemberIsSkippedNotThrownOver() {
		val junk =
			buildJsonObject {
				put(
					"weights",
					buildJsonObject {
						put("weight", "heavy")
						put("autoNormalize", 3)
						put(
							"groups",
							buildJsonArray {
								add(JsonPrimitive("strip"))
								add(buildJsonObject { put("active", "parent") })
								add(
									buildJsonObject {
										put("drawable", "strip")
										put("active", "drawable:strip")
										put("locked", "upper")
									},
								)
							},
						)
					},
				)
			}
		val read = sessionViewStateOf(junk)

		assertEquals(1f, read?.vertexGroupWeight)
		assertEquals(true, read?.autoNormalize)
		assertEquals(mapOf(DrawableId("strip") to VertexGroupState()), read?.vertexGroups, "an active group that is no group, and locks that are no list, read as none")
		assertEquals(SessionViewState(), sessionViewStateOf(buildJsonObject { put("weights", "all of them") }), "a weights member that is no object reads as none")
	}

	@Test
	fun everyMemberRoundTrips() {
		val saved =
			SessionViewState(
				selection =
					Selection(
						linkedSetOf(SelectionTarget.Drawable(DrawableId("ArtMesh12")), SelectionTarget.Part(PartId("face")), SelectionTarget.Deformer(DeformerId("warp:1"))),
						SelectionTarget.Part(PartId("face")),
					),
				parameterSelection = ParameterSelection(linkedSetOf(angleX, angleY), angleY),
				mode = EditorMode.Edit,
				selectMode = MeshSelectMode.Edge,
				cursor2d = Cursor2d(12.5f, -8f),
				uvCursor = UvCursor(0.25f, 0.75f),
				pivotMode = TransformPivotMode.IndividualOrigins,
				pivotDepth = 125.5f,
				depthSurface = DepthSurface.Cylinder,
				proportionalEnabled = true,
				proportionalSettings = ProportionalEditState(ProportionalFalloff.Linear, 64f, connectedOnly = true),
				parameterControls = mapOf(angleX to ParameterControl.Dial, angleY to ParameterControl.Slider),
				controllerSlots = mapOf(angleX to 1, angleY to 20),
			)

		val reopened = sessionViewStateOf(sessionStateJson(saved, defaultPose, model))

		assertEquals(saved, reopened)
	}

	/** The depth rotation's block names each member away from its default, and a pulled pivot reads back negative. */
	@Test
	fun theDepthRotationBlockWritesOnlyItsDeviations() {
		val depthOnly = sessionStateJson(SessionViewState(pivotDepth = -40f), defaultPose, model)["depthRotation"] as JsonObject

		assertEquals(-40f, depthOnly["depth"]?.jsonPrimitive?.content?.toFloat())
		assertTrue(depthOnly["surface"] is JsonNull, "the default Unchanged surface writes nothing")
		assertEquals(SessionViewState(pivotDepth = -40f), sessionViewStateOf(sessionStateJson(SessionViewState(pivotDepth = -40f), defaultPose, model)))

		val surfaceOnly = sessionStateJson(SessionViewState(depthSurface = DepthSurface.Cylinder), defaultPose, model)["depthRotation"] as JsonObject
		assertEquals("cylinder", surfaceOnly["surface"]?.jsonPrimitive?.content)
		assertTrue(surfaceOnly["depth"] is JsonNull, "a depth of 0 writes nothing")

		for (surface in DepthSurface.entries) {
			val saved = SessionViewState(depthSurface = surface)

			assertEquals(saved, sessionViewStateOf(sessionStateJson(saved, defaultPose, model)), "$surface round-trips")
		}

		val sphere = sessionStateJson(SessionViewState(depthSurface = DepthSurface.Sphere), defaultPose, model)["depthRotation"] as JsonObject
		assertEquals("sphere", sphere["surface"]?.jsonPrimitive?.content)
		val flat = sessionStateJson(SessionViewState(depthSurface = DepthSurface.Flat), defaultPose, model)["depthRotation"] as JsonObject
		assertEquals("flat", flat["surface"]?.jsonPrimitive?.content, "Flat is away from the default, so it is named")
		assertTrue(sessionStateJson(SessionViewState(), defaultPose, model)["depthRotation"] is JsonNull, "at the defaults the block is left out")
		assertEquals(DepthSurface.Unchanged, sessionViewStateOf(sessionStateJson(SessionViewState(), defaultPose, model))?.depthSurface)
	}

	/** An id containing a colon survives because the reference splits on its first colon only. */
	@Test
	fun anObjectReferenceKeepsAnIdWithAColon() {
		val target = SelectionTarget.Deformer(DeformerId("art-0/lyid:12~1"))

		assertEquals(target, selectionTargetOf(objectReferenceOf(target)))
		assertNull(selectionTargetOf("glue:3"), "a reference of no known kind names nothing")
	}

	/** A disabled proportional configuration away from the default is still saved: a toggle brings it back. */
	@Test
	fun aDisabledProportionalConfigurationIsSaved() {
		val saved = SessionViewState(proportionalSettings = ProportionalEditState(ProportionalFalloff.Root, 48f))

		val reopened = sessionViewStateOf(sessionStateJson(saved, defaultPose, model))

		assertEquals(saved, reopened)
	}

	/** Every editor mode round-trips under its UMA §7.4 wire name, and Object mode, the default, writes nothing. */
	@Test
	fun everyModeRoundTripsUnderItsWireName() {
		for (mode in EditorMode.entries) {
			val saved = SessionViewState(mode = mode)

			assertEquals(saved, sessionViewStateOf(sessionStateJson(saved, defaultPose, model)), "$mode round-trips")
		}

		assertEquals("pose", sessionStateJson(SessionViewState(mode = EditorMode.Pose), defaultPose, model)["mode"]?.jsonPrimitive?.content)
		assertEquals("edit", sessionStateJson(SessionViewState(mode = EditorMode.Edit), defaultPose, model)["mode"]?.jsonPrimitive?.content)
		assertTrue(sessionStateJson(SessionViewState(mode = EditorMode.Object), defaultPose, model)["mode"] is JsonNull)
	}

	/** Every falloff curve round-trips under its UMA §7.4 wire name, the two-word one in lower camel case. */
	@Test
	fun everyFalloffRoundTripsUnderItsWireName() {
		for (falloff in ProportionalFalloff.entries) {
			val saved = SessionViewState(proportionalEnabled = true, proportionalSettings = ProportionalEditState(falloff, 48f))

			val reopened = sessionViewStateOf(sessionStateJson(saved, defaultPose, model))

			assertEquals(saved, reopened, "$falloff round-trips")
		}

		val inverseSquare = sessionStateJson(SessionViewState(proportionalEnabled = true, proportionalSettings = ProportionalEditState(ProportionalFalloff.InverseSquare, 48f)), defaultPose, model)
		val random = sessionStateJson(SessionViewState(proportionalEnabled = true, proportionalSettings = ProportionalEditState(ProportionalFalloff.Random, 48f)), defaultPose, model)
		assertEquals("inverseSquare", (inverseSquare["proportional"] as JsonObject)["falloff"]?.jsonPrimitive?.content)
		assertEquals("random", (random["proportional"] as JsonObject)["falloff"]?.jsonPrimitive?.content)
	}

	@Test
	fun thePoseListsOnlyDeviationsAndLoadsClamped() {
		val tree = sessionStateJson(SessionViewState(), mapOf(angleX to 12.5f, angleY to 5f), model)
		assertEquals(mapOf(angleX to 12.5f), savedPoseOf(tree), "a parameter at its default is not listed")

		val live = initialLiveParams(model, mapOf(angleX to 99f, ParameterId("ParamGone") to 1f))
		assertEquals(mapOf(angleX to 30f, angleY to 5f), live.values, "a saved value is clamped to its range, and an unknown id never matches")
		assertEquals(defaultPose, initialLiveParams(model).values, "a plain open is every default")
	}

	/** The controls list in the model's parameter order under their wire names, and one whose parameter is gone is not written. */
	@Test
	fun theParameterControlsListInModelOrderAndDropAGhost() {
		val saved = SessionViewState(parameterControls = mapOf(ParameterId("ParamGone") to ParameterControl.Dial, angleY to ParameterControl.Slider, angleX to ParameterControl.Dial))

		val tree = sessionStateJson(saved, defaultPose, model)

		assertEquals(
			buildJsonArray {
				add(
					buildJsonObject {
						put("parameter", "ParamAngleX")
						put("control", "dial")
					},
				)
				add(
					buildJsonObject {
						put("parameter", "ParamAngleY")
						put("control", "slider")
					},
				)
			},
			tree["parameterControls"],
		)
		assertEquals(mapOf(angleX to ParameterControl.Dial, angleY to ParameterControl.Slider), sessionViewStateOf(tree)?.parameterControls)
	}

	/** The slots list in the model's parameter order, and one whose parameter is gone is not written. */
	@Test
	fun theControllerSlotsListInModelOrderAndDropAGhost() {
		val saved = SessionViewState(controllerSlots = mapOf(ParameterId("ParamGone") to 4, angleY to 7, angleX to 2))

		val tree = sessionStateJson(saved, defaultPose, model)

		assertEquals(
			buildJsonArray {
				add(
					buildJsonObject {
						put("parameter", "ParamAngleX")
						put("slot", 2)
					},
				)
				add(
					buildJsonObject {
						put("parameter", "ParamAngleY")
						put("slot", 7)
					},
				)
			},
			tree["controllerSlots"],
		)
	}

	/** An entry naming no slot from 1 to 20 is skipped, and the rest still read (UMA §7.1). */
	@Test
	fun aSlotThatIsNoWholeNumberFromOneTo20IsSkipped() {
		val tree =
			buildJsonObject {
				put(
					"controllerSlots",
					buildJsonArray {
						add(
							buildJsonObject {
								put("parameter", "ParamAngleX")
								put("slot", 3)
							},
						)

						for (wrong in listOf(JsonPrimitive(0), JsonPrimitive(21), JsonPrimitive(2.5), JsonPrimitive("4"))) {
							add(
								buildJsonObject {
									put("parameter", "ParamAngleY")
									put("slot", wrong)
								},
							)
						}

						add(JsonPrimitive("not an entry"))
					},
				)
			}

		assertEquals(mapOf(angleX to 3), sessionViewStateOf(tree)?.controllerSlots)
	}

	/** A saved value outside a repeating axis's range wraps back into it at open, as the evaluator reads it. */
	@Test
	fun aSavedPoseWrapsOnARepeatingAxis() {
		val repeating = model.copy(parameters = model.parameters.map { parameter -> if (parameter.id == angleX) parameter.copy(repeat = true) else parameter })

		val live = initialLiveParams(repeating, mapOf(angleX to 99f))

		assertEquals(-21f, live.values[angleX], "99 is 129 past min on a 60-wide axis, which wraps to 9 past min")
	}

	/** Every member the wrong shape: nothing throws, and the state is the defaults (UMA §7.1). */
	@Test
	fun membersOfTheWrongShapeAreSkipped() {
		val junk =
			buildJsonObject {
				put(
					"pose",
					buildJsonArray {
						add(JsonPrimitive("ParamAngleX"))
						add(
							buildJsonObject {
								put("parameter", 7)
								put("value", "far")
							},
						)
					},
				)
				put("selection", "everything")
				put("parameterSelection", buildJsonObject { put("ids", 3) })
				put("mode", "sculpt")
				put("selectMode", 2)
				put("cursor2d", buildJsonArray { add(JsonPrimitive(1)) })
				put("uvCursor", "center")
				put("pivot", "origin")
				put(
					"proportional",
					buildJsonObject {
						put("enabled", "yes")
						put("falloff", "gaussian")
						put("radius", -4)
					},
				)
				put(
					"parameterControls",
					buildJsonArray {
						add(JsonPrimitive("ParamAngleX"))
						add(
							buildJsonObject {
								put("parameter", 7)
								put("control", "dial")
							},
						)
						add(
							buildJsonObject {
								put("parameter", "ParamAngleX")
								put("control", "knob")
							},
						)
						add(buildJsonObject { put("parameter", "ParamAngleY") })
					},
				)
			}

		assertEquals(SessionViewState(proportionalSettings = DEFAULT_PROPORTIONAL_EDIT_STATE), sessionViewStateOf(junk))
		assertEquals(emptyMap(), savedPoseOf(junk))
		assertEquals(SessionViewState(), sessionViewStateOf(buildJsonObject { put("parameterControls", "all dials") }), "a controls member that is no array reads as none")
	}

	private val partOwner = ModifierOwner.Part(PartId("face"))
	private val boneOwner = ModifierOwner.Deformer(DeformerId("bone:1"))
	private val drawableOwner = ModifierOwner.Drawable(DrawableId("strip"))
	private val firstModifier = ModifierId("first")
	private val secondModifier = ModifierId("second")

	/** Builds a model with a part, bone, and drawable, each carrying the `first` and `second` modifiers. */
	private fun modifiedModel(): PuppetModel {
		val stack = listOf(firstModifier, secondModifier).map { id -> ObjectModifier(id, ModifierKindId("test.kind"), id.raw) }

		return model.copy(
			parts = listOf(Part(partOwner.id, "Face", emptyList(), modifiers = stack)),
			deformers = listOf(Deformer.Rotation(boneOwner.id, "Bone", null, null, 0f, null, modifiers = stack)),
			drawables = listOf(Drawable(drawableOwner.id, "Strip", null, BlendMode.Normal, emptyList(), null, null, modifiers = stack)),
		)
	}

	/** One `activeModifiers` entry. */
	private fun activeEntry(reference: String, modifier: String): JsonObject =
		buildJsonObject {
			put("object", reference)
			put("modifier", modifier)
		}

	/** Verifies active modifiers serialize in part, deformer, drawable order and round-trip cleanly. */
	@Test
	fun theActiveModifiersRoundTripOnEveryKindOfObject() {
		val saved = SessionViewState(activeModifiers = mapOf(drawableOwner to secondModifier, boneOwner to secondModifier, partOwner to secondModifier))

		val tree = sessionStateJson(saved, defaultPose, modifiedModel())

		assertEquals(JsonArray(listOf(activeEntry("part:face", "second"), activeEntry("deformer:bone:1", "second"), activeEntry("drawable:strip", "second"))), tree["activeModifiers"])
		assertEquals(saved.activeModifiers, sessionViewStateOf(tree)?.activeModifiers)
	}

	/** Verifies the default first modifier and missing modifiers or owners are omitted on write. */
	@Test
	fun anActiveModifierThatIsFirstOrGoneIsNotWritten() {
		val saved = SessionViewState(activeModifiers = mapOf(partOwner to firstModifier, boneOwner to ModifierId("removed"), ModifierOwner.Drawable(DrawableId("gone")) to secondModifier))

		assertEquals(JsonNull, sessionStateJson(saved, defaultPose, modifiedModel())["activeModifiers"])
	}

	/** Verifies malformed `activeModifiers` entries are skipped without rejecting valid entries (UMA §7.1). */
	@Test
	fun aMalformedActiveModifierIsSkipped() {
		val tree =
			buildJsonObject {
				put(
					"activeModifiers",
					buildJsonArray {
						add(activeEntry("glue:a,b", "second"))
						add(buildJsonObject { put("object", "part:face") })
						add(
							buildJsonObject {
								put("object", "part:face")
								put("modifier", 2)
							},
						)
						add(JsonPrimitive("not an entry"))
						add(activeEntry("drawable:strip", "second"))
					},
				)
			}

		assertEquals<Map<ModifierOwner, ModifierId>?>(mapOf(drawableOwner to secondModifier), sessionViewStateOf(tree)?.activeModifiers)
		assertEquals(SessionViewState(), sessionViewStateOf(buildJsonObject { put("activeModifiers", "all of them") }), "a member that is no list reads as none")
	}
}