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
 * over bones that share no vertex, whose segments are joined by one copy at no weight; and a blend shape that fades a
 * skinned drawable, which every segment carries (docs/format/CMO3.md §6, "Skins: The Lowering").  The runtime has to
 * load each bake, and pose and show it as our eval poses and shows the skin.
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

	/** The mesh on the 64 px canvas: a triangle about each bone's pivot. */
	private val canvas = floatArrayOf(8f, 24f, 24f, 24f, 16f, 40f, 40f, 24f, 56f, 24f, 48f, 40f)

	/**
	 * A bone under no deformer that turns thirty degrees each way on the swing parameter.
	 *
	 * @param DeformerId id     The bone.
	 * @param Float      pivotX Its pivot's x on the canvas.
	 * @param Float      turn   The angle it has at the parameter's high end; the opposite at its low end.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, pivotX: Float, turn: Float): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = null,
			partId = partId,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(swing, floatArrayOf(-1f, 0f, 1f))), listOf(-turn, 0f, turn).mapIndexed { keyIndex, angle -> KeyformCell(intArrayOf(keyIndex), RotationPivotForm(pivotX, 32f, angle, 1f)) }),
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
	 * @return Int The vertices compared.
	 */
	private fun assertPosesAsTheSkinDoes(session: PuppetModel, label: String): Int {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val bake = bakeOf(session, label)
		val lowered = lowerSkins(session)
		val chain = lowered.chains.single()
		val evaluator = CpuDeformationEvaluator()
		var compared = 0

		for (value in listOf(0f, -1f, -0.5f, 0.5f, 1f)) {
			val dump = runOracleDump(dumpModel, coreLib, bake, mapOf(swing.raw to value), withPositions = true)
			val ours = assertNotNull(evaluator.evaluate(session, mapOf(swing to value)).worldPositions[drawableId], "our eval shows the skinned drawable")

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