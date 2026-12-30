package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.edit
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.drawable.MeshPointRef
import org.umamo.format.cmo3.model.drawable.MeshPointRefEx
import org.umamo.format.cmo3.model.drawable.PointInTriangle
import org.umamo.format.cmo3.model.gen.CArtMeshForm
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CControllerExtension
import org.umamo.format.cmo3.model.gen.CControllerPoint
import org.umamo.format.cmo3.model.gen.CTopologyObserverExtension
import org.umamo.format.cmo3.model.gen.Effect
import org.umamo.format.cmo3.model.gen.TargetPoint
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.type.CArrayList
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3GraphIndex
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.export.freshGuid
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests deform paths through CMO3 export using a path on `Tail` that targets both `Tail` and
 * `Sleeve` (quads with matching vertex UIDs distinct from vertex indices).
 */
class Cmo3DeformPathExportTest {
	private val tail = DrawableId("ArtMesh1")
	private val sleeve = DrawableId("ArtMesh2")
	private val quadIndices = intArrayOf(0, 1, 2, 0, 2, 3)
	private val quad = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f, 1f, 4f), quadIndices)

	/** Quad with an extra vertex and triangle appended. */
	private val withAnotherFace = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f, 1f, 4f, 7f, 1f), intArrayOf(1, 4, 2) + quadIndices)

	/** Quad with a center vertex and re-triangulated faces. */
	private val otherFaces = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f, 1f, 4f, 2.5f, 2.5f), intArrayOf(0, 1, 4, 1, 2, 4, 2, 3, 4, 3, 0, 4))

	/** Quad with an unreferenced loose vertex that the path still targets. */
	private val withALooseVertex = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f, 1f, 4f, 7f, 1f), quadIndices)

	/** Single triangle covering fewer vertices than the quad. */
	private val oneFace = meshOf(floatArrayOf(1f, 1f, 4f, 1f, 4f, 4f), intArrayOf(0, 1, 2))

	private fun meshOf(positions: FloatArray, indices: IntArray): DrawableMesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size) { component -> positions[component] / 8f }, indices)

	private fun puppet(tailMesh: DrawableMesh): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(Triple(tail, "Tail", tailMesh), Triple(sleeve, "Sleeve", quad)).map { (id, name, mesh) -> Drawable(id = id, name = name, parentDeformerId = null, blendMode = BlendMode.Normal, maskedBy = emptyList(), mesh = mesh, geometryGrid = null) },
			rootChildren = listOf(OrgChild.Drawable(tail), OrgChild.Drawable(sleeve)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			worldOriginX = 4f,
			worldOriginZ = -4f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	/** Export result; [pathCount] counts all `CControllerExtension` definitions in `main.xml`. */
	private data class Exported(val model: CModelSource, val notices: List<ExportNotice>, val pathCount: Int)

	private fun modelOf(bytes: ByteArray): CModelSource = assertIs<CModelSource>(Cmo3.read(bytes).root)

	private fun CModelSource.source(id: DrawableId): CArtMeshSource = Cmo3GraphIndex(this).drawableByIdStr.getValue(id.raw)

	private inline fun <reified TExtension> CArtMeshSource.extensions(): List<TExtension> = elementsOf(_extensions).filterIsInstance<TExtension>()

	private fun CControllerExtension.points(): List<MeshPointRef> = elementsOf(targetPoints).map { target -> assertIs<MeshPointRef>(assertIs<TargetPoint>(target)._point) }

	private fun CArtMeshSource.formPositions(): FloatArray = assertIs<FloatArray>(assertIs<CArtMeshForm>(elementsOf(keyforms).single()).positions)

	private fun CArtMeshSource.uids(): IntArray = assertIs<IntArray>(assertNotNull(editableMeshOf(this)).pointUid)

	/** Builds a CMO3 with a deform path targeting every vertex of both meshes.  [change] mutates the model and path before writing. */
	private fun fileWithPath(tailMesh: DrawableMesh = quad, change: (CModelSource, CControllerExtension) -> Unit = { _, _ -> }): ByteArray {
		val page = PngCodec.write(RasterImage(8, 8, ByteArray(8 * 8 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))
		val fresh =
			Cmo3.write(
				Cmo3Conversion.freshCmo3(
					puppet = puppet(tailMesh),
					pages = listOf(Cmo3PageImage(page, 8, 8)),
					pageIndexByDrawableId = mapOf(tail.raw to 0, sleeve.raw to 0),
					modelName = "paths",
					nowMillis = 0L,
					obfuscateKey = 0,
				).model,
			)
		val cmo3 = Cmo3.read(fresh)
		val model = assertIs<CModelSource>(cmo3.root)
		val sources = listOf(model.source(tail), model.source(sleeve))

		for (source in sources) {
			assertNotNull(editableMeshOf(source)).pointUid = IntArray(source.formPositions().size / 2) { vertexIndex -> 10 + vertexIndex }
			cmo3.edit().shareArray(source.formPositions())
		}

		val path = CControllerExtension()
		path.guid = freshGuid("CExtensionGuid")
		path._owner = sources.first()
		path.controlPoints =
			CArrayList<Any?>(
				listOf(
					CControllerPoint().apply {
						_owner = path
						pointInTriangle =
							PointInTriangle().apply {
								ptIndex2 = 1
								ptIndex3 = 2
								weight1 = 1f
							}
					},
				),
			)
		path.targetPoints = CArrayList<Any?>(sources.flatMap { source -> source.uids().mapIndexed { vertexIndex, uid -> targetOf(MeshPointRef(), source, vertexIndex, uid.toLong()) } } + targetOf(MeshPointRefEx(), sources.first(), 1, -1L))
		path.subArtMeshGuids = arrayListOf<Any?>(sources.last().guid)

		for (source in sources) {
			val watching = CTopologyObserverExtension()
			watching.guid = freshGuid("CExtensionGuid")
			watching._owner = source
			watching.observers = CArrayList<Any?>(listOf(path))
			assertNotNull(mutableGraphListOf(source._extensions)).add(watching)
		}

		assertNotNull(mutableGraphListOf(sources.first()._extensions)).add(path)
		change(model, path)

		return Cmo3.write(cmo3)
	}

	private fun targetOf(point: MeshPointRef, source: CArtMeshSource, vertexIndex: Int, uid: Long): TargetPoint =
		TargetPoint().apply {
			_point =
				point.apply {
					pointUid = uid
					_index = vertexIndex
					keyForm = elementsOf(source.keyforms).single()
					positions = source.formPositions()
					_artMeshSource = source
					artMeshGuid = source.guid as Guid
				}
			effects = CArrayList<Any?>(if (uid < 0) emptyList() else listOf(Effect().apply { weight = 1f }))
		}

	/** Imports [file], replaces meshes listed in [meshes], exports back onto [file], and re-reads the result. */
	private fun exportedWith(meshes: Map<DrawableId, DrawableMesh>, file: ByteArray = fileWithPath()): Exported =
		exportedAfter(file) { opened -> opened.copy(drawables = opened.drawables.map { drawable -> meshes[drawable.id]?.let { mesh -> drawable.copy(mesh = mesh) } ?: drawable }) }

	private fun exportedAfter(file: ByteArray = fileWithPath(), edit: (PuppetModel) -> PuppetModel): Exported {
		val cmo3 = Cmo3.read(file)
		val opened = Cmo3Import.fromModelSource(assertIs<CModelSource>(cmo3.root))
		val report = Cmo3Export.apply(edit(opened), cmo3)
		val bytes = Cmo3.write(cmo3)
		val mainXml = assertNotNull(CaffCodec.read(bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content.decodeToString()

		return Exported(modelOf(bytes), report.notices.filterNot { notice -> notice is ExportNotice.WeldDivergence }, Regex("<CControllerExtension\\b(?![^>]*xs\\.ref=)").findAll(mainXml).count())
	}

	private fun dropped(vararg names: String): List<ExportNotice> = listOf(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.DeformPathsDropped(names.toList())))

	/** Asserts every target point references an existing vertex with matching UID and form positions array. */
	private fun assertFits(model: CModelSource, path: CControllerExtension) {
		for (point in path.points()) {
			val source = listOf(model.source(tail), model.source(sleeve)).single { candidate -> uuidOf(candidate.guid) == uuidOf(point.artMeshGuid) }
			assertSame(source.formPositions(), point.positions)
			assertTrue(point.pointUid == -1L || source.uids()[point._index].toLong() == point.pointUid, "vertex ${point._index} has the id ${point.pointUid}")
		}
	}

	@Test
	fun theFileHasThePath() {
		val model = modelOf(fileWithPath())
		val path = model.source(tail).extensions<CControllerExtension>().single()
		assertEquals(9, path.points().size)
		assertIs<MeshPointRefEx>(path.points().last())
		assertContentEquals(intArrayOf(10, 11, 12, 13), model.source(tail).uids())
		assertFits(model, path)
	}

	/** New vertices receive their indices as UIDs and are added to the path for the grown mesh only. */
	@Test
	fun aPathStaysOnAMeshThatOnlyGrew() {
		val (model, notices) = exportedWith(mapOf(tail to withAnotherFace))
		val path = model.source(tail).extensions<CControllerExtension>().single()

		assertEquals(emptyList(), notices)
		assertEquals(5, model.source(tail).uids().size)
		assertEquals(9, path.points().size)
		assertEquals(listOf(0L, 1L, 2L, 3L, 10L, 11L, 12L, 13L, -1L), path.points().map { point -> point.pointUid })
		assertEquals(1, elementsOf(path.subArtMeshGuids).size)
		assertFits(model, path)
	}

	@Test
	fun aPathIsLeftOutWhenItsMeshHasOtherVertices() {
		for (mesh in listOf(otherFaces, oneFace)) {
			val (model, notices, pathCount) = exportedWith(mapOf(tail to mesh))

			assertEquals(dropped("Tail"), notices)
			assertEquals(0, pathCount)

			for (id in listOf(tail, sleeve)) {
				assertEquals(emptyList(), model.source(id).extensions<CControllerExtension>())
				assertEquals(emptyList(), elementsOf(model.source(id).extensions<CTopologyObserverExtension>().single().observers), "nothing watches ${id.raw}")
			}
		}
	}

	/** Removing a loose vertex invalidates the path even though all triangles remain unchanged. */
	@Test
	fun aPathIsLeftOutWhenAVertexOnNoFaceIsGone() {
		val file = fileWithPath(tailMesh = withALooseVertex)
		assertEquals(10, modelOf(file).source(tail).extensions<CControllerExtension>().single().points().size)
		val (model, notices) = exportedWith(mapOf(tail to quad), file)

		assertEquals(dropped("Tail"), notices)
		assertEquals(emptyList(), model.source(tail).extensions<CControllerExtension>())
	}

	/** The path remains on `Tail` and drops its references to the modified `Sleeve`. */
	@Test
	fun aPathLetsGoOfAnotherMeshWithOtherVertices() {
		val (model, notices) = exportedWith(mapOf(sleeve to otherFaces))
		val path = model.source(tail).extensions<CControllerExtension>().single()

		assertEquals(dropped("Sleeve"), notices)
		assertEquals(setOf(uuidOf(model.source(tail).guid)), path.points().map { point -> uuidOf(point.artMeshGuid) }.toSet())
		assertEquals(5, path.points().size)
		assertEquals(emptyList(), elementsOf(path.subArtMeshGuids))
		assertFits(model, path)
	}

	/** A path owned by one mesh may target only another mesh. */
	@Test
	fun aPathIsLeftOutWhenItHasNothingElseToMove() {
		val file =
			fileWithPath { model, path ->
				val ownMesh = uuidOf(model.source(tail).guid)
				assertNotNull(mutableGraphListOf(path.targetPoints)).removeAll { target -> uuidOf(assertIs<MeshPointRef>(assertIs<TargetPoint>(target)._point).artMeshGuid) == ownMesh }
			}
		assertEquals(4, modelOf(file).source(tail).extensions<CControllerExtension>().single().points().size)
		val (model, notices, pathCount) = exportedWith(mapOf(sleeve to otherFaces), file)

		assertEquals(dropped("Sleeve"), notices)
		assertEquals(0, pathCount)
		assertEquals(emptyList(), elementsOf(model.source(tail).extensions<CTopologyObserverExtension>().single().observers))
	}

	/** Deleting `Tail` removes the path and clears observer links on `Sleeve`. */
	@Test
	fun aDeletedMeshTakesItsPathWithIt() {
		val (model, notices, pathCount) =
			exportedAfter { opened ->
				opened.copy(
					drawables = opened.drawables.filter { drawable -> drawable.id == sleeve },
					rootChildren = opened.rootChildren - OrgChild.Drawable(tail),
				)
			}

		assertEquals(emptyList(), notices)
		assertEquals(0, pathCount)
		assertEquals(emptyList(), elementsOf(model.source(sleeve).extensions<CTopologyObserverExtension>().single().observers))
	}

	/** Moving vertices rewrites the form positions while keeping existing vertex targets valid. */
	@Test
	fun aPathFollowsAMeshThatWasMoved() {
		val moved = meshOf(floatArrayOf(1f, 1f, 5f, 1f, 5f, 5f, 1f, 4f), quadIndices)
		val (model, notices) = exportedWith(mapOf(tail to moved))
		val path = model.source(tail).extensions<CControllerExtension>().single()

		assertEquals(emptyList(), notices)
		assertContentEquals(moved.localPositions, model.source(tail).formPositions())
		assertFits(model, path)
	}

	/** Paths attached to an older mesh snapshot referenced only through a target point are also updated. */
	@Test
	fun aPathOnAnOlderCopyOfAMeshFollowsToo() {
		val file =
			fileWithPath { model, path ->
				val older = CArtMeshSource()
				older.guid = model.source(tail).guid
				val olderPath = CControllerExtension()
				olderPath._owner = older
				olderPath.targetPoints = CArrayList<Any?>(listOf(targetOf(MeshPointRef(), model.source(sleeve), 0, 10L)))
				older._extensions = CArrayList<Any?>(listOf(olderPath))
				assertNotNull(mutableGraphListOf(path.targetPoints)).add(targetOf(MeshPointRefEx(), model.source(tail), 0, -1L).apply { assertIs<MeshPointRef>(_point)._artMeshSource = older })
			}
		val (model, notices, pathCount) = exportedWith(mapOf(sleeve to withAnotherFace), file)
		val older = assertIs<CArtMeshSource>(model.source(tail).extensions<CControllerExtension>().single().points().last()._artMeshSource)

		assertEquals(emptyList(), notices)
		assertEquals(2, pathCount)
		assertFits(model, older.extensions<CControllerExtension>().single())
	}
}