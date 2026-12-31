package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshTopology
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeLayout
import org.umamo.runtime.model.backFacingOf
import org.umamo.runtime.model.boneId
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.drawableId
import org.umamo.ui.transform.BoneWorldGeometry
import org.umamo.ui.transform.DrawableWorldGeometry
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.LatticeWorldGeometry
import org.umamo.ui.transform.OwnerWorldGeometry
import org.umamo.ui.transform.captureBoneWorlds
import org.umamo.ui.transform.captureEditModeMeshes
import org.umamo.ui.transform.captureLatticeWorlds
import org.umamo.ui.transform.elementEditStage
import org.umamo.ui.viewport.gizmo.BackFacingElements
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry

/**
 * One owner an Edit or Pose session shapes, as the 2D overlay picks and transforms it at the stage it edits at: a
 * drawable's mesh ([EditMeshGeometry]) at rest, a warp's lattice ([EditLatticeGeometry]) at rest or at the pose, or a
 * bone's head and tail ([EditBoneGeometry]) at rest.
 */
internal sealed interface EditOwnerGeometry {
	/** The owning drawable, warp, or bone. */
	val owner: ElementOwner

	/** Its world capture, which a transform of it moves and inverts. */
	val worldGeometry: OwnerWorldGeometry

	/** Its vertices, edges, and faces: a mesh's triangles, or a lattice's points, grid lines, and cells. */
	val topology: ElementTopology

	/** Its vertices in world space at the stage's pose, interleaved x, y. */
	val worldPosed: FloatArray

	/** The geometry-source-agnostic view the shared element queries take. */
	val gizmo: GizmoMeshGeometry

	/**
	 * [gizmo] as an area's picks see it under [pick]: marking the elements that face away from the viewer, a deep
	 * lattice's, which a click passes over for any other within reach, or for good where the area hides them.  A mesh
	 * has no depth, so for it this is always [gizmo].
	 *
	 * @param BackFacingPick pick How the area picks what faces away.
	 * @return GizmoMeshGeometry The geometry the area's picks take.
	 */
	fun gizmoFor(pick: BackFacingPick): GizmoMeshGeometry = gizmo
}

/** How an area's picks treat the elements of a lattice that face away from the viewer, as its overlays draw them. */
internal enum class BackFacingPick {
	/** Treated as any other element, so the area draws them like the rest. */
	Plain,

	/** Passed over for front-facing elements within reach and ignored by armed brushes; dimmed by the area. */
	FrontFirst,

	/** Never picked, boxed, or painted: the area dims them to nothing. */
	FrontOnly,
}

/**
 * One session mesh's live geometry at the neutral pose, wrapping its [DrawableWorldGeometry] with its
 * mesh and topology.  Reuses [DrawableWorldGeometry.worldToRest] to invert transformed world
 * shapes back onto the rest arrays.
 *
 * @property DrawableWorldGeometry worldGeometry The drawable's rest / displayed / world geometry and inverse.
 * @property DrawableMesh          mesh          The drawable's live mesh (positions, localPositions, uvs, indices).
 */
internal class EditMeshGeometry(
	override val worldGeometry: DrawableWorldGeometry,
	val mesh: DrawableMesh,
) : EditOwnerGeometry {
	override val owner: ElementOwner = ElementOwner.Drawable(worldGeometry.drawableId)

	/** The mesh's vertices, edges, and faces; its edges are built on first use. */
	override val topology: ElementTopology = ElementTopology.ofMesh(mesh)

	/** The drawable this geometry belongs to. */
	val drawableId: DrawableId get() = worldGeometry.drawableId

	/** The local-to-world deformer-chain projection. */
	val mapping: ParentSpaceMapping get() = worldGeometry.mapping

	/** The local rest shape the movement transfer anchors on (the base + the neutral keyform blend). */
	val displayed: FloatArray get() = worldGeometry.displayed

	/** The displayed shape projected to world space. */
	override val worldPosed: FloatArray get() = worldGeometry.world

	override val gizmo = GizmoMeshGeometry(owner, topology, worldGeometry.world)

	/**
	 * Inverts a transformed world shape back onto the rest arrays.
	 *
	 * @param FloatArray transformedWorld The reshaped world positions.
	 * @param Set<Int>   indices          The vertices the transform touched.
	 * @return MeshRestPositions The new canvas mesh and base (fresh arrays).
	 */
	fun worldToRest(transformedWorld: FloatArray, indices: Set<Int>): MeshRestPositions = worldGeometry.worldToRest(transformedWorld, indices)
}

/**
 * One session lattice's geometry at its stage, holding the warp's lattice as that pose draws it with its points, grid lines,
 * and cells.
 *
 * @property LatticeWorldGeometry worldGeometry The lattice's capture.
 */
internal class EditLatticeGeometry(
	override val worldGeometry: LatticeWorldGeometry,
) : EditOwnerGeometry {
	override val owner: ElementOwner get() = worldGeometry.owner

	/** The lattice's layout. */
	private val layout = WarpLatticeLayout(worldGeometry.lattice.rows, worldGeometry.lattice.columns)

	override val topology: ElementTopology = ElementTopology.ofLattice(layout)

	override val worldPosed: FloatArray get() = worldGeometry.world

	override val gizmo = GizmoMeshGeometry(owner, topology, worldGeometry.world)

	/** What faces away at the lattice's depth, measured once on first use, or null when nothing does. */
	private val backFacing: BackFacingElements? by lazy(LazyThreadSafetyMode.NONE) {
		layout.backFacingOf(worldGeometry.world, worldGeometry.depth)?.let { back -> BackFacingElements(back.points, back.edgesIn(layout, topology), back.cells) }
	}

	/** [gizmo] with the back marked for a click to pass over, or [gizmo] itself when nothing faces away. */
	private val frontFirstGizmo: GizmoMeshGeometry by lazy(LazyThreadSafetyMode.NONE) {
		backFacing?.let { back -> GizmoMeshGeometry(owner, topology, worldGeometry.world, back) } ?: gizmo
	}

	/** [gizmo] with the back marked hidden, or [gizmo] itself when nothing faces away. */
	private val frontOnlyGizmo: GizmoMeshGeometry by lazy(LazyThreadSafetyMode.NONE) {
		backFacing?.let { back -> GizmoMeshGeometry(owner, topology, worldGeometry.world, BackFacingElements(back.vertices, back.edges, back.faces, hidden = true)) } ?: gizmo
	}

	override fun gizmoFor(pick: BackFacingPick): GizmoMeshGeometry =
		when (pick) {
			BackFacingPick.Plain -> gizmo
			BackFacingPick.FrontFirst -> frontFirstGizmo
			BackFacingPick.FrontOnly -> frontOnlyGizmo
		}
}

/**
 * One session bone's geometry at its stage, holding its head and tail as that pose draws them with the edge between
 * them.
 *
 * @property BoneWorldGeometry worldGeometry The bone's capture.
 */
internal class EditBoneGeometry(
	override val worldGeometry: BoneWorldGeometry,
) : EditOwnerGeometry {
	override val owner: ElementOwner get() = worldGeometry.owner

	override val topology: ElementTopology = ElementTopology.ofBone()

	override val worldPosed: FloatArray get() = worldGeometry.world

	override val gizmo = GizmoMeshGeometry(owner, topology, worldGeometry.world)
}

/**
 * Snapshot of the session owners' geometry and the state it was captured from, allowing callers to detect
 * staleness between a commit and the next recomposition.
 *
 * @property PuppetModel             model      The captured model.
 * @property List<ElementOwner>      owners     The captured session owners.
 * @property ElementEditStage        stage      The edit stage at capture time.
 * @property List<EditOwnerGeometry> geometries Geometry for each owner drawn at [stage] ([editOwnerGeometries]).
 */
internal class EditGeometryCapture(
	val model: PuppetModel,
	val owners: List<ElementOwner>,
	val stage: ElementEditStage,
	val geometries: List<EditOwnerGeometry>,
) {
	/**
	 * Whether this capture still matches [session]'s current model, owners, and edit stage.
	 *
	 * @param EditorSession session The session to check against.
	 * @return Boolean True if this capture is still current.
	 */
	fun isCurrentFor(session: EditorSession): Boolean {
		val stageNow = session.elementEditStage()

		return model === session.model.value && owners == session.meshSelection.value.owners && stage.pose == stageNow.pose && stage.formOverrides == stageNow.formOverrides
	}
}

/**
 * Captures the current editable owner geometry for [session].
 *
 * @param EditorSession session The session to capture from.
 * @return EditGeometryCapture The captured geometry snapshot.
 */
internal fun captureEditGeometry(session: EditorSession): EditGeometryCapture {
	val model = session.model.value
	val owners = session.meshSelection.value.owners
	val stage = session.elementEditStage()

	return EditGeometryCapture(model, owners, stage, editOwnerGeometries(model, owners, stage))
}

/**
 * Each session owner's geometry at [stage], in the session's order: a drawable's through [editMeshGeometries] (a mesh
 * session is always at rest), a warp's lattice or a bone as the stage's pose draws it.  An owner that cannot be drawn
 * there (a hidden ancestor, a lattice or a bone the pose leaves unkeyed) is skipped, so an empty result is a real
 * state.
 *
 * @param PuppetModel        model  The model to project.
 * @param List<ElementOwner> owners The session's owners.
 * @param ElementEditStage   stage  Where the session edits.
 * @return List<EditOwnerGeometry> The per-owner geometry, skipping what cannot be projected.
 */
internal fun editOwnerGeometries(
	model: PuppetModel,
	owners: List<ElementOwner>,
	stage: ElementEditStage = ElementEditStage.Rest,
): List<EditOwnerGeometry> {
	val meshById = editMeshGeometries(model, owners.mapNotNull { owner -> owner.drawableId }).associateBy { geometry -> geometry.owner }
	// One bake of every session lattice's chain, and one of every session bone's.
	val latticeById = captureLatticeWorlds(model, owners.mapNotNull { owner -> owner.deformerId }, stage).associateBy { capture -> capture.owner }
	val boneById = captureBoneWorlds(model, owners.mapNotNull { owner -> owner.boneId }, stage).associateBy { capture -> capture.owner }

	return owners.mapNotNull { owner ->
		when (owner) {
			is ElementOwner.Drawable -> meshById[owner]
			is ElementOwner.Deformer -> latticeById[owner]?.let { capture -> EditLatticeGeometry(capture) }
			is ElementOwner.Bone -> boneById[owner]?.let { capture -> EditBoneGeometry(capture) }
		}
	}
}

/**
 * Each session mesh's geometry at the constant neutral pose Edit mode is pinned to, as [captureEditModeMeshes]
 * captures it, with each mesh's topology.  A drawable that cannot be drawn (a hidden ancestor) is skipped, so an
 * empty result is a real state, not a failure.
 *
 * @param PuppetModel      model       The model to project.
 * @param List<DrawableId> drawableIds The session's mesh selection.
 * @return List<EditMeshGeometry> The per-mesh geometry, skipping what cannot be projected.
 */
internal fun editMeshGeometries(model: PuppetModel, drawableIds: List<DrawableId>): List<EditMeshGeometry> =
	captureEditModeMeshes(model, drawableIds).map { captured ->
		EditMeshGeometry(
			worldGeometry = captured.geometry,
			mesh = captured.mesh,
		)
	}