package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.booleanValue
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.floatValue
import org.umamo.edit.intValue
import org.umamo.edit.mesh.LATTICE_DIVISION_MAX
import org.umamo.edit.structure.WARP_BIRTH_DIVISIONS
import org.umamo.edit.structure.WARP_BIRTH_MARGIN_PERCENT
import org.umamo.edit.structure.WarpCreationParameterKeys
import org.umamo.edit.structure.commitDeformerCreation
import org.umamo.edit.structure.freshDeformerId
import org.umamo.edit.structure.freshDeformerName
import org.umamo.edit.structure.warpCreationParameters
import org.umamo.edit.subtreeTargets
import org.umamo.render.ChildrenRehomed
import org.umamo.render.RehomedChildren
import org.umamo.render.childrenRehomed
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.partByDrawable
import kotlin.math.ceil

/*
 * Add Warp Deformer: a warp wrapped around the selection, born with one keyform, and the selection re-parented
 * under it without moving.  The lattice is the selection's world bounds plus a margin, mapped into the new warp's
 * parent's space, and the wrapped items are kept in place by childrenRehomed - both :render's, which is why this sits
 * in :ui beside the other transform lowerings.
 */

/** The display name and id base a created warp takes, numbered when taken: the name ".001", the id "_001". */
private const val WARP_BASE_NAME = "Warp"

/** How far over a whole cell count an extent may land and still round down to it, against float noise in the inverse. */
private const val DENSITY_ROUNDING_SLACK = 1e-3f

/**
 * How a warp is born.
 *
 * @property Int?        rows          The cells along v, or null for the birth size.
 * @property Int?        columns       The cells along u, or null for the birth size.
 * @property Float       marginPercent The margin around the selection, in percent of its larger side.
 * @property Boolean     quad          Whether it maps bilinearly rather than by triangle split.
 * @property LatticeSize birthSize     The birth size, which a keyed warp it sits under can make finer but never coarser.
 */
internal data class WarpBirth(
	val rows: Int? = null,
	val columns: Int? = null,
	val marginPercent: Float = WARP_BIRTH_MARGIN_PERCENT,
	val quad: Boolean = true,
	val birthSize: LatticeSize = LatticeSize(WARP_BIRTH_DIVISIONS, WARP_BIRTH_DIVISIONS),
)

/**
 * A warp created around a selection, lowered onto the model.
 *
 * @property PuppetModel      model            The model with the warp created and the wrapped items kept in place under it.
 * @property DeformerId       warpId           The new warp.
 * @property List<DrawableId> wrappedDrawables The drawables re-parented under it.
 * @property List<DeformerId> wrappedDeformers The deformers re-parented under it.
 * @property ChildrenRehomed  rehome           How the wrapped items were kept in place, and which could not be.
 * @property LatticeSize      size             The cells the warp was born with.
 */
internal class WarpCreation(
	val model: PuppetModel,
	val warpId: DeformerId,
	val wrappedDrawables: List<DrawableId>,
	val wrappedDeformers: List<DeformerId>,
	val rehome: ChildrenRehomed,
	val size: LatticeSize,
)

/**
 * Lowers Add Warp Deformer onto [model]: a warp around the outermost wrappable items of [targets] ([wrappableTargets])
 * with those items re-parented under it, kept where they rest.  The warp sits under the items' common ancestor and is
 * born with one keyform holding a margin-grown box around everything they carry at rest, mapped into that parent's
 * space.
 *
 * @param PuppetModel                 model   The model.
 * @param Collection<SelectionTarget> targets The selection.
 * @param SelectionTarget?            active  The active item, whose part the warp joins.
 * @param WarpBirth                   birth   How the warp is born.
 * @return WarpCreation? The created warp, or null when nothing wraps or nothing shows at rest.
 */
internal fun warpCreationOf(model: PuppetModel, targets: Collection<SelectionTarget>, active: SelectionTarget?, birth: WarpBirth): WarpCreation? {
	val (drawables, deformers) = wrappableTargets(model, targets)

	if (drawables.isEmpty() && deformers.isEmpty()) {
		return null
	}

	val parentId = commonAncestor(model, drawables.map { drawableId -> model.drawables.first { drawable -> drawable.id == drawableId }.parentDeformerId } + deformers.map { deformerId -> model.deformerById.getValue(deformerId).parent })
	val world = carriedWorldPoints(model, drawables, deformers)

	if (world.isEmpty()) {
		return null
	}

	val parentSpace = parentSpaceAt(model, parentId) ?: return null
	val provisionalRows = (birth.rows ?: birth.birthSize.rows).coerceIn(1, LATTICE_DIVISION_MAX)
	val provisionalColumns = (birth.columns ?: birth.birthSize.columns).coerceIn(1, LATTICE_DIVISION_MAX)
	val provisional = worldPointsIntoParent(parentSpace, boxLattice(world, provisionalRows, provisionalColumns, birth.marginPercent))
	// A warp's control points are where its parent's motion reaches what it carries, so under a warp the pose moves it
	// is born as fine as that warp: fewer points would smooth the motion away.
	val density = keyedWarpOf(model, parentId)?.let { parent -> birthDivisionsUnder(provisional, parent.rows, parent.columns, birth.birthSize) }
	val rows = birth.rows?.coerceIn(1, LATTICE_DIVISION_MAX) ?: density?.rows ?: provisionalRows
	val columns = birth.columns?.coerceIn(1, LATTICE_DIVISION_MAX) ?: density?.columns ?: provisionalColumns
	val latticeLocal =
		if (rows == provisionalRows && columns == provisionalColumns) {
			provisional
		} else {
			worldPointsIntoParent(parentSpace, boxLattice(world, rows, columns, birth.marginPercent))
		}
	val warpId = model.freshDeformerId(WARP_BASE_NAME)
	val warp =
		Deformer.Warp(
			id = warpId,
			name = model.freshDeformerName(WARP_BASE_NAME),
			parent = parentId,
			partId = partOf(model, active) ?: partOf(model, drawables.firstOrNull()?.let { drawableId -> SelectionTarget.Drawable(drawableId) } ?: SelectionTarget.Deformer(deformers.first())),
			rows = rows,
			columns = columns,
			isQuadTransform = birth.quad,
			geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), WarpLatticeForm(latticeLocal)))),
		)
	val rehome = wrappedUnder(model.withDeformerBeforeWrapped(warp, deformers), warpId, drawables, deformers)

	return WarpCreation(rehome.model, warpId, drawables, deformers, rehome, LatticeSize(rows, columns))
}

/**
 * Creates a warp around the session's selection as one undo step ([warpCreationOf]), born as the rigger last set one on
 * the strip, selects it, and registers it on the operation strip in [areaId] so a rerun can rebuild it from the step's
 * base with adjusted birth settings.
 *
 * @param String? areaId The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.createWarpAdjustable(areaId: String?) {
	if (mode.value != EditorMode.Object) {
		return
	}

	val quadAllowed = model.value.runtimeTarget.supports(RuntimeFeature.WarpQuadTransform)
	val lastSet = adjustedRows(AdjustableOperationKind.AddWarp)
	val birth =
		WarpBirth(
			marginPercent = lastSet.floatValue(WarpCreationParameterKeys.MARGIN, WARP_BIRTH_MARGIN_PERCENT),
			quad = quadAllowed && lastSet.booleanValue(WarpCreationParameterKeys.QUAD, true),
			birthSize =
				LatticeSize(
					rows = lastSet.intValue(WarpCreationParameterKeys.ROWS, WARP_BIRTH_DIVISIONS),
					columns = lastSet.intValue(WarpCreationParameterKeys.COLUMNS, WARP_BIRTH_DIVISIONS),
				),
		)
	val chosen = selection.value
	val creation = warpCreationOf(model.value, chosen.targets, chosen.active, birth) ?: return
	val before = model.value

	if (!commitDeformerCreation(DeformerChange.Create(creation.warpId, creation.wrappedDrawables, creation.wrappedDeformers), creation.model, creation.warpId)) {
		return
	}

	reportRehome(before, creation.rehome, "created ${creation.warpId.raw}")
	registerAdjustableOperation(AdjustableOperationKind.AddWarp, model.value, areaId, warpCreationParameters(creation.size.rows, creation.size.columns, birth.marginPercent, if (quadAllowed) birth.quad else null)) { record ->
		val base = record.baseSnapshot.model
		val baseSelection: Selection = record.baseSnapshot.selection
		val rerunBirth =
			WarpBirth(
				rows = record.parameters.intValue(WarpCreationParameterKeys.ROWS, creation.size.rows),
				columns = record.parameters.intValue(WarpCreationParameterKeys.COLUMNS, creation.size.columns),
				marginPercent = record.parameters.floatValue(WarpCreationParameterKeys.MARGIN, birth.marginPercent),
				quad = quadAllowed && record.parameters.booleanValue(WarpCreationParameterKeys.QUAD, birth.quad),
			)
		val rerun = warpCreationOf(base, baseSelection.targets, baseSelection.active, rerunBirth) ?: return@registerAdjustableOperation

		if (amendLastCommit(record, rerun.model)) {
			reportRehome(base, rerun.rehome, "created ${rerun.warpId.raw}")
		}
	}
}

/**
 * Whether the session's selection has anything Add Warp Deformer would wrap, in Object mode.
 *
 * @return Boolean True when a warp can be created.
 */
internal fun EditorSession.canCreateWarp(): Boolean {
	if (mode.value != EditorMode.Object) {
		return false
	}

	val (drawables, deformers) = wrappableTargets(model.value, selection.value.targets)

	return drawables.isNotEmpty() || deformers.isNotEmpty()
}

/**
 * The (rows + 1) x (columns + 1) world points of the box around [world] grown by [marginPercent] of its larger side
 * on every edge, row-major with row 0 on top.
 *
 * @param FloatArray world         The points to wrap, interleaved x, z.
 * @param Int        rows          The cells along v.
 * @param Int        columns       The cells along u.
 * @param Float      marginPercent The margin, in percent of the box's larger side.
 * @return FloatArray The lattice points in world space, interleaved x, z.
 */
private fun boxLattice(world: FloatArray, rows: Int, columns: Int, marginPercent: Float): FloatArray {
	val bounds = WorldBox.of(world)
	// A box with no extent still needs room to hold something; one world unit stands in for its size.
	val larger = maxOf(bounds.maxX - bounds.minX, bounds.maxZ - bounds.minZ).takeIf { size -> size > 0f } ?: 1f
	val margin = larger * marginPercent.coerceAtLeast(0f) / 100f
	val left = bounds.minX - margin
	val top = bounds.maxZ + margin
	val width = bounds.maxX - bounds.minX + margin * 2f
	val height = bounds.maxZ - bounds.minZ + margin * 2f
	val lattice = FloatArray((rows + 1) * (columns + 1) * 2)

	for (row in 0..rows) {
		for (column in 0..columns) {
			val pointIndex = row * (columns + 1) + column
			lattice[pointIndex * 2] = left + width * column / columns
			lattice[pointIndex * 2 + 1] = top - height * row / rows
		}
	}

	return lattice
}

/**
 * The cells a warp is born with under a parent warp of [parentRows] x [parentColumns] cells, so its cells are no larger
 * than the parent's.
 *
 * @param FloatArray  latticeLocal  The new warp's lattice in the parent's normalized space, interleaved.
 * @param Int         parentRows    The parent's cells along v.
 * @param Int         parentColumns The parent's cells along u.
 * @param LatticeSize fewest        The fewest cells it is born with.
 * @return LatticeSize The birth size.
 */
internal fun birthDivisionsUnder(latticeLocal: FloatArray, parentRows: Int, parentColumns: Int, fewest: LatticeSize): LatticeSize {
	var minU = Float.POSITIVE_INFINITY
	var maxU = Float.NEGATIVE_INFINITY
	var minV = Float.POSITIVE_INFINITY
	var maxV = Float.NEGATIVE_INFINITY

	for (pointIndex in 0 until latticeLocal.size / 2) {
		minU = minOf(minU, latticeLocal[pointIndex * 2])
		maxU = maxOf(maxU, latticeLocal[pointIndex * 2])
		minV = minOf(minV, latticeLocal[pointIndex * 2 + 1])
		maxV = maxOf(maxV, latticeLocal[pointIndex * 2 + 1])
	}

	val cellsOver = { extent: Float, cells: Int, atLeast: Int -> ceil(extent * cells - DENSITY_ROUNDING_SLACK).toInt().coerceIn(atLeast, LATTICE_DIVISION_MAX) }

	return LatticeSize(rows = cellsOver(maxV - minV, parentRows, fewest.rows), columns = cellsOver(maxU - minU, parentColumns, fewest.columns))
}

/**
 * The warp [deformerId] names when the pose moves it (a grid axis or a blend shape), else null.
 *
 * @param PuppetModel model      The model.
 * @param DeformerId? deformerId The deformer, or null for the root.
 * @return Deformer.Warp? The keyed warp, or null.
 */
private fun keyedWarpOf(model: PuppetModel, deformerId: DeformerId?): Deformer.Warp? =
	(deformerId?.let { id -> model.deformerById[id] } as? Deformer.Warp)?.takeIf { warp -> warp.geometryGrid?.axes?.isNotEmpty() == true || warp.blendShapes.isNotEmpty() }