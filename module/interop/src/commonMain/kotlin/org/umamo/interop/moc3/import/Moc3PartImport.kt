package org.umamo.interop.moc3.import

import org.umamo.format.moc3.moc.ConstantFlag
import org.umamo.format.moc3.model.BlendShapeTarget
import org.umamo.interop.alphaBlendOfPacked
import org.umamo.interop.colorBlendOfPacked
import org.umamo.runtime.keyform.asChannelTrack
import org.umamo.runtime.keyform.channelGridsOf
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.DEFAULT_DRAW_ORDER
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartForm
import org.umamo.runtime.model.PartGroupMode
import org.umamo.format.moc3.model.Part as MocPart

/**
 * Imported runtime parts and the org tree's top-level children.
 *
 * @property List<Part>     records      The runtime parts in file order.
 * @property List<OrgChild> rootChildren The org tree's top level in panel order.
 */
internal class Moc3ImportedParts(
	val records: List<Part>,
	val rootChildren: List<OrgChild>,
)

/**
 * Imports the parts list and the org tree's root children.
 *
 * Runs after [importRenderRoot] because MOC3 does not store interleaved panel order; children are
 * sorted using the panel indices reconstructed from the render tree.
 *
 * @param Moc3ImportContext    context              The import's derived state.
 * @param Map<DrawableId, Int> panelIndexByDrawable Reconstructed panel index per drawable.
 * @return Moc3ImportedParts The parts (file order) and root children (panel order).
 */
internal fun importParts(
	context: Moc3ImportContext,
	panelIndexByDrawable: Map<DrawableId, Int>,
): Moc3ImportedParts {
	val mocDocument = context.mocDocument
	val partIds = context.partIds
	val drawableIdsByFileIndex = context.drawableIdsByFileIndex
	val partCount = mocDocument.parts.size
	val drawOrderGroupPartIndices = drawOrderGroupPartIndices(context)

	// Re-parent out-of-range parents and members of any parent cycle to the root so every part and
	// drawable stays reachable from childrenOf(-1).
	val rangedParentIndices =
		IntArray(partCount) { partIndex ->
			val parentIndex = mocDocument.parts[partIndex].parentPartIndex
			if (parentIndex in 0 until partCount && parentIndex != partIndex) parentIndex else -1
		}

	/**
	 * Tells whether a part's parent chain ends at the root instead of looping.
	 *
	 * @param Int startIndex The part's file index.
	 * @return Boolean False when the chain is a cycle.
	 */
	fun reachesRoot(startIndex: Int): Boolean {
		var currentIndex = rangedParentIndices[startIndex]
		var steps = 0

		while (currentIndex != -1) {
			if (steps > partCount) {
				return false
			}

			steps++
			currentIndex = rangedParentIndices[currentIndex]
		}

		return true
	}

	val normalizedParentIndices =
		IntArray(partCount) { partIndex ->
			if (reachesRoot(partIndex)) rangedParentIndices[partIndex] else -1
		}

	val childPartIndices = HashMap<Int, MutableList<Int>>()
	val childDrawableIndices = HashMap<Int, MutableList<Int>>()
	mocDocument.parts.forEachIndexed { partIndex, _ ->
		childPartIndices.getOrPut(normalizedParentIndices[partIndex], ::mutableListOf).add(partIndex)
	}
	mocDocument.artMeshes.forEachIndexed { drawableIndex, artMesh ->
		val parentIndex = if (artMesh.parentPartIndex in 0 until partCount) artMesh.parentPartIndex else -1
		childDrawableIndices.getOrPut(parentIndex, ::mutableListOf).add(drawableIndex)
	}

	// Memoized minimum descendant panel index; seeded before recursing to guard against cycles.
	val partPanelIndexCache = HashMap<Int, Int>()

	/**
	 * Returns a part's parts-panel position, the smallest panel index among the drawables anywhere
	 * under it.
	 *
	 * @param Int partIndex The part's file index.
	 * @return Int The panel index, or `Int.MAX_VALUE` when no drawable under the part has one.
	 */
	fun partPanelIndex(partIndex: Int): Int {
		partPanelIndexCache[partIndex]?.let { cachedIndex ->
			return cachedIndex
		}
		partPanelIndexCache[partIndex] = Int.MAX_VALUE
		var minimumIndex = Int.MAX_VALUE

		for (drawableIndex in childDrawableIndices[partIndex].orEmpty()) {
			val panelIndex = panelIndexByDrawable[drawableIdsByFileIndex[drawableIndex]] ?: Int.MAX_VALUE

			if (panelIndex < minimumIndex) {
				minimumIndex = panelIndex
			}
		}

		for (childPartIndex in childPartIndices[partIndex].orEmpty()) {
			val panelIndex = partPanelIndex(childPartIndex)

			if (panelIndex < minimumIndex) {
				minimumIndex = panelIndex
			}
		}

		partPanelIndexCache[partIndex] = minimumIndex

		return minimumIndex
	}

	/**
	 * Lists a part's direct children, sub-parts and drawables together, in parts-panel order.
	 *
	 * Children with a panel index sort by it; a sub-part without one is placed by the part table.
	 *
	 * @param Int parentIndex The parent part's file index, or -1 for the root.
	 * @return List<OrgChild> The children, in panel order.
	 */
	fun childrenOf(parentIndex: Int): List<OrgChild> {
		data class ChildEntry(val child: OrgChild, val panelIndex: Int, val partIndex: Int?)

		// MOC3 §5.6 s9: sub-part table order serves as fallback order for unranked sub-parts.
		val siblingPartIndices = childPartIndices[parentIndex].orEmpty()
		val rankedEntries = ArrayList<ChildEntry>()
		val unrankedDrawables = ArrayList<OrgChild>()

		for (childPartIndex in siblingPartIndices) {
			val panelIndex = partPanelIndex(childPartIndex)

			if (panelIndex != Int.MAX_VALUE) {
				rankedEntries.add(ChildEntry(OrgChild.Part(partIds[childPartIndex]), panelIndex, childPartIndex))
			}
		}

		for (drawableIndex in childDrawableIndices[parentIndex].orEmpty()) {
			val drawableId = drawableIdsByFileIndex[drawableIndex]
			val panelIndex = panelIndexByDrawable[drawableId]

			if (panelIndex != null) {
				rankedEntries.add(ChildEntry(OrgChild.Drawable(drawableId), panelIndex, null))
			} else {
				unrankedDrawables.add(OrgChild.Drawable(drawableId))
			}
		}

		// Anchor each contiguous run of unranked sibling parts to its neighboring ranked sibling part.
		val runBeforePart = HashMap<Int, List<OrgChild>>()
		val runAfterPart = HashMap<Int, List<OrgChild>>()
		val unanchoredParts = ArrayList<OrgChild>()
		var position = 0

		while (position < siblingPartIndices.size) {
			if (partPanelIndex(siblingPartIndices[position]) != Int.MAX_VALUE) {
				position++

				continue
			}

			val runStart = position

			while (position < siblingPartIndices.size && partPanelIndex(siblingPartIndices[position]) == Int.MAX_VALUE) {
				position++
			}

			val run = siblingPartIndices.subList(runStart, position).map { childPartIndex -> OrgChild.Part(partIds[childPartIndex]) }
			val nextPartIndex = siblingPartIndices.getOrNull(position)
			val previousPartIndex = siblingPartIndices.getOrNull(runStart - 1)

			when {
				nextPartIndex != null -> runBeforePart[nextPartIndex] = run
				previousPartIndex != null -> runAfterPart[previousPartIndex] = run
				else -> unanchoredParts.addAll(run)
			}
		}

		val ordered = ArrayList<OrgChild>()

		for (entry in rankedEntries.sortedBy { entry -> entry.panelIndex }) {
			entry.partIndex?.let { partIndex -> runBeforePart[partIndex]?.let(ordered::addAll) }
			ordered.add(entry.child)
			entry.partIndex?.let { partIndex -> runAfterPart[partIndex]?.let(ordered::addAll) }
		}

		ordered.addAll(unanchoredParts)
		ordered.addAll(unrankedDrawables)

		return ordered
	}

	val parts =
		mocDocument.parts.mapIndexed { partIndex, source ->
			// MOC3 records composite data only for offscreen (Isolated) parts.
			val offscreenComposite = partCompositeOf(context, source, partIndex)
			val partChannels = partChannelsOf(context, source, partIndex)
			Part(
				id = partIds[partIndex],
				// cdi3: DisplayPart.name is the display label; fall back to the id.
				name = context.partNameById[source.id] ?: source.id,
				children = childrenOf(partIndex),
				// MOC3 §5.6 s7/s8 carry visibility; sketch and lock are editor-only and default to shown/unlocked.
				isVisible = source.isVisible,
				isSketch = false,
				isSelectable = true,
				// An owned offscreen takes precedence over draw-order-group membership.
				groupMode =
					when {
						offscreenComposite != null -> PartGroupMode.Isolated
						partIndex in drawOrderGroupPartIndices -> PartGroupMode.Grouped
						else -> PartGroupMode.PassThrough
					},
				drawOrder = partStaticDrawOrder(context, source),
				channelGrids = partChannels,
				composite = offscreenComposite ?: PartComposite(),
				// MOC3 v5+ §5.6: a part-target blend record, whose only channel is the draw order.
				blendShapes = partBlendShapesOfBound(context, source, partIndex, partChannels),
			)
		}

	return Moc3ImportedParts(parts, childrenOf(-1))
}

/**
 * The static (default-pose) draw order of a moc part - the sort key of its render-order slot.
 *
 * @param Moc3ImportContext context The import's derived state.
 * @param MocPart           source  The moc part.
 * @return Int The quantized draw order (Cubism default 500 when the part carries no keyforms).
 */
internal fun partStaticDrawOrder(
	context: Moc3ImportContext,
	source: MocPart,
): Int {
	// MOC3: PART_KEYFORM_BINDING 0 means static for parts (a single draw-order value), unlike
	// meshes/deformers where 0 is a real binding.
	val binding = if (source.keyformBindingIndex > 0) context.bindingOf(source.keyformBindingIndex) else null
	val defaultCell = defaultCellIndexOf(context, binding)
	val drawOrder =
		source.drawOrderKeyforms.getOrElse(defaultCell) {
			source.drawOrderKeyforms.firstOrNull() ?: DEFAULT_DRAW_ORDER.toFloat()
		}

	return (drawOrder + 0.001f).toInt()
}

/**
 * Returns the compositing settings of a moc part, or null when it owns no offscreen.
 *
 * Looks up the offscreen by [partIndex] because part ids are not guaranteed unique.
 *
 * @param Moc3ImportContext context   The import's derived state.
 * @param MocPart           source    The moc part.
 * @param Int               partIndex The part's file index.
 * @return PartComposite? The runtime compositing settings, or null.
 */
internal fun partCompositeOf(
	context: Moc3ImportContext,
	source: MocPart,
	partIndex: Int,
): PartComposite? {
	val offscreen = context.offscreenByPartIndex[partIndex] ?: return null
	// The first keyform doubles as the static fallback (a static part stores exactly one row).
	val staticKeyform = offscreen.keyforms.firstOrNull()

	return PartComposite(
		// MOC3 v6 §5.6 s157: packed colorMode | (alphaMode shl 8).
		blendMode = colorBlendOfPacked(offscreen.blendMode),
		alphaBlendMode = alphaBlendOfPacked(offscreen.blendMode),
		// MOC3 §5.6: offscreen mask sources are drawable file indices (the MASK_INDEX_DATA prefix).
		maskedBy =
			offscreen.maskIndices.toList()
				.mapNotNull { maskIndex -> context.drawableIdsByFileIndex.getOrNull(maskIndex) },
		// MOC3 v6 §5.6 s156 bit 3: invert clipping mask (same bit position as the drawable flag).
		invertMask = offscreen.constantFlags and ConstantFlag.IS_INVERTED_MASK != 0,
		opacity = staticKeyform?.opacity ?: 1f,
		multiplyColor = colorRgbOf(staticKeyform?.multiplyColor) ?: ColorRgb.MultiplyIdentity,
		screenColor = colorRgbOf(staticKeyform?.screenColor) ?: ColorRgb.ScreenIdentity,
	)
}

/**
 * Returns the keyform tracks of a moc part, or [ChannelGrids.Empty] when static.
 *
 * Merges an isolated part's offscreen opacity and color channels on the same grid
 * (MOC3 §5.6: sum of owner grid sizes == CountInfo 36).
 *
 * @param Moc3ImportContext context   The import's derived state.
 * @param MocPart           source    The moc part.
 * @param Int               partIndex The part's file index.
 * @return ChannelGrids The part's per-channel tracks.
 */
internal fun partChannelsOf(
	context: Moc3ImportContext,
	source: MocPart,
	partIndex: Int,
): ChannelGrids {
	if (source.keyformBindingIndex <= 0) {
		return ChannelGrids.Empty
	}

	val offscreenKeyforms = context.offscreenByPartIndex[partIndex]?.keyforms
	val bundled =
		gridOf(context, context.bindingOf(source.keyformBindingIndex)) { gridIndex ->
			source.drawOrderKeyforms.getOrNull(gridIndex)?.let { drawOrder ->
				val offscreenKeyform = offscreenKeyforms?.getOrNull(gridIndex)
				PartForm(
					drawOrder = drawOrder,
					opacity = offscreenKeyform?.opacity ?: 1f,
					multiplyColor = colorRgbOf(offscreenKeyform?.multiplyColor) ?: ColorRgb.MultiplyIdentity,
					screenColor = colorRgbOf(offscreenKeyform?.screenColor) ?: ColorRgb.ScreenIdentity,
				)
			}
		} ?: return ChannelGrids.Empty

	// Fan out the bundled grid into per-channel tracks sharing its axes.
	return channelGridsOf(
		FormChannel.DRAW_ORDER to bundled.asChannelTrack { form -> ChannelValue.Scalar(form.drawOrder) },
		FormChannel.OPACITY to bundled.asChannelTrack { form -> ChannelValue.Scalar(form.opacity) },
		FormChannel.MULTIPLY_COLOR to bundled.asChannelTrack { form -> ChannelValue.Color(form.multiplyColor) },
		FormChannel.SCREEN_COLOR to bundled.asChannelTrack { form -> ChannelValue.Color(form.screenColor) },
	)
}

/**
 * Looks up and maps the blend-shape records for the part at [partIndex].
 *
 * Uses [partIndex] rather than the part id because part ids are not guaranteed unique.
 *
 * @param Moc3ImportContext context      The import's derived state.
 * @param MocPart           source       The moc part.
 * @param Int               partIndex    The part's file index.
 * @param ChannelGrids      channelGrids The part's tracks.
 * @return List<BlendShapeBinding<PartForm>> The runtime bindings, empty when none exist.
 */
private fun partBlendShapesOfBound(
	context: Moc3ImportContext,
	source: MocPart,
	partIndex: Int,
	channelGrids: ChannelGrids,
): List<BlendShapeBinding<PartForm>> {
	val records = context.blendRecordsByTarget[BlendShapeTarget.PART to partIndex].orEmpty()

	if (records.isEmpty()) {
		return emptyList()
	}

	return partBlendShapesOf(context, partStaticDrawOrder(context, source).toFloat(), channelGrids, records)
}

/**
 * The part file indices the render-order tree names as "Group by Draw Order" groups.
 *
 * @param Moc3ImportContext context The import's derived state.
 * @return Set<Int> The grouped parts' file indices.
 */
private fun drawOrderGroupPartIndices(context: Moc3ImportContext): Set<Int> =
	buildSet {
		// MOC3 §5.6 render-order groups (group 0 = root): kind-1 children are "Group by Draw Order" parts.
		for (group in context.mocDocument.renderOrderGroups) {
			for (child in group.children) {
				if (child.kind == 1) {
					add(child.index)
				}
			}
		}
	}