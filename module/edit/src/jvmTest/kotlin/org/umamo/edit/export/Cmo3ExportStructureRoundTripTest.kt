package org.umamo.edit.export

import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.PastedObjects
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.pasteLandingFor
import org.umamo.edit.clipboard.withObjectsPasted
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.withMeshTopologyEdit
import org.umamo.edit.parameter.withParameterCreated
import org.umamo.edit.parameter.withParameterDeleted
import org.umamo.edit.parameter.withParameterGroupCreated
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.structure.withObjectsDuplicated
import org.umamo.edit.structure.withPartDeleted
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.edit
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The structural-synthesis gate: created and deleted parameters, created parameter groups,
 * duplicated and deleted drawables, deleted parts/deformers, and mesh topology edits reconcile
 * onto the CMO3 graph and survive an export/re-import.  A duplicated drawable's textureSourceId is
 * editor-only state (the re-imported file binds the atlas by the drawable's own id), and
 * rebuilt/duplicated forms follow the delta-vs-absolute bounded-ULP tier, so those two residues
 * are tolerated where noted.
 */
class Cmo3ExportStructureRoundTripTest {
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	/** Where the files worth opening in the official editor are kept. */
	private val exportDirectory = File("build/duplicate-export")

	private class RoundTrip(
		val edited: PuppetModel,
		val reimported: PuppetModel,
		val report: ExportReport,
	)

	/**
	 * Applies [edit] to the puppet of [file], exports it, and reads the export back.
	 *
	 * @param File     file   The CMO3 file.
	 * @param String?  keptAs What to call the written file under [exportDirectory], or null to keep none.
	 * @param Function edit   The edit under test.
	 * @return RoundTrip The edited and reimported models and the export's report.
	 */
	private fun roundTrip(file: File, keptAs: String? = null, edit: (PuppetModel) -> PuppetModel): RoundTrip {
		val cmo3 = Cmo3.read(file.readBytes())
		val modelSource = cmo3.root as? CModelSource ?: error("${file.name}: root is not a CModelSource")
		val edited = edit(Cmo3Import.fromModelSource(modelSource))
		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)

		if (keptAs != null) {
			exportDirectory.mkdirs()
			File(exportDirectory, "${file.nameWithoutExtension}${keptAs}ExportTest.cmo3").writeBytes(written)
		}

		val reimportedSource = Cmo3.read(written).root as? CModelSource ?: error("re-read root is not a CModelSource")

		return RoundTrip(edited, Cmo3Import.fromModelSource(reimportedSource), report)
	}

	private fun assertLossless(result: RoundTrip, label: String, expected: (ExportNotice) -> Boolean = { false }) {
		val unexpected = result.report.notices.filterNot(expected)
		assertTrue(unexpected.isEmpty(), "$label: expected no notices, got $unexpected")
		val residual = diffPuppetModels(result.reimported, result.edited)
		assertTrue(residual.isEmpty, "$label: edits lost through export/import: $residual")
	}

	/**
	 * Asserts a clean round trip except the tolerated per-drawable residues: TEXTURE_SOURCE
	 * (editor-only state) and bounded-ULP GEOMETRY/BLEND_SHAPES drift on [drawableIds].  The export
	 * report may carry WeldDivergence (a topology edit leaves the imported weld by definition) but
	 * nothing else; the geometry grid and every edited cell must survive - a vanished grid or cell
	 * is loss, not drift.
	 *
	 * @param RoundTrip       result      The edited/reimported model pair and export report under test.
	 * @param Set<DrawableId> drawableIds The drawables allowed to carry the tolerated residues.
	 * @param String          label       Test-scenario label used in assertion failure messages.
	 */
	private fun assertLosslessExceptDrawableResidue(result: RoundTrip, drawableIds: Set<DrawableId>, label: String) {
		assertTrue(
			result.report.notices.all { notice -> notice is ExportNotice.WeldDivergence },
			"$label: unexpected notices ${result.report.notices}",
		)

		for (drawableId in drawableIds) {
			val editedGrid = result.edited.drawables.first { it.id == drawableId }.geometryGrid
			val reimportedGrid = result.reimported.drawables.first { it.id == drawableId }.geometryGrid
			assertTrue(
				(editedGrid == null) == (reimportedGrid == null),
				"$label: geometry grid presence of ${drawableId.raw} changed through the round trip",
			)

			if (editedGrid != null && reimportedGrid != null) {
				val reimportedByCoordinate =
					reimportedGrid.cells.associate { cell -> cell.coordinate.toList() to cell.form.positionDeltas }
				var maxComponentDifference = 0f

				for (cell in editedGrid.cells) {
					val reimportedDeltas = reimportedByCoordinate[cell.coordinate.toList()]
					assertTrue(reimportedDeltas != null, "$label: cell ${cell.coordinate.toList()} of ${drawableId.raw} vanished")

					for (component in cell.form.positionDeltas.indices) {
						maxComponentDifference =
							maxOf(
								maxComponentDifference,
								abs(cell.form.positionDeltas[component] - reimportedDeltas[component]),
							)
					}
				}

				assertTrue(maxComponentDifference < 1e-3f, "$label: geometry of ${drawableId.raw} drifted by $maxComponentDifference")
			}
		}

		val residual = diffPuppetModels(result.reimported, result.edited)

		if (residual.isEmpty) {
			return
		}

		val tolerated = setOf(DrawableField.TEXTURE_SOURCE, DrawableField.GEOMETRY, DrawableField.BLEND_SHAPES)
		val onlyToleratedResidue =
			residual.parameters.isEmpty() &&
				residual.parameterGroups.isEmpty() &&
				residual.parts.isEmpty() &&
				residual.deformers.isEmpty() &&
				residual.glues.isEmpty() &&
				residual.document.isEmpty() &&
				residual.drawables.all { entityDiff ->
					entityDiff is EntityDiff.Changed &&
						entityDiff.id in drawableIds &&
						tolerated.containsAll(
							entityDiff.fields,
						)
				}
		assertTrue(onlyToleratedResidue, "$label: unexpected residual $residual")
	}

	private fun sampleOrSkip(): File = sample ?: skipTest("cmo3.sample not present; skipping structure round-trip test")

	private fun mainXmlOf(cmo3Bytes: ByteArray): ByteArray = CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content

	@Test
	fun parameterCreateAndDeleteSurviveRoundTrip() {
		val file = sampleOrSkip()
		var deletedId: String? = null
		val result =
			roundTrip(file) { puppet ->
				var model = puppet.withParameterCreated(ParameterId("UmamoTestParam"), "Umamo Test Param")
				// Delete a parameter nothing keys on, so the delete is a pure set-membership change.
				val referenced =
					buildSet {
						for (drawable in model.drawables) {
							drawable.geometryGrid?.axes?.forEach { add(it.parameterId) }
							drawable.channelGrids.gridsByChannel.values.forEach { grid -> grid.axes.forEach { add(it.parameterId) } }
							drawable.blendShapes.forEach { add(it.parameterId) }
						}

						for (deformer in model.deformers) {
							deformer.channelGrids.gridsByChannel.values.forEach { grid -> grid.axes.forEach { add(it.parameterId) } }
						}

						model.parameterLinks.forEach {
							add(it.horizontal)
							add(it.vertical)
						}
					}
				val victim = model.parameters.firstOrNull { it.id !in referenced && it.id.raw != "UmamoTestParam" }

				if (victim != null) {
					deletedId = victim.id.raw
					model = model.withParameterDeleted(victim.id)
				}

				model
			}
		// Physics the file retained may still read or drive the victim (EricaTamamo's ParamAngleZ feeds 43
		// settings): Umamo writes physics back as it was, and the one notice it owes is that report.
		assertLossless(result, "parameter create/delete") { notice ->
			notice is ExportNotice.UnsupportedChange && notice.subject == deletedId && notice.reason is ExportNoticeReason.PhysicsNamesDeletedParameter
		}
	}

	@Test
	fun parameterGroupCreateSurvivesRoundTrip() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				puppet.withParameterGroupCreated(ParameterGroupId("UmamoTestGroup"), "Umamo Test Group")
			}
		assertLossless(result, "parameter group create")
	}

	@Test
	fun drawableDuplicateSurvivesRoundTrip() {
		val file = sampleOrSkip()
		var duplicateId: DrawableId? = null
		val result =
			roundTrip(file) { puppet ->
				val sourceDrawable = puppet.drawables.first { it.mesh != null }
				val duplicated = puppet.withObjectsDuplicated(listOf(SelectionTarget.Drawable(sourceDrawable.id))) ?: error("duplicate refused")
				duplicateId = duplicated.drawableCopies.getValue(sourceDrawable.id)
				duplicated.model
			}
		assertLosslessExceptDrawableResidue(result, setOf(duplicateId!!), "drawable duplicate")
	}

	/**
	 * Two glued meshes, and a drawable with a mask of its own, duplicated together: every copy is new to the file, so
	 * the export has to resolve a mask and a glue between objects it creates in the same pass.
	 */
	@Test
	fun masksAndGlueAmongDuplicatesSurviveRoundTrip() {
		val file = sampleOrSkip()
		var glued: Pair<DrawableId, DrawableId>? = null
		var clipped: DrawableId? = null
		var mask: DrawableId? = null
		var copies: Map<DrawableId, DrawableId> = emptyMap()
		val result =
			roundTrip(file, keptAs = "MaskAndGlue") { puppet ->
				val meshes = puppet.drawables.filter { drawable -> drawable.mesh != null }.associateBy { drawable -> drawable.id }
				val glue =
					puppet.glues.firstOrNull { candidate -> candidate.meshA in meshes && candidate.meshB in meshes }
						?: skipTest("${file.name} holds no glue; skipping the mask and glue duplicate round trip")
				val (clippedId, maskId) =
					meshes.values.firstNotNullOfOrNull { drawable -> drawable.maskedBy.firstOrNull(meshes::containsKey)?.let { found -> drawable.id to found } }
						?: skipTest("${file.name} holds no masked drawable; skipping the mask and glue duplicate round trip")
				val sources = setOf(glue.meshA, glue.meshB, clippedId, maskId)
				val duplicated = puppet.withObjectsDuplicated(sources.map { id -> SelectionTarget.Drawable(id) }) ?: error("duplicate refused")
				glued = glue.meshA to glue.meshB
				clipped = clippedId
				mask = maskId
				copies = duplicated.drawableCopies
				duplicated.model
			}
		assertLosslessExceptDrawableResidue(result, copies.values.toSet(), "mask and glue duplicate")

		val reopened = result.reimported.drawables.associateBy { drawable -> drawable.id }
		val originalMasks = reopened.getValue(clipped!!).maskedBy
		val copiedMasks = reopened.getValue(copies.getValue(clipped)).maskedBy
		assertTrue(mask!! in originalMasks, "the original stays clipped by the original mask")
		assertEquals(originalMasks.map { id -> copies[id] ?: id }, copiedMasks, "the copy is clipped by the mask's copy, and by the masks that were not copied")

		val (meshA, meshB) = glued!!
		val pairsBetween = { first: DrawableId, second: DrawableId ->
			result.reimported.glues
				.filter { glue -> glue.meshA == first && glue.meshB == second }
				.map { glue -> glue.pairs.map { pair -> listOf(pair.indexA, pair.indexB, pair.weightA, pair.weightB) } }
		}
		assertTrue(pairsBetween(meshA, meshB).isNotEmpty(), "the originals stay glued")
		assertEquals(pairsBetween(meshA, meshB), pairsBetween(copies.getValue(meshA), copies.getValue(meshB)), "and the copies are glued to each other at the same vertices")
	}

	@Test
	fun boneDuplicateSurvivesRoundTrip() {
		val file = sampleOrSkip()
		var sourceId: DeformerId? = null
		var copyId: DeformerId? = null
		val result =
			roundTrip(file) { puppet ->
				// A keyed bone, so the copy carries a grid of its own onto the retained graph.
				val source =
					puppet.deformers.filterIsInstance<Deformer.Rotation>().firstOrNull { rotation -> rotation.geometryGrid?.axes?.isNotEmpty() == true }
						?: skipTest("${file.name} holds no keyed bone; skipping the bone duplicate round trip")
				val duplicated = puppet.withObjectsDuplicated(listOf(SelectionTarget.Deformer(source.id))) ?: error("duplicate refused")
				sourceId = source.id
				copyId = duplicated.deformerCopies.getValue(source.id)
				duplicated.model
			}
		assertLossless(result, "bone duplicate")
		val source = result.reimported.deformers.single { deformer -> deformer.id == sourceId } as Deformer.Rotation
		val copy = result.reimported.deformers.single { deformer -> deformer.id == copyId } as Deformer.Rotation
		assertEquals(source.parent, copy.parent, "the copy reopens under its source's parent")
		assertEquals(source.length, copy.length, "with its source's length")
		assertEquals(source.geometryGrid!!.cells.map { cell -> cell.form.angle }, copy.geometryGrid!!.cells.map { cell -> cell.form.angle }, "and its source's keyed angles")
	}

	/**
	 * Two glued meshes, a keyed warp, and a keyed bone pasted into a part none of them came from, so each copy goes where
	 * its original is not.
	 */
	@Test
	fun objectsPastedIntoAnotherPartSurviveRoundTrip() {
		val file = sampleOrSkip()
		var into: PartId? = null
		var pasted: PastedObjects? = null
		val result =
			roundTrip(file, keptAs = "PastedObjects") { puppet ->
				val meshes = puppet.drawables.filter { drawable -> drawable.mesh != null }.mapTo(HashSet()) { drawable -> drawable.id }
				val glue =
					puppet.glues.firstOrNull { candidate -> candidate.meshA in meshes && candidate.meshB in meshes }
						?: skipTest("${file.name} holds no glue; skipping the paste round trip")
				val warp =
					puppet.deformers.firstOrNull { deformer -> deformer is Deformer.Warp && deformer.geometryGrid?.axes?.isNotEmpty() == true }
						?: skipTest("${file.name} holds no keyed warp; skipping the paste round trip")
				val bone =
					puppet.deformers.firstOrNull { deformer -> deformer is Deformer.Rotation && deformer.geometryGrid?.axes?.isNotEmpty() == true }
						?: skipTest("${file.name} holds no keyed bone; skipping the paste round trip")
				val welded = setOf<OrgChild>(OrgChild.Drawable(glue.meshA), OrgChild.Drawable(glue.meshB))
				val part =
					puppet.parts.firstOrNull { candidate -> candidate.id != puppet.rootPartId && candidate.children.isNotEmpty() && candidate.children.none(welded::contains) }
						?: skipTest("${file.name} holds no other part; skipping the paste round trip")
				into = part.id
				puppet
					.pasted(puppet.objectCopyOf(listOf(SelectionTarget.Drawable(glue.meshA), SelectionTarget.Drawable(glue.meshB), SelectionTarget.Deformer(warp.id), SelectionTarget.Deformer(bone.id))) ?: error("nothing to copy"), active = SelectionTarget.Part(part.id))
					.also { made -> pasted = made }
					.model
			}
		val made = pasted!!
		assertLosslessExceptDrawableResidue(result, made.drawableCopies.values.toSet(), "objects pasted into another part")

		val children = result.reimported.partById.getValue(into!!).children
		assertEquals(made.drawableCopies.values.toSet(), children.takeLast(2).map { child -> (child as OrgChild.Drawable).id }.toSet(), "the pasted meshes reopen at the end of the part")
		assertEquals(2, made.deformerCopies.values.count(result.reimported.deformerById::containsKey), "and the warp and the bone reopen")
	}

	/**
	 * A part with a part in it, copied while it draws as one layer with a keyed opacity and two masks, one of them its own
	 * art, and pasted after those settings were undone.  The file's own part never has them, so all of that is in the parts
	 * the export makes for the copies.
	 */
	@Test
	fun aPastedPartSurvivesRoundTrip() {
		val file = sampleOrSkip()
		var original: PartId? = null
		var masks: List<DrawableId> = emptyList()
		var pasted: PastedObjects? = null
		val result =
			roundTrip(file, keptAs = "PastedPart") { puppet ->
				val source =
					puppet.parts
						.filter { part -> part.id != puppet.rootPartId }
						.mapNotNull { part -> puppet.objectCopyOf(listOf(SelectionTarget.Part(part.id))) }
						.filter { copy -> copy.model.parts.size > 1 && copy.model.drawables.any { drawable -> drawable.mesh != null } }
						.minByOrNull { copy -> copy.model.drawables.size }
						?: skipTest("${file.name} holds no part with a part in it; skipping the pasted part round trip")
				val partId = (source.active as SelectionTarget.Part).id
				val inside = source.model.drawables.first { drawable -> drawable.mesh != null }.id
				val outside = puppet.drawables.first { drawable -> drawable.mesh != null && SelectionTarget.Drawable(drawable.id) !in source.targets }.id
				val axis = puppet.parameters.first { parameter -> parameter.max - parameter.min >= 1f }
				val opacity =
					KeyformGrid(
						listOf(KeyformAxis(axis.id, floatArrayOf(axis.min, axis.max))),
						listOf(KeyformCell(intArrayOf(0), ChannelValue.Scalar(1f) as ChannelValue), KeyformCell(intArrayOf(1), ChannelValue.Scalar(0.25f) as ChannelValue)),
					)
				original = partId
				masks = listOf(inside, outside)
				val layered =
					puppet.copy(
						parts =
							puppet.parts.map { part ->
								if (part.id == partId) {
									part.copy(
										groupMode = PartGroupMode.Isolated,
										channelGrids = ChannelGrids(part.channelGrids.gridsByChannel + (FormChannel.OPACITY to opacity)),
										composite = part.composite.copy(maskedBy = masks),
									)
								} else {
									part
								}
							},
					)
				val target = SelectionTarget.Part(partId)
				puppet
					.pasted(layered.objectCopyOf(listOf(target)) ?: error("nothing to copy"), active = target)
					.also { made -> pasted = made }
					.model
			}
		val made = pasted!!
		assertLosslessExceptDrawableResidue(result, made.drawableCopies.values.toSet(), "pasted part")

		val reopened = result.reimported.partById
		val copy = reopened.getValue(made.partCopies.getValue(original!!))
		assertEquals(PartGroupMode.Isolated, copy.groupMode)
		assertEquals(result.edited.partById.getValue(original).groupMode, reopened.getValue(original).groupMode, "the original part stays as the file has it")
		assertEquals(listOf(made.drawableCopies.getValue(masks[0]), masks[1]), copy.composite.maskedBy, "clipped by the copy of its own art and by the art outside it")
		assertEquals(listOf<ChannelValue>(ChannelValue.Scalar(1f), ChannelValue.Scalar(0.25f)), copy.channelGrids[FormChannel.OPACITY]?.cells?.map { cell -> cell.form }, "with its opacity keyed")
		assertEquals(reopened.getValue(original).children.size, copy.children.size, "and holding as much as the original")
	}

	/** What a cut and a paste leave is what was there, so the file gets no part or mesh made anew. */
	@Test
	fun aPartCutAndPastedBackIsTheSamePartInTheFile() {
		val file = sampleOrSkip()
		var cutParts: List<PartId> = emptyList()
		var cutDrawables: Set<DrawableId> = emptySet()
		var namesBefore: List<Map<out Any, String>> = emptyList()
		val result =
			roundTrip(file) { puppet ->
				val source =
					puppet.parts
						.filter { part -> part.id != puppet.rootPartId }
						.mapNotNull { part -> puppet.objectCopyOf(listOf(SelectionTarget.Part(part.id))) }
						.firstOrNull { copy -> copy.model.drawables.any { drawable -> drawable.mesh != null } }
						?: skipTest("${file.name} holds no part with art in it; skipping the cut and paste round trip")
				val without = puppet.withPartDeleted((source.active as SelectionTarget.Part).id, cascade = true)
				cutParts = source.model.parts.map { part -> part.id }
				cutDrawables = source.model.drawables.mapTo(LinkedHashSet()) { drawable -> drawable.id }
				namesBefore = puppet.partAndDrawableNames()
				assertTrue(cutParts.none(without.partById::containsKey), "probe: the part is gone")
				without.pasted(source, active = null).model
			}
		assertLosslessExceptDrawableResidue(result, cutDrawables, "cut and pasted part")
		assertTrue(cutParts.all(result.reimported.partById::containsKey) && result.reimported.drawables.map { drawable -> drawable.id }.containsAll(cutDrawables), "everything reopens under the id it had")
		assertEquals(namesBefore, result.reimported.partAndDrawableNames(), "and under the name it had, one it shares with other objects included")
	}

	private fun PuppetModel.partAndDrawableNames(): List<Map<out Any, String>> = listOf(parts.associate { part -> part.id to part.name }, drawables.associate { drawable -> drawable.id to drawable.name })

	/**
	 * This model with [objects] pasted, none of whose parents is gone.
	 *
	 * @param ObjectCopy       objects The copied objects.
	 * @param SelectionTarget? active  The active object, which says where the paste goes, or null for none.
	 * @return PastedObjects The paste.
	 */
	private fun PuppetModel.pasted(objects: ObjectCopy, active: SelectionTarget?): PastedObjects =
		withObjectsPasted(objects, pasteLandingFor(objects, active, emptyMap())) { _, _, removedId -> error("no parent is gone, got ${removedId.raw}") }

	@Test
	fun drawableDeleteSurvivesRoundTrip() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				puppet.withDrawableDeleted(puppet.drawables.first().id)
			}
		assertLossless(result, "drawable delete")
	}

	/**
	 * The export prunes the shared pool once after its deletions, so the written file holds nothing a
	 * second prune would drop.  Without that prune the deleted drawable's pooled objects stay in the file.
	 */
	@Test
	fun aDeleteLeavesNothingUnreachableInTheSharedPool() {
		val file = sampleOrSkip()
		val cmo3 = Cmo3.read(file.readBytes())
		val modelSource = cmo3.root as? CModelSource ?: error("${file.name}: root is not a CModelSource")
		val puppet = Cmo3Import.fromModelSource(modelSource)
		Cmo3Export.apply(puppet.withDrawableDeleted(puppet.drawables.first().id), cmo3)
		val exported = Cmo3.write(cmo3)
		val prunedAgain = Cmo3.read(exported)
		prunedAgain.edit().pruneUnreachableShared()

		assertContentEquals(mainXmlOf(exported), mainXmlOf(Cmo3.write(prunedAgain)), "a second prune changed the written document")
	}

	@Test
	fun partAndDeformerDeleteSurviveRoundTrip() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				// A leaf part (no sub-parts) keeps the cascade small; any deformer exercises the
				// transform-tree removal.
				val leafPart =
					puppet.parts.firstOrNull { part -> part.children.none { it is OrgChild.Part } }
				var model = puppet

				if (leafPart != null) {
					model = model.withPartDeleted(leafPart.id, cascade = true)
				}

				model.deformers.firstOrNull()?.let { deformer ->
					model = model.withDeformerDeleted(deformer.id, localPositionsByDrawable = emptyMap())
				}
				model
			}
		assertLossless(result, "part/deformer delete")
	}

	@Test
	fun topologyMergeSurvivesRoundTrip() {
		val file = sampleOrSkip()
		var editedId: DrawableId? = null
		val result =
			roundTrip(file) { puppet ->
				val drawable =
					puppet.drawables.first { it.mesh != null && it.mesh!!.vertexCount >= 4 && it.mesh!!.indices.isNotEmpty() }
				editedId = drawable.id
				val mesh = drawable.mesh!!
				// Merge the first triangle's first two vertices - a real topology reduction.
				val topologyResult =
					MeshTopologyOps.mergeVertices(mesh, listOf(mesh.indices[0], mesh.indices[1]), MergeTarget.AtCenter)
						?: error("merge refused")
				puppet.withMeshTopologyEdit(drawable.id, topologyResult.edit)
			}
		assertLosslessExceptDrawableResidue(result, setOf(editedId!!), "topology merge")
	}
}