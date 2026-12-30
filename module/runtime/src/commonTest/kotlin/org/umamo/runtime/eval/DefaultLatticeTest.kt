package org.umamo.runtime.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Tests which lattice a warp's file that stores no default form gives it. */
class DefaultLatticeTest {
	private val turn = ParameterId("Turn")

	/**
	 * A 1x1 warp keyed on [turn].
	 *
	 * @param FloatArray       keys    The key values.
	 * @param List             forms   The lattice at each key.
	 * @param WarpLatticeForm? default The default form it already has, or null.
	 * @return Deformer.Warp The warp.
	 */
	private fun warp(keys: FloatArray, forms: List<WarpLatticeForm>, default: WarpLatticeForm? = null): Deformer.Warp =
		Deformer.Warp(
			id = DeformerId("warp"),
			name = "warp",
			parent = null,
			partId = null,
			rows = 1,
			columns = 1,
			isQuadTransform = true,
			geometryGrid = KeyformGrid(listOf(KeyformAxis(turn, keys)), forms.mapIndexed { keyIndex, form -> KeyformCell(intArrayOf(keyIndex), form) }),
			defaultLattice = default,
		)

	/** A lattice whose every coordinate is [value] and whose every depth is ten times it. */
	private fun form(value: Float, pointCount: Int = 4): WarpLatticeForm = WarpLatticeForm(FloatArray(pointCount * 2) { value }, LatticeDepth.PerPoint(FloatArray(pointCount) { value * 10f }))

	private fun model(default: Float, vararg deformers: Deformer): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(turn, "Turn", -10f, 10f, default)),
			parts = emptyList(),
			deformers = deformers.toList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
		)

	private fun defaultOf(model: PuppetModel): WarpLatticeForm? = assertIs<Deformer.Warp>(model.withDefaultLattices().deformers.first()).defaultLattice

	@Test
	fun itIsTheKeyAtTheDefaultPose() {
		val rest = form(2f)
		val lattice = assertNotNull(defaultOf(model(0f, warp(floatArrayOf(-1f, 0f, 1f), listOf(form(900f), rest, form(-900f))))))

		assertContentEquals(rest.controlPoints, lattice.controlPoints)
		assertContentEquals(floatArrayOf(20f, 20f, 20f, 20f), assertIs<LatticeDepth.PerPoint>(lattice.depth).values)
	}

	@Test
	fun betweenTwoKeysItIsTheirBlend() {
		val lattice = assertNotNull(defaultOf(model(0.5f, warp(floatArrayOf(0f, 1f), listOf(form(2f), form(4f))))))

		assertContentEquals(FloatArray(8) { 3f }, lattice.controlPoints)
		assertContentEquals(FloatArray(4) { 30f }, assertIs<LatticeDepth.PerPoint>(lattice.depth).values)
	}

	/** A grid need not reach the default pose, so the key nearest it stands in. */
	@Test
	fun outsideItsKeysItIsTheNearestOne() {
		val near = form(2f)
		val lattice = assertNotNull(defaultOf(model(0f, warp(floatArrayOf(3f, 5f), listOf(near, form(900f))))))

		assertContentEquals(near.controlPoints, lattice.controlPoints)
	}

	@Test
	fun aWarpWithNoLatticeOfItsSizeGetsNone() {
		assertNull(defaultOf(model(0f, warp(floatArrayOf(0f), listOf(form(2f))).copy(geometryGrid = null))))
		assertNull(defaultOf(model(0f, warp(floatArrayOf(0f), listOf(form(2f, pointCount = 3))))), "three points on a lattice of four")
	}

	@Test
	fun aStoredDefaultFormIsKept() {
		val stored = form(7f)
		val bone = Deformer.Rotation(DeformerId("bone"), "bone", null, null, 0f, KeyformGrid(emptyList(), listOf(KeyformCell(intArrayOf(), RotationPivotForm(0f, 0f, 0f, 1f)))))
		val complete = model(0f, warp(floatArrayOf(0f), listOf(form(2f)), stored), bone)

		assertSame(complete, complete.withDefaultLattices(), "a model that is missing none is handed back")
		assertSame(stored, defaultOf(model(0f, warp(floatArrayOf(0f), listOf(form(2f)), stored), warp(floatArrayOf(0f), listOf(form(2f))).copy(id = DeformerId("other")))), "filling another warp's leaves it")
	}
}