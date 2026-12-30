package org.umamo.interop.uma

import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaWriteException
import org.umamo.format.uma.UmaWriterInfo
import org.umamo.format.uma.puppet.UmaMesh
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.BlendWeightLimit
import org.umamo.runtime.model.BlendWeightLimitPoint
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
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
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartForm
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.WarpForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests UMA puppet geometry round-tripping (docs/format/UMA.md §4.9–§4.15) on synthetic models:
 * meshes, grids (including sparse), channels, blend forms, glue, and skins preserve float bits;
 * binary buffers allow NaN payloads while inline JSON rejects them.
 */
class UmaPuppetGeometryBridgeTest {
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
	 * Eight distinct floats for a quad's four vertices, starting at [start].
	 *
	 * @param Float start The first value.
	 * @return FloatArray The values.
	 */
	private fun quadFloats(start: Float): FloatArray = FloatArray(8) { valueIndex -> start + valueIndex * 0.125f }

	/**
	 * A one-axis channel track over P0 with one value per key.
	 *
	 * @param List<ChannelValue> values The three values.
	 * @return KeyformGrid The track.
	 */
	private fun track(values: List<ChannelValue>): KeyformGrid<ChannelValue> =
		KeyformGrid(listOf(KeyformAxis(ParameterId("P0"), floatArrayOf(-30f, 0f, 30f))), values.mapIndexed { keyIndex, value -> KeyformCell(intArrayOf(keyIndex), value) })

	/**
	 * A model exercising every geometry field.
	 *
	 * @return PuppetModel The model.
	 */
	private fun geometryModel(): PuppetModel {
		val axes = listOf(KeyformAxis(ParameterId("P0"), floatArrayOf(-30f, 0f, 30f)), KeyformAxis(ParameterId("P1"), floatArrayOf(-0.0f, 1f)))
		val denseCells = (0 until 2).flatMap { secondKey -> (0 until 3).map { firstKey -> KeyformCell(intArrayOf(firstKey, secondKey), MeshDeltaForm(quadFloats(firstKey + secondKey * 3f))) } }
		val quad = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f), floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), intArrayOf(0, 1, 2, 0, 2, 3))
		val colorTracks =
			ChannelGrids(
				linkedMapOf(
					FormChannel.DRAW_ORDER to track(listOf(ChannelValue.Scalar(490f), ChannelValue.Scalar(-0.0f), ChannelValue.Scalar(510.5f))),
					FormChannel.OPACITY to track(listOf(ChannelValue.Scalar(0f), ChannelValue.Scalar(0.5f), ChannelValue.Scalar(1f))),
					FormChannel.MULTIPLY_COLOR to track(listOf(ChannelValue.Color(ColorRgb(1f, 0.5f, 0.25f)), ChannelValue.Color(ColorRgb.MultiplyIdentity), ChannelValue.Color(ColorRgb(0f, 0f, Float.MIN_VALUE)))),
					FormChannel.SCREEN_COLOR to track(listOf(ChannelValue.Color(ColorRgb(0.1f, 0.2f, 0.3f)), ChannelValue.Color(ColorRgb.ScreenIdentity), ChannelValue.Color(ColorRgb.ScreenIdentity))),
				),
			)
		val limits = listOf(BlendWeightLimit(ParameterId("P0"), listOf(BlendWeightLimitPoint(-30f, 0f), BlendWeightLimitPoint(30f, 1f))))

		return PuppetModel(
			parameters = listOf(Parameter(ParameterId("P0"), "Angle", -30f, 30f, 0f), Parameter(ParameterId("P1"), "Morph", 0f, 1f, 0f)),
			parts =
				listOf(
					Part(
						id = PartId("Head"),
						name = "Head",
						children = listOf(OrgChild.Drawable(DrawableId("D0")), OrgChild.Drawable(DrawableId("D1"))),
						groupMode = PartGroupMode.Isolated,
						channelGrids = ChannelGrids(linkedMapOf(FormChannel.DRAW_ORDER to track(listOf(ChannelValue.Scalar(400f), ChannelValue.Scalar(500f), ChannelValue.Scalar(600f))))),
						blendShapes = listOf(BlendShapeBinding(ParameterId("P1"), floatArrayOf(0f, 1f), 0, listOf(null, PartForm(600f, 0.75f, ColorRgb(0.5f, 0.5f, 0.5f))), limits)),
					),
				),
			deformers =
				listOf(
					Deformer.Warp(
						id = DeformerId("W1"),
						name = "Warp",
						parent = null,
						partId = PartId("Head"),
						rows = 1,
						columns = 1,
						isQuadTransform = true,
						geometryGrid = KeyformGrid(axes.take(1), (0 until 3).map { keyIndex -> KeyformCell(intArrayOf(keyIndex), WarpLatticeForm(quadFloats(keyIndex * 10f))) }),
						channelGrids = ChannelGrids(linkedMapOf(FormChannel.OPACITY to track(listOf(ChannelValue.Scalar(1f), ChannelValue.Scalar(0.25f), ChannelValue.Scalar(1f))))),
						blendShapes = listOf(BlendShapeBinding(ParameterId("P1"), floatArrayOf(0f, 1f), 0, listOf(null, WarpForm(quadFloats(-5f), 0.5f)))),
						defaultLattice = WarpLatticeForm(quadFloats(40f), LatticeDepth.PerPoint(floatArrayOf(-0.0f, 2f, -3f, 4f))),
					),
					Deformer.Rotation(
						id = DeformerId("R1"),
						name = "Rotation",
						parent = DeformerId("W1"),
						partId = PartId("Head"),
						baseAngle = 15f,
						geometryGrid = KeyformGrid(axes.take(1), (0 until 3).map { keyIndex -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(0.5f, -0.0f, keyIndex * 15f, 1f + keyIndex)) }),
						channelGrids =
							ChannelGrids(
								linkedMapOf(
									FormChannel.FLIP_X to track(listOf(ChannelValue.Flag(false), ChannelValue.Flag(true), ChannelValue.Flag(false))),
									FormChannel.FLIP_Y to track(listOf(ChannelValue.Flag(true), ChannelValue.Flag(true), ChannelValue.Flag(false))),
								),
							),
						blendShapes = listOf(BlendShapeBinding(ParameterId("P1"), floatArrayOf(0f, 1f), 0, listOf(null, RotationForm(1f, 2f, 45f, 0.5f, flipX = true, flipY = false, opacity = 0.5f)), limits)),
					),
				),
			drawables =
				listOf(
					Drawable(
						id = DrawableId("D0"),
						name = "Eye",
						parentDeformerId = DeformerId("R1"),
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh(quad.positions, quad.localPositions, quad.uvs, quad.indices, defaultPositions = quadFloats(50f)),
						geometryGrid = KeyformGrid(axes, denseCells),
						channelGrids = colorTracks,
						blendShapes = listOf(BlendShapeBinding(ParameterId("P1"), floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(quadFloats(9f), 510f, 0.5f, ColorRgb(0.9f, 0.9f, 0.9f), ColorRgb(0.1f, 0f, 0f))), limits)),
						// Three influences: keyed on a sparse grid, unkeyed with a weight of 0 and a negative zero, and empty.
						skin =
							SkinBinding(
								listOf(
									SkinInfluence(
										deformerId = DeformerId("W1"),
										vertices = intArrayOf(0, 2, 3),
										weights = floatArrayOf(1f, 0.5f, 0.25f),
										restPositions = floatArrayOf(0.25f, 0.5f, -0.0f, 0.75f, 1f, 0.125f),
										offsetGrid = KeyformGrid(axes, denseCells.filterIndexed { cellIndex, _ -> cellIndex != 2 }.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(cell.form.positionDeltas.copyOf(6))) }),
									),
									SkinInfluence(DeformerId("Bone2"), intArrayOf(1, 2), floatArrayOf(0f, -0.0f), floatArrayOf(3f, 4f, 5f, 6f)),
									SkinInfluence(DeformerId("Bone3"), IntArray(0), FloatArray(0), FloatArray(0)),
								),
							),
					),
					Drawable(
						id = DrawableId("D1"),
						name = "Brow",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(quad.positions.copyOf(), quad.uvs.copyOf(), quad.indices.copyOf()),
						// A sparse grid with one of the six cells missing while the others keep their order.
						geometryGrid = KeyformGrid(axes, denseCells.filterIndexed { cellIndex, _ -> cellIndex != 4 }.reversed()),
					),
				),
			rootChildren = listOf(OrgChild.Part(PartId("Head"))),
			rootPartId = null,
			glues =
				listOf(
					Glue(
						meshA = DrawableId("D0"),
						meshB = DrawableId("D1"),
						pairs = listOf(GluePair(0, 3, 0.5f, 0.25f), GluePair(1, 2, 1f, -0.0f)),
						channelGrids = ChannelGrids(linkedMapOf(FormChannel.GLUE_INTENSITY to track(listOf(ChannelValue.Scalar(0f), ChannelValue.Scalar(1f), ChannelValue.Scalar(0.5f))))),
						intensity = 0.75f,
						id = "Glue__D0__D1",
					),
				),
		).withDerivedRenderRoot()
	}

	/**
	 * Every geometry field survives a save bit for bit.
	 */
	@Test
	fun everyGeometryFieldRoundTripsExactly() {
		val model = geometryModel()
		val differences = puppetStructureDifferences(model, roundTrip(model))
		assertTrue(differences.isEmpty(), differences.take(20).toString())
	}

	/**
	 * The comparer does see a single flipped bit deep inside a delta buffer.
	 */
	@Test
	fun comparerSeesADeltaBit() {
		val model = geometryModel()
		val drawable = model.drawables.first()
		val grid = drawable.geometryGrid!!
		val flipped = grid.cells.first().form.positionDeltas.copyOf().also { deltas -> deltas[5] = Float.fromBits(deltas[5].toRawBits() xor 1) }
		val changedGrid = KeyformGrid(grid.axes, listOf(KeyformCell(grid.cells.first().coordinate, MeshDeltaForm(flipped))) + grid.cells.drop(1))
		val changed = model.copy(drawables = listOf(drawable.copy(geometryGrid = changedGrid)) + model.drawables.drop(1))
		assertEquals(listOf("drawables[0].geometry.cells[0].positionDeltas[5]"), puppetStructureDifferences(model, changed).map { difference -> difference.substringBefore(':') })
	}

	/** Skins round-trip bit-for-bit; null skins omit the key, while empty skins and empty influences are preserved. */
	@Test
	fun aSkinRoundTripsAndNoSkinWritesNone() {
		val model = geometryModel()
		val skinned = model.drawables.first()
		val skin = assertNotNull(skinned.skin)
		val written = UmaPuppetExport.puppetOf(model).drawables!!
		val reopened = roundTrip(model)

		assertTrue(puppetStructureDifferences(model, reopened).isEmpty(), puppetStructureDifferences(model, reopened).take(5).toString())
		assertEquals(3, assertNotNull(written[0].skin).influences.size)
		assertNull(written[1].skin, "a drawable with no skin writes no key")
		assertNull(reopened.drawables[1].skin)
		assertNull(assertNotNull(reopened.drawables[0].skin).influences[1].offsetGrid, "an unkeyed influence reads back unkeyed")

		/**
		 * The paths the comparer reports for the model with its first drawable's skin replaced.
		 *
		 * @param SkinBinding? changed The replacement skin.
		 * @return List<String> The paths that differ.
		 */
		fun differingPaths(changed: SkinBinding?): List<String> =
			puppetStructureDifferences(model, model.copy(drawables = listOf(skinned.copy(skin = changed)) + model.drawables.drop(1))).map { difference -> difference.substringBefore(':') }

		val first = skin.influences.first()
		val flippedWeight = first.weights.copyOf().also { weights -> weights[1] = Float.fromBits(weights[1].toRawBits() xor 1) }
		val flippedRest = first.restPositions.copyOf().also { rests -> rests[2] = 0f }
		val movedMember = first.vertices.copyOf().also { vertices -> vertices[1] = 1 }

		assertEquals(listOf("drawables[0].skin.influences[0].weights[1]"), differingPaths(SkinBinding(listOf(first.copy(weights = flippedWeight)) + skin.influences.drop(1))))
		assertEquals(listOf("drawables[0].skin.influences[0].restPositions[2]"), differingPaths(SkinBinding(listOf(first.copy(restPositions = flippedRest)) + skin.influences.drop(1))), "a negative zero is not a zero")
		assertEquals(listOf("drawables[0].skin.influences[0].vertices"), differingPaths(SkinBinding(listOf(first.copy(vertices = movedMember)) + skin.influences.drop(1))))
		assertEquals(listOf("drawables[0].skin.influences[0].deformerId"), differingPaths(SkinBinding(listOf(first.copy(deformerId = DeformerId("R1"))) + skin.influences.drop(1))))
		assertTrue(differingPaths(SkinBinding(listOf(first.copy(offsetGrid = null)) + skin.influences.drop(1))).single().startsWith("drawables[0].skin.influences[0].offsets"), "a dropped offset grid")
		assertEquals(listOf("drawables[0].skin"), differingPaths(null))
		assertTrue(differingPaths(SkinBinding(skin.influences.dropLast(1))).single().startsWith("drawables[0].skin.influences"), "a dropped influence")

		val empty = model.copy(drawables = listOf(skinned.copy(skin = SkinBinding(emptyList()))) + model.drawables.drop(1))

		assertEquals(emptyList(), assertNotNull(roundTrip(empty).drawables[0].skin).influences, "a skin with no influences reads back as one, not as none")

		val memberless = SkinBinding(listOf(SkinInfluence(first.deformerId, IntArray(0), FloatArray(0), FloatArray(0))))
		val reopenedGroup = assertNotNull(roundTrip(model.copy(drawables = listOf(skinned.copy(skin = memberless)) + model.drawables.drop(1))).drawables[0].skin).influences.single()

		assertEquals(first.deformerId, reopenedGroup.deformerId, "an influence with no member survives a save")
		assertEquals(0, reopenedGroup.memberCount)
		assertEquals(0, reopenedGroup.weights.size + reopenedGroup.restPositions.size)
	}

	/** Loose edges round-trip; empty loose-edge arrays omit the key and triangle sides are stripped on read. */
	@Test
	fun looseEdgesRoundTripAndAMeshWithoutWritesNone() {
		val base = geometryModel()
		val withLine = DrawableMesh.withLocalEqualToCanvas(FloatArray(12) { component -> component.toFloat() }, FloatArray(12), intArrayOf(0, 1, 2, 0, 2, 3), intArrayOf(2, 4, 4, 5))

		/** The model with the unskinned drawable's mesh replaced. */
		fun withMesh(mesh: DrawableMesh): PuppetModel = base.copy(drawables = base.drawables.map { drawable -> if (drawable.id == DrawableId("D1")) drawable.copy(mesh = mesh, geometryGrid = null) else drawable })

		val model = withMesh(withLine)
		val written = UmaPuppetExport.puppetOf(model).drawables!!

		assertTrue(puppetStructureDifferences(model, roundTrip(model)).isEmpty(), puppetStructureDifferences(model, roundTrip(model)).take(5).toString())
		assertContentEquals(intArrayOf(2, 4, 4, 5), written[1].mesh!!.looseEdges)
		assertNull(written[0].mesh!!.looseEdges, "a mesh with no loose edge writes no key")
		assertEquals(listOf("drawables[1].mesh.looseEdges"), puppetStructureDifferences(model, withMesh(DrawableMesh(withLine.positions, withLine.localPositions, withLine.uvs, withLine.indices, intArrayOf(2, 4)))).map { difference -> difference.substringBefore(':') }, "the comparer sees them")

		val unclean = withMesh(DrawableMesh(withLine.positions, withLine.localPositions, withLine.uvs, withLine.indices, intArrayOf(2, 0, 5, 4, 4, 5)))

		assertContentEquals(intArrayOf(4, 5), roundTrip(unclean).drawables[1].mesh!!.looseEdges)
	}

	/** A mesh at its default form writes none and reads back with one array for the two, and a file that stores no default form gets them from its rest shape. */
	@Test
	fun defaultFormsRoundTripAndAFileWithoutThemGetsThem() {
		val model = geometryModel()
		val written = UmaPuppetExport.puppetOf(model)
		val reopened = roundTrip(model)
		val untouched = reopened.drawables[1].mesh!!

		assertContentEquals(quadFloats(50f), written.drawables!![0].mesh!!.defaultPositions)
		assertNull(written.drawables!![1].mesh!!.defaultPositions, "a mesh at its default form writes no key")
		assertSame(untouched.localPositions, untouched.defaultPositions)
		assertContentEquals(quadFloats(40f), assertNotNull((reopened.deformers.first() as Deformer.Warp).defaultLattice).controlPoints)

		val withoutKeys =
			written.copy(
				deformers = written.deformers!!.map { deformer -> deformer.copy(defaultLattice = null) },
				drawables = written.drawables!!.map { drawable -> drawable.copy(mesh = drawable.mesh!!.let { mesh -> UmaMesh(mesh.canvasPositions, mesh.localPositions, mesh.uvs, mesh.indices, mesh.looseEdges) }) },
			)
		val derived = UmaPuppetImport.modelOf(withoutKeys)
		val derivedMesh = derived.drawables[0].mesh!!

		assertContentEquals(quadFloats(10f), assertNotNull((derived.deformers.first() as Deformer.Warp).defaultLattice).controlPoints, "the lattice keyed at the default pose")
		assertSame(derivedMesh.localPositions, derivedMesh.defaultPositions)
	}

	/** Warp cell depths round-trip bit-for-bit; flat and all-zero depths omit the key and read back as [LatticeDepth.Flat]. */
	@Test
	fun aLatticesDepthRoundTripsAndAFlatOneWritesNone() {
		val base = geometryModel()
		val warp = base.deformers.first { deformer -> deformer is Deformer.Warp } as Deformer.Warp
		val grid = warp.geometryGrid!!
		val deep = LatticeDepth.PerPoint(floatArrayOf(0f, 12.5f, -3f, 40f))
		val depthByCell = listOf(deep, LatticeDepth.PerPoint(FloatArray(4)), LatticeDepth.Flat)
		val shaped = KeyformGrid(grid.axes, grid.cells.mapIndexed { cellIndex, cell -> KeyformCell(cell.coordinate, WarpLatticeForm(cell.form.controlPoints, depthByCell[cellIndex])) })
		val model = base.copy(deformers = base.deformers.map { deformer -> if (deformer.id == warp.id) warp.copy(geometryGrid = shaped) else deformer })
		val written = UmaPuppetExport.puppetOf(model).deformers!!.first { deformer -> deformer.id == warp.id.raw }.geometry!!.cells
		val reopened = roundTrip(model)
		val reopenedCells = (reopened.deformers.first { deformer -> deformer.id == warp.id } as Deformer.Warp).geometryGrid!!.cells

		assertContentEquals(deep.values, written[0].depth)
		assertNull(written[1].depth, "an all-zero depth writes no key")
		assertNull(written[2].depth, "a flat lattice writes no key")
		assertTrue(puppetStructureDifferences(model, reopened).isEmpty(), puppetStructureDifferences(model, reopened).take(5).toString())
		assertContentEquals(deep.values, assertIs<LatticeDepth.PerPoint>(reopenedCells[0].form.depth).values)
		assertSame(LatticeDepth.Flat, reopenedCells[1].form.depth)
		assertSame(LatticeDepth.Flat, reopenedCells[2].form.depth)
	}

	/**
	 * A buffer carries any float bit for bit, a NaN payload included; the same value inline refuses the save.
	 */
	@Test
	fun bufferCarriesNaNWhileInlineRefuses() {
		val base = geometryModel()
		val payloadNaN = Float.fromBits(0x7FC00001)
		val withNaN = base.copy(drawables = base.drawables.map { drawable -> if (drawable.id == DrawableId("D1")) drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(payloadNaN, 0f, 10f, 0f, 10f, 10f, 0f, 10f), drawable.mesh!!.uvs, drawable.mesh!!.indices)) else drawable })
		val reopened = roundTrip(withNaN)
		assertEquals(payloadNaN.toRawBits(), reopened.drawables.first { drawable -> drawable.id == DrawableId("D1") }.mesh!!.positions[0].toRawBits(), "the payload survives")

		val inlineNaN = base.copy(parameters = base.parameters, parts = base.parts, deformers = base.deformers.map { deformer -> if (deformer is Deformer.Rotation) deformer.copy(geometryGrid = KeyformGrid(deformer.geometryGrid!!.axes, listOf(KeyformCell(intArrayOf(0), RotationPivotForm(Float.NaN, 0f, 0f, 1f))))) else deformer })
		val failure = assertFailsWith<UmaWriteException> { UmaPuppetExport.puppetOf(inlineNaN) }
		assertTrue(failure.message.orEmpty().contains("deformers[R1].geometry.cells[0].originX"), "the failure names the value: ${failure.message}")
	}
}