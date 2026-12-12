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
 * Lowering invariants the golden corpus structurally cannot check.
 *
 * Every corpus model is dense in its keyform bindings and none carries a blend-shape-typed parameter
 * that owns no record, so the choices those shapes would expose are invisible to the byte-exact gate:
 * a lowering that traversed the binding map by entry rather than by index, or that wrote the wrong
 * empty-slot filler, reproduces the corpus byte-for-byte and would only break on a file we emitted.
 * These documents are hand-built to have exactly the shapes the corpus lacks, and run unconditionally.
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
	 * @param Map<Int, KeyformBinding>  keyformBindings   The binding map, sparse or dense.
	 * @param List<MocParameter>        parameters        The parameter list.
	 * @param List<RenderOrderGroup>    renderOrderGroups The render-order groups, empty by default.
	 * @param List<Part>                parts             The parts, one static root by default.
	 * @param List<ArtMesh>             artMeshes         The art meshes, empty by default.
	 * @param MocVersion                version           The version to bake, 5.0 by default.
	 * @return MocDocument The document.
	 */
	private fun documentWith(
		keyformBindings: Map<Int, KeyformBinding>,
		parameters: List<MocParameter>,
		renderOrderGroups: List<RenderOrderGroup> = emptyList(),
		parts: List<Part> = listOf(Part("Part0", -1, 0, floatArrayOf(0f))),
		artMeshes: List<ArtMesh> = emptyList(),
		version: MocVersion = MocVersion.V50,
	) = MocDocument(
		version = version,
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
		// A HOLE at index 1: three entries, but the table is four slots wide.  The runtime allocates its
		// keyform-binding array from CountInfo[12] and then indexes it by an object's raw
		// keyformBindingIndex, which reaches 3 here - so a count of 3 sizes the array one slot short of
		// the index that will be used against it, and the read runs off the end inside the official core.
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
		// A blend-shape-typed parameter that owns no record stores begin = -1; a normal one stores 0.
		// Both fillers mean "no run", and no corpus model has the first shape on a blend-FREE document -
		// every v4+ blend-free sample is all-normal - so nothing else can tell the two apart.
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
		// The columns are per-parameter.  Emitting them zero-length would look harmless, but
		// `MocEncoder.bake` overrides a reference file's section with whatever the lowering produced -
		// so an empty section here erases one that was going to be carried.
		val document = documentWith(emptyMap(), emptyList())
		val lowered = MocLowering.lower(document)

		assertEquals(null, lowered[Section.BLENDSHAPE_PARAMETER_BEGIN.indexIn(version)], "s115 stays absent")
		assertEquals(null, lowered[Section.BLENDSHAPE_PARAMETER_COUNT.indexIn(version)], "s116 stays absent")
	}

	@Test
	fun everyProducerRunsThroughTheStrictMerge() {
		// `lower` throws when two producers claim one section index, so reaching it at all is the pass
		// condition - but only if every producer actually ran.  A document that reaches none of them
		// would return an empty map and "prove" disjointness vacuously, so this asserts a section OWNED
		// BY EACH producer is present: whatever they wrote, they wrote it through the strict merge.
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
	fun colorRowCountsAreWrittenWithTheColorTablesWithoutBlendShapes() {
		// A 4.2-era rig with multiply/screen colors and neither blend shapes nor offscreens: the color
		// tables are written, so CountInfo 23/24 must size them.  The corpus has no such file; the official
		// core rejects one whose counts read zero.
		for (version in listOf(MocVersion.V42, MocVersion.V50)) {
			val parameters = listOf(parameter("ParamA", if (version == MocVersion.V50) ParameterType.NORMAL else null))
			val bindings = mapOf(0 to KeyformBinding(index = 0, axes = listOf(KeyformAxis(0, floatArrayOf(-1f, 1f)))))
			val triangle = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
			val tintedMesh =
				ArtMesh(
					id = "TintedMesh",
					textureIndex = 0,
					constantFlags = 0,
					parentPartIndex = 0,
					parentDeformerIndex = -1,
					vertexUvs = triangle,
					triangleIndices = shortArrayOf(0, 1, 2),
					maskDrawableIndices = IntArray(0),
					keyformBindingIndex = 0,
					keyforms =
						listOf(Rgb(1f, 1f, 1f), Rgb(1f, 0.5f, 0.5f)).map { multiply ->
							ArtMeshKeyform(triangle, opacity = 1f, drawOrder = 500f, multiplyColor = multiply, screenColor = Rgb(0f, 0f, 0f))
						},
				)
			val document = documentWith(bindings, parameters, artMeshes = listOf(tintedMesh), version = version)
			val lowered = MocLowering.lower(document)
			val countInfo = intsOf(lowered, Section.COUNT_INFO, version)
			val multiplyRows = lowered.getValue(Section.COLOR_MULTIPLY_R.indexIn(version)).size / 4
			val screenRows = lowered.getValue(Section.COLOR_SCREEN_R.indexIn(version)).size / 4

			assertEquals(2, multiplyRows, "$version: one multiply-color row per keyform")
			assertEquals(multiplyRows, countInfo[23], "$version: CountInfo[23] sizes the multiply-color rows")
			assertEquals(screenRows, countInfo[24], "$version: CountInfo[24] sizes the screen-color rows")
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
		// In every corpus group some child's FIRST keyform already holds each extreme, so a fold over
		// first keyforms alone reproduces the corpus byte for byte.  Here both extremes sit on later
		// keyforms only: the part dips to 490 on its middle key, the mesh rises to 510 on its last.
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
		// Two parameters, each with two distinct key-lists, so the main-grid dedup region AND the
		// per-parameter union region are both non-empty.  Every v4+ blend-free corpus model has zero
		// parameter bindings, so this shape is the one the corpus cannot produce.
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
		// 103/104 address the union region; the runtime sizes its parameter key store from CountInfo[14]
		// and then reads those runs out of it, so a run ending past the declared count reads past the
		// buffer the runtime just allocated.
		val lastRunEnd = parameterKeyStart.last() + parameterKeyCount.last()
		assertEquals(
			countInfo[14],
			lastRunEnd,
			"the last parameter key run ends exactly at the declared KEY_POSITIONS extent",
		)
	}
}