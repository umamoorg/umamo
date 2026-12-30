package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.skinning.RIG_ORIGINAL
import org.umamo.interop.skinning.RIG_SEGMENT_TIP
import org.umamo.interop.skinning.liftSkinningChains
import org.umamo.interop.skinning.stripChain
import org.umamo.interop.skinning.stripPuppet
import org.umamo.interop.skinning.withDrawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Tests that MOC3 export omits loose edges without altering other output bytes and reports every
 * written drawable that has them in one notice.
 */
class Moc3LooseEdgeExportTest {
	private val stored = stripPuppet().withDerivedRenderRoot()

	/** The puppet with an edge from one drawable's first vertex to its last. */
	private fun PuppetModel.withEdgeOn(id: DrawableId): PuppetModel =
		withDrawable(id) { drawable ->
			val mesh = checkNotNull(drawable.mesh)

			drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, intArrayOf(0, mesh.vertexCount - 1)))
		}

	/** Asserts [plain] and [edged] export identically and returns notices added by [edged]. */
	private fun noticesBeyond(plain: PuppetModel, edged: PuppetModel, options: Moc3ExportOptions = Moc3ExportOptions.Default): List<ExportNotice> {
		val withoutEdges = Moc3Export.toMocDocument(plain, MocVersion.V50, options = options)
		val withEdges = Moc3Export.toMocDocument(edged, MocVersion.V50, options = options)

		assertContentEquals(Moc3.write(withoutEdges.document), Moc3.write(withEdges.document), "the file carries no loose edge")

		return withEdges.report.notices - withoutEdges.report.notices.toSet()
	}

	/** The notice naming the given drawables. */
	private fun dropped(vararg drawableNames: String): List<ExportNotice> = listOf(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.LooseEdgesDropped(drawableNames.toList())))

	@Test
	fun aMeshWithLooseEdgesIsWrittenAsOneWithoutWithOneNotice() {
		assertEquals(dropped("Strip[1]"), noticesBeyond(stored, stored.withEdgeOn(RIG_SEGMENT_TIP)))
	}

	/** Omitted drawables drop no edges and are not named in the notice. */
	@Test
	fun aDrawableThatIsNotWrittenIsNotNamed() {
		val edged = stored.withEdgeOn(RIG_ORIGINAL)

		assertEquals(dropped("Strip"), noticesBeyond(stored, edged), "a hidden drawable is written unless told otherwise")
		assertEquals(emptyList(), noticesBeyond(stored, edged, Moc3ExportOptions(exportHiddenDrawables = false)))
	}

	/** A skinned drawable is named once even when its hidden mesh is omitted. */
	@Test
	fun aSkinnedDrawableIsNamedOnce() {
		val lifted = liftSkinningChains(stored, listOf(stripChain(stored))).puppet

		assertEquals(dropped("Strip"), noticesBeyond(lifted, lifted.withEdgeOn(RIG_ORIGINAL)))
		assertEquals(dropped("Strip"), noticesBeyond(lifted, lifted.withEdgeOn(RIG_ORIGINAL), Moc3ExportOptions(exportHiddenDrawables = false)))
	}
}