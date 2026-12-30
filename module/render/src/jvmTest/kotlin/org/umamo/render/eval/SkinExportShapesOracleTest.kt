package org.umamo.render.eval

import org.umamo.format.moc3.Moc3
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.skinning.lowerSkins
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Differential validation, against the runtime, of the shapes the MOC3 export writes a skin as that no corpus file
 * holds: a skin one bone carries whole, whose segment is glued to three points its parent holds at no weight; a skin
 * over bones that share no vertex, whose segments are joined by one copy at no weight; a skin over two islands that no
 * glue joins, every vertex being under two bones already; a skin three bones meet in, with the drawable's keyed shape on
 * each; a skin whose turning parent keeps some of its vertices and shares others with the bones nested under it; and a
 * blend shape that fades a skinned drawable, which every segment carries (docs/format/CMO3.md §6, "Skins: The
 * Lowering").  The runtime has to load each bake, and pose and show it as our eval poses and shows the skin.
 *
 * The rig is two triangles in one mesh under no deformer, beside two bones that swing opposite ways on one parameter.
 *
 * Gated on `relive.dumpModel` and `relive.coreLib`.
 */
class SkinExportShapesOracleTest {
	private val outputDirectory = File("build/lowered-skin")
	private val drawableId = DrawableId("ArtMesh1")
	private val partId = PartId("Body")
	private val left = DeformerId("Left")
	private val right = DeformerId("Right")
	private val swing = ParameterId("ParamSwing")
	private val fade = ParameterId("ParamFade")
	private val wave = ParameterId("ParamWave")

	/** Builds the mesh on the 64 px canvas with a triangle about each bone's pivot. */
	private val canvas = floatArrayOf(8f, 24f, 24f, 24f, 16f, 40f, 40f, 24f, 56f, 24f, 48f, 40f)

	/**
	 * A bone under no deformer that turns as far one way as the other on the swing parameter.
	 *
	 * @param DeformerId id     The bone.
	 * @param Float      pivotX Its pivot's x on the canvas.
	 * @param Float      turn   The angle it has at the parameter's high end; the opposite at its low end.
	 * @param Float      pivotY Its pivot's y on the canvas.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, pivotX: Float, turn: Float, pivotY: Float = 32f): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = null,
			partId = partId,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(swing, floatArrayOf(-1f, 0f, 1f))), listOf(-turn, 0f, turn).mapIndexed { keyIndex, angle -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(pivotX, pivotY, angle, 1f)) }),
			length = 8f,
		)

	/**
	 * A bone's hold on some of the mesh's vertices, each whole, resting where the canvas has it.
	 *
	 * @param DeformerId id       The bone.
	 * @param Float      pivotX   The bone's pivot's x on the canvas.
	 * @param IntArray   vertices The vertices.
	 * @return SkinInfluence The influence.
	 */
	private fun whole(id: DeformerId, pivotX: Float, vertices: IntArray): SkinInfluence =
		SkinInfluence(id, vertices, FloatArray(vertices.size) { 1f }, FloatArray(vertices.size * 2) { componentIndex -> canvas[vertices[componentIndex / 2] * 2 + componentIndex % 2] - if (componentIndex % 2 == 0) pivotX else 32f })

	/**
	 * The rig with a skin on its one drawable.
	 *
	 * @param SkinBinding                       skin        The skin.
	 * @param List<BlendShapeBinding<MeshForm>> blendShapes The drawable's blend shapes.
	 * @return PuppetModel The rig.
	 */
	private fun puppet(skin: SkinBinding, blendShapes: List<BlendShapeBinding<MeshForm>> = emptyList()): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(swing, "Swing", -1f, 1f, 0f), Parameter(fade, "Fade", 0f, 1f, 0f, ParameterKind.BLEND_SHAPE)),
			parts = listOf(Part(id = partId, name = "Body", children = listOf(OrgChild.Drawable(drawableId)))),
			deformers = listOf(bone(left, 16f, 30f), bone(right, 48f, -30f)),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "Wings",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						texturePage = 0,
						mesh = DrawableMesh.withLocalEqualToCanvas(canvas.copyOf(), FloatArray(canvas.size) { componentIndex -> canvas[componentIndex] / 64f }, intArrayOf(0, 1, 2, 3, 4, 5)),
						geometryGrid = null,
						blendShapes = blendShapes,
						skin = skin,
					),
				),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 64f,
			canvasHeight = 64f,
			worldOriginX = 32f,
			worldOriginZ = -32f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	/**
	 * A rig written to a bake, kept under the build directory for the runtime to load.
	 *
	 * @param PuppetModel session The rig.
	 * @param String      label   The bake's file name, without its extension.
	 * @return File The bake.
	 */
	private fun bakeOf(session: PuppetModel, label: String): File {
		outputDirectory.mkdirs()

		return File(outputDirectory, "$label.moc3").apply { writeBytes(Moc3.write(Moc3Export.toMocDocument(session).document)) }
	}

	/**
	 * Holds every segment a skin is written as to where our eval puts the skin's vertices, at the default pose and
	 * through the swing, and says how many vertices of meshes that draw were compared.
	 *
	 * @param PuppetModel session The rig.
	 * @param String      label   The bake's file name, without its extension.
	 * @param List<Float> waves   The values the wave parameter takes, each through the whole swing; none to leave it be.
	 * @return Int The vertices compared.
	 */
	private fun assertPosesAsTheSkinDoes(session: PuppetModel, label: String, waves: List<Float> = emptyList()): Int {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val bake = bakeOf(session, label)
		val lowered = lowerSkins(session)
		val chain = lowered.chains.single()
		val evaluator = CpuDeformationEvaluator()
		var compared = 0

		val swings = listOf(0f, -1f, -0.5f, 0.5f, 1f).map { value -> mapOf(swing to value) }
		val poses = if (waves.isEmpty()) swings else waves.flatMap { value -> swings.map { pose -> pose + (wave to value) } }

		for (pose in poses) {
			val value = pose.values
			val dump = runOracleDump(dumpModel, coreLib, bake, pose.mapKeys { (parameterId, _) -> parameterId.raw }, withPositions = true)
			val ours = assertNotNull(evaluator.evaluate(session, pose).worldPositions[drawableId], "our eval shows the skinned drawable")

			for ((segmentIndex, segmentId) in chain.segmentIds.withIndex()) {
				val theirs = assertNotNull(oracleCanvasPositions(dump, segmentId.raw), "$label at $value: the runtime shows ${segmentId.raw}")
				val vertices = chain.segmentVertices[segmentIndex]
				val draws = assertNotNull(lowered.puppet.drawables.single { drawable -> drawable.id == segmentId }.mesh).indices.isNotEmpty()

				assertEquals(vertices.size * 2, theirs.size, "$label: ${segmentId.raw} has the cut's vertices")

				for ((place, vertexIndex) in vertices.withIndex()) {
					val distance = maxOf(abs(ours[vertexIndex * 2] - theirs[place * 2]), abs(ours[vertexIndex * 2 + 1] - theirs[place * 2 + 1]))

					assertTrue(distance <= CLOSE_PIXELS, "$label at $value: vertex $vertexIndex of ${segmentId.raw} sits $distance px from where the skin puts it")

					if (draws) {
						compared++
					}
				}
			}
		}

		return compared
	}

	/** One bone carries the whole mesh.  The parent's three points are welded onto the bone's copies and move nothing. */
	@Test
	fun aSkinOneBoneCarriesWholePosesAsTheSkinDoes() {
		val session = puppet(SkinBinding(listOf(whole(left, 16f, intArrayOf(0, 1, 2, 3, 4, 5)))))
		val segments = lowerSkins(session).let { lowered -> lowered.chains.single().segmentIds.map { segmentId -> lowered.puppet.drawables.single { drawable -> drawable.id == segmentId } } }

		assertEquals(listOf(3 to 0, 6 to 6), segments.map { segment -> assertNotNull(segment.mesh).let { mesh -> mesh.vertexCount to mesh.indices.size } }, "three points under the parent, and the mesh under the bone")
		assertEquals(30, assertPosesAsTheSkinDoes(session, "one-bone"), "the bone's six vertices at five poses")
	}

	/** Each bone carries one triangle whole, and the copy that joins their segments moves neither. */
	@Test
	fun bonesThatShareNoVertexPoseAsTheSkinDoes() {
		val session = puppet(SkinBinding(listOf(whole(left, 16f, intArrayOf(0, 1, 2)), whole(right, 48f, intArrayOf(3, 4, 5)))))
		val segments = lowerSkins(session).let { lowered -> lowered.chains.single().segmentIds.map { segmentId -> lowered.puppet.drawables.single { drawable -> drawable.id == segmentId } } }

		assertEquals(listOf(3 to 3, 4 to 3), segments.map { segment -> assertNotNull(segment.mesh).let { mesh -> mesh.vertexCount to mesh.indices.size } }, "the second bone's segment holds one more point")
		assertEquals(35, assertPosesAsTheSkinDoes(session, "bones-apart"), "seven vertices at five poses")
	}

	/**
	 * Each triangle is an island of its own, blended throughout between two bones the other has none of.  Every vertex is
	 * in two segments already, so no copy can join the islands and the file holds them as two groups of meshes.
	 */
	@Test
	fun islandsNoGlueJoinsPoseAsTheSkinDoes() {
		val leftTip = DeformerId("LeftTip")
		val rightTip = DeformerId("RightTip")
		val leftIsland = intArrayOf(0, 1, 2)
		val rightIsland = intArrayOf(3, 4, 5)
		val halves = floatArrayOf(0.5f, 0.25f, 0.75f)
		val rest = floatArrayOf(0.5f, 0.75f, 0.25f)
		val base =
			puppet(
				SkinBinding(
					listOf(
						whole(left, 16f, leftIsland).copy(weights = halves),
						whole(leftTip, 24f, leftIsland).copy(weights = rest),
						whole(right, 48f, rightIsland).copy(weights = halves),
						whole(rightTip, 40f, rightIsland).copy(weights = rest),
					),
				),
			)
		val session = base.copy(deformers = base.deformers + listOf(bone(leftTip, 24f, -20f), bone(rightTip, 40f, 15f)))
		val lowered = lowerSkins(session)

		assertEquals(emptyList(), lowered.limitedDrawableIds, "a file holds the skin exactly")
		assertEquals(listOf(3, 3, 3, 3), lowered.chains.single().segmentVertices.map { vertices -> vertices.size }, "no segment holds a copy")
		assertEquals(2, lowered.puppet.glues.size, "and no glue runs between the islands")
		assertTrue(assertPosesAsTheSkinDoes(session, "islands") > 0)
	}

	/**
	 * A fan three bones meet in, one of its triangles with a corner under each.  A segment draws that triangle over copies
	 * at weight 0 of the corners the other two carry.  Every bone's group holds the fan's own keyed wave.
	 */
	@Test
	fun aJointThreeBonesMeetInPosesAsTheSkinDoes() {
		val top = DeformerId("Top")
		// The middle, then the six points around it.
		val fan = floatArrayOf(32f, 32f, 16f, 40f, 20f, 20f, 32f, 12f, 44f, 20f, 48f, 40f, 32f, 48f)
		val pivots = mapOf(left to 16f, right to 48f, top to 32f)
		val keys = floatArrayOf(-1f, 0f, 1f)

		/**
		 * Applies a wave over some of the fan's vertices, shifting higher vertices further sideways.
		 *
		 * @param IntArray vertices The vertices.
		 * @return KeyformGrid<MeshDeltaForm> The keyed offsets.
		 */
		fun waveOver(vertices: IntArray): KeyformGrid<MeshDeltaForm> =
			KeyformGrid(
				listOf(KeyformAxis(wave, keys)),
				keys.mapIndexed { keyIndex, key -> KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(vertices.size * 2) { componentIndex -> if (componentIndex % 2 == 0) key * (48f - fan[vertices[componentIndex / 2] * 2 + 1]) * 0.25f else 0f })) },
			)

		/**
		 * One bone's group.
		 *
		 * @param DeformerId id       The bone.
		 * @param IntArray   vertices Its members.
		 * @param FloatArray weights  Their weights.
		 * @return SkinInfluence The group.
		 */
		fun group(id: DeformerId, vertices: IntArray, weights: FloatArray): SkinInfluence =
			SkinInfluence(id, vertices, weights, FloatArray(vertices.size * 2) { componentIndex -> fan[vertices[componentIndex / 2] * 2 + componentIndex % 2] - if (componentIndex % 2 == 0) pivots.getValue(id) else 32f }, waveOver(vertices))

		val base =
			puppet(
				SkinBinding(
					listOf(
						group(left, intArrayOf(1, 2, 6), floatArrayOf(1f, 0.5f, 1f)),
						group(right, intArrayOf(4, 5), floatArrayOf(0.6f, 1f)),
						group(top, intArrayOf(0, 2, 3, 4), floatArrayOf(1f, 0.5f, 1f, 0.4f)),
					),
				),
			)
		val session =
			base.copy(
				parameters = base.parameters + Parameter(wave, "Wave", -1f, 1f, 0f),
				deformers = base.deformers + bone(top, pivots.getValue(top), 20f),
				drawables =
					base.drawables.map { drawable ->
						drawable.copy(
							mesh = DrawableMesh.withLocalEqualToCanvas(fan, FloatArray(fan.size) { componentIndex -> fan[componentIndex] / 64f }, intArrayOf(0, 1, 2, 0, 2, 3, 0, 3, 4, 0, 4, 5, 0, 5, 6, 0, 6, 1)),
							geometryGrid = waveOver(IntArray(fan.size / 2) { vertexIndex -> vertexIndex }),
						)
					},
			)
		val lowered = lowerSkins(session)
		val evaluator = CpuDeformationEvaluator()
		val still = assertNotNull(evaluator.evaluate(session, mapOf(swing to 0.5f)).worldPositions[drawableId])
		val waved = assertNotNull(evaluator.evaluate(session, mapOf(swing to 0.5f, wave to 1f)).worldPositions[drawableId])

		assertEquals(emptyList(), lowered.limitedDrawableIds, "a file holds the skin exactly")
		assertEquals(3, lowered.chains.single().segmentIds.size, "a segment under each bone")
		assertTrue(lowered.chains.single().segmentVertices.sumOf { vertices -> vertices.size } > 9, "with corners at weight 0 beside the nine members")
		assertTrue((0 until fan.size / 2).count { vertexIndex -> abs(waved[vertexIndex * 2] - still[vertexIndex * 2]) > 0.5f } >= 6, "the wave plays on top of the swing")
		assertTrue(assertPosesAsTheSkinDoes(session, "joint", waves = listOf(0f, -1f, 0.4f, 1f)) > 0)
	}

	/**
	 * A strip weighted by hand along three nested bones.  The trunk is the drawable's own parent, turned at rest and
	 * swinging with the others: it keeps the strip's foot whole and half of the vertex above it, and the two bones share
	 * the vertices between them.
	 */
	@Test
	fun aSkinItsParentKeepsAShareOfPosesAsTheSkinDoes() {
		val trunk = DeformerId("Trunk")
		// Each bone's pivot in the space of the one above it, the trunk's on the canvas.
		val bones =
			listOf(
				bone(trunk, 32f, 10f).copy(baseAngle = 25f),
				bone(left, 0f, 30f, pivotY = -12f).copy(parent = trunk),
				bone(right, 2f, -20f, pivotY = -10f).copy(parent = left),
			)
		val base = puppet(SkinBinding(emptyList()))
		val rig = base.copy(deformers = bones, drawables = base.drawables.map { drawable -> drawable.copy(skin = null) })
		// A strip from the trunk's pivot up, two vertices to a row.
		val strip = floatArrayOf(28f, 36f, 36f, 36f, 28f, 26f, 36f, 26f, 28f, 16f, 36f, 16f, 28f, 6f, 36f, 6f)
		val world = FloatArray(strip.size) { componentIndex -> if (componentIndex % 2 == 0) strip[componentIndex] else -strip[componentIndex] }

		/**
		 * Where some of the strip's vertices rest in a bone's space.
		 *
		 * @param DeformerId boneId   The bone.
		 * @param IntArray   vertices The vertices.
		 * @return FloatArray Their rest positions, x then y.
		 */
		fun restsIn(boneId: DeformerId, vertices: IntArray): FloatArray {
			val rests = assertNotNull(parentSpaceAt(rig, boneId)).worldToLocal(world, world, (0 until strip.size / 2).toSet())

			return FloatArray(vertices.size * 2) { componentIndex -> rests[vertices[componentIndex / 2] * 2 + componentIndex % 2] }
		}

		val leftVertices = intArrayOf(2, 3, 4, 5)
		val rightVertices = intArrayOf(4, 5, 6, 7)
		val skin =
			SkinBinding(
				listOf(
					SkinInfluence(left, leftVertices, floatArrayOf(0.5f, 0.75f, 0.6f, 0.25f), restsIn(left, leftVertices)),
					SkinInfluence(right, rightVertices, floatArrayOf(0.4f, 0.75f, 1f, 1f), restsIn(right, rightVertices)),
				),
			)
		val session =
			rig.copy(
				drawables =
					rig.drawables.map { drawable ->
						drawable.copy(
							parentDeformerId = trunk,
							mesh = DrawableMesh(strip, restsIn(trunk, IntArray(strip.size / 2) { vertexIndex -> vertexIndex }), FloatArray(strip.size) { componentIndex -> strip[componentIndex] / 64f }, intArrayOf(0, 1, 2, 1, 3, 2, 2, 3, 4, 3, 5, 4, 4, 5, 6, 5, 7, 6)),
							skin = skin,
						)
					},
			)
		val lowered = lowerSkins(session)
		val segments = lowered.chains.single().segmentIds.map { segmentId -> lowered.puppet.drawables.single { drawable -> drawable.id == segmentId } }
		val restDrawn = assertNotNull(CpuDeformationEvaluator().evaluate(session, emptyMap()).worldPositions[drawableId])
		val swungDrawn = assertNotNull(CpuDeformationEvaluator().evaluate(session, mapOf(swing to 1f)).worldPositions[drawableId])

		assertEquals(emptyList(), lowered.limitedDrawableIds, "a file holds the skin exactly")
		assertEquals(listOf<DeformerId?>(trunk, left, right), segments.map { segment -> segment.parentDeformerId }, "the trunk's share, and each bone's")
		assertTrue(world.indices.all { componentIndex -> abs(restDrawn[componentIndex] - world[componentIndex]) <= CLOSE_PIXELS }, "at rest the strip stands where the canvas has it")
		assertTrue((0 until strip.size / 2).all { vertexIndex -> maxOf(abs(swungDrawn[vertexIndex * 2] - restDrawn[vertexIndex * 2]), abs(swungDrawn[vertexIndex * 2 + 1] - restDrawn[vertexIndex * 2 + 1])) > 0.5f }, "and the swing moves every vertex of it")
		assertTrue(assertPosesAsTheSkinDoes(session, "parents-share") > 0)
	}

	/** A blend shape that fades the drawable fades every mesh the runtime draws of it, by as much as the skin fades. */
	@Test
	fun aFadeOnASkinnedDrawableFadesEverySegment() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val fades = listOf(BlendShapeBinding(fade, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(canvas.size), opacity = 0f))))
		// The left bone carries its triangle whole and the parent keeps the other.
		val session = puppet(SkinBinding(listOf(whole(left, 16f, intArrayOf(0, 1, 2)))), fades)
		val bake = bakeOf(session, "faded")
		val chain = lowerSkins(session).chains.single()

		assertEquals(2, chain.segmentIds.size, "the parent's segment and the bone's")

		for ((value, opacity) in listOf(0f to 1f, 0.5f to 0.5f, 1f to 0f)) {
			val dump = runOracleDump(dumpModel, coreLib, bake, mapOf(fade.raw to value, swing.raw to 0.5f), withPositions = true)

			for (segmentId in chain.segmentIds) {
				assertEquals(opacity, assertNotNull(dump.entries[segmentId.raw], "the runtime holds ${segmentId.raw}").opacity, 1e-4f, "${segmentId.raw} at fade $value")
			}
		}
	}

	private companion object {
		/** How far, in pixels, the runtime may put a vertex from where our eval puts it on a canvas of 64. */
		const val CLOSE_PIXELS = 0.005f
	}
}