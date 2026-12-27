package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshElement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.keyform.addBoneAngleParameters
import org.umamo.edit.keyform.angleParameterBones
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.structure.boneCreationParameters
import org.umamo.edit.structure.clearParentTargets
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.edit.structure.flipSelectedBoneNames
import org.umamo.edit.structure.setParentTargets
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.uma.UmaModel
import org.umamo.interop.ExportNotice
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.eval.bonePoseAt
import org.umamo.render.eval.warpLatticeAt
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.Side
import org.umamo.runtime.model.boneId
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.deformerSelfAndDescendants
import org.umamo.runtime.model.flippedSideName
import org.umamo.runtime.model.originRelativeX
import org.umamo.runtime.model.sideOf
import org.umamo.testkit.skipTest
import org.umamo.ui.transform.autoNameSelectedBoneSides
import org.umamo.ui.transform.boneRestOf
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.commitBoneRestEdit
import org.umamo.ui.transform.createBoneAdjustable
import org.umamo.ui.transform.deleteSelectionKeepingRest
import org.umamo.ui.transform.setParentKeepingRest
import org.umamo.ui.viewport.AtlasPageBinding
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Bones created over a real rig, through to the CMO3 the official editor opens, the UMA the editor saves, and the MOC3
 * a runtime loads.  One bone is created with its angle parameter over keyed drawables and a child warp inside the warp
 * they share, and stands straight up there with the art where it rested; a second is created with nothing selected,
 * on the 2D cursor at the root, with its one keyform; and a chain of two is extruded from that one's tail, each bone
 * starting on the tail before it and ending where it was pulled.  The chain's last bone is copied, and the chain is
 * then re-nested each way and thinned with the art and every bone left where it rested: a warp goes under a bone, the
 * chain's middle bone is deleted, the chain goes into a warp, the keyed bone goes under the chain's last bone, and one
 * drawable goes to the root.  The chain's two bones are each given an angle parameter, and the created bones are
 * named for the side they rest on, one of them flipped.  The export reopens with every bone and warp nested and named
 * as the session has them, and with the bones, the warps under them, and the art where the session has them at rest
 * and at every parameter's extremes, the new parameters' included, and writes every rotation deformer with the
 * editor's bone UI flag; the UMA round trip carries the same; and the MOC3 carries every bone and rests the art where
 * the session does.  The CMO3 is written to build/bone-create for Cmo3ShapeGateTest and the official editor.
 *
 * Skips without the corpus sample.
 */
class BoneCreationExportGateTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun createdBonesExportAndReopenWithTheirArtInPlace() =
		runBlocking {
			val file = sample

			if (file == null) {
				skipTest("cmo3.sample not present; skipping the bone creation export gate")
			}

			val document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(file.readBytes(), file.name, file.path)).document)
			val session = EditorSession(document.puppet, document.liveParams.values)
			val base = session.model.value
			val shown = base.deformers.filterIsInstance<Deformer.Warp>().filter { warp -> warpLatticeAt(base, emptyMap(), warp.id) != null }
			val childWarpsOf = { parentId: DeformerId -> shown.filter { warp -> warp.parent == parentId && subtreeArt(base, warp.id).isNotEmpty() } }
			val keyedChildrenOf = { parentId: DeformerId -> base.drawables.filter { drawable -> drawable.parentDeformerId == parentId && drawable.mesh != null && drawable.geometryGrid != null }.map { drawable -> drawable.id } }

			// The keyed bone's home: a warp holding keyed drawables beside a child warp with art.
			val home = shown.filter { warp -> keyedChildrenOf(warp.id).size >= 2 && childWarpsOf(warp.id).isNotEmpty() }.maxBy { warp -> keyedChildrenOf(warp.id).size }
			val wrappedDrawables = keyedChildrenOf(home.id).take(3)
			val wrappedWarp = childWarpsOf(home.id).first()
			val wrappedArt = (wrappedDrawables + subtreeArt(base, wrappedWarp.id)).distinct()
			println("[bone-create] ${file.name}: a bone over ${wrappedDrawables.size} keyed drawable(s) and ${wrappedWarp.name} inside ${home.name}, and a bone on the cursor at the root")

			// A bone with its angle parameter, over the selection.
			val wrapped = wrappedDrawables.map { drawableId -> SelectionTarget.Drawable(drawableId) } + SelectionTarget.Deformer(wrappedWarp.id)
			session.setSelection(Selection(wrapped.toSet(), wrapped.first()))
			session.keepAdjustedRows(AdjustableOperationKind.AddBone, boneCreationParameters(BoneBirth(BoneHeadAt.SelectionCenter, createParameter = true)))
			session.createBoneAdjustable(null)
			val keyedId = assertIs<SelectionTarget.Deformer>(session.selection.value.active, "the created bone is selected").id
			val keyed = assertIs<Deformer.Rotation>(session.model.value.deformerById[keyedId])
			assertEquals(home.id, keyed.parent, "the bone is created inside the warp they share")
			assertNull(session.notice.value, "the create keeps everything in place: ${session.notice.value?.messageKey}")
			val angleId = assertNotNull(keyed.geometryGrid).axes.single().parameterId
			assertTrue(base.parameters.none { parameter -> parameter.id == angleId }, "keyed on a parameter made with it")
			val keyedRest = assertNotNull(bonePoseAt(session.model.value, emptyMap(), keyedId))
			val lean = abs(keyedRest.tailWorldX - keyedRest.headWorldX)
			val rise = keyedRest.tailWorldZ - keyedRest.headWorldZ
			println("[bone-create]   ${keyed.name} stands $rise tall and leans $lean px inside ${home.name}; base angle ${keyed.baseAngle}, length ${keyed.length}")
			assertTrue(lean <= 0.5f && rise > 0f, "it stands straight up on screen (leans $lean px over $rise)")
			assertStayed(base, session.model.value, wrappedArt, "create over the selection")

			// A bone with its one keyform, on the cursor with nothing selected.
			val beforeLone = session.model.value
			session.setSelection(Selection(emptySet(), null))
			session.keepAdjustedRows(AdjustableOperationKind.AddBone, boneCreationParameters(BoneBirth(BoneHeadAt.SelectionCenter, createParameter = false)))
			session.setCursor2d(base.worldOriginX + 120f, base.worldOriginZ + 340f)
			session.createBoneAdjustable(null)
			val loneId = assertIs<SelectionTarget.Deformer>(session.selection.value.active, "the second bone is selected").id
			val lone = assertIs<Deformer.Rotation>(session.model.value.deformerById[loneId])
			assertNull(lone.parent, "at the root")
			assertTrue(assertNotNull(lone.geometryGrid).axes.isEmpty(), "born with one keyform")
			assertStayed(beforeLone, session.model.value, wrappedArt, "create on the cursor")

			// A chain extruded from that bone's tail in Edit mode, each new bone pulled out and landed as the Grab lands it.
			session.setMode(EditorMode.Edit)
			assertTrue(session.meshSelection.value.editsBones, "Tab on the bone edits its points")
			val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(loneId) to setOf<MeshElement>(tail)), activeElement = ActiveMeshElement(ElementOwner.Bone(loneId), tail)))
			val chainIds = ArrayList<DeformerId>()

			for (pull in listOf(floatArrayOf(180f, 260f), floatArrayOf(-140f, 300f))) {
				assertTrue(session.extrudeBones("gate"), "the selected tail extrudes")
				val bornId = assertNotNull(session.meshSelection.value.activeOwner?.boneId, "the new bone is the session's active one")
				val born = assertNotNull(bonePoseAt(session.model.value, emptyMap(), bornId))
				assertTrue(session.commitBoneRestEdit(boneRestOf(session.model.value, mapOf(bornId to floatArrayOf(born.headWorldX, born.headWorldZ, born.headWorldX + pull[0], born.headWorldZ + pull[1]))), ElementEditKind.Grab), "the pull lands")
				session.clearMeshOperator()
				val landed = assertNotNull(bonePoseAt(session.model.value, emptyMap(), bornId))
				val parentTail = assertNotNull(bonePoseAt(session.model.value, emptyMap(), assertNotNull(session.model.value.deformerById[bornId]?.parent)))
				assertTrue(abs(landed.headWorldX - parentTail.tailWorldX) <= 1e-2f && abs(landed.headWorldZ - parentTail.tailWorldZ) <= 1e-2f, "$bornId starts on the tail it was extruded from")
				assertTrue(abs(landed.tailWorldX - (born.headWorldX + pull[0])) <= 1e-2f && abs(landed.tailWorldZ - (born.headWorldZ + pull[1])) <= 1e-2f, "and ends where it was pulled")
				chainIds.add(bornId)
			}

			println("[bone-create]   extruded ${chainIds.map { boneId -> boneId.raw }} from ${lone.name}")
			session.setMode(EditorMode.Object)
			assertStayed(beforeLone, session.model.value, wrappedArt, "extrude a chain")
			val (middleId, lastId) = chainIds

			// A copy of the chain's last bone, as Shift+D makes it: beside its source, under the next free number.
			session.setSelection(Selection(setOf(SelectionTarget.Deformer(lastId)), SelectionTarget.Deformer(lastId)))
			val copyId = assertIs<SelectionTarget.Deformer>(session.duplicateSelectedObjects().single(), "the copy is a bone").id
			assertEquals(middleId, session.model.value.deformerById[copyId]?.parent, "the copy sits under its source's parent")
			assertEquals(DeformerId("Bone_004"), copyId, "and counts up from the base name its source was numbered from")
			println("[bone-create]   copied ${lastId.raw} as ${copyId.raw}")

			// The chain re-nested each way and thinned, as Set Parent, Clear Parent, and Delete do it.  A warp with art
			// from outside the first bone's home goes under the chain's last bone.
			val outsideHome = { warp: Deformer.Warp -> warp.id !in base.deformerSelfAndDescendants(home.id) && home.id !in base.deformerSelfAndDescendants(warp.id) }
			val nestedWarp = shown.filter { warp -> outsideHome(warp) && subtreeArt(base, warp.id).isNotEmpty() }.minBy { warp -> base.deformerSelfAndDescendants(warp.id).size }
			val nestedArt = subtreeArt(base, nestedWarp.id)
			val movedArt = (wrappedArt + nestedArt).distinct()
			val structured = { edit: String, targets: List<SelectionTarget>, active: SelectionTarget?, run: () -> Unit ->
				val beforeEdit = session.model.value
				session.setSelection(Selection(targets.toSet(), active))
				run()
				assertNull(session.notice.value, "$edit keeps everything in place: ${session.notice.value?.messageKey}")
				assertStayed(beforeEdit, session.model.value, movedArt, edit)
				assertBonesStayed(beforeEdit, session.model.value, edit)
			}
			val setParent = { session.setParentKeepingRest(assertNotNull(session.setParentTargets(), "the active deformer can take the selection"), null) }

			structured("a warp into a bone", listOf(SelectionTarget.Deformer(nestedWarp.id), SelectionTarget.Deformer(lastId)), SelectionTarget.Deformer(lastId), setParent)
			assertEquals(lastId, session.model.value.deformerById[nestedWarp.id]?.parent)

			structured("delete the chain's middle bone", listOf(SelectionTarget.Deformer(middleId)), SelectionTarget.Deformer(middleId)) { assertTrue(session.deleteSelectionKeepingRest(), "the delete is recorded") }
			assertNull(session.model.value.deformerById[middleId], "the bone is gone")
			assertEquals(loneId, session.model.value.deformerById[lastId]?.parent, "and what it carried falls to its parent")
			assertEquals(loneId, session.model.value.deformerById[copyId]?.parent, "the copy beside it too")
			assertTrue(session.selection.value.isEmpty, "with nothing deleted left selected")

			structured("a bone into a warp", listOf(SelectionTarget.Deformer(loneId), SelectionTarget.Deformer(home.id)), SelectionTarget.Deformer(home.id), setParent)
			assertEquals(home.id, session.model.value.deformerById[loneId]?.parent)

			structured("a bone into a bone", listOf(SelectionTarget.Deformer(keyedId), SelectionTarget.Deformer(lastId)), SelectionTarget.Deformer(lastId), setParent)
			assertEquals(lastId, session.model.value.deformerById[keyedId]?.parent)

			val rootedId = wrappedDrawables.first()
			structured("art to the root", listOf(SelectionTarget.Drawable(rootedId)), SelectionTarget.Drawable(rootedId)) {
				session.setParentKeepingRest(assertNotNull(session.clearParentTargets(), "the art has a parent to leave"), null)
			}
			assertNull(session.model.value.drawables.first { drawable -> drawable.id == rootedId }.parentDeformerId)
			println("[bone-create]   re-nested: ${home.name} > ${lone.name} > ${lastId.raw} > [${nestedWarp.name}, ${keyed.name}]; deleted ${middleId.raw}; ${rootedId.raw} at the root")

			// An angle parameter for each of the chain's two bones, as Add Angle Parameter makes them.  The copy keeps
			// its one keyform.
			structured("add angle parameters to the chain", listOf(SelectionTarget.Deformer(loneId), SelectionTarget.Deformer(lastId)), SelectionTarget.Deformer(lastId)) {
				assertEquals(2, session.addBoneAngleParameters(session.angleParameterBones()).size, "each chain bone takes a parameter of its own")
			}

			// The created bones named for the side each rests on, and one of them flipped.
			val boneIds = listOf(keyedId, loneId, lastId, copyId)
			val bonesAsSelected = boneIds.map { boneId -> SelectionTarget.Deformer(boneId) }
			structured("name the bones by side", bonesAsSelected, bonesAsSelected.last()) { assertTrue(session.autoNameSelectedBoneSides(), "the bones off the center line take a side") }

			for (boneId in boneIds) {
				val named = session.model.value
				val headFromOrigin = named.originRelativeX(assertNotNull(bonePoseAt(named, emptyMap(), boneId)).headWorldX)

				if (abs(headFromOrigin) > 1f) {
					assertEquals(if (headFromOrigin > 0f) Side.Left else Side.Right, sideOf(assertNotNull(named.deformerById[boneId]).name), "$boneId rests $headFromOrigin from the line and is named ${named.deformerById[boneId]?.name}")
				}
			}

			val nameBeforeFlip = assertNotNull(session.model.value.deformerById[loneId]).name
			structured("flip a bone's name", listOf(SelectionTarget.Deformer(loneId)), SelectionTarget.Deformer(loneId)) { assertTrue(session.flipSelectedBoneNames(), "the named bone flips") }
			assertEquals(flippedSideName(nameBeforeFlip), session.model.value.deformerById[loneId]?.name)
			println("[bone-create]   named: ${boneIds.map { boneId -> session.model.value.deformerById[boneId]?.name }}")

			val after = session.model.value
			val nesting = { model: PuppetModel -> (boneIds + nestedWarp.id + wrappedWarp.id).associateWith { deformerId -> model.deformerById[deformerId]?.parent } }

			// The CMO3: written for the shape gate and the official editor, then reopened.
			val prepared = prepareCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", 0L, 0)
			println("[bone-create]   export report: ${prepared.report.notices.map { notice -> notice::class.simpleName }}")
			assertTrue(prepared.report.isEmpty, "the export carries the edits whole: ${prepared.report.notices}")
			val exportedBytes = Cmo3.write(prepared.model)
			val exportFile = File("build/bone-create/${file.nameWithoutExtension}BoneCreateExportTest.cmo3")
			exportFile.parentFile.mkdirs()
			exportFile.writeBytes(exportedBytes)
			println("[bone-create]   wrote ${exportFile.absolutePath}")
			val flagLines = CaffCodec.read(exportedBytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content.decodeToString().lines().map { line -> line.trim() }.filter { line -> line.contains("useBoneUi_testImpl") }
			// CMO3: CRotationDeformerSource field useBoneUi_testImpl - true on every rotation deformer, a created one included.
			assertEquals(List(after.deformers.count { deformer -> deformer is Deformer.Rotation }) { """<b xs.n="useBoneUi_testImpl">true</b>""" }, flagLines)
			val reopened = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(exportedBytes, "gate.cmo3", "/art/gate.cmo3")).document).puppet
			assertTrue(assertNotNull(assertIs<Deformer.Rotation>(reopened.deformerById[copyId]).geometryGrid).axes.isEmpty(), "the CMO3 reopens the copy with its one keyform")

			for (boneId in listOf(keyedId, loneId, lastId)) {
				assertEquals(listOf(-45f, 0f, 45f), assertNotNull(assertIs<Deformer.Rotation>(reopened.deformerById[boneId]).geometryGrid).axes.single().keys.toList(), "and $boneId keyed across its own parameter")
			}

			assertEquals(boneIds.map { boneId -> after.deformerById[boneId]?.name }, boneIds.map { boneId -> reopened.deformerById[boneId]?.name }, "the CMO3 reopens each bone under the name it was given, by the id it had")
			assertEquals(nesting(after), nesting(reopened), "the CMO3 reopens the bones and warps nested as the session has them")
			assertNull(reopened.deformerById[middleId], "and without the deleted bone")
			assertSameRig(after, reopened, boneIds, listOf(wrappedWarp.id, nestedWarp.id), movedArt, "the CMO3")

			// The UMA: saved and reopened.
			val umaFile = File(temporaryFolder.root, "created.uma")
			val written = writeUmaDocument(document, UmaModel.create(umamoWriterInfo()), after, AtlasPageBinding(after.atlas, document.textures), JsonObject(emptyMap()), PlatformFile(umaFile))
			assertIs<UmaWriteOutcome.Written>(written, "the save succeeds: ${(written as? UmaWriteOutcome.Failed)?.reason}")
			val umaReopened = assertIs<DocumentLoad.Loaded>(loadDocument(umaFile.readBytes(), umaFile.name, umaFile.path)).document as PuppetDocument
			assertEquals(nesting(after), nesting(umaReopened.puppet), "the UMA reopens the bones and warps nested as the session has them")
			assertEquals(boneIds.map { boneId -> after.deformerById[boneId]?.name }, boneIds.map { boneId -> umaReopened.puppet.deformerById[boneId]?.name }, "under the names they were given")
			assertSameRig(after, umaReopened.puppet, boneIds, listOf(wrappedWarp.id, nestedWarp.id), movedArt, "the UMA")

			// The MOC3: every bone is written, and the wrapped art rests where the session has it.
			val lowered = Moc3Export.toMocDocument(after)

			for (boneId in boneIds) {
				assertTrue(lowered.document.deformers.any { deformer -> deformer.id == boneId.raw }, "the MOC3 carries $boneId")
				assertTrue(lowered.report.notices.none { notice -> notice is ExportNotice.UnsupportedChange && notice.subject == boneId.raw }, "nothing about $boneId is unsupported")
			}

			val mocReopened = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(lowered.document, displayInfo = null))
			val sessionCanvas = restMeshesToCanvasSpace(after).drawables.associateBy { drawable -> drawable.id }
			val mocCanvas = mocReopened.drawables.associateBy { drawable -> drawable.id }
			val compared = movedArt.filter { drawableId -> mocCanvas[drawableId]?.mesh != null }
			val mocDrift = worstDrift(compared.map { drawableId -> sessionCanvas.getValue(drawableId).mesh!!.positions }, compared.map { drawableId -> mocCanvas.getValue(drawableId).mesh!!.positions })
			println("[bone-create]   the MOC3 rests ${compared.size} of ${movedArt.size} drawable(s) under the bones within $mocDrift px")
			assertTrue(compared.isNotEmpty(), "the MOC3 writes the wrapped art")
			assertTrue(mocDrift <= 0.1f, "the MOC3 rests the wrapped art where the session does ($mocDrift px)")
		}

	/**
	 * Asserts [drawableIds] rest in [after] where they rested in [before], and reports how far they stray at each
	 * parameter's extremes.  Nothing bounds that: art put under a bone follows the bone as one piece, where the warp it
	 * was in bent it.
	 *
	 * @param PuppetModel      before      The model before the edit.
	 * @param PuppetModel      after       The model after it.
	 * @param List<DrawableId> drawableIds The art the edit touched.
	 * @param String           edit        The edit, for the messages.
	 */
	private fun assertStayed(before: PuppetModel, after: PuppetModel, drawableIds: List<DrawableId>, edit: String) {
		val restDrift = worstDrift(worldsAt(before, emptyMap(), drawableIds), worldsAt(after, emptyMap(), drawableIds))
		val extremes = before.parameters.flatMap { parameter -> listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max)) }
		val posedDrift = extremes.maxOfOrNull { pose -> worstDrift(worldsAt(before, pose, drawableIds), worldsAt(after, pose, drawableIds)) } ?: 0f
		println("[bone-create]   $edit: ${drawableIds.size} drawable(s) moved at most $restDrift px at rest, $posedDrift px at the extremes")
		assertTrue(restDrift <= 0.1f, "$edit: the art rests where it rested (moved $restDrift px)")
	}

	/**
	 * Asserts every bone both models hold rests in [after] with its head and tail where [before] has them.
	 *
	 * @param PuppetModel before The model before the edit.
	 * @param PuppetModel after  The model after it.
	 * @param String      edit   The edit, for the messages.
	 */
	private fun assertBonesStayed(before: PuppetModel, after: PuppetModel, edit: String) {
		val ends = { model: PuppetModel, boneId: DeformerId -> bonePoseAt(model, emptyMap(), boneId)?.let { pose -> floatArrayOf(pose.headWorldX, pose.headWorldZ, pose.tailWorldX, pose.tailWorldZ) } }
		val kept = after.deformers.filterIsInstance<Deformer.Rotation>().map { bone -> bone.id }.filter { boneId -> ends(before, boneId) != null }
		val drift = worstDrift(kept.map { boneId -> ends(before, boneId)!! }, kept.map { boneId -> assertNotNull(ends(after, boneId), "$edit: $boneId is still drawn") })
		println("[bone-create]   $edit: ${kept.size} bone(s) moved at most $drift px at rest")
		assertTrue(drift <= 1e-2f, "$edit: every bone rests where it rested (moved $drift px)")
	}

	/**
	 * Asserts [reopened] draws the bones, the warps under them, and the art where [after] does: at rest, and with each
	 * parameter at its minimum and its maximum.
	 *
	 * @param PuppetModel      after    The session's model.
	 * @param PuppetModel      reopened The reopened model.
	 * @param List<DeformerId> boneIds  The created bones.
	 * @param List<DeformerId> warpIds  The warps they carry.
	 * @param List<DrawableId> art      The art under them.
	 * @param String           format   What was reopened.
	 */
	private fun assertSameRig(after: PuppetModel, reopened: PuppetModel, boneIds: List<DeformerId>, warpIds: List<DeformerId>, art: List<DrawableId>, format: String) {
		val poses = listOf(emptyMap<ParameterId, Float>()) + after.parameters.flatMap { parameter -> listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max)) }
		var boneDrift = 0f
		var latticeDrift = 0f
		var artDrift = 0f

		for (pose in poses) {
			for (boneId in boneIds) {
				val sessionBone = bonePoseAt(after, pose, boneId)
				val reopenedBone = bonePoseAt(reopened, pose, boneId)
				assertEquals(sessionBone == null, reopenedBone == null, "$format: $boneId is drawn at $pose exactly when the session draws it")

				if (sessionBone != null && reopenedBone != null) {
					boneDrift =
						maxOf(
							boneDrift,
							worstDrift(
								listOf(floatArrayOf(sessionBone.headWorldX, sessionBone.headWorldZ, sessionBone.tailWorldX, sessionBone.tailWorldZ)),
								listOf(floatArrayOf(reopenedBone.headWorldX, reopenedBone.headWorldZ, reopenedBone.tailWorldX, reopenedBone.tailWorldZ)),
							),
						)
				}
			}

			for (warpId in warpIds) {
				val sessionLattice = warpLatticeAt(after, pose, warpId)?.world
				val reopenedLattice = warpLatticeAt(reopened, pose, warpId)?.world
				assertEquals(sessionLattice == null, reopenedLattice == null, "$format: $warpId is drawn at $pose exactly when the session draws it")

				if (sessionLattice != null && reopenedLattice != null) {
					latticeDrift = maxOf(latticeDrift, worstDrift(listOf(sessionLattice), listOf(reopenedLattice)))
				}
			}

			artDrift = maxOf(artDrift, worstDrift(worldsAt(after, pose, art), worldsAt(reopened, pose, art)))
		}

		println("[bone-create]   $format reopens with the bones within $boneDrift px, the warps under them within $latticeDrift px, and the art within $artDrift px over ${poses.size} poses")
		assertTrue(boneDrift <= 1e-2f, "$format: the bones reopen where the session has them ($boneDrift px)")
		assertTrue(latticeDrift <= 1e-2f, "$format: the warps under the bones reopen where the session has them ($latticeDrift px)")
		assertTrue(artDrift <= 1e-2f, "$format: the art reopens where the session has it ($artDrift px)")
	}

	/**
	 * Every drawable with a mesh under [deformerId], at any depth.
	 *
	 * @param PuppetModel model      The model.
	 * @param DeformerId  deformerId The deformer.
	 * @return List<DrawableId> The drawables.
	 */
	private fun subtreeArt(model: PuppetModel, deformerId: DeformerId): List<DrawableId> =
		model.drawables
			.filter { drawable -> drawable.mesh != null && drawable.parentDeformerId?.let { parentId -> model.deformerChain(parentId).any { ancestor -> ancestor.id == deformerId } } == true }
			.map { drawable -> drawable.id }

	/**
	 * The drawables' world positions at [pose].
	 *
	 * @param PuppetModel      model       The model.
	 * @param Map              pose        The pose.
	 * @param List<DrawableId> drawableIds The drawables.
	 * @return List<FloatArray> Each one's world positions, in the order given.
	 */
	private fun worldsAt(model: PuppetModel, pose: Map<ParameterId, Float>, drawableIds: List<DrawableId>): List<FloatArray> = captureDrawableWorlds(model, pose, drawableIds).map { geometry -> geometry.world }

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