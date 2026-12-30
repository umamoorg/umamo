package org.umamo.runtime.keyform

import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpForm
import org.umamo.runtime.model.WarpLatticeForm

/*
 * Import fan-out: splits a bundled keyform grid (CMO3/MOC3) into a geometry grid and per-channel
 * tracks.  Each track shares the source grid's axes list by reference so corner selection and blend
 * accumulation match the bundled grid bit-for-bit.  Compaction runs separately in ChannelCompaction.
 */

/**
 * This grid reshaped into a channel track with [valueOf], sharing the source axes list by reference.
 *
 * @param Function valueOf Maps one source form to the channel value it carries.
 * @return KeyformGrid The same shape, carrying channel values.
 */
fun <TForm> KeyformGrid<TForm>.asChannelTrack(valueOf: (TForm) -> ChannelValue): KeyformGrid<ChannelValue> =
	KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, valueOf(cell.form)) })

/**
 * This grid re-shaped into a geometry grid, each cell's form mapped through [geometryOf].
 *
 * @param Function geometryOf Maps one source form to its geometry payload.
 * @return KeyformGrid The same shape, carrying geometry forms.
 */
fun <TForm, TGeometry> KeyformGrid<TForm>.asGeometryGrid(geometryOf: (TForm) -> TGeometry): KeyformGrid<TGeometry> =
	KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, geometryOf(cell.form)) })

/**
 * A [ChannelGrids] holding the non-null tracks, or [ChannelGrids.Empty] when all are null.
 *
 * @param Pair tracks The channel-to-track pairs; null tracks are omitted.
 * @return ChannelGrids The tracks, or ChannelGrids.Empty when none survive.
 */
fun channelGridsOf(vararg tracks: Pair<FormChannel, KeyformGrid<ChannelValue>?>): ChannelGrids {
	val present = LinkedHashMap<FormChannel, KeyformGrid<ChannelValue>>(tracks.size)

	for ((channel, grid) in tracks) {
		if (grid != null) {
			present[channel] = grid
		}
	}

	return if (present.isEmpty()) ChannelGrids.Empty else ChannelGrids(present)
}

/**
 * One deformer's bundled keyform grid, split into its geometry grid and its channel tracks.
 *
 * @property KeyformGrid  geometry The lattice / pivot geometry.
 * @property ChannelGrids channels The render (and, for a rotation, reflection) tracks.
 */
class FannedDeformer<TGeometry>(
	val geometry: KeyformGrid<TGeometry>,
	val channels: ChannelGrids,
)

/**
 * Splits a bundled warp grid into lattice geometry and render channels.
 *
 * @return FannedDeformer The lattice grid plus the opacity / multiply / screen tracks.
 */
fun KeyformGrid<WarpForm>.fanOutWarp(): FannedDeformer<WarpLatticeForm> =
	FannedDeformer(
		asGeometryGrid { form -> WarpLatticeForm(form.controlPoints) },
		channelGridsOf(
			FormChannel.OPACITY to asChannelTrack { form -> ChannelValue.Scalar(form.opacity) },
			FormChannel.MULTIPLY_COLOR to asChannelTrack { form -> ChannelValue.Color(form.multiplyColor) },
			FormChannel.SCREEN_COLOR to asChannelTrack { form -> ChannelValue.Color(form.screenColor) },
		),
	)

/**
 * Splits a bundled rotation grid into pivot geometry and render/reflection channels.
 * Reflection flags become FLAG tracks because they snap to the floor cell instead of blending.
 *
 * @return FannedDeformer The pivot grid plus the render and reflection tracks.
 */
fun KeyformGrid<RotationForm>.fanOutRotation(): FannedDeformer<RotationPivotForm> =
	FannedDeformer(
		asGeometryGrid { form -> RotationPivotForm(form.originX, form.originY, form.angle, form.scale) },
		channelGridsOf(
			FormChannel.OPACITY to asChannelTrack { form -> ChannelValue.Scalar(form.opacity) },
			FormChannel.MULTIPLY_COLOR to asChannelTrack { form -> ChannelValue.Color(form.multiplyColor) },
			FormChannel.SCREEN_COLOR to asChannelTrack { form -> ChannelValue.Color(form.screenColor) },
			FormChannel.FLIP_X to asChannelTrack { form -> ChannelValue.Flag(form.flipX) },
			FormChannel.FLIP_Y to asChannelTrack { form -> ChannelValue.Flag(form.flipY) },
		),
	)

/**
 * Splits a bundled art-mesh grid into per-vertex deltas and render channels.
 * Geometry stays separate because the GPU delta texture indexes its cell linear indices directly.
 *
 * @return FannedDeformer The delta grid plus the draw-order / opacity / multiply / screen tracks.
 */
fun KeyformGrid<MeshForm>.fanOutMesh(): FannedDeformer<MeshDeltaForm> =
	FannedDeformer(
		asGeometryGrid { form -> MeshDeltaForm(form.positionDeltas) },
		channelGridsOf(
			FormChannel.DRAW_ORDER to asChannelTrack { form -> ChannelValue.Scalar(form.drawOrder) },
			FormChannel.OPACITY to asChannelTrack { form -> ChannelValue.Scalar(form.opacity) },
			FormChannel.MULTIPLY_COLOR to asChannelTrack { form -> ChannelValue.Color(form.multiplyColor) },
			FormChannel.SCREEN_COLOR to asChannelTrack { form -> ChannelValue.Color(form.screenColor) },
		),
	)