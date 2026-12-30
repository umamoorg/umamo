package org.umamo.format.moc3.moc

/**
 * `.moc3` container constants and CountInfo field indices.  Section-table indices live in [Section].
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §section map</a>
 */
public object Sections {
	/**
	 * Where the data region (and section index 0, CountInfo) begins on a moc <= 5 file; the
	 * header+table region fills [0, this).  A moc 6 file reserves a larger region and starts its data
	 * at 0x16C0 instead, so a reader takes the first section's offset from the table rather than this.
	 * MOC3 §4.
	 */
	public const val DATA_SECTION_BEGIN: Int = 1984 // 0x7C0

	/** Fixed width, in bytes, of every ID record (ASCII, NUL-terminated, zero-padded). */
	public const val ID_STRIDE: Int = 64

	// ---- CountInfo (section 0) u32 indices ----
	public const val CI_PARTS: Int = 0
	public const val CI_DEFORMERS: Int = 1
	public const val CI_WARPS: Int = 2
	public const val CI_ROTATIONS: Int = 3
	public const val CI_DRAWABLES: Int = 4
	public const val CI_PARAMETERS: Int = 5

	// MOC3 §5.1 CountInfo fields 6-9: the flat per-KEYFORM array lengths, one entry per form rather
	// than per object.  Each object indexes its own run through its keyform base (sections 5/20/26/35).
	public const val CI_PART_FORMS: Int = 6
	public const val CI_WARP_FORMS: Int = 7
	public const val CI_ROTATION_FORMS: Int = 8
	public const val CI_ARTMESH_FORMS: Int = 9

	// MOC3 §5.1 CountInfo field 12: stored keyform-binding count (authoritative over object refs;
	// a mesh-less model carries an empty 0-axis binding referenced only by static parts).
	public const val CI_KEYFORM_BINDINGS: Int = 12
	public const val CI_RENDER_ORDER_GROUPS: Int = 18
	public const val CI_RENDER_ORDER_CHILDREN: Int = 19
	public const val CI_GLUES: Int = 20
	public const val CI_BLENDSHAPE_WARPS: Int = 27
	public const val CI_BLENDSHAPE_MESHES: Int = 28

	// MOC3 v4+ §5.6: total blend-shape sub-binding corner refs (Σ section 124) and the
	// deduplicated sub-binding pool size (section 132's real element count).
	public const val CI_BLENDSHAPE_SUB_CORNERS: Int = 29
	public const val CI_BLENDSHAPE_SUB_BINDINGS: Int = 30

	// MOC3 v5+ §5.6: blend-shape part objects.  CountInfo extends past 32 words on v5 (Model C
	// carries CI 32/33); the reader is slice-length-driven.
	public const val CI_BLENDSHAPE_PARTS: Int = 32
	public const val CI_BLENDSHAPE_ROTATIONS: Int = 33

	// MOC3 v5+ §5.6: glue blend-shape objects (sections 149-151).  Zero on every corpus sample; the
	// lowering writes zero here.
	public const val CI_BLENDSHAPE_GLUES: Int = 34

	// MOC3 v6 §5.1 CountInfo field 35: offscreen render targets (sections 152-163).
	public const val CI_OFFSCREENS: Int = 35

	// MOC3 v6 §5.6: total offscreen keyforms (Σ owner-part grid sizes; sizes section 161 and the
	// color tables' offscreen prefix).
	public const val CI_OFFSCREEN_KEYFORMS: Int = 36
}