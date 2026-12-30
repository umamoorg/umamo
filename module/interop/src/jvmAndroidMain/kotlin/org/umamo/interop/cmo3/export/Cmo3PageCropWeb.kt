package org.umamo.interop.cmo3.export

import org.umamo.format.art.analyzeAlpha
import org.umamo.format.cmo3.model.custom.CImageResource
import org.umamo.format.cmo3.model.custom.CLayer
import org.umamo.format.cmo3.model.gen.CImageIcon
import org.umamo.format.cmo3.model.gen.CLayerGroup
import org.umamo.format.cmo3.model.gen.CLayerIdentifier
import org.umamo.format.cmo3.model.gen.CLayeredImage
import org.umamo.format.cmo3.model.gen.CModelImageGroup
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.GTexture2D
import org.umamo.format.cmo3.model.gen.GTransform2
import org.umamo.format.cmo3.model.gen.LayerSet
import org.umamo.format.cmo3.model.gen.LayeredImageWrapper
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.type.CAffine
import org.umamo.format.cmo3.model.type.CRect
import org.umamo.format.cmo3.model.type.FileRef
import org.umamo.format.cmo3.type.CArrayList
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.format.raster.cropped
import org.umamo.interop.cmo3.mutableGraphListOf

/*
 * Synthesizes a source-document web by cropping each drawable's UV bounding box out of the packed
 * atlas page.  A CMO3 expects a CLayeredImage tree of per-layer images, model images, and atlas
 * entries; a MOC3 carries only packed pages and UVs, so this fabricates a stand-in document per
 * page.  Artwork-origin tiles write real layers through Cmo3SourceLayerWeb and skip this path.
 *
 * The model-image web exists for Cubism's texture-atlas and mesh-edit views, which derive
 * mesh-over-texture placement from the model images (without it, the editor reports an empty atlas).
 * The one known scaling limit is peak memory when switching back to atlas mode on very large models
 * such as modelF (~850 MB), because atlas recompositing scales with total overlapping crop area.
 *
 * Each page mirrors the official atlas-mode shape (one CTextureAtlas and shared GTexture2D per
 * page, plus a CLayer, CModelImage, and ModelImageEntry per distinct crop).  Each crop is lifted at
 * scale 1, so materialLocalToAtlasTransform holds only its packing origin while the page fit carries
 * any packing rotation, mirror, or scale.  Crops are masked to the mesh's triangles and trimmed to
 * opaque bounds so neighboring atlas artwork does not travel with the patch.  Cached images wrap
 * the raw resources at scale 1 with 64-aligned padding.
 */
internal object Cmo3PageCropWeb {
	/**
	 * Key for sharing one CModelImage across drawables with the same crop rect and mesh topology.
	 * Fitted placement is omitted because Cmo3TwinColocation already assigns uv-identical twins a
	 * single canvas mesh, avoiding stacked alpha in the editor's atlas view.
	 */
	private class PatchWebKey(
		private val patchRect: IntArray,
		private val uvs: FloatArray,
		private val indices: IntArray,
	) {
		override fun equals(other: Any?): Boolean =
			other is PatchWebKey &&
				patchRect.contentEquals(other.patchRect) &&
				uvs.contentEquals(other.uvs) &&
				indices.contentEquals(other.indices)

		override fun hashCode(): Int {
			var result = patchRect.contentHashCode()
			result = 31 * result + uvs.contentHashCode()
			result = 31 * result + indices.contentHashCode()

			return result
		}
	}

	/**
	 * The material-local point whose image under [pageFit] is the given canvas point.
	 *
	 * This back-solves the declared packing origin from the snapped integer placement so that
	 * atlasLocalToCanvasTransform composed with materialLocalToAtlasTransform reproduces
	 * _materialLocalToCanvasTransform exactly - the official files' structure (their packing
	 * origins are fractional, carrying the complement of the fit's fractional translation).
	 *
	 * @param CAffine pageFit The page-to-canvas fit.
	 * @param Float   canvasX The snapped placement x.
	 * @param Float   canvasY The snapped placement y.
	 * @return FloatArray The (x, y) material-local origin, or null when the fit is degenerate.
	 */
	private fun solvePageFitFor(pageFit: CAffine, canvasX: Float, canvasY: Float): FloatArray? {
		val determinant = pageFit.m00.toDouble() * pageFit.m11 - pageFit.m01.toDouble() * pageFit.m10

		if (determinant == 0.0) {
			return null
		}

		val deltaX = canvasX.toDouble() - pageFit.m02
		val deltaY = canvasY.toDouble() - pageFit.m12

		return floatArrayOf(
			((pageFit.m11 * deltaX - pageFit.m01 * deltaY) / determinant).toFloat(),
			((pageFit.m00 * deltaY - pageFit.m10 * deltaX) / determinant).toFloat(),
		)
	}

	/**
	 * The model image's material-local-to-canvas placement: the page fit composed with the patch
	 * origin, so patch pixel (0,0) maps to the canvas point the page fit sends (x0, y0) to.
	 *
	 * CMO3: CModelImage field _materialLocalToCanvasTransform (official layers carry their canvas
	 * origin here - translate(144, 222) in ModelWithOffscreenPartClipping).
	 *
	 * @param CAffine pageFit The atlas-page-to-canvas fit.
	 * @param Int     x0      The patch origin x on the page.
	 * @param Int     y0      The patch origin y on the page.
	 * @return CAffine The material-local placement.
	 */
	private fun materialLocalToCanvas(pageFit: CAffine, x0: Int, y0: Int): CAffine =
		pageFit.copyAffine().apply {
			m02 = pageFit.m00 * x0 + pageFit.m01 * y0 + pageFit.m02
			m12 = pageFit.m10 * x0 + pageFit.m11 * y0 + pageFit.m12
		}

	/**
	 * How far kept coverage grows past the mesh's own triangles, in page pixels.
	 *
	 * Cutting exactly on the outermost edge would fringe the silhouette: the drawable's UVs reach
	 * that edge, so a bilinear tap there blends against the transparent pixel immediately outside.
	 * Two pixels covers a bilinear tap plus a mip level while staying well inside the gutter a
	 * packer leaves between neighbouring patches.
	 */
	private const val COVERAGE_BLEED_MARGIN = 2

	/**
	 * Builds a conservative coverage mask over a patch rect for the drawable's triangles, dilated by
	 * [COVERAGE_BLEED_MARGIN].  Conservative square-overlap sampling preserves sub-pixel silhouette
	 * slivers while masking out neighboring atlas artwork in the bounding box corners.
	 *
	 * @param FloatArray uvs        Interleaved atlas-frame uvs.
	 * @param IntArray   indices    Triangle indices, three per triangle.
	 * @param Int        pageWidth  The page's pixel width.
	 * @param Int        pageHeight The page's pixel height.
	 * @param Int        patchX0    The patch rect's origin x on the page.
	 * @param Int        patchY0    The patch rect's origin y on the page.
	 * @param Int        cropWidth  The patch rect's width.
	 * @param Int        cropHeight The patch rect's height.
	 * @return BooleanArray One flag per crop pixel in row-major order, or null when the mesh carries
	 *                      no triangles to mask with (the whole rect is then kept).
	 */
	private fun coverageMaskOf(
		uvs: FloatArray,
		indices: IntArray,
		pageWidth: Int,
		pageHeight: Int,
		patchX0: Int,
		patchY0: Int,
		cropWidth: Int,
		cropHeight: Int,
	): BooleanArray? {
		if (indices.size < 3) {
			return null
		}

		val vertexCount = uvs.size / 2
		val covered = BooleanArray(cropWidth * cropHeight)
		var triangleStart = 0

		while (triangleStart + 2 < indices.size) {
			val indexA = indices[triangleStart]
			val indexB = indices[triangleStart + 1]
			val indexC = indices[triangleStart + 2]
			triangleStart += 3

			if (indexA !in 0 until vertexCount || indexB !in 0 until vertexCount || indexC !in 0 until vertexCount) {
				continue
			}

			val cornerAx = uvs[2 * indexA].toDouble() * pageWidth - patchX0
			val cornerAy = uvs[2 * indexA + 1].toDouble() * pageHeight - patchY0
			val cornerBx = uvs[2 * indexB].toDouble() * pageWidth - patchX0
			val cornerBy = uvs[2 * indexB + 1].toDouble() * pageHeight - patchY0
			val cornerCx = uvs[2 * indexC].toDouble() * pageWidth - patchX0
			val cornerCy = uvs[2 * indexC + 1].toDouble() * pageHeight - patchY0
			val doubledArea = (cornerBx - cornerAx) * (cornerCy - cornerAy) - (cornerCx - cornerAx) * (cornerBy - cornerAy)

			if (!doubledArea.isFinite() || doubledArea == 0.0) {
				continue
			}

			// Normalize the winding so "inside" is uniformly a non-negative edge value.
			val winding = if (doubledArea > 0.0) 1.0 else -1.0
			// One extra pixel each way: the conservative test below reaches half a pixel past the
			// triangle, and a bounding box rounded inward would clip that reach off.
			val firstColumn = kotlin.math.floor(minOf(cornerAx, cornerBx, cornerCx)).toInt().coerceIn(0, cropWidth - 1) - 1
			val lastColumn = kotlin.math.ceil(maxOf(cornerAx, cornerBx, cornerCx)).toInt().coerceIn(0, cropWidth - 1) + 1
			val firstRow = kotlin.math.floor(minOf(cornerAy, cornerBy, cornerCy)).toInt().coerceIn(0, cropHeight - 1) - 1
			val lastRow = kotlin.math.ceil(maxOf(cornerAy, cornerBy, cornerCy)).toInt().coerceIn(0, cropHeight - 1) + 1

			for (rowIndex in maxOf(0, firstRow)..minOf(cropHeight - 1, lastRow)) {
				val pointY = rowIndex + 0.5

				for (columnIndex in maxOf(0, firstColumn)..minOf(cropWidth - 1, lastColumn)) {
					val flatIndex = rowIndex * cropWidth + columnIndex

					if (covered[flatIndex]) {
						continue
					}

					val pointX = columnIndex + 0.5

					if (overlapsEdge(cornerAx, cornerAy, cornerBx, cornerBy, pointX, pointY, winding) &&
						overlapsEdge(cornerBx, cornerBy, cornerCx, cornerCy, pointX, pointY, winding) &&
						overlapsEdge(cornerCx, cornerCy, cornerAx, cornerAy, pointX, pointY, winding)
					) {
						covered[flatIndex] = true
					}
				}
			}
		}

		return dilate(covered, cropWidth, cropHeight, COVERAGE_BLEED_MARGIN)
	}

	/**
	 * Whether a pixel's unit square reaches the inside half-plane of one triangle edge.
	 *
	 * The edge value at the pixel center varies by at most half the sum of the edge normal's
	 * components across the square, so adding that slack turns a center test into a square-overlap
	 * test - which is what keeps sub-pixel slivers from vanishing.
	 *
	 * @param Double fromX   Edge start x, in crop-local pixels.
	 * @param Double fromY   Edge start y.
	 * @param Double toX     Edge end x.
	 * @param Double toY     Edge end y.
	 * @param Double pointX  The pixel center's x.
	 * @param Double pointY  The pixel center's y.
	 * @param Double winding +1 when the triangle winds counter-clockwise, -1 when clockwise.
	 * @return Boolean True when the pixel square is not fully outside this edge.
	 */
	private fun overlapsEdge(
		fromX: Double,
		fromY: Double,
		toX: Double,
		toY: Double,
		pointX: Double,
		pointY: Double,
		winding: Double,
	): Boolean {
		val edgeX = toX - fromX
		val edgeY = toY - fromY
		val edgeValue = winding * (edgeX * (pointY - fromY) - edgeY * (pointX - fromX))

		return edgeValue + 0.5 * (kotlin.math.abs(edgeX) + kotlin.math.abs(edgeY)) >= 0.0
	}

	/**
	 * Grows a coverage mask by [margin] pixels, as two linear-time passes over a sliding window.
	 *
	 * @param BooleanArray covered The raw per-pixel coverage, row-major.
	 * @param Int          width   The mask width.
	 * @param Int          height  The mask height.
	 * @param Int          margin  How many pixels to grow by.
	 * @return BooleanArray The grown mask ([covered] itself when the margin is zero).
	 */
	private fun dilate(covered: BooleanArray, width: Int, height: Int, margin: Int): BooleanArray {
		if (margin <= 0) {
			return covered
		}

		val grownAcross = BooleanArray(covered.size)

		for (rowIndex in 0 until height) {
			val rowStart = rowIndex * width
			var windowCount = 0

			for (columnIndex in 0..minOf(margin, width - 1)) {
				if (covered[rowStart + columnIndex]) {
					windowCount += 1
				}
			}

			for (columnIndex in 0 until width) {
				grownAcross[rowStart + columnIndex] = windowCount > 0
				val leavingColumn = columnIndex - margin
				val enteringColumn = columnIndex + margin + 1

				if (leavingColumn >= 0 && covered[rowStart + leavingColumn]) {
					windowCount -= 1
				}

				if (enteringColumn < width && covered[rowStart + enteringColumn]) {
					windowCount += 1
				}
			}
		}

		val grown = BooleanArray(covered.size)

		for (columnIndex in 0 until width) {
			var windowCount = 0

			for (rowIndex in 0..minOf(margin, height - 1)) {
				if (grownAcross[rowIndex * width + columnIndex]) {
					windowCount += 1
				}
			}

			for (rowIndex in 0 until height) {
				grown[rowIndex * width + columnIndex] = windowCount > 0
				val leavingRow = rowIndex - margin
				val enteringRow = rowIndex + margin + 1

				if (leavingRow >= 0 && grownAcross[leavingRow * width + columnIndex]) {
					windowCount -= 1
				}

				if (enteringRow < height && grownAcross[enteringRow * width + columnIndex]) {
					windowCount += 1
				}
			}
		}

		return grown
	}

	/**
	 * Copies the patch rect out of a decoded page, clearing pixels outside [coverage].
	 *
	 * @param RasterImage  decodedPage The decoded page pixels.
	 * @param Int          x0          Patch origin x.
	 * @param Int          y0          Patch origin y.
	 * @param Int          cropWidth   Patch width.
	 * @param Int          cropHeight  Patch height.
	 * @param BooleanArray coverage    The mesh coverage mask, or null to keep the whole rect.
	 * @return RasterImage The masked crop pixels.
	 */
	private fun maskedCropOf(
		decodedPage: RasterImage,
		x0: Int,
		y0: Int,
		cropWidth: Int,
		cropHeight: Int,
		coverage: BooleanArray?,
	): RasterImage {
		val cropRgba = ByteArray(cropWidth * cropHeight * 4)

		for (rowIndex in 0 until cropHeight) {
			val sourceOffset = ((y0 + rowIndex) * decodedPage.width + x0) * 4
			val targetOffset = rowIndex * cropWidth * 4
			decodedPage.rgba.copyInto(cropRgba, targetOffset, sourceOffset, sourceOffset + cropWidth * 4)

			if (coverage == null) {
				continue
			}

			for (columnIndex in 0 until cropWidth) {
				if (coverage[rowIndex * cropWidth + columnIndex]) {
					continue
				}

				val pixelOffset = targetOffset + columnIndex * 4
				cropRgba.fill(0, pixelOffset, pixelOffset + 4)
			}
		}

		return RasterImage(cropWidth, cropHeight, cropRgba)
	}

	/**
	 * The crop web's one model-image group and the two lists the pages append to, minted only once a
	 * drawable actually takes the crop path.
	 *
	 * @property CModelImageGroup group               The group.
	 * @property CArrayList       linkedRawImageGuids The stand-in documents' guids, one per cropped page.
	 * @property CArrayList       modelImages         The crop model images.
	 */
	internal class CropGroup(
		val group: CModelImageGroup,
		val linkedRawImageGuids: CArrayList<Any?>,
		val modelImages: CArrayList<Any?>,
	)

	/**
	 * The crop web for one page: a stand-in layered image whose frame is the page itself, one layer
	 * and model image per distinct (patch, mesh) crop, an entry per crop on the page's atlas, and a
	 * binding per drawable.  The MOC3-origin path: the only raw material a bake leaves is the page,
	 * so each drawable's patch is sliced back out of it (see the file comment).
	 *
	 * @param Cmo3PageImage       page                The page.
	 * @param Int                 pageIndex           The page's index.
	 * @param List                regions             The crop-path drawables on the page, at least one.
	 * @param CTextureAtlas       atlas               The page's atlas element.
	 * @param GTexture2D          texture             The page's shared texture.
	 * @param CropGroup           group               The crop web's model-image group.
	 * @param Cmo3FreshChainNames names               The document's shared definitions and naming counters.
	 * @param MutableList         pngEntries          The PNG entry collector.
	 * @param MutableMap          bindingByDrawableId The binding collector.
	 * @param Long                nowMillis           The import timestamp the wrapper records.
	 * @return LayeredImageWrapper The stand-in document's wrapper, for the texture manager's raw-image list.
	 */
	internal fun cropWeb(
		page: Cmo3PageImage,
		pageIndex: Int,
		regions: List<Cmo3ImageChainBuilder.DrawableRegion>,
		atlas: CTextureAtlas,
		texture: GTexture2D,
		group: CropGroup,
		names: Cmo3FreshChainNames,
		pngEntries: MutableList<Cmo3FreshFile.PngEntry>,
		bindingByDrawableId: MutableMap<String, Cmo3DrawableTextureBinding>,
		nowMillis: Long,
	): LayeredImageWrapper {
		val pageName = "Texture_$pageIndex.png"
		val layeredImage = CLayeredImage()
		val patchLayers = CArrayList<Any?>()
		val rootLayerGroup =
			CLayerGroup().apply {
				name = "root"
				memo = ""
				isVisible = true
				blend = names.sharedBlend
				guid = freshGuid("CLayerGuid")
				opacity255 = 255
				_optionOfIOption = names.sharedOptions
				_layeredImage = layeredImage
				_children = patchLayers
			}
		val layerEntryList = CArrayList<Any?>(mutableListOf<Any?>(rootLayerGroup))
		val document = CropDocument(layeredImage, rootLayerGroup, patchLayers, layerEntryList)
		layeredImage.apply {
			name = pageName
			memo = ""
			// CMO3: CLayeredImage width/height - the source document's frame, which is the atlas page here.
			width = page.width
			height = page.height
			// A rendered page has no source file on anyone's disk; the bare name is the honest
			// breadcrumb (the editor stores the importing machine's absolute path here).
			psdFile = FileRef().apply { textPath = pageName }
			description = ""
			guid = freshGuid("CLayeredImageGuid")
			psdFileLastModified = nowMillis
			_rootLayer = rootLayerGroup
			layerSet =
				LayerSet().apply {
					_layeredImage = layeredImage
					_layerEntryList = layerEntryList
				}
		}
		val wrapper =
			LayeredImageWrapper().apply {
				image = layeredImage
				importedTimeMSec = nowMillis
				lastModifiedTimeMSec = nowMillis
			}
		val atlasEntries = checkNotNull(mutableGraphListOf(atlas.modelImages)) { "pageAtlas builds a list" }
		// Patch webs, shared across drawables sampling the same crop with the same mesh (mirror
		// twins get ONE material like official files; each twin's placement rides its own
		// region input, and the conversion's twin co-location makes those placements one).
		val decodedPage = page.decodedPixels()
		val patchWebByKey = HashMap<PatchWebKey, PatchWeb>()

		/**
		 * An icon entry of its own for one drawable, over PNG bytes twins share.
		 *
		 * @param ByteArray png  The encoded icon.
		 * @param Int       size The square's edge.
		 * @return CImageIcon The icon.
		 */
		fun iconEntry(png: ByteArray, size: Int): CImageIcon {
			val path = names.nextIconPath()
			pngEntries.add(Cmo3FreshFile.PngEntry(path, png))

			return Cmo3Icons.iconReferencing(size, path)
		}

		for (region in regions) {
			val pageFit = fitAtlasPageToCanvasTransform(region.uvs, region.positions, page.width, page.height)
			val patch = patchRectOf(region.uvs, page.width, page.height)

			if (patch == null) {
				bindingByDrawableId[region.drawableIdStr] =
					Cmo3DrawableTextureBinding(texture, atlas.guid as Guid, null, pageFit)

				continue
			}

			val webKey = PatchWebKey(patch, region.uvs, region.indices)
			val patchWeb =
				patchWebByKey.getOrPut(webKey) {
					mintPatchWeb(region, patch, pageFit, page, decodedPage, document, atlas, atlasEntries, group, names, pngEntries, nowMillis)
				}
			bindingByDrawableId[region.drawableIdStr] =
				Cmo3DrawableTextureBinding(
					texture,
					atlas.guid as Guid,
					patchWeb.imageGuid,
					pageFit.copyAffine(),
					icon32 = iconEntry(patchWeb.icon32Png, 32),
					icon16 = iconEntry(patchWeb.icon16Png, 16),
				)
		}

		group.linkedRawImageGuids.add(layeredImage.guid)

		return wrapper
	}

	/**
	 * Mints one patch web: the drawable's crop, masked to its mesh and trimmed to its opaque bounds, as a
	 * layer of the page's stand-in document, with its model image and its entry on the page's atlas.
	 *
	 * @param Cmo3ImageChainBuilder.DrawableRegion region       The drawable whose patch this is.
	 * @param IntArray                             patch        The patch rect on the page, [x0, y0, x1, y1] with an exclusive max.
	 * @param CAffine                              pageFit      The drawable's fitted page-to-canvas placement.
	 * @param Cmo3PageImage                        page         The page.
	 * @param RasterImage                          decodedPage  The page's decoded pixels.
	 * @param CropDocument                         document     The page's stand-in document.
	 * @param CTextureAtlas                        atlas        The page's atlas element.
	 * @param MutableList                          atlasEntries The atlas's entry list.
	 * @param CropGroup                            group        The crop web's model-image group.
	 * @param Cmo3FreshChainNames                  names        The document's shared definitions and naming counters.
	 * @param MutableList                          pngEntries   The PNG entry collector.
	 * @param Long                                 nowMillis    The import timestamp the model image records.
	 * @return PatchWeb The minted web.
	 */
	private fun mintPatchWeb(
		region: Cmo3ImageChainBuilder.DrawableRegion,
		patch: IntArray,
		pageFit: CAffine,
		page: Cmo3PageImage,
		decodedPage: RasterImage,
		document: CropDocument,
		atlas: CTextureAtlas,
		atlasEntries: MutableList<Any?>,
		group: CropGroup,
		names: Cmo3FreshChainNames,
		pngEntries: MutableList<Cmo3FreshFile.PngEntry>,
		nowMillis: Long,
	): PatchWeb {
		val patchX0 = patch[0]
		val patchY0 = patch[1]
		val cropWidth = patch[2] - patch[0]
		val cropHeight = patch[3] - patch[1]
		val coverage =
			coverageMaskOf(region.uvs, region.indices, page.width, page.height, patchX0, patchY0, cropWidth, cropHeight)
		val maskedCrop = maskedCropOf(decodedPage, patchX0, patchY0, cropWidth, cropHeight, coverage)
		// Trim to opaque bounds so layer rects match artwork rather than the mesh's UV margin.
		val opaqueBounds =
			analyzeAlpha(cropWidth, cropHeight, maskedCrop.rgba, contourEpsilon = 0f)?.opaqueBounds
		val trimmedCrop = if (opaqueBounds == null) maskedCrop else maskedCrop.cropped(opaqueBounds)
		val trimmedX0 = patchX0 + (opaqueBounds?.left ?: 0)
		val trimmedY0 = patchY0 + (opaqueBounds?.top ?: 0)
		// Snap the canvas placement to an integer pixel (matching official files) and back-solve the
		// fractional packing origin through the page fit so boundsOnImageDoc matches exactly.
		val patchPlacement = materialLocalToCanvas(pageFit, trimmedX0, trimmedY0)
		patchPlacement.m02 = kotlin.math.round(patchPlacement.m02)
		patchPlacement.m12 = kotlin.math.round(patchPlacement.m12)
		val packingOrigin = solvePageFitFor(pageFit, patchPlacement.m02, patchPlacement.m12)
		val cropBytes = PngCodec.write(trimmedCrop)
		val cropPath = names.nextImageFileBufPath()
		pngEntries.add(Cmo3FreshFile.PngEntry(cropPath, cropBytes))
		val cropResource =
			CImageResource().apply {
				// CMO3: CImageResource - the drawable's patch cropped out of the page.
				width = trimmedCrop.width
				height = trimmedCrop.height
				type = "INT_ARGB"
				imageFileBuf = FileRef().apply { archivePath = cropPath }
				imageFileBuf_size = cropBytes.size
			}
		val patchLayer =
			CLayer().apply {
				// CMO3: CLayer - the patch as its own layer on the canvas-frame doc,
				// layerId null (no PSD layer identity exists for a rendered atlas).
				name = region.drawableIdStr
				memo = ""
				isVisible = true
				blend = names.sharedBlend
				guid = freshGuid("CLayerGuid")
				opacity255 = 255
				_optionOfIOption = names.sharedOptions
				_layeredImage = document.layeredImage
				imageResource = cropResource
				// CMO3: CLayer field boundsOnImageDoc - the layer's pixel rect on the
				// layered-image doc: origin = the placement translation (equals the
				// CModelImage's _materialLocalToCanvasTransform translation on all 892
				// corpus layers), size = the imageResource dims (also 892 of 892).
				boundsOnImageDoc =
					CRect().apply {
						// The placement translation is already snapped integral, so
						// this equals the transform without a second rounding.
						x = patchPlacement.m02.toInt()
						y = patchPlacement.m12.toInt()
						width = trimmedCrop.width
						height = trimmedCrop.height
					}
				layerIdentifier =
					CLayerIdentifier().apply {
						layerName = region.drawableIdStr
						layerIdValue_testImpl = -1
					}
				// CMO3: CLayer fields icon16 / icon64 - thumbnails on every corpus layer,
				// the crop fitted into each square.
				icon16 = Cmo3Icons.iconOf(trimmedCrop, 16, names.nextIconPath(), pngEntries)
				icon64 = Cmo3Icons.iconOf(trimmedCrop, 64, names.nextIconPath(), pngEntries)
				layerInfo = LinkedHashMap<String, Any?>()
				this.group = document.rootLayerGroup
			}
		document.patchLayers.add(patchLayer)
		document.layerEntryList.add(patchLayer)
		val patchImage =
			Cmo3ModelImageWeb.modelImageOver(region.drawableIdStr, document.layeredImage, patchLayer, cropResource, trimmedCrop, patchPlacement.copyAffine(), group.group, names, pngEntries, nowMillis)
		group.modelImages.add(patchImage)
		atlasEntries.add(
			// Use the fit-inverse of the snapped placement so the web composes to an integer placement.
			Cmo3PageWeb.packedEntry(
				atlas = atlas,
				modelImageGuid = patchImage.guid,
				atlasLocalToCanvas = pageFit.copyAffine(),
				packing =
					Cmo3PageWeb.writePacking(
						GTransform2(),
						positionX = packingOrigin?.get(0) ?: trimmedX0.toFloat(),
						positionY = packingOrigin?.get(1) ?: trimmedY0.toFloat(),
						scaleX = 1f,
						scaleY = 1f,
						rotationDegrees = 0f,
					),
			),
		)

		// Drawable icons share the encoded PNG bytes across twins, each with its own archive entry.
		return PatchWeb(patchImage.guid as Guid, Cmo3Icons.iconPngOf(trimmedCrop, 32), Cmo3Icons.iconPngOf(trimmedCrop, 16))
	}

	/**
	 * The stand-in document one page's crops land in: the layered image, its root group, and the two
	 * lists every patch layer joins.
	 *
	 * @property CLayeredImage layeredImage   The stand-in document.
	 * @property CLayerGroup   rootLayerGroup The document's root group, every patch layer's parent.
	 * @property CArrayList    patchLayers    The root group's children.
	 * @property CArrayList    layerEntryList The document's flat layer-entry list.
	 */
	private class CropDocument(
		val layeredImage: CLayeredImage,
		val rootLayerGroup: CLayerGroup,
		val patchLayers: CArrayList<Any?>,
		val layerEntryList: CArrayList<Any?>,
	)

	/**
	 * One minted patch web, shared by every drawable sampling the same crop with the same mesh.
	 *
	 * @property Guid      imageGuid The crop's model image guid.
	 * @property ByteArray icon32Png The 32px drawable icon's bytes.
	 * @property ByteArray icon16Png The 16px drawable icon's bytes.
	 */
	private class PatchWeb(val imageGuid: Guid, val icon32Png: ByteArray, val icon16Png: ByteArray)
}