package org.umamo.interop.moc3.export

import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.interop.moc3.MocCanvasMapping
import org.umamo.interop.moc3.PointSpace
import org.umamo.interop.moc3.rotationAncestorsById
import org.umamo.interop.moc3.rotationScaleFactor
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/**
 * Immutable state derived from a stripped rig for all MOC3 export lowerings.
 *
 * Mutable outputs (the keyform pool, id allocator, and notice sink) are passed alongside this
 * context to each producer.  [puppet] must already be stripped to [version].
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal class Moc3ExportContext(
	val puppet: PuppetModel,
	val version: MocVersion,
	val eligibility: Moc3ExportEligibility,
	val plan: Moc3IndexPlan,
	options: Moc3ExportOptions = Moc3ExportOptions.Default,
) {
	/** Bake scale written into CanvasInfo and used for all position conversions. */
	val pixelsPerUnit: Float =
		options.pixelsPerUnitOverride?.takeIf { override -> override > 0f }
			?: Moc3Export.mocPixelsPerUnitFor(puppet)

	/**
	 * Mapping between pixel and model space, plus the origin written to CanvasInfo.
	 *
	 * MOC3 §5.3 CanvasInfo uses Y-down canvas orientation, so the world origin's z (up) is negated.
	 */
	val canvas: MocCanvasMapping = MocCanvasMapping(pixelsPerUnit, puppet.worldOriginX, -puppet.worldOriginZ)

	/** Whether the target version carries per-object multiply/screen color tables (Cubism 4.2+). */
	val colorsEnabled: Boolean = version.byteValue >= 4

	/** Whether the target version carries offscreen records (Cubism 5.3+). */
	val offscreensEnabled: Boolean = version.byteValue >= 6

	/** Whether the target version carries the packed extended blend (MOC3 v6 §5.6 s153). */
	val extendedBlendEnabled: Boolean = version.byteValue >= 6

	/** Per rotation deformer, whether a rotation ancestor already applied the px→model factor. */
	private val rotationAncestors: Map<DeformerId, Boolean> = rotationAncestorsById(plan.deformers)

	/** Each drawable's owning part, null when unparented. */
	val partByDrawable: Map<DrawableId, PartId?> get() = eligibility.partByDrawable

	/** The org tree's part→parent link. */
	val partParentById: Map<PartId, PartId> get() = eligibility.partParentById

	/**
	 * Returns the coordinate space a child of [parentId] stores its positions in.
	 *
	 * An unknown parent id normalizes to [PointSpace.ModelRoot], matching import behavior.
	 *
	 * @param DeformerId? parentId The owning object's parent deformer.
	 * @return PointSpace The target point space.
	 */
	fun spaceOfParent(parentId: DeformerId?): PointSpace {
		val index = plan.deformerIndex(parentId)

		return when (plan.deformers.getOrNull(index)) {
			is Deformer.Warp -> PointSpace.WarpLattice
			is Deformer.Rotation -> PointSpace.RotationLocal
			null -> PointSpace.ModelRoot
		}
	}

	/**
	 * Returns the px→model divisor for a rotation deformer's pivot scale.
	 *
	 * @param Deformer.Rotation rotation The rotation deformer.
	 * @return Float The scale factor.
	 */
	fun rotationScaleFactorFor(rotation: Deformer.Rotation): Float =
		rotationScaleFactor(rotationAncestors[rotation.id] ?: false, canvas)
}