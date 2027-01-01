package org.umamo.runtime.model

/**
 * A drawable's mesh and the data stored by its vertices: keyforms, blend shapes, and weights.  A change to which
 * vertices there are has to replace all four together.
 *
 * @property DrawableMesh                      mesh         The mesh.
 * @property KeyformGrid<MeshDeltaForm>?       geometryGrid The mesh's keyforms, or null when unkeyed.
 * @property List<BlendShapeBinding<MeshForm>> blendShapes  The mesh's blend shapes.
 * @property SkinBinding?                      skin         The mesh's weights, or null when it has none.
 */
data class DrawableGeometry(
	val mesh: DrawableMesh,
	val geometryGrid: KeyformGrid<MeshDeltaForm>?,
	val blendShapes: List<BlendShapeBinding<MeshForm>>,
	val skin: SkinBinding?,
)