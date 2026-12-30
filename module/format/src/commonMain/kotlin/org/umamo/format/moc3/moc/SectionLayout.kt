package org.umamo.format.moc3.moc

/** Element width of a section's array. */
public enum class ElementType(public val size: Int) {
	/** unsigned 8-bit (flag bytes). */
	U8(1),

	/** signed 16-bit (glue vertex indices). */
	I16(2),

	/** signed 32-bit. */
	I32(4),

	/** unsigned 32-bit (CountInfo). */
	U32(4),

	/** unsigned 64-bit (the per-object runtime slots, zero on disk). */
	U64(8),

	/** IEEE-754 32-bit float. */
	F32(4),

	/** fixed 64-byte NUL-terminated ID record. */
	ID(64),
}

/**
 * How a section's element count is determined.
 *
 * Per-object arrays are sized by a CountInfo count; "table" arrays (keyform values, key
 * positions, glue pairs, …) have no single count field and are read across the whole section
 * slice (the runtime indexes them via base/offset tables, not a length).  Reading the full slice
 * is lossless - trailing zero padding becomes trailing zero elements that the semantic layer
 * never dereferences.
 */
public enum class Sizing {
	PER_PART,
	PER_DEFORMER,
	PER_WARP,
	PER_ROTATION,
	PER_DRAWABLE,
	PER_PARAMETER,
	PER_GLUE,
	PER_RENDER_ORDER_GROUP,
	PER_RENDER_ORDER_CHILD,
	PER_OFFSCREEN,
	PER_BLENDSHAPE_WARP,
	PER_BLENDSHAPE_MESH,
	PER_BLENDSHAPE_ROTATION,
	PER_BLENDSHAPE_PART,
	PER_BLENDSHAPE_GLUE,

	// One entry per keyform of the object kind; sized by CountInfo 6-9 and 36 respectively.
	PER_PART_FORM,
	PER_WARP_FORM,
	PER_ROTATION_FORM,
	PER_ARTMESH_FORM,
	PER_OFFSCREEN_FORM,

	/** Read across the whole section slice (a table indexed elsewhere). */
	TABLE,
}

/**
 * Registry of every `.moc3` section: element type, sizing rule, and section-table index per version.
 *
 * `indexByVersion[version-1]` gives the slot (`-1` when absent).  `SectionRegistryTest` verifies
 * that every slot in every version has a unique entry and that indices never move once introduced.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §section map</a>
 */
public enum class Section(
	public val element: ElementType,
	public val sizing: Sizing,
	private vararg val indexByVersion: Int, // [v1,v2,v3,v4,v5,v6]; -1 = absent
) {
	// --- global ---

	/** The object-count array itself (section 0); every `PER_*` sizing rule reads its fields. */
	COUNT_INFO(ElementType.U32, Sizing.TABLE, 0, 0, 0, 0, 0, 0),

	/** Canvas `f32[6]`: pixels-per-unit, origin x/y, width, height, and a trailing zero. */
	CANVAS(ElementType.F32, Sizing.TABLE, 1, 1, 1, 1, 1, 1),

	// --- deformers (unified list) ---

	/**
	 * Per-deformer 8-byte runtime slot, the block's leading field.  Zero in every corpus file (the
	 * runtime fills it after the memory-cast), so it carries no authored data - it is modeled only so
	 * a bake sizes it to the deformer count instead of carrying a stale array from the source file.
	 * Every object block opens with the same slot: parts 2, art meshes 29, parameters 49, glues 89,
	 * offscreens 154.  All are corpus-verified all-zero (UnmodeledSectionIdentityProbeTest).
	 */
	DEFORMER_RUNTIME_SLOT(ElementType.U64, Sizing.PER_DEFORMER, 10, 10, 10, 10, 10, 10),

	/** Per-deformer authored id (e.g. "Warp349", "B_LEG_01"), unique within the model. */
	DEFORMER_ID(ElementType.ID, Sizing.PER_DEFORMER, 11, 11, 11, 11, 11, 11),

	/**
	 * Per-deformer keyform-binding index, in unified deformer order.  Duplicates the per-type
	 * [WARP_KEYFORM_BINDING] / [ROTATION_KEYFORM_BINDING] value for the same deformer (corpus-verified
	 * identical); both are written because the runtime addresses each by a different path.
	 */
	DEFORMER_KEYFORM_BINDING(ElementType.I32, Sizing.PER_DEFORMER, 12, 12, 12, 12, 12, 12),

	/**
	 * Per-deformer visibility flag (`0`/`1`), the editor's eye toggle.  The only deformer flag that
	 * ever deviates from 1 on the corpus.  See [DEFORMER_IS_ENABLED] for the pairing caveat.
	 */
	DEFORMER_IS_VISIBLE(ElementType.I32, Sizing.PER_DEFORMER, 13, 13, 13, 13, 13, 13),

	/**
	 * Per-deformer second flag, `1` on every deformer in the corpus.  The split from
	 * [DEFORMER_IS_VISIBLE] mirrors the art-mesh pair (37/38), though Azxiana (the only corpus
	 * file with a deformer flag deviation) has no CMO3 twin to prove it directly.
	 */
	DEFORMER_IS_ENABLED(ElementType.I32, Sizing.PER_DEFORMER, 14, 14, 14, 14, 14, 14),

	/** Per-deformer owning part (the organizational tree), -1 at the root. */
	DEFORMER_PARENT_PART(ElementType.I32, Sizing.PER_DEFORMER, 15, 15, 15, 15, 15, 15),
	DEFORMER_PARENT(ElementType.I32, Sizing.PER_DEFORMER, 16, 16, 16, 16, 16, 16),
	DEFORMER_TYPE(ElementType.I32, Sizing.PER_DEFORMER, 17, 17, 17, 17, 17, 17),

	/** Per-deformer 0-based index within its type group (warps vs rotations), in deformer-list order. */
	DEFORMER_LOCAL_INDEX(ElementType.I32, Sizing.PER_DEFORMER, 18, 18, 18, 18, 18, 18),

	// --- warp deformers ---
	WARP_KEYFORM_BINDING(ElementType.I32, Sizing.PER_WARP, 19, 19, 19, 19, 19, 19),
	WARP_KEYFORM_BASE(ElementType.I32, Sizing.PER_WARP, 20, 20, 20, 20, 20, 20),

	/** Per-warp keyform count (its binding's grid size); the run length starting at [WARP_KEYFORM_BASE]. */
	WARP_KEYFORM_COUNT(ElementType.I32, Sizing.PER_WARP, 21, 21, 21, 21, 21, 21),

	/** Per-warp control-point count `(rows+1)·(columns+1)` (the runtime validates it against rows/cols). */
	WARP_CONTROL_POINT_COUNT(ElementType.I32, Sizing.PER_WARP, 22, 22, 22, 22, 22, 22),
	WARP_ROWS(ElementType.I32, Sizing.PER_WARP, 23, 23, 23, 23, 23, 23),
	WARP_COLUMNS(ElementType.I32, Sizing.PER_WARP, 24, 24, 24, 24, 24, 24),

	/**
	 * Warp interpolation mode (0 = triangle split, non-zero = bilinear quad).  Gated at MOC3 v2
	 * (slot 101 appears in v2's 102-slot table); unverified on a v2 sample because the corpus has
	 * no v2 file.
	 */
	WARP_MODE(ElementType.I32, Sizing.PER_WARP, -1, 101, 101, 101, 101, 101),
	WARP_COLOR_BASE(ElementType.I32, Sizing.PER_WARP, -1, -1, -1, 105, 105, 105),
	WARP_OPACITY(ElementType.F32, Sizing.TABLE, 59, 59, 59, 59, 59, 59),

	/** Keyform → packed-position offset table for warps/rotations (distinct from art meshes' [KEYFORM_POSITION_INDEX]). */
	WARP_KEYFORM_INDEX(ElementType.I32, Sizing.TABLE, 60, 60, 60, 60, 60, 60),

	/**
	 * Per-warp-keyform multiply and screen color row refs (moc 5+), each `colorBase[warp] + gridIndex`.
	 * Bit-identical on every corpus sample, like the offscreen rows (162/163).
	 */
	WARP_FORM_MULTIPLY_ROW(ElementType.I32, Sizing.PER_WARP_FORM, -1, -1, -1, -1, 137, 137),
	WARP_FORM_SCREEN_ROW(ElementType.I32, Sizing.PER_WARP_FORM, -1, -1, -1, -1, 138, 138),

	// --- rotation deformers ---
	ROTATION_KEYFORM_BINDING(ElementType.I32, Sizing.PER_ROTATION, 25, 25, 25, 25, 25, 25),
	ROTATION_KEYFORM_BASE(ElementType.I32, Sizing.PER_ROTATION, 26, 26, 26, 26, 26, 26),

	/** Per-rotation keyform count (its binding's grid size). */
	ROTATION_KEYFORM_COUNT(ElementType.I32, Sizing.PER_ROTATION, 27, 27, 27, 27, 27, 27),

	/** Per-rotation-keyform color row refs (moc 5+); see [WARP_FORM_MULTIPLY_ROW]. */
	ROTATION_FORM_MULTIPLY_ROW(ElementType.I32, Sizing.PER_ROTATION_FORM, -1, -1, -1, -1, 139, 139),
	ROTATION_FORM_SCREEN_ROW(ElementType.I32, Sizing.PER_ROTATION_FORM, -1, -1, -1, -1, 140, 140),
	ROTATION_COLOR_BASE(ElementType.I32, Sizing.PER_ROTATION, -1, -1, -1, 106, 106, 106),
	ROTATION_BASE_ANGLE(ElementType.F32, Sizing.PER_ROTATION, 28, 28, 28, 28, 28, 28),
	ROTATION_OPACITY(ElementType.F32, Sizing.TABLE, 61, 61, 61, 61, 61, 61),
	ROTATION_ANGLE(ElementType.F32, Sizing.TABLE, 62, 62, 62, 62, 62, 62),
	ROTATION_ORIGIN_X(ElementType.F32, Sizing.TABLE, 63, 63, 63, 63, 63, 63),
	ROTATION_ORIGIN_Y(ElementType.F32, Sizing.TABLE, 64, 64, 64, 64, 64, 64),
	ROTATION_SCALE(ElementType.F32, Sizing.TABLE, 65, 65, 65, 65, 65, 65),
	ROTATION_REFLECT_X(ElementType.I32, Sizing.TABLE, 66, 66, 66, 66, 66, 66),
	ROTATION_REFLECT_Y(ElementType.I32, Sizing.TABLE, 67, 67, 67, 67, 67, 67),

	// --- art meshes ---

	/**
	 * The art-mesh block's four leading 8-byte runtime slots (all-zero on disk, like every other
	 * object block's).  Lina's research marks these header and unknown A, B, and C.
	 */
	ARTMESH_RUNTIME_SLOT(ElementType.U64, Sizing.PER_DRAWABLE, 29, 29, 29, 29, 29, 29),
	ARTMESH_RUNTIME_SLOT_A(ElementType.U64, Sizing.PER_DRAWABLE, 30, 30, 30, 30, 30, 30),
	ARTMESH_RUNTIME_SLOT_B(ElementType.U64, Sizing.PER_DRAWABLE, 31, 31, 31, 31, 31, 31),
	ARTMESH_RUNTIME_SLOT_C(ElementType.U64, Sizing.PER_DRAWABLE, 32, 32, 32, 32, 32, 32),

	/** Per-drawable authored id, e.g. "ArtMesh42" or "D_HAIR_BACK_00". */
	ARTMESH_ID(ElementType.ID, Sizing.PER_DRAWABLE, 33, 33, 33, 33, 33, 33),

	/**
	 * Per-drawable visibility flag (`0`/`1`), the editor's eye toggle (confirmed against the CMO3
	 * twin of miku_verycursed).  See [ARTMESH_IS_ENABLED] for the pairing.
	 */
	ARTMESH_IS_VISIBLE(ElementType.I32, Sizing.PER_DRAWABLE, 37, 37, 37, 37, 37, 37),

	/**
	 * Per-drawable second flag, `1` on every drawable of every corpus sample - so whatever it means, it
	 * is not the visibility toggle ([ARTMESH_IS_VISIBLE] is).  Lina's research indicates that this is
	 * the visibility flag, but probing indicates that it is not.
	 */
	ARTMESH_IS_ENABLED(ElementType.I32, Sizing.PER_DRAWABLE, 38, 38, 38, 38, 38, 38),

	/** Per-drawable owning part (the organizational tree), -1 at the root. */
	ARTMESH_PARENT_PART(ElementType.I32, Sizing.PER_DRAWABLE, 39, 39, 39, 39, 39, 39),

	/** Per-drawable texture (atlas page) index. */
	ARTMESH_TEXTURE(ElementType.I32, Sizing.PER_DRAWABLE, 41, 41, 41, 41, 41, 41),

	/**
	 * Per-drawable render-config bitmask (one byte per drawable): legacy 2-bit blend mode,
	 * double-sided bit, and invert-mask bit; see [ConstantFlag].
	 */
	ARTMESH_CONSTANT_FLAGS(ElementType.U8, Sizing.PER_DRAWABLE, 42, 42, 42, 42, 42, 42),
	ARTMESH_VERTEX_COUNT(ElementType.I32, Sizing.PER_DRAWABLE, 43, 43, 43, 43, 43, 43),

	/** Per-drawable start into the UV float table (section 78): the prefix sum of 2 x vertex count. */
	ARTMESH_UV_START(ElementType.I32, Sizing.PER_DRAWABLE, 44, 44, 44, 44, 44, 44),
	ARTMESH_INDEX_COUNT(ElementType.I32, Sizing.PER_DRAWABLE, 46, 46, 46, 46, 46, 46),
	ARTMESH_MASK_COUNT(ElementType.I32, Sizing.PER_DRAWABLE, 48, 48, 48, 48, 48, 48),

	/** Per-drawable start into the triangle-index table (section 79): the prefix sum of index count. */
	ARTMESH_INDEX_START(ElementType.I32, Sizing.PER_DRAWABLE, 45, 45, 45, 45, 45, 45),

	/**
	 * Per-drawable start into the mask-index table (section 80): prefix sum of mask count, based
	 * after the offscreen mask prefix.
	 */
	ARTMESH_MASK_START(ElementType.I32, Sizing.PER_DRAWABLE, 47, 47, 47, 47, 47, 47),

	/** Per-art-mesh-keyform color row refs (moc 5+); see [WARP_FORM_MULTIPLY_ROW]. */
	ARTMESH_FORM_MULTIPLY_ROW(ElementType.I32, Sizing.PER_ARTMESH_FORM, -1, -1, -1, -1, 141, 141),
	ARTMESH_FORM_SCREEN_ROW(ElementType.I32, Sizing.PER_ARTMESH_FORM, -1, -1, -1, -1, 142, 142),

	// --- art-mesh deformation refs ---
	ARTMESH_KEYFORM_BINDING(ElementType.I32, Sizing.PER_DRAWABLE, 34, 34, 34, 34, 34, 34),
	ARTMESH_KEYFORM_BASE(ElementType.I32, Sizing.PER_DRAWABLE, 35, 35, 35, 35, 35, 35),

	/** Per-drawable keyform count (its keyform-binding grid size). */
	ARTMESH_KEYFORM_COUNT(ElementType.I32, Sizing.PER_DRAWABLE, 36, 36, 36, 36, 36, 36),
	ARTMESH_COLOR_BASE(ElementType.I32, Sizing.PER_DRAWABLE, -1, -1, -1, 107, 107, 107),
	ARTMESH_PARENT_DEFORMER(ElementType.I32, Sizing.PER_DRAWABLE, 40, 40, 40, 40, 40, 40),
	ARTMESH_OPACITY(ElementType.F32, Sizing.TABLE, 68, 68, 68, 68, 68, 68),
	ARTMESH_DRAW_ORDER(ElementType.F32, Sizing.TABLE, 69, 69, 69, 69, 69, 69),

	/**
	 * Per-drawable packed extended blend, colorMode | (alphaMode shl 8) - the 5.3 blend surface
	 * (color 0-17, alpha 0-4, same encoding as [OFFSCREEN_BLEND_MODE]).  0 = legacy blend, which
	 * stays in the constant-flags 2-bit field.  MOC3 v6 §5.6 s153; pinned by the PartClipping bake
	 * (authored Screen/Out drawable stored 522 = 10 or (2 shl 8)).
	 */
	ARTMESH_EXTENDED_BLEND(ElementType.I32, Sizing.PER_DRAWABLE, -1, -1, -1, -1, -1, 153),

	// --- shared static geometry tables ---

	/** All drawables' UVs, concatenated as interleaved `u,v`; each indexes in at [ARTMESH_UV_START]. */
	ARTMESH_UV_DATA(ElementType.F32, Sizing.TABLE, 78, 78, 78, 78, 78, 78),

	/** All drawables' triangle indices (`u16`), concatenated; each starts at [ARTMESH_INDEX_START]. */
	ARTMESH_INDEX_DATA(ElementType.I16, Sizing.TABLE, 79, 79, 79, 79, 79, 79),

	/**
	 * Clipping mask references.  Offscreen masks form the prefix of this table and drawable masks
	 * follow, so [ARTMESH_MASK_START] starts after the offscreen block.
	 */
	MASK_INDEX_DATA(ElementType.I32, Sizing.TABLE, 80, 80, 80, 80, 80, 80),

	// --- shared keyform value tables ---
	KEYFORM_POSITION_INDEX(ElementType.I32, Sizing.TABLE, 70, 70, 70, 70, 70, 70),
	KEYFORM_POSITION_VALUES(ElementType.F32, Sizing.TABLE, 71, 71, 71, 71, 71, 71),

	// --- parameters ---

	/** The parameter block's leading 8-byte runtime slot; all-zero on disk, sized only. */
	PARAM_RUNTIME_SLOT(ElementType.U64, Sizing.PER_PARAMETER, 49, 49, 49, 49, 49, 49),

	/** Per-parameter authored id, e.g. "ParamAngleX" - a format-level identifier, never localized. */
	PARAM_ID(ElementType.ID, Sizing.PER_PARAMETER, 50, 50, 50, 50, 50, 50),

	// NB: the file stores MAX before MIN.
	PARAM_MAX(ElementType.F32, Sizing.PER_PARAMETER, 51, 51, 51, 51, 51, 51),
	PARAM_MIN(ElementType.F32, Sizing.PER_PARAMETER, 52, 52, 52, 52, 52, 52),
	PARAM_DEFAULT(ElementType.F32, Sizing.PER_PARAMETER, 53, 53, 53, 53, 53, 53),

	/** Per-parameter repeat flag: true wraps the value into `[min, max)` instead of clamping. */
	PARAM_REPEAT(ElementType.I32, Sizing.PER_PARAMETER, 54, 54, 54, 54, 54, 54),

	/**
	 * Per-parameter snap type.  The constant `3` on every parameter of every corpus sample, v1 through
	 * v6, so it needs no model field - a writer emits 3.
	 */
	PARAM_SNAP_TYPE(ElementType.I32, Sizing.PER_PARAMETER, 55, 55, 55, 55, 55, 55),

	/**
	 * Per-parameter start into the binding-set pool: prefix sum of [PARAMETER_BINDING_COUNT] over
	 * parameters that have bindings.  Unbound parameters store `-1` for normal and `0` for
	 * blend-shape (`Parameter.Types`, section 114).
	 */
	PARAM_BINDING_START(ElementType.I32, Sizing.PER_PARAMETER, 56, 56, 56, 56, 56, 56),

	/** Per-parameter second 8-byte runtime slot (moc 4+); all-zero on disk, sized only. */
	PARAM_RUNTIME_SLOT_A(ElementType.U64, Sizing.PER_PARAMETER, -1, -1, -1, 102, 102, 102),

	/**
	 * Per-parameter start into the key-position table (moc 4+): prefix sum of [PARAM_KEY_COUNT],
	 * based at the end of the preceding key region.
	 */
	PARAM_KEY_START(ElementType.I32, Sizing.PER_PARAMETER, -1, -1, -1, 103, 103, 103),

	/** Per-parameter key count, the run length starting at [PARAM_KEY_START] (moc 4+). */
	PARAM_KEY_COUNT(ElementType.I32, Sizing.PER_PARAMETER, -1, -1, -1, 104, 104, 104),

	/** Per-parameter kind (normal vs blend shape); see [ParameterType].  Absent before moc 4. */
	PARAM_TYPE(ElementType.I32, Sizing.PER_PARAMETER, -1, -1, -1, 114, 114, 114),

	// --- keyform-binding grid ---
	PARAMETER_BINDING_COUNT(ElementType.I32, Sizing.PER_PARAMETER, 57, 57, 57, 57, 57, 57),
	BINDING_KEY_OFFSET(ElementType.I32, Sizing.TABLE, 75, 75, 75, 75, 75, 75),
	BINDING_KEY_COUNT(ElementType.I32, Sizing.TABLE, 76, 76, 76, 76, 76, 76),
	KEYFORM_BINDING_SLOT(ElementType.I32, Sizing.TABLE, 72, 72, 72, 72, 72, 72),
	KEYFORM_BINDING_START(ElementType.I32, Sizing.TABLE, 73, 73, 73, 73, 73, 73),
	KEYFORM_BINDING_COUNT(ElementType.I32, Sizing.TABLE, 74, 74, 74, 74, 74, 74),
	KEY_POSITIONS(ElementType.F32, Sizing.TABLE, 77, 77, 77, 77, 77, 77),

	// --- parts ---

	/** The part block's leading 8-byte runtime slot; all-zero on disk, sized only. */
	PART_RUNTIME_SLOT(ElementType.U64, Sizing.PER_PART, 2, 2, 2, 2, 2, 2),

	/** Per-part authored id, e.g. "PartHead". */
	PART_ID(ElementType.ID, Sizing.PER_PART, 3, 3, 3, 3, 3, 3),
	PART_KEYFORM_BINDING(ElementType.I32, Sizing.PER_PART, 4, 4, 4, 4, 4, 4),
	PART_KEYFORM_BASE(ElementType.I32, Sizing.PER_PART, 5, 5, 5, 5, 5, 5),

	/** Per-part keyform count (its binding's grid size). */
	PART_KEYFORM_COUNT(ElementType.I32, Sizing.PER_PART, 6, 6, 6, 6, 6, 6),

	/**
	 * The part's two visibility flags (art meshes and deformers).  Both are `1` on every corpus
	 * sample, so which is which is unpinned; a writer sets both from the part's single visibility.
	 */
	PART_VISIBLE_ARTMESHES(ElementType.I32, Sizing.PER_PART, 7, 7, 7, 7, 7, 7),
	PART_VISIBLE_DEFORMERS(ElementType.I32, Sizing.PER_PART, 8, 8, 8, 8, 8, 8),

	/** Per-part parent in the organizational tree, -1 at the root. */
	PART_PARENT(ElementType.I32, Sizing.PER_PART, 9, 9, 9, 9, 9, 9),
	PART_DRAW_ORDER(ElementType.F32, Sizing.TABLE, 58, 58, 58, 58, 58, 58),

	// --- color channel tables (v4+) ---
	COLOR_MULTIPLY_R(ElementType.F32, Sizing.TABLE, -1, -1, -1, 108, 108, 108),
	COLOR_MULTIPLY_G(ElementType.F32, Sizing.TABLE, -1, -1, -1, 109, 109, 109),
	COLOR_MULTIPLY_B(ElementType.F32, Sizing.TABLE, -1, -1, -1, 110, 110, 110),
	COLOR_SCREEN_R(ElementType.F32, Sizing.TABLE, -1, -1, -1, 111, 111, 111),
	COLOR_SCREEN_G(ElementType.F32, Sizing.TABLE, -1, -1, -1, 112, 112, 112),
	COLOR_SCREEN_B(ElementType.F32, Sizing.TABLE, -1, -1, -1, 113, 113, 113),

	// --- render-order group tree ---
	RENDER_ORDER_CHILD_COUNT(ElementType.I32, Sizing.PER_RENDER_ORDER_GROUP, 82, 82, 82, 82, 82, 82),

	/** Per-group total render-index count (recursive: drawables + offscreen slots + sub-group totals). */
	RENDER_ORDER_GROUP_RENDER_COUNT(ElementType.I32, Sizing.PER_RENDER_ORDER_GROUP, 83, 83, 83, 83, 83, 83),

	/** Per-group maximum child draw order over every keyform (a drawable's, or a sub-group part's). */
	RENDER_ORDER_GROUP_MAX_DRAW_ORDER(ElementType.I32, Sizing.PER_RENDER_ORDER_GROUP, 84, 84, 84, 84, 84, 84),

	/** Per-group minimum child draw order over every keyform. */
	RENDER_ORDER_GROUP_MIN_DRAW_ORDER(ElementType.I32, Sizing.PER_RENDER_ORDER_GROUP, 85, 85, 85, 85, 85, 85),
	RENDER_ORDER_CHILD_KIND(ElementType.I32, Sizing.TABLE, 86, 86, 86, 86, 86, 86),
	RENDER_ORDER_CHILD_INDEX(ElementType.I32, Sizing.TABLE, 87, 87, 87, 87, 87, 87),
	RENDER_ORDER_GROUP_INDEX(ElementType.I32, Sizing.TABLE, 88, 88, 88, 88, 88, 88),

	/** Per-group start into the child tables (86/87/88): the prefix sum of [RENDER_ORDER_CHILD_COUNT]. */
	RENDER_ORDER_CHILD_START(ElementType.I32, Sizing.PER_RENDER_ORDER_GROUP, 81, 81, 81, 81, 81, 81),

	// --- glue ---

	/** The glue block's leading 8-byte runtime slot; all-zero on disk, sized only. */
	GLUE_RUNTIME_SLOT(ElementType.U64, Sizing.PER_GLUE, 89, 89, 89, 89, 89, 89),

	/** Per-glue authored id: "Glue__ArtMesh48__ArtMesh49" for a glue placed by hand, "Glue_0_1_" between two segments of a skinning chain. */
	GLUE_ID(ElementType.ID, Sizing.PER_GLUE, 90, 90, 90, 90, 90, 90),
	GLUE_KEYFORM_BINDING(ElementType.I32, Sizing.PER_GLUE, 91, 91, 91, 91, 91, 91),
	GLUE_KEY_OFFSET(ElementType.I32, Sizing.PER_GLUE, 92, 92, 92, 92, 92, 92),
	GLUE_KEY_COUNT(ElementType.I32, Sizing.PER_GLUE, 93, 93, 93, 93, 93, 93),
	GLUE_MESH_A(ElementType.I32, Sizing.PER_GLUE, 94, 94, 94, 94, 94, 94),
	GLUE_MESH_B(ElementType.I32, Sizing.PER_GLUE, 95, 95, 95, 95, 95, 95),
	GLUE_VERTEX_START(ElementType.I32, Sizing.PER_GLUE, 96, 96, 96, 96, 96, 96),
	GLUE_VERTEX_COUNT(ElementType.I32, Sizing.PER_GLUE, 97, 97, 97, 97, 97, 97),
	GLUE_WEIGHTS(ElementType.F32, Sizing.TABLE, 98, 98, 98, 98, 98, 98),
	GLUE_VERTEX_INDICES(ElementType.I16, Sizing.TABLE, 99, 99, 99, 99, 99, 99),
	GLUE_INTENSITIES(ElementType.F32, Sizing.TABLE, 100, 100, 100, 100, 100, 100),

	// --- blend shapes (moc 4+ positions / 5+ scalar fields) ---
	BLENDSHAPE_WARP_OBJECT(ElementType.I32, Sizing.PER_BLENDSHAPE_WARP, -1, -1, -1, 125, 125, 125),
	BLENDSHAPE_WARP_RECORD_START(ElementType.I32, Sizing.PER_BLENDSHAPE_WARP, -1, -1, -1, 126, 126, 126),
	BLENDSHAPE_WARP_RECORD_COUNT(ElementType.I32, Sizing.PER_BLENDSHAPE_WARP, -1, -1, -1, 127, 127, 127),
	BLENDSHAPE_MESH_OBJECT(ElementType.I32, Sizing.PER_BLENDSHAPE_MESH, -1, -1, -1, 128, 128, 128),
	BLENDSHAPE_MESH_RECORD_START(ElementType.I32, Sizing.PER_BLENDSHAPE_MESH, -1, -1, -1, 129, 129, 129),
	BLENDSHAPE_MESH_RECORD_COUNT(ElementType.I32, Sizing.PER_BLENDSHAPE_MESH, -1, -1, -1, 130, 130, 130),

	// v6 index is 146 (same as v5); the Umamo C++ Runtime's kSrcLayout maps it to the degenerate/empty slot 143.
	BLENDSHAPE_ROTATION_OBJECT(ElementType.I32, Sizing.PER_BLENDSHAPE_ROTATION, -1, -1, -1, -1, 146, 146),
	BLENDSHAPE_ROTATION_RECORD_START(ElementType.I32, Sizing.PER_BLENDSHAPE_ROTATION, -1, -1, -1, -1, 147, 147),
	BLENDSHAPE_ROTATION_RECORD_COUNT(ElementType.I32, Sizing.PER_BLENDSHAPE_ROTATION, -1, -1, -1, -1, 148, 148),
	BLENDSHAPE_RECORD_BINDING(ElementType.I32, Sizing.TABLE, -1, -1, -1, 120, 120, 120),
	BLENDSHAPE_RECORD_BASE(ElementType.I32, Sizing.TABLE, -1, -1, -1, 121, 121, 121),
	BLENDSHAPE_RECORD_SUBSTART(ElementType.I32, Sizing.TABLE, -1, -1, -1, 123, 123, 123),
	BLENDSHAPE_RECORD_CORNER_COUNT(ElementType.I32, Sizing.TABLE, -1, -1, -1, 124, 124, 124),

	// MOC3 v4+ §5.6: redundant per-record copy of the record's binding key count (corpus-confirmed
	// against Model A/Model B/Model C including v6 - see MorphTargetJoinProbeTest).
	BLENDSHAPE_RECORD_KEY_COUNT(ElementType.I32, Sizing.TABLE, -1, -1, -1, 122, 122, 122),

	// MOC3 v4+ §5.6: blend-weight limit sub-binding tables.  SUBSTART/CORNER_COUNT index into
	// SUB_INDEX, which references a deduplicated pool of end-clamped piecewise-linear curves
	// (SUB_PARAMETER, SUB_KEYS, SUB_WEIGHT_VALUES).  The record's weight multiplier is the minimum
	// over its refs.  v6 indices are assumed identical to v5 (no v6 constraint sample yet).
	BLENDSHAPE_SUB_INDEX(ElementType.I32, Sizing.TABLE, -1, -1, -1, 131, 131, 131),
	BLENDSHAPE_SUB_PARAMETER(ElementType.I32, Sizing.TABLE, -1, -1, -1, 132, 132, 132),
	BLENDSHAPE_SUB_KEY_OFFSET(ElementType.I32, Sizing.TABLE, -1, -1, -1, 133, 133, 133),
	BLENDSHAPE_SUB_KEY_COUNT(ElementType.I32, Sizing.TABLE, -1, -1, -1, 134, 134, 134),
	BLENDSHAPE_SUB_KEYS(ElementType.F32, Sizing.TABLE, -1, -1, -1, 135, 135, 135),
	BLENDSHAPE_SUB_WEIGHT_VALUES(ElementType.F32, Sizing.TABLE, -1, -1, -1, 136, 136, 136),

	// MOC3 v5+ §5.6: part blend shapes (Model C carries one). v6 column assumed = v5 (same caveat).
	BLENDSHAPE_PART_OBJECT(ElementType.I32, Sizing.PER_BLENDSHAPE_PART, -1, -1, -1, -1, 143, 143),
	BLENDSHAPE_PART_RECORD_START(ElementType.I32, Sizing.PER_BLENDSHAPE_PART, -1, -1, -1, -1, 144, 144),
	BLENDSHAPE_PART_RECORD_COUNT(ElementType.I32, Sizing.PER_BLENDSHAPE_PART, -1, -1, -1, -1, 145, 145),
	BLENDSHAPE_BINDING_KEY_OFFSET(ElementType.I32, Sizing.TABLE, -1, -1, -1, 117, 117, 117),
	BLENDSHAPE_BINDING_KEY_COUNT(ElementType.I32, Sizing.TABLE, -1, -1, -1, 118, 118, 118),
	BLENDSHAPE_BINDING_NEUTRAL(ElementType.I32, Sizing.TABLE, -1, -1, -1, 119, 119, 119),
	BLENDSHAPE_PARAMETER_BEGIN(ElementType.I32, Sizing.PER_PARAMETER, -1, -1, -1, 115, 115, 115),
	BLENDSHAPE_PARAMETER_COUNT(ElementType.I32, Sizing.PER_PARAMETER, -1, -1, -1, 116, 116, 116),

	/**
	 * MOC3 v5+ §5.6: glue blend shapes (CountInfo 34).  Zero on every corpus sample; modeled so a
	 * bake sizes the sections, but not decoded into the document.
	 */
	BLENDSHAPE_GLUE_OBJECT(ElementType.I32, Sizing.PER_BLENDSHAPE_GLUE, -1, -1, -1, -1, 149, 149),
	BLENDSHAPE_GLUE_RECORD_START(ElementType.I32, Sizing.PER_BLENDSHAPE_GLUE, -1, -1, -1, -1, 150, 150),
	BLENDSHAPE_GLUE_RECORD_COUNT(ElementType.I32, Sizing.PER_BLENDSHAPE_GLUE, -1, -1, -1, -1, 151, 151),

	// --- offscreen rendering (moc 6) ---
	OFFSCREEN_OWNER_PART(ElementType.I32, Sizing.PER_OFFSCREEN, -1, -1, -1, -1, -1, 155),
	OFFSCREEN_CONSTANT_FLAGS(ElementType.U8, Sizing.PER_OFFSCREEN, -1, -1, -1, -1, -1, 156),
	OFFSCREEN_BLEND_MODE(ElementType.I32, Sizing.PER_OFFSCREEN, -1, -1, -1, -1, -1, 157),
	OFFSCREEN_MASK_COUNT(ElementType.I32, Sizing.PER_OFFSCREEN, -1, -1, -1, -1, -1, 159),
	OFFSCREEN_OPACITY(ElementType.F32, Sizing.TABLE, -1, -1, -1, -1, -1, 161),

	/** Per-part index of the offscreen it owns, -1 when none (the inverse of [OFFSCREEN_OWNER_PART]). */
	OFFSCREEN_BY_PART(ElementType.I32, Sizing.PER_PART, -1, -1, -1, -1, -1, 152),

	/**
	 * Per-offscreen cumulative base into the offscreen mask prefix of [MASK_INDEX_DATA] (successive
	 * diffs equal [OFFSCREEN_MASK_COUNT]).
	 */
	OFFSCREEN_MASK_BASE(ElementType.I32, Sizing.PER_OFFSCREEN, -1, -1, -1, -1, -1, 158),

	/**
	 * Offscreen keyform to color-table row maps (multiply / screen).  Offscreen keyforms are the
	 * color tables' prefix rows and ride their owner part's keyform grid (Σ owner grid == CountInfo
	 * 36).  The multiply vs. screen split is assumed from per-object color-base precedent.
	 */
	OFFSCREEN_KEYFORM_MULTIPLY_ROW(ElementType.I32, Sizing.TABLE, -1, -1, -1, -1, -1, 162),
	OFFSCREEN_KEYFORM_SCREEN_ROW(ElementType.I32, Sizing.TABLE, -1, -1, -1, -1, -1, 163),

	/** The offscreen block's 8-byte runtime slot; all-zero on disk, sized only. */
	OFFSCREEN_RUNTIME_SLOT(ElementType.U64, Sizing.PER_OFFSCREEN, -1, -1, -1, -1, -1, 154),

	/**
	 * Per part keyform (CountInfo 6), the offscreen keyform row ([OFFSCREEN_OPACITY]) that form
	 * drives, -1 where the form's part owns no offscreen; the part blend delta rows that follow the
	 * base rows are -1 too.  The runtime drives offscreen evaluation from it.  It matches
	 * [OFFSCREEN_BY_PART] only while every part has one keyform: a multi-keyform part shifts every
	 * later entry (Model A, the editor's v6 bake of Model C).
	 */
	PART_KEYFORM_OFFSCREEN_ROW(ElementType.I32, Sizing.PER_PART_FORM, -1, -1, -1, -1, -1, 160),

	/**
	 * Trailing v6 slots; zero-length in every corpus sample.  Typed as `U8`/`TABLE` so no stride is
	 * asserted while keeping the section map complete.
	 */
	RESERVED_164(ElementType.U8, Sizing.TABLE, -1, -1, -1, -1, -1, 164),
	RESERVED_165(ElementType.U8, Sizing.TABLE, -1, -1, -1, -1, -1, 165),
	RESERVED_166(ElementType.U8, Sizing.TABLE, -1, -1, -1, -1, -1, 166),
	;

	/**
	 * Section-table index of this section for a moc [version], or -1 if absent.
	 *
	 * @param MocVersion version The moc version.
	 * @return Int The section index, or -1.
	 */
	public fun indexIn(version: MocVersion): Int = indexByVersion[version.byteValue - 1]
}