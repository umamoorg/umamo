package org.umamo.interop

import org.umamo.runtime.model.FormChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the `toString()` format of [ExportNoticeReason] used in log output.
 *
 * Every case must be a `data object` or `data class` so logs print case and field names instead of
 * identity hashes.
 */
class ExportNoticeReasonTest {
	@Test
	fun anArgumentFreeReasonPrintsItsCaseName() {
		assertEquals(
			"NoMatchingSourceToReconcile",
			ExportNoticeReason.NoMatchingSourceToReconcile.toString(),
		)
		assertEquals("DrawableHasNoMesh", ExportNoticeReason.DrawableHasNoMesh.toString())
		assertEquals("NoAuthoredWorldOrigin", ExportNoticeReason.NoAuthoredWorldOrigin.toString())
	}

	@Test
	fun aParameterizedReasonPrintsItsFieldsByName() {
		val truncated = ExportNoticeReason.IdTruncated(recordByteWidth = 64, writtenId = "Param01")
		assertTrue(truncated.toString().contains("writtenId=Param01"), truncated.toString())
		assertTrue(truncated.toString().contains("recordByteWidth=64"), truncated.toString())

		val reordered = ExportNoticeReason.CombinedPairReordered("ParamAngleX", "ParamAngleY")
		assertTrue(reordered.toString().contains("ParamAngleX"), reordered.toString())
		assertTrue(reordered.toString().contains("ParamAngleY"), reordered.toString())
	}

	@Test
	fun aNestedRejectionPrintsThroughItsWrapper() {
		// Nested sealed types must also be data classes/objects for readable log output.
		val nested =
			ExportNoticeReason.KeyformCannotBundle(
				KeyformBundleRejection.KeysOutsideChannelSpan(FormChannel.OPACITY),
			)
		assertTrue(nested.toString().contains("OPACITY"), nested.toString())
		assertTrue(nested.toString().contains("KeysOutsideChannelSpan"), nested.toString())

		val demoted = ExportNoticeReason.KeyformsDemotedToStatic(KeyformBundleRejection.KeysOutsideGeometrySpan)
		assertTrue(demoted.toString().contains("KeysOutsideGeometrySpan"), demoted.toString())
		assertEquals(
			"KeysOutsideGeometrySpan",
			KeyformBundleRejection.KeysOutsideGeometrySpan.toString(),
		)
	}
}