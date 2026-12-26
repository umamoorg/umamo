package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.commitObjectTransform
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.uma.UmaModel
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import org.umamo.ui.transform.BoneMove
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.withBonesTransformed
import org.umamo.ui.viewport.AtlasPageBinding
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Object-mode moves of whole bones over a real rig, through to the CMO3 the official editor opens and the UMA the
 * editor saves.  On the corpus sample: a bone that sits under no other bone, with a chain on it, is moved, turned, and
 * grown as an object, its head landing on the world affine of where it was and the bone turned by the turn; and a bone
 * on another bone is moved, turned, and shrunk, the bone and the art under it landing on the affine at rest.  The
 * export reopens with those bones, the bones on them, and their art where the session has them, at rest and at every
 * parameter's extremes, and so does the UMA.  The export is written to build/object-bone for Cmo3ShapeGateTest and the
 * official editor.
 *
 * Skips without the corpus sample.
 */
class ObjectBoneTransformExportGateTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun movedTurnedAndGrownBonesExportAndReopenInPlace() =
		runBlocking {
			val file = sample

			if (file == null) {
				skipTest("cmo3.sample not present; skipping the object bone export gate")
			}

			val document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(file.readBytes(), file.name, file.path)).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val base = session.model.value
			val bones = base.deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> bonePoseAt(base, emptyMap(), bone.id) != null }
			val boneIds = bones.map { bone -> bone.id }.toSet()

			// A bone under no other bone, with the longest chain of bones on it.
			val outer = bones.filter { bone -> bone.parent !in boneIds }.maxByOrNull { bone -> bonesOn(base, bone.id).size }

			if (outer == null || bonesOn(base, outer.id).isEmpty()) {
				skipTest("${file.name} holds no bone with a bone on it; skipping the object bone export gate")
			}

			// It is moved 20 right and 8 down, turned 12 degrees about its own head, and grown by a tenth.
			val outerBefore = atRest(base, outer.id)
			val outerMove =
				turnAndGrowAbout(outerBefore.headWorldX, outerBefore.headWorldZ, 12f, 1.1f).also { affine ->
					affine[2] += 20f
					affine[5] -= 8f
				}
			commit(session, outer.id, outerMove, turnDegrees = 12f, scaleFactor = 1.1f, MeshOperatorKind.Rotate)
			val outerAfter = atRest(session.model.value, outer.id)
			val outerHeadDrift = maxOf(abs(outerAfter.headWorldX - (outerBefore.headWorldX + 20f)), abs(outerAfter.headWorldZ - (outerBefore.headWorldZ - 8f)))
			val outerTurn = wrappedDegrees(directionOf(outerAfter) - directionOf(outerBefore))
			val parentKind = base.deformerById[outer.parent]?.let { parent -> parent::class.simpleName } ?: "the root"
			println(
				"[object-bone] ${file.name}: ${outer.name} (under $parentKind, ${bonesOn(base, outer.id).size} bone(s) on it) moved; " +
					"head off by $outerHeadDrift px, turned $outerTurn degrees, drawn ${lengthOf(outerAfter) / lengthOf(outerBefore)} times as long",
			)
			assertTrue(outerHeadDrift <= 0.05f, "the head lands where it was moved ($outerHeadDrift px)")
			assertEquals(12f, outerTurn, 0.05f, "and the bone is turned by the turn, whatever its parent turns it by there")

			// A bone on another bone, the one with the most art under it, is moved, turned, and shrunk about a point off
			// its head, measured from where the first move left it.
			val inner = bones.filter { bone -> bone.parent in boneIds }.maxBy { bone -> artUnderBones(base, bone.id).size }
			val middle = session.model.value
			val innerArt = artUnderBones(middle, inner.id)
			val innerBefore = atRest(middle, inner.id)
			val innerMove = turnAndGrowAbout(innerBefore.headWorldX + 30f, innerBefore.headWorldZ + 10f, 20f, 0.9f)
			val innerArtBefore = restWorlds(middle, innerArt)
			commit(session, inner.id, innerMove, turnDegrees = 20f, scaleFactor = 0.9f, MeshOperatorKind.Grab)
			val after = session.model.value
			val innerDrift = worstDrift(listOf(moved(pointsOf(innerBefore), innerMove)), listOf(pointsOf(atRest(after, inner.id))))
			val innerArtDrift = worstDrift(innerArtBefore.map { world -> moved(world, innerMove) }, restWorlds(after, innerArt))
			println("[object-bone]   ${inner.name} (on ${base.deformerById[inner.parent]?.name}) moved; off the affine by $innerDrift px, its ${innerArt.size} drawable(s) by at most $innerArtDrift px")
			println("[object-bone]   stored: ${storedLine(base, after, outer.id)}; ${storedLine(base, after, inner.id)}")
			assertTrue(innerDrift <= 0.05f, "a bone on a bone lands on the affine at rest ($innerDrift px)")
			assertTrue(innerArtDrift <= 0.1f, "and so does the art under it ($innerArtDrift px)")

			val checked = (listOf(outer.id, inner.id) + bonesOn(after, outer.id) + bonesOn(after, inner.id)).distinct()
			val checkedArt = (artUnderBones(after, outer.id) + innerArt).distinct()

			// The CMO3: written for the shape gate and the official editor, then reopened.
			val prepared = prepareCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", 0L, 0)
			println("[object-bone]   export report: ${prepared.report.notices.map { notice -> notice::class.simpleName }}")
			assertTrue(prepared.report.isEmpty, "the export carries both moves whole: ${prepared.report.notices}")
			val exportedBytes = Cmo3.write(prepared.model)
			val exportFile = File("build/object-bone/${file.nameWithoutExtension}ObjectBoneExportTest.cmo3")
			exportFile.parentFile.mkdirs()
			exportFile.writeBytes(exportedBytes)
			println("[object-bone]   wrote ${exportFile.absolutePath}")
			val reopened = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(exportedBytes, "gate.cmo3", "/art/gate.cmo3")).document).puppet
			assertSameRig(after, reopened, checked, checkedArt, "the CMO3")

			// The UMA: saved and reopened.
			val umaFile = File(temporaryFolder.root, "moved.uma")
			val written = writeUmaDocument(document, UmaModel.create(umamoWriterInfo()), after, AtlasPageBinding(after.atlas, document.textures), JsonObject(emptyMap()), PlatformFile(umaFile))
			assertIs<UmaWriteOutcome.Written>(written, "the save succeeds: ${(written as? UmaWriteOutcome.Failed)?.reason}")
			val umaReopened = assertIs<DocumentLoad.Loaded>(loadDocument(umaFile.readBytes(), umaFile.name, umaFile.path)).document as PuppetDocument
			assertSameRig(after, umaReopened.puppet, checked, checkedArt, "the UMA")
		}

	/**
	 * Moves bone [boneId] as a whole and commits it as one Object-mode step, as a confirmed gesture does.
	 *
	 * @param EditorSession    session     The session.
	 * @param DeformerId       boneId      The bone.
	 * @param FloatArray       affine      The world affine that places its head.
	 * @param Float            turnDegrees How far it turns, counter-clockwise as the viewport shows it.
	 * @param Float            scaleFactor What its scale is multiplied by.
	 * @param MeshOperatorKind kind        The operator the move files as.
	 */
	private fun commit(
		session: EditorSession,
		boneId: DeformerId,
		affine: FloatArray,
		turnDegrees: Float,
		scaleFactor: Float,
		kind: MeshOperatorKind,
	) {
		val model = session.model.value
		val moved = model.withBonesTransformed(mapOf(boneId to BoneMove(atRest(model, boneId), affine, turnDegrees, scaleFactor)))
		assertTrue(moved !== model, "${boneId.raw} moved")
		session.commitObjectTransform(MeshChange.TransformObjects(emptyList(), kind, listOf(boneId)), moved)
	}

	/**
	 * Asserts [reopened] draws each bone in [boneIds] and the art in [artIds] where [after] does: at rest, and with each
	 * parameter at its minimum and its maximum.
	 *
	 * @param PuppetModel      after    The session's model.
	 * @param PuppetModel      reopened The reopened model.
	 * @param List<DeformerId> boneIds  The moved bones and the bones on them.
	 * @param List<DrawableId> artIds   The art under them.
	 * @param String           format   What was reopened.
	 */
	private fun assertSameRig(after: PuppetModel, reopened: PuppetModel, boneIds: List<DeformerId>, artIds: List<DrawableId>, format: String) {
		val poses = listOf(emptyMap<ParameterId, Float>()) + after.parameters.flatMap { parameter -> listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max)) }
		var boneDrift = 0f
		var artDrift = 0f
		var compared = 0

		for (pose in poses) {
			for (boneId in boneIds) {
				val expected = bonePoseAt(after, pose, boneId)
				val actual = bonePoseAt(reopened, pose, boneId)
				assertEquals(expected == null, actual == null, "$format: ${boneId.raw} is drawn at $pose exactly when the session draws it")

				if (expected != null && actual != null) {
					boneDrift = maxOf(boneDrift, worstDrift(listOf(pointsOf(expected)), listOf(pointsOf(actual))))
					compared++
				}
			}

			artDrift = maxOf(artDrift, worstDrift(captureDrawableWorlds(after, pose, artIds).map { geometry -> geometry.world }, captureDrawableWorlds(reopened, pose, artIds).map { geometry -> geometry.world }))
		}

		println("[object-bone]   $format reopens with ${boneIds.size} bone(s) within $boneDrift px and ${artIds.size} drawable(s) within $artDrift px over ${poses.size} poses")
		assertTrue(compared > 0, "$format: at least one pose draws the bones")
		assertTrue(boneDrift <= 1e-2f, "$format: the moved bones reopen where the session has them ($boneDrift px)")
		assertTrue(artDrift <= 1e-2f, "$format: the art under them reopens where the session has it ($artDrift px)")
	}

	/**
	 * One bone's stored base angle and first key before and after, for the run's log and the manual check.
	 *
	 * @param PuppetModel before The model before the moves.
	 * @param PuppetModel after  The model after them.
	 * @param DeformerId  boneId The bone.
	 * @return String The line.
	 */
	private fun storedLine(before: PuppetModel, after: PuppetModel, boneId: DeformerId): String {
		val was = before.deformerById.getValue(boneId) as Deformer.Rotation
		val now = after.deformerById.getValue(boneId) as Deformer.Rotation
		val wasKey = assertNotNull(was.geometryGrid).cells.first().form
		val nowKey = assertNotNull(now.geometryGrid).cells.first().form

		return "${was.name} base angle ${was.baseAngle} -> ${now.baseAngle}, first key origin (${wasKey.originX}, ${wasKey.originY}) -> (${nowKey.originX}, ${nowKey.originY}), angle ${wasKey.angle} -> ${nowKey.angle}, scale ${wasKey.scale} -> ${nowKey.scale}"
	}

	private fun atRest(model: PuppetModel, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(model, emptyMap(), boneId), "${boneId.raw} is drawn at rest")

	private fun pointsOf(bone: BonePose): FloatArray = floatArrayOf(bone.headWorldX, bone.headWorldZ, bone.tailWorldX, bone.tailWorldZ)

	private fun lengthOf(bone: BonePose): Float = hypot(bone.tailWorldX - bone.headWorldX, bone.tailWorldZ - bone.headWorldZ)

	private fun directionOf(bone: BonePose): Float = atan2(bone.tailWorldZ - bone.headWorldZ, bone.tailWorldX - bone.headWorldX) * 180f / PI.toFloat()

	private fun wrappedDegrees(degrees: Float): Float = degrees - 360f * round(degrees / 360f)

	/**
	 * The bones under [boneId] through bones alone: the ones on it, and those on them.
	 *
	 * @param PuppetModel model  The model.
	 * @param DeformerId  boneId The bone.
	 * @return List<DeformerId> The bones, without [boneId] itself.
	 */
	private fun bonesOn(model: PuppetModel, boneId: DeformerId): List<DeformerId> {
		val chain = LinkedHashSet<DeformerId>().apply { add(boneId) }
		var grew = true

		while (grew) {
			grew = model.deformers.filter { deformer -> deformer is Deformer.Rotation && deformer.parent in chain }.count { deformer -> chain.add(deformer.id) } > 0
		}

		return chain.drop(1)
	}

	/**
	 * The meshed drawables under [boneId] through bones alone: its own, and those of every bone on it.
	 *
	 * @param PuppetModel model  The model.
	 * @param DeformerId  boneId The bone.
	 * @return List<DrawableId> The drawables.
	 */
	private fun artUnderBones(model: PuppetModel, boneId: DeformerId): List<DrawableId> {
		val chain = (listOf(boneId) + bonesOn(model, boneId)).toSet()

		return model.drawables.filter { drawable -> drawable.parentDeformerId in chain && drawable.mesh != null }.map { drawable -> drawable.id }
	}

	/**
	 * A world affine that turns by [degrees], counter-clockwise with z up, and scales by [factor] about a pivot.
	 *
	 * @param Float pivotX  The pivot's world x.
	 * @param Float pivotZ  The pivot's world z.
	 * @param Float degrees The turn.
	 * @param Float factor  The scale.
	 * @return FloatArray The affine.
	 */
	private fun turnAndGrowAbout(pivotX: Float, pivotZ: Float, degrees: Float, factor: Float): FloatArray {
		val radians = degrees * PI.toFloat() / 180f
		val cosine = cos(radians) * factor
		val sine = sin(radians) * factor

		return floatArrayOf(cosine, -sine, pivotX - cosine * pivotX + sine * pivotZ, sine, cosine, pivotZ - sine * pivotX - cosine * pivotZ)
	}

	/**
	 * [world] moved by [affine].
	 *
	 * @param FloatArray world  Interleaved x, z points.
	 * @param FloatArray affine The affine.
	 * @return FloatArray The moved points.
	 */
	private fun moved(world: FloatArray, affine: FloatArray): FloatArray =
		FloatArray(world.size) { componentIndex ->
			val x = world[componentIndex - componentIndex % 2]
			val z = world[componentIndex - componentIndex % 2 + 1]

			if (componentIndex % 2 == 0) affine[0] * x + affine[1] * z + affine[2] else affine[3] * x + affine[4] * z + affine[5]
		}

	/**
	 * The drawables' world positions at rest.
	 *
	 * @param PuppetModel      model       The model.
	 * @param List<DrawableId> drawableIds The drawables.
	 * @return List<FloatArray> Each one's world positions, in the order given.
	 */
	private fun restWorlds(model: PuppetModel, drawableIds: List<DrawableId>): List<FloatArray> = captureDrawableWorlds(model, emptyMap(), drawableIds).map { geometry -> geometry.world }

	/**
	 * The largest per-component difference between two lists of position arrays.
	 *
	 * @param List<FloatArray> first  One list.
	 * @param List<FloatArray> second The other, in the same order.
	 * @return Float The largest difference.
	 */
	private fun worstDrift(first: List<FloatArray>, second: List<FloatArray>): Float {
		assertEquals(first.size, second.size, "the same arrays on both sides")
		var worst = 0f

		for ((left, right) in first.zip(second)) {
			assertEquals(left.size, right.size, "the same vertex counts on both sides")

			for (componentIndex in left.indices) {
				worst = maxOf(worst, abs(left[componentIndex] - right[componentIndex]))
			}
		}

		return worst
	}
}