package org.umamo.edit

/**
 * Structural edit operations gated by owner kind via [MeshSelection.allows] (free meshes, fixed-grid lattices,
 * and head/tail bones with envelopes).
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