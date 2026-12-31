package org.umamo.edit

/** Where operation-strip row settings are stored for the next run. */
enum class RowMemory {
	/** Stored on the session as each adjustment lands and read via [SessionToolSettings.adjustedRows]. */
	Session,

	/** Stored elsewhere because it is shared outside the strip or outlives the document. */
	OwnStore,

	/** Not persisted; each run initializes rows from its gesture, command, or preferences. */
	None,
}

/**
 * Operations that expose settings on the operation strip.  Each declares where its adjusted row values are stored.
 *
 * @property RowMemory memory Where adjusted row values are stored.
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

	/** Paste of keys in the keyform sheet. */
	PasteKeys(RowMemory.Session),

	/** Paste of objects copied in another document. */
	PasteObjects(RowMemory.Session),

	/** Paste of vertices into a mesh they were not copied from. */
	PasteVertices(RowMemory.Session),

	/** Normalize All. */
	NormalizeAllWeights(RowMemory.Session),

	/** Limit Total. */
	LimitTotalWeights(RowMemory.Session),

	/** A bind of drawables to bones, for its Limit row; Weights is named by the command. */
	BindToBones(RowMemory.Session),

	/** Automatic Weights from Bones. */
	AutomaticWeights(RowMemory.Session),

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

	/** Assign weight; shares its weight value with the Vertex Groups section ([SessionToolSettings.vertexGroupWeight]). */
	AssignWeight(RowMemory.OwnStore),

	/** Repack Atlas, whose options carry over to the next document. */
	RepackAtlas(RowMemory.OwnStore),

	/** Generate Mesh from Art, whose options carry over to the next document. */
	GenerateMesh(RowMemory.OwnStore),

	/** Generate Quad Mesh, whose options carry over to the next document. */
	GenerateQuadMesh(RowMemory.OwnStore),

	/**
	 * A modal transform of mesh, lattice, or bone points, or the scale of bones' envelopes.  The gesture sets its numbers;
	 * its proportional and depth rows are tool settings, which it writes back itself.
	 */
	TransformElements(RowMemory.None),

	/** A brush stroke.  Its rows initialize from the stroke's settings and adjust that stroke alone, never the brush. */
	BrushStroke(RowMemory.None),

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
	 * Re-parent.  Always starts with Keep in Place on so an earlier run never causes an Outliner drag to move the art.
	 */
	Reparent(RowMemory.None),

	/** Import Artwork, which starts from the Preferences. */
	AddArtwork(RowMemory.None),

	/**
	 * Reload Artwork.  Always starts from the default match threshold because automatic reloads must not reuse a lower
	 * threshold from an earlier run.
	 */
	ReloadArtwork(RowMemory.None),

	/** A tile bound to another layer, which starts from the Preferences. */
	RelinkArtwork(RowMemory.None),

	/** Match Artwork, which starts from the standard threshold as [ReloadArtwork] does. */
	MatchArtwork(RowMemory.None),

	/** An artwork file replaced by another, which starts from the standard threshold as [ReloadArtwork] does. */
	ReplaceArtwork(RowMemory.None),
}