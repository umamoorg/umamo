package org.umamo.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins every [FileKind]'s role exhaustively so a newly added kind must declare whether it opens as
 * a document, adds as artwork, or stays a sidecar.
 */
class FileKindTest {
	@Test
	fun everyKindDeclaresItsWayIn() {
		assertEquals(FileRole.Document, FileKind.Uma.role, "the native document")
		assertEquals(FileRole.Document, FileKind.Cmo3.role, "the Cubism source project, imported whole")
		assertEquals(FileRole.Document, FileKind.Moc3.role, "the baked runtime, imported whole")
		assertEquals(FileRole.Sidecar, FileKind.Json.role, "the MOC3 family, found beside a document")
		assertEquals(FileRole.Artwork, FileKind.Psd.role)
		assertEquals(FileRole.Artwork, FileKind.Clip.role)
		assertEquals(FileRole.Artwork, FileKind.Kra.role)
		assertEquals(FileRole.Artwork, FileKind.Png.role, "a flat raster is art, not an atlas page, when it arrives on its own")
		assertEquals(FileRole.Artwork, FileKind.Bmp.role)
		assertEquals(FileRole.Artwork, FileKind.Jpeg.role)
		assertEquals(FileRole.Artwork, FileKind.WebP.role)
		assertEquals(FileRole.Artwork, FileKind.Tiff.role)
	}

	/** Only JPEG and TIFF declare extension aliases, without colliding with primary extensions. */
	@Test
	fun onlyTheFormatsWithASecondNameDeclareAliases() {
		assertEquals(listOf("jpeg"), FileKind.Jpeg.extensionAliases)
		assertEquals(listOf("tif"), FileKind.Tiff.extensionAliases)
		assertTrue(FileKind.Uma.extensionAliases.isEmpty(), "a kind declares none by default")
		assertTrue(FileKind.Png.extensionAliases.isEmpty())
	}
}