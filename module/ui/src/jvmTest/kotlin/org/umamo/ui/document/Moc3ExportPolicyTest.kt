package org.umamo.ui.document

import org.umamo.format.png.PngCodec
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests MOC3 export naming and page-payload rules on hand-built inputs.
 *
 * Covers the non-MOC3-origin branches that have no source manifest or retained PNG bytes and are
 * therefore unreached by the corpus round-trip tests.
 */
class Moc3ExportPolicyTest {
	/**
	 * A solid-color decoded page.
	 *
	 * @param Int width  Page width.
	 * @param Int height Page height.
	 * @return DecodedImage The page.
	 */
	private fun decodedPage(width: Int, height: Int): DecodedImage =
		DecodedImage(ByteArray(width * height * 4) { 0x7F }, width, height)

	/**
	 * A texture set over [pages] with no drawable bindings.
	 *
	 * @param List<DecodedImage> pages The decoded pages.
	 * @return PuppetTextures The set.
	 */
	private fun texturesOf(vararg pages: DecodedImage): PuppetTextures =
		PuppetTextures(pages.toList(), emptyMap(), premultipliedAlpha = false)

	@Test
	fun aCmo3OriginPageIsNamedInTheOfficialTextureLayout() {
		// One folder resolution applies per project, so smaller pages share the same folder.
		val pages = atlasPagesFor(texturesOf(decodedPage(4, 4), decodedPage(2, 2)), moc3Document = null, basename = "Model")
		assertEquals(listOf("Model.4/texture_00.png", "Model.4/texture_01.png"), pages.map { page -> page.fileName })
	}

	@Test
	fun theTextureFolderResolutionIsTheLargestPageDimension() {
		// Non-square pages use their largest dimension for the folder name.
		val pages = atlasPagesFor(texturesOf(decodedPage(6, 3)), moc3Document = null, basename = "Model")
		assertEquals(listOf("Model.6/texture_00.png"), pages.map { page -> page.fileName })
	}

	@Test
	fun thePageIndexKeepsAllItsDigitsPastTwo() {
		val pages =
			atlasPagesFor(
				texturesOf(*Array(101) { decodedPage(1, 1) }),
				moc3Document = null,
				basename = "Model",
			)
		assertEquals("Model.1/texture_00.png", pages.first().fileName)
		assertEquals("Model.1/texture_100.png", pages.last().fileName, "a third digit is kept, not truncated")
	}

	@Test
	fun aCmo3OriginPageIsReEncodedFromTheDecodedPixels() {
		// Non-MOC3 origins have no retained PNG bytes and must encode from decoded pixels.
		val pages = atlasPagesFor(texturesOf(decodedPage(6, 3)), moc3Document = null, basename = "Model")
		val decoded = PngCodec.read(pages.single().bytes)
		assertEquals(6, decoded.width, "re-encoded page width")
		assertEquals(3, decoded.height, "re-encoded page height")
	}

	@Test
	fun everyDecodedPageIsWritten() {
		// Dropping a page would shift later indices referenced by drawables.
		val pages = atlasPagesFor(texturesOf(decodedPage(1, 1), decodedPage(1, 1), decodedPage(1, 1)), null, "Model")
		assertEquals(3, pages.size)
		assertTrue(pages.all { page -> page.bytes.isNotEmpty() }, "no page may be written empty")
	}

	@Test
	fun theBasenameStripIgnoresExtensionCase() {
		// Preserving `.MOC3` would double the extension on generated sibling files.
		assertEquals("Model", Moc3Sidecars.basenameFor("Model.MOC3"))
		assertEquals("Model", Moc3Sidecars.basenameFor("Model.moc3"))
		assertEquals("Model", Moc3Sidecars.basenameFor("Model.Moc3"))
	}

	@Test
	fun aNameWithoutTheExtensionIsItsOwnBasename() {
		assertEquals("Model", Moc3Sidecars.basenameFor("Model"))
		// Only a trailing `.moc3` is stripped.
		assertEquals("Model.moc3.backup", Moc3Sidecars.basenameFor("Model.moc3.backup"))
	}

	/**
	 * One retained sidecar of [kind].
	 *
	 * @param SidecarKind kind     The sidecar's kind.
	 * @param String      fileName Its relative file name.
	 * @return PassThroughSidecar The sidecar.
	 */
	private fun sidecarOf(kind: Moc3Sidecars.SidecarKind, fileName: String): Moc3Sidecars.PassThroughSidecar =
		Moc3Sidecars.PassThroughSidecar(kind, fileName, text = "{}")

	private fun retainedSidecars(): List<Moc3Sidecars.PassThroughSidecar> =
		listOf(
			sidecarOf(Moc3Sidecars.SidecarKind.Physics, "Model.physics3.json"),
			sidecarOf(Moc3Sidecars.SidecarKind.UserData, "Model.userdata3.json"),
			sidecarOf(Moc3Sidecars.SidecarKind.Pose, "Model.pose3.json"),
		)

	@Test
	fun defaultOptionsCarryEveryRetainedSidecar() {
		val exported = exportedSidecarsFor(retainedSidecars(), Moc3ExportOptions.Default)
		assertEquals(retainedSidecars().map { sidecar -> sidecar.fileName }, exported.map { sidecar -> sidecar.fileName })
	}

	@Test
	fun optingOutDropsExactlyTheOptedOutSidecarKinds() {
		val exported =
			exportedSidecarsFor(
				retainedSidecars(),
				Moc3ExportOptions(includePhysics = false, includeUserData = false),
			)
		// Pose sidecars have no toggle and remain included.
		assertEquals(listOf("Model.pose3.json"), exported.map { sidecar -> sidecar.fileName })
	}
}