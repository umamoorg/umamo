package org.umamo.ui.document

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.umamo.edit.DocumentKey
import org.umamo.edit.EditorMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.ExistingMesh
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.vertexCopyOf
import org.umamo.edit.clipboard.vertexPasteParameters
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.cmo3.import.cmo3AtlasIngest
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.deformerSelfAndDescendants
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.testkit.skipTest
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.transform.captureDrawableWorld
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.pasteVertices
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end gate pasting objects, art, and vertices across documents and exporting to CMO3.
 *
 * Writes exported files to `build/pasted-art` for shape-gate and official-editor inspection.  Skips without `cmo3.sample` or `cmo3.probe`.
 */
class PastedArtCmo3ExportGateTest {
	@get:Rule
	val temporaryFolder = TemporaryFolder()

	private val probes: List<File> = System.getProperty("cmo3.probe")?.split(',').orEmpty().map(::File).filter { file -> file.isFile }
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	/** Warp deformer copy paired with its descendant drawables. */
	private class CopiedWarp(val warp: Deformer.Warp, val drawables: List<DrawableId>, val objects: ObjectCopy)

	/** Shifts world origin to place the paste beside the originals, with one tile detached from its source file. */
	@Test
	fun artPastedIntoAnOpenedDocumentExportsAndReopens() =
		runBlocking {
			val (file, document) = openedSample()
			val copied = elsewhere(document.puppet).let { model -> model.copy(worldOriginX = model.worldOriginX - 120f, worldOriginZ = model.worldOriginZ - 80f) }
			val looseTile = copied.drawables.first { drawable -> drawable.id == tiledArtUnder(copied, largestWarpOf(copied)).first() }.atlasTileId
			val arm = copyOfLargestWarp(copied.copy(atlas = copied.atlas.copy(tiles = copied.atlas.tiles.map { tile -> if (tile.id == looseTile) tile.copy(source = null) else tile })))
			val originals = arm.drawables
			println("[pasted-art] ${file.name}: ${originals.size} drawable(s) under ${arm.warp.name}, over ${arm.objects.model.atlas.tiles.size} tile(s) of ${arm.objects.model.sources.size} file(s)")

			OpenDocumentWindow(document, this, temporaryFolder.root).whileOpen {
				val copies = pasted(arm.objects, document)
				val after = session.model.value
				val pasted = originals.map { drawableId -> copies.drawable(drawableId) }
				assertEquals(document.puppet.atlas.tiles.size + arm.objects.model.atlas.tiles.size, after.atlas.tiles.size, "every tile is art of its own")
				val beside = worldsAt(document.puppet, emptyMap(), originals).map { world -> FloatArray(world.size) { component -> world[component] + if (component % 2 == 0) 120f else 80f } }
				val restDrift = worstDrift(beside, worldsAt(after, emptyMap(), pasted))
				// Baking dropped parent warps into the child warp introduces minor rounding.
				assertTrue(restDrift <= 0.2f, "the paste rests as far from the origin as it did ($restDrift px)")

				val reopened = exportedAndReopened(file, "PastedArt")
				originals.zip(pasted).forEach { (original, copy) -> assertSameArt(document.puppet, original, document, reopened.puppet, copy, reopened) }
				originals.forEach { untouched -> assertSameArt(document.puppet, untouched, document, reopened.puppet, untouched, reopened) }
				assertDrawnAlike(after, reopened.puppet, pasted)
			}
		}

	/** Pastes keys outside the target document's narrower parameter range. */
	@Test
	fun keysPastTheRangeOfAnOpenedDocumentsParameterExportAndReopen() =
		runBlocking {
			val (file, document) = openedSample()
			val parameterId = assertNotNull(largestWarpOf(document.puppet).geometryGrid).axes.first().parameterId
			val own = document.puppet.parameters.single { parameter -> parameter.id == parameterId }
			val arm = copyOfLargestWarp(elsewhere(document.puppet).withKeysSpread(parameterId))
			val spread = keysOf(assertIs(arm.warp), parameterId)
			assertTrue(spread.first() < own.min || spread.last() > own.max, "probe: ${spread.toList()} is past ${own.min}..${own.max}")
			println("[pasted-art] ${file.name}: ${arm.warp.name} is keyed on ${parameterId.raw} at ${spread.toList()}, whose range is ${own.min}..${own.max}")

			OpenDocumentWindow(document, this, temporaryFolder.root).whileOpen {
				val copies = pasted(arm.objects, document)
				val after = session.model.value
				assertEquals(own, after.parameters.single { parameter -> parameter.id == parameterId })

				val reopened = exportedAndReopened(file, "PastedKeysPastRange")
				val copyId = assertIs<SelectionTarget.Deformer>(copies[SelectionTarget.Deformer(arm.warp.id)]).id
				assertContentEquals(spread, keysOf(assertIs(after.deformerById[copyId]), parameterId))
				assertContentEquals(spread, keysOf(assertIs(reopened.puppet.deformerById[copyId]), parameterId))
				assertDrawnAlike(after, reopened.puppet, arm.drawables.map { drawableId -> copies.drawable(drawableId) })
			}
		}

	/** Pastes an entire puppet into a blank document, expecting only atlas tiles and UVs to differ. */
	@Test
	fun aWholePuppetPastedIntoANewDocumentExportsAndReopens() =
		runBlocking {
			val (file, document) = openedSample()
			val puppet = document.puppet
			val everything =
				puppet.rootChildren.map { child ->
					when (child) {
						is OrgChild.Part -> SelectionTarget.Part(child.id)
						is OrgChild.Drawable -> SelectionTarget.Drawable(child.id)
					}
				} + puppet.deformers.map { deformer -> SelectionTarget.Deformer(deformer.id) }

			OpenDocumentWindow(newBlankDocument(), this, temporaryFolder.root).whileOpen {
				pasted(assertNotNull(puppet.objectCopyOf(everything)), document)
				val after = session.model.value
				val difference = diffPuppetModels(puppet, after)
				assertTrue(difference.parts.isEmpty() && difference.deformers.isEmpty() && difference.glues.isEmpty(), "${difference.parts} ${difference.deformers} ${difference.glues}")
				val changedFields = difference.drawables.flatMap { change -> assertIs<EntityDiff.Changed<DrawableId, DrawableField>>(change).fields }.toSet()
				assertEquals(setOf(DrawableField.ATLAS_TILE, DrawableField.MESH_UVS), changedFields)
				assertEquals(puppet.canvasWidth to puppet.canvasHeight, after.canvasWidth to after.canvasHeight)

				val meshes = puppet.drawables.filter { drawable -> drawable.mesh != null }.map { drawable -> drawable.id }
				assertDrawnAlike(puppet, after, meshes)
				val reopened = exportedAndReopened(file, "PastedWhole")
				meshes.forEach { drawableId -> assertSameArt(puppet, drawableId, document, reopened.puppet, drawableId, reopened) }
				assertDrawnAlike(after, reopened.puppet, meshes)
			}
		}

	/** Pastes copies of its own drawables into each corpus file whose art was never packed, which packs all of it. */
	@Test
	fun artPastedIntoANeverPackedFileExportsAndReopens() =
		runBlocking {
			val neverPacked = probes.filter { file -> (Cmo3.read(file).root as? CModelSource)?.let { root -> cmo3AtlasIngest(root).atlas }?.let { atlas -> atlas.tiles.isNotEmpty() && !atlas.storedUvsAddressPages } == true }

			if (neverPacked.isEmpty()) {
				skipTest("no cmo3.probe file has art that was never packed")
			}

			for (file in neverPacked) {
				val document = opened(file.readBytes(), file.name, file.path)
				val puppet = elsewhere(document.puppet)
				val tiled = puppet.drawables.filter { drawable -> drawable.mesh != null && drawable.atlasTileId != null }
				val originals = tiled.map { drawable -> drawable.id }
				println("[pasted-art] ${file.name}: ${originals.size} drawable(s) that sample their own layers")

				OpenDocumentWindow(document, this, temporaryFolder.root).whileOpen {
					val copies = pasted(assertNotNull(puppet.objectCopyOf(originals.map { drawableId -> SelectionTarget.Drawable(drawableId) })), document)
					val after = session.model.value
					assertTrue(after.atlas.storedUvsAddressPages && after.atlas.tiles.all { tile -> tile.placement != null }, "probe: all of it is packed")

					// The export says which drawables of the file have new texture coordinates, as it does after any repack.
					val reopened = exportedAndReopened(file, "NeverPacked") { notice -> notice is ExportNotice.WeldDivergence && notice.drawableNames.toSet() == tiled.map { drawable -> drawable.name }.toSet() }

					for ((original, copy) in originals.map { drawableId -> drawableId to copies.drawable(drawableId) }) {
						assertSameArt(document.puppet, original, document, reopened.puppet, original, reopened)
						assertSameArt(document.puppet, original, document, reopened.puppet, copy, reopened)
						assertTrue(worstDrift(worldsAt(after, emptyMap(), listOf(original, copy)), worldsAt(reopened.puppet, emptyMap(), listOf(original, copy))) <= 1e-2f)
					}
				}
			}
		}

	/** Pastes partial meshes (including a loose edge and isolated vertex) into keyed and skinned meshes. */
	@Test
	fun verticesPastedIntoAnotherMeshExportAndReopen() = assertPastedVerticesExport("PastedVertices", ExistingMesh.Keep)

	/** Replaces target meshes with pasted vertices while preserving glued vertices. */
	@Test
	fun verticesPastedInPlaceOfAnotherMeshExportAndReopen() = assertPastedVerticesExport("ReplacedVertices", ExistingMesh.Replace)

	/** Vertex paste test case pairing source and target drawables. */
	private class MeshPaste(val source: Drawable, val target: Drawable, val fromAnotherDocument: Boolean)

	private fun assertPastedVerticesExport(name: String, existingMesh: ExistingMesh) =
		runBlocking {
			val (file, document) = openedSample()
			val puppet = document.puppet
			val replaces = existingMesh == ExistingMesh.Replace
			val keyed = puppet.drawables.first { drawable -> drawable.parentDeformerId?.let(puppet.deformerById::get) is Deformer.Warp && (drawable.geometryGrid?.cells?.size ?: 0) > 1 && canTakeVertices(puppet, drawable) }
			val skinned = puppet.drawables.firstOrNull { drawable -> drawable.skin != null && canTakeVertices(puppet, drawable) }
			val glued = puppet.drawables.firstOrNull { drawable -> drawable.skin == null && drawable.id != keyed.id && gluedVerticesOnFaces(puppet, drawable).size > 2 && canTakeVertices(puppet, drawable) }
			// Its own layout is another mesh's when it comes from another document.
			val pastes = listOfNotNull(keyed, skinned).map { target -> MeshPaste(nearestMeshTo(puppet, target), target, fromAnotherDocument = false) } + listOfNotNull(glued?.takeIf { replaces }?.let { target -> MeshPaste(target, target, fromAnotherDocument = true) })
			println("[pasted-art] ${file.name}: ${if (glued == null) "no glued mesh to paste into" else "${glued.name} (${glued.id.raw}) has ${gluedVerticesOnFaces(puppet, glued).size} glued vertices"}")

			OpenDocumentWindow(document, this, temporaryFolder.root).whileOpen {
				session.setMode(EditorMode.Edit)

				for (paste in pastes) {
					val target = paste.target
					val copy = mostOf(puppet, paste.source)
					edit(target.id)
					session.pasteVertices(copy, paste.fromAnotherDocument)
					session.adjustLastOperation(vertexPasteParameters(existingMesh))

					val mesh = assertNotNull(session.model.value.meshOf(target.id))
					val before = assertNotNull(target.mesh)
					val firstPasted = mesh.vertexCount - copy.vertices.size

					if (replaces) {
						val glueLeft = gluedVerticesOnFaces(puppet, target).size - gluedVerticesOnFaces(session.model.value, session.model.value.drawables.single { drawable -> drawable.id == target.id }).size
						assertTrue(firstPasted >= glueLeft, "every glued vertex is in the mesh")
						assertEquals(copy.triangles.size to 2, mesh.indices.size to mesh.looseEdges.size)
						println("[pasted-art]   $firstPasted vertices of ${target.name} are left for their glue")
					} else {
						assertEquals(before.vertexCount, firstPasted)
						assertEquals(before.indices.size + copy.triangles.size to before.looseEdges.size + 2, mesh.indices.size to mesh.looseEdges.size)
					}

					val landed = worldsAt(session.model.value, emptyMap(), listOf(target.id)).single().copyOfRange(firstPasted * 2, mesh.vertexCount * 2)
					val miss = worstDrift(listOf(copy.world), listOf(landed))
					println("[pasted-art] ${file.name}: ${copy.vertices.size} vertices and ${copy.triangles.size / 3} faces of ${paste.source.name} (${paste.source.id.raw}) land in ${target.name} (${target.id.raw}) within $miss px")
					assertTrue(miss <= 0.1f, "they land where they were copied ($miss px)")
				}

				val after = session.model.value
				val pastedInto = pastes.map { paste -> paste.target }
				assertEquals(gluePairCountsOf(puppet), gluePairCountsOf(after), "no glue lost a pair")
				val namesPastedInto = pastedInto.map { drawable -> drawable.name }.toSet()
				val reducedWeights = skinned?.let { drawable -> ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinWeightsReduced(listOf(drawable.name))) }
				val notices = ArrayList<ExportNotice>()
				// Edited meshes emit WeldDivergence; replaced meshes may also drop deform paths and reduce skin weights.
				val reopened =
					exportedAndReopened(file, name) { notice ->
						notices.add(notice)
						notice == reducedWeights || (notice is ExportNotice.WeldDivergence && notice.drawableNames.toSet() == namesPastedInto) || (replaces && namesPastedInto.containsAll(namesWithoutTheirPath(notice)))
					}
				val untouched = puppet.drawables.first { drawable -> pastedInto.none { target -> target.id == drawable.id } && canTakeVertices(puppet, drawable) }

				for (drawableId in (pastedInto + untouched).map { drawable -> drawable.id }) {
					assertSameArt(after, drawableId, document, reopened.puppet, drawableId, reopened)
					val expected = assertNotNull(after.meshOf(drawableId))
					val actual = assertNotNull(reopened.puppet.meshOf(drawableId))
					assertContentEquals(expected.looseEdges, actual.looseEdges)
					assertEquals(gluedPlacesOf(after, drawableId), gluedPlacesOf(reopened.puppet, drawableId), "${drawableId.raw} is glued at the same vertices")

					// Skinned meshes are stored per segment, so face ordering differs on reload.
					if (drawableId == skinned?.id) {
						assertEquals(facesOf(expected), facesOf(actual))
					} else {
						assertContentEquals(expected.indices, actual.indices)
					}
				}

				for (target in pastedInto) {
					if (target.id == skinned?.id && notices.any { notice -> notice == reducedWeights }) {
						// It moves a little differently from here on, and rests where it did.
						println("[pasted-art]   the weights of ${target.name} were reduced")
						assertTrue(worstDrift(worldsAt(after, emptyMap(), listOf(target.id)), worldsAt(reopened.puppet, emptyMap(), listOf(target.id))) <= 1e-2f)
					} else {
						assertDrawnAlike(after, reopened.puppet, listOf(target.id))
					}
				}
			}
		}

	/** The vertices of a drawable that are glued to another one and have a face. */
	private fun gluedVerticesOnFaces(model: PuppetModel, drawable: Drawable): Set<Int> = gluedPlacesOf(model, drawable.id).map { (vertexIndex) -> vertexIndex as Int }.toSet() intersect drawable.mesh?.indices?.toSet().orEmpty()

	/** Each glued vertex of a drawable, with the drawable and vertex it is glued to and both weights. */
	private fun gluedPlacesOf(model: PuppetModel, drawableId: DrawableId): Set<List<Any>> =
		model.glues
			.flatMap { glue ->
				glue.pairs.flatMap { pair ->
					listOfNotNull(
						listOf(pair.indexA, glue.meshB, pair.indexB, pair.weightA, pair.weightB).takeIf { glue.meshA == drawableId },
						listOf(pair.indexB, glue.meshA, pair.indexA, pair.weightB, pair.weightA).takeIf { glue.meshB == drawableId },
					)
				}
			}.toSet()

	/** The drawables a notice says lost a deform path, or a name no drawable has when it says something else. */
	private fun namesWithoutTheirPath(notice: ExportNotice): List<String> = ((notice as? ExportNotice.UnsupportedChange)?.reason as? ExportNoticeReason.DeformPathsDropped)?.drawableNames ?: listOf("")

	private fun gluePairCountsOf(model: PuppetModel): List<Int> = model.glues.map { glue -> glue.pairs.size }

	private suspend fun openedSample(): Pair<File, PuppetDocument> {
		val file = sample ?: skipTest("cmo3.sample not present; skipping the pasted art export gate")

		return file to opened(file.readBytes(), file.name, file.path)
	}

	/** Pastes [objects] with source art from [from] and returns the original-to-pasted target mapping. */
	private suspend fun OpenDocumentWindow.pasted(objects: ObjectCopy, from: PuppetDocument): Map<SelectionTarget, SelectionTarget> {
		val clipboard = EditorClipboard().apply { content = ClipboardContent.Objects(objects, DocumentKey(), from.artRasters) }
		paste(clipboard)

		return assertIs<ClipboardContent.Objects>(clipboard.content).lastPastedIn(session.documentKey)
	}

	private fun Map<SelectionTarget, SelectionTarget>.drawable(original: DrawableId): DrawableId = assertIs<SelectionTarget.Drawable>(this[SelectionTarget.Drawable(original)]).id

	/** The faces of a mesh in one fixed order, each from its lowest corner on in the direction it winds. */
	private fun facesOf(mesh: DrawableMesh): List<List<Int>> =
		mesh.indices.toList().chunked(3).map { face -> face.indexOf(face.min()).let { lowest -> face.drop(lowest) + face.take(lowest) } }.sortedWith(compareBy({ face -> face[0] }, { face -> face[1] }, { face -> face[2] }))

	/** Makes one drawable the mesh that is edited. */
	private fun OpenDocumentWindow.edit(drawableId: DrawableId) {
		val owner = ElementOwner.Drawable(drawableId)
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(drawableId)), SelectionTarget.Drawable(drawableId)))
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner))
		assertEquals(drawableId, session.meshSelection.value.activeDrawableId, "probe: the session edits ${drawableId.raw}")
	}

	private fun canTakeVertices(model: PuppetModel, drawable: Drawable): Boolean = drawable.atlasTileId != null && (drawable.mesh?.indices?.size ?: 0) >= 30 && captureDrawableWorld(model, emptyMap(), drawable.id) != null

	/** The mesh whose middle is closest to that of [target], so that most of what is copied lands on it. */
	private fun nearestMeshTo(model: PuppetModel, target: Drawable): Drawable {
		val candidates = model.drawables.filter { drawable -> drawable.id != target.id && canTakeVertices(model, drawable) }

		fun middleOf(drawable: Drawable): Pair<Double, Double> {
			val world = worldsAt(model, emptyMap(), listOf(drawable.id)).single()

			return world.indices.filter { component -> component % 2 == 0 }.map { component -> world[component] }.average() to world.indices.filter { component -> component % 2 == 1 }.map { component -> world[component] }.average()
		}

		val (middleX, middleZ) = middleOf(target)

		return candidates.minBy { drawable -> middleOf(drawable).let { (x, z) -> hypot(x - middleX, z - middleZ) } }
	}

	/** A mesh without the faces at one of its edges and at one other vertex, and with that edge and that vertex: enough of it to be seen in an editor. */
	private fun mostOf(model: PuppetModel, drawable: Drawable): VertexCopy {
		val corners = assertNotNull(drawable.mesh).indices.toList().chunked(3)
		val edge = corners.first().take(2)
		val besideTheEdge = corners.filter { face -> face.any(edge::contains) }.flatten().toSet()
		val alone = corners.flatten().last { corner -> corner !in besideTheEdge }
		val faces = corners.filter { face -> alone !in face && face.none(edge::contains) }.flatten()
		assertTrue(faces.isNotEmpty(), "probe: ${drawable.id.raw} has faces away from both")

		return assertNotNull(model.vertexCopyOf(drawable.id, (faces + edge + alone).distinct().toIntArray(), faces.toIntArray(), edge.toIntArray(), worldsAt(model, emptyMap(), listOf(drawable.id)).single()))
	}

	/** Exports to `build/pasted-art`, reopens, and asserts an unedited re-export keeps `main.xml` byte-identical. */
	private suspend fun OpenDocumentWindow.exportedAndReopened(sample: File, name: String, expected: (ExportNotice) -> Boolean = { false }): Cmo3Document {
		val exportedBytes = export(expected)
		val exportFile = File("build/pasted-art/${sample.nameWithoutExtension}${name}ExportTest.cmo3")
		exportFile.parentFile.mkdirs()
		exportFile.writeBytes(exportedBytes)
		println("[pasted-art]   wrote ${exportFile.absolutePath}")

		val reopened = assertIs<Cmo3Document>(opened(exportedBytes, "gate.cmo3", "/art/gate.cmo3"))
		assertEquals(session.model.value.drawables.map { drawable -> drawable.id }.toSet(), reopened.puppet.drawables.map { drawable -> drawable.id }.toSet())
		val identity = prepareCmo3Export(reopened, reopened.puppet, reopened.textures, "gate", 0L, 0)
		assertTrue(identity.report.isEmpty, "an unedited export owes nothing: ${identity.report.notices}")
		assertContentEquals(mainXmlOf(exportedBytes), mainXmlOf(Cmo3.write(identity.model)), "main.xml survives the reopen byte-identical")

		return reopened
	}

	/** Asserts the drawables are where [expected] has them, at rest and at each end of every parameter. */
	private fun assertDrawnAlike(expected: PuppetModel, actual: PuppetModel, drawableIds: List<DrawableId>) {
		val poses = listOf(emptyMap<ParameterId, Float>()) + expected.parameters.flatMap { parameter -> listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max)) }
		val expectedWorlds = poses.map { pose -> worldsAt(expected, pose, drawableIds) }
		assertTrue(expectedWorlds.maxOf { worlds -> worstDrift(expectedWorlds.first(), worlds) } > 1f, "probe: the parameters move them")
		val drift = poses.zip(expectedWorlds).maxOf { (pose, worlds) -> worstDrift(worlds, worldsAt(actual, pose, drawableIds)) }
		println("[pasted-art]   ${drawableIds.size} drawable(s) are drawn within $drift px over ${poses.size} poses")
		assertTrue(drift <= 1e-2f, "they are drawn where they were ($drift px)")
	}

	/** Returns a copy of [model] with all source files relocated so nothing matches the target document. */
	private fun elsewhere(model: PuppetModel): PuppetModel = model.copy(sources = model.sources.map { source -> source.copy(path = "/elsewhere/${source.name}", contentHash = null) })

	/** The warp with the most art under it, among those with 3 to 12 drawables that all have a tile. */
	private fun largestWarpOf(model: PuppetModel): Deformer.Warp =
		model.deformers.filterIsInstance<Deformer.Warp>().filter { candidate -> tiledArtUnder(model, candidate).size in 3..12 }.maxBy { candidate -> tiledArtUnder(model, candidate).size }

	private fun copyOfLargestWarp(model: PuppetModel): CopiedWarp {
		val warp = largestWarpOf(model)
		val drawables = tiledArtUnder(model, warp)
		val targets = model.deformerSelfAndDescendants(warp.id).map { deformerId -> SelectionTarget.Deformer(deformerId) } + drawables.map { drawableId -> SelectionTarget.Drawable(drawableId) }

		return CopiedWarp(warp, drawables, assertNotNull(model.objectCopyOf(targets)))
	}

	/** The model with one parameter's range, and every deformer and drawable key on it, twice as wide. */
	private fun PuppetModel.withKeysSpread(parameterId: ParameterId): PuppetModel {
		fun <TForm> KeyformGrid<TForm>.spread(): KeyformGrid<TForm> =
			KeyformGrid(axes.map { axis -> if (axis.parameterId == parameterId) KeyformAxis(axis.parameterId, FloatArray(axis.keys.size) { index -> axis.keys[index] * 2f }) else axis }, cells)

		fun ChannelGrids.spread(): ChannelGrids = ChannelGrids(gridsByChannel.mapValues { (_, grid) -> grid.spread() })

		return copy(
			parameters = parameters.map { parameter -> if (parameter.id == parameterId) parameter.copy(min = parameter.min * 2f, max = parameter.max * 2f) else parameter },
			deformers =
				deformers.map { deformer ->
					when (deformer) {
						is Deformer.Warp -> deformer.copy(geometryGrid = deformer.geometryGrid?.spread(), channelGrids = deformer.channelGrids.spread())
						is Deformer.Rotation -> deformer.copy(geometryGrid = deformer.geometryGrid?.spread(), channelGrids = deformer.channelGrids.spread())
					}
				},
			drawables = drawables.map { drawable -> drawable.copy(geometryGrid = drawable.geometryGrid?.spread(), channelGrids = drawable.channelGrids.spread()) },
		)
	}

	private fun keysOf(warp: Deformer.Warp, parameterId: ParameterId): FloatArray = assertNotNull(warp.geometryGrid).axes.single { axis -> axis.parameterId == parameterId }.keys

	/** The drawables under [warp], at any depth, when each has a mesh and a tile; else none. */
	private fun tiledArtUnder(model: PuppetModel, warp: Deformer.Warp): List<DrawableId> {
		val inside = model.deformerSelfAndDescendants(warp.id).toSet()
		val art = model.drawables.filter { drawable -> drawable.parentDeformerId in inside }

		return if (art.all { drawable -> drawable.mesh != null && drawable.atlasTileId != null }) art.map { drawable -> drawable.id } else emptyList()
	}

	/** Asserts two drawables show the same pixels at every vertex: the same art, and the same coordinates in it. */
	private fun assertSameArt(expectedModel: PuppetModel, expectedId: DrawableId, expectedIn: PuppetDocument, actualModel: PuppetModel, actualId: DrawableId, actualIn: PuppetDocument) {
		val expected = expectedModel.drawables.first { drawable -> drawable.id == expectedId }
		val actual = actualModel.drawables.first { drawable -> drawable.id == actualId }
		val expectedArt = assertNotNull(expectedIn.artRasters.decodeRaster(assertNotNull(expected.atlasTileId)))
		val actualArt = assertNotNull(actualIn.artRasters.decodeRaster(assertNotNull(actual.atlasTileId)), "$actualId has art")
		assertEquals(expectedArt.width to expectedArt.height, actualArt.width to actualArt.height, "$actualId's art is of its size")
		assertContentEquals(expectedArt.rgba, actualArt.rgba, "$actualId has its own art")
		val expectedUvs = applyAffine(assertNotNull(expected.mesh).uvs, assertNotNull(expectedModel.atlas.storedToArtAffineForTile(assertNotNull(expected.atlasTileId))))
		val actualUvs = applyAffine(assertNotNull(actual.mesh).uvs, assertNotNull(actualModel.atlas.storedToArtAffineForTile(assertNotNull(actual.atlasTileId))))
		assertTrue(worstDrift(listOf(expectedUvs), listOf(actualUvs)) <= 1e-3f, "$actualId samples its art where the original does")
	}

	private fun mainXmlOf(bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content

	private fun worldsAt(model: PuppetModel, pose: Map<ParameterId, Float>, drawableIds: List<DrawableId>): List<FloatArray> = captureDrawableWorlds(model, pose, drawableIds).map { geometry -> geometry.world }

	private fun worstDrift(first: List<FloatArray>, second: List<FloatArray>): Float {
		assertEquals(first.map { positions -> positions.size }, second.map { positions -> positions.size }, "the same vertex counts on both sides")

		return first.zip(second).maxOf { (left, right) -> left.indices.maxOf { index -> abs(left[index] - right[index]) } }
	}
}