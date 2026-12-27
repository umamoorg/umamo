package org.umamo.interop.skinning

import org.umamo.format.moc3.Moc3
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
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
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A skin through the MOC3 export and back through the import: the bake Umamo writes of a skinned drawable is merged
 * into that drawable again when it is opened, whatever the skin leaves its parent and however few bones carry it.
 * A bake holds no vertex ids, so its chains are found by the signature alone (docs/format/MOC3.md §5.6), and these
 * are the shapes an export writes that the Skinning command never does.
 */
class SkinBakeRoundTripTest {
	private val drawableId = DrawableId("ArtMesh1")
	private val partId = PartId("Body")
	private val boneId = DeformerId("Bone")
	private val fade = ParameterId("ParamFade")

	/** The hidden mesh a chain is cut from is left out of a bake, as the export dialog leaves it out. */
	private val asTheDialogExports = Moc3ExportOptions(exportHiddenDrawables = false)

	/**
	 * A quad over the 8 px canvas under no deformer, in a part, beside a bone at the canvas's middle.
	 *
	 * @param SkinBinding skin The quad's skin.
	 * @return PuppetModel The rig.
	 */
	private fun puppet(skin: SkinBinding): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(fade, "Fade", 0f, 1f, 0f, ParameterKind.BLEND_SHAPE)),
			parts = listOf(Part(id = partId, name = "Body", children = listOf(OrgChild.Drawable(drawableId)))),
			deformers =
				listOf(
					Deformer.Rotation(
						id = boneId,
						name = boneId.raw,
						parent = null,
						partId = partId,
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
						texturePage = 0,
						mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(1f, 1f, 7f, 1f, 7f, 7f, 1f, 7f), floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), intArrayOf(0, 1, 2, 0, 2, 3)),
						geometryGrid = null,
						skin = skin,
					),
				),
			rootChildren = listOf(OrgChild.Part(partId)),
			rootPartId = null,
			canvasWidth = 8f,
			canvasHeight = 8f,
			worldOriginX = 4f,
			worldOriginZ = -4f,
			runtimeTarget = RuntimeTarget.Cubism53,
		)

	/**
	 * A session's rig written to a bake and opened again, its chains merged.
	 *
	 * @param PuppetModel session The rig.
	 * @return SkinLift What the bake's import merged.
	 */
	private fun reopened(session: PuppetModel): SkinLift {
		val bake = Moc3.write(Moc3Export.toMocDocument(session, options = asTheDialogExports).document)

		return liftMocSkinning(restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(bake), null)))
	}

	/**
	 * Holds a reopened bake to one merged chain that is the session's drawable again.
	 *
	 * @param SkinLift lift What the bake's import merged.
	 * @return Drawable The merged drawable.
	 */
	private fun assertMergedAgain(lift: SkinLift): Drawable {
		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(listOf(drawableId), lift.lifted.map { chain -> chain.drawableId }, "the chain is the drawable its part names")
		assertEquals(listOf(drawableId), lift.puppet.drawables.map { drawable -> drawable.id }, "and the bake holds no other mesh")
		assertEquals(emptyList(), lift.puppet.glues)

		return lift.puppet.drawables.single()
	}

	/** What a skin leaves the drawable's parent is written as a segment under that parent, here under no bone at all, and is the parent's again. */
	@Test
	fun whatASkinLeavesItsParentMergesAgainFromABake() {
		val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(2, 3), floatArrayOf(1f, 0.5f), floatArrayOf(3f, 3f, -3f, 3f))))
		val merged = assertNotNull(assertMergedAgain(reopened(puppet(skin))).skin)
		val influence = merged.influences.single()

		assertEquals(boneId, influence.deformerId)
		assertTrue(merged.parentKeepsWeight(4))
		// The merge numbers the vertices its own way, so the weights are read as a set: one corner whole, one by half.
		assertEquals(listOf(0.5f, 1f), influence.weights.filter { weight -> weight > 0f }.sorted())
	}

	/** One bone carries the whole mesh, and the parent's segment it is glued to carries nothing: the skin is the one bone's again. */
	@Test
	fun aSkinOneBoneCarriesWholeMergesAgainFromABake() {
		val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), floatArrayOf(-3f, -3f, 3f, -3f, 3f, 3f, -3f, 3f))))
		val merged = assertNotNull(assertMergedAgain(reopened(puppet(skin))).skin)

		assertEquals(listOf(boneId), merged.influences.map { influence -> influence.deformerId })
		assertEquals(false, merged.parentKeepsWeight(4))
		assertTrue(merged.influences.single().weights.all { weight -> abs(weight - 1f) == 0f })
	}

	/** A blend shape that fades the drawable is on each segment of the bake, and the merged drawable fades as it did. */
	@Test
	fun aFadeOnASkinnedDrawableMergesAgainFromABake() {
		val skin = SkinBinding(listOf(SkinInfluence(boneId, intArrayOf(2, 3), floatArrayOf(1f, 0.5f), floatArrayOf(3f, 3f, -3f, 3f))))
		val fades = listOf(BlendShapeBinding(fade, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(8), opacity = 0f))))
		val session = puppet(skin).let { rig -> rig.copy(drawables = rig.drawables.map { drawable -> drawable.copy(blendShapes = fades) }) }
		val merged = assertMergedAgain(reopened(session))

		assertEquals(listOf(0f), merged.blendShapes.map { binding -> assertNotNull(binding.forms.last()).opacity })
	}
}