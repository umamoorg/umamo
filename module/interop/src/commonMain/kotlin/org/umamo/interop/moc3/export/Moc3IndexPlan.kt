package org.umamo.interop.moc3.export

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/**
 * Resolves the file order and list index of every exported object once.
 *
 * A `.moc3` addresses parts, deformers, drawables, and render-order children by list position, so
 * every lowering reads indices from here.  Parts and deformers are emitted parent-before-child
 * because the runtime evaluates deformers in a single forward pass.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
class Moc3IndexPlan private constructor(
	val parts: List<Part>,
	val deformers: List<Deformer>,
	val drawables: List<Drawable>,
	val parameters: List<Parameter>,
	private val partIndexById: Map<PartId, Int>,
	private val deformerIndexById: Map<DeformerId, Int>,
	private val drawableIndexById: Map<DrawableId, Int>,
	private val parameterIndexById: Map<ParameterId, Int>,
) {
	/**
	 * The file index of [id], or -1 when it names nothing (the moc's own "absent" encoding).
	 *
	 * @param PartId? id The part, or null.
	 * @return Int The file index, or -1.
	 */
	fun partIndex(id: PartId?): Int = id?.let { partIndexById[it] } ?: -1

	/**
	 * The file index of [id], or -1 when it names nothing.
	 *
	 * @param DeformerId? id The deformer, or null.
	 * @return Int The file index, or -1.
	 */
	fun deformerIndex(id: DeformerId?): Int = id?.let { deformerIndexById[it] } ?: -1

	/**
	 * The file index of [id], or -1 when it names nothing.
	 *
	 * @param DrawableId? id The drawable, or null.
	 * @return Int The file index, or -1.
	 */
	fun drawableIndex(id: DrawableId?): Int = id?.let { drawableIndexById[it] } ?: -1

	/**
	 * The file index of [id], or -1 when it names nothing.
	 *
	 * @param ParameterId? id The parameter, or null.
	 * @return Int The file index, or -1.
	 */
	fun parameterIndex(id: ParameterId?): Int = id?.let { parameterIndexById[it] } ?: -1

	companion object {
		/**
		 * Resolves the file order of every object list in [puppet].
		 *
		 * @param PuppetModel puppet              The rig to export.
		 * @param List        exportableDrawables The drawables that will actually be written.
		 * @param Set         exportableParts     The parts that will actually be written.
		 * @return Moc3IndexPlan The resolved plan.
		 */
		fun of(
			puppet: PuppetModel,
			exportableDrawables: List<Drawable> = puppet.drawables,
			exportableParts: Set<PartId> = puppet.parts.mapTo(HashSet()) { part -> part.id },
		): Moc3IndexPlan {
			// Same reason the drawable list is filtered: a part the export omits must not hold an index,
			// or every part after it - and every drawable's owning-part reference - names the wrong one.
			val orderedParts = partsParentFirst(puppet).filter { part -> part.id in exportableParts }
			val orderedDeformers = deformersParentFirst(puppet.deformers)

			return Moc3IndexPlan(
				parts = orderedParts,
				deformers = orderedDeformers,
				// Keep runtime order for drawables and parameters (no intra-list dependencies).  Only
				// exported drawables are indexed so omitted items do not shift later references or masks.
				drawables = exportableDrawables,
				parameters = puppet.parameters,
				partIndexById = orderedParts.withIndex().associate { (index, part) -> part.id to index },
				deformerIndexById =
					orderedDeformers.withIndex().associate { (index, deformer) -> deformer.id to index },
				drawableIndexById =
					exportableDrawables.withIndex().associate { (index, drawable) -> drawable.id to index },
				parameterIndexById =
					puppet.parameters.withIndex().associate { (index, parameter) -> parameter.id to index },
			)
		}

		/**
		 * Parts in org-tree pre-order so every parent precedes its children.  Orphaned parts not
		 * reachable from the tree are appended so none are dropped.
		 *
		 * @param PuppetModel puppet The rig.
		 * @return List<Part> The parts in file order.
		 */
		private fun partsParentFirst(puppet: PuppetModel): List<Part> {
			val partById = puppet.parts.associateBy { part -> part.id }
			val ordered = ArrayList<Part>(puppet.parts.size)
			val visited = HashSet<PartId>()

			/**
			 * Appends the parts in a child list and under them, depth first, each once.
			 *
			 * @param List<OrgChild> children The child list to walk.
			 */
			fun walk(children: List<OrgChild>) {
				for (child in children) {
					if (child !is OrgChild.Part) {
						continue
					}

					val part = partById[child.id] ?: continue

					// The guard also breaks a malformed cycle rather than recursing forever.
					if (!visited.add(part.id)) {
						continue
					}

					ordered.add(part)
					walk(part.children)
				}
			}
			walk(puppet.rootChildren)

			for (part in puppet.parts) {
				if (visited.add(part.id)) {
					ordered.add(part)
				}
			}

			return ordered
		}

		/**
		 * The deformers ordered so a parent always precedes its children.
		 *
		 * A stable depth-first emit rather than a general topological sort: it preserves the input's
		 * relative order among siblings, which keeps the output stable across runs and keeps a
		 * round-tripped file close to its source instead of arbitrarily permuted.
		 *
		 * @param List deformers The rig's deformers.
		 * @return List<Deformer> The deformers in file order.
		 */
		private fun deformersParentFirst(deformers: List<Deformer>): List<Deformer> {
			val byId = deformers.associateBy { deformer -> deformer.id }
			val childrenByParent = deformers.groupBy { deformer -> deformer.parent }
			val ordered = ArrayList<Deformer>(deformers.size)
			val visited = HashSet<DeformerId>()

			/**
			 * Appends a deformer and then its children, depth first, each once.
			 *
			 * @param Deformer deformer The deformer to visit.
			 */
			fun walk(deformer: Deformer) {
				if (!visited.add(deformer.id)) {
					return
				}

				ordered.add(deformer)
				childrenByParent[deformer.id]?.forEach(::walk)
			}

			// Roots are deformers with no parent, plus any whose parent id does not resolve - an
			// unresolvable parent is treated as root exactly as the import treats it.
			for (deformer in deformers) {
				if (deformer.parent == null || byId[deformer.parent] == null) {
					walk(deformer)
				}
			}

			// Anything still unvisited sits in a parent cycle; emit it so nothing is dropped.
			for (deformer in deformers) {
				walk(deformer)
			}

			return ordered
		}
	}
}