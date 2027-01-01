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

/**
 * The drawable's mesh and the data stored by its vertices.
 *
 * @return DrawableGeometry? The geometry, or null for a drawable with no mesh.
 */
fun Drawable.geometry(): DrawableGeometry? = mesh?.let { ownMesh -> DrawableGeometry(ownMesh, geometryGrid, blendShapes, skin) }

/**
 * This drawable with [geometry] in place of its own.
 *
 * @param DrawableGeometry geometry The new geometry.
 * @return Drawable The drawable.
 */
fun Drawable.withGeometry(geometry: DrawableGeometry): Drawable = copy(mesh = geometry.mesh, geometryGrid = geometry.geometryGrid, blendShapes = geometry.blendShapes, skin = geometry.skin)