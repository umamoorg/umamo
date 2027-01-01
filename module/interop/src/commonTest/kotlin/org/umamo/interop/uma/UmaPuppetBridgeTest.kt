package org.umamo.interop.uma

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaWriteException
import org.umamo.format.uma.UmaWriterInfo
import org.umamo.format.uma.puppet.UmaDeformer
import org.umamo.format.uma.puppet.UmaDeformerKind
import org.umamo.format.uma.puppet.UmaDrawable
import org.umamo.format.uma.puppet.UmaModifier
import org.umamo.format.uma.puppet.UmaParameter
import org.umamo.format.uma.puppet.UmaPart
import org.umamo.format.uma.puppet.UmaPuppet
import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.deriveRenderRoot
import org.umamo.runtime.model.withDerivedRenderRoot
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Pins the puppet entry bridge (docs/format/UMA.md §4) on synthetic models: non-default fields and enum
 * values round-trip verbatim, and defaults are omitted.
 */
class UmaPuppetBridgeTest {
	private val writer = UmaWriterInfo("Umamo", "test")

	/**
	 * [model] saved as UMA and read back.
	 *
	 * @param PuppetModel model The model.
	 * @return PuppetModel The model the file describes.
	 */
	private fun roundTrip(model: PuppetModel): PuppetModel {
		val bytes = Uma.write(UmaModel.create(writer).withPuppet(UmaPuppetExport.puppetOf(model)))

		return UmaPuppetImport.modelOf(Uma.read(bytes).puppet!!)
	}

	/**
	 * A model with every structure field away from its default, every enum value used somewhere, and the
	 * floats a decimal round trip is most likely to bend.
	 *
	 * @param RuntimeTarget runtimeTarget The document's target.
	 * @return PuppetModel The model.
	 */
	private fun fullModel(runtimeTarget: RuntimeTarget): PuppetModel {
		val drawables =
			BlendMode.entries.mapIndexed { modeIndex, mode ->
				val alphaMode = AlphaBlendMode.entries[modeIndex % AlphaBlendMode.entries.size]

				if (modeIndex == 0) {
					Drawable(
						id = DrawableId("D0"),
						name = "Eye L",
						parentDeformerId = DeformerId("R1"),
						blendMode = mode,
						maskedBy = listOf(DrawableId("D1")),
						mesh = null,
						geometryGrid = null,
						drawOrder = 499.5f,
						opacity = -0.0f,
						multiplyColor = ColorRgb(0.5f, -0.0f, Float.MIN_VALUE),
						screenColor = ColorRgb(0.1f, 0.2f, 0.3f),
						invertMask = true,
						alphaBlendMode = alphaMode,
						culling = true,
						isVisible = false,
						isSelectable = false,
						textureSourceId = DrawableId("D1"),
						texturePage = 2,
						atlasTileId = AtlasTileId("art-0/lyid:12~1"),
					)
				} else {
					Drawable(DrawableId("D$modeIndex"), "Drawable $modeIndex", null, mode, emptyList(), null, null, alphaBlendMode = alphaMode)
				}
			}

		return PuppetModel(
			parameters =
				listOf(
					Parameter(ParameterId("P0"), "Angle", -0.0f, 30f, Float.MIN_VALUE),
					Parameter(ParameterId("P1"), "Morph", -1f, 1f, 1.4e-44f, ParameterKind.BLEND_SHAPE, repeat = true, note = " 口を開く <&> "),
				),
			parts =
				listOf(
					Part(
						id = PartId("Head"),
						name = "Head",
						children = listOf(OrgChild.Drawable(DrawableId("D1")), OrgChild.Part(PartId("Arm"))),
						isVisible = false,
						isSketch = true,
						isSelectable = false,
						groupMode = PartGroupMode.Grouped,
						drawOrder = 700,
						composite =
							PartComposite(
								blendMode = BlendMode.Multiply,
								alphaBlendMode = AlphaBlendMode.Disjoint,
								maskedBy = listOf(DrawableId("D0")),
								maskedByParts = listOf(PartId("Body")),
								invertMask = true,
								opacity = 0.25f,
								multiplyColor = ColorRgb(0.5f, 0.25f, 1f),
								screenColor = ColorRgb(0.125f, 0f, 0f),
							),
					),
					Part(PartId("Body"), "Body", listOf(OrgChild.Drawable(DrawableId("D2"))), groupMode = PartGroupMode.Isolated),
					Part(PartId("Arm"), "Arm", emptyList()),
				),
			deformers =
				listOf(
					Deformer.Warp(
						id = DeformerId("W1"),
						name = "Warp",
						parent = null,
						partId = PartId("Head"),
						rows = 3,
						columns = 4,
						isQuadTransform = false,
						geometryGrid = null,
						opacity = 0.5f,
						multiplyColor = ColorRgb(0.9f, 0.8f, 0.7f),
						screenColor = ColorRgb(0.01f, 0.02f, 0.03f),
						isSelectable = false,
						isVisible = false,
						isEnabled = false,
					),
					Deformer.Rotation(
						id = DeformerId("R1"),
						name = "Rotation",
						parent = DeformerId("W1"),
						partId = PartId("Body"),
						baseAngle = -0.0f,
						geometryGrid = null,
						flipX = true,
						flipY = true,
						length = 123.25f,
						envelope = BoneEnvelope(headRadius = 0.1f, tailRadius = Float.MIN_VALUE, falloff = 30.875f),
					),
				),
			drawables = drawables,
			rootChildren = listOf(OrgChild.Part(PartId("Head")), OrgChild.Part(PartId("Body")), OrgChild.Drawable(DrawableId("D0"))),
			rootPartId = PartId("__RootPart__"),
			parameterLinks = listOf(ParameterLink(ParameterId("P0"), ParameterId("P1"))),
			parameterTree =
				listOf(
					ParameterNode.Group(
						ParameterGroupId("G1"),
						"Face",
						initiallyOpen = true,
						children = listOf(ParameterNode.Param(ParameterId("P0")), ParameterNode.Group(ParameterGroupId("G2"), "", false, listOf(ParameterNode.Param(ParameterId("P1"))))),
					),
				),
			canvasWidth = 2400f,
			canvasHeight = 3000f,
			worldOriginX = 1200f,
			worldOriginZ = -0.0f,
			pixelsPerUnit = 1f,
			runtimeTarget = runtimeTarget,
			rendersFromSourceLayers = true,
		).withDerivedRenderRoot()
	}

	/**
	 * Every structure field survives a save exactly, under every runtime target.
	 */
	@Test
	fun everyStructureFieldRoundTripsExactly() {
		for (target in RuntimeTarget.entries) {
			val model = fullModel(target)
			val differences = puppetStructureDifferences(model, roundTrip(model))
			assertTrue(differences.isEmpty(), "$target: ${differences.take(20)}")
		}
	}

	/**
	 * Verifies the comparer detects single-bit changes, renames, and reordering.
	 */
	@Test
	fun comparerSeesSmallDifferences() {
		val model = fullModel(RuntimeTarget.NoTarget)
		val signFlip = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == DrawableId("D0")) drawable.copy(opacity = 0.0f) else drawable })
		assertEquals(listOf("drawables[0].opacity"), puppetStructureDifferences(model, signFlip).map { difference -> difference.substringBefore(':') }, "-0.0 against 0.0")
		val renamed = model.copy(parts = model.parts.map { part -> if (part.id == PartId("Arm")) part.copy(name = "Arm L") else part })
		assertEquals(listOf("parts[2].name"), puppetStructureDifferences(model, renamed).map { difference -> difference.substringBefore(':') }, "a rename")
		assertTrue(puppetStructureDifferences(model, model.copy(parameters = model.parameters.reversed())).isNotEmpty(), "a reorder")
	}

	/**
	 * The render root is never read from the file; the model always carries the organizational tree's own
	 * derivation.
	 */
	@Test
	fun renderRootIsDerived() {
		val reopened = roundTrip(fullModel(RuntimeTarget.NoTarget))
		assertEquals(reopened.deriveRenderRoot(), reopened.renderRoot, "the render root is the derivation")
		assertTrue(reopened.renderRoot.children.any { node -> node is RenderGroup && node.partId == PartId("Head") }, "and a grouped part forms its group")
	}

	/**
	 * A model at every default writes only what the schema requires.
	 */
	@Test
	fun defaultsStayOutOfTheFile() {
		val model =
			PuppetModel(
				parameters = listOf(Parameter(ParameterId("P"), "P", 0f, 1f, 0f)),
				parts = listOf(Part(PartId("Part"), "Part", emptyList())),
				deformers =
					listOf(
						Deformer.Warp(DeformerId("W"), "W", null, null, 2, 2, true, null),
						Deformer.Rotation(DeformerId("R"), "R", null, null, 0f, null),
					),
				drawables = listOf(Drawable(DrawableId("D"), "D", null, BlendMode.Normal, emptyList(), null, null)),
				rootChildren = emptyList(),
				rootPartId = null,
			).withDerivedRenderRoot()
		val expected =
			UmaPuppet(
				parameters = listOf(UmaParameter("P", "P", 0f, 1f, 0f)),
				parts = listOf(UmaPart("Part", "Part")),
				deformers =
					listOf(
						UmaDeformer("W", UmaDeformerKind.Warp, "W", rows = 2, columns = 2, isQuadTransform = true),
						UmaDeformer("R", UmaDeformerKind.Rotation, "R", baseAngle = 0f, length = 0f),
					),
				drawables = listOf(UmaDrawable("D", "D")),
			)
		assertEquals(expected, UmaPuppetExport.puppetOf(model))
		assertTrue(puppetStructureDifferences(model, roundTrip(model)).isEmpty(), "and restores every default on read")
	}

	/**
	 * A non-finite value refuses the save and names where it sits.
	 */
	@Test
	fun nonFiniteValueRefusesTheSaveByPath() {
		val model = fullModel(RuntimeTarget.NoTarget).let { base -> base.copy(drawables = base.drawables.map { drawable -> if (drawable.id == DrawableId("D3")) drawable.copy(opacity = Float.NaN) else drawable }) }
		val failure = assertFailsWith<UmaWriteException> { UmaPuppetExport.puppetOf(model) }
		assertTrue(failure.message.orEmpty().contains("drawables[D3].opacity"), "the failure names the value: ${failure.message}")

		val endless = BoneEnvelope(1f, 1f, Float.POSITIVE_INFINITY)
		val withEndlessEnvelope = fullModel(RuntimeTarget.NoTarget).let { base -> base.copy(deformers = base.deformers.map { deformer -> if (deformer is Deformer.Rotation) deformer.copy(envelope = endless) else deformer }) }
		val envelopeFailure = assertFailsWith<UmaWriteException> { UmaPuppetExport.puppetOf(withEndlessEnvelope) }
		assertTrue(envelopeFailure.message.orEmpty().contains("deformers[R1].envelope.falloff"), "the failure names the value: ${envelopeFailure.message}")
	}

	/**
	 * Builds a test model containing a part, warp, rotation deformer, and drawable populated by [modifiersOf].
	 *
	 * @param Function modifiersOf Supplies the modifier list for each object name.
	 * @return PuppetModel The constructed model.
	 */
	private fun modifiedModel(modifiersOf: (String) -> List<ObjectModifier>): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(PartId("Part"), "Part", emptyList(), modifiers = modifiersOf("Part"))),
			deformers =
				listOf(
					Deformer.Warp(DeformerId("Warp"), "Warp", null, null, 2, 2, true, null, modifiers = modifiersOf("Warp")),
					Deformer.Rotation(DeformerId("Bone"), "Bone", null, null, 0f, null, modifiers = modifiersOf("Bone")),
				),
			drawables = listOf(Drawable(DrawableId("Drawable"), "Drawable", null, BlendMode.Normal, emptyList(), null, null, modifiers = modifiersOf("Drawable"))),
			rootChildren = emptyList(),
			rootPartId = null,
		).withDerivedRenderRoot()

	/**
	 * Builds a test modifier with an unregistered kind id.
	 *
	 * @param Pair settings Key-value setting pairs.
	 * @return ObjectModifier The constructed modifier.
	 */
	private fun modifier(vararg settings: Pair<String, ModifierValue>): ObjectModifier = ObjectModifier(ModifierId("modifier"), ModifierKindId("unknown.kind"), "Modifier", settings = mapOf(*settings))

	/** Every owner kind preserves modifier order, all setting types, and viewport/export flags through a round trip. */
	@Test
	fun modifiersRoundTripOnEveryKindOfObject() {
		val settings =
			mapOf(
				"levels" to ModifierValue.Number(2.0),
				"fraction" to ModifierValue.Number(0.1),
				"negativeZero" to ModifierValue.Number(-0.0),
				"huge" to ModifierValue.Number(1.5e300),
				"pastExactWhole" to ModifierValue.Number(9007199254740994.0),
				"isSmooth" to ModifierValue.Toggle(true),
				"isSharp" to ModifierValue.Toggle(false),
				"option" to ModifierValue.Text("half"),
				"digits" to ModifierValue.Text("2"),
				"word" to ModifierValue.Text("true"),
				"" to ModifierValue.Text(" 口を\n\"開く\" "),
				"color" to ModifierValue.Unknown("[1,0.5,0]"),
				"curve" to ModifierValue.Unknown("""{"points":[[0,0],[1,null]],"name":"ease"}"""),
			)
		val model =
			modifiedModel { owner ->
				listOf(
					ObjectModifier(ModifierId("second"), ModifierKindId("unknown.kind"), "$owner B", isInViewport = false, settings = settings),
					ObjectModifier(ModifierId("first"), ModifierKindId("umamo.subdivide"), "$owner A", isInExport = false),
				)
			}

		val differences = puppetStructureDifferences(model, roundTrip(model))

		assertTrue(differences.isEmpty(), "${differences.take(20)}")
		assertEquals(4, puppetStructureDifferences(model, modifiedModel { emptyList() }).size, "and the comparer sees each of the four lists")
	}

	/** Default-valued fields are omitted and settings are emitted sorted by key regardless of insertion order. */
	@Test
	fun aModifierWritesItsDeviationsAlone() {
		val levels = "levels" to ModifierValue.Number(2.0)
		val amount = "amount" to ModifierValue.Number(0.5)

		assertEquals(listOf(UmaModifier("modifier", "unknown.kind", "Modifier")), UmaPuppetExport.puppetOf(modifiedModel { listOf(modifier()) }).parts?.single()?.modifiers)

		for (ordered in listOf(modifier(levels, amount), modifier(amount, levels))) {
			val written = UmaPuppetExport.puppetOf(modifiedModel { listOf(ordered) }).drawables?.single()?.modifiers?.single()?.settings

			assertEquals(listOf("amount" to JsonPrimitive(0.5), "levels" to JsonPrimitive(2)), written?.toList())
		}
	}

	/** JSON null is dropped as an absent setting, and untyped JSON values round-trip as raw JSON text (UMA §4.16). */
	@Test
	fun aSettingWithNoTypeHereIsKeptAndANullIsMissing() {
		val list = JsonArray(listOf(JsonPrimitive(1), JsonPrimitive("two")))
		val record = UmaPart("Part", "Part", modifiers = listOf(UmaModifier("modifier", "unknown.kind", "Modifier", settings = mapOf("gone" to JsonNull, "list" to list))))

		val read = UmaPuppetImport.modelOf(UmaPuppet(parts = listOf(record)))

		assertEquals(listOf(modifier("list" to ModifierValue.Unknown("""[1,"two"]"""))), read.parts.single().modifiers)
		assertEquals(mapOf("list" to list), UmaPuppetExport.puppetOf(read).parts?.single()?.modifiers?.single()?.settings)
	}

	/** Non-finite numeric settings fail export with the offending value's path in the error message. */
	@Test
	fun aNonFiniteSettingRefusesTheSaveByPath() {
		for (number in listOf(Double.NaN, Double.NEGATIVE_INFINITY)) {
			val failure = assertFailsWith<UmaWriteException> { UmaPuppetExport.puppetOf(modifiedModel { owner -> if (owner == "Bone") listOf(modifier("levels" to ModifierValue.Number(number))) else emptyList() }) }

			assertTrue(failure.message.orEmpty().contains("deformers[Bone].modifiers[modifier].settings.levels"), "the failure names the value: ${failure.message}")
		}
	}
}