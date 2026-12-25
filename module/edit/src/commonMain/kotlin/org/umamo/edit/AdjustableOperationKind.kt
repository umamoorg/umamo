package org.umamo.edit

/** Where the rows a rigger sets on the operation strip are kept, for the operation's next run to start from. */
enum class RowMemory {
	/** The session keeps them as each adjustment lands, and the operation reads them with [SessionToolSettings.adjustedRows]. */
	Session,

	/** The operation writes them to a store of its own, since more than the strip reads them or they outlive the document. */
	OwnStore,

	/** Nothing keeps them: each run sets its rows from its gesture, its command, or the Preferences. */
	None,
}

/**
 * The operations that show their settings on the operation strip.  Registering one names it here, so an operation
 * cannot reach the strip without saying where the rows a rigger sets are kept.
 *
 * @property RowMemory memory Where they are kept.
 */
enum class AdjustableOperationKind(val memory: RowMemory) {
	/** Add Warp Deformer. */
	AddWarp(RowMemory.Session),

	/** Add Bone. */
	AddBone(RowMemory.Session),

	/** Subdivide Lattice. */
	SubdivideLattice(RowMemory.Session),

	/** To Shape, for every row but Shape, which the command names. */
	ToShape(RowMemory.Session),

	/** Normalize All. */
	NormalizeAllWeights(RowMemory.Session),

	/** Limit Total. */
	LimitTotalWeights(RowMemory.Session),

	/** The Normalize weight tool. */
	NormalizeWeights(RowMemory.Session),

	/** The Invert weight tool. */
	InvertWeights(RowMemory.Session),

	/** The Clean weight tool. */
	CleanWeights(RowMemory.Session),

	/** The Quantize weight tool. */
	QuantizeWeights(RowMemory.Session),

	/** The Levels weight tool. */
	LevelsWeights(RowMemory.Session),

	/** The Smooth weight tool. */
	SmoothWeights(RowMemory.Session),

	/** Assign, whose weight the Vertex Groups section shows too ([SessionToolSettings.vertexGroupWeight]). */
	AssignWeight(RowMemory.OwnStore),

	/** Repack Atlas, whose options carry over to the next document. */
	RepackAtlas(RowMemory.OwnStore),

	/** Generate Mesh from Art, whose options carry over to the next document. */
	GenerateMesh(RowMemory.OwnStore),

	/** Generate Quad Mesh, whose options carry over to the next document. */
	GenerateQuadMesh(RowMemory.OwnStore),

	/**
	 * A modal transform of mesh, lattice, or bone points.  The gesture sets its numbers; its proportional and depth rows
	 * are tool settings, which it writes back itself.
	 */
	TransformElements(RowMemory.None),

	/** A slide of one vertex along an edge, by the gesture's factor. */
	SlideVertex(RowMemory.None),

	/** A transform of whole objects, by the gesture's or the Properties row's numbers. */
	TransformObjects(RowMemory.None),

	/** A transform of whole bones in Pose mode, by the gesture's numbers. */
	PoseBones(RowMemory.None),

	/** A transform of texture coordinates.  Its proportional rows are tool settings, as [TransformElements]'s are. */
	TransformUvs(RowMemory.None),

	/** A transform of tiles on an atlas page, by the gesture's numbers. */
	PlaceTiles(RowMemory.None),

	/** A lattice set to the size typed in the Properties editor. */
	ResizeLattice(RowMemory.None),

	/** Merge, whose command names where the vertices go. */
	MergeVertices(RowMemory.None),

	/**
	 * A re-parent.  Each one starts with Keep in Place on: with it off the art moves, which a drag in the Outliner must
	 * not do because an earlier re-parent did.
	 */
	Reparent(RowMemory.None),

	/** Import Artwork, which starts from the Preferences. */
	AddArtwork(RowMemory.None),

	/**
	 * A reload of artwork.  It can run by itself when a file changes, so each one starts from the standard match
	 * threshold: a lower one kept from an earlier run would rebind layers nobody has looked at.
	 */
	ReloadArtwork(RowMemory.None),

	/** A tile bound to another layer, which starts from the Preferences. */
	RelinkArtwork(RowMemory.None),

	/** Match Artwork, which starts from the standard threshold as [ReloadArtwork] does. */
	MatchArtwork(RowMemory.None),

	/** An artwork file replaced by another, which starts from the standard threshold as [ReloadArtwork] does. */
	ReplaceArtwork(RowMemory.None),
}