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

/**
 * GPU-resident drawables, the shared deformed-position store, and per-pose state stamping.
 * Applies decisions from [planPositionStoreLayout], [diffModel], and [resolvePose] as [RenderDevice] calls.
 * Render thread only; every call except construction and empty [applyPose] requires a current context.
 *
 * @property RenderDevice device Backend owning the residents and position store.
 */
internal class DrawableResidency(
	private val device: RenderDevice,
) {
	/** Resident drawables by id in upload order. */
	var residents: Map<DrawableId, GpuDrawable> = emptyMap()
		private set

	/** Cached map of resident drawables with triangles (`indexCount > 0`), rebuilt when [residents] changes. */
	var renderableById: Map<DrawableId, Boolean> = emptyMap()
		private set

	/** Residents deformed into [positionStore] in pass 1 ([StoreFill.Deform]). */
	var capturedResidents: List<GpuDrawable> = emptyList()
		private set

	/** Residents whose skinned positions fill [positionStore] from the CPU ([StoreFill.Skin]). */
	var skinnedResidents: List<GpuDrawable> = emptyList()
		private set

	/** Bidirectional glue weld partners per drawable, used to expand composite scissor bounds. */
	var gluePartnersById: Map<DrawableId, List<DrawableId>> = emptyMap()
		private set

	/** Shared deformed-position store, or null when no mesh uses it. */
	var positionStore: DeformedPositionStore? = null
		private set

	// Grow-only capacity in vertices.
	private var positionStoreCapacity = 0

	/** Active position-store layout (regions, fill modes, and weld attributes). */
	var storeLayout: PositionStoreLayout = PositionStoreLayout.EMPTY
		private set

	/** Per-glue weld intensity by glue index, updated in place by [resolvePose]. */
	val glueIntensities: FloatArray = FloatArray(MAX_GLUES) { 1f }

	/** True when [positionStore] needs refilling or re-capturing before the next draw. */
	var positionStoreStale: Boolean = true

	/**
	 * Lays out the position store and uploads static data for every drawable in [model].
	 * Requires a current context.
	 *
	 * @param PuppetModel     model             Model to upload.
	 * @param List<Parameter> defaultParameters Parameters supplying blend-shape baking defaults.
	 * @param Function        atlasTextureOf    Returns a drawable's atlas page texture, or null.
	 */
	fun uploadAll(model: PuppetModel, defaultParameters: List<Parameter>, atlasTextureOf: (Drawable) -> GpuTexture?) {
		val warpDeformerIds = model.deformers.filterIsInstance<Deformer.Warp>().map { it.id }.toSet()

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
		rebuildGluePartners(model)
	}

	/**
	 * Reconciles GPU residency from [residentModel] to [newModel] using [diffModel].
	 *
	 * @param PuppetModel residentModel  Model matching current GPU residents (supplies blend-shape baking defaults).
	 * @param PuppetModel newModel       Updated model.
	 * @param Function    atlasTextureOf Returns a drawable's atlas page texture, or null.
	 * @pre Call before replacing the caller's current model reference.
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
						// Weld attributes, store region, and fill mode are fixed at upload time.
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
					existing.blendMode = action.drawable.blendMode
					existing.alphaBlendMode = action.drawable.alphaBlendMode
					existing.culling = action.drawable.culling
					existing.maskIds = action.drawable.maskedBy
					existing.invertMask = action.drawable.invertMask
					// Re-stamp in case new atlas pages arrived before this model update.
					existing.atlasTexture = atlasTextureOf(action.drawable)
					action.positions?.let {
						device.updateMeshPositions(existing.mesh, it)
						existing.boundsBase = it
					}
					existing.boundsSkin = action.drawable.skin
					action.uvs?.let { device.updateMeshUvs(existing.mesh, it) }
				}
			}
		}

		for (drawableId in diff.removed) {
			residents[drawableId]?.let { deleteDrawable(it) }
		}

		residents = reconciled
		capturedResidents = reconciled.values.filter { resident -> resident.storeFill == StoreFill.Deform }
		skinnedResidents = reconciled.values.filter { resident -> resident.storeFill == StoreFill.Skin }
		renderableById = reconciled.mapValues { (_, resident) -> resident.indexCount > 0 }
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

			// Upload warp control points once per pose change to avoid per-frame texture churn and flicker on d3d12/Mesa.
			if (parentWorld is WarpWorld && gpuDrawable.cpTexture != null) {
				device.updateFloatTexture(gpuDrawable.cpTexture, parentWorld.cols + 1, parentWorld.rows + 1, parentWorld.controlPoints)
			}

			gpuDrawable.opacity = posedDrawable.opacity
			gpuDrawable.multiplyColor = posedDrawable.multiplyColor
			gpuDrawable.screenColor = posedDrawable.screenColor
			gpuDrawable.blend = posedDrawable.blend
			gpuDrawable.skin = posedDrawable.skin
			gpuDrawable.visible = true
		}
	}

	/**
	 * Uploads CPU-blended world positions for each posed skinned resident when [positionStoreStale] is set,
	 * caching them on the resident for [storeMeshPositions].  Requires a current context when skinned
	 * meshes are resident.
	 *
	 * @param PuppetModel model Model matching current residents.
	 */
	fun fillSkinnedPositions(model: PuppetModel) {
		val store = positionStore ?: return

		if (!positionStoreStale || skinnedResidents.isEmpty()) {
			return
		}

		for (drawable in model.drawables) {
			val binding = drawable.skin ?: continue
			val resident = residents[drawable.id] ?: continue
			val skinInputs = resident.skin
			val mesh = drawable.mesh

			// Skip unposed or hidden residents whose skin inputs are missing or stale.
			if (resident.storeFill != StoreFill.Skin || !resident.visible || skinInputs == null || mesh == null || mesh.vertexCount != resident.vertexCount) {
				continue
			}

			val positions = deformSkinnedMeshWorld(drawable, mesh, binding, resident.corners, resident.parentWorld, resident.blend, skinInputs)
			resident.skinnedPositions = positions
			device.updateDeformedPositions(store, resident.storeBaseOffset, positions)
		}
	}

	/**
	 * Creates a lazy CPU view of the position store's meshes at the current pose.
	 *
	 * @param PuppetModel model Model matching current residents.
	 * @return StoreMeshPositions Per-mesh position lookup.
	 * @pre [fillSkinnedPositions] has run for the current pose.
	 */
	fun storeMeshPositions(model: PuppetModel): StoreMeshPositions = StoreMeshPositions(model, residents, storeLayout, glueIntensities)

	/**
	 * Frees all resident GPU objects and the position store.  Requires a current context.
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
		renderableById = emptyMap()
	}

	/**
	 * Uploads static GPU data for [drawable], or returns null if it has no renderable geometry and no glue entry.
	 * Requires a current context.
	 *
	 * @param Drawable            drawable          Model drawable.
	 * @param PositionStoreLayout storeLayout       Active position-store layout.
	 * @param Set<DeformerId>     warpDeformerIds   Warp deformer ids in the model.
	 * @param List<Parameter>     defaultParameters Parameters supplying blend-shape baking defaults.
	 * @param Function            atlasTextureOf    Returns a drawable's atlas page texture, or null.
	 * @return GpuDrawable? Uploaded resident, or null.
	 */
	private fun uploadDrawable(
		drawable: Drawable,
		storeLayout: PositionStoreLayout,
		warpDeformerIds: Set<DeformerId>,
		defaultParameters: List<Parameter>,
		atlasTextureOf: (Drawable) -> GpuTexture?,
	): GpuDrawable? {
		val mesh = drawable.mesh ?: return null
		// Unkeyed drawables upload a single zero-delta column so they still render at rest.
		val grid = drawable.geometryGrid

		if (mesh.localPositions.isEmpty()) {
			return null
		}

		val weldAttributes = storeLayout.attributesById[drawable.id]
		val storeFill = storeLayout.fillById[drawable.id]

		if (storeFill == null && mesh.indices.isEmpty()) {
			return null
		}

		val cellCount = keyformCellCount(grid)
		val vertexCount = mesh.localPositions.size / 2
		// Shared between delta-texel baking and composite bounds evaluation.
		val cells = if (grid != null) cellsByLinearIndex(grid) else emptyMap()
		// Blend-shape delta columns follow the grid cells.
		val blendLayout = blendColumnLayout(drawable, cellCount)
		val texels =
			if (blendLayout.blendColumnCount > 0) {
				buildDeltaTexelsWithBlend(grid, drawable, PoseParameters(defaultParameters, emptyMap()).defaultValue, vertexCount, blendLayout, cells)
			} else {
				buildDeltaTexels(grid, vertexCount, cellCount, cells)
			}
		val deltaTexture =
			device.createFloatTexture(cellCount + blendLayout.blendColumnCount, vertexCount, TextureFilter.Nearest, texels)
		val gpuMesh = device.createMesh(MeshSpec(mesh.localPositions, mesh.uvs, mesh.indices, weldAttributes))
		// 1x1 placeholder overwritten by updateFloatTexture on pose updates.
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
			boundsSkin = drawable.skin,
		)
	}

	/**
	 * Frees a resident's mesh, delta texture, and control-point texture.  Shared atlas and layer textures
	 * remain alive.  Requires a current context.
	 *
	 * @param GpuDrawable gpuDrawable Resident to free.
	 */
	private fun deleteDrawable(gpuDrawable: GpuDrawable) {
		device.destroyMesh(gpuDrawable.mesh)
		device.destroyTexture(gpuDrawable.deltaTexture)
		gpuDrawable.cpTexture?.let { device.destroyTexture(it) }
	}

	/**
	 * Grows or frees the position store to accommodate [vertexCount] vertices.  Requires a current context.
	 *
	 * @param Int vertexCount Required vertex capacity.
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
			// Glues past MAX_GLUES render unwelded in resolvePose and planPositionStoreLayout.
			if (glueIndex >= MAX_GLUES) {
				break
			}

			partners.getOrPut(glue.meshA) { ArrayList() }.add(glue.meshB)
			partners.getOrPut(glue.meshB) { ArrayList() }.add(glue.meshA)
		}

		gluePartnersById = partners
	}
}