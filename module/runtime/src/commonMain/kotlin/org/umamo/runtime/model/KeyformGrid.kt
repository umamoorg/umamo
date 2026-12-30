package org.umamo.runtime.model

/**
 * One axis of a keyform grid, holding the parameter it keys on and the key values along it (the parameter
 * values where keyforms exist, e.g. `[-1, 0, 1]`).
 */
class KeyformAxis(
	val parameterId: ParameterId,
	val keys: FloatArray,
)

/**
 * A single keyform cell pairing its N-D [coordinate] (key index per axis, in [KeyformGrid.axes] order) with
 * the deformation [form] captured at that parameter combination.
 */
class KeyformCell<TForm>(
	val coordinate: IntArray,
	val form: TForm,
)

/**
 * The keyform grid for one controllable entity (drawable / deformer): the [axes] (one parameter each)
 * and the keyed [cells].  `cells.size == Π(axis key counts)` - the "interpolation" count the editor
 * reports.  Cells are tagged with their coordinate rather than stored row-major, so the evaluator
 * can build whatever lookup the deformation math needs.
 */
class KeyformGrid<TForm>(
	val axes: List<KeyformAxis>,
	val cells: List<KeyformCell<TForm>>,
) {
	/**
	 * Per-axis strides for folding a coordinate into a linear cell index.  Axis 0 varies fastest
	 * (stride 1), matching WeightedCell and GPU delta-texture column indexing.
	 *
	 * @return IntArray One stride per axis, in axis order.
	 */
	fun strides(): IntArray {
		val strides = IntArray(axes.size)
		var stride = 1

		for (axisIndex in axes.indices) {
			strides[axisIndex] = stride
			stride *= axes[axisIndex].keys.size
		}

		return strides
	}

	/**
	 * Folds a per-axis key-index [coordinate] into this grid's linear cell index.
	 *
	 * A coordinate shorter than the axis list contributes only the axes it covers, matching the
	 * defensive handling of a malformed imported cell.
	 *
	 * @param IntArray coordinate The key index per axis, in axis order.
	 * @return Int The stride-folded linear index.
	 */
	fun linearIndexOf(coordinate: IntArray): Int {
		val strides = strides()
		var linearIndex = 0
		val axisCount = minOf(coordinate.size, strides.size)

		for (axisIndex in 0 until axisCount) {
			linearIndex += coordinate[axisIndex] * strides[axisIndex]
		}

		return linearIndex
	}

	/**
	 * Cells indexed by their stride-folded linear index, lazily cached.
	 *
	 * Uses PUBLICATION mode so the render thread never takes a lock on first read.
	 */
	val cellsByLinearIndex: Map<Int, KeyformCell<TForm>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
		val byIndex = HashMap<Int, KeyformCell<TForm>>(cells.size)

		for (cell in cells) {
			byIndex[linearIndexOf(cell.coordinate)] = cell
		}

		byIndex
	}
}

/**
 * A drawable keyform holding per-vertex position deltas (interleaved x,y) relative to the mesh's keyform-space
 * base (DrawableMesh.localPositions; `p = base + Σ wᵢ·Δᵢ`, stored as deltas to match the GPU
 * vertex-shader morph), plus the animatable scalars that ride on the same keyform.  [drawOrder] (Cubism
 * default 500) is the primary render-order sort key; [opacity] (0..1) scales the drawable's alpha;
 * [multiplyColor] / [screenColor] tint the drawable per the Cubism per-art-mesh color (CMO3
 * `CArtMeshForm.multiplyColor`/`screenColor`, MOC3 color-table rows 108-113), left at their identities
 * on pre-5.3 sources.  All blend with the same multilinear weights as the positions.
 */
class MeshForm(
	val positionDeltas: FloatArray,
	// Defaults match Cubism (drawOrder 500, opaque, identity tints); importers set them explicitly.
	val drawOrder: Float = DEFAULT_DRAW_ORDER.toFloat(),
	val opacity: Float = 1f,
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
)

/**
 * A part keyform holding the animatable per-cell channels of a part on the part's own keyform grid.
 * [drawOrder] positions a grouped part's stacking slot (Cubism `CPartForm.drawOrder`); the
 * remaining channels are the layer composite's keyformed state ([opacity], [multiplyColor],
 * [screenColor] - CMO3 `CPartForm.opacity`/`multiplyColor`/`screenColor`, MOC3 §5.6 section 161 +
 * the color-table offscreen prefix rows), meaningful only when the part's group mode is Isolated
 * and left at their identities otherwise.
 */
class PartForm(
	val drawOrder: Float,
	val opacity: Float = 1f,
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
)

/**
 * A warp-deformer keyform holding absolute FFD control-point positions (interleaved x, y) plus cascading
 * render channels.  Warp sources carry no separate rest lattice, so forms are stored absolute.
 *
 * [opacity], [multiplyColor], and [screenColor] cascade down the deformer chain onto every
 * drawable underneath (see `DeformerCascade`).  (CMO3 `ACDeformerForm.opacity`/`multiplyColor`/
 * `screenColor`; MOC3 `WarpKeyform`.)
 */
class WarpForm(
	val controlPoints: FloatArray,
	val opacity: Float = 1f,
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
)

/**
 * A rotation-deformer keyform holding the absolute pivot transform captured at this grid cell, plus the
 * same cascading render channels a [WarpForm] carries.
 */
class RotationForm(
	val originX: Float,
	val originY: Float,
	val angle: Float,
	val scale: Float,
	/** Reflection flags (the Umamo C++ Runtime snaps these per grid cell into the affine's flipX/flipY). */
	val flipX: Boolean,
	val flipY: Boolean,
	val opacity: Float = 1f,
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
)