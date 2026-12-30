package org.umamo.interop

import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.reloadTileId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Tests [diffPuppetModels] directly: entity Created/Deleted set difference, exact Changed field sets
 * (exhaustively for [ParameterField] and [GlueField], representatively for parts, deformers, and
 * drawables), ordered-pair + ordinal glue keying, bit-exact float comparison, and baseline-order emission.
 */
class PuppetModelDiffTest {
	private val angleX = ParameterId("ParamAngleX")

	private fun parameter(id: String, min: Float = -1f, max: Float = 1f, default: Float = 0f): Parameter =
		Parameter(ParameterId(id), id, min = min, max = max, default = default)

	/** A one-triangle drawable with no keyforms and no deformer parent. */
	private fun drawable(id: String): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh =
				DrawableMesh.withLocalEqualToCanvas(
					positions = floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f),
					uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
					indices = intArrayOf(0, 1, 2),
				),
			geometryGrid = null,
		)

	private fun part(id: String): Part = Part(id = PartId(id), name = id, children = emptyList())

	/** A one-axis mesh-delta grid on angleX whose single interesting delta is [firstDelta]. */
	private fun deltaGrid(firstDelta: Float): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, floatArrayOf(0f, 1f))),
			listOf(
				KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f))),
				KeyformCell(intArrayOf(1), MeshDeltaForm(floatArrayOf(firstDelta, 0f, 0f, 0f, 0f, 0f))),
			),
		)

	/** A one-axis opacity track on angleX ending at [lastValue]. */
	private fun opacityTrack(lastValue: Float): ChannelGrids =
		ChannelGrids(
			mapOf(
				FormChannel.OPACITY to
					KeyformGrid(
						listOf(KeyformAxis(angleX, floatArrayOf(0f, 1f))),
						listOf(
							KeyformCell(intArrayOf(0), ChannelValue.Scalar(1f) as ChannelValue),
							KeyformCell(intArrayOf(1), ChannelValue.Scalar(lastValue)),
						),
					),
			),
		)

	/**
	 * Minimal model over explicit entity lists.  `rootChildren` stays empty so entity-list edits do not
	 * also appear as [DocumentField.ROOT_CHILDREN].
	 */
	private fun puppet(
		parameters: List<Parameter> = emptyList(),
		parts: List<Part> = emptyList(),
		deformers: List<Deformer> = emptyList(),
		drawables: List<Drawable> = emptyList(),
		glues: List<Glue> = emptyList(),
		parameterTree: List<ParameterNode> = emptyList(),
	): PuppetModel =
		PuppetModel(
			parameters = parameters,
			parts = parts,
			deformers = deformers,
			drawables = drawables,
			rootChildren = emptyList(),
			rootPartId = null,
			glues = glues,
			parameterTree = parameterTree,
			canvasWidth = 100f,
			canvasHeight = 100f,
		)

	/** The field set of a category's single Changed entry, asserting it is the only diff. */
	private fun <TId, TField> onlyChangedFields(diffs: List<EntityDiff<TId, TField>>): Set<TField> {
		assertEquals(1, diffs.size)

		return when (val entry = diffs.single()) {
			is EntityDiff.Changed -> entry.fields
			else -> fail("expected a Changed entry, got $entry")
		}
	}

	/** The same instance on both sides is semantically identical. */
	@Test
	fun identicalModelInstanceProducesEmptyDiff() {
		val model = puppet(parameters = listOf(parameter("ParamA")), drawables = listOf(drawable("d1")))
		assertTrue(diffPuppetModels(model, model).isEmpty)
	}

	/** Field-equal copies (fresh instances) still diff empty - equality is by value, not identity. */
	@Test
	fun fieldEqualCopyProducesEmptyDiff() {
		val baseline = puppet(parameters = listOf(parameter("ParamA")), drawables = listOf(drawable("d1")))
		val edited = baseline.copy(drawables = baseline.drawables.map { entity -> entity.copy() })
		assertTrue(diffPuppetModels(baseline, edited).isEmpty)
	}

	/** Creation and deletion are id set-difference: one-sided ids yield Created/Deleted entries. */
	@Test
	fun parameterCreatedAndDeletedById() {
		val kept = parameter("ParamKept")
		val baseline = puppet(parameters = listOf(kept, parameter("ParamGone")))
		val edited = puppet(parameters = listOf(kept, parameter("ParamNew")))
		val diff = diffPuppetModels(baseline, edited)
		assertEquals(
			listOf(EntityDiff.Deleted(ParameterId("ParamGone")), EntityDiff.Created(ParameterId("ParamNew"))),
			diff.parameters,
		)
	}

	/** Each ParameterField flags exactly its own edit - the full enum, one field per case. */
	@Test
	fun parameterChangedFieldsAreExact() {
		val baseline = puppet(parameters = listOf(parameter("ParamA")))

		fun fieldsAfter(edit: (Parameter) -> Parameter): Set<ParameterField> =
			onlyChangedFields(diffPuppetModels(baseline, puppet(parameters = listOf(edit(baseline.parameters.single())))).parameters)
		assertEquals(setOf(ParameterField.NAME), fieldsAfter { entity -> entity.copy(name = "Renamed") })
		assertEquals(setOf(ParameterField.RANGE), fieldsAfter { entity -> entity.copy(max = 2f) })
		assertEquals(setOf(ParameterField.KIND), fieldsAfter { entity -> entity.copy(kind = ParameterKind.BLEND_SHAPE) })
		assertEquals(setOf(ParameterField.REPEAT), fieldsAfter { entity -> entity.copy(repeat = true) })
		assertEquals(setOf(ParameterField.NOTE), fieldsAfter { entity -> entity.copy(note = "A note") })
	}

	/** A one-ULP float nudge is reported; float comparison is bit-exact. */
	@Test
	fun oneUlpFloatDifferenceIsReported() {
		val baseline = puppet(parameters = listOf(parameter("ParamA", min = 0.5f)))
		val nudgedMin = Float.fromBits(0.5f.toRawBits() + 1)
		val edited = puppet(parameters = listOf(baseline.parameters.single().copy(min = nudgedMin)))
		assertEquals(setOf(ParameterField.RANGE), onlyChangedFields(diffPuppetModels(baseline, edited).parameters))
	}

	/** A group rename flags only that group; its unchanged identity keeps the document tree quiet. */
	@Test
	fun parameterGroupChangedFieldsAreExact() {
		val groupId = ParameterGroupId("Group1")

		fun treeOf(group: ParameterNode.Group): List<ParameterNode> = listOf(group)
		val baselineGroup = ParameterNode.Group(groupId, "Face", initiallyOpen = true, children = listOf(ParameterNode.Param(angleX)))
		val baseline = puppet(parameterTree = treeOf(baselineGroup))

		fun diffAfter(edited: ParameterNode.Group): PuppetDiff = diffPuppetModels(baseline, puppet(parameterTree = treeOf(edited)))
		val renamed = diffAfter(baselineGroup.copy(name = "Body"))
		assertEquals(setOf(ParameterGroupField.NAME), onlyChangedFields(renamed.parameterGroups))
		assertEquals(emptySet(), renamed.document, "a rename keeps the tree's identity sequence")
		val collapsed = diffAfter(baselineGroup.copy(initiallyOpen = false))
		assertEquals(setOf(ParameterGroupField.INITIALLY_OPEN), onlyChangedFields(collapsed.parameterGroups))
		val emptied = diffAfter(baselineGroup.copy(children = emptyList()))
		assertEquals(setOf(ParameterGroupField.CHILDREN), onlyChangedFields(emptied.parameterGroups))
		assertEquals(emptySet(), emptied.document, "group content is reported per group, not as a tree change")
	}

	/** Adding a group is a Created entry and a document tree change - the top level gained a node. */
	@Test
	fun parameterGroupCreatedFlagsTheDocumentTree() {
		val baseline = puppet(parameterTree = listOf(ParameterNode.Param(angleX)))
		val added = ParameterNode.Group(ParameterGroupId("Group1"), "Face", initiallyOpen = true, children = emptyList())
		val diff = diffPuppetModels(baseline, puppet(parameterTree = listOf(ParameterNode.Param(angleX), added)))
		assertEquals(listOf<EntityDiff<ParameterGroupId, ParameterGroupField>>(EntityDiff.Created(added.id)), diff.parameterGroups)
		assertEquals(setOf(DocumentField.PARAMETER_TREE), diff.document)
	}

	/** Verifies part diffs for a shallow scalar (NAME), a reference list (CHILDREN), plus Created and Deleted. */
	@Test
	fun partChangesAndSetDifference() {
		val keptPart = part("PartKept")
		val editablePart = part("PartEdited")
		val baseline = puppet(parts = listOf(keptPart, editablePart, part("PartGone")))
		val edited =
			puppet(
				parts =
					listOf(
						keptPart,
						editablePart.copy(name = "Renamed", children = listOf(OrgChild.Drawable(DrawableId("d1")))),
						part("PartNew"),
					),
			)
		val diff = diffPuppetModels(baseline, edited)
		assertEquals(
			listOf(
				EntityDiff.Changed(editablePart.id, setOf(PartField.NAME, PartField.CHILDREN)),
				EntityDiff.Deleted(PartId("PartGone")),
				EntityDiff.Created(PartId("PartNew")),
			),
			diff.parts,
		)
	}

	/** Verifies deformer diffs for warp lattice/geometry/statics fields, a kind swap reporting only KIND, and a bone's length as its own field. */
	@Test
	fun deformerChangesAndKindSwap() {
		val warp =
			Deformer.Warp(
				id = DeformerId("Warp1"),
				name = "Warp1",
				parent = null,
				partId = null,
				rows = 2,
				columns = 2,
				isQuadTransform = false,
				geometryGrid = null,
			)
		val baseline = puppet(deformers = listOf(warp))

		fun fieldsAfter(edited: Deformer): Set<DeformerField> =
			onlyChangedFields(diffPuppetModels(baseline, puppet(deformers = listOf(edited))).deformers)
		assertEquals(setOf(DeformerField.LATTICE), fieldsAfter(warp.copy(rows = 3)))
		assertEquals(setOf(DeformerField.STATICS), fieldsAfter(warp.copy(opacity = 0.5f)))
		assertEquals(setOf(DeformerField.PARENT), fieldsAfter(warp.copy(parent = DeformerId("Other"))))
		assertEquals(setOf(DeformerField.VISIBLE), fieldsAfter(warp.copy(isVisible = false)))
		val rotationUnderSameId =
			Deformer.Rotation(
				id = warp.id,
				name = warp.name,
				parent = null,
				partId = null,
				baseAngle = 0f,
				geometryGrid = null,
			)
		assertEquals(setOf(DeformerField.KIND), fieldsAfter(rotationUnderSameId), "a kind swap short-circuits the field walk")
		val bone = rotationUnderSameId.copy(length = 40f)
		val lengthened = diffPuppetModels(puppet(deformers = listOf(bone)), puppet(deformers = listOf(bone.copy(length = 60f))))
		assertEquals(setOf(DeformerField.LENGTH), onlyChangedFields(lengthened.deformers), "a bone's length is its own field")
		val enveloped = diffPuppetModels(puppet(deformers = listOf(bone)), puppet(deformers = listOf(bone.copy(envelope = BoneEnvelope(4f, 2f, 10f)))))
		assertEquals(setOf(DeformerField.ENVELOPE), onlyChangedFields(enveloped.deformers), "and so is its envelope")
	}

	/** Verifies drawable diffs for geometry grid, channel tracks, and the topology-vs-positions mesh split. */
	@Test
	fun drawableChangedFieldsAreExact() {
		val gridded = drawable("d1").copy(geometryGrid = deltaGrid(1f), channelGrids = opacityTrack(0.5f))
		val baseline = puppet(drawables = listOf(gridded))

		fun fieldsAfter(edited: Drawable): Set<DrawableField> =
			onlyChangedFields(diffPuppetModels(baseline, puppet(drawables = listOf(edited))).drawables)
		assertEquals(setOf(DrawableField.BLEND_MODE), fieldsAfter(gridded.copy(blendMode = BlendMode.Multiply)))
		assertEquals(setOf(DrawableField.GEOMETRY), fieldsAfter(gridded.copy(geometryGrid = deltaGrid(2f))))
		assertEquals(setOf(DrawableField.CHANNELS), fieldsAfter(gridded.copy(channelGrids = opacityTrack(0.25f))))
		val mesh = gridded.mesh!!
		val movedVertex =
			DrawableMesh.withLocalEqualToCanvas(
				positions = floatArrayOf(0f, 0f, 10f, 0f, 5f, 10f),
				uvs = mesh.uvs,
				indices = mesh.indices,
			)
		// The shared array moves the canvas mesh and the keyform-space base together, and the base moves every keyform.
		assertEquals(setOf(DrawableField.MESH_POSITIONS, DrawableField.GEOMETRY), fieldsAfter(gridded.copy(mesh = movedVertex)))
		val canvasOnly = DrawableMesh(floatArrayOf(0f, 0f, 10f, 0f, 5f, 10f), mesh.localPositions, mesh.uvs, mesh.indices)
		assertEquals(setOf(DrawableField.MESH_POSITIONS), fieldsAfter(gridded.copy(mesh = canvasOnly)), "the canvas mesh alone is no keyform change")
		val localOnly = DrawableMesh(mesh.positions, floatArrayOf(0f, 0f, 10f, 0f, 5f, 10f), mesh.uvs, mesh.indices)
		assertEquals(setOf(DrawableField.GEOMETRY), fieldsAfter(gridded.copy(mesh = localOnly)), "the keyform-space base alone moves the keyforms")
		val rewound =
			DrawableMesh.withLocalEqualToCanvas(
				positions = mesh.positions,
				uvs = mesh.uvs,
				indices = intArrayOf(2, 1, 0),
			)
		assertEquals(setOf(DrawableField.MESH_TOPOLOGY), fieldsAfter(gridded.copy(mesh = rewound)))
	}

	/** A default form is its own field, and a base moved along with it is not a change of it. */
	@Test
	fun aDefaultFormIsItsOwnField() {
		val mesh = drawable("d1").mesh!!
		val moved = floatArrayOf(0f, 0f, 10f, 0f, 5f, 10f)

		fun shaped(base: FloatArray, default: FloatArray): PuppetModel = puppet(drawables = listOf(drawable("d1").copy(mesh = DrawableMesh(mesh.positions, base, mesh.uvs, mesh.indices, defaultPositions = default))))

		val untouched = shaped(mesh.localPositions, mesh.localPositions)
		assertEquals(setOf(DrawableField.DEFAULT_FORM), onlyChangedFields(diffPuppetModels(untouched, shaped(mesh.localPositions, moved)).drawables))
		assertEquals(setOf(DrawableField.GEOMETRY), onlyChangedFields(diffPuppetModels(untouched, shaped(moved, moved)).drawables), "the default form is the base on both sides")
		assertTrue(diffPuppetModels(untouched, shaped(mesh.localPositions, mesh.localPositions.copyOf())).isEmpty, "a copy is the same form")

		fun backTo(lattice: WarpLatticeForm?): PuppetModel =
			puppet(deformers = listOf(Deformer.Warp(DeformerId("w"), "w", null, null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null, defaultLattice = lattice)))

		val flat = WarpLatticeForm(FloatArray(8))
		assertTrue(diffPuppetModels(backTo(flat), backTo(WarpLatticeForm(FloatArray(8)))).isEmpty)
		assertTrue(diffPuppetModels(backTo(null), backTo(flat)).isEmpty, "a warp with none has none to compare")
		assertEquals(setOf(DeformerField.DEFAULT_FORM), onlyChangedFields(diffPuppetModels(backTo(flat), backTo(WarpLatticeForm(FloatArray(8) { 1f }))).deformers))
		assertEquals(setOf(DeformerField.DEFAULT_FORM), onlyChangedFields(diffPuppetModels(backTo(flat), backTo(WarpLatticeForm(FloatArray(8), LatticeDepth.PerPoint(floatArrayOf(0f, 0f, 0f, 1f))))).deformers), "depth counts")
	}

	/** Adding or moving a loose edge is a topology change even with identical triangles. */
	@Test
	fun aLooseEdgeIsPartOfTheTopology() {
		val fan = floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f, 20f, 0f, 30f, 0f)

		fun joinedBy(vararg looseEdges: Int): PuppetModel = puppet(drawables = listOf(drawable("d1").copy(mesh = DrawableMesh.withLocalEqualToCanvas(fan, FloatArray(10), intArrayOf(0, 1, 2), looseEdges))))

		assertTrue(diffPuppetModels(joinedBy(1, 3), joinedBy(1, 3)).isEmpty)
		assertEquals(setOf(DrawableField.MESH_TOPOLOGY), onlyChangedFields(diffPuppetModels(joinedBy(), joinedBy(1, 3)).drawables))
		assertEquals(setOf(DrawableField.MESH_TOPOLOGY), onlyChangedFields(diffPuppetModels(joinedBy(1, 3), joinedBy(1, 4)).drawables))
	}

	/**
	 * A short delta array leaves trailing base vertices unchanged, so moving the base past its end
	 * changes the keyform.
	 */
	@Test
	fun aBaseMovePastAShortDeltaArrayIsAGeometryEdit() {
		val angleY = ParameterId("ParamAngleY")
		val base = floatArrayOf(0f, 0f, 10f, 0f, 5f, 10f)
		val mesh = DrawableMesh.withLocalEqualToCanvas(base, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), intArrayOf(0, 1, 2))
		val shortGrid =
			KeyformGrid(
				listOf(KeyformAxis(angleY, floatArrayOf(0f, 1f))),
				listOf(
					KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(2))),
					KeyformCell(intArrayOf(1), MeshDeltaForm(floatArrayOf(1f, 0f))),
				),
			)
		val baseline = drawable("d1").copy(mesh = mesh, geometryGrid = shortGrid)
		val movedTail = baseline.copy(mesh = DrawableMesh(mesh.positions, floatArrayOf(0f, 0f, 10f, 0f, 5f, 12f), mesh.uvs, mesh.indices))
		assertEquals(
			setOf(DrawableField.GEOMETRY),
			onlyChangedFields(diffPuppetModels(puppet(drawables = listOf(baseline)), puppet(drawables = listOf(movedTail))).drawables),
			"the last vertex moved under every keyform",
		)
		val sameTail = baseline.copy(mesh = DrawableMesh(mesh.positions, base.copyOf(), mesh.uvs, mesh.indices))
		assertTrue(diffPuppetModels(puppet(drawables = listOf(baseline)), puppet(drawables = listOf(sameTail))).drawables.isEmpty(), "the same base in another array is no edit")
	}

	/**
	 * Keyform geometry compares rebuilt absolute floats (`localPositions + delta`), so distinct deltas
	 * that round to the same value diff empty.
	 */
	@Test
	fun deltasThatRebuildTheSameFloatAreTheSameKeyform() {
		// At 4096 a float steps by 1/2048, so both deltas below rebuild 4096 exactly.
		val base = floatArrayOf(4096f, 0f, 4106f, 0f, 4096f, 10f)
		val mesh = DrawableMesh.withLocalEqualToCanvas(base, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), intArrayOf(0, 1, 2))

		/**
		 * A one-axis grid whose second cell moves the first vertex's x by [firstDelta].
		 *
		 * @param Float firstDelta The delta.
		 * @return KeyformGrid The grid.
		 */
		fun gridWith(firstDelta: Float): KeyformGrid<MeshDeltaForm> =
			KeyformGrid(
				listOf(KeyformAxis(angleX, floatArrayOf(0f, 1f))),
				listOf(
					KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(6))),
					KeyformCell(intArrayOf(1), MeshDeltaForm(floatArrayOf(firstDelta, 0f, 0f, 0f, 0f, 0f))),
				),
			)
		val baseline = drawable("d1").copy(mesh = mesh, geometryGrid = gridWith(1e-5f))
		val reDerived = baseline.copy(geometryGrid = gridWith(2e-5f))
		assertTrue(diffPuppetModels(puppet(drawables = listOf(baseline)), puppet(drawables = listOf(reDerived))).drawables.isEmpty(), "the same rebuilt floats are no edit")
		val moved = baseline.copy(geometryGrid = gridWith(0.25f))
		assertEquals(setOf(DrawableField.GEOMETRY), onlyChangedFields(diffPuppetModels(puppet(drawables = listOf(baseline)), puppet(drawables = listOf(moved))).drawables))
	}

	/**
	 * A blend form's deltas are measured from the keyform-space base too, so moving that base alone changes the blend
	 * shape, and a drawable with no grid reports the base move as its geometry.
	 */
	@Test
	fun aBaseMoveChangesTheBlendShapes() {
		val withBlend =
			drawable("d1").copy(
				blendShapes = listOf(BlendShapeBinding(angleX, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f))))),
			)
		val mesh = withBlend.mesh!!
		val shifted = withBlend.copy(mesh = DrawableMesh(mesh.positions, floatArrayOf(0.5f, 0f, 10f, 0f, 0f, 10f), mesh.uvs, mesh.indices))
		assertEquals(
			setOf(DrawableField.GEOMETRY, DrawableField.BLEND_SHAPES),
			onlyChangedFields(diffPuppetModels(puppet(drawables = listOf(withBlend)), puppet(drawables = listOf(shifted))).drawables),
		)
	}

	/** A glue is keyed by its ordered mesh pair - reversing the pair is a delete plus a create. */
	@Test
	fun glueKeyedByOrderedPairAndOrdinal() {
		val meshA = DrawableId("a")
		val meshB = DrawableId("b")
		val weld = Glue(meshA, meshB, listOf(GluePair(0, 0, 0.5f, 0.5f)))
		val baseline = puppet(drawables = listOf(drawable("a"), drawable("b")), glues = listOf(weld))
		val reversed = puppet(drawables = baseline.drawables, glues = listOf(Glue(meshB, meshA, weld.pairs)))
		assertEquals(
			setOf(GlueDiff.Deleted(meshA, meshB, 0), GlueDiff.Created(meshB, meshA, 0)),
			diffPuppetModels(baseline, reversed).glues.toSet(),
		)
		val doubled = puppet(drawables = baseline.drawables, glues = listOf(weld, Glue(meshA, meshB, weld.pairs)))
		assertEquals(listOf(GlueDiff.Created(meshA, meshB, 1)), diffPuppetModels(baseline, doubled).glues)
	}

	/** Each GlueField flags exactly its own edit - the full enum, one field per case. */
	@Test
	fun glueChangedFieldsAreExact() {
		val meshA = DrawableId("a")
		val meshB = DrawableId("b")
		val weld = Glue(meshA, meshB, listOf(GluePair(0, 0, 0.5f, 0.5f)))
		val baseline = puppet(drawables = listOf(drawable("a"), drawable("b")), glues = listOf(weld))

		fun fieldsAfter(edited: Glue): Set<GlueField> {
			val diff = diffPuppetModels(baseline, puppet(drawables = baseline.drawables, glues = listOf(edited))).glues

			return (diff.single() as GlueDiff.Changed).fields
		}
		assertEquals(setOf(GlueField.PAIRS), fieldsAfter(Glue(meshA, meshB, listOf(GluePair(0, 0, 0.9f, 0.5f)))))
		assertEquals(setOf(GlueField.INTENSITY), fieldsAfter(Glue(meshA, meshB, weld.pairs, intensity = 0.5f)))
		assertEquals(setOf(GlueField.CHANNELS), fieldsAfter(Glue(meshA, meshB, weld.pairs, channelGrids = opacityTrack(0.5f))))
		assertEquals(setOf(GlueField.ID), fieldsAfter(Glue(meshA, meshB, weld.pairs, id = "Seam")))
	}

	/** A glue's id is a name the edited glue asks for: one with none asks for nothing, whatever the baseline's is. */
	@Test
	fun aGlueWithNoIdAsksForNoRename() {
		val meshA = DrawableId("a")
		val meshB = DrawableId("b")
		val named = Glue(meshA, meshB, listOf(GluePair(0, 0, 0.5f, 0.5f)), id = "Seam")
		val drawables = listOf(drawable("a"), drawable("b"))
		val baseline = puppet(drawables = drawables, glues = listOf(named))

		assertEquals(emptyList(), diffPuppetModels(baseline, puppet(drawables = drawables, glues = listOf(named.copy(id = null)))).glues)
		assertEquals(
			listOf(GlueDiff.Changed(meshA, meshB, 0, setOf(GlueField.ID))),
			diffPuppetModels(baseline, puppet(drawables = drawables, glues = listOf(named.copy(id = "Hem")))).glues,
		)
	}

	/** Document-level edits flag their own field and nothing else. */
	@Test
	fun documentFieldChangesAreExact() {
		val baseline = puppet(parameters = listOf(parameter("ParamA"), parameter("ParamB")))
		val resized = diffPuppetModels(baseline, baseline.copy(canvasWidth = 200f))
		assertEquals(setOf(DocumentField.CANVAS_SIZE), resized.document)
		assertTrue(resized.parameters.isEmpty())
		val retargeted = diffPuppetModels(baseline, baseline.copy(runtimeTarget = RuntimeTarget.entries.first { target -> target != RuntimeTarget.NoTarget }))
		assertEquals(setOf(DocumentField.RUNTIME_TARGET), retargeted.document)
		val reordered = diffPuppetModels(baseline, baseline.copy(parameters = baseline.parameters.reversed()))
		assertEquals(setOf(DocumentField.PARAMETER_ORDER), reordered.document)
		assertTrue(reordered.parameters.isEmpty(), "a pure reorder changes no parameter entity")
	}

	/** Moving a tile placement surfaces only as [AtlasTileField.PLACEMENT]; metadata, sources, and pages stay isolated. */
	@Test
	fun atlasTileChangesAreExact() {
		val tileId = AtlasTileId("tile0")
		val placed = AtlasPlacement(0, 4f, 8f, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f)
		val baseline =
			puppet().copy(
				atlas = PuppetAtlas(listOf(AtlasPage(64, 64)), listOf(AtlasTile(tileId, "Art", 16, 16, placed))),
			)

		val moved =
			diffPuppetModels(
				baseline,
				baseline.copy(atlas = baseline.atlas.copy(tiles = listOf(baseline.atlas.tiles.single().copy(placement = placed.copy(positionX = 40f))))),
			)
		assertEquals(
			listOf(EntityDiff.Changed(tileId, setOf(AtlasTileField.PLACEMENT))),
			moved.atlasTiles,
		)
		assertTrue(moved.document.isEmpty(), "moving art on a page changes no document field")
		assertTrue(moved.drawables.isEmpty(), "and no drawable, when none is bound to it")

		val renamed =
			diffPuppetModels(
				baseline,
				baseline.copy(atlas = baseline.atlas.copy(tiles = listOf(baseline.atlas.tiles.single().copy(name = "Other")))),
			)
		assertEquals(listOf(EntityDiff.Changed(tileId, setOf(AtlasTileField.METADATA))), renamed.atlasTiles)

		// A source binding is what the art is, so rebinding it reads as metadata like a rename does.
		val rebound =
			diffPuppetModels(
				baseline,
				baseline.copy(
					atlas =
						baseline.atlas.copy(
							tiles = listOf(baseline.atlas.tiles.single().copy(source = SourceLayerRef(ArtSourceId("art-0"), "lyid:3", stableKey = true))),
						),
				),
			)
		assertEquals(listOf(EntityDiff.Changed(tileId, setOf(AtlasTileField.METADATA))), rebound.atlasTiles)

		val repaged = diffPuppetModels(baseline, baseline.copy(atlas = baseline.atlas.copy(pages = listOf(AtlasPage(128, 128)))))
		val record = ArtSource(ArtSourceId("art-0"), "a.psd", "/a.psd", "psd", listOf(ArtSourceLayer("lyid:3", "L", "", 0, 0, 4, 4, true)))
		val listed = baseline.copy(sources = listOf(record))
		val relinked = diffPuppetModels(listed, listed.copy(sources = listOf(record.copy(path = "/elsewhere/a.psd"))))
		assertEquals(setOf(DocumentField.SOURCE_FILES), relinked.document, "a source record pointing at another file is a document change")
		val reloaded = diffPuppetModels(listed, listed.copy(sources = listOf(record.copy(contentHash = "other", layers = emptyList()))))
		assertTrue(DocumentField.SOURCE_FILES !in reloaded.document, "a reload's inventory and hash are not")
		val touched = diffPuppetModels(listed, listed.copy(sources = listOf(record.copy(lastModified = 123L))))
		assertEquals(setOf(DocumentField.SOURCE_FILES), touched.document, "the file's modification time is, since the CMO3 keeps it")
		val foreign = diffPuppetModels(listed, listed.copy(sources = listOf(record.copy(id = ArtSourceId("page-0"), name = "page-0.png", path = null))))
		assertTrue(DocumentField.SOURCE_FILES !in foreign.document, "a record only one side lists (a fresh synthesis's page slices, art added this session) is not a repointed file")
		assertEquals(setOf(DocumentField.ATLAS_PAGES), repaged.document, "the page list is document-level")
		assertTrue(repaged.atlasTiles.isEmpty(), "resizing a page moves no tile")

		assertTrue(diffPuppetModels(baseline, baseline).isEmpty, "an untouched atlas is no difference at all")
	}

	/**
	 * A reload reports [AtlasTileField.PIXELS] under the baseline tile id even when name, size, and
	 * placement are unchanged.
	 */
	@Test
	fun aReloadIsAPixelChangeEvenAtTheSameSizeAndPlace() {
		val tileId = AtlasTileId("tile0")
		val placed = AtlasPlacement(0, 4f, 8f, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f)
		val tile = AtlasTile(tileId, "Art", 16, 16, placed, source = SourceLayerRef(ArtSourceId("art-0"), "lyid:3", stableKey = true))
		val baseline =
			puppet(drawables = listOf(drawable("D1").copy(atlasTileId = tileId))).copy(
				atlas = PuppetAtlas(listOf(AtlasPage(64, 64)), listOf(tile)),
			)
		val replacement = tile.copy(id = reloadTileId(tileId) { false }, replaces = tileId)

		val repainted =
			diffPuppetModels(
				baseline,
				baseline.copy(
					drawables = listOf(baseline.drawables.single().copy(atlasTileId = replacement.id)),
					atlas = baseline.atlas.copy(tiles = listOf(replacement)),
				),
			)
		assertEquals(listOf(EntityDiff.Changed(tileId, setOf(AtlasTileField.PIXELS))), repainted.atlasTiles)
		assertTrue(repainted.drawables.isEmpty(), "a drawable carried onto its tile's replacement is not rebound")
		assertTrue(!repainted.isEmpty, "so the export has the repaint to write")

		val regrown = diffPuppetModels(baseline, baseline.copy(atlas = baseline.atlas.copy(tiles = listOf(replacement.copy(width = 24, height = 24)))))
		assertEquals(listOf(EntityDiff.Changed(tileId, setOf(AtlasTileField.METADATA, AtlasTileField.PIXELS))), regrown.atlasTiles)
	}

	/** Rebinding a drawable to different art is a drawable-level difference the export must see. */
	@Test
	fun aDrawableRetiedToDifferentArtSurfaces() {
		val baseline = puppet(drawables = listOf(drawable("D1").copy(atlasTileId = AtlasTileId("tile0"))))
		val rebound =
			diffPuppetModels(
				baseline,
				baseline.copy(drawables = listOf(baseline.drawables.single().copy(atlasTileId = AtlasTileId("tile1")))),
			)

		assertEquals(
			listOf(EntityDiff.Changed(DrawableId("D1"), setOf(DrawableField.ATLAS_TILE))),
			rebound.drawables,
		)
	}

	/** Diffs emit in baseline order regardless of the edited list's order, with creations appended. */
	@Test
	fun changedEntitiesEmitInBaselineOrder() {
		val partA = part("PartA")
		val partB = part("PartB")
		val partC = part("PartC")
		val baseline = puppet(parts = listOf(partA, partB, partC))
		val edited =
			puppet(
				parts =
					listOf(
						part("PartNew"),
						partC.copy(name = "RenamedC"),
						partA,
						partB.copy(name = "RenamedB"),
					),
			)
		val diff = diffPuppetModels(baseline, edited)
		assertEquals(listOf(PartId("PartB"), PartId("PartC"), PartId("PartNew")), diff.parts.map { entry -> entry.id })
	}
}