package org.umamo.runtime.model

/**
 * The document's runtime-compatibility target, selected in Properties > Document > Runtime.
 *
 * Gates editing controls and compatibility warnings only; it never restricts rendering or UMA/CMO3
 * saves, and only informs MOC3 export (moc version and feature-strip confirmation), matching the
 * official Cubism Editor's "Model target version selection" behavior.
 *
 * Ayagami is a third-party runtime with Cubism 5.0 (moc v5) and 5.3 (moc v6) builds, kept as
 * separate entries so its capabilities can evolve independently.
 */
enum class RuntimeTarget(
	/**
	 * The verbatim product name shown in the target dropdown.  Cubism entries display this
	 * directly; NoTarget's phrasing and the Ayagami entries' equivalence parenthetical are chrome,
	 * so those resolve through the string catalog instead - with the name "Ayagami" itself kept
	 * verbatim inside the localized string, and its level fed from [cubismLevelText] so the label
	 * can never drift from the gating level.
	 */
	val displayName: String,
	/**
	 * The Cubism feature ceiling as major * 10 + minor (30, 33, 40, 42, 50, 53), or null for no
	 * ceiling at all.  [supports] compares features against this level.
	 */
	val cubismLevel: Int?,
) {
	/** No restriction - every feature Umamo models is authorable. */
	NoTarget("No Target", null),

	/** The Ayagami third-party runtime's Cubism 5.0 build (see the class docblock). */
	Ayagami50("Ayagami 5.0", 50),

	/** The Ayagami third-party runtime's Cubism 5.3 build (see the class docblock). */
	Ayagami53("Ayagami 5.3", 53),

	Cubism30("Cubism 3.0", 30),
	Cubism33("Cubism 3.3", 33),
	Cubism40("Cubism 4.0", 40),
	Cubism42("Cubism 4.2", 42),
	Cubism50("Cubism 5.0", 50),
	Cubism53("Cubism 5.3", 53),
	;

	/**
	 * Whether this target's runtime supports authoring [feature].
	 *
	 * Thresholds follow the official Cubism Editor's "Model target version selection" dialog even
	 * where the MOC3 section table differs (e.g. quad warp is gated at 3.3, reversed mask at 4.0).
	 *
	 * @param RuntimeFeature feature The feature to check.
	 * @return Boolean True when the feature may be authored under this target.
	 */
	fun supports(feature: RuntimeFeature): Boolean {
		val level = cubismLevel ?: return true

		return when (feature) {
			RuntimeFeature.WarpQuadTransform -> level >= 33

			RuntimeFeature.ReversedMask -> level >= 40

			RuntimeFeature.MeshWarpBlendShapes,
			RuntimeFeature.BlendShapeParameters,
			RuntimeFeature.MultiplyColor,
			RuntimeFeature.ScreenColor,
			-> level >= 42

			RuntimeFeature.ExtendedBlendShapes,
			RuntimeFeature.MotionSync,
			-> level >= 50

			RuntimeFeature.ExtendedBlendModes,
			RuntimeFeature.PartComposite,
			-> level >= 53

			RuntimeFeature.ArtPath,
			RuntimeFeature.UnlimitedVertexWeights,
			-> false
		}
	}

	/**
	 * The Cubism ceiling as display text ("5.0"), or null for no ceiling.  Derived from
	 * [cubismLevel] so UI text can never drift from the gating level.
	 *
	 * @return String? The version text, or null when this target has no Cubism ceiling.
	 */
	fun cubismLevelText(): String? {
		val level = cubismLevel ?: return null

		return "${level / 10}.${level % 10}"
	}

	/**
	 * The features this target restricts, in [RuntimeFeature] declaration (version-tier) order -
	 * the "unsupported list" the Document > Runtime section shows.  Always derived from [supports],
	 * never a hardcoded per-target list.
	 *
	 * @return List The restricted features; empty when nothing is restricted.
	 */
	fun restrictedFeatures(): List<RuntimeFeature> = RuntimeFeature.entries.filterNot { feature -> supports(feature) }
}

/**
 * A version-gated authoring feature, ordered by ascending Cubism version tier so
 * [RuntimeTarget.restrictedFeatures] lists oldest tiers first.
 *
 * Tiers come from the official Cubism Editor's "Model target version selection" dialog and are
 * cross-cited to docs/format/MOC3.md.  Informational entries have no model representation or
 * authoring surface and gate no controls.  Part-typed composite masks
 * ([PartComposite.maskedByParts]) are omitted because they decompose to drawable ids at export.
 */
enum class RuntimeFeature {
	/**
	 * The bilinear (quad) warp interpolation mode, [Deformer.Warp.isQuadTransform].  Official
	 * dialog: "New warp deformer method - SDK3.3/Cubism3.3 or later".  (MOC3 §5.6 WARP_MODE s101,
	 * absent = triangle split.)
	 */
	WarpQuadTransform,

	/** Inverted clipping, [Drawable.invertMask] / [PartComposite.invertMask].  Official dialog: "Reversed Mask - SDK4.0+".  (MOC3 §5.5 constant-flag bit 3.) */
	ReversedMask,

	/** Blend shapes on art meshes and warp deformers.  Official dialog: "Blend Shape - SDK4.2+ (Form of ArtMesh and Warp Deformer)".  (MOC3 §5.6 blend-shape sections 115-136.) */
	MeshWarpBlendShapes,

	/** Blend-shape parameters ([ParameterKind.BLEND_SHAPE]) - same 4.2 tier as the forms they drive.  (MOC3 §5.5 Parameter.Types s114.) */
	BlendShapeParameters,

	/** The multiply tint on drawables, deformers, and composites.  Official dialog: "Multiply Color - SDK4.2+".  (MOC3 color tables s105-113.) */
	MultiplyColor,

	/** The screen tint on drawables, deformers, and composites.  Official dialog: "Screen Color - SDK4.2+".  (MOC3 color tables s105-113.) */
	ScreenColor,

	/**
	 * Blend shapes beyond meshes and warps - parts, rotation deformers, glue, and the scalar
	 * channels.  Official dialog: "Blend Shape - SDK5.0+ (Part, ArtMesh, Warp Deformer, Rotation
	 * Deformer, Glue)".  Only the rotation-deformer slice is modeled in [PuppetModel] today.
	 */
	ExtendedBlendShapes,

	/** Motion-sync (the motionsync3.json sidecar family).  Official dialog: "Motion-sync - SDK5.0+".  Informational only - not modeled. */
	MotionSync,

	/**
	 * The Cubism 5.3 blend-mode family: the 15 non-legacy color modes ([BlendMode.isLegacy] false)
	 * and the [AlphaBlendMode] list.  Official dialog: "Blend mode - SDK5.3+".  (MOC3 §5.6 s153/s157
	 * packed blend.)
	 */
	ExtendedBlendModes,

	/** Offscreen drawing - [PartGroupMode.Isolated] plus [PartComposite].  Official dialog: "Offscreen drawing - SDK5.3+".  (MOC3 §5.6 sections 152-163.) */
	PartComposite,

	/** Vector-line art paths.  Official dialog: "ArtPath - SDK(N/A)/Latest Cubism only".  Informational only - CMO3 round-trip payload, not modeled. */
	ArtPath,

	/**
	 * A vertex weighted to three or more deformers, its drawable's parent counted ([SkinBinding]).  Not in the official
	 * dialog, since no Cubism version has it: a file holds a vertex weighted to two deformers as two welded copies, one
	 * in each deformer's mesh.  (CMO3 §3 Skinning Chains.)
	 */
	UnlimitedVertexWeights,
}