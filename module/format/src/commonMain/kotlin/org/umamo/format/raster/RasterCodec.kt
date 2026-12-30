package org.umamo.format.raster

import org.umamo.format.FormatCodec
import org.umamo.format.ReadOnlyCodec

/**
 * A [FormatCodec] for a single flat [RasterImage] (PNG, BMP, JPEG, WebP, TIFF).
 *
 * Flat-image counterpart to [org.umamo.format.art.ArtReader], registered in
 * [org.umamo.format.FormatRegistry] for unified detection and resolution.  Callers can decode via
 * `FormatRegistry.detect(bytes) as? RasterCodec` and optionally wrap the result with
 * [rasterToSourceArt].
 */
public interface RasterCodec : FormatCodec<RasterImage>

/**
 * A decode-only [RasterCodec] (JPEG lossy, WebP, TIFF).  Inherits a refusing [write] from
 * [ReadOnlyCodec]; its [org.umamo.format.FileKind] declares `writable = false`.
 */
public interface ReadOnlyRasterCodec : RasterCodec, ReadOnlyCodec<RasterImage>