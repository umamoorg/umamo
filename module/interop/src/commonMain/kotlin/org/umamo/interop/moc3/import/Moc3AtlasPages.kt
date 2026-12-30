package org.umamo.interop.moc3.import

import org.umamo.format.moc3.MocDocument
import org.umamo.interop.AtlasPageSet

/**
 * Collects a MOC3-imported puppet's atlas pages from its external sidecar PNG bytes.
 *
 * A `.moc3` embeds no pixels; [pageBytes] must match the order of `FileReferences.Textures` in
 * model3.json so each drawable's `textureIndex` resolves to the right page.
 *
 * @param MocDocument     mocDocument The decoded moc containing per-mesh texture indices.
 * @param List<ByteArray> pageBytes   PNG bytes in `FileReferences.Textures` order.
 * @return AtlasPageSet The pages and per-drawable index mapping.
 */
public fun moc3AtlasPages(mocDocument: MocDocument, pageBytes: List<ByteArray>): AtlasPageSet =
	AtlasPageSet(
		pageBytes,
		// MOC3: ArtMesh.textureIndex from section 41 (Section.ARTMESH_TEXTURE), indexing model3's Textures list.
		mocDocument.artMeshes.associate { artMesh -> artMesh.id to artMesh.textureIndex },
		// Cubism texture files are straight-alpha PNGs; premultiplied compositing rides BlendMode.isLegacy.
		premultipliedAlpha = false,
	)