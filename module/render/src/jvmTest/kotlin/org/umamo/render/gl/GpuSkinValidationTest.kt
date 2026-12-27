package org.umamo.render.gl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL30
import org.umamo.render.GridColors
import org.umamo.render.PuppetTextures
import org.umamo.render.ViewportCamera
import org.umamo.render.device.RenderTargetSpec
import org.umamo.render.device.TextureFormat
import org.umamo.render.eval.SKIN_RIG_CAGE_RESTS
import org.umamo.render.eval.SKIN_RIG_ELBOW
import org.umamo.render.eval.SKIN_RIG_ELBOW_RESTS
import org.umamo.render.eval.SKIN_RIG_SPINE_RESTS
import org.umamo.render.eval.SKIN_RIG_STRIP
import org.umamo.render.eval.applyCpuDeform
import org.umamo.render.eval.preparePose
import org.umamo.render.eval.skinRigDrawable
import org.umamo.render.eval.skinRigModel
import org.umamo.render.puppet.BONE_RIG_CAGE
import org.umamo.render.puppet.BONE_RIG_SPINE
import org.umamo.render.puppet.BONE_RIG_TURN
import org.umamo.render.puppet.ModelUpdateKind
import org.umamo.render.puppet.PuppetRenderer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Differential validation that a skinned mesh reaches the screen where the CPU oracle blends it: at each pose,
 * under a glue weld, after a base-mesh move, and after the mesh gains and loses its skin in session.
 *
 * [GpuDeformValidationTest] and [GpuGlueValidationTest] cover the two routes a mesh with no skin takes.  This
 * covers what is new for a skinned one: its region of the position store is written from the CPU, the store
 * draw reads that region at the mesh's own offset, the weld applies on top of the blend, and a pose, a push,
 * or a re-upload refreshes what the store holds.  A region left stale, a wrong offset, or a mesh still drawn
 * through its parent alone puts the strip somewhere else, since the probe's bones swing it far from its base.
 *
 * The assertion is against [applyCpuDeform], not a hardcoded pixel: the drawn art's bounding box must sit on
 * the box of the oracle's vertices within two pixels.  Bounded-pixel is the bar, per the geometry fidelity
 * tier - never bit-identical.
 */
class GpuSkinValidationTest {
	private val viewportSize = 400
	private val anchorId = DrawableId("skin_anchor")

	// A pure-black backdrop, so "art" is simply "not black" and no grid line can be mistaken for coverage.
	private val blackGrid = GridColors(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)

	/** A strip two bones carry whole lands on the blend at every pose, each pose refilling the store. */
	@Test
	fun aSkinnedStripFollowsTheCpuBlendAcrossPoses() {
		requireHeadlessGl("[gpu-skin]")
		val source = skinRigModel(listOf(wholeStrip()))
		val poses = listOf(-1f, -0.4f, 0.3f, 1f).map { turn -> mapOf(BONE_RIG_TURN to turn) }
		val expected = poses.map { pose -> cpuBox(source, pose) }
		val session = Session(source, expected)

		assertTrue(distance(expected.first(), expected.last()) > 20f, "probe sanity: the bones move the strip a long way between the first and last pose")

		for ((poseIndex, pose) in poses.withIndex()) {
			assertBoxMatches("turn ${pose.getValue(BONE_RIG_TURN)}", session.renderAt(pose), session.pixelBoxOf(expected[poseIndex]))
		}
	}

	/** A strip its parent partly holds lands on the blend of both, and follows a move of its base mesh at the kept pose. */
	@Test
	fun aStripItsParentPartlyHoldsFollowsABaseMeshMove() {
		requireHeadlessGl("[gpu-skin-parent]")
		val strip =
			skinRigDrawable(
				SKIN_RIG_STRIP,
				BONE_RIG_CAGE,
				SKIN_RIG_CAGE_RESTS.copyOf(),
				skin = SkinBinding(listOf(SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f), SKIN_RIG_SPINE_RESTS.copyOf(4)))),
			)
		val source = skinRigModel(listOf(strip))
		val mesh = strip.mesh!!
		// Vertices 2 and 3, which the parent holds whole, slide a quarter of the lattice.
		val movedPositions = mesh.localPositions.copyOf().also { positions -> positions[5] += 0.25f }.also { positions -> positions[7] += 0.25f }
		val edited = source.copy(drawables = listOf(strip.copy(mesh = DrawableMesh(mesh.positions, movedPositions, mesh.uvs, mesh.indices))))
		val pose = mapOf(BONE_RIG_TURN to 0.3f)
		val expectedBefore = cpuBox(source, pose)
		val expectedAfter = cpuBox(edited, pose)
		val session = Session(source, listOf(expectedBefore, expectedAfter))

		assertTrue(distance(expectedBefore, expectedAfter) > 8f, "probe sanity: the move shows on screen")
		assertBoxMatches("before the move", session.renderAt(pose), session.pixelBoxOf(expectedBefore))
		assertEquals(ModelUpdateKind.PositionsOnly, session.renderer.updateModel(edited), "a base-mesh move keeps the pose")
		assertBoxMatches("after the move, with no pose in between", session.render(), session.pixelBoxOf(expectedAfter))
	}

	/** A glue welds a skinned strip on top of its blend: the seam lands where the oracle welds it. */
	@Test
	fun aGluedSkinnedStripWeldsOnTopOfItsBlend() {
		requireHeadlessGl("[gpu-skin-glue]")
		val strip = wholeStrip()
		// The anchor carries NO indices: it draws nothing and exists only as a weld partner, far from the strip.
		val anchorQuad = skinRigDrawable(anchorId, BONE_RIG_CAGE, SKIN_RIG_CAGE_RESTS.copyOf())
		val anchorMesh = anchorQuad.mesh!!
		val anchor = anchorQuad.copy(mesh = DrawableMesh(anchorMesh.positions, anchorMesh.localPositions, anchorMesh.uvs, IntArray(0)))
		// weightA = 0 pins the anchor; weightB = 1 moves the strip's first edge fully onto the anchor's.  A whole
		// edge, so the dragged end keeps a width the rasterizer fills to its corners.
		val welded = skinRigModel(listOf(strip, anchor), listOf(Glue(anchorId, SKIN_RIG_STRIP, listOf(GluePair(0, 0, 0f, 1f), GluePair(1, 1, 0f, 1f)))))
		val unwelded = welded.copy(glues = emptyList())
		val pose = mapOf(BONE_RIG_TURN to 0.3f)
		val expected = cpuBox(welded, pose)
		val session = Session(welded, listOf(expected))

		assertTrue(distance(expected, cpuBox(unwelded, pose)) > 20f, "probe sanity: the weld drags the strip's edge a long way")
		assertBoxMatches("welded", session.renderAt(pose), session.pixelBoxOf(expected))
	}

	/** A strip that gains a skin in session moves onto the blend, and one that loses it moves back under its parent. */
	@Test
	fun gainingAndLosingASkinInSessionFollowsTheOracle() {
		requireHeadlessGl("[gpu-skin-gained]")
		val plain = skinRigDrawable(SKIN_RIG_STRIP, BONE_RIG_SPINE, SKIN_RIG_SPINE_RESTS.copyOf())
		val source = skinRigModel(listOf(plain))
		val skinned = source.copy(drawables = listOf(plain.copy(skin = twoBoneSkin())))
		val pose = mapOf(BONE_RIG_TURN to 1f)
		val expectedPlain = cpuBox(source, pose)
		val expectedSkinned = cpuBox(skinned, pose)
		val session = Session(source, listOf(expectedPlain, expectedSkinned))

		assertTrue(distance(expectedPlain, expectedSkinned) > 8f, "probe sanity: the skin moves the strip off where its parent alone puts it")
		assertBoxMatches("with no skin", session.renderAt(pose), session.pixelBoxOf(expectedPlain))
		session.renderer.updateModel(skinned)
		assertBoxMatches("after gaining the skin", session.renderAt(pose), session.pixelBoxOf(expectedSkinned))
		session.renderer.updateModel(source)
		assertBoxMatches("after losing it", session.renderAt(pose), session.pixelBoxOf(expectedPlain))
	}

	/**
	 * A skin weighting vertex 0 to the spine, vertex 3 to the elbow, and the two between to both, so the parent
	 * keeps no weight.
	 *
	 * @return SkinBinding A fresh binding.
	 */
	private fun twoBoneSkin(): SkinBinding =
		SkinBinding(
			listOf(
				SkinInfluence(BONE_RIG_SPINE, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.75f, 0.25f), SKIN_RIG_SPINE_RESTS.copyOf(6)),
				SkinInfluence(SKIN_RIG_ELBOW, intArrayOf(1, 2, 3), floatArrayOf(0.25f, 0.75f, 1f), SKIN_RIG_ELBOW_RESTS.copyOfRange(2, 8)),
			),
		)

	/**
	 * The strip with no parent and a base mesh far from where its bones put it, carried whole by the spine and
	 * the elbow.
	 *
	 * @return Drawable A fresh drawable.
	 */
	private fun wholeStrip(): Drawable = skinRigDrawable(SKIN_RIG_STRIP, null, FloatArray(8), skin = twoBoneSkin())

	/**
	 * The box of the strip's vertices in world space where the CPU oracle puts them, glue welds included.
	 *
	 * @param PuppetModel             source The model.
	 * @param Map<ParameterId, Float> pose   The pose.
	 * @return FloatArray minX, minY, maxX, maxY in the renderer's world space.
	 */
	private fun cpuBox(source: PuppetModel, pose: Map<ParameterId, Float>): FloatArray {
		val world = applyCpuDeform(source, preparePose(source, pose)).worldPositions[SKIN_RIG_STRIP] ?: error("the strip produced no geometry")
		val box = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)

		for (vertexIndex in 0 until world.size / 2) {
			box[0] = min(box[0], world[vertexIndex * 2])
			box[1] = min(box[1], world[vertexIndex * 2 + 1])
			box[2] = max(box[2], world[vertexIndex * 2])
			box[3] = max(box[3], world[vertexIndex * 2 + 1])
		}

		return box
	}

	/**
	 * How far two boxes sit apart: the largest gap between their matching edges, in world units.
	 *
	 * @param FloatArray first  One box.
	 * @param FloatArray second The other.
	 * @return Float The largest edge gap.
	 */
	private fun distance(first: FloatArray, second: FloatArray): Float = first.indices.maxOf { edgeIndex -> abs(first[edgeIndex] - second[edgeIndex]) }

	/**
	 * Asserts the drawn art's pixel box sits on the oracle's within two pixels on every edge.
	 *
	 * @param String     label    The stage, for the failure message.
	 * @param FloatArray actual   The drawn box in pixels: left, bottom, right, top, the far edges exclusive.
	 * @param FloatArray expected The oracle's box in pixels, the same way.
	 */
	private fun assertBoxMatches(label: String, actual: FloatArray, expected: FloatArray) {
		println("[gpu-skin] $label: gpu=${actual.toList()} cpu=${expected.toList()}")

		for ((edgeIndex, edge) in listOf("left", "bottom", "right", "top").withIndex()) {
			assertTrue(
				abs(actual[edgeIndex] - expected[edgeIndex]) <= 2f,
				"$label: the strip's $edge edge must land where the CPU oracle says (gpu ${actual[edgeIndex]} vs cpu ${expected[edgeIndex]})",
			)
		}
	}

	/**
	 * One renderer over a model behind a camera that frames every box the stage expects, drawing into one target.
	 *
	 * @param PuppetModel      source     The model at load.
	 * @param List<FloatArray> worldBoxes The world boxes the stage will compare against, which the camera frames.
	 */
	private inner class Session(source: PuppetModel, worldBoxes: List<FloatArray>) {
		val renderer: PuppetRenderer
		private val framebuffer: Int
		private val target: GlRenderTarget
		private val transform: FloatArray

		init {
			val minX = worldBoxes.minOf { box -> box[0] }
			val minY = worldBoxes.minOf { box -> box[1] }
			val maxX = worldBoxes.maxOf { box -> box[2] }
			val maxY = worldBoxes.maxOf { box -> box[3] }
			// The stage's whole extent fills at most 70% of the viewport, at no more than four pixels a unit.
			val zoom = min(4f, viewportSize * 0.7f / max(maxX - minX, maxY - minY))
			val camera = ViewportCamera((minX + maxX) / 2f, (minY + maxY) / 2f, zoom)
			transform = camera.worldToNdc(viewportSize, viewportSize)
			val device = GlRenderDevice()
			renderer = PuppetRenderer(source, PuppetTextures(emptyList(), emptyMap(), premultipliedAlpha = false), device)
			renderer.initGl()
			renderer.setGrid(blackGrid, 100f, 10)
			renderer.setCamera(camera)
			// Device-owned target; the raw fbo id is read for this test's own bottom-up glReadPixels.
			target = device.createRenderTarget(RenderTargetSpec(viewportSize, viewportSize, TextureFormat.Rgba8, sampled = true)) as GlRenderTarget
			framebuffer = target.framebuffer
		}

		/**
		 * A world box in framebuffer pixels, by the affine the vertex stage applies, rows bottom-up as glReadPixels
		 * returns them.
		 *
		 * @param FloatArray worldBox minX, minY, maxX, maxY in the renderer's world space.
		 * @return FloatArray Left, bottom, right, top in pixels.
		 */
		fun pixelBoxOf(worldBox: FloatArray): FloatArray {
			val columns = floatArrayOf((worldBox[0] * transform[0] + transform[2] + 1f) / 2f * viewportSize, (worldBox[2] * transform[0] + transform[2] + 1f) / 2f * viewportSize)
			val rows = floatArrayOf((worldBox[1] * transform[1] + transform[3] + 1f) / 2f * viewportSize, (worldBox[3] * transform[1] + transform[3] + 1f) / 2f * viewportSize)

			return floatArrayOf(columns.min(), rows.min(), columns.max(), rows.max())
		}

		/**
		 * Poses and renders one frame.
		 *
		 * @param Map<ParameterId, Float> pose The pose.
		 * @return FloatArray The drawn art's pixel box.
		 */
		fun renderAt(pose: Map<ParameterId, Float>): FloatArray {
			renderer.setPose(pose)

			return render()
		}

		/**
		 * Renders one frame at the pose the renderer holds.
		 *
		 * @return FloatArray The drawn art's pixel box: left, bottom, right, top, the far edges exclusive.
		 */
		fun render(): FloatArray {
			renderer.render(target, viewportSize, viewportSize)
			GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer)
			val frame = BufferUtils.createByteBuffer(viewportSize * viewportSize * 4)
			GL11.glReadPixels(0, 0, viewportSize, viewportSize, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, frame)

			return artBox(frame)
		}
	}

	/**
	 * The box of the pixels carrying drawn art.
	 *
	 * @param ByteBuffer frame The frame, bottom-up rows.
	 * @return FloatArray Left, bottom, right, top, the far edges exclusive.
	 */
	private fun artBox(frame: ByteBuffer): FloatArray {
		var left = viewportSize
		var bottom = viewportSize
		var right = -1
		var top = -1

		for (row in 0 until viewportSize) {
			for (column in 0 until viewportSize) {
				if (isArt(frame, column, row)) {
					left = min(left, column)
					bottom = min(bottom, row)
					right = max(right, column)
					top = max(top, row)
				}
			}
		}

		check(right >= 0) { "the probe drew nothing at all - the strip never reached the framebuffer" }

		return floatArrayOf(left.toFloat(), bottom.toFloat(), right + 1f, top + 1f)
	}

	/**
	 * Whether the pixel carries drawn art, not the pure-black backdrop.
	 *
	 * @param ByteBuffer frame  The frame.
	 * @param Int        column The pixel's column.
	 * @param Int        row    The pixel's row.
	 * @return Boolean True for art.
	 */
	private fun isArt(frame: ByteBuffer, column: Int, row: Int): Boolean {
		val pixel = (row * viewportSize + column) * 4
		val red = frame.get(pixel).toInt() and 0xFF
		val green = frame.get(pixel + 1).toInt() and 0xFF
		val blue = frame.get(pixel + 2).toInt() and 0xFF

		return maxOf(red, green, blue) > 24
	}
}