package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Tests that a mesh is made at its default form, holds it in one array until it is reshaped, and carries it when asked to. */
class DefaultMeshFormTest {
	private val base = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
	private val original = floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f)
	private val indices = intArrayOf(0, 1, 2)

	private val fresh = DrawableMesh(FloatArray(6), base, FloatArray(6), indices)
	private val reshaped = DrawableMesh(FloatArray(6), base, FloatArray(6), indices, defaultPositions = original)

	/** Adds one to every coordinate, into a new array. */
	private fun movedByOne(points: FloatArray): FloatArray = FloatArray(points.size) { component -> points[component] + 1f }

	@Test
	fun aNewMeshIsAtItsDefaultForm() {
		assertSame(fresh.localPositions, fresh.defaultPositions)
		assertTrue(fresh.isAtDefaultForm)
		assertFalse(reshaped.isAtDefaultForm)
		assertTrue(DrawableMesh(FloatArray(6), base, FloatArray(6), indices, defaultPositions = base.copyOf()).isAtDefaultForm, "equal values count, not only the one array")
	}

	@Test
	fun newTextureCoordinatesKeepIt() {
		assertSame(original, reshaped.withUvs(FloatArray(6)).defaultPositions)
		assertSame(base, fresh.withUvs(FloatArray(6)).defaultPositions)
	}

	@Test
	fun anEditThatCarriesItMapsItApartFromTheBase() {
		val moved = movedByOne(base)

		assertSame(moved, fresh.defaultMovedWith(moved, ::movedByOne), "a mesh at its default form keeps one array for the two")
		assertContentEquals(movedByOne(original), reshaped.defaultMovedWith(moved, ::movedByOne))
	}

	@Test
	fun oneForAnotherVertexCountIsRefused() {
		assertFailsWith<IllegalArgumentException> { DrawableMesh(FloatArray(6), base, FloatArray(6), indices, defaultPositions = FloatArray(8)) }
	}
}