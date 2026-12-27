package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CPartSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.cmo3.import.Cmo3ImportContext
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.skinning.SegmentChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.interop.skinning.asAFileHolds
import org.umamo.interop.skinning.chainArtFault
import org.umamo.interop.skinning.liftSkinningChains
import org.umamo.interop.skinning.lowerSkins
import org.umamo.interop.skinning.surveySkinning
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A drawable's bone weights through the CMO3 export, for a skin no file holds: the export writes it as the Skinning
 * command would have (docs/format/CMO3.md §3 Skinning Chains), the drawable hidden beside a part of segment meshes
 * welded by glue, whether the skin was added on a retained graph or the drawable was created by a fresh conversion.
 * Read again with its chains merged, the file gives the skin back.  A skin merged from another file's chain, as a
 * bake's is, goes onto a fresh graph as that chain.  Every mesh of a chain names the one piece of art.  The exports
 * are kept under build/skin for the shape gate and the official editor.
 */
class Cmo3SkinExportTest {
	private val exportDirectory = File("build/skin")
	private val drawableId = DrawableId("ArtMesh1")
	private val boneId = DeformerId("Bone")
	private val fourBoneIds = List(4) { boneIndex -> DeformerId("Bone$boneIndex") }

	/** The mesh, a quad over the 8 px canvas. */
	private val base = floatArrayOf(1f, 1f, 7f, 1f, 7f, 7f, 1f, 7f)

	/** Two of the quad's corners weighted to the bone. */
	private val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(2, 3), floatArrayOf(1f, 0.5f), floatArrayOf(3f, 3f, -3f, 3f))))

	private fun puppet(drawableSkin: SkinBinding?): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers =
				listOf(
					Deformer.Rotation(
						id = boneId,
						name = boneId.raw,
						parent = null,
						partId = null,
						baseAngle = 0f,
						geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(4f, 4f, 0f, 1f)))),
						length = 4f,
					),
				),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "Tail",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = DrawableMesh.withLocalEqualToCanvas(base.copyOf(), floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), intArrayOf(0, 1, 2, 0, 2, 3)),
						geometryGrid = null,
						skin = drawableSkin,
					),
				),
			rootChildren = listOf(OrgChild.Drawable(drawableId)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			worldOriginX = 4f,
			worldOriginZ = -4f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	private fun converted(model: PuppetModel, pagedIds: List<DrawableId> = listOf(drawableId), storedChains: StoredChains? = null): Cmo3Conversion.Result {
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))

		return Cmo3Conversion.freshCmo3(
			puppet = model,
			pages = listOf(Cmo3PageImage(page, 8, 8)),
			pageIndexByDrawableId = pagedIds.associate { id -> id.raw to 0 },
			modelName = "skin",
			nowMillis = 0L,
			obfuscateKey = 0,
			storedChains = storedChains,
		)
	}

	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> = CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)!!.content.decodeToString().lines()

	private fun rootOf(cmo3Bytes: ByteArray): CModelSource = assertIs<CModelSource>(Cmo3.read(cmo3Bytes).root)

	private fun keep(cmo3Bytes: ByteArray, name: String) {
		exportDirectory.mkdirs()
		File(exportDirectory, "${name}ExportTest.cmo3").writeBytes(cmo3Bytes)
	}

	/**
	 * Holds a written file to the chain the skin is written as, and to giving the skin back.
	 *
	 * @param ByteArray written The exported file.
	 */
	private fun assertWrittenAsAChain(written: ByteArray) {
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val part = asStored.parts.single { part -> part.id.raw == "ArtMesh1_Skinning" }
		val segments = part.children.map { child -> asStored.drawables.single { drawable -> drawable.id == (child as OrgChild.Drawable).id } }
		val glue = asStored.glues.single()

		// The corners the bone leaves weight on are the parent's, whose segment comes first and draws both triangles.
		assertEquals(listOf<DeformerId?>(null, boneId), segments.map { segment -> segment.parentDeformerId })
		assertEquals(listOf("Tail[0]", "Tail[1]"), segments.map { segment -> segment.name })
		assertEquals(listOf(6, 0), segments.map { segment -> assertNotNull(segment.mesh).indices.size })
		assertEquals("Tail(Skinning)", part.name)
		assertEquals(false, asStored.drawables.single { drawable -> drawable.id == drawableId }.isVisible, "the drawable is the hidden mesh its segments were cut from")
		assertEquals(segments.map { segment -> segment.id }, listOf(glue.meshA, glue.meshB))
		assertEquals("Glue_0_1_", glue.id)
		assertTrue(glue.pairs.all { pair -> pair.weightA + pair.weightB == 1f })

		// A chain is one piece of art: the hidden mesh and each segment name the one model image.
		assertNull(chainArtFault(rootOf(written), listOf(listOf(drawableId) + segments.map { segment -> segment.id })))

		// The chain is found again by the vertex ids its meshes share: every mesh carries the skinned mesh's numbers.
		val chain = surveySkinning(rootOf(written)).chains.single()
		val original = assertNotNull(chain.original)

		assertTrue(chain.originalNamedByPart && chain.originalMatchedByUid)
		assertContentEquals(intArrayOf(0, 1, 2, 3), original.uids)
		assertEquals(listOf(4, 4, 4), (chain.segments + original).map { mesh -> mesh.nextPointUid }, "one counter over the chain")
		assertContentEquals(intArrayOf(2, 3), chain.segments[1].uids.sortedArray(), "the bone's segment holds the two corners it is weighted to")
		assertTrue(chain.glues.single().uidsA.contentEquals(chain.glues.single().uidsB))

		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)
		val lifted = merged.puppet.drawables.single { drawable -> drawable.id == drawableId }
		val influence = assertNotNull(lifted.skin).influences.single()

		assertEquals(emptyList(), merged.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(listOf(drawableId), merged.puppet.drawables.map { drawable -> drawable.id }, "merged again, the file holds the one drawable")
		assertEquals(boneId, influence.deformerId)
		assertContentEquals(skin.influences.single().vertices, influence.vertices)
		assertContentEquals(skin.influences.single().weights, influence.weights)
		assertContentEquals(skin.influences.single().restPositions, influence.restPositions)
		assertContentEquals(base, assertNotNull(lifted.mesh).positions)
		assertTrue(lifted.isVisible)
	}

	/** A skin added on a retained graph is written as a chain beside the drawable's own source, with nothing to report. */
	@Test
	fun aSkinAddedOnARetainedGraphIsWrittenAsAChain() {
		val sourceBytes = Cmo3.write(converted(puppet(null)).model)
		val cmo3 = Cmo3.read(sourceBytes)
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val edited = imported.copy(drawables = imported.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(skin = skin) else drawable })

		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)
		keep(written, "SkinOnRetainedGraph")

		assertEquals(emptyList(), report.notices)
		assertWrittenAsAChain(written)
		assertTrue(diffPuppetModels(Cmo3Import.importModelSource(rootOf(written), liftSkinning = true).puppet, edited).isEmpty, "merged again, the file is the session")
	}

	/**
	 * A bone that takes one vertex as it lets another go keeps a segment of as many vertices, which draws the same
	 * triangles, none.  The segment's vertex ids still have to change with its vertices, or its glue would pair two
	 * different vertices and the file would read back with the segment as a mesh of its own.
	 */
	@Test
	fun aSegmentThatTradesOneVertexForAnotherIsStillFoundInItsChain() {
		val cmo3 = Cmo3.read(Cmo3.write(converted(puppet(skin)).model))
		val merged = Cmo3Import.importModelSource(assertIs<CModelSource>(cmo3.root), liftSkinning = true).puppet
		val traded = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(1, 2), floatArrayOf(0.5f, 1f), floatArrayOf(3f, -3f, 3f, 3f))))
		val edited = merged.copy(drawables = merged.drawables.map { drawable -> drawable.copy(skin = traded) })
		val segmentBefore = assertNotNull(Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root)).drawables.single { drawable -> drawable.parentDeformerId == boneId }.mesh)

		val report = Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)
		keep(written, "SkinWithAVertexTraded")
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val segment = asStored.drawables.single { drawable -> drawable.parentDeformerId == boneId }
		val mesh = assertNotNull(segment.mesh)
		val reopened = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)

		assertEquals(listOf(2 to 0, 2 to 0), listOf(segmentBefore, mesh).map { held -> held.vertexCount to held.indices.size }, "the bone's segment holds two vertices and no triangle before and after")
		assertEquals(emptyList(), report.notices)
		assertContentEquals(intArrayOf(1, 2), assertNotNull(surveySkinning(rootOf(written)).meshes[segment.id]).uids.sortedArray(), "under the ids of the vertices it holds")
		assertEquals(emptyList(), reopened.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertTrue(diffPuppetModels(reopened.puppet, edited).isEmpty, "merged again, the file is the session: ${diffPuppetModels(reopened.puppet, edited)}")
	}

	/**
	 * A mesh weighted to four bones side by side, exported onto a file that held it plain.
	 *
	 * @property PuppetModel  session The puppet with the weights.
	 * @property ExportReport report  What the export reported.
	 * @property ByteArray    written The file.
	 */
	private class FourBoneExport(val session: PuppetModel, val report: ExportReport, val written: ByteArray)

	/**
	 * Weights a mesh to four bones and exports it.
	 *
	 * @param FloatArray                       positions The mesh's vertices on the canvas.
	 * @param IntArray                         triangles Its triangles.
	 * @param List<Pair<IntArray, FloatArray>> groups    Per bone, its members and their weights.
	 * @return FourBoneExport The export.
	 */
	private fun exportedOnFourBones(positions: FloatArray, triangles: IntArray, groups: List<Pair<IntArray, FloatArray>>): FourBoneExport {
		val base = puppet(null)
		val influences = groups.mapIndexed { boneIndex, (vertices, weights) -> SkinInfluence(fourBoneIds[boneIndex], vertices, weights, FloatArray(vertices.size * 2) { componentIndex -> positions[vertices[componentIndex / 2] * 2 + componentIndex % 2] - 4f }) }
		val plain =
			base.copy(
				deformers = fourBoneIds.map { id -> (base.deformers.single() as Deformer.Rotation).copy(id = id, name = id.raw) },
				drawables = base.drawables.map { drawable -> drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size) { componentIndex -> positions[componentIndex] / 8f }, triangles)) },
			)
		val cmo3 = Cmo3.read(Cmo3.write(converted(plain).model))
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val session = imported.copy(drawables = imported.drawables.map { drawable -> drawable.copy(skin = SkinBinding(influences)) })
		val report = Cmo3Export.apply(session, cmo3)

		return FourBoneExport(session, report, Cmo3.write(cmo3))
	}

	/**
	 * A file edited as it stores its segments and glue.
	 *
	 * @param ByteArray written The file.
	 * @param Function  edit    The edit, given the puppet with nothing merged.
	 * @return CModelSource The edited file's root.
	 */
	private fun editedAsStored(written: ByteArray, edit: (PuppetModel) -> PuppetModel): CModelSource {
		val cmo3 = Cmo3.read(written)
		Cmo3Export.apply(edit(Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))), cmo3)

		return rootOf(Cmo3.write(cmo3))
	}

	/**
	 * A mesh of two triangles that share no vertex, each blended throughout between two bones of its own.  No vertex has
	 * room for the copy that would join the islands' segments, so the file holds two groups of glued meshes.  Their part
	 * is named after the hidden mesh, and they hold all of it between them, so they are read as one chain.
	 */
	@Test
	fun islandsBlendedThroughoutReopenAsOneMesh() {
		val left = intArrayOf(0, 1, 2)
		val right = intArrayOf(3, 4, 5)
		val groups = listOf(left to 0.25f, left to 0.75f, right to 0.5f, right to 0.5f).map { (vertices, weight) -> vertices to FloatArray(3) { weight } }
		val export = exportedOnFourBones(floatArrayOf(1f, 1f, 3f, 1f, 2f, 3f, 5f, 5f, 7f, 5f, 6f, 7f), IntArray(6) { cornerIndex -> cornerIndex }, groups)
		val written = export.written
		keep(written, "SkinOnIslands")
		val reopened = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)

		assertEquals(emptyList(), export.report.notices)
		assertEquals(2, Cmo3Import.fromModelSource(rootOf(written)).glues.size, "a glue within each island and none between them")
		assertEquals(1, surveySkinning(rootOf(written)).chains.size)
		assertEquals(emptyList(), reopened.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })

		// No bone is above another and no glue joins the islands, so the file does not say which island's bones come first.
		val listedAsHeld = reopened.puppet.copy(drawables = reopened.puppet.drawables.map { drawable -> drawable.copy(skin = drawable.skin?.let { read -> SkinBinding(read.influences.sortedBy { influence -> fourBoneIds.indexOf(influence.deformerId) }) }) })

		assertTrue(diffPuppetModels(listedAsHeld, export.session).isEmpty, "merged again, the file is the session: ${diffPuppetModels(listedAsHeld, export.session)}")

		// Exported again with nothing changed, the chain is the file's own.
		val again = Cmo3.read(written)
		Cmo3Export.apply(reopened.puppet, again)

		assertEquals(mainXmlLines(written), mainXmlLines(Cmo3.write(again)))
	}

	/** Two groups of glued meshes are pieces of one mesh only where their one part names it and they still hold exactly it. */
	@Test
	fun glueApartIsOneChainOnlyWhereItsMeshesAreAllOfTheirHiddenMesh() {
		val left = intArrayOf(0, 1, 2)
		val right = intArrayOf(3, 4, 5)
		val halves = listOf(left, left, right, right).map { vertices -> vertices to FloatArray(3) { 0.5f } }
		val islands = exportedOnFourBones(floatArrayOf(1f, 1f, 3f, 1f, 2f, 3f, 5f, 5f, 7f, 5f, 6f, 7f), IntArray(6) { cornerIndex -> cornerIndex }, halves).written
		val movedMesh =
			editedAsStored(islands) { stored ->
				stored.copy(drawables = stored.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(mesh = drawable.mesh?.let { mesh -> DrawableMesh.withLocalEqualToCanvas(FloatArray(12) { componentIndex -> mesh.positions[componentIndex] + 1f }, mesh.uvs, mesh.indices) }) else drawable })
			}
		// CMO3: ACParameterControllableSource field parentGuid, the part a mesh stands in.
		val movedPiece =
			rootOf(islands).also { root ->
				val context = Cmo3ImportContext(root)
				val taken = surveySkinning(root).chains.single().segmentIds.takeLast(2).map { segmentId -> segmentId.raw }

				context.drawableSources.filter { source -> idStrOf(source.id) in taken }.forEach { source -> source.parentGuid = (context.rootPart as CPartSource).guid }
			}

		// A strip in which each bone shares a vertex with the next, with the glue in the middle of it deleted.
		val along = listOf(intArrayOf(0, 1) to floatArrayOf(1f, 0.5f), intArrayOf(1, 2, 3) to floatArrayOf(0.5f, 1f, 0.5f), intArrayOf(3, 4, 5) to floatArrayOf(0.5f, 1f, 0.5f), intArrayOf(5, 6) to floatArrayOf(0.5f, 1f))
		val strip = exportedOnFourBones(floatArrayOf(1f, 1f, 1f, 3f, 2f, 1f, 3f, 3f, 4f, 1f, 5f, 3f, 6f, 1f), intArrayOf(0, 1, 2, 2, 1, 3, 2, 3, 4, 4, 3, 5, 4, 5, 6), along).written
		val cutStrip =
			editedAsStored(strip) { stored ->
				val middle = fourBoneIds.subList(1, 3).map { boneId -> stored.drawables.single { drawable -> drawable.parentDeformerId == boneId }.id }.toSet()

				stored.copy(glues = stored.glues.filterNot { glue -> setOf(glue.meshA, glue.meshB) == middle })
			}

		assertEquals(1, surveySkinning(rootOf(islands)).chains.size)
		assertEquals(2, surveySkinning(movedMesh).chains.size, "the hidden mesh has moved")
		assertEquals(2, surveySkinning(movedPiece).chains.size, "one piece stands outside the part")
		assertEquals(1, surveySkinning(rootOf(strip)).chains.size)
		assertEquals(2, surveySkinning(cutStrip).chains.size, "two pieces hold one vertex, which nothing welds")
	}

	/** A fresh conversion writes a skinned drawable as a chain too, and reports nothing its unskinned twin does not. */
	@Test
	fun aFreshConversionOfASkinnedDrawableWritesAChain() {
		val plain = converted(puppet(null))
		val skinned = converted(puppet(skin))
		val skinnedBytes = Cmo3.write(skinned.model)
		keep(skinnedBytes, "SkinFreshConversion")

		assertEquals(plain.report.notices, skinned.report.notices, "the skin adds no notice")
		assertWrittenAsAChain(skinnedBytes)
	}

	/**
	 * A skin merged from a bake's chain goes onto a fresh graph as that chain.  The bake holds no mesh the segments
	 * were cut from, so none is written.  Its segments keep the names the bake gives them.  The drawable is named
	 * after the segments' part, so the page set knows it only by a segment, and it finds its art through that one.
	 * And each copy of a shared vertex is written at the one place the merged mesh rests, where a bake has its copies
	 * a little apart, so the chain is found again.
	 */
	@Test
	fun aSkinMergedFromABakesChainIsWrittenAsThatChain() {
		val lowered = lowerSkins(puppet(skin))
		val segmentIds = lowered.chains.single().segmentIds
		val held = asAFileHolds(lowered)
		val file =
			held.copy(
				drawables =
					held.drawables.filter { drawable -> drawable.id != drawableId }.map { drawable ->
						val mesh = assertNotNull(drawable.mesh)

						when (drawable.id) {
							// The segment under no deformer rests on its canvas mesh, a little off the bone's copies.
							segmentIds[0] -> drawable.copy(name = "Tail root", mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(mesh.positions.size) { componentIndex -> mesh.positions[componentIndex] + 0.03f }, mesh.uvs, mesh.indices))

							else -> drawable.copy(name = "Tail tip")
						}
					},
				rootChildren = held.rootChildren.filter { child -> child != OrgChild.Drawable(drawableId) },
			)
		val lift = liftSkinningChains(file, listOf(SegmentChain(segmentIds, file.glues)))
		val lifted = lift.puppet.drawables.single()

		assertEquals(emptyList(), lift.refused.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(drawableId, lifted.id, "the drawable takes the id its part names")
		assertTrue(lifted.textureSourceId in segmentIds, "and samples through a segment only the bake holds")

		val result = converted(lift.puppet, pagedIds = segmentIds, storedChains = StoredChains(file, lift.puppet, lift.lifted))
		val written = Cmo3.write(result.model)
		keep(written, "SkinFromABake")
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)

		assertEquals(converted(file, pagedIds = segmentIds).report.notices, result.report.notices, "nothing is reported that the bake's own conversion does not report")
		assertEquals(segmentIds.toSet(), asStored.drawables.mapTo(HashSet()) { drawable -> drawable.id }, "the file holds the segments and no mesh they were cut from")
		assertEquals(listOf("Tail root", "Tail tip"), segmentIds.map { id -> asStored.drawables.single { drawable -> drawable.id == id }.name })
		assertEquals(listOf("ArtMesh1_Skinning"), asStored.parts.map { part -> part.id.raw })
		assertEquals(emptyList(), merged.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "the copies rest at one place, so the chain is found again")
		assertTrue(diffPuppetModels(merged.puppet, result.puppet).isEmpty, "merged again, the file is the session: ${diffPuppetModels(merged.puppet, result.puppet)}")

		assertNull(chainArtFault(rootOf(written), listOf(segmentIds)))
	}

	/**
	 * The same puppet with no bake at hand, as when it was saved as a document of its own: the skin is written as the
	 * Skinning command writes one, with the drawable as the hidden mesh, and every mesh still finds the art.
	 */
	@Test
	fun aSkinMergedFromABakeConvertsWithNoBakeAtHand() {
		val lowered = lowerSkins(puppet(skin))
		val segmentIds = lowered.chains.single().segmentIds
		val held = asAFileHolds(lowered)
		val file = held.copy(drawables = held.drawables.filter { drawable -> drawable.id != drawableId }, rootChildren = held.rootChildren.filter { child -> child != OrgChild.Drawable(drawableId) })
		val lift = liftSkinningChains(file, listOf(SegmentChain(segmentIds, file.glues)))
		val keyedBy = assertNotNull(lift.puppet.drawables.single().textureSourceId)

		val result = converted(lift.puppet, pagedIds = segmentIds)
		val written = Cmo3.write(result.model)
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)
		val chain = merged.liftedChains.single()

		assertEquals(converted(file, pagedIds = segmentIds).report.notices, result.report.notices, "nothing is reported that the bake's own conversion does not report")
		assertEquals(false, asStored.drawables.single { drawable -> drawable.id == drawableId }.isVisible, "the drawable is the hidden mesh")
		assertEquals(drawableId, chain.originalId)
		assertTrue(keyedBy !in chain.segmentIds, "no new segment takes the id the art is keyed by: ${chain.segmentIds}")
		assertEquals(emptyList(), merged.refusedChains.map { refused -> refused.violations.map { violation -> violation.description } })

		assertNull(chainArtFault(rootOf(written), listOf(listOf(drawableId) + chain.segmentIds)))
	}

	/**
	 * A file still holds what a session deleted until the export takes it out, and an export finds the object to write
	 * by its id.  A new segment counted up into a deleted drawable's id would be written onto that drawable's object,
	 * art and all, so it takes the next id the file does not hold.
	 */
	@Test
	fun aNewSegmentDoesNotTakeTheIdOfADrawableTheSessionDeleted() {
		val cuffId = DrawableId("ArtMesh2")
		val base = puppet(null)
		val withCuff = base.copy(drawables = base.drawables + base.drawables.single().copy(id = cuffId, name = "Cuff"), rootChildren = base.rootChildren + OrgChild.Drawable(cuffId))
		val cmo3 = Cmo3.read(Cmo3.write(converted(withCuff, pagedIds = listOf(drawableId, cuffId)).model))
		val imported = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val edited =
			imported.copy(
				drawables = imported.drawables.filter { drawable -> drawable.id != cuffId }.map { drawable -> if (drawable.id == drawableId) drawable.copy(skin = skin) else drawable },
				rootChildren = imported.rootChildren.filter { child -> child != OrgChild.Drawable(cuffId) },
			)

		Cmo3Export.apply(edited, cmo3)
		val written = Cmo3.write(cmo3)
		keep(written, "SkinBesideADeletedDrawable")
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)

		assertEquals(setOf("ArtMesh1", "ArtMesh3", "ArtMesh4"), asStored.drawables.mapTo(HashSet()) { drawable -> drawable.id.raw }, "the segments pass over the deleted drawable's id")
		assertEquals(emptyList(), merged.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(listOf(drawableId), merged.puppet.drawables.map { drawable -> drawable.id })
		assertNull(chainArtFault(rootOf(written), listOf(listOf(drawableId, DrawableId("ArtMesh3"), DrawableId("ArtMesh4")))), "and every mesh of the chain samples the skinned drawable's art")
	}

	/**
	 * A skin one bone carries whole has one segment, which no glue would reach, and a file marks a chain by nothing
	 * but its glue.  So the drawable's parent is given a segment of the first triangle's corners at no weight, welded
	 * onto the bone's copies, and the file reads back as the one skinned drawable.
	 */
	@Test
	fun aSkinOneBoneCarriesWholeIsFoundAgain() {
		val whole = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), floatArrayOf(-3f, -3f, 3f, -3f, 3f, 3f, -3f, 3f))))
		val result = converted(puppet(whole))
		val written = Cmo3.write(result.model)
		keep(written, "SkinOnOneBone")
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val segments = asStored.parts.single { part -> part.id.raw == "ArtMesh1_Skinning" }.children.map { child -> asStored.drawables.single { drawable -> drawable.id == (child as OrgChild.Drawable).id } }
		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)
		val lifted = merged.puppet.drawables.single()

		assertEquals(listOf<DeformerId?>(null, boneId), segments.map { segment -> segment.parentDeformerId })
		assertEquals(listOf(3 to 0, 4 to 6), segments.map { segment -> assertNotNull(segment.mesh).let { mesh -> mesh.vertexCount to mesh.indices.size } }, "the parent's segment is three points and draws nothing")
		assertEquals(listOf(1f to 0f, 1f to 0f, 1f to 0f), asStored.glues.single().pairs.map { pair -> pair.weightA to pair.weightB })
		assertEquals(emptyList(), merged.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(drawableId, merged.liftedChains.single().originalId)
		assertEquals(listOf(boneId), assertNotNull(lifted.skin).influences.map { influence -> influence.deformerId })
		assertEquals(false, assertNotNull(lifted.skin).parentKeepsWeight(4), "and the parent keeps none of the mesh")
		assertTrue(diffPuppetModels(merged.puppet, result.puppet).isEmpty, "merged again, the file is the session: ${diffPuppetModels(merged.puppet, result.puppet)}")
	}

	/**
	 * A blend shape that fades a skinned drawable has to fade every mesh that draws a piece of it, so each segment is
	 * written with the shape as what it shows, moving nothing, and the file reads back as the drawable with its shape.
	 */
	@Test
	fun aBlendShapeThatFadesASkinnedDrawableIsOnEverySegment() {
		val fade = ParameterId("ParamFade")
		val fades = listOf(BlendShapeBinding(fade, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(8), opacity = 0f))))
		val base = puppet(skin)
		val session = base.copy(parameters = listOf(Parameter(fade, "Fade", 0f, 1f, 0f, ParameterKind.BLEND_SHAPE)), drawables = base.drawables.map { drawable -> drawable.copy(blendShapes = fades) })
		val result = converted(session)
		val written = Cmo3.write(result.model)
		keep(written, "SkinWithAFade")
		val asStored = Cmo3Import.fromModelSource(rootOf(written))
		val merged = Cmo3Import.importModelSource(rootOf(written), liftSkinning = true)

		for (drawable in asStored.drawables) {
			assertEquals(listOf(0f), drawable.blendShapes.map { binding -> assertNotNull(binding.forms.last()).opacity }, "${drawable.id.raw} fades")
		}

		assertEquals(emptyList(), merged.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(drawableId, merged.liftedChains.single().originalId, "the hidden mesh is the drawable, with the shape its segments show")
		assertEquals(listOf(0f), merged.puppet.drawables.single().blendShapes.map { binding -> assertNotNull(binding.forms.last()).opacity })
		assertTrue(diffPuppetModels(merged.puppet, result.puppet).isEmpty, "merged again, the file is the session: ${diffPuppetModels(merged.puppet, result.puppet)}")
	}
}