package org.umamo.interop.cmo3

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.skinning.ChainViolation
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
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The CMO3 import's lift option on files Umamo wrote itself, which need no corpus: a file with no skinning chain
 * imports the same asked or not, and a glue that only looks like a skinning glue is reported and left alone.
 */
class Cmo3SkinLiftImportTest {
	private val leftId = DrawableId("ArtMesh1")
	private val rightId = DrawableId("ArtMesh2")
	private val upperBone = DeformerId("Upper")
	private val lowerBone = DeformerId("Lower")

	/**
	 * A quad on the 16 px canvas, sampling its own half of the page: two drawables on one piece of art would be
	 * written onto one canvas placement, and these two are different art.
	 *
	 * @param DrawableId id     The drawable.
	 * @param DeformerId parent Its bone.
	 * @param Float      left   Its left edge on the canvas.
	 * @param Float      uLeft  The left edge of the half of the page it samples.
	 * @return Drawable The quad, its corners wound left-top, right-top, right-bottom, left-bottom.
	 */
	private fun quad(id: DrawableId, parent: DeformerId, left: Float, uLeft: Float): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(left, 2f, left + 6f, 2f, left + 6f, 8f, left, 8f), floatArrayOf(uLeft, 0f, uLeft + 0.5f, 0f, uLeft + 0.5f, 1f, uLeft, 1f), intArrayOf(0, 1, 2, 0, 2, 3)),
			geometryGrid = null,
		)

	/**
	 * An unkeyed bone at the canvas's middle.
	 *
	 * @param DeformerId  id     The bone.
	 * @param DeformerId? parent The bone it hangs from.
	 * @return Deformer.Rotation The bone.
	 */
	private fun bone(id: DeformerId, parent: DeformerId?): Deformer.Rotation =
		Deformer.Rotation(
			id = id,
			name = id.raw,
			parent = parent,
			partId = null,
			baseAngle = 0f,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(8f, 8f, 0f, 1f)))),
			length = 4f,
		)

	/**
	 * Two quads, each under its own bone, welded by [glues].
	 *
	 * @param List<Glue> glues The glue between them.
	 * @return PuppetModel The puppet.
	 */
	private fun puppet(glues: List<Glue>): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = listOf(bone(upperBone, null), bone(lowerBone, upperBone)),
			drawables = listOf(quad(leftId, upperBone, 1f, 0f), quad(rightId, lowerBone, 9f, 0.5f)),
			rootChildren = listOf(OrgChild.Drawable(leftId), OrgChild.Drawable(rightId)),
			rootPartId = null,
			glues = glues,
			canvasWidth = 16f,
			canvasHeight = 16f,
			worldOriginX = 8f,
			worldOriginZ = -8f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	/**
	 * A puppet converted to a fresh CMO3 and parsed back.
	 *
	 * @param PuppetModel model The puppet.
	 * @return CModelSource The parsed file's model root.
	 */
	private fun writtenAndRead(model: PuppetModel): CModelSource {
		val page = PngCodec.write(RasterImage(16, 16, ByteArray(16 * 16 * 4) { index -> if (index % 4 == 3) 0xFF.toByte() else 0x40 }))
		val converted =
			Cmo3Conversion.freshCmo3(
				puppet = model,
				pages = listOf(Cmo3PageImage(page, 16, 16)),
				pageIndexByDrawableId = mapOf(leftId.raw to 0, rightId.raw to 0),
				modelName = "lift",
				nowMillis = 0L,
				obfuscateKey = 0,
			)

		return assertIs<CModelSource>(Cmo3.read(Cmo3.write(converted.model)).root)
	}

	/** A file with no glue has no chain: asked to lift, the import gives the same puppet and reports nothing. */
	@Test
	fun aFileWithNoChainImportsTheSameAskedOrNot() {
		val root = writtenAndRead(puppet(emptyList()))
		val asStored = Cmo3Import.importModelSource(root)
		val asked = Cmo3Import.importModelSource(root, liftSkinning = true)

		assertTrue(diffPuppetModels(asStored.puppet, asked.puppet).isEmpty)
		assertEquals(emptyList(), asked.liftedChains)
		assertEquals(emptyList(), asked.refusedChains)
	}

	/** A hand-placed glue whose pairs join different vertices is no chain, and the import leaves it alone. */
	@Test
	fun aGlueBetweenDifferentVerticesIsNoChain() {
		val root = writtenAndRead(puppet(listOf(Glue(leftId, rightId, listOf(GluePair(1, 0, 0.5f, 0.5f), GluePair(2, 3, 0.5f, 0.5f))))))
		val asked = Cmo3Import.importModelSource(root, liftSkinning = true)

		assertEquals(1, asked.puppet.glues.size)
		assertEquals(emptyList(), asked.liftedChains)
		assertEquals(emptyList(), asked.refusedChains)
	}

	/**
	 * A glue Umamo wrote onto fresh UID tables looks like a skinning glue when its meshes have equal vertex counts
	 * and every pair joins equal indices.  The checks refuse it, since the two meshes are not copies of one, and the
	 * import reports the chain and gives the puppet as stored.
	 */
	@Test
	fun aGlueThatOnlyLooksLikeSkinningIsReportedAndLeftAlone() {
		val root = writtenAndRead(puppet(listOf(Glue(leftId, rightId, listOf(GluePair(1, 1, 0.5f, 0.5f), GluePair(2, 2, 0.5f, 0.5f))))))
		val asStored = Cmo3Import.importModelSource(root)
		val asked = Cmo3Import.importModelSource(root, liftSkinning = true)
		val refused = asked.refusedChains.single()

		assertEquals(emptyList(), asked.liftedChains)
		assertEquals(listOf(leftId, rightId), refused.segmentIds)
		assertTrue(refused.violations.any { violation -> violation is ChainViolation.CopiesDisagree }, "the copies sit apart: ${refused.violations.map { violation -> violation.description }}")
		assertTrue(diffPuppetModels(asStored.puppet, asked.puppet).isEmpty, "a refused chain changes nothing")
		assertEquals(emptyList(), asStored.refusedChains, "nothing is reported unless the import is asked to lift")
	}
}