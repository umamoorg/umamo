package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.WEIGHT_LIMIT_DEFAULT
import org.umamo.edit.weight.WEIGHT_LIMIT_MAX
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.interop.skinning.fitToCubism
import org.umamo.render.eval.BonePose
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.skinShareWeightsOf
import org.umamo.testkit.requireSample
import org.umamo.ui.document.loadCmo3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Binding the keyed art of a real rig, which lies under its curved warps.  Each drawable is bound to the two bones nearest
 * to it, with its keys moved to parameters of their own first, so that every key can be played with the whole rig at rest.
 * And bound to more bones than a file holds on one vertex, its weights still leave an export nothing to reduce.
 *
 * Skips without the corpus sample.
 */
class BoneBindCorpusTest {
	/** The model with every drawable's own geometry keyed on parameters nothing else is keyed on. */
	private fun PuppetModel.withArtKeyedApart(): PuppetModel {
		val apart = parameters.associate { parameter -> parameter.id to parameter.copy(id = ParameterId("${parameter.id.raw}Apart")) }

		return copy(
			parameters = parameters + apart.values,
			drawables = drawables.map { drawable -> drawable.copy(geometryGrid = drawable.geometryGrid?.let { grid -> KeyformGrid(grid.axes.map { axis -> KeyformAxis(apart.getValue(axis.parameterId).id, axis.keys) }, grid.cells) }) },
		)
	}

	/** Where a drawable is drawn at a pose. */
	private fun drawnAt(model: PuppetModel, drawable: Drawable, pose: Map<ParameterId, Float>): FloatArray = captureDrawableWorlds(model, pose, listOf(drawable.id)).single().world

	/**
	 * Binds a drawable to the bones nearest to it, by heat.
	 *
	 * @param PuppetModel model     The model.
	 * @param Drawable    drawable  The drawable.
	 * @param Map         bones     The model's bones as the default pose draws them.
	 * @param Int         boneCount How many of them to bind to.
	 * @param Int         limit     The most deformers a vertex is left weighted to.
	 * @return PuppetModel The model with the drawable bound.
	 */
	private fun boundToTheNearest(model: PuppetModel, drawable: Drawable, bones: Map<DeformerId, BonePose>, boneCount: Int, limit: Int = WEIGHT_LIMIT_DEFAULT): PuppetModel {
		val rest = drawnAt(model, drawable, emptyMap())
		val centerX = rest.filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }.average()
		val centerZ = rest.filterIndexed { componentIndex, _ -> componentIndex % 2 == 1 }.average()
		val nearest = bones.entries.sortedBy { (_, pose) -> hypot(pose.headWorldX - centerX, pose.headWorldZ - centerZ) }.take(boneCount).map { (boneId, _) -> SelectionTarget.Deformer(boneId) }
		val session = EditorSession(model).apply { setSelection(Selection(nearest.toSet() + SelectionTarget.Drawable(drawable.id), nearest.first())) }
		session.keepAdjustedRows(AdjustableOperationKind.BindToBones, listOf(OperatorParameter.IntParameter(WeightParameterKeys.LIMIT, WeightParameterKeys.LIMIT, limit, 1, WEIGHT_LIMIT_MAX)))
		session.bindSelectionToBones(BindMethod.Automatic, null)

		return session.model.value
	}

	/** The model's bones as the default pose draws them. */
	private fun bonesOf(model: PuppetModel): Map<DeformerId, BonePose> = captureBonePoses(model, model.deformers.filterIsInstance<Deformer.Rotation>().map { bone -> bone.id })

	/** Where several bones meet a triangle's corners can end up with none in common, and a bind leaves no such triangle. */
	@Test
	fun aBindToManyBonesLeavesNothingForAnExportToReduce() {
		val file = requireSample("cmo3.sample")
		val model = loadCmo3(file.readBytes(), file.name).puppet
		val bones = bonesOf(model)
		val drawn = model.drawables.filter { drawable -> drawable.skin == null && drawable.mesh != null && captureDrawableWorlds(model, emptyMap(), listOf(drawable.id)).isNotEmpty() }
		var underThree = 0

		for (drawable in drawn) {
			val bound = boundToTheNearest(model, drawable, bones, boneCount = 6)
			val skinned = bound.drawables.single { candidate -> candidate.id == drawable.id }

			if (assertNotNull(skinned.skin).influences.count { influence -> influence.memberCount > 0 } > 2) {
				underThree++
			}

			skinShareWeightsOf(bound, skinned)?.let { shareWeights -> assertFalse(shareWeights.fitToCubism(assertNotNull(skinned.mesh).indices).losesWeight, drawable.id.raw) }
		}

		assertTrue(underThree > 10, "of ${drawn.size} drawables $underThree are under three bones or more")
	}

	/** Bound at a limit no file holds, a drawable shows what an export would take, and selecting and limiting that clears it. */
	@Test
	fun limitingWhatAnExportWouldTakeClearsABindOverTheLimit() {
		val file = requireSample("cmo3.sample")
		val model = loadCmo3(file.readBytes(), file.name).puppet.copy(runtimeTarget = RuntimeTarget.Cubism53)
		val bones = bonesOf(model)
		val memo = ExportWeightLossMemo()
		var lossy = 0

		for (drawable in model.drawables.filter { candidate -> candidate.skin == null && candidate.mesh != null && captureDrawableWorlds(model, emptyMap(), listOf(candidate.id)).isNotEmpty() }) {
			val bound = boundToTheNearest(model, drawable, bones, boneCount = 6, limit = 6)
			val target = SelectionTarget.Drawable(drawable.id)
			val session = EditorSession(bound).apply { setSelection(Selection(setOf(target), target)) }
			session.setMode(EditorMode.Edit)

			if (session.activeMeshWeightLoss(memo) == null) {
				continue
			}

			lossy++

			// Fitting some vertices can leave others to fit, so a second round is allowed for.
			repeat(2) {
				session.selectVerticesOverWeightLimit(memo)
				session.limitTotalOnSelection(null)
			}

			assertNull(session.activeMeshWeightLoss(memo), drawable.id.raw)
		}

		assertTrue(lossy > 10, "$lossy drawables were over the limit")
	}

	/** What a file holds of a skin is what an export of it holds, so nothing of an import is marked. */
	@Test
	fun anImportedSkinHasNothingForAnExportToTake() {
		val file = requireSample("cmo3.sample")
		val model = loadCmo3(file.readBytes(), file.name).puppet.copy(runtimeTarget = RuntimeTarget.Cubism53)
		val skinned = model.drawables.filter { drawable -> drawable.skin != null }

		assertTrue(skinned.isNotEmpty(), "the sample holds a skinning chain")
		assertEquals(emptyList(), skinned.filter { drawable -> exportWeightLossOf(model, drawable) != null }.map { drawable -> drawable.id.raw })
	}

	@Test
	fun keyedArtUnderCurvedWarpsIsBoundInPlaceAndPlaysItsKeys() {
		val file = requireSample("cmo3.sample")
		val model = loadCmo3(file.readBytes(), file.name).puppet.withArtKeyedApart()
		val bones = bonesOf(model)
		val keyed =
			model.drawables.filter { drawable ->
				val grid = drawable.geometryGrid

				drawable.skin == null && drawable.mesh != null && grid != null && grid.cells.any { cell -> !cell.form.positionDeltas.contentEquals(grid.cells.first().form.positionDeltas) } && captureDrawableWorlds(model, emptyMap(), listOf(drawable.id)).isNotEmpty()
			}
		var atKeys = 0f
		var between = 0f
		var farthestMove = 0f

		for (drawable in keyed) {
			val rest = drawnAt(model, drawable, emptyMap())
			val bound = boundToTheNearest(model, drawable, bones, boneCount = 2)
			val skinned = bound.drawables.single { candidate -> candidate.id == drawable.id }

			assertEquals(emptyList(), skinned.skinProblems(), drawable.id.raw)
			assertTrue(assertNotNull(skinned.skin, drawable.id.raw).influences.any { influence -> influence.memberCount > 0 && influence.offsetGrid != null }, "${drawable.id.raw} is weighted and brings its keys")

			val grid = assertNotNull(drawable.geometryGrid)
			val axes = grid.axes

			for (cell in grid.cells) {
				val atKey = axes.withIndex().associate { (axisIndex, axis) -> axis.parameterId to axis.keys[cell.coordinate[axisIndex]] }
				val halfway = axes.withIndex().associate { (axisIndex, axis) -> axis.parameterId to (axis.keys[cell.coordinate[axisIndex]] + axis.keys[(cell.coordinate[axisIndex] + 1).coerceAtMost(axis.keys.size - 1)]) / 2f }
				val was = drawnAt(model, drawable, atKey)
				val now = drawnAt(bound, drawable, atKey)
				val wasHalfway = drawnAt(model, drawable, halfway)
				val nowHalfway = drawnAt(bound, drawable, halfway)
				atKeys = maxOf(atKeys, was.indices.maxOf { componentIndex -> abs(was[componentIndex] - now[componentIndex]) })
				between = maxOf(between, wasHalfway.indices.maxOf { componentIndex -> abs(wasHalfway[componentIndex] - nowHalfway[componentIndex]) })
				farthestMove = maxOf(farthestMove, was.indices.maxOf { componentIndex -> abs(was[componentIndex] - rest[componentIndex]) })
			}
		}

		assertTrue(keyed.size > 10 && farthestMove > 100f, "the sample holds keyed art to bind: ${keyed.size} drawables, moved $farthestMove px at most")
		assertTrue(atKeys < 0.01f, "at a key the art is drawn where it was, $atKeys px off")
		// A vertex goes from key to key on a curve under a warp and on a straight line under a bone.
		assertTrue(between < 0.5f, "and between keys close to it, $between px off")
	}
}