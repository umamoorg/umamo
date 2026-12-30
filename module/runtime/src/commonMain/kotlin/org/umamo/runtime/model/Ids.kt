package org.umamo.runtime.model

import kotlin.jvm.JvmInline

/**
 * Typed inline identifiers for model entities.
 *
 * `@JvmInline value class` wrappers prevent mixing entity ids (e.g. passing a [DrawableId] where a
 * [PartId] is expected) without runtime allocation.  The explicit `kotlin.jvm.JvmInline` import is
 * required on non-JVM targets.
 */
@JvmInline
value class PartId(val raw: String)

@JvmInline
value class DrawableId(val raw: String)

@JvmInline
value class DeformerId(val raw: String)

@JvmInline
value class ParameterId(val raw: String)

@JvmInline
value class ParameterGroupId(val raw: String)

@JvmInline
value class KeyformId(val raw: String)

/**
 * One piece of source art in the document's atlas.  Names a tile within one document, distinct from
 * a source-layer identity.
 */
@JvmInline
value class AtlasTileId(val raw: String)

/**
 * One artwork file in [PuppetModel.sources], referenced by [SourceLayerRef] as the file half of a
 * tile binding.
 */
@JvmInline
value class ArtSourceId(val raw: String)