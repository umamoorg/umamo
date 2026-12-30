package org.umamo.format.moc3

import org.umamo.format.moc3.moc.CanvasInfo
import org.umamo.format.moc3.moc.MocParameter
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.model.ArtMesh
import org.umamo.format.moc3.model.BlendShape
import org.umamo.format.moc3.model.Deformer
import org.umamo.format.moc3.model.Glue
import org.umamo.format.moc3.model.KeyformBinding
import org.umamo.format.moc3.model.Offscreen
import org.umamo.format.moc3.model.Part
import org.umamo.format.moc3.model.RenderOrderGroup

/**
 * Decoded semantic model of a `.moc3`, used for editor reconstruction and baking.
 *
 * Objects reference each other and parameters by list index; look up each object's
 * `keyformBindingIndex` with [keyformBinding].  Per-frame deformation math is outside this model.
 * Sections 149-151 (glue blend shapes) are modeled in `Section` but decode to nothing because no
 * corpus sample carries one.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5</a>
 */
public class MocDocument(
	public val version: MocVersion,
	public val canvas: CanvasInfo?,
	public val parameters: List<MocParameter>,
	private val keyformBindings: Map<Int, KeyformBinding>,
	public val parts: List<Part>,
	public val deformers: List<Deformer>,
	public val artMeshes: List<ArtMesh>,
	public val glues: List<Glue>,
	public val renderOrderGroups: List<RenderOrderGroup>,
	/** Blend-shape records (moc 4+); empty on older versions. */
	public val blendShapes: List<BlendShape> = emptyList(),
	/** Offscreen render targets (moc 6); empty on older versions. */
	public val offscreens: List<Offscreen> = emptyList(),
	/**
	 * Whether a blend-free file's KEY_POSITIONS (section 77) includes the trailing per-parameter
	 * sorted-union key region.  Editor builds differ on this with no header flag distinguishing them;
	 * carried so lowering reproduces section 77 byte-exact.  Blend models always include it.
	 */
	public val keyPositionsHasParameterUnion: Boolean = false,
) {
	/** All resolved keyform bindings referenced by objects, ascending by index. */
	public val bindings: List<KeyformBinding> get() = keyformBindings.values.sortedBy { it.index }

	/**
	 * The keyform binding with the given index, or null if no object references it.
	 *
	 * @param Int index A `keyformBindingIndex` from an object.
	 * @return KeyformBinding? The resolved binding.
	 */
	public fun keyformBinding(index: Int): KeyformBinding? = keyformBindings[index]
}