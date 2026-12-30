package org.umamo.render.puppet

import org.umamo.runtime.model.ElementOwner

/**
 * A [MeshOverlay] paired with explicit world-space position and index arrays per owner, used for
 * UV scenes, deformer layers, bone envelopes, and direct Edit cages.  Arrays must not be mutated
 * after publication because the renderer compares them by identity.
 *
 * @property MeshOverlay                   overlay                The overlay's edges, flags, actives, and sizes.
 * @property Map<ElementOwner, FloatArray> positionsByOwner       Each mesh's interleaved x/y world positions.
 * @property Map<ElementOwner, IntArray>   triangleIndicesByOwner Each mesh's triangle indices.
 * @property Map<ElementOwner, Float>      dotSpacingByOwner      Optional dot spacing per mesh in world units.
 */
class DirectMeshOverlay(
	val overlay: MeshOverlay,
	val positionsByOwner: Map<ElementOwner, FloatArray>,
	val triangleIndicesByOwner: Map<ElementOwner, IntArray>,
	val dotSpacingByOwner: Map<ElementOwner, Float> = emptyMap(),
)