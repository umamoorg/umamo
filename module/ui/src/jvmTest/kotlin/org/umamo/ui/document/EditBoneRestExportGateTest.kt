package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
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
import org.umamo.ui.transform.boneRestOf
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.commitBoneRestEdit
import org.umamo.ui.viewport.AtlasPageBinding
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Edit-mode edits of bones' rests over a real rig, through to the CMO3 the official editor opens and the UMA the
 * editor saves.  On the corpus sample: a bone that sits under no other bone, with a chain on it, has its head moved
 * and its tail moved another way, so it rests somewhere else, turned and longer; and a bone on another bone has its
 * tail pulled straight out, which is its length alone.  Each edited bone rests from the head to the tail it was
 * given, and the bones on it and the art under it rest where they rested.  The export reopens with those bones and
 * that art where the session has them, at rest and at every parameter's extremes, and so does the UMA.  The export is
 * written to build/bone-rest for Cmo3ShapeGateTest and the official editor.
 *
 * Skips without the corpus sample.
 */
class EditBoneRestExportGateTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun editedRestsKeepTheirArtInPlaceAndReopenInPlace() =
		runBlocking {
			val file = sample

			if (file == null) {
				skipTest("cmo3.sample not present; skipping the bone rest export gate")
			}

			val document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(file.readBytes(), file.name, file.path)).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val base = session.model.value
			val bones = base.deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> bonePoseAt(base, emptyMap(), bone.id) != null }
			val boneIds = bones.map { bone -> bone.id }.toSet()

			// A bone under no other bone, with the longest chain of bones on it.
			val outer = bones.filter { bone -> bone.parent !in boneIds }.maxByOrNull { bone -> bonesOn(base, bone.id).size }

			if (outer == null || bonesOn(base, outer.id).isEmpty()) {
				skipTest("${file.name} holds no bone with a bone on it; skipping the bone rest export gate")
			}

			// Its head goes 15 right and 6 down, and its tail 40 right and 25 up: it rests somewhere else, turned and
			// longer, and everything under it stays.
			val outerBefore = atRest(base, outer.id)
			val outerChain = bonesOn(base, outer.id)
			val outerArt = artUnderBones(base, outer.id)
			val outerTarget = floatArrayOf(outerBefore.headWorldX + 15f, outerBefore.headWorldZ - 6f, outerBefore.tailWorldX + 40f, outerBefore.tailWorldZ + 25f)
			val chainBefore = outerChain.map { boneId -> pointsOf(atRest(base, boneId)) }
			val artBefore = restWorlds(base, outerArt)
			val outerEdit = boneRestOf(base, mapOf(outer.id to outerTarget))
			assertEquals(0, outerEdit.unconvertedCount, "everything under ${outer.name} can be kept in place")
			assertTrue(session.commitBoneRestEdit(outerEdit, ElementEditKind.Grab), "the edit is one step")
			val afterOuter = session.model.value
			val outerDrift = worstDrift(listOf(outerTarget), listOf(pointsOf(atRest(afterOuter, outer.id))))
			val chainDrift = worstDrift(chainBefore, outerChain.map { boneId -> pointsOf(atRest(afterOuter, boneId)) })
			val artDrift = worstDrift(artBefore, restWorlds(afterOuter, outerArt))
			val parentKind = base.deformerById[outer.parent]?.let { parent -> parent::class.simpleName } ?: "the root"
			println(
				"[bone-rest] ${file.name}: ${outer.name} (under $parentKind) rests $outerDrift px off its dragged points; " +
					"the ${outerChain.size} bone(s) on it moved $chainDrift px and their ${outerArt.size} drawable(s) $artDrift px",
			)
			println("[bone-rest]   stored: ${storedLine(base, afterOuter, outer.id)}")
			assertTrue(outerDrift <= 0.05f, "the bone rests from the head to the tail it was given ($outerDrift px)")
			assertTrue(chainDrift <= 0.05f, "the bones on it rest where they rested ($chainDrift px)")
			assertTrue(artDrift <= 0.1f, "and so does the art under them ($artDrift px)")

			// A bone on another bone has its tail pulled half as far again along its own line: its length alone.
			val inner = bones.filter { bone -> bone.parent in boneIds }.maxBy { bone -> artUnderBones(base, bone.id).size }
			val innerBefore = atRest(afterOuter, inner.id)
			val innerTarget =
				floatArrayOf(
					innerBefore.headWorldX,
					innerBefore.headWorldZ,
					innerBefore.headWorldX + (innerBefore.tailWorldX - innerBefore.headWorldX) * 1.5f,
					innerBefore.headWorldZ + (innerBefore.tailWorldZ - innerBefore.headWorldZ) * 1.5f,
				)
			val innerStored = afterOuter.deformerById.getValue(inner.id) as Deformer.Rotation
			val innerEdit = boneRestOf(afterOuter, mapOf(inner.id to innerTarget))
			assertTrue(session.commitBoneRestEdit(innerEdit, ElementEditKind.Scale), "the edit is one step")
			val after = session.model.value
			val innerLanded = after.deformerById.getValue(inner.id) as Deformer.Rotation
			println("[bone-rest]   ${inner.name} (on ${base.deformerById[inner.parent]?.name}) lengthened: ${storedLine(afterOuter, after, inner.id)}")
			assertEquals(innerStored.length * 1.5f, innerLanded.length, innerStored.length * 1e-3f, "half as long again")
			assertEquals(innerStored.baseAngle, innerLanded.baseAngle, "with its base angle untouched, to the bit")
			assertTrue(afterOuter.drawables.zip(after.drawables).all { (was, now) -> was === now }, "and no drawable rewritten: the bone's space did not change")

			val checked = (listOf(outer.id, inner.id) + outerChain + bonesOn(after, inner.id)).distinct()
			val checkedArt = (outerArt + artUnderBones(after, inner.id)).distinct()

			// The CMO3: written for the shape gate and the official editor, then reopened.
			val prepared = prepareCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", 0L, 0)
			println("[bone-rest]   export report: ${prepared.report.notices.map { notice -> notice::class.simpleName }}")
			assertTrue(prepared.report.isEmpty, "the export carries both edits whole: ${prepared.report.notices}")
			val exportedBytes = Cmo3.write(prepared.model)
			val exportFile = File("build/bone-rest/${file.nameWithoutExtension}BoneRestExportTest.cmo3")
			exportFile.parentFile.mkdirs()
			exportFile.writeBytes(exportedBytes)
			println("[bone-rest]   wrote ${exportFile.absolutePath}")
			val reopened = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(exportedBytes, "gate.cmo3", "/art/gate.cmo3")).document).puppet
			assertSameRig(after, reopened, checked, checkedArt, "the CMO3")

			// The UMA: saved and reopened.
			val umaFile = File(temporaryFolder.root, "edited.uma")
			val written = writeUmaDocument(document, UmaModel.create(umamoWriterInfo()), after, AtlasPageBinding(after.atlas, document.textures), JsonObject(emptyMap()), PlatformFile(umaFile))
			assertIs<UmaWriteOutcome.Written>(written, "the save succeeds: ${(written as? UmaWriteOutcome.Failed)?.reason}")
			val umaReopened = assertIs<DocumentLoad.Loaded>(loadDocument(umaFile.readBytes(), umaFile.name, umaFile.path)).document as PuppetDocument
			assertSameRig(after, umaReopened.puppet, checked, checkedArt, "the UMA")
		}

	/**
	 * Asserts [reopened] draws each bone in [boneIds] and the art in [artIds] where [after] does, with each bone at
	 * the length [after] has: at rest, and with each parameter at its minimum and its maximum.
	 *
	 * @param PuppetModel      after    The session's model.
	 * @param PuppetModel      reopened The reopened model.
	 * @param List<DeformerId> boneIds  The edited bones and the bones on them.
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

		println("[bone-rest]   $format reopens with ${boneIds.size} bone(s) within $boneDrift px and ${artIds.size} drawable(s) within $artDrift px over ${poses.size} poses")
		assertTrue(compared > 0, "$format: at least one pose draws the bones")
		assertTrue(boneDrift <= 1e-2f, "$format: the edited bones reopen where the session has them ($boneDrift px)")
		assertTrue(artDrift <= 1e-2f, "$format: the art under them reopens where the session has it ($artDrift px)")
	}

	/**
	 * One bone's stored base angle, length, and first key's origin before and after, for the run's log and the manual
	 * check.
	 *
	 * @param PuppetModel before The model before the edit.
	 * @param PuppetModel after  The model after it.
	 * @param DeformerId  boneId The bone.
	 * @return String The line.
	 */
	private fun storedLine(before: PuppetModel, after: PuppetModel, boneId: DeformerId): String {
		val was = before.deformerById.getValue(boneId) as Deformer.Rotation
		val now = after.deformerById.getValue(boneId) as Deformer.Rotation
		val wasKey = assertNotNull(was.geometryGrid).cells.first().form
		val nowKey = assertNotNull(now.geometryGrid).cells.first().form

		return "${was.name} base angle ${was.baseAngle} -> ${now.baseAngle}, length ${was.length} -> ${now.length}, " +
			"first key origin (${wasKey.originX}, ${wasKey.originY}) -> (${nowKey.originX}, ${nowKey.originY}), angle ${wasKey.angle} -> ${nowKey.angle}, scale ${wasKey.scale} -> ${nowKey.scale}"
	}

	private fun atRest(model: PuppetModel, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(model, emptyMap(), boneId), "${boneId.raw} is drawn at rest")

	private fun pointsOf(bone: BonePose): FloatArray = floatArrayOf(bone.headWorldX, bone.headWorldZ, bone.tailWorldX, bone.tailWorldZ)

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