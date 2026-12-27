package org.umamo.ui.viewport

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.WarpLatticeForm

/** The window's live mesh preview; the shell provides one instance, and a standalone overlay has none. */
internal val LocalLiveMeshPreview = staticCompositionLocalOf<LiveMeshPreview?> { null }

/**
 * The rest shapes, lattice points, bone points, and bone envelopes an Edit- or Pose-mode modal transform or a field's
 * scrub is previewing, for a read-only surface outside the gesture's own area that has to follow it (the sidebar's
 * Vertex / Median panel, the bone envelopes the 2D viewport draws, and its cage of a lattice or a bone, which a rest
 * drag moves while the art stays put, and a posed lattice drag moves with the art).
 *
 * The 2D modal transforms push their preview straight to the render service rather than through
 * PuppetRenderSync's preview state, which the UV areas read and which a positions-only drag must not recompose
 * them with every frame.  This is that preview's own, narrower channel.  One slot serves the window: a session
 * latches one mesh operator at a time, so at most one gesture writes it.  The transform that owns the gesture
 * writes each published drive and clears the slot as the gesture ends, so a reader never holds a preview the
 * renderer has dropped.
 */
internal class LiveMeshPreview {
	/** The previewed rest shape per moving mesh, or null while no Edit-mode modal transform has published one. */
	var restByDrawable: Map<DrawableId, MeshRestPositions>? by mutableStateOf(null)

	/**
	 * The previewed world points per moving lattice, interleaved x, y, or null while no Edit- or Pose-mode modal
	 * transform has published one.
	 */
	var latticeWorldByDeformer: Map<DeformerId, FloatArray>? by mutableStateOf(null)

	/**
	 * The previewed pending lattice per moving warp at the pose, in its parent's space before blend shapes, or null
	 * while no Pose-mode lattice drag has published one.  The cage evaluates every posed warp through these, so a
	 * child warp's unmoved points follow a moved parent the way the art does.
	 */
	var latticeFormsByDeformer: Map<DeformerId, WarpLatticeForm>? by mutableStateOf(null)

	/**
	 * The previewed depth per moving lattice, beside [latticeWorldByDeformer], or null while no Edit- or Pose-mode modal
	 * transform has published one.  At the pose the forms carry the same depth; at rest this is the only place a drag's
	 * depth shows before it lands.
	 */
	var latticeDepthByDeformer: Map<DeformerId, LatticeDepth>? by mutableStateOf(null)

	/**
	 * Shows a drive's moved lattices: their world points and depths for the cage, and at the pose the pending forms the
	 * cage evaluates the posed warps through.  An empty map shows none.
	 *
	 * @param Map<DeformerId, FloatArray>      world Each moved lattice's world points.
	 * @param Map<DeformerId, WarpLatticeForm> forms Each moved warp's pending form at the pose; empty at rest.
	 * @param Map<DeformerId, LatticeDepth>    depth Each moved lattice's depth.
	 */
	fun showLattices(world: Map<DeformerId, FloatArray>, forms: Map<DeformerId, WarpLatticeForm>, depth: Map<DeformerId, LatticeDepth>) {
		latticeWorldByDeformer = world.takeIf { moved -> moved.isNotEmpty() }
		latticeFormsByDeformer = forms.takeIf { posed -> posed.isNotEmpty() }
		latticeDepthByDeformer = depth.takeIf { moved -> moved.isNotEmpty() }
	}

	/** Shows no previewed lattice: the cage goes back to what is committed. */
	fun clearLattices() {
		latticeWorldByDeformer = null
		latticeFormsByDeformer = null
		latticeDepthByDeformer = null
	}

	/**
	 * The previewed head, then tail, per moving bone in world space, interleaved x, y, or null while no Edit-mode
	 * drag or scrub has published one.  A bone's rest drag moves its cage alone, so this is the only place its drag
	 * shows before it lands.
	 */
	var boneWorldByDeformer: Map<DeformerId, FloatArray>? by mutableStateOf(null)

	/**
	 * Shows a drive's moved bones as their heads and tails.  An empty map shows none.
	 *
	 * @param Map<DeformerId, FloatArray> world Each moved bone's head, then tail.
	 */
	fun showBones(world: Map<DeformerId, FloatArray>) {
		boneWorldByDeformer = world.takeIf { moved -> moved.isNotEmpty() }
	}

	/** Shows no previewed bone: the cage goes back to what is committed. */
	fun clearBones() {
		boneWorldByDeformer = null
	}

	/**
	 * The envelope sizes per bone whose envelope is being changed, or null while none is.  An envelope moves no art, so
	 * this is the only place a change of one shows before it lands.
	 */
	var envelopeByBone: Map<DeformerId, BoneEnvelope>? by mutableStateOf(null)
}