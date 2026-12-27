package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3GraphIndex
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.partByDrawable
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A CMO3 says twice which part holds a drawable, a part, a deformer, or a glue: the part lists it in
 * `_childGuids`, and it names the part in `parentGuid`.  Every file the editor writes has the two agree, so
 * every export must, whatever was added, moved, or dissolved.
 */
class Cmo3PartMembershipExportTest {
	private val body = PartId("PartBody")
	private val arm = PartId("PartArm")
	private val hand = PartId("PartHand")

	private val torso = DrawableId("ArtMeshTorso")
	private val sleeve = DrawableId("ArtMeshSleeve")
	private val cuff = DrawableId("ArtMeshCuff")
	private val palm = DrawableId("ArtMeshPalm")
	private val elbow = DeformerId("BoneElbow")

	/** Body holds the arm and the torso, the arm holds the hand, the elbow, and a glued sleeve and cuff, and the hand holds the palm. */
	private fun puppet(): PuppetModel {
		val drawables = listOf(torso, sleeve, cuff, palm).mapIndexed { column, drawableId -> quad(drawableId, 2f * column) }

		return PuppetModel(
			parameters = emptyList(),
			parts =
				listOf(
					Part(body, "Body", children = listOf(OrgChild.Part(arm), OrgChild.Drawable(torso))),
					Part(arm, "Arm", children = listOf(OrgChild.Part(hand), OrgChild.Drawable(sleeve), OrgChild.Drawable(cuff))),
					Part(hand, "Hand", children = listOf(OrgChild.Drawable(palm))),
				),
			deformers =
				listOf(
					Deformer.Rotation(
						id = elbow,
						name = "Elbow",
						parent = null,
						partId = arm,
						baseAngle = 0f,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(4f, 2f, 0f, 1f)))),
						length = 2f,
					),
				),
			drawables = drawables,
			rootChildren = listOf(OrgChild.Part(body)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			glues = listOf(Glue(sleeve, cuff, listOf(GluePair(1, 0, 0.5f, 0.5f), GluePair(2, 3, 0.5f, 0.5f)))),
		)
	}

	private fun quad(drawableId: DrawableId, left: Float): Drawable {
		val positions = floatArrayOf(left, 0f, left + 2f, 0f, left + 2f, 4f, left, 4f)

		return Drawable(
			id = drawableId,
			name = drawableId.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size) { component -> positions[component] / 8f }, intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
		)
	}

	private val written: ByteArray by lazy {
		val puppet = puppet()
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))
		val converted =
			Cmo3Conversion.freshCmo3(
				puppet = puppet,
				pages = listOf(Cmo3PageImage(page, 8, 8)),
				pageIndexByDrawableId = puppet.drawables.associate { drawable -> drawable.id.raw to 0 },
				modelName = "membership",
				nowMillis = 0L,
				obfuscateKey = 0,
			)

		Cmo3.write(converted.model)
	}

	private fun rootOf(cmo3Bytes: ByteArray): CModelSource = assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root)

	private fun importOf(cmo3Bytes: ByteArray): PuppetModel = Cmo3Import.fromModelSource(rootOf(cmo3Bytes))

	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> =
		CaffCodec
			.read(cmo3Bytes)
			.firstByTag(CaffArchive.TAG_MAIN_XML)!!
			.content
			.decodeToString()
			.lines()

	/**
	 * What a file files wrongly: each drawable, part, deformer, and glue that is not listed by exactly one part, or
	 * that names another one than the part listing it.
	 *
	 * @param ByteArray cmo3Bytes The file.
	 * @return List<String> One line for each, naming both.
	 */
	private fun misfiledIn(cmo3Bytes: ByteArray): List<String> {
		val index = Cmo3GraphIndex(rootOf(cmo3Bytes))
		val parts = index.userPartSources + listOfNotNull(index.rootPartSource)
		val partIdByUuid = parts.associate { part -> uuidOf(part.guid) to idStrOf(part.id) }
		// CMO3: CPartSource field _childGuids, and ACParameterControllableSource field parentGuid.
		val listedBy = parts.flatMap { part -> elementsOf(part._childGuids).map { entry -> uuidOf(entry) to idStrOf(part.id) } }.groupBy({ (uuid, _) -> uuid }, { (_, partId) -> partId })
		val held =
			index.drawableSources.map { source -> Triple(source.id, source.guid, source.parentGuid) } +
				index.userPartSources.map { source -> Triple(source.id, source.guid, source.parentGuid) } +
				index.deformerSources.map { source -> Triple(source.id, source.guid, source.parentGuid) } +
				index.glueSources.map { source -> Triple(source.id, source.guid, source.parentGuid) }

		return held.mapNotNull { (id, guid, parentGuid) ->
			val named = partIdByUuid[uuidOf(parentGuid)]
			val listing = listedBy[uuidOf(guid)].orEmpty()
			if (named != null && listing == listOf(named)) null else "${idStrOf(id)} names $named and is listed by $listing"
		}
	}

	/**
	 * A file with an edit written into the graph it was read from, which must raise no notice and read back as the
	 * edited model.
	 *
	 * @param ByteArray cmo3Bytes The file.
	 * @param Function  edit      The edit.
	 * @return ByteArray The file written.
	 */
	private fun exportedWith(cmo3Bytes: ByteArray, edit: (PuppetModel) -> PuppetModel): ByteArray {
		val cmo3 = Cmo3.read(cmo3Bytes)
		val edited = edit(Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root)))
		val report = Cmo3Export.apply(edited, cmo3)
		assertTrue(report.isEmpty, "the edit is written whole: ${report.notices}")

		return Cmo3.write(cmo3).also { exported ->
			val residual = diffPuppetModels(importOf(exported), edited)
			assertTrue(residual.isEmpty, "the edit reads back: $residual")
		}
	}

	/** This model with each part's children, and the root's under null, put through [change]. */
	private fun PuppetModel.withChildren(change: (PartId?, List<OrgChild>) -> List<OrgChild>): PuppetModel =
		copy(parts = parts.map { part -> part.copy(children = change(part.id, part.children)) }, rootChildren = change(null, rootChildren))

	/** This model with [child] taken from where it stands and put last in [target], or at the root for null. */
	private fun PuppetModel.moving(child: OrgChild, target: PartId?): PuppetModel =
		withChildren { partId, children -> if (partId == target) children - child + child else children - child }

	private fun Deformer.inPart(partId: PartId?): Deformer =
		when (this) {
			is Deformer.Warp -> copy(partId = partId)
			is Deformer.Rotation -> copy(partId = partId)
		}

	/** This model without the part [dissolved], whose children and deformers go to the part that held it. */
	private fun PuppetModel.dissolving(dissolved: PartId): PuppetModel {
		val part = parts.single { candidate -> candidate.id == dissolved }
		val holder = parts.firstOrNull { candidate -> OrgChild.Part(dissolved) in candidate.children }?.id

		return copy(
			parts = parts - part,
			deformers = deformers.map { deformer -> if (deformer.partId == dissolved) deformer.inPart(holder) else deformer },
		).withChildren { _, children -> children.flatMap { child -> if (child == OrgChild.Part(dissolved)) part.children else listOf(child) } }
	}

	@Test
	fun everyPartOfAFreshFileNamesThePartHoldingIt() {
		assertEquals(emptyList(), misfiledIn(written))
	}

	@Test
	fun whatMovesNamesThePartItMovedTo() {
		val moves =
			mapOf<String, (PuppetModel) -> PuppetModel>(
				"a drawable up a part" to { puppet -> puppet.moving(OrgChild.Drawable(sleeve), body) },
				"a drawable down a part" to { puppet -> puppet.moving(OrgChild.Drawable(torso), hand) },
				"a drawable to the root" to { puppet -> puppet.moving(OrgChild.Drawable(palm), null) },
				"a part to another part" to { puppet -> puppet.moving(OrgChild.Part(hand), body) },
				"a part to the root" to { puppet -> puppet.moving(OrgChild.Part(arm), null) },
				"a deformer to another part" to { puppet -> puppet.copy(deformers = puppet.deformers.map { deformer -> deformer.inPart(hand) }) },
				"a deformer to the root" to { puppet -> puppet.copy(deformers = puppet.deformers.map { deformer -> deformer.inPart(null) }) },
			)

		assertEquals(emptyMap(), moves.mapValues { (_, move) -> misfiledIn(exportedWith(written, move)) }.filterValues { misfiled -> misfiled.isNotEmpty() })

		val atTheRoot = exportedWith(written) { puppet -> puppet.moving(OrgChild.Part(arm), null) }
		assertEquals(emptyList(), misfiledIn(exportedWith(atTheRoot) { puppet -> puppet.moving(OrgChild.Part(arm), body) }), "a part from the root")
	}

	@Test
	fun aPartAddedToAFileAndWhatItTakesInAreFiledWhereTheyStand() {
		val added = PartId("PartAdded")
		val exported =
			exportedWith(written) { puppet ->
				puppet.copy(parts = puppet.parts + Part(added, "Added", children = emptyList())).moving(OrgChild.Part(added), arm).moving(OrgChild.Drawable(torso), added).moving(OrgChild.Part(hand), added)
			}

		assertEquals(emptyList(), misfiledIn(exported))
	}

	@Test
	fun whatADissolvedPartHeldNamesThePartThatHeldIt() {
		assertEquals(emptyList(), misfiledIn(exportedWith(written) { puppet -> puppet.dissolving(arm) }), "inside a part")
		assertEquals(emptyList(), misfiledIn(exportedWith(written) { puppet -> puppet.dissolving(body) }), "at the root")
		assertEquals(emptyList(), misfiledIn(exportedWith(written) { puppet -> puppet.dissolving(arm).dissolving(body) }), "one within another")
	}

	@Test
	fun childrenPutInAnotherOrderAreOnlyListedInAnotherOrder() {
		val exported = exportedWith(written) { puppet -> puppet.withChildren { _, children -> children.reversed() } }

		assertEquals(mainXmlLines(written).sorted(), mainXmlLines(exported).sorted(), "the same lines")
	}

	/**
	 * The same on a model the editor wrote, every change in one export, which is kept under build/part-membership for
	 * the shape gate and the official editor.
	 */
	@Test
	fun everyChangeAtOnceInAModelTheEditorWrote() {
		val sample = requireSample("cmo3.sample")
		val stored = sample.readBytes()
		assertEquals(emptyList(), misfiledIn(stored), "the model as the editor wrote it")

		val puppet = importOf(stored)
		val gluedPart = assertNotNull(puppet.glues.firstNotNullOfOrNull { glue -> puppet.partByDrawable()[glue.meshA] }, "a glue between meshes in a part")
		val (firstPart, secondPart, thirdPart) = puppet.parts.filter { part -> part.id != gluedPart && part.children.count { child -> child is OrgChild.Drawable } > 1 }
		val taken = setOf(gluedPart, firstPart.id, secondPart.id, thirdPart.id)
		val nestedPart = puppet.parts.first { part -> part.id !in taken && OrgChild.Part(part.id) !in puppet.rootChildren }
		val fromTheRoot = puppet.rootChildren.first { child -> child is OrgChild.Drawable }
		val added = PartId("PartAdded")
		val exported =
			exportedWith(stored) { asStored ->
				asStored
					.moving(firstPart.children.first(), secondPart.id)
					.moving(thirdPart.children.first(), null)
					.moving(fromTheRoot, secondPart.id)
					.moving(OrgChild.Part(nestedPart.id), null)
					.dissolving(gluedPart)
					.let { moved -> moved.copy(parts = moved.parts + Part(added, "Added", children = emptyList())) }
					.moving(OrgChild.Part(added), firstPart.id)
					.moving(firstPart.children.last(), added)
			}

		assertEquals(emptyList(), misfiledIn(exported))
		val exportFile = File("build/part-membership/${sample.nameWithoutExtension}PartMembershipExportTest.cmo3")
		exportFile.parentFile.mkdirs()
		exportFile.writeBytes(exported)
	}
}