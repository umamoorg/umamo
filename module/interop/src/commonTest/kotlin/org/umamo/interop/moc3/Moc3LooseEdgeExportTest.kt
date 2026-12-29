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
 * Loose edges through the MOC3 export: the file has none, so a mesh with some is written byte for byte as one without,
 * and the report names every written drawable that has them in one notice.
 */
class Moc3LooseEdgeExportTest {
	private val stored = stripPuppet().withDerivedRenderRoot()

	/** The puppet with an edge from one drawable's first vertex to its last. */
	private fun PuppetModel.withEdgeOn(id: DrawableId): PuppetModel =
		withDrawable(id) { drawable ->
			val mesh = checkNotNull(drawable.mesh)

			drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, intArrayOf(0, mesh.vertexCount - 1)))
		}

	/** What an export of [edged] says beyond an export of [plain], once their files are held to be the same. */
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

	/** A drawable the file leaves out loses nothing by its edges, and is not named for them. */
	@Test
	fun aDrawableThatIsNotWrittenIsNotNamed() {
		val edged = stored.withEdgeOn(RIG_ORIGINAL)

		assertEquals(dropped("Strip"), noticesBeyond(stored, edged), "a hidden drawable is written unless told otherwise")
		assertEquals(emptyList(), noticesBeyond(stored, edged, Moc3ExportOptions(exportHiddenDrawables = false)))
	}

	/** A skinned drawable is written as its segments, and named itself whether or not the mesh they are cut from is written too. */
	@Test
	fun aSkinnedDrawableIsNamedOnce() {
		val lifted = liftSkinningChains(stored, listOf(stripChain(stored))).puppet

		assertEquals(dropped("Strip"), noticesBeyond(lifted, lifted.withEdgeOn(RIG_ORIGINAL)))
		assertEquals(dropped("Strip"), noticesBeyond(lifted, lifted.withEdgeOn(RIG_ORIGINAL), Moc3ExportOptions(exportHiddenDrawables = false)))
	}
}