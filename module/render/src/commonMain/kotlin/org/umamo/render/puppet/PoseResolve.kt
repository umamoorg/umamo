package org.umamo.render.puppet

import org.umamo.render.eval.DeformerWorld
import org.umamo.render.eval.MeshBlendState
import org.umamo.render.eval.PoseDeformInputs
import org.umamo.render.eval.RenderPlanComposite
import org.umamo.render.eval.RenderPlanDrawable
import org.umamo.render.eval.RenderPlanNode
import org.umamo.render.eval.SkinDeformInputs
import org.umamo.render.eval.flattenRenderPlan
import org.umamo.render.eval.paintOrder
import org.umamo.render.eval.renderPlan
import org.umamo.render.glsl.MAX_GLUES
import org.umamo.runtime.eval.WeightedCell
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.RenderGroup

/**
 * One drawable's resolved per-pose deform state - what the backend must hand its shaders to draw it.
 *
 * @property DrawableId        drawableId  The drawable.
 * @property List              corners     The active keyform-grid corners and their blend weights.  Empty for a
 *                                         skinned drawable whose influences carry every vertex, when its own grid gives no corners.
 * @property DeformerWorld     parentWorld The baked parent-deformer transform, or null for a direct mesh.
 * @property Float             opacity     The pose-blended opacity.
 * @property SkinDeformInputs? skin        The same inputs for each influence of the drawable's skin, or null for a
 *                                         drawable with none.
 */
internal class PosedDrawable(
	val drawableId: DrawableId,
	val corners: List<WeightedCell>,
	val parentWorld: DeformerWorld?,
	val opacity: Float,
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
	val blend: MeshBlendState? = null,
	val skin: SkinDeformInputs? = null,
)

/**
 * A pose resolved against what a backend actually has resident.
 *
 * @property Map        posed           Every drawable that produced geometry this pose, in
 *                                      [PoseDeformInputs.drawables] order (includes index-less glue anchors and hidden mask sources).
 * @property List       renderPlan      Drawn drawables in back-to-front order with isolated group
 *                                      boundaries ([RenderPlanComposite]); empty composite subtrees are dropped.
 * @property List       drawOrder       Drawn drawables back-to-front (last = front), equal to the
 *                                      flattened [renderPlan].
 * @property FloatArray glueIntensities Per-glue weld intensity by glue index, length [MAX_GLUES].
 */
internal class ResolvedPose(
	val posed: Map<DrawableId, PosedDrawable>,
	val renderPlan: List<RenderPlanNode>,
	val drawOrder: List<DrawableId>,
	val glueIntensities: FloatArray,
)

/**
 * Resolves a prepared pose against backend residency: which drawables deform, which are drawn and
 * in what order, and each glue's weld intensity.
 *
 * @param PoseDeformInputs inputs          The prepared per-pose inputs.
 * @param Map              renderableById  Resident drawable id to whether it carries triangles (keys are
 *                                         the resident set; an index-less glue anchor is resident and poses without drawing).
 * @param Set              shownIds        The resolved Parts-panel visibility cascade.
 * @param List             baseOrder       The model's flat drawable order, for a group-less model.
 * @param RenderGroup      renderRoot      The draw-order group tree.
 * @param FloatArray       glueIntensities Caller-owned array of length [MAX_GLUES], filled in place.
 * @return ResolvedPose The resolved pose.
 */
internal fun resolvePose(
	inputs: PoseDeformInputs,
	renderableById: Map<DrawableId, Boolean>,
	shownIds: Set<DrawableId>,
	baseOrder: List<DrawableId>,
	renderRoot: RenderGroup,
	glueIntensities: FloatArray,
): ResolvedPose {
	// LinkedHashMap: iteration follows inputs.drawables order, which the backend's per-pose uploads walk.
	val posed = LinkedHashMap<DrawableId, PosedDrawable>(inputs.drawables.size)
	val drawOrderById = HashMap<DrawableId, Float>(inputs.drawables.size)

	for (drawableInputs in inputs.drawables) {
		if (drawableInputs.drawableId !in renderableById) {
			continue // not resident: the backend has nothing to draw it with
		}

		// Hidden at this pose: a grid out of range, or a hidden deformer among those that move the mesh.
		if (!drawableInputs.producesGeometry) {
			continue
		}

		posed[drawableInputs.drawableId] =
			PosedDrawable(
				drawableInputs.drawableId,
				// A skinned drawable whose influences carry every vertex poses with no corners of its own.
				drawableInputs.corners ?: emptyList(),
				drawableInputs.parentWorld,
				drawableInputs.opacity,
				drawableInputs.multiplyColor,
				drawableInputs.screenColor,
				drawableInputs.blend,
				drawableInputs.skin,
			)
		drawOrderById[drawableInputs.drawableId] = drawableInputs.drawOrder
	}

	// Gate weld intensity on both meshes being posed so the shader never reads an uninitialized
	// partner slot in the shared position store.  Index-less anchors count as posed.
	glueIntensities.fill(1f) // slots beyond glues.size stay 1f and are never read by the shader

	for ((glueIndex, glue) in inputs.glues.withIndex()) {
		if (glueIndex >= MAX_GLUES) {
			continue // beyond the shader's glueIntensity[] array: this glue renders unwelded
		}

		val bothPosed = glue.meshA in posed && glue.meshB in posed
		glueIntensities[glueIndex] = if (bothPosed) glue.intensity else 0f
	}

	// Filter the render plan so empty isolated subtrees drop with their composite node, then flatten
	// so drawOrder always agrees with renderPlan.
	val plan =
		if (renderRoot.children.isEmpty()) {
			paintOrder(baseOrder, drawOrderById).map(::RenderPlanDrawable)
		} else {
			renderPlan(renderRoot, drawOrderById, inputs.partDrawOrders)
		}
	val drawnPlan = filterPlan(plan) { it in posed && renderableById[it] == true && it in shownIds }

	return ResolvedPose(posed, drawnPlan, flattenRenderPlan(drawnPlan), glueIntensities)
}

/**
 * Filters a render plan's drawable leaves by [isDrawn], dropping composite nodes whose subtrees are empty.
 *
 * @param List<RenderPlanNode> nodes   The plan nodes.
 * @param Function             isDrawn Whether a drawable is actually drawn this pose.
 * @return List<RenderPlanNode> The filtered plan.
 */
private fun filterPlan(nodes: List<RenderPlanNode>, isDrawn: (DrawableId) -> Boolean): List<RenderPlanNode> =
	nodes.mapNotNull { node ->
		when (node) {
			is RenderPlanDrawable -> {
				node.takeIf { isDrawn(it.id) }
			}

			is RenderPlanComposite -> {
				val children = filterPlan(node.children, isDrawn)

				if (children.isEmpty()) {
					null
				} else {
					RenderPlanComposite(node.partId, node.composite, children)
				}
			}
		}
	}