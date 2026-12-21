package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.cmo3.Cmo3TextureFrames
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3GraphIndex
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.carryingDeformers
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A skin bound to a drawable whose art a file does not store in an atlas page's own frame, through the CMO3 export.
 * Such a drawable's texture coordinates are stored in the editor's cache frame, and a coordinate brought into that
 * frame again does not always land on the bits the file holds.  The hidden mesh keeps the file's, so its segments
 * have to be written with the file's too, or the chain's meshes no longer hold one vertex's coordinates alike and
 * the chain is not found again as the drawable it was cut from (docs/format/CMO3.md §3 Skinning Chains).
 *
 * The export is kept under build/skin for the shape gate and the official editor.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no file with such a drawable.
 */
class SkinOffPageArtExportCorpusTest {
	private val exportDirectory = File("build/skin")

	/**
	 * A file and one of its drawables whose stored texture coordinates do not come back bit for bit from the model's.
	 *
	 * @property File        file     The file.
	 * @property PuppetModel puppet   The file's puppet as stored.
	 * @property Drawable    drawable The drawable.
	 */
	private class Sample(val file: File, val puppet: PuppetModel, val drawable: Drawable)

	/**
	 * The first corpus file that holds no chain of its own and a drawable, with a mesh of some size, whose stored
	 * texture coordinates a plain conversion of its model coordinates does not give back.
	 *
	 * @return Sample? The file and the drawable, or null when the corpus has none.
	 */
	private fun sample(): Sample? {
		for (file in SkinningCorpus.cmo3Files) {
			val root = Cmo3.read(file).root as? CModelSource ?: continue

			if (surveySkinning(root).chains.isNotEmpty()) {
				continue
			}

			val puppet = Cmo3Import.fromModelSource(root)
			val frames = Cmo3TextureFrames(root)
			val sourceById = Cmo3GraphIndex(root).drawableByIdStr
			val drawable =
				puppet.drawables.firstOrNull { drawable ->
					val mesh = drawable.mesh
					val source = sourceById[drawable.id.raw]
					val stored = source?.uvs as? FloatArray

					if (mesh == null || source == null || stored == null || mesh.vertexCount < 8 || !drawable.isVisible) {
						return@firstOrNull false
					}

					val converted = frames.storedUvsOf(source, mesh.uvs, drawable.atlasTileId?.let { tileId -> puppet.atlas.storedToArtAffineForTile(tileId) })

					converted.size == stored.size && converted.indices.any { componentIndex -> converted[componentIndex].toRawBits() != stored[componentIndex].toRawBits() }
				}

			if (drawable != null) {
				return Sample(file, puppet, drawable)
			}
		}

		return null
	}

	/**
	 * The sample's puppet with its drawable bound to two bones that do not carry it yet, each given half of every
	 * vertex of the given mesh.
	 *
	 * @param Sample       sample The file and the drawable.
	 * @param DrawableMesh mesh   The mesh the session's drawable has.
	 * @return PuppetModel The session's puppet.
	 */
	private fun boundToTwoBones(sample: Sample, mesh: DrawableMesh): PuppetModel {
		val bones = sample.puppet.deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> bone.id !in sample.drawable.carryingDeformers() }.take(2)

		if (bones.size < 2) {
			skipTest("${sample.file.name} has no two bones to bind ${sample.drawable.id.raw} to; skipping the off-page skin export")
		}

		val everyVertex = IntArray(mesh.vertexCount) { vertexIndex -> vertexIndex }
		val skin = SkinBinding(bones.map { bone -> SkinInfluence(bone.id, everyVertex, FloatArray(mesh.vertexCount) { 0.5f }, FloatArray(mesh.vertexCount * 2)) })

		return sample.puppet.copy(drawables = sample.puppet.drawables.map { held -> if (held.id == sample.drawable.id) held.copy(mesh = mesh, skin = skin) else held })
	}

	/**
	 * A session's puppet exported onto the sample's file, kept, and read again.
	 *
	 * @param Sample      sample  The file.
	 * @param PuppetModel session The session's puppet.
	 * @param String      label   What the session did, as a part of the kept file's name.
	 * @return CModelSource The written file's graph.
	 */
	private fun exported(sample: Sample, session: PuppetModel, label: String): CModelSource {
		val target = Cmo3.read(sample.file)

		Cmo3Export.apply(session, target)
		val written = Cmo3.write(target)
		exportDirectory.mkdirs()
		File(exportDirectory, "${sample.file.nameWithoutExtension}${label}ExportTest.cmo3").writeBytes(written)

		return assertIs<CModelSource>(Cmo3.read(written).root)
	}

	@Test
	fun aSkinBoundToArtOffThePageIsFoundAgainAsItsDrawable() {
		val sample = sample() ?: skipTest("cmo3.probe lists no file with a drawable stored off its atlas page's frame; skipping the off-page skin export")
		val drawable = sample.drawable
		val session = boundToTwoBones(sample, assertNotNull(drawable.mesh))
		val reopened = exported(sample, session, "SkinOffPageArt")
		val survey = surveySkinning(reopened)
		val chain = survey.chains.single()
		val check = checkChain(chain, survey, Cmo3Import.fromModelSource(reopened))

		assertEquals(drawable.id, chain.original?.drawableId, "the chain's hidden mesh is the drawable")
		assertEquals(emptyList(), check.violations.map { violation -> violation.description }, "every copy of a vertex holds the coordinates its other copy does")
		assertEquals(0, assertNotNull(check.original).uvsDiffer, "and the ones the hidden mesh does")

		val merged = Cmo3Import.importModelSource(reopened, liftSkinning = true)
		val skin = assertNotNull(session.drawables.single { held -> held.id == drawable.id }.skin)

		assertEquals(emptyList(), merged.refusedChains.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(drawable.id, merged.liftedChains.single().originalId, "merged again, the chain is the drawable it was cut from")
		assertEquals(skin.influences.map { influence -> influence.deformerId }, assertNotNull(merged.puppet.drawables.single { held -> held.id == drawable.id }.skin).influences.map { influence -> influence.deformerId })
	}

	/**
	 * With a vertex added to the mesh, the hidden mesh is rewritten too.  Each vertex the file already had keeps the
	 * coordinates the file stores for it, in every mesh of the chain, and the new one, which the file holds nowhere,
	 * is brought into the stored frame.
	 */
	@Test
	fun aVertexTheFileHoldsKeepsItsStoredCoordinatesWhenItsMeshIsRewritten() {
		val sample = sample() ?: skipTest("cmo3.probe lists no file with a drawable stored off its atlas page's frame; skipping the off-page skin export")
		val drawable = sample.drawable
		val mesh = assertNotNull(drawable.mesh)
		val added = mesh.vertexCount
		// One more vertex, between the first triangle's first two corners, drawn by one more triangle.
		val first = mesh.indices[0]
		val second = mesh.indices[1]

		/**
		 * An interleaved array with the midpoint of the two corners' pairs after its last pair.
		 *
		 * @param FloatArray pairs The array, two floats per vertex.
		 * @return FloatArray The array, two floats longer.
		 */
		fun withMidpoint(pairs: FloatArray): FloatArray = pairs + floatArrayOf((pairs[first * 2] + pairs[second * 2]) / 2f, (pairs[first * 2 + 1] + pairs[second * 2 + 1]) / 2f)

		val grown = DrawableMesh(withMidpoint(mesh.positions), withMidpoint(mesh.localPositions), withMidpoint(mesh.uvs), mesh.indices + intArrayOf(first, second, added))
		val bound = boundToTwoBones(sample, grown)
		val session =
			bound.copy(
				drawables =
					bound.drawables.map { held ->
						if (held.id != drawable.id) {
							held
						} else {
							held.copy(geometryGrid = held.geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(withMidpoint(cell.form.positionDeltas))) }) }, blendShapes = emptyList())
						}
					},
			)
		val storedBefore = assertNotNull(Cmo3GraphIndex(assertIs<CModelSource>(Cmo3.read(sample.file).root)).drawableByIdStr.getValue(drawable.id.raw).uvs as? FloatArray)
		val reopened = exported(sample, session, "SkinOffPageArtVertexAdded")
		val survey = surveySkinning(reopened)
		val chain = survey.chains.single()
		val original = assertNotNull(chain.original)

		assertEquals(drawable.id, original.drawableId)
		assertEquals(added + 1, original.uids.size, "the hidden mesh has the new vertex")
		assertTrue(storedBefore.contentEquals(original.uvs.copyOf(storedBefore.size)), "each vertex the file had is stored as the file stored it")
		assertTrue((chain.segments + original).all { segment -> segment.uvs.all { coordinate -> coordinate.isFinite() } }, "and the new one is stored as a coordinate")
		assertEquals(emptyList(), checkChain(chain, survey, Cmo3Import.fromModelSource(reopened)).violations.map { violation -> violation.description })
	}
}