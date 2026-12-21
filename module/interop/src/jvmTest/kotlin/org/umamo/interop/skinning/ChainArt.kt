package org.umamo.interop.skinning

import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CTextureInputExtension
import org.umamo.format.cmo3.model.gen.CTextureInput_ModelImage
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.identity.Id
import org.umamo.interop.cmo3.elementsOf
import org.umamo.runtime.model.DrawableId

/*
 * What art a written file's meshes name, for the tests that hold a chain to being one piece of art: the hidden mesh
 * and every segment name the one model image (docs/format/CMO3.md §3 Skinning Chains).
 */

/**
 * The model image each art mesh of a written file names, by the mesh's id.
 *
 * @param CModelSource root The file's root.
 * @return Map<DrawableId, String?> Each mesh's model image uuid, or null where it names none.
 */
fun modelImageByMesh(root: CModelSource): Map<DrawableId, String?> =
	// CMO3: CDrawableSourceSet field _sources -> CArtMeshSource field _extensions -> CTextureInputExtension field
	// _textureInputs -> CTextureInput_ModelImage field _modelImageGuid.
	elementsOf((root.drawableSourceSet as? CDrawableSourceSet)?._sources).filterIsInstance<CArtMeshSource>().associate { mesh ->
		val extension = elementsOf(mesh._extensions).filterIsInstance<CTextureInputExtension>().firstOrNull()
		val modelImage = elementsOf(extension?._textureInputs).filterIsInstance<CTextureInput_ModelImage>().firstOrNull()

		DrawableId((mesh.id as? Id)?.idstr ?: "") to (modelImage?._modelImageGuid as? Guid)?.uuid
	}

/**
 * What is wrong with the art a file's chains name: a chain whose meshes name no model image or more than one, or two
 * chains that name the same one.
 *
 * @param CModelSource           root   The file's root.
 * @param List<List<DrawableId>> chains Each chain's meshes: its segments, and its hidden mesh when it has one.
 * @return String? The fault, or null when each chain is one piece of art of its own.
 */
fun chainArtFault(root: CModelSource, chains: List<List<DrawableId>>): String? {
	val modelImages = modelImageByMesh(root)
	val imagesByChain = chains.map { meshIds -> meshIds.mapTo(LinkedHashSet()) { meshId -> modelImages[meshId] } }
	val isOnePieceEach = imagesByChain.all { images -> images.size == 1 && images.single() != null } && imagesByChain.flatten().toSet().size == imagesByChain.size

	return if (isOnePieceEach) null else "the chains' meshes name $imagesByChain"
}