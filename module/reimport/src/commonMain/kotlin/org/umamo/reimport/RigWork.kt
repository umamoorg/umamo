package org.umamo.reimport

import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel

/*
 * Shared predicate deciding whether a tile's drawables carry no rig work and may be removed during a
 * merge.  Used by the planner, suggestions, and Sources space so all three agree.
 */

/**
 * Whether no drawable over [tileId] carries rig structure.  The mesh does not count, however it was
 * reshaped: a mesh is made again in one step, the merge that removes it says so, and the removal is
 * one undo away.
 *
 * @param AtlasTileId tileId The tile whose drawables are judged.
 * @return Boolean True when removing the tile's drawables would lose no rig work.
 */
fun PuppetModel.tileCarriesNoRigWork(tileId: AtlasTileId): Boolean {
	if (atlas.tileById[tileId] == null) {
		return false
	}

	val over = drawables.filter { drawable -> drawable.atlasTileId == tileId }

	if (over.isEmpty()) {
		return true
	}

	val overIds = over.mapTo(HashSet()) { drawable -> drawable.id }
	val masksAnother = drawables.any { drawable -> drawable.id !in overIds && drawable.maskedBy.any { maskId -> maskId in overIds } }
	val glued = glues.any { glue -> glue.meshA in overIds || glue.meshB in overIds }

	if (masksAnother || glued) {
		return false
	}

	return over.all { drawable ->
		drawable.mesh != null &&
			drawable.parentDeformerId == null &&
			drawable.maskedBy.isEmpty() &&
			drawable.geometryGrid == null &&
			drawable.channelGrids.isEmpty &&
			drawable.blendShapes.isEmpty() &&
			drawable.skin == null &&
			drawable.modifiers.isEmpty()
	}
}