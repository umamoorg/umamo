package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.render.restMeshesToCanvasSpace
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Posed differential validation of blend-shape evaluation against the Umamo C++ runtime across
 * Model A, Model B, and Model C, exercising at-key, midpoint, beyond-range saturation, combined
 * normal+blend, and limit-curve poses.
 *
 * Gated on `relive.dumpModel`, `relive.coreLib`, and corpus pair properties; skips when absent.
 */
class BlendShapeOracleTest {
	private data class OraclePair(
		val name: String,
		val cmo3: File,
		val moc3: File,
		val poses: List<Map<String, Float>>,
		/** Minimum matched drawables per pose, pinned from the first measured run. */
		val matchFloor: Int,
		/** Same floor for the MOC3-imported puppet leg, pinned from its first measured run. */
		val moc3ImportMatchFloor: Int,
	)

	@Test
	fun posedBlendShapesMatchOracle() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val pairs = resolvePairs()
		Assume.assumeTrue("[oracle] no blend-shape corpus pairs resolvable", pairs.isNotEmpty())

		var totalCompared = 0
		var totalMatched = 0

		for (pair in pairs) {
			val root = Cmo3.read(pair.cmo3).root as? CModelSource ?: error("${pair.name}: root is not a CModelSource")
			val puppet = Cmo3Import.fromModelSource(root)
			// Second leg imports directly from the baked moc3 to validate reference re-addition and space conversion.
			val moc3Puppet = restMeshesToCanvasSpace(Moc3Import.fromMocDocument(Moc3.read(pair.moc3.readBytes()), null))

			for (pose in pair.poses) {
				val (compared, matched, worst) = comparePose(puppet, dumpModel, coreLib, pair.moc3, pose)
				totalCompared += compared
				totalMatched += matched
				println("[oracle] ${pair.name} src=cmo3 pose=$pose matched=$matched/$compared worstRelErr=$worst")
				// Pinned against the blend-free default-pose baselines (Model A 171/198, Model B 48/59, Model C 213/260).
				assertTrue(
					matched >= pair.matchFloor,
					"${pair.name} pose=$pose regressed: matched=$matched/$compared (< ${pair.matchFloor})",
				)
				val (moc3Compared, moc3Matched, moc3Worst) = comparePose(moc3Puppet, dumpModel, coreLib, pair.moc3, pose)
				totalCompared += moc3Compared
				totalMatched += moc3Matched
				println("[oracle] ${pair.name} src=moc3 pose=$pose matched=$moc3Matched/$moc3Compared worstRelErr=$moc3Worst")
				assertTrue(
					moc3Matched >= pair.moc3ImportMatchFloor,
					"${pair.name} src=moc3 pose=$pose regressed: matched=$moc3Matched/$moc3Compared (< ${pair.moc3ImportMatchFloor})",
				)
			}
		}

		println("[oracle] blend-shape posed total: $totalMatched/$totalCompared")
		assertTrue(totalCompared > 0, "expected comparable drawables")
	}

	/**
	 * Evaluates [puppet] at [pose] and compares against the runtime's dump of [moc3] at the same pose.
	 *
	 * @param PuppetModel        puppet    The puppet to evaluate.
	 * @param File               dumpModel The dump_model binary.
	 * @param File               coreLib   The runtime shared library.
	 * @param File               moc3      The reference moc3 file.
	 * @param Map<String, Float> pose      Parameter values for the pose.
	 * @return Triple<Int, Int, Double> Compared count, matched count, and worst relative error.
	 */
	private fun comparePose(
		puppet: PuppetModel,
		dumpModel: File,
		coreLib: File,
		moc3: File,
		pose: Map<String, Float>,
	): Triple<Int, Int, Double> {
		val comparison = compareWithOracle(puppet, dumpModel, coreLib, moc3, pose)

		return Triple(comparison.compared, comparison.positionMatched, comparison.worstPositionError)
	}

	/** The blend-shape corpus pairs with their pose matrices, filtered to what exists locally. */
	private fun resolvePairs(): List<OraclePair> {
		val cmo3s =
			System.getProperty("cmo3.probe")?.split(',')?.map(::File)?.filter { it.isFile }.orEmpty()
		val moc3Root = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

		fun moc3(name: String): File? = moc3Root?.walkTopDown()?.firstOrNull { it.isFile && it.name == name }

		fun cmo3(prefix: String): File? = cmo3s.firstOrNull { it.name.startsWith(prefix) }

		val pairs = ArrayList<OraclePair>()
		val modelA = cmo3("modelA")
		val modelAMoc = moc3("modelA.moc3")

		if (modelA != null && modelAMoc != null) {
			pairs.add(
				OraclePair(
					"Model A",
					modelA,
					modelAMoc,
					listOf(
						// Default pose first: a blend-free baseline separating pre-existing
						// residuals (nested-warp ULP class, model-state skew) from blend errors.
						emptyMap(),
						mapOf("ParamEyeSize" to -1f),
						mapOf("ParamEyeSize" to -0.5f),
						// Beyond-range: saturates to the end key (confirmed via the Umamo C++ Runtime).
						mapOf("ParamEyeSize" to -1.5f),
						mapOf("ParamEyeSize" to -1f, "ParamAngleX" to 20f),
						// The warp-coupling case documented in BlendDeltaFrameProbeTest.
						mapOf("ParamBodyAngleX2" to 10f),
						mapOf("ParamBrowLY" to -1f),
					),
					matchFloor = 170,
					moc3ImportMatchFloor = 165,
				),
			)
		}

		val modelB = cmo3("modelB")
		val modelBMoc = moc3("modelB.moc3")

		if (modelB != null && modelBMoc != null) {
			pairs.add(
				OraclePair(
					"Model B",
					modelB,
					modelBMoc,
					listOf(
						emptyMap(),
						mapOf("ParamA" to 1f, "ParamMouthOpenY" to 1f),
						// The limit ramp: contribution scaled to 0.5x / suppressed to zero.
						mapOf("ParamA" to 1f, "ParamMouthOpenY" to 0.5f),
						mapOf("ParamA" to 1f, "ParamMouthOpenY" to 0f),
					),
					matchFloor = 48,
					moc3ImportMatchFloor = 44,
				),
			)
		}

		val modelC = cmo3("modelC")
		val modelCMoc = moc3("modelC.moc3")

		if (modelC != null && modelCMoc != null) {
			pairs.add(
				OraclePair(
					"Model C",
					modelC,
					modelCMoc,
					listOf(
						emptyMap(),
						// Min-combination: multiplier = min over the inverse ramps, not the product.
						mapOf("ParamA" to 1f, "ParamI" to 0.6f, "ParamU" to 0.8f),
					),
					matchFloor = 213,
					moc3ImportMatchFloor = 212,
				),
			)
		}

		return pairs
	}
}