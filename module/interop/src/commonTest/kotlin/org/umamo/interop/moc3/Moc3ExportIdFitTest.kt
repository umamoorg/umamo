package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.Sections
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests MOC3 §5.4 64-byte id truncation, collision disambiguation, and cdi3 id alignment.
 *
 * Uses synthetic over-long ids because corpus models contain only short editor-generated ids.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.4</a>
 */
class Moc3ExportIdFitTest {
	/** A name whose UTF-8 form runs well past the record, so every mesh below has to be shortened. */
	private val overlongStem = "あ".repeat(40)

	/**
	 * Builds a one-triangle drawable with no keyforms, parented to [partId].
	 *
	 * @param String id     The drawable's model id.
	 * @param PartId partId Its owning part.
	 * @return Drawable The drawable.
	 */
	private fun drawable(
		id: String,
		partId: PartId,
	): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			// Bound to a page, so the only notice a rig here can raise is about its ids.
			texturePage = 0,
			mesh =
				DrawableMesh.withLocalEqualToCanvas(
					positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
					uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
					indices = intArrayOf(0, 1, 2),
				),
			geometryGrid = null,
		)

	/**
	 * A rig whose drawables carry [ids], all under one part.
	 *
	 * @param List<String> ids The drawable ids, in model order.
	 * @return PuppetModel The rig.
	 */
	private fun puppetWithDrawableIds(ids: List<String>): PuppetModel {
		val partId = PartId("Part1")
		val drawables = ids.map { id -> drawable(id, partId) }

		return PuppetModel(
			parameters = emptyList(),
			parts = listOf(Part(id = partId, name = "Part1", children = drawables.map { OrgChild.Drawable(it.id) })),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 100f,
			canvasHeight = 100f,
		)
	}

	/**
	 * Two ids differing only past the record width must be disambiguated while staying within the limit.
	 */
	@Test
	fun idsTruncatingOntoEachOtherAreDisambiguated() {
		val lowered =
			Moc3Export.toMocDocument(
				puppetWithDrawableIds(listOf(overlongStem + "左", overlongStem + "右")),
				MocVersion.V50,
			)

		val writtenIds = lowered.document.artMeshes.map { artMesh -> artMesh.id }
		assertEquals(2, writtenIds.toSet().size, "the two drawables were written under one id: $writtenIds")

		for (writtenId in writtenIds) {
			assertTrue(
				writtenId.encodeToByteArray().size < Sections.ID_STRIDE,
				"\"$writtenId\" does not fit a ${Sections.ID_STRIDE}-byte id record",
			)
		}

		// Notices cite the model id; the notice reason holds the written id.
		val subjects =
			lowered.report.notices
				.filterIsInstance<ExportNotice.UnsupportedChange>()
				.filter { notice -> notice.category == ExportEntityCategory.Drawable }
				.map { notice -> notice.subject }
		assertEquals(listOf(overlongStem + "左", overlongStem + "右"), subjects, "both shortenings were reported")
	}

	/**
	 * A shortened id must not collide with an id that already fits verbatim.
	 */
	@Test
	fun aShortenedIdNeverTakesAnIdSomethingElseHoldsOutright() {
		val overlong = "A".repeat(Sections.ID_STRIDE + 20)
		val truncated = "A".repeat(Sections.ID_STRIDE - 1)
		val lowered = Moc3Export.toMocDocument(puppetWithDrawableIds(listOf(overlong, truncated)), MocVersion.V50)

		val writtenIds = lowered.document.artMeshes.map { artMesh -> artMesh.id }
		assertEquals(truncated, writtenIds[1], "the id that fits was written verbatim")
		assertTrue(writtenIds[0] != truncated, "the shortened id took a name that was already spoken for")
	}

	/**
	 * Sidecar `cdi3.json` entries must use the written MOC3 ids so display names survive round trip.
	 */
	@Test
	fun theCdi3NamesTheIdsTheMocWasWrittenWith() {
		val bundle =
			Moc3Sidecars.bundle(
				puppetWithDrawableIds(listOf(overlongStem + "左", overlongStem + "右")),
				basename = "rig",
				version = MocVersion.V50,
				pages = emptyList(),
			)

		val mocFile = bundle.files.first { file -> file.name == bundle.mocFileName }
		val displayInfoFile = bundle.files.first { file -> file.name == "rig.cdi3.json" }
		val writtenIds = Moc3.read(mocFile.bytes).artMeshes.map { artMesh -> artMesh.id }
		val displayInfo = Moc3.readCdi3(displayInfoFile.bytes.decodeToString())

		assertEquals(
			writtenIds,
			displayInfo.artMeshes.orEmpty().map { artMesh -> artMesh.id },
			"the cdi3 names drawables the moc does not contain",
		)
		// Display names survive re-import under the shortened ids.
		val reimported = Moc3Import.fromMocDocument(Moc3.read(mocFile.bytes), displayInfo)
		assertEquals(
			setOf(overlongStem + "左", overlongStem + "右"),
			reimported.drawables.mapTo(HashSet()) { drawable -> drawable.name },
			"a shortened drawable lost its display name",
		)
	}

	/**
	 * Sidecar `cdi3.json` omits dropped drawables and sketch parts so shortened ids cannot collide with them.
	 */
	@Test
	fun theCdi3OmitsObjectsTheExportDropped() {
		val overlong = "A".repeat(Sections.ID_STRIDE + 20)
		val truncated = "A".repeat(Sections.ID_STRIDE - 1)
		val partId = PartId("Part1")
		val kept = drawable(overlong, partId)
		// Mesh-less, so the eligibility pass drops it before the plan is built.
		val dropped = drawable(truncated, partId).copy(mesh = null)
		val sketchPartId = PartId("Sketch")
		val puppet =
			PuppetModel(
				parameters = emptyList(),
				parts =
					listOf(
						Part(id = partId, name = "Part1", children = listOf(OrgChild.Drawable(kept.id), OrgChild.Drawable(dropped.id))),
						Part(id = sketchPartId, name = "Sketch", children = emptyList(), isSketch = true),
					),
				deformers = emptyList(),
				drawables = listOf(kept, dropped),
				rootChildren = listOf(OrgChild.Part(partId), OrgChild.Part(sketchPartId)),
				rootPartId = null,
				canvasWidth = 100f,
				canvasHeight = 100f,
			)

		val bundle = Moc3Sidecars.bundle(puppet, basename = "rig", version = MocVersion.V50, pages = emptyList())
		val displayInfo = Moc3.readCdi3(bundle.files.first { file -> file.name == "rig.cdi3.json" }.bytes.decodeToString())

		assertEquals(
			listOf(truncated),
			displayInfo.artMeshes.orEmpty().map { artMesh -> artMesh.id },
			"the cdi3 names a drawable the moc does not contain",
		)
		assertEquals(overlong, displayInfo.artMeshes.orEmpty().single().name, "the entry is the kept mesh's, not the dropped one's")
		assertEquals(
			listOf("Part1"),
			displayInfo.parts.map { part -> part.id },
			"the cdi3 names a sketch part the bake leaves out",
		)
	}

	/** An id that fits is written verbatim and raises nothing. */
	@Test
	fun idsThatFitAreWrittenVerbatimAndReportNothing() {
		val lowered = Moc3Export.toMocDocument(puppetWithDrawableIds(listOf("ArtMesh1", "ArtMesh2")), MocVersion.V50)

		assertEquals(listOf("ArtMesh1", "ArtMesh2"), lowered.document.artMeshes.map { artMesh -> artMesh.id })
		assertEquals(emptyList(), lowered.report.notices, "a rig within the record width has nothing to report")
	}
}