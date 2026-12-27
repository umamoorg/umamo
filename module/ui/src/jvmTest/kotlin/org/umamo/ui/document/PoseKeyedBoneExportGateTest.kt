package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAim
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.keyform.captureKeysOnTracks
import org.umamo.edit.selectsObjects
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.uma.UmaModel
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import org.umamo.ui.viewport.AtlasPageBinding
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Bones posed and keyed over a real rig, through to the CMO3 the official editor opens and the UMA the editor saves.
 * On the corpus sample, at a pose between two keys of a parameter: a bone with another bone under it is moved,
 * turned, and grown, and keyed on that parameter, and the bone under it is turned and keyed on a parameter it was
 * never keyed on, which seeds the axis.  Each keyed bone is drawn at the pose where it was posed, and the export
 * reopens with both bones where the session has them - at the pose, at rest, and at every parameter's extremes - and
 * so does the UMA.  The export is written to build/pose-keyed for Cmo3ShapeGateTest and the official editor.
 *
 * Skips without the corpus sample.
 */
class PoseKeyedBoneExportGateTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun posedBonesKeyAndReopenInPlace() =
		runBlocking {
			val file = sample

			if (file == null) {
				skipTest("cmo3.sample not present; skipping the pose-keyed bone export gate")
			}

			val document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(file.readBytes(), file.name, file.path)).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val base = session.model.value
			val bones = base.deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> bonePoseAt(base, emptyMap(), bone.id) != null }

			// A bone keyed on a parameter with two keys to pose between, with a bone under it.
			val outer = bones.firstOrNull { bone -> bone.geometryGrid?.axes?.any { axis -> axis.keys.size >= 2 } == true && bones.any { child -> child.parent == bone.id } }

			if (outer == null) {
				skipTest("${file.name} holds no keyed bone with a bone under it; skipping the pose-keyed bone export gate")
			}

			val outerAxis = assertNotNull(outer.geometryGrid).axes.first { axis -> axis.keys.size >= 2 }
			val between = (outerAxis.keys[0] + outerAxis.keys[1]) / 2f
			val inner = bones.first { bone -> bone.parent == outer.id }
			val innerAxes = assertNotNull(inner.geometryGrid).axes.map { axis -> axis.parameterId }.toSet()
			val seeded = base.parameters.first { parameter -> parameter.id !in innerAxes && parameter.id != outerAxis.parameterId && parameter.max - parameter.min > 1e-3f }
			val seededValue = seeded.min + (seeded.max - seeded.min) * 0.7f
			val pose = mapOf(outerAxis.parameterId to between, seeded.id to seededValue)
			session.commitPose(ParameterChange.SetValue(pose.keys.toList()), session.pose.value + pose)
			session.setSelection(Selection(setOf(SelectionTarget.Deformer(inner.id), SelectionTarget.Deformer(outer.id)), SelectionTarget.Deformer(outer.id)))
			session.setMode(EditorMode.Pose)
			assertTrue(session.selectsObjects, "a bone active poses bones")
			val shownPose = session.pose.value

			// Pose: the outer bone eight units right and five down, a quarter turn of a quarter turn, a fifth larger;
			// then the bone under it turned the other way, from where the first pose left it.
			val outerDrawn = drawn(session, outer.id)
			val outerHead = (outerDrawn.headWorldX + 8f) to (outerDrawn.headWorldZ - 5f)
			pose(session, outer.id, MeshOperatorKind.Grab, outerHead.first, outerHead.second, turnDegrees = 22.5f, scaleFactor = 1.2f)
			val innerDrawn = drawn(session, inner.id)
			pose(session, inner.id, MeshOperatorKind.Rotate, innerDrawn.headWorldX, innerDrawn.headWorldZ, turnDegrees = -40f, scaleFactor = 1f)
			assertEquals(setOf(outer.id, inner.id), session.pendingDeformerForms.value.pivots.keys)
			val outerPosed = drawn(session, outer.id)
			val innerPosed = drawn(session, inner.id)
			assertTrue(abs(outerPosed.headWorldX - outerHead.first) <= 1e-2f && abs(outerPosed.headWorldZ - outerHead.second) <= 1e-2f, "the outer bone is posed where it was moved")

			// Key: the outer bone on its own parameter, the inner one on the parameter it gains.
			session.captureKeysOnTracks(listOf(KeyformTrackRef.Geometry(KeyformOwner.Deformer(outer.id))), outerAxis.parameterId, KeyformAim.Pose)
			session.captureKeysOnTracks(listOf(KeyformTrackRef.Geometry(KeyformOwner.Deformer(inner.id))), seeded.id, KeyformAim.Pose)
			assertTrue(session.pendingDeformerForms.value.isEmpty, "the keys consumed both poses")
			val after = session.model.value
			val keyedOuter = after.deformerById.getValue(outer.id) as Deformer.Rotation
			val keyedInner = after.deformerById.getValue(inner.id) as Deformer.Rotation
			assertTrue(assertNotNull(keyedOuter.geometryGrid).axes.first { axis -> axis.parameterId == outerAxis.parameterId }.keys.any { key -> abs(key - between) < 1e-4f }, "the outer bone gained a key between its two")
			assertTrue(assertNotNull(keyedInner.geometryGrid).axes.any { axis -> axis.parameterId == seeded.id }, "the inner bone gained the parameter as an axis")
			val outerDrift = driftOf(outerPosed, assertNotNull(bonePoseAt(after, shownPose, outer.id)))
			val innerDrift = driftOf(innerPosed, assertNotNull(bonePoseAt(after, shownPose, inner.id)))
			println("[pose-keyed] ${file.name}: ${outer.name} keyed at ${outerAxis.parameterId.raw} = $between ($outerDrift px), ${inner.name} keyed on ${seeded.id.raw} = $seededValue ($innerDrift px)")
			assertTrue(outerDrift <= 1e-2f, "the keyed outer bone is drawn where it was posed ($outerDrift px)")
			assertTrue(innerDrift <= 1e-2f, "the keyed inner bone is drawn where it was posed ($innerDrift px)")

			val checked = listOf(outer.id, inner.id)
			val poses = listOf(shownPose, emptyMap<ParameterId, Float>()) + after.parameters.flatMap { parameter -> listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max)) }

			// The CMO3: written for the shape gate and the official editor, then reopened.
			val prepared = prepareCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", 0L, 0)
			println("[pose-keyed]   export report: ${prepared.report.notices.map { notice -> notice::class.simpleName }}")
			assertTrue(prepared.report.isEmpty, "the export carries both keys whole: ${prepared.report.notices}")
			val exportedBytes = Cmo3.write(prepared.model)
			val exportFile = File("build/pose-keyed/${file.nameWithoutExtension}PoseKeyedBoneExportTest.cmo3")
			exportFile.parentFile.mkdirs()
			exportFile.writeBytes(exportedBytes)
			println("[pose-keyed]   wrote ${exportFile.absolutePath}")
			val reopened = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(exportedBytes, "gate.cmo3", "/art/gate.cmo3")).document).puppet
			assertSameBones(after, reopened, checked, poses, "the CMO3")

			// The UMA: saved and reopened.
			val umaFile = File(temporaryFolder.root, "keyed.uma")
			val written = writeUmaDocument(document, UmaModel.create(umamoWriterInfo()), after, AtlasPageBinding(after.atlas, document.textures), JsonObject(emptyMap()), PlatformFile(umaFile))
			assertIs<UmaWriteOutcome.Written>(written, "the save succeeds: ${(written as? UmaWriteOutcome.Failed)?.reason}")
			val umaReopened = assertIs<DocumentLoad.Loaded>(loadDocument(umaFile.readBytes(), umaFile.name, umaFile.path)).document as PuppetDocument
			assertSameBones(after, umaReopened.puppet, checked, poses, "the UMA")
		}

	private fun drawn(session: EditorSession, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(session.model.value, session.pose.value, boneId, session.pendingDeformerForms.value), "${boneId.raw} is drawn")

	/**
	 * Poses bone [boneId] at the session's pose with its head at ([headX], [headZ]), turned and scaled from where it is
	 * drawn, and holds the pivot pending, as a finished Pose-mode gesture does.
	 *
	 * @param EditorSession    session     The session, in Pose mode.
	 * @param DeformerId       boneId      The bone.
	 * @param MeshOperatorKind kind        The operator the step is named for.
	 * @param Float            headX       The head's new world x.
	 * @param Float            headZ       The head's new world z.
	 * @param Float            turnDegrees How far it turns, counter-clockwise as the viewport shows it.
	 * @param Float            scaleFactor What its scale is multiplied by.
	 */
	private fun pose(
		session: EditorSession,
		boneId: DeformerId,
		kind: MeshOperatorKind,
		headX: Float,
		headZ: Float,
		turnDegrees: Float,
		scaleFactor: Float,
	) {
		val pivot = assertNotNull(drawn(session, boneId).posedAt(headX, headZ, turnDegrees, scaleFactor), "${boneId.raw} lands")
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(boneId), kind), DeformerFormOverrides(pivots = mapOf(boneId to pivot)))
	}

	/**
	 * How far apart two drawings of one bone are: the larger of the distances between their heads and between their
	 * tails, along either axis.
	 *
	 * @param BonePose expected The bone as it should be drawn.
	 * @param BonePose actual   The bone as it is drawn.
	 * @return Float The distance in world px.
	 */
	private fun driftOf(expected: BonePose, actual: BonePose): Float =
		maxOf(
			abs(expected.headWorldX - actual.headWorldX),
			abs(expected.headWorldZ - actual.headWorldZ),
			abs(expected.tailWorldX - actual.tailWorldX),
			abs(expected.tailWorldZ - actual.tailWorldZ),
		)

	/**
	 * Asserts [reopened] draws each bone in [boneIds] where [after] does at every pose in [poses], and hides it at the
	 * poses [after] hides it at.
	 *
	 * @param PuppetModel                   after    The session's model.
	 * @param PuppetModel                   reopened The reopened model.
	 * @param List<DeformerId>              boneIds  The keyed bones.
	 * @param List<Map<ParameterId, Float>> poses    The poses to compare at.
	 * @param String                        label    What was reopened, for the failure message.
	 */
	private fun assertSameBones(
		after: PuppetModel,
		reopened: PuppetModel,
		boneIds: List<DeformerId>,
		poses: List<Map<ParameterId, Float>>,
		label: String,
	) {
		var compared = 0

		for (pose in poses) {
			for (boneId in boneIds) {
				val expected = bonePoseAt(after, pose, boneId)
				val actual = bonePoseAt(reopened, pose, boneId)
				assertEquals(expected == null, actual == null, "$label: ${boneId.raw} is drawn or hidden alike at $pose")

				if (expected != null && actual != null) {
					val drift = driftOf(expected, actual)
					assertTrue(drift <= BONE_TOLERANCE_PX, "$label: ${boneId.raw} is $drift px off at $pose")
					compared++
				}
			}
		}

		assertTrue(compared > 0, "$label: at least one pose draws the bones")
	}

	private companion object {
		/** How far, in world px, a reopened bone may sit from the session's: the formats store floats as text or scaled. */
		const val BONE_TOLERANCE_PX = 1e-2f
	}
}