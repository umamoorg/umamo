package org.umamo.interop

import org.umamo.runtime.keyform.ChannelValueInterpolator
import org.umamo.runtime.keyform.FormInterpolator
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests the shared keyform re-bundler and both [OutOfSpanPolicy] branches.
 *
 * Covers both `RejectOwner` (used by CMO3) and `DemoteChannel` (used by MOC3) directly since each
 * caller exercises only one policy.
 */
class KeyformBundleTest {
	private val angleX = ParameterId("ParamAngleX")

	/**
	 * A single-axis channel track over [keys] with a distinct scalar per key.
	 *
	 * @param FloatArray keys The axis key positions.
	 * @return KeyformGrid<ChannelValue> The track.
	 */
	private fun track(keys: FloatArray): KeyformGrid<ChannelValue> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, keys)),
			keys.indices.map { keyIndex ->
				KeyformCell(intArrayOf(keyIndex), ChannelValue.Scalar(keyIndex.toFloat()))
			},
		)

	/**
	 * A geometry grid over [keys], carrying the key index as its form so cells stay identifiable.
	 *
	 * @param FloatArray keys The axis key positions.
	 * @return KeyformGrid<Float> The grid.
	 */
	private fun geometry(keys: FloatArray): KeyformGrid<Float> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, keys)),
			keys.indices.map { keyIndex -> KeyformCell(intArrayOf(keyIndex), keyIndex.toFloat()) },
		)

	/** A float interpolator, so the geometry can be refined onto the union like a real payload. */
	private val floatBlend =
		object : FormInterpolator<Float> {
			override fun interpolate(lower: Float, upper: Float, fraction: Float): Float =
				lower + (upper - lower) * fraction

			override fun isExactlyEqual(left: Float, right: Float): Boolean = left == right
		}

	private val statics = mapOf(FormChannel.OPACITY to ChannelValue.Scalar(1f))

	/** Geometry spanning -30..30 with a channel keyed only over -10..10. */
	private fun outOfSpanInputs(): Pair<KeyformGrid<Float>, ChannelGrids> =
		geometry(floatArrayOf(-30f, 0f, 30f)) to
			ChannelGrids(mapOf(FormChannel.OPACITY to track(floatArrayOf(-10f, 0f, 10f))))

	@Test
	fun rejectOwnerRefusesAChannelKeyedOutsideTheUnionSpan() {
		val (geometryGrid, channels) = outOfSpanInputs()
		val result =
			buildKeyformBundle(
				geometryGrid,
				floatBlend,
				channels,
				statics,
				requireGeometry = false,
				outOfSpanPolicy = OutOfSpanPolicy.RejectOwner,
			)
		assertTrue(result is KeyformBundleResult.Unrepresentable, "an out-of-span channel rejects the owner")
		val rejection = result.rejection
		assertTrue(
			rejection is KeyformBundleRejection.KeysOutsideChannelSpan &&
				rejection.channel == FormChannel.OPACITY,
			"the rejection names the offending channel: $rejection",
		)
	}

	@Test
	fun demoteChannelKeepsTheOwnerAndNamesWhatItDropped() {
		val (geometryGrid, channels) = outOfSpanInputs()
		val result =
			buildKeyformBundle(
				geometryGrid,
				floatBlend,
				channels,
				statics,
				requireGeometry = false,
				outOfSpanPolicy = OutOfSpanPolicy.DemoteChannel,
			)
		assertTrue(result is KeyformBundleResult.Bundled, "the owner still bundles")
		val bundle = result.bundle
		assertEquals(
			mapOf(FormChannel.OPACITY to ChannelDemotionCause.ChannelCannotRefineOntoUnion),
			bundle.demotedChannels,
			"the dropped channel is named, with why",
		)
		// Every cell falls back to the static value.
		assertTrue(bundle.cells.isNotEmpty(), "the bundle has cells")
		assertTrue(
			bundle.cells.all { cell -> cell.channels[FormChannel.OPACITY] == statics.getValue(FormChannel.OPACITY) },
			"a demoted channel reads its static in every cell",
		)
		// Demoting the channel does not shrink the union axis.
		assertEquals(5, bundle.cells.size, "the union keeps every key from both sides")
		assertEquals(
			listOf(-30f, -10f, 0f, 10f, 30f),
			bundle.axes.single().keys.toList(),
			"the union axis carries both key sets",
		)
	}

	/**
	 * Geometry storing a near-coincident key pair keeps both keys in the bundle, and a channel keyed
	 * on a subset refines onto it.
	 */
	@Test
	fun aNearKeyPairTheGeometryStoresIsBundledWithBothKeys() {
		val geometryKeys = floatArrayOf(0f, 0.5f, 0.999f, 1f)
		val channels = ChannelGrids(mapOf(FormChannel.OPACITY to track(floatArrayOf(0f, 0.999f, 1f))))

		for (policy in OutOfSpanPolicy.entries) {
			val result = buildKeyformBundle(geometry(geometryKeys), floatBlend, channels, statics, requireGeometry = false, policy)
			assertTrue(result is KeyformBundleResult.Bundled, "$policy: the owner bundles")
			val bundle = result.bundle
			assertEquals(geometryKeys.toList(), bundle.axes.single().keys.toList(), "$policy: both keys of the pair are kept")
			assertEquals(emptyMap(), bundle.demotedChannels, "$policy: the channel refined onto the union")
			assertEquals(listOf(0f, 1f, 2f, 3f), bundle.cells.map { cell -> cell.geometry }, "$policy: every geometry form is carried")
			assertEquals(
				listOf(ChannelValue.Scalar(1f), ChannelValue.Scalar(2f)),
				bundle.cells.takeLast(2).map { cell -> cell.channels[FormChannel.OPACITY] },
				"$policy: the channel's own two forms sit on the pair",
			)
		}
	}

	/**
	 * A channel key within snap tolerance of a geometry key does not displace the geometry key.
	 */
	@Test
	fun aChannelKeyNeverDisplacesAGeometryKeyItCoincidesWith() {
		val geometryKeys = floatArrayOf(0f, 1.0005f)
		val channels = ChannelGrids(mapOf(FormChannel.OPACITY to track(floatArrayOf(0f, 1f))))
		val result =
			buildKeyformBundle(geometry(geometryKeys), floatBlend, channels, statics, requireGeometry = false, OutOfSpanPolicy.DemoteChannel)

		assertTrue(result is KeyformBundleResult.Bundled, "the geometry still bundles")
		assertEquals(geometryKeys.toList(), result.bundle.axes.single().keys.toList(), "the union holds the geometry's own keys")
	}

	/**
	 * A near-coincident key pair appearing only in a channel merges to one key and demotes that channel alone.
	 */
	@Test
	fun aNearKeyPairOnlyAChannelStoresCostsThatChannelAlone() {
		val channels = ChannelGrids(mapOf(FormChannel.OPACITY to track(floatArrayOf(0f, 0.3f, 0.3005f, 1f))))
		val result =
			buildKeyformBundle(
				geometry(floatArrayOf(0f, 0.5f, 1f)),
				floatBlend,
				channels,
				statics,
				requireGeometry = false,
				OutOfSpanPolicy.DemoteChannel,
			)

		assertTrue(result is KeyformBundleResult.Bundled, "the geometry still bundles")
		assertEquals(listOf(0f, 0.3f, 0.5f, 1f), result.bundle.axes.single().keys.toList(), "the pair merged to its first key")
		assertEquals(
			mapOf(FormChannel.OPACITY to ChannelDemotionCause.ChannelCannotRefineOntoUnion),
			result.bundle.demotedChannels,
			"only the channel is lost",
		)
	}

	/**
	 * Under [OutOfSpanPolicy.DemoteChannel], a channel extending past the geometry span is demoted
	 * without dropping other channels or the owner.
	 */
	@Test
	fun aChannelTheGeometryCannotCarryIsDemotedAlone() {
		val geometryGrid = geometry(floatArrayOf(0f, 1f))
		val channels =
			ChannelGrids(
				mapOf(
					FormChannel.OPACITY to track(floatArrayOf(-1f, 0f, 1f)),
					FormChannel.DRAW_ORDER to track(floatArrayOf(0f, 0.5f, 1f)),
				),
			)
		val bothStatics = statics + (FormChannel.DRAW_ORDER to ChannelValue.Scalar(500f))

		val demoted =
			buildKeyformBundle(geometryGrid, floatBlend, channels, bothStatics, requireGeometry = false, OutOfSpanPolicy.DemoteChannel)
		assertTrue(demoted is KeyformBundleResult.Bundled, "the owner still bundles")
		val bundle = demoted.bundle
		assertEquals(
			mapOf(FormChannel.OPACITY to ChannelDemotionCause.GeometryCannotRefineOntoChannelKeys),
			bundle.demotedChannels,
			"only the channel the geometry cannot carry is demoted",
		)
		assertEquals(listOf(0f, 0.5f, 1f), bundle.axes.single().keys.toList(), "the demoted channel's keys stay out of the grid")
		assertEquals(listOf(0f, 0.5f, 1f), bundle.cells.map { cell -> cell.geometry }, "the geometry stays keyed")
		assertEquals(
			listOf(0f, 1f, 2f).map { value -> ChannelValue.Scalar(value) },
			bundle.cells.map { cell -> cell.channels[FormChannel.DRAW_ORDER] },
			"the later channel stays keyed",
		)
		assertTrue(
			bundle.cells.all { cell -> cell.channels[FormChannel.OPACITY] == statics.getValue(FormChannel.OPACITY) },
			"the demoted channel reads its static in every cell",
		)

		val rejected =
			buildKeyformBundle(geometryGrid, floatBlend, channels, bothStatics, requireGeometry = false, OutOfSpanPolicy.RejectOwner)
		assertTrue(rejected is KeyformBundleResult.Unrepresentable, "rejecting the owner is unchanged")
		assertEquals(KeyformBundleRejection.KeysOutsideGeometrySpan, rejected.rejection)
	}

	@Test
	fun bothPoliciesAgreeWhenNothingIsOutOfSpan() {
		val geometryGrid = geometry(floatArrayOf(-30f, 0f, 30f))
		val channels = ChannelGrids(mapOf(FormChannel.OPACITY to track(floatArrayOf(-30f, 0f, 30f))))
		val bundles =
			listOf(OutOfSpanPolicy.RejectOwner, OutOfSpanPolicy.DemoteChannel).map { policy ->
				val result =
					buildKeyformBundle(geometryGrid, floatBlend, channels, statics, false, policy)
				assertTrue(result is KeyformBundleResult.Bundled, "$policy bundles an in-span owner")
				result.bundle
			}
		val (rejectBundle, demoteBundle) = bundles
		assertEquals(emptyMap(), rejectBundle.demotedChannels, "nothing is demoted when nothing is out of span")
		assertEquals(emptyMap(), demoteBundle.demotedChannels, "nothing is demoted when nothing is out of span")
		assertEquals(rejectBundle.cells.size, demoteBundle.cells.size, "the policies produce the same grid")

		for (cellIndex in rejectBundle.cells.indices) {
			assertEquals(
				rejectBundle.cells[cellIndex].channels,
				demoteBundle.cells[cellIndex].channels,
				"cell $cellIndex agrees across policies",
			)
		}
	}

	@Test
	fun aFullyUnkeyedOwnerBundlesToNothing() {
		val result =
			buildKeyformBundle(
				null as KeyformGrid<Float>?,
				floatBlend,
				ChannelGrids.Empty,
				statics,
				requireGeometry = false,
				outOfSpanPolicy = OutOfSpanPolicy.RejectOwner,
			)
		assertTrue(result is KeyformBundleResult.Bundled, "an unkeyed owner is not an error")
		assertEquals(emptyList(), result.bundle.axes, "no axes")
		assertEquals(emptyList(), result.bundle.cells, "no cells")
	}

	@Test
	fun geometryRequiredMeansAChannelOnlyOwnerIsUnrepresentable() {
		val channels = ChannelGrids(mapOf(FormChannel.OPACITY to track(floatArrayOf(-10f, 10f))))
		val result =
			buildKeyformBundle(
				null as KeyformGrid<Float>?,
				floatBlend,
				channels,
				statics,
				requireGeometry = true,
				outOfSpanPolicy = OutOfSpanPolicy.DemoteChannel,
			)
		// Geometry-less owners cannot be demoted when geometry is required.
		assertTrue(result is KeyformBundleResult.Unrepresentable, "geometry-less is an error when required")
	}

	/**
	 * An axis-less channel track overrides the owner's static default.
	 *
	 * Regression test: the early return for "no keys anywhere" previously filled channels from
	 * statics, causing an uncompacted MOC3 export to write 1.0 opacity over an authored 0.66.
	 */
	@Test
	fun anAxisLessChannelTrackBeatsTheStatic() {
		val authored: ChannelValue = ChannelValue.Scalar(0.66f)
		val axisLessTrack = KeyformGrid(emptyList<KeyformAxis>(), listOf(KeyformCell(IntArray(0), authored)))
		val result =
			buildKeyformBundle(
				KeyformGrid(emptyList<KeyformAxis>(), listOf(KeyformCell(IntArray(0), 0f))),
				floatBlend,
				ChannelGrids(mapOf(FormChannel.OPACITY to axisLessTrack)),
				// The static is the constructor default the import leaves behind when nothing lifted it.
				mapOf(FormChannel.OPACITY to ChannelValue.Scalar(1f)),
				requireGeometry = false,
				outOfSpanPolicy = OutOfSpanPolicy.DemoteChannel,
			)
		assertTrue(result is KeyformBundleResult.Bundled, "an axis-less owner still bundles")
		assertEquals(1, result.bundle.cells.size, "one static cell")
		assertEquals(
			authored,
			result.bundle.cells.single().channels[FormChannel.OPACITY],
			"the track's authored value wins over the static",
		)
	}

	/** Smoke check for [ChannelValueInterpolator] used by the tests above. */
	@Test
	fun channelValueInterpolatorBlendsScalars() {
		val blended = ChannelValueInterpolator.interpolate(ChannelValue.Scalar(0f), ChannelValue.Scalar(10f), 0.25f)
		assertEquals(ChannelValue.Scalar(2.5f), blended)
	}
}