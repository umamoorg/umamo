package org.umamo.format.moc3

import org.umamo.format.moc3.encode.MocLowering
import org.umamo.format.moc3.io.LittleEndianReader
import org.umamo.format.moc3.moc.CanvasInfo
import org.umamo.format.moc3.moc.MocParameter
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.ParameterType
import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.ArtMesh
import org.umamo.format.moc3.model.ArtMeshKeyform
import org.umamo.format.moc3.model.KeyformAxis
import org.umamo.format.moc3.model.KeyformBinding
import org.umamo.format.moc3.model.Part
import org.umamo.format.moc3.model.RenderOrderChild
import org.umamo.format.moc3.model.RenderOrderGroup
import org.umamo.format.moc3.model.Rgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Lowering invariants not exercised by the golden corpus (sparse keyform bindings, blend-free
 * blend-shape parameters, parameterless documents, and non-initial keyform draw-order extremes).
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
class MocLoweringInvariantsTest {
	/**
	 * Reads a lowered section back as an [IntArray].
	 *
	 * @param Map        sections The lowered section map, keyed by table index.
	 * @param Section    section  The section to read.
	 * @param MocVersion version  The version whose table index applies.
	 * @return IntArray The decoded values.
	 */
	private fun intsOf(sections: Map<Int, ByteArray>, section: Section, version: MocVersion): IntArray {
		val bytes = sections.getValue(section.indexIn(version))
		val reader = LittleEndianReader(bytes)

		return IntArray(bytes.size / 4) { reader.readInt32() }
	}

	/**
	 * Builds a parameter with one axis worth of range.
	 *
	 * @param String         id   The parameter id.
	 * @param ParameterType? type The parameter type, or null when the version stores none.
	 * @return MocParameter The parameter.
	 */
	private fun parameter(id: String, type: ParameterType?) =
		MocParameter(
			id = id,
			minimumValue = -1f,
			maximumValue = 1f,
			defaultValue = 0f,
			repeats = false,
			type = type,
		)

	/**
	 * Builds a document around [keyformBindings], with no deformers or blend records.
	 *
	 * @param Map<Int, KeyformBinding> keyformBindings   The binding map, sparse or dense.
	 * @param List<MocParameter>       parameters        The parameter list.
	 * @param List<RenderOrderGroup>   renderOrderGroups The render-order groups, empty by default.
	 * @param List<Part>               parts             The parts, one static root by default.
	 * @param List<ArtMesh>            artMeshes         The art meshes, empty by default.
	 * @return MocDocument The document.
	 */
	private fun documentWith(
		keyformBindings: Map<Int, KeyformBinding>,
		parameters: List<MocParameter>,
		renderOrderGroups: List<RenderOrderGroup> = emptyList(),
		parts: List<Part> = listOf(Part("Part0", -1, 0, floatArrayOf(0f))),
		artMeshes: List<ArtMesh> = emptyList(),
	) = MocDocument(
		version = MocVersion.V50,
		canvas = CanvasInfo(pixelsPerUnit = 1f, originX = 0f, originY = 0f, width = 10f, height = 10f),
		parameters = parameters,
		keyformBindings = keyformBindings,
		parts = parts,
		deformers = emptyList(),
		artMeshes = artMeshes,
		glues = emptyList(),
		renderOrderGroups = renderOrderGroups,
	)

	@Test
	fun countInfoSizesTheBindingTableByWidthNotByEntryCount() {
		val version = MocVersion.V50
		val parameters = listOf(parameter("ParamA", ParameterType.NORMAL))
		// Gap at index 1: three entries spanning four slots; CountInfo[12] must cover the max index.
		val sparse =
			mapOf(
				0 to KeyformBinding(index = 0, axes = listOf(KeyformAxis(0, floatArrayOf(-1f, 0f, 1f)))),
				2 to KeyformBinding(index = 2, axes = listOf(KeyformAxis(0, floatArrayOf(0f, 1f)))),
				3 to KeyformBinding(index = 3, axes = emptyList()),
			)
		val document = documentWith(sparse, parameters)
		val lowered = MocLowering.lower(document)
		val countInfo = intsOf(lowered, Section.COUNT_INFO, version)

		val bindingStart = intsOf(lowered, Section.KEYFORM_BINDING_START, version)
		val bindingCount = intsOf(lowered, Section.KEYFORM_BINDING_COUNT, version)
		assertEquals(4, bindingStart.size, "s73 covers every table slot, including the hole")
		assertEquals(4, bindingCount.size, "s74 covers every table slot, including the hole")
		assertEquals(
			bindingStart.size,
			countInfo[12],
			"CountInfo[12] sizes the runtime's binding array to the table width the sections actually carry",
		)
		// The hole lowers to a zero-axis binding, which the decoder reads back as a static binding -
		// degraded but loadable.  It must not shift the rows after it.
		assertEquals(0, bindingCount[1], "the hole contributes no axes")
	}

	@Test
	fun blendFreeParameterRunsCarryTheTypeSpecificEmptyFiller() {
		val version = MocVersion.V50
		// Empty blend-shape parameter stores begin = -1; empty normal parameter stores 0.
		val parameters =
			listOf(
				parameter("ParamNormal", ParameterType.NORMAL),
				parameter("ParamMorph", ParameterType.BLEND_SHAPE),
			)
		val document = documentWith(emptyMap(), parameters)
		val lowered = MocLowering.lower(document)

		val parameterBegin = intsOf(lowered, Section.BLENDSHAPE_PARAMETER_BEGIN, version)
		val parameterCount = intsOf(lowered, Section.BLENDSHAPE_PARAMETER_COUNT, version)
		assertEquals(listOf(0, -1), parameterBegin.toList(), "s115 fillers are type-specific on a blend-free document")
		assertEquals(listOf(0, 0), parameterCount.toList(), "s116 counts no bindings for either parameter")
	}

	@Test
	fun parameterlessDocumentEmitsNoPerParameterBlendColumns() {
		val version = MocVersion.V50
		// Omit per-parameter columns when empty so MocEncoder.bake does not overwrite a reference file's section.
		val document = documentWith(emptyMap(), emptyList())
		val lowered = MocLowering.lower(document)

		assertEquals(null, lowered[Section.BLENDSHAPE_PARAMETER_BEGIN.indexIn(version)], "s115 stays absent")
		assertEquals(null, lowered[Section.BLENDSHAPE_PARAMETER_COUNT.indexIn(version)], "s116 stays absent")
	}

	@Test
	fun everyProducerRunsThroughTheStrictMerge() {
		// Verify one section owned by each producer is present after the strict merge in `lower`.
		val parameters = listOf(parameter("ParamA", ParameterType.NORMAL), parameter("ParamB", ParameterType.BLEND_SHAPE))
		val bindings =
			mapOf(
				0 to KeyformBinding(index = 0, axes = listOf(KeyformAxis(0, floatArrayOf(-1f, 0f, 1f)))),
				1 to KeyformBinding(index = 1, axes = emptyList()),
			)
		// A childless render-order group is the cheapest thing that reaches the auxiliary producer -
		// its glue, render-order, and offscreen blocks are each guarded on a non-empty list.
		val document = documentWith(bindings, parameters, renderOrderGroups = listOf(RenderOrderGroup(emptyList())))
		val version = MocVersion.V50
		val lowered = MocLowering.lower(document)

		val ownedByProducer =
			mapOf(
				"structural" to Section.PARAM_ID,
				"valueTables" to Section.PART_DRAW_ORDER,
				"auxiliary" to Section.RENDER_ORDER_CHILD_COUNT,
				"keyformGrid" to Section.KEY_POSITIONS,
				"blendShapes" to Section.BLENDSHAPE_PARAMETER_BEGIN,
				"runtimeSlots" to Section.PART_RUNTIME_SLOT,
				"derivedIndexes" to Section.PARAM_SNAP_TYPE,
				"countInfo" to Section.COUNT_INFO,
			)

		for ((producerName, section) in ownedByProducer) {
			assertTrue(
				lowered.containsKey(section.indexIn(version)),
				"$producerName ran: ${section.name} is present in the merged map",
			)
		}
	}

	@Test
	fun groupDrawOrderExtentSpansEveryKeyformOfEveryChild() {
		val version = MocVersion.V50
		val parameters = listOf(parameter("ParamA", ParameterType.NORMAL))
		val bindings =
			mapOf(
				0 to KeyformBinding(index = 0, axes = emptyList()),
				1 to KeyformBinding(index = 1, axes = listOf(KeyformAxis(0, floatArrayOf(-1f, 0f, 1f)))),
			)
		// Draw-order extremes sit on non-initial keyforms (part dips to 490, mesh rises to 510).
		val parts =
			listOf(
				Part("Root", -1, 0, floatArrayOf(500f)),
				Part("KeyedPart", 0, 1, floatArrayOf(500f, 490f, 500f)),
			)
		val triangle = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
		val keyedMesh =
			ArtMesh(
				id = "KeyedMesh",
				textureIndex = 0,
				constantFlags = 0,
				parentPartIndex = 0,
				parentDeformerIndex = -1,
				vertexUvs = triangle,
				triangleIndices = shortArrayOf(0, 1, 2),
				maskDrawableIndices = IntArray(0),
				keyformBindingIndex = 1,
				keyforms =
					listOf(500f, 500f, 510f).map { drawOrder ->
						ArtMeshKeyform(triangle, opacity = 1f, drawOrder = drawOrder, multiplyColor = Rgb(1f, 1f, 1f), screenColor = Rgb(0f, 0f, 0f))
					},
			)
		val groups =
			listOf(
				RenderOrderGroup(
					listOf(
						RenderOrderChild(kind = 1, index = 1, groupIndex = 1),
						RenderOrderChild(kind = 0, index = 0, groupIndex = 0),
					),
				),
				RenderOrderGroup(emptyList()),
			)
		val document = documentWith(bindings, parameters, groups, parts, listOf(keyedMesh))
		val lowered = MocLowering.lower(document)

		assertEquals(
			listOf(510, -Int.MAX_VALUE),
			intsOf(lowered, Section.RENDER_ORDER_GROUP_MAX_DRAW_ORDER, version).toList(),
			"s84 reaches the mesh's last keyform; the childless sub-group keeps the fold identity",
		)
		assertEquals(
			listOf(490, Int.MAX_VALUE),
			intsOf(lowered, Section.RENDER_ORDER_GROUP_MIN_DRAW_ORDER, version).toList(),
			"s85 reaches the part's middle keyform; the childless sub-group keeps the fold identity",
		)
	}

	@Test
	fun countInfoCountsEveryFloatWrittenIntoKeyPositions() {
		val version = MocVersion.V50
		val parameters = listOf(parameter("ParamA", ParameterType.NORMAL), parameter("ParamB", ParameterType.NORMAL))
		// Two parameters with distinct key lists populate both main-grid and union regions.
		val bindings =
			mapOf(
				0 to KeyformBinding(index = 0, axes = listOf(KeyformAxis(0, floatArrayOf(-1f, 0f, 1f)))),
				1 to KeyformBinding(index = 1, axes = listOf(KeyformAxis(0, floatArrayOf(-1f, 1f)))),
				2 to KeyformBinding(index = 2, axes = listOf(KeyformAxis(1, floatArrayOf(0f, 0.5f, 1f)))),
			)
		val document = documentWith(bindings, parameters)
		val lowered = MocLowering.lower(document)
		val countInfo = intsOf(lowered, Section.COUNT_INFO, version)

		val keyPositions = lowered.getValue(Section.KEY_POSITIONS.indexIn(version))
		val parameterKeyStart = intsOf(lowered, Section.PARAM_KEY_START, version)
		val parameterKeyCount = intsOf(lowered, Section.PARAM_KEY_COUNT, version)
		assertEquals(
			keyPositions.size / 4,
			countInfo[14],
			"CountInfo[14] declares exactly the float count section 77 carries",
		)
		// Sections 103/104 index into the key store sized by CountInfo[14].
		val lastRunEnd = parameterKeyStart.last() + parameterKeyCount.last()
		assertEquals(
			countInfo[14],
			lastRunEnd,
			"the last parameter key run ends exactly at the declared KEY_POSITIONS extent",
		)
	}
}