package org.umamo.runtime.model

/**
 * A drawable's mesh together with its per-vertex data (keyforms, blend shapes, and skin weights).  Any topology change
 * must replace all four fields together.
 *
 * @property DrawableMesh                      mesh         The base mesh.
 * @property KeyformGrid<MeshDeltaForm>?       geometryGrid The mesh's keyform grid, or null when unkeyed.
 * @property List<BlendShapeBinding<MeshForm>> blendShapes  The mesh's blend shape bindings.
 * @property SkinBinding?                      skin         The mesh's skin binding, or null when unweighted.
 */
data class DrawableGeometry(
	val mesh: DrawableMesh,
	val geometryGrid: KeyformGrid<MeshDeltaForm>?,
	val blendShapes: List<BlendShapeBinding<MeshForm>>,
	val skin: SkinBinding?,
)

/**
 * Returns this drawable's mesh and per-vertex data.
 *
 * @return DrawableGeometry? The geometry bundle, or null when the drawable has no mesh.
 */
fun Drawable.geometry(): DrawableGeometry? = mesh?.let { ownMesh -> DrawableGeometry(ownMesh, geometryGrid, blendShapes, skin) }

/**
 * Returns a copy of this drawable with its mesh and per-vertex data replaced by [geometry].
 *
 * @param DrawableGeometry geometry The replacement geometry.
 * @return Drawable The updated drawable.
 */
fun Drawable.withGeometry(geometry: DrawableGeometry): Drawable = copy(mesh = geometry.mesh, geometryGrid = geometry.geometryGrid, blendShapes = geometry.blendShapes, skin = geometry.skin)