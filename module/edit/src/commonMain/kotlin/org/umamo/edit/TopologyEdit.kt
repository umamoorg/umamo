package org.umamo.edit

/**
 * An edit of an Edit session's elements that only some kinds of owner allow ([MeshSelection.allows]).  A mesh's
 * topology is free.  A lattice's points, grid lines, and cells are fixed by its rows and columns, which Subdivide
 * Lattice changes.  A bone is always its head and its tail, and is added to by extruding it or duplicating it whole.
 * Only a bone has an envelope to scale.
 */
enum class TopologyEdit {
	Duplicate,
	Extrude,
	Merge,
	Rip,
	Connect,
	VertexSlide,
	SubdivideLattice,
	ScaleEnvelope,
}