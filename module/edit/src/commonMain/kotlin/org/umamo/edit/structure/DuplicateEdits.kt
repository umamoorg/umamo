package org.umamo.edit.structure

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DrawableChange
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.boneId
import org.umamo.runtime.model.unsuffixed
import org.umamo.runtime.model.unsuffixedId
import org.umamo.runtime.model.withDerivedRenderRoot

/**
 * Duplicates one whole drawable (Object-mode Shift+D): the copy takes the next free number on its source's id
 * ("_NNN") and name (".NNN"), its own position arrays, and its source's forms shared by reference (a later edit copies on write),
 * and sits immediately after its source in the org tree.  It joins no glue: glues reference meshes by id, so a
 * fresh id welds nothing.
 *
 * @param DrawableId id The drawable to duplicate.
 * @return Pair<PuppetModel, DrawableId>? The edited model and the copy's id, or null when the source
 *   is missing or carries no mesh.
 */
fun PuppetModel.withDrawableDuplicated(id: DrawableId): Pair<PuppetModel, DrawableId>? {
	val source = drawables.firstOrNull { candidate -> candidate.id == id } ?: return null
	val mesh = source.mesh ?: return null
	val copyId = uniqueDuplicateId(id)
	val copy =
		source.copy(
			id = copyId,
			name = uniqueDuplicateName(source.name),
			mesh = duplicatedMesh(mesh),
			skin = source.skin?.let(::duplicatedSkin),
			geometryGrid =
				source.geometryGrid?.let { grid ->
					KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, cell.form) })
				},
			// The atlas mapping is keyed by the source format's ids, so the copy resolves its texture
			// through its source (or the original, when duplicating a duplicate).
			textureSourceId = source.textureSourceId ?: source.id,
		)

	// Insert the copy immediately after its source, in whichever child list holds it.
	var placed = false

	/**
	 * Inserts the copy right after its source, in the one child list that holds the source.
	 *
	 * @param List<OrgChild> children A child list that may hold the source.
	 * @return List<OrgChild> The list with the copy inserted, or the list itself.
	 */
	fun insertAfterSource(children: List<OrgChild>): List<OrgChild> {
		if (placed) {
			return children
		}

		val sourceIndex = children.indexOfFirst { child -> child is OrgChild.Drawable && child.id == id }

		if (sourceIndex < 0) {
			return children
		}

		placed = true

		return children.toMutableList().apply { add(sourceIndex + 1, OrgChild.Drawable(copyId)) }
	}
	val newRootChildren = insertAfterSource(rootChildren)
	val newParts = parts.map { part -> if (placed) part else part.copy(children = insertAfterSource(part.children)) }
	val finalRootChildren = if (placed) newRootChildren else newRootChildren + OrgChild.Drawable(copyId)
	val edited =
		copy(
			drawables = drawables + copy,
			parts = newParts,
			rootChildren = finalRootChildren,
		)

	return edited.withDerivedRenderRoot().let { derived -> derived to copyId }
}

/*
 * A copy is numbered from its source's base ([unsuffixed], [unsuffixedId]), so a copy of d.001 is d.002.  Numbering
 * the whole name would make it d.001.001, and a name copied again and again would only ever grow.
 */

/**
 * The first free "_NNN" form of the base of drawable id [id] ([unsuffixedId], [firstFreeSuffixedId]).
 *
 * @param DrawableId id The source id.
 * @return DrawableId The unique copy id.
 */
private fun PuppetModel.uniqueDuplicateId(id: DrawableId): DrawableId =
	DrawableId(firstFreeSuffixedId(unsuffixedId(id.raw)) { candidate -> drawables.any { drawable -> drawable.id.raw == candidate } })

/**
 * The first free ".NNN" form of the base of drawable name [name] ([unsuffixed], [firstFreeSuffixed]).
 *
 * @param String name The source display name.
 * @return String The unique copy name.
 */
private fun PuppetModel.uniqueDuplicateName(name: String): String = firstFreeSuffixed(unsuffixed(name)) { candidate -> drawables.any { drawable -> drawable.name == candidate } }

/**
 * The first free "_NNN" form of the base of deformer id [id] ([unsuffixedId], [firstFreeSuffixedId]).
 *
 * @param DeformerId id The source id.
 * @return DeformerId The unique copy id.
 */
private fun PuppetModel.uniqueDuplicateDeformerId(id: DeformerId): DeformerId =
	DeformerId(firstFreeSuffixedId(unsuffixedId(id.raw)) { candidate -> deformers.any { deformer -> deformer.id.raw == candidate } })

/**
 * The first free ".NNN" form of the base of deformer name [name] ([unsuffixed], [firstFreeSuffixed]).
 *
 * @param String name The source display name.
 * @return String The unique copy name.
 */
private fun PuppetModel.uniqueDuplicateDeformerName(name: String): String = firstFreeSuffixed(unsuffixed(name)) { candidate -> deformers.any { deformer -> deformer.name == candidate } }

/**
 * Duplicates one deformer, a warp or a bone (Object-mode Shift+D): the copy takes the next free number on its
 * source's id ("_NNN") and name (".NNN") and the same forms - its keyform grid re-wrapped, the form payloads and blend shapes shared by
 * reference (immutable in practice; a later edit copy-on-writes them) - under the same parent, right after its source
 * in the deformer list.  What the source carries is not copied with it.
 *
 * @param DeformerId id The deformer to duplicate.
 * @return Pair<PuppetModel, DeformerId>? The edited model and the copy's id, or null when the model holds no deformer
 *   by that id.
 */
fun PuppetModel.withDeformerDuplicated(id: DeformerId): Pair<PuppetModel, DeformerId>? {
	val sourceIndex = deformers.indexOfFirst { candidate -> candidate.id == id }
	val source = deformers.getOrNull(sourceIndex) ?: return null
	val copyId = uniqueDuplicateDeformerId(id)
	val copyName = uniqueDuplicateDeformerName(source.name)
	val copy: Deformer =
		when (source) {
			is Deformer.Warp -> source.copy(id = copyId, name = copyName, geometryGrid = source.geometryGrid?.withCellsRewrapped())
			is Deformer.Rotation -> source.copy(id = copyId, name = copyName, geometryGrid = source.geometryGrid?.withCellsRewrapped())
		}

	return copy(deformers = deformers.toMutableList().apply { add(sourceIndex + 1, copy) }) to copyId
}

/**
 * This grid in cells of its own, each holding the form its source's cell holds, so a later write to one cell of a
 * copy never reaches the grid it was copied from.
 *
 * @return KeyformGrid<TForm> The re-wrapped grid.
 */
private fun <TForm> KeyformGrid<TForm>.withCellsRewrapped(): KeyformGrid<TForm> = KeyformGrid(axes, cells.map { cell -> KeyformCell(cell.coordinate, cell.form) })

/**
 * A copy of [mesh] with its own position arrays, so moving the duplicate never moves the original; a mesh whose
 * canvas and keyform-space positions are one shared array stays shared in the copy.
 *
 * @param DrawableMesh mesh The mesh to copy.
 * @return DrawableMesh The copy.
 */
private fun duplicatedMesh(mesh: DrawableMesh): DrawableMesh {
	val positions = mesh.positions.copyOf()
	val localPositions = if (mesh.localPositions === mesh.positions) positions else mesh.localPositions.copyOf()

	return DrawableMesh(positions, localPositions, mesh.uvs, mesh.indices)
}

/**
 * A copy of [skin] with its own rest position arrays and offset cells, as [duplicatedMesh] gives a copy its own
 * positions, so moving the duplicate never moves the original.  Members and weights stay shared, as a mesh's
 * uvs and indices do.
 *
 * @param SkinBinding skin The skin to copy.
 * @return SkinBinding The copy.
 */
private fun duplicatedSkin(skin: SkinBinding): SkinBinding =
	SkinBinding(
		skin.influences.map { influence ->
			SkinInfluence(influence.deformerId, influence.vertices, influence.weights, influence.restPositions.copyOf(), influence.offsetGrid?.withCellsRewrapped())
		},
	)

/**
 * Duplicates every selected meshed drawable, warp, and bone (Object-mode Shift+D) as ONE undo step, keeping the
 * hierarchy among the copies ([withCopiesReparented]), and selects the copies so the caller's following Grab pulls
 * them away under the pointer, Blender-style.
 *
 * @return List<SelectionTarget> The created copies (empty when nothing was eligible).
 */
fun EditorSession.duplicateSelectedObjects(): List<SelectionTarget> {
	if (mode.value != EditorMode.Object) {
		return emptyList()
	}

	val source = model.value
	val selected = selection.value
	var newModel = source
	val drawableCopies = LinkedHashMap<DrawableId, DrawableId>()
	val deformerCopies = LinkedHashMap<DeformerId, DeformerId>()

	for (target in selected.targets) {
		when (target) {
			is SelectionTarget.Drawable -> {
				val (edited, copyId) = newModel.withDrawableDuplicated(target.id) ?: continue
				newModel = edited
				drawableCopies[target.id] = copyId
			}

			is SelectionTarget.Deformer -> {
				val (edited, copyId) = newModel.withDeformerDuplicated(target.id) ?: continue
				newModel = edited
				deformerCopies[target.id] = copyId
			}

			is SelectionTarget.Part -> {}
		}
	}

	if (drawableCopies.isEmpty() && deformerCopies.isEmpty()) {
		return emptyList()
	}

	newModel = newModel.withCopiesReparented(drawableCopies.values.toSet(), deformerCopies)
	val copies =
		drawableCopies.values.map { copyId -> SelectionTarget.Drawable(copyId) } +
			deformerCopies.values.map { copyId -> SelectionTarget.Deformer(copyId) }
	val activeCopy =
		when (val active = selected.active) {
			is SelectionTarget.Drawable -> drawableCopies[active.id]?.let { copyId -> SelectionTarget.Drawable(copyId) }
			is SelectionTarget.Deformer -> deformerCopies[active.id]?.let { copyId -> SelectionTarget.Deformer(copyId) }
			else -> null
		} ?: copies.last()
	val newSelection = Selection(copies.toSet(), activeCopy)
	elementMemory.rememberActiveOwnerOf(newModel, newSelection)
	commitStep(DrawableChange.Duplicate(drawableCopies.values.toList(), deformerCopies.values.toList()), model = newModel, selection = newSelection)

	return copies
}

/**
 * Duplicates the bones of the Edit session whose head and tail are both selected (Edit-mode Shift+D over bones) as
 * ONE undo step, keeping the hierarchy among the copies, and leaves the copies' points selected so the caller's
 * following Grab pulls them away under the pointer.  The copies join the session and the object selection.  With no
 * bone whole in the selection it says so near the cursor and copies nothing: half a bone is not a bone.
 *
 * @return Boolean True when copies were made.
 */
fun EditorSession.duplicateSelectedBones(): Boolean {
	val session = meshSelection.value

	if (mode.value != EditorMode.Edit || !session.editsBones) {
		return false
	}

	val wholeBone = setOf<MeshElement>(MeshElement.Vertex(BONE_HEAD_VERTEX), MeshElement.Vertex(BONE_TAIL_VERTEX))
	var newModel = model.value
	val copies = LinkedHashMap<DeformerId, DeformerId>()

	for (boneId in session.boneIds) {
		if (!session.elementsOf(ElementOwner.Bone(boneId)).containsAll(wholeBone)) {
			continue
		}

		val (edited, copyId) = newModel.withDeformerDuplicated(boneId) ?: continue
		newModel = edited
		copies[boneId] = copyId
	}

	if (copies.isEmpty()) {
		emitNotice("notice.edit.boneDuplicateNeedsWhole", NoticePlacement.NearCursor)

		return false
	}

	newModel = newModel.withCopiesReparented(emptySet(), copies)
	val activeCopyId = session.activeOwner?.boneId?.let { activeId -> copies[activeId] } ?: copies.values.last()
	val copyOwners = copies.values.map { copyId -> ElementOwner.Bone(copyId) }
	val newSelection = Selection(selection.value.targets + copies.values.map { copyId -> SelectionTarget.Deformer(copyId) }, SelectionTarget.Deformer(activeCopyId))
	elementMemory.rememberActiveOwnerOf(newModel, newSelection)
	commitStep(
		DrawableChange.Duplicate(emptyList(), copies.values.toList()),
		model = newModel,
		selection = newSelection,
		meshSelection =
			MeshSelection(
				owners = session.owners + copyOwners,
				activeOwner = ElementOwner.Bone(activeCopyId),
				selectMode = MeshSelectMode.Vertex,
				elementsByOwner = copyOwners.associateWith { wholeBone },
				activeElement = ActiveMeshElement(ElementOwner.Bone(activeCopyId), MeshElement.Vertex(BONE_TAIL_VERTEX)),
			),
	)

	return true
}

/**
 * This model with the hierarchy among a duplicate's copies kept.  A copy whose source's parent deformer was copied as
 * well moves under that parent's copy, and every other copy keeps its source's parent.  A drawable copy's skin
 * likewise moves each influence of a copied deformer to that deformer's copy.
 *
 * @param Set<DrawableId>             drawableCopyIds The drawable copies.
 * @param Map<DeformerId, DeformerId> deformerCopies  Each copied deformer's copy, by source.
 * @return PuppetModel The model with the copies re-parented.
 */
private fun PuppetModel.withCopiesReparented(drawableCopyIds: Set<DrawableId>, deformerCopies: Map<DeformerId, DeformerId>): PuppetModel {
	val deformerCopyIds = deformerCopies.values.toSet()

	return copy(
		drawables =
			drawables.map { drawable ->
				if (drawable.id !in drawableCopyIds) {
					return@map drawable
				}

				val parentCopy = drawable.parentDeformerId?.let { parentId -> deformerCopies[parentId] }
				val binding = drawable.skin
				val skinCopy =
					if (binding != null && binding.influences.any { influence -> influence.deformerId in deformerCopies }) {
						SkinBinding(
							binding.influences.map { influence ->
								val deformerCopy = deformerCopies[influence.deformerId]

								if (deformerCopy == null) influence else SkinInfluence(deformerCopy, influence.vertices, influence.weights, influence.restPositions, influence.offsetGrid)
							},
						)
					} else {
						binding
					}

				if (parentCopy == null && skinCopy === binding) drawable else drawable.copy(parentDeformerId = parentCopy ?: drawable.parentDeformerId, skin = skinCopy)
			},
		deformers =
			deformers.map { deformer ->
				val parentCopy = deformer.parent?.let { parentId -> deformerCopies[parentId] }

				if (deformer.id !in deformerCopyIds || parentCopy == null) {
					return@map deformer
				}

				when (deformer) {
					is Deformer.Warp -> deformer.copy(parent = parentCopy)
					is Deformer.Rotation -> deformer.copy(parent = parentCopy)
				}
			},
	)
}