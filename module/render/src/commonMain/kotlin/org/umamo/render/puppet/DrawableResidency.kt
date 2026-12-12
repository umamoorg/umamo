package org.umamo.render.puppet

import org.umamo.render.device.DeformedPositionStore
import org.umamo.render.device.GpuTexture
import org.umamo.render.device.MeshSpec
import org.umamo.render.device.RenderDevice
import org.umamo.render.device.TextureFilter
import org.umamo.render.eval.PoseParameters
import org.umamo.render.eval.WarpWorld
import org.umamo.render.eval.deformSkinnedMeshWorld
import org.umamo.render.glsl.MAX_GLUES
import org.umamo.runtime.eval.cellsByLinearIndex
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding

/**
 * The drawables resident on the GPU: what is uploaded, what an edit re-uploads or frees, and the
 * per-pose state stamped onto each resident.
 *
 * It applies decisions made elsewhere and makes none of its own: [planPositionStoreLayout] says which meshes
 * draw from the position store and what welds to what, [diffModel] says which reconcile tier an edit falls
 * into, and [resolvePose] says what poses.  This class turns each into device calls and keeps the residents
 * they produce.
 *
 * The position store's state lives here rather than in an owner of its own because it follows residency's
 * two lifecycles: the layout, the store, the lists of the meshes in it, and the partner map follow every
 * upload and reconcile (an edit that moves a weld or a region re-plans the layout, and every upload takes
 * its entry in it), and the intensities, the skinned positions, and the stale flag move with each pose.
 *
 * The atlas page a drawable samples is looked up through a function handed in per call, never held:
 * the art textures are owned elsewhere and re-stamped onto the residents this class builds.
 *
 * Render thread only.  Constructing it touches no device, and neither does [applyPose] while nothing is
 * resident; every other call must run with the device's context current.
 *
 * @property RenderDevice device The backend the residents live on.
 */
internal class DrawableResidency(
	private val device: RenderDevice,
) {
	/** The resident drawables by id, in the order they were uploaded. */
	var residents: Map<DrawableId, GpuDrawable> = emptyMap()
		private set

	/**
	 * Which resident drawables carry triangles (id → indexCount > 0).  Residency changes only at
	 * [uploadAll] and [reconcile], and a pose is far hotter (every pose tick during a drag), so this is
	 * cached and rebuilt only where [residents] itself changes rather than mapped afresh every pose.
	 */
	var renderableById: Map<DrawableId, Boolean> = emptyMap()
		private set

	/** The residents pass 1 deforms into [positionStore] ([StoreFill.Deform]). */
	var capturedResidents: List<GpuDrawable> = emptyList()
		private set

	/** The residents whose skin fills their region of [positionStore] ([StoreFill.Skin]). */
	var skinnedResidents: List<GpuDrawable> = emptyList()
		private set

	/**
	 * The skinned residents the GPU blends ([GpuDrawable.skinBlend]), in upload order, which is the order their
	 * blocks sit in [influenceStore].  The other skinned residents sum more deformers on a vertex than the blend
	 * holds, and the CPU fills their regions ([fillSkinnedPositions]).
	 */
	var blendedResidents: List<GpuDrawable> = emptyList()
		private set

	// The store the blended residents' positions under each of their deformers are captured into, before the
	// blend sums them into [positionStore].  It only grows, and is freed when nothing is left to blend.
	private val influencePositions = GrowingPositionStore(device)

	/** The influence store; null while no resident is blended on the GPU. */
	val influenceStore: DeformedPositionStore? get() = influencePositions.store

	/**
	 * Glue weld partners by drawable (both directions), rebuilt with residency: a glue mesh's welded
	 * vertices stay inside the hull of its own and its partners' unwelded bounds, so the bounds walk
	 * unions the partner extents in.
	 */
	var gluePartnersById: Map<DrawableId, List<DrawableId>> = emptyMap()
		private set

	/** The shared deformed-position store; null while the layout places no mesh in it. */
	var positionStore: DeformedPositionStore? = null
		private set

	// The store's vertex capacity: it grows when a layout outgrows it and stays when a layout shrinks.
	private var positionStoreCapacity = 0

	/** The layout the residents were uploaded with: each store mesh's region, fill, and weld attributes. */
	var storeLayout: PositionStoreLayout = PositionStoreLayout.EMPTY
		private set

	/** Per-glue weld intensity by glue index, refilled in place by each pose's resolve. */
	val glueIntensities: FloatArray = FloatArray(MAX_GLUES) { 1f }

	/**
	 * Whether [positionStore] is behind the pose.  The store only needs writing when the pose changed; on a
	 * static pose its contents are unchanged.  Set by a pose, by a positions-only model push, and by a store
	 * the layout outgrew; cleared by the render that fills and captures.  Gating here also confines the
	 * write→read barrier to pose-change frames.
	 */
	var positionStoreStale: Boolean = true

	/**
	 * Lays out the position store and uploads each drawable's static data.  Must run with the device's
	 * context current.
	 *
	 * @param PuppetModel     model             The model to upload.
	 * @param List<Parameter> defaultParameters The parameters whose defaults blend-shape deltas are
	 *   baked against.
	 * @param Function        atlasTextureOf    The atlas page a drawable samples, or null when it has none.
	 */
	fun uploadAll(model: PuppetModel, defaultParameters: List<Parameter>, atlasTextureOf: (Drawable) -> GpuTexture?) {
		val warpDeformerIds = model.deformers.filterIsInstance<Deformer.Warp>().map { it.id }.toSet()

		// The store's addressing is planned in commonMain; the device holds the store and the interleaved attrs.
		storeLayout = planPositionStoreLayout(model)
		fitPositionStore(storeLayout.globalVertexCount)

		val uploaded = ArrayList<GpuDrawable>()

		for (drawable in model.drawables) {
			val gpuDrawable =
				uploadDrawable(
					drawable = drawable,
					storeLayout = storeLayout,
					warpDeformerIds = warpDeformerIds,
					defaultParameters = defaultParameters,
					atlasTextureOf = atlasTextureOf,
				) ?: continue
			uploaded.add(gpuDrawable)
		}

		residents = uploaded.associateBy { it.id }
		capturedResidents = uploaded.filter { resident -> resident.storeFill == StoreFill.Deform }
		skinnedResidents = uploaded.filter { resident -> resident.storeFill == StoreFill.Skin }
		renderableById = residents.mapValues { (_, resident) -> resident.indexCount > 0 }
		layOutInfluenceStore()
		rebuildGluePartners(model)
	}

	/**
	 * Reconciles residency with the current model after an edit, applying a backend-neutral [diffModel]'s
	 * tiers as device calls.  After any reconcile the residents, the position store's state included, are
	 * what [uploadAll] of [newModel] would produce.
	 *
	 * @param PuppetModel residentModel  The model the residents currently reflect.  Blend-shape deltas
	 *   uploaded here are baked against ITS parameter defaults, not [newModel]'s.
	 * @param PuppetModel newModel       The current model.
	 * @param Function    atlasTextureOf The atlas page a drawable samples, or null when it has none.
	 * @pre Call BEFORE the caller reassigns its current model, keeping the invariant "GPU buffer contents
	 *   === the current model's arrays".
	 */
	fun reconcile(residentModel: PuppetModel, newModel: PuppetModel, atlasTextureOf: (Drawable) -> GpuTexture?) {
		val warpDeformerIds = newModel.deformers.filterIsInstance<Deformer.Warp>().map { it.id }.toSet()
		val diff = diffModel(residentModel, newModel, residents.mapValues { (_, resident) -> resident.vertexCount })
		val previousLayout = storeLayout
		val layout = if (positionStoreLayoutFits(previousLayout, newModel)) previousLayout else planPositionStoreLayout(newModel)
		val replanned = layout !== previousLayout

		if (replanned) {
			fitPositionStore(layout.globalVertexCount)
		}

		val reconciled = LinkedHashMap<DrawableId, GpuDrawable>()

		for (action in diff.actions) {
			when (action) {
				is DrawableAction.Upload -> {
					uploadDrawable(
						action.drawable,
						storeLayout = layout,
						warpDeformerIds = warpDeformerIds,
						defaultParameters = residentModel.parameters,
						atlasTextureOf = atlasTextureOf,
					)?.let { reconciled[action.drawableId] = it }
				}

				is DrawableAction.Reupload -> {
					residents[action.drawableId]?.let { deleteDrawable(it) }
					uploadDrawable(
						action.drawable,
						storeLayout = layout,
						warpDeformerIds = warpDeformerIds,
						defaultParameters = residentModel.parameters,
						atlasTextureOf = atlasTextureOf,
					)?.let { reconciled[action.drawableId] = it }
				}

				is DrawableAction.Keep -> {
					val existing = residents[action.drawableId] ?: continue

					if (replanned && storeEntryChanged(previousLayout, layout, action.drawableId)) {
						// A mesh's weld attributes, store region, and fill are fixed at upload, so a moved entry
						// re-uploads the mesh whole.  A drawable that gained or lost its skin lands here.
						deleteDrawable(existing)
						uploadDrawable(
							action.drawable,
							storeLayout = layout,
							warpDeformerIds = warpDeformerIds,
							defaultParameters = residentModel.parameters,
							atlasTextureOf = atlasTextureOf,
						)?.let { reconciled[action.drawableId] = it }

						continue
					}

					reconciled[action.drawableId] = existing
					// Re-stamp the static composite state from the edited drawable: a blend/alpha/culling/
					// mask/invert edit does no buffer work, so it lands here, and these were otherwise
					// frozen at upload (isExtendedBlend is a getter, so draw routing updates for free).
					existing.blendMode = action.drawable.blendMode
					existing.alphaBlendMode = action.drawable.alphaBlendMode
					existing.culling = action.drawable.culling
					existing.maskIds = action.drawable.maskedBy
					existing.invertMask = action.drawable.invertMask
					action.positions?.let {
						device.updateMeshPositions(existing.mesh, it)
						// Re-point the bounds walk at the new keyform-space base too, or the composite scissor
						// would keep sizing to the pre-edit geometry and clip the moved vertices.
						existing.boundsBase = it
					}
					action.uvs?.let { device.updateMeshUvs(existing.mesh, it) }
					// An influence's rest positions are its mesh's base, updated in place the same way.  A
					// resident the CPU blends has no such mesh: its next fill reads the edited skin itself.
					val influenceRests = action.influenceRests
					val skinBlend = existing.skinBlend

					if (influenceRests != null && skinBlend != null) {
						for ((influenceIndex, rests) in influenceRests.withIndex()) {
							val influence = skinBlend.influences.getOrNull(influenceIndex)

							if (rests != null && influence != null) {
								device.updateMeshPositions(influence.mesh, rests)
							}
						}
					}
				}
			}
		}

		// Free residents the edit dropped.  A Reupload already freed its own and is never in `removed`, so
		// nothing is freed twice.
		for (drawableId in diff.removed) {
			residents[drawableId]?.let { deleteDrawable(it) }
		}

		residents = reconciled
		capturedResidents = reconciled.values.filter { resident -> resident.storeFill == StoreFill.Deform }
		skinnedResidents = reconciled.values.filter { resident -> resident.storeFill == StoreFill.Skin }
		renderableById = reconciled.mapValues { (_, resident) -> resident.indexCount > 0 }
		layOutInfluenceStore()
		rebuildGluePartners(newModel)
		storeLayout = layout
	}

	/**
	 * Stamps a resolved pose onto the residents and uploads each posed warp parent's control points.
	 * Issues no device call while nothing is resident.
	 *
	 * @param ResolvedPose resolved The pose, resolved against [renderableById].
	 */
	fun applyPose(resolved: ResolvedPose) {
		for (gpuDrawable in residents.values) {
			gpuDrawable.visible = false
		}

		for (posedDrawable in resolved.posed.values) {
			val gpuDrawable = residents[posedDrawable.drawableId] ?: continue
			gpuDrawable.corners = posedDrawable.corners
			val parentWorld = posedDrawable.parentWorld
			gpuDrawable.parentWorld = parentWorld

			// Warp control points are pose-dependent but frame-INVARIANT: upload them here, once per pose
			// change, NOT every frame in the draw loop.  Re-specifying this texture 60×/sec would churn the
			// d3d12/Mesa driver and progressively corrupt the sampled control points, causing visible
			// warp flicker over time - worst on masked warp meshes, which draw twice per frame.
			if (parentWorld is WarpWorld && gpuDrawable.cpTexture != null) {
				device.updateFloatTexture(gpuDrawable.cpTexture, parentWorld.cols + 1, parentWorld.rows + 1, parentWorld.controlPoints)
			}

			gpuDrawable.opacity = posedDrawable.opacity
			gpuDrawable.multiplyColor = posedDrawable.multiplyColor
			gpuDrawable.screenColor = posedDrawable.screenColor
			gpuDrawable.blend = posedDrawable.blend
			gpuDrawable.skin = posedDrawable.skin
			gpuDrawable.visible = true
			val skinInputs = posedDrawable.skin
			val skinBlend = gpuDrawable.skinBlend

			// A warp influence's control points upload once per pose too, for the same reason.
			if (skinInputs != null && skinBlend != null) {
				for ((influenceIndex, influence) in skinBlend.influences.withIndex()) {
					val world = skinInputs.influences.getOrNull(influenceIndex)?.world

					if (influence?.cpTexture != null && world is WarpWorld) {
						device.updateFloatTexture(influence.cpTexture, world.cols + 1, world.rows + 1, world.controlPoints)
					}
				}
			}
		}
	}

	/**
	 * Writes the blended world positions of each posed skinned resident the GPU does not blend into its region
	 * of the position store, when the store is behind the pose, and keeps them on the resident for the mesh
	 * overlay's store.  The captures that follow in the frame write the other regions and clear the stale flag.
	 *
	 * The positions upload between frames, so this runs before the frame begins.  Must run with the device's
	 * context current once anything skinned is resident.
	 *
	 * @param PuppetModel model The model the residents reflect, for each skinned drawable's mesh and keyforms.
	 */
	fun fillSkinnedPositions(model: PuppetModel) {
		val store = positionStore ?: return

		if (!positionStoreStale || skinnedResidents.isEmpty()) {
			return
		}

		for (drawable in model.drawables) {
			if (drawable.skin == null) {
				continue
			}

			val resident = residents[drawable.id] ?: continue
			val skinInputs = resident.skin
			val mesh = drawable.mesh

			// A resident uploaded since the last pose carries no pose yet, and one the pose hides keeps an
			// earlier pose's inputs: neither has positions to write.  One the GPU blends is the frame's to fill.
			if (resident.storeFill != StoreFill.Skin || resident.skinBlend != null || !resident.visible || skinInputs == null || mesh == null || mesh.vertexCount != resident.vertexCount) {
				continue
			}

			val positions = deformSkinnedMeshWorld(drawable, mesh, resident.corners, resident.parentWorld, resident.blend, skinInputs)
			resident.skinnedPositions = positions
			device.updateDeformedPositions(store, resident.storeBaseOffset, positions)
		}
	}

	/**
	 * Frees every resident drawable's device objects and the position store, and empties the residency.
	 * Must run with the device's context current.
	 */
	fun dispose() {
		for (gpuDrawable in residents.values) {
			deleteDrawable(gpuDrawable)
		}

		positionStore?.let { store -> device.destroyDeformedPositionStore(store) }
		positionStore = null
		positionStoreCapacity = 0
		storeLayout = PositionStoreLayout.EMPTY
		residents = emptyMap()
		capturedResidents = emptyList()
		skinnedResidents = emptyList()
		blendedResidents = emptyList()
		influencePositions.dispose()
		renderableById = emptyMap()
	}

	/**
	 * Uploads one drawable's static GPU data and returns its resident [GpuDrawable], or null when it draws
	 * nothing (no mesh, empty geometry, or a triangle-less mesh no glue names).  Shared by [uploadAll] and
	 * the structural reconcile in [reconcile]; must run with the device's context current.
	 *
	 * @param Drawable              drawable          The model drawable.
	 * @param PositionStoreLayout   storeLayout       The position store's layout; the drawable's entry in it,
	 *   if any, gives its weld attributes, its fill, and its base index in the store.
	 * @param Set<DeformerId>       warpDeformerIds   The model's warp deformers.
	 * @param List<Parameter>       defaultParameters The parameters whose defaults blend-shape deltas are
	 *   baked against.
	 * @param Function              atlasTextureOf    The atlas page a drawable samples, or null when it has none.
	 * @return GpuDrawable? The uploaded drawable, or null when it draws nothing.
	 */
	private fun uploadDrawable(
		drawable: Drawable,
		storeLayout: PositionStoreLayout,
		warpDeformerIds: Set<DeformerId>,
		defaultParameters: List<Parameter>,
		atlasTextureOf: (Drawable) -> GpuTexture?,
	): GpuDrawable? {
		val mesh = drawable.mesh ?: return null
		// A null grid is an UNKEYED drawable, which uploads a single all-zero delta column and renders at
		// its rest mesh.  Refusing to upload it would leave a freshly created (or freshly unbound) drawable
		// invisible - the one state where the rigger most needs to see it.
		val grid = drawable.geometryGrid

		if (mesh.localPositions.isEmpty()) {
			return null
		}

		val weldAttributes = storeLayout.attributesById[drawable.id]
		val storeFill = storeLayout.fillById[drawable.id]

		if (storeFill == null && mesh.indices.isEmpty()) {
			return null // a mesh outside the store with no triangles draws nothing and is no weld partner
		}

		val cellCount = keyformCellCount(grid)
		val vertexCount = mesh.localPositions.size / 2
		// Built once and shared: the delta-texel bake and the composite-bounds walk both need it.  An
		// unkeyed drawable has no cells, so every lookup misses and contributes a zero offset.
		val cells = if (grid != null) cellsByLinearIndex(grid) else emptyMap()
		// Blend-shape delta columns append after the grid cells; the zero-blend layout is empty and
		// the texture build reduces to the plain grid texels.
		val blendLayout = blendColumnLayout(drawable, cellCount)
		val texels =
			if (blendLayout.blendColumnCount > 0) {
				buildDeltaTexelsWithBlend(grid, drawable, PoseParameters(defaultParameters, emptyMap()).defaultValue, vertexCount, blendLayout, cells)
			} else {
				buildDeltaTexels(grid, vertexCount, cellCount, cells)
			}
		val deltaTexture =
			device.createFloatTexture(cellCount + blendLayout.blendColumnCount, vertexCount, TextureFilter.Nearest, texels)
		// The shader's base is the keyform-space mesh the deltas are measured from; the canvas mesh is never drawn.
		val binding = drawable.skin
		// A skinned mesh blends on the GPU while no vertex sums more deformers than the blend holds.
		val blendPlan = if (storeFill == StoreFill.Skin && binding != null) planSkinBlend(binding, vertexCount) else null
		val gpuMesh = device.createMesh(MeshSpec(mesh.localPositions, mesh.uvs, mesh.indices, weldAttributes, blendPlan?.attributes))
		// A warp-parented drawable needs a control-point texture a pose re-specifies.  Created as a
		// 1x1 placeholder here so updateFloatTexture always has a handle to overwrite.
		val cpTexture =
			if (drawable.parentDeformerId in warpDeformerIds) {
				device.createFloatTexture(1, 1, TextureFilter.Nearest, FloatArray(2))
			} else {
				null
			}

		return GpuDrawable(
			id = drawable.id,
			mesh = gpuMesh,
			deltaTexture = deltaTexture,
			vertexCount = vertexCount,
			indexCount = mesh.indices.size,
			cpTexture = cpTexture,
			atlasTexture = atlasTextureOf(drawable),
			color = fallbackColorFor(drawable.id.raw),
			blendMode = drawable.blendMode,
			alphaBlendMode = drawable.alphaBlendMode,
			culling = drawable.culling,
			maskIds = drawable.maskedBy,
			invertMask = drawable.invertMask,
			storeFill = storeFill,
			storeBaseOffset = storeLayout.baseOffsetById[drawable.id] ?: 0,
			blendLayout = blendLayout,
			boundsBase = mesh.localPositions,
			boundsCells = cells,
			skinBlend = if (blendPlan != null && binding != null) uploadSkinBlend(binding, blendPlan, warpDeformerIds) else null,
		)
	}

	/**
	 * Uploads what the GPU deforms each influence of a skin from: its members' rest positions as a mesh, its
	 * offset grid as a delta texture, and a control-point texture for a warp.  Must run with the device's
	 * context current.
	 *
	 * @param SkinBinding     binding         The skin.
	 * @param SkinBlendPlan   plan            The drawable's blend plan.
	 * @param Set<DeformerId> warpDeformerIds The model's warp deformers.
	 * @return GpuSkinBlend The skin's residency.
	 */
	private fun uploadSkinBlend(binding: SkinBinding, plan: SkinBlendPlan, warpDeformerIds: Set<DeformerId>): GpuSkinBlend =
		GpuSkinBlend(
			plan,
			binding.influences.map { influence ->
				if (influence.memberCount == 0) {
					null
				} else {
					// An unkeyed influence uploads one zero column and deforms from its rest positions, as an
					// unkeyed drawable does.
					val grid = influence.offsetGrid
					val cellCount = keyformCellCount(grid)

					GpuInfluence(
						mesh = device.createMesh(MeshSpec(influence.restPositions, FloatArray(influence.restPositions.size), IntArray(0), glueAttributes = null)),
						deltaTexture = device.createFloatTexture(cellCount, influence.memberCount, TextureFilter.Nearest, buildDeltaTexels(grid, influence.memberCount, cellCount)),
						cpTexture = if (influence.deformerId in warpDeformerIds) device.createFloatTexture(1, 1, TextureFilter.Nearest, FloatArray(2)) else null,
						memberCount = influence.memberCount,
					)
				}
			},
		)

	/**
	 * Lays the blended residents' blocks out in the influence store, one after another in upload order, and
	 * fits the store to them.  A block may have moved and the store may have been replaced, so what the stores
	 * hold is marked behind the pose.  Must run with the device's context current.
	 */
	private fun layOutInfluenceStore() {
		blendedResidents = residents.values.filter { resident -> resident.skinBlend != null }
		var nextBase = 0

		for (resident in blendedResidents) {
			val skinBlend = resident.skinBlend ?: continue
			skinBlend.sourceBase = nextBase
			nextBase += skinBlend.plan.blockSize
		}

		if (nextBase == 0) {
			influencePositions.dispose()

			return
		}

		influencePositions.ensureCapacity(nextBase)
		positionStoreStale = true
	}

	/**
	 * Frees one resident drawable's device objects: its mesh and delta / control-point textures, and those of
	 * each influence the GPU deforms for it.  The atlas and any source-artwork texture are shared across
	 * drawables and stay.  Must run with the device's context current.
	 *
	 * @param GpuDrawable gpuDrawable The resident drawable to free.
	 */
	private fun deleteDrawable(gpuDrawable: GpuDrawable) {
		device.destroyMesh(gpuDrawable.mesh)
		device.destroyTexture(gpuDrawable.deltaTexture)
		gpuDrawable.cpTexture?.let { device.destroyTexture(it) }

		for (influence in gpuDrawable.skinBlend?.influences.orEmpty()) {
			if (influence != null) {
				device.destroyMesh(influence.mesh)
				device.destroyTexture(influence.deltaTexture)
				influence.cpTexture?.let { texture -> device.destroyTexture(texture) }
			}
		}
	}

	/**
	 * Fits the position store to a layout's vertex count: frees it when no mesh is placed, replaces it with
	 * a larger one when the layout outgrows it (the new store is behind every pose, so it is marked stale),
	 * and otherwise keeps it, larger than needed.  Must run with the device's context current.
	 *
	 * @param Int vertexCount The layout's total vertex count.
	 */
	private fun fitPositionStore(vertexCount: Int) {
		if (vertexCount == 0) {
			positionStore?.let { store -> device.destroyDeformedPositionStore(store) }
			positionStore = null
			positionStoreCapacity = 0

			return
		}

		if (vertexCount > positionStoreCapacity) {
			positionStore?.let { store -> device.destroyDeformedPositionStore(store) }
			positionStore = device.createDeformedPositionStore(vertexCount)
			positionStoreCapacity = vertexCount
			positionStoreStale = true
		}
	}

	/**
	 * Rebuilds the two-way glue partner map the composite bounds walk unions across.
	 *
	 * @param PuppetModel fromModel The model whose glues pair the partners.
	 */
	private fun rebuildGluePartners(fromModel: PuppetModel) {
		if (fromModel.glues.isEmpty()) {
			gluePartnersById = emptyMap()

			return
		}

		val partners = HashMap<DrawableId, MutableList<DrawableId>>()

		for ((glueIndex, glue) in fromModel.glues.withIndex()) {
			// Glues past MAX_GLUES render unwelded (resolvePose / planPositionStoreLayout skip them by the same
			// index), so their partners move nothing - don't union those extents into the bounds.
			if (glueIndex >= MAX_GLUES) {
				break
			}

			partners.getOrPut(glue.meshA) { ArrayList() }.add(glue.meshB)
			partners.getOrPut(glue.meshB) { ArrayList() }.add(glue.meshA)
		}

		gluePartnersById = partners
	}
}