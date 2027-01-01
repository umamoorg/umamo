package org.umamo.runtime.model

import org.umamo.runtime.modifier.ObjectModifier

/**
 * Cubism's neutral draw order: the midpoint of the 0-1000 scale a part's slot and an art mesh's stacking
 * both sort on, and what the official editor's Inspector shows for an untouched object.
 *
 * One constant for both, because it is one number in the format - a drawable's order is merely carried as a
 * (keyable, therefore fractional) Float, so the Float sites read it .toFloat() rather than keeping a second
 * copy that can drift.
 */
const val DEFAULT_DRAW_ORDER = 500

/**
 * The whole rig as a concrete, in-memory puppet: what `:runtime` evaluates and the editor renders.
 * A parsed `.cmo3` / `.moc3` maps into this; the deformation core depends only on this model, never
 * on the format's serialization quirks (that mapping lives in `:interop`).
 */
data class PuppetModel(
	val parameters: List<Parameter>,
	val parts: List<Part>,
	val deformers: List<Deformer>,
	val drawables: List<Drawable>,
	/**
	 * The organizational tree's top level: sub-parts and drawables interleaved in parts-panel order, the
	 * same ordered child list as [Part.children].  Single source of truth for top-level structure and
	 * order; [parts] / [drawables] are flat lookup lists.  Draw order derives from this (deriveRenderRoot).
	 */
	val rootChildren: List<OrgChild>,
	/** The organizational tree root (the Parts panel's top), or null if the model is flat. */
	val rootPartId: PartId?,
	/** Glue affecters - seam-weld pairs of drawables' shared vertices after deformation. */
	val glues: List<Glue> = emptyList(),
	/**
	 * The draw-order group tree (Cubism's "Group by Draw Order" hierarchy) used to compute render order.  A
	 * group-less model is one flat [RenderGroup]; empty (the default) means "fall back to the flat base order".
	 */
	val renderRoot: RenderGroup = RenderGroup(null, DEFAULT_DRAW_ORDER, emptyList()),
	/**
	 * LINKED ("combined") parameter pairs - each renders as one 2D pad instead of two sliders.  Empty
	 * (the default) means every parameter is an independent 1D axis.  Both members of a link also remain
	 * in [parameters]; this list only records the X/Y pairing.
	 */
	val parameterLinks: List<ParameterLink> = emptyList(),
	/**
	 * The parameter-panel group tree (Cubism's CParameterGroup organisation): the root group's children
	 * in panel order, each a [ParameterNode.Param] or a (possibly nested) [ParameterNode.Group].  Empty
	 * (the default) means the model has no groups, so the panel renders the flat [parameters] list.  This
	 * is layout only - every leaf id also appears in [parameters], which stays the authoritative axis list.
	 */
	val parameterTree: List<ParameterNode> = emptyList(),
	/**
	 * The document canvas size in world units (canvas px), or 0 when the source carried no canvas.
	 * Drawable rest positions live in canvas space, with the canvas rect spanning [0, canvasWidth] x
	 * [0, canvasHeight] (art may overhang it).
	 */
	val canvasWidth: Float = 0f,
	/** The document canvas height in world units; see [canvasWidth]. */
	val canvasHeight: Float = 0f,
	/**
	 * The world origin in WORLD space (the deform eval's output space, canvas x / negated canvas y, whose
	 * zero is the canvas's top-left corner) - where the viewport's axis lines cross, the anchor for
	 * origin-relative operations (the 2D cursor's snap home, frame grids), and the zero point of every
	 * coordinate the rigger reads or types.  Never shown raw: the helpers in OriginRelativeCoordinates.kt
	 * convert at the display boundary.
	 *
	 * Imported documents put it at the canvas center.  A CMO3 import derives the center rather than reading
	 * CModelInfo.originInPixels, which is (0, 0) in every corpus model; a MOC3 import reads CanvasInfo's
	 * origin.  (0, 0) when the source carried no canvas.
	 *
	 * Axis names follow Blender's axes, which the viewport shows as Blender's Front view: X right, Y into the
	 * screen (depth), and Z up.  Wherever a name says it is world space, its vertical axis is Z (worldOriginZ,
	 * Cursor2d.worldZ, screenToWorldZ, setWorldOrigin(x, z)).  Space-agnostic math keeps x / y - interleaved
	 * [x, y] arrays, MeshBounds, deltas, the camera's center, GLSL vec2 - as do canvas, screen, UV, and NDC names,
	 * and the deform eval's pre-negation space, whose y still grows downward.
	 */
	val worldOriginX: Float = 0f,
	/** The world origin's z (up) in world space (negated canvas y); see [worldOriginX]. */
	val worldOriginZ: Float = 0f,
	/**
	 * Pixels per unit is used only for runtime export.  It is stored inside of UMA and CMO3, but it is
	 * not used for anything internal to Umamo.
	 *
	 * Canvas pixels per model unit - the scale factor between the source's model space and the world
	 * space everything here is expressed in - or null when the document has no bake scale of its own.
	 *
	 * MOC3 stores geometry in model units around its canvas origin and this factor converts it, so a
	 * MOC3-origin document carries the value its file recorded.  A CMO3 authors directly in canvas
	 * pixels and its `CModelInfo.pixelsPerUnit` is 1 on every corpus model, which describes the project
	 * rather than any bake - so a CMO3-origin document carries null and the export picks a default.  An
	 * EXPORT cannot invert the import without it: the root-space affine and the scale of every root-path
	 * rotation deformer both fold it in.
	 *
	 * NULLABLE rather than a sentinel because 1 is a legitimate bake scale.  Inferring the origin from
	 * the magnitude instead would rescale a moc whose own scale happens to be 1 by the canvas width.
	 */
	val pixelsPerUnit: Float? = null,
	/**
	 * The document's runtime-compatibility target; [RuntimeTarget.NoTarget] restricts nothing.  Gates
	 * editing controls only - never rendering or saving.  See [RuntimeTarget].
	 */
	val runtimeTarget: RuntimeTarget = RuntimeTarget.NoTarget,
	/**
	 * Whether the puppet displays from its SOURCE ARTWORK rather than from the packed atlas pages.
	 *
	 * A display choice, but document content: the source formats author it (CMO3 stores it on its
	 * texture manager) and a rigger's answer to "am I looking at the art or at the pack?" belongs to
	 * the document, not to the app.  Nothing in the evaluator reads it - it selects which texture the
	 * renderer samples, and false (the atlas) is the default because that is what a document carrying
	 * no such flag means.
	 *
	 * Honoring it is best-effort per drawable: art the document does not retain keeps rendering from
	 * the atlas, so the puppet stays whole rather than developing holes.
	 */
	val rendersFromSourceLayers: Boolean = false,
	/**
	 * The document's source art and where it packs onto the atlas pages, without pixels (those would land
	 * in every undo snapshot).  Empty for a document with no separable source art - a MOC3-origin rig,
	 * whose pages arrived already packed.
	 */
	val atlas: PuppetAtlas = PuppetAtlas.Empty,
	/**
	 * The artwork files this document was imported from, each with its layer inventory as of its last
	 * read - the baseline a re-import diffs against - or empty for a document with no linked source art.
	 *
	 * Document content, like the atlas: a re-import rebinds tiles through it, so it undoes and persists
	 * with the rest of the model.  The UMA sources entry encodes it; the diff and every export ignore it.
	 */
	val sources: List<ArtSource> = emptyList(),
) {
	/**
	 * Every part by id, built once per model instance.
	 *
	 * The model is immutable, so this cannot go stale, and the pose evaluation runs it every frame -
	 * rebuilding the map there allocates one entry per part per frame for data that never changes.
	 * Outside the primary constructor deliberately: it is derived, not state, and must stay out of
	 * `equals`, `hashCode`, and `copy`.
	 */
	val partById: Map<PartId, Part> by lazy { parts.associateBy { part -> part.id } }

	/** Every deformer by id, built once per model instance, for the same reasons as [partById]. */
	val deformerById: Map<DeformerId, Deformer> by lazy { deformers.associateBy { deformer -> deformer.id } }
}

/**
 * One ordered child of the organizational tree: a sub-part or a drawable.  Cubism's parts panel keeps
 * sub-parts and drawables in one interleaved sibling order per level (a loose mesh can sit between two
 * folders), and that order is also the draw-order tiebreak.  This sealed type is how [Part.children] and
 * [PuppetModel.rootChildren] express that single order, instead of splitting parts and drawables apart.
 */
sealed interface OrgChild {
	/**
	 * A sub-part child.
	 *
	 * @property PartId id The sub-part.
	 */
	data class Part(val id: PartId) : OrgChild

	/**
	 * A drawable child.
	 *
	 * @property DrawableId id The drawable.
	 */
	data class Drawable(val id: DrawableId) : OrgChild
}

/** A node in the parts tree - the organizational hierarchy shown in the Parts panel. */
data class Part(
	val id: PartId,
	val name: String,
	/**
	 * This part's ordered children - sub-parts and drawables interleaved, in parts-panel (top = front)
	 * order.  The single source of truth for the hierarchy AND the panel order at this level; draw order
	 * derives from it (see [PuppetModel.deriveRenderRoot]).
	 */
	val children: List<OrgChild>,
	/** The Parts-panel eyeball: when false, this part and everything under it are hidden (cascades). */
	val isVisible: Boolean = true,
	/** A "Guide Image" / sketch part - an editor reference overlay, excluded from runtime (MOC3) export. */
	val isSketch: Boolean = false,
	/**
	 * Blender-style selectable toggle: an unselectable part cannot be picked in the viewport.
	 * Maps inverted to CMO3's isLocked (Cubism lock = not selectable), which the CMO3 export
	 * lowering emits as isLocked = !isSelectable.
	 */
	val isSelectable: Boolean = true,
	/**
	 * How this part groups its subtree for rendering: transparent to draw order (PassThrough),
	 * one slot in the parent's stacking (Grouped), or composited as one layer (Isolated).
	 * See [PartGroupMode].
	 */
	val groupMode: PartGroupMode = PartGroupMode.PassThrough,
	/**
	 * The part's own draw order (0-1000, default 500) - the sort key for its slot when it is
	 * grouped or isolated.  (CMO3 CPartForm.drawOrder / defaultOrder_forEditor.)
	 */
	val drawOrder: Int = DEFAULT_DRAW_ORDER,
	/**
	 * The part's per-channel keyform tracks, empty for a fully static part.
	 *
	 * [FormChannel.DRAW_ORDER] animates a grouped part's stacking slot per pose, like a drawable's own
	 * draw order; [FormChannel.OPACITY] and the two color channels key an isolated part's composite.
	 * Each channel falls back to [drawOrder] / [composite] when it has no track.
	 */
	val channelGrids: ChannelGrids = ChannelGrids.Empty,
	/**
	 * The part's compositing settings, stored latently regardless of [groupMode] so they survive the
	 * part leaving and re-entering [PartGroupMode.Isolated] (and so the UMA format can track them).  Only
	 * applied while the part is Isolated - see [activeComposite], the accessor the render pipeline reads.
	 */
	val composite: PartComposite = PartComposite(),
	/**
	 * Additive blend-shape bindings on this part's channels, applied on top of [channelGrids]; empty
	 * when the part has none.
	 *
	 * A part owns only ONE blendable channel - its draw order - so unlike a drawable or a deformer
	 * these records carry no geometry and no color.  The effect is on stacking: a record can lift a
	 * grouped part's whole subtree in front of its siblings for the span of a parameter.
	 */
	val blendShapes: List<BlendShapeBinding<PartForm>> = emptyList(),
	/** Modifiers applied in order to every mesh in this part and its sub-parts. */
	val modifiers: List<ObjectModifier> = emptyList(),
) {
	/** True when this part composites its subtree as one layer. */
	val isIsolated: Boolean
		get() = groupMode is PartGroupMode.Isolated

	/**
	 * The composite to apply when rendering: [composite] while the part is [PartGroupMode.Isolated], else
	 * null.  The single "is this part compositing" signal the render tree keys off (its null-ness decides
	 * the offscreen-layer boundary), so the latent [composite] of a non-isolated part is never applied.
	 */
	val activeComposite: PartComposite?
		get() = composite.takeIf { isIsolated }
}

/**
 * A textured triangle mesh - the thing actually drawn.  Two bindings place it: [partId] (organizational
 * tree) and [parentDeformerId] (the deformer chain that deforms it) - these are independent
 * hierarchies in Cubism.
 */
data class Drawable(
	val id: DrawableId,
	/** The user-facing display name (CMO3 localName), e.g. "ArtMesh1"; the id when unnamed. */
	val name: String,
	/** The innermost deformer that deforms this drawable, or null if it has none; a [skin] moves it beside this parent. */
	val parentDeformerId: DeformerId?,
	val blendMode: BlendMode,
	/** Drawables whose alpha clips this one (Cubism clipping masks). */
	val maskedBy: List<DrawableId>,
	/** Rest-pose mesh, or null if the source carried no geometry. */
	val mesh: DrawableMesh?,
	/**
	 * Per-parameter morph deltas over the mesh, or null if the drawable is unkeyed.
	 *
	 * An unkeyed drawable is a NORMAL state - freshly created, or one whose last keyform axis was
	 * removed - and renders at its rest mesh rather than vanishing.
	 */
	val geometryGrid: KeyformGrid<MeshDeltaForm>?,
	/**
	 * The drawable's per-channel keyform tracks (draw order, opacity, multiply / screen color), each
	 * falling back to the statics below when it has no track.
	 */
	val channelGrids: ChannelGrids = ChannelGrids.Empty,
	/** Static draw order (Cubism's 500) used when [channelGrids] has no draw-order track. */
	val drawOrder: Float = DEFAULT_DRAW_ORDER.toFloat(),
	/** Static opacity used when [channelGrids] has no opacity track. */
	val opacity: Float = 1f,
	/** Static multiply color used when [channelGrids] has no multiply track. */
	val multiplyColor: ColorRgb = ColorRgb.MultiplyIdentity,
	/** Static screen color used when [channelGrids] has no screen track. */
	val screenColor: ColorRgb = ColorRgb.ScreenIdentity,
	/** When true, the clip is inverted - this drawable shows outside the [maskedBy] coverage. */
	val invertMask: Boolean = false,
	/**
	 * How the drawable's alpha combines with the destination (Cubism 5.3); pre-5.3 sources have no
	 * alpha mode and stay [AlphaBlendMode.Over].  (CMO3 alphaComposition; MOC3 s153 alphaMode.)
	 */
	val alphaBlendMode: AlphaBlendMode = AlphaBlendMode.Over,
	/**
	 * When true, back faces are culled - a mesh flipped inside-out by deformation disappears
	 * instead of showing mirrored.  Default false = double-sided, Cubism's default.  (CMO3 culling;
	 * MOC3 = the INVERSE of drawable constant-flags bit 2, IS_DOUBLE_SIDED.)
	 */
	val culling: Boolean = false,
	/** The drawable's own Parts-panel eyeball; the effective shown-state also folds in ancestor parts. */
	val isVisible: Boolean = true,
	/**
	 * Blender-style selectable toggle: an unselectable drawable cannot be picked in the viewport.
	 * Maps inverted to CMO3's isLocked (Cubism lock = not selectable), which the CMO3 export
	 * lowering emits as isLocked = !isSelectable.
	 */
	val isSelectable: Boolean = true,
	/**
	 * The drawable whose texture-atlas binding this one shares, or null when it binds by its own [id].
	 * The atlas page mapping is keyed by the SOURCE format's drawable ids (see PuppetTextures), so a
	 * session-created copy (Object-mode duplicate) carries its source's id here and the renderer
	 * resolves the atlas through it; a copy of a copy inherits the original.  It is a key into that
	 * mapping, not a reference to a live drawable: deleting the source keeps the copy's key, and the copy
	 * keeps its art.  A drawable bound to a placed tile resolves its page through the tile and needs no key here.
	 * UMA persists it (docs/format/UMA.md §4.6); no Cubism format does.
	 */
	val textureSourceId: DrawableId? = null,
	/**
	 * Which atlas page this drawable samples (MOC3 §5.6 s41), or -1 when the source carried none.
	 *
	 * Distinct from [textureSourceId], which says WHOSE binding to use; this is the binding itself.
	 * The renderer does not read it - it resolves pages through the page set, by tile or by drawable id
	 * (see PuppetTextures) - but a detached [PuppetModel] otherwise has no texture binding at all, so an export
	 * could not say which page a drawable belongs to.  CMO3 has no equivalent field (it binds through
	 * the layered-art web instead), so a CMO3-origin drawable leaves this at -1.
	 */
	val texturePage: Int = -1,
	/**
	 * The atlas tile whose art this drawable samples, or null when the document retains none for it.
	 *
	 * Distinct from [texturePage], which names a page in the RENDERER's numbering: this names a piece of
	 * source art in [PuppetModel.atlas], and the placement on that tile is what says where the art sits
	 * on its page.  A drawable with no tile has no source-art view and renders from the atlas alone.
	 */
	val atlasTileId: AtlasTileId? = null,
	/**
	 * Additive blend-shape bindings on this drawable's mesh, applied on top of the [geometryGrid]
	 * result; empty when the drawable has none.  (CMO3 keyformMorphTargetSet.)
	 */
	val blendShapes: List<BlendShapeBinding<MeshForm>> = emptyList(),
	/**
	 * The drawable's bone weights, or null when [parentDeformerId] alone moves it.
	 *
	 * A skin adds to the parent and never replaces it: [mesh], [geometryGrid], and [blendShapes] keep describing the
	 * drawable under its parent, and they move each vertex by the weight its influences leave the parent
	 * ([SkinBinding.parentWeightAt]).  UMA persists it (docs/format/UMA.md §4.15); no Cubism format holds weights, so
	 * an export writes the drawable as segment meshes welded by glue (docs/format/CMO3.md §3 Skinning Chains).
	 */
	val skin: SkinBinding? = null,
	/** Modifiers applied in order to this drawable's mesh, before those of its deformers and parts. */
	val modifiers: List<ObjectModifier> = emptyList(),
)

/**
 * The drawables that are actually shown, after cascading the Parts-panel visibility toggles: a drawable is
 * shown only when its own [Drawable.isVisible] is set and every ancestor part up the tree is visible (the
 * official editor's preview rule).  Static, so callers compute it once, and it gates only what is drawn: a
 * hidden drawable that is still a mask source or a glue partner must keep being deformed.
 *
 * @return Set<DrawableId> The ids of the drawables to draw.
 */
fun PuppetModel.visibleDrawableIds(): Set<DrawableId> {
	val drawableById = drawables.associateBy { drawable -> drawable.id }
	val shown = HashSet<DrawableId>()

	walkOrgTree { child, ancestorsVisible ->
		if (child is OrgChild.Drawable && ancestorsVisible && drawableById[child.id]?.isVisible == true) {
			shown.add(child.id)
		}
	}

	return shown
}

/**
 * Walks the org tree from the root, handing [visit] each child with whether every part above it is visible: the one
 * cascade both visibility queries read.  A part is visited and entered once, however many parents list it, and a part
 * the model does not hold is visited but not entered.
 *
 * @param Function visit Called with each child and whether its ancestor parts are all visible.
 */
private fun PuppetModel.walkOrgTree(visit: (OrgChild, Boolean) -> Unit) {
	val entered = HashSet<PartId>()

	/**
	 * Visits [children] and everything below them.
	 *
	 * @param List<OrgChild> children         The children to walk.
	 * @param Boolean        ancestorsVisible Whether every part above them is visible.
	 */
	fun walk(children: List<OrgChild>, ancestorsVisible: Boolean) {
		for (child in children) {
			if (child is OrgChild.Part && !entered.add(child.id)) {
				continue
			}

			visit(child, ancestorsVisible)

			if (child is OrgChild.Part) {
				val part = partById[child.id] ?: continue
				walk(part.children, ancestorsVisible && part.isVisible)
			}
		}
	}
	walk(rootChildren, ancestorsVisible = true)
}

/**
 * Returns the deformers that are shown.  A deformer is shown when its own [Deformer.isVisible] is set and the part it belongs
 * to is shown with every ancestor part up the tree (the official editor's rule).  The deformers above it in the
 * transform hierarchy do not matter, so hiding one leaves the deformers nested in it shown.  What the viewport draws
 * over a deformer (a warp's lattice) follows it; the deformation itself does not, so the art under a hidden deformer
 * still draws and moves with it.
 *
 * @return Set<DeformerId> The ids of the shown deformers.
 */
fun PuppetModel.visibleDeformerIds(): Set<DeformerId> {
	val reached = HashSet<PartId>()
	val shownParts = HashSet<PartId>()

	walkOrgTree { child, ancestorsVisible ->
		if (child is OrgChild.Part) {
			reached.add(child.id)

			if (ancestorsVisible && partById[child.id]?.isVisible == true) {
				shownParts.add(child.id)
			}
		}
	}

	/**
	 * Whether the part a deformer belongs to is shown: a part off the org tree answers its own eye alone.
	 *
	 * @param PartId? partId The deformer's part, or null for none.
	 * @return Boolean True when shown.
	 */
	fun partShown(partId: PartId?): Boolean =
		when (partId) {
			null -> true
			in reached -> partId in shownParts
			else -> partById[partId]?.isVisible ?: true
		}

	return deformers.filter { deformer -> deformer.isVisible && partShown(deformer.partId) }.mapTo(LinkedHashSet()) { deformer -> deformer.id }
}

/**
 * Deformer [deformerId] and every ancestor the model holds, nearest first: the one walk up the transform hierarchy.
 * It stops at a parent the model does not hold, which every consumer treats as the root, and at a parent cycle, which
 * the deformation bake never builds - so a chain whose last deformer names a parent the model holds ended at a cycle.
 *
 * @param DeformerId deformerId The deformer the chain starts at.
 * @return List<Deformer> The chain, the deformer itself first; empty when the model does not hold it.
 */
fun PuppetModel.deformerChain(deformerId: DeformerId): List<Deformer> {
	val chain = ArrayList<Deformer>()
	val visited = HashSet<DeformerId>()
	var current = deformerById[deformerId]

	while (current != null && visited.add(current.id)) {
		chain.add(current)
		current = current.parent?.let { parentId -> deformerById[parentId] }
	}

	return chain
}

/**
 * The deformers [deformerIds] name together with all their ancestors, each once and every parent ahead of its
 * children: the order the deformation bake builds them in.
 *
 * @param Iterable<DeformerId> deformerIds The deformers to start from.
 * @return List<Deformer> The union of their chains; an id the model does not hold adds nothing.
 */
fun PuppetModel.deformersWithAncestors(deformerIds: Iterable<DeformerId>): List<Deformer> {
	val collected = LinkedHashMap<DeformerId, Deformer>()

	for (deformerId in deformerIds) {
		// A deformer already collected brought its ancestors with it.
		if (deformerId !in collected) {
			deformerChain(deformerId).asReversed().forEach { deformer -> collected.getOrPut(deformer.id) { deformer } }
		}
	}

	return collected.values.toList()
}

/**
 * Whether [chain] ([deformerChain]) ended at a parent cycle rather than at the root: its last deformer names a parent
 * the model holds.
 *
 * @param List<Deformer> chain The chain.
 * @return Boolean True when the walk was cut short by a cycle.
 */
fun PuppetModel.endsInCycle(chain: List<Deformer>): Boolean = chain.lastOrNull()?.parent?.let { parentId -> parentId in deformerById } ?: false

/**
 * The owning part of each drawable, derived from the org tree (the drawable's parent in [rootChildren] /
 * [Part.children]), or null for a root-level drawable.  Membership lives only in the tree, so this is how
 * a caller that needs a mesh's owning part reads it, computed once per model.
 *
 * @return Map<DrawableId, PartId?> Drawable id to its owning part id, or null at the root.
 */
fun PuppetModel.partByDrawable(): Map<DrawableId, PartId?> {
	val partById = parts.associateBy { it.id }
	val owner = HashMap<DrawableId, PartId?>()

	/**
	 * Records the owning part of every drawable in a child list and under its parts.
	 *
	 * @param List<OrgChild> children The child list to walk.
	 * @param PartId?        parent   The part that owns the list, or null at the root.
	 */
	fun walk(children: List<OrgChild>, parent: PartId?) {
		for (child in children) {
			when (child) {
				is OrgChild.Drawable -> owner[child.id] = parent
				is OrgChild.Part -> partById[child.id]?.let { walk(it.children, child.id) }
			}
		}
	}
	walk(rootChildren, parent = null)

	return owner
}

/**
 * The first drawable in Parts-panel order (top = front) that can actually be edited: it carries a mesh
 * and is shown.  Edit mode seeds onto this when nothing is selected or remembered, so a fresh document lands
 * on the topmost editable mesh instead of an inert Edit session.
 *
 * @return DrawableId? The topmost editable drawable, or null when the model has none.
 */
fun PuppetModel.firstEditableDrawableInPanelOrder(): DrawableId? {
	val partById = parts.associateBy { it.id }
	val drawableById = drawables.associateBy { it.id }

	/**
	 * Finds the first visible drawable with a mesh in a child list, in panel order, descending into parts.
	 *
	 * @param List<OrgChild> children         The child list to search.
	 * @param Boolean        ancestorsVisible Whether every part above the list is visible.
	 * @return DrawableId? The drawable, or null when the list holds none.
	 */
	fun walk(children: List<OrgChild>, ancestorsVisible: Boolean): DrawableId? {
		for (child in children) {
			when (child) {
				is OrgChild.Drawable -> {
					val drawable = drawableById[child.id] ?: continue

					if (ancestorsVisible && drawable.isVisible && drawable.mesh != null) {
						return child.id
					}
				}

				is OrgChild.Part -> {
					val part = partById[child.id] ?: continue
					val found = walk(part.children, ancestorsVisible && part.isVisible)

					if (found != null) {
						return found
					}
				}
			}
		}

		return null
	}

	val fromTree = walk(rootChildren, ancestorsVisible = true)

	if (fromTree != null) {
		return fromTree
	}

	// Degenerate model with no org tree: the visibility cascade has nothing to say, so fall back to the
	// flat list (a drawable's own eyeball still gates it).
	if (rootChildren.isEmpty()) {
		return drawables.firstOrNull { candidate -> candidate.mesh != null && candidate.isVisible }?.id
	}

	return null
}