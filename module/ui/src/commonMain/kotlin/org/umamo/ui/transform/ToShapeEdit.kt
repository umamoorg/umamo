package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.NoticePlacement
import org.umamo.edit.TargetShape
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.transform.DepthRotationSetup
import org.umamo.edit.transform.ModalCaptureSource
import org.umamo.edit.transform.PointsInDepth
import org.umamo.edit.transform.ShapePiece
import org.umamo.edit.transform.ShapeStart
import org.umamo.edit.transform.ToShapeSettings
import org.umamo.edit.transform.depthRotationSetup
import org.umamo.edit.transform.handDepthRotationTheShape
import org.umamo.edit.transform.shapePiecesOf
import org.umamo.edit.transform.shapedOwnerPoints
import org.umamo.edit.transform.shapedOwnerPositions
import org.umamo.edit.transform.toShapeParameters
import org.umamo.edit.transform.toShapeSettingsOf
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.latticeDepthOf
import org.umamo.runtime.model.valuesFor

/*
 * To Shape as a Pose-mode lattice edit: the selected points captured in world space at the pose, bent round a cylinder
 * or a sphere (the :edit math), and landed the way a snap lands - each owner's outcome folded by the drive's own fold,
 * the lattices held pending at the pose with the depth the bend gave them.  The step registers on the operation strip
 * with its Start From, Shape, Axis, Degrees, and Factor rows, whose reruns rebend the same frozen capture, so either
 * command can become the other after the fact.  Each run hands the depth rotation the depth of the shape's center and
 * the Unchanged surface, so the next R about the same pivot turns that shape.
 */

/**
 * One shape a To Shape bends the selected points from, with the pieces they bend in.
 *
 * @property Map<ElementOwner, OwnerWorldGeometry> geometryByOwner Each covered owner's frozen geometry in this shape, in capture order.
 * @property Map<ElementOwner, Set<Int>>           coveredByOwner  Each covered owner's covered points.
 * @property List<ShapePiece>                      pieces          The pieces of the selection, each bent about its own pivot.
 * @property ShapePiece                            depthPiece      The piece whose radius the depth rotation takes: the active owner's, else the first.
 * @property ElementEditStage                      stage           Where the geometry was captured, this shape's lattices in place.
 */
internal class ToShapeStart(
	val geometryByOwner: Map<ElementOwner, OwnerWorldGeometry>,
	val coveredByOwner: Map<ElementOwner, Set<Int>>,
	val pieces: List<ShapePiece>,
	val depthPiece: ShapePiece,
	val stage: ElementEditStage,
) {
	/**
	 * Whether bending onto [settings]' shape puts any point elsewhere than [shown] has it, in the plane or in depth.
	 *
	 * @param Map<ElementOwner, OwnerWorldGeometry> shown    The owners' geometry to compare with.
	 * @param ToShapeSettings                       settings The shape to wrap onto.
	 * @return Boolean True when some point lands somewhere new.
	 */
	fun landsAwayFrom(shown: Map<ElementOwner, OwnerWorldGeometry>, settings: ToShapeSettings): Boolean =
		geometryByOwner.any { (owner, geometry) ->
			val compared = shown[owner]

			when (geometry) {
				is DrawableWorldGeometry -> {
					!shapedOwnerPositions(owner, geometry.world, pieces, settings).contentEquals(compared?.world)
				}

				// A bone is two points on a line, with no surface to wrap.
				is BoneWorldGeometry -> {
					false
				}

				is LatticeWorldGeometry -> {
					val original = (compared as? LatticeWorldGeometry)?.let(::pointsOf)
					val shaped = shapedOwnerPoints(owner, pointsOf(geometry), pieces, settings)
					!shaped.positions.contentEquals(original?.positions) || !shaped.depths.contentEquals(original?.depths)
				}
			}
		}

	/**
	 * A lattice's captured points with their depths, one per point.
	 *
	 * @param LatticeWorldGeometry geometry The lattice.
	 * @return PointsInDepth The points.
	 */
	private fun pointsOf(geometry: LatticeWorldGeometry): PointsInDepth = PointsInDepth(geometry.world, geometry.depth.valuesFor(geometry.world.size / 2))

	/**
	 * One owner bent onto [settings]' shape: a mesh's new rest shape, or a lattice's points with their new depths.
	 *
	 * @param ElementOwner       owner    The owner.
	 * @param OwnerWorldGeometry geometry Its frozen geometry.
	 * @param ToShapeSettings    settings The shape to wrap onto.
	 * @return MeshJobOutcome The outcome.
	 */
	private fun shapedOutcome(
		owner: ElementOwner,
		geometry: OwnerWorldGeometry,
		settings: ToShapeSettings,
	): MeshJobOutcome {
		val covered = coveredByOwner[owner].orEmpty()

		return when (geometry) {
			is DrawableWorldGeometry -> {
				geometry.outcomeOf(shapedOwnerPositions(owner, geometry.world, pieces, settings), covered)
			}

			is LatticeWorldGeometry -> {
				val shaped = shapedOwnerPoints(owner, pointsOf(geometry), pieces, settings)
				geometry.outcomeOf(shaped.positions, covered, latticeDepthOf(shaped.depths))
			}

			is BoneWorldGeometry -> {
				geometry.outcomeOf(geometry.world, covered)
			}
		}
	}

	/**
	 * Bends this shape onto [settings]' and folds it onto [baseModel]: each mesh's new rest shape, and each lattice's
	 * points with their pending forms at the pose.
	 *
	 * @param ToShapeSettings settings  The shape to wrap onto.
	 * @param PuppetModel     baseModel The model the moved rest shapes fold onto.
	 * @return MeshDriveResult The drive, landed by [commitDrive] or [amendDrive].
	 */
	fun drive(settings: ToShapeSettings, baseModel: PuppetModel): MeshDriveResult {
		val outcomes = ArrayList<MeshJobOutcome>(geometryByOwner.size)
		val latticeMoved = LinkedHashMap<DeformerId, Set<Int>>()

		for ((owner, geometry) in geometryByOwner) {
			outcomes.add(shapedOutcome(owner, geometry, settings))

			when (geometry) {
				is DrawableWorldGeometry, is BoneWorldGeometry -> {}

				is LatticeWorldGeometry -> {
					latticeMoved[geometry.deformerId] = coveredByOwner[owner].orEmpty()
				}
			}
		}

		return foldDrive(baseModel, outcomes, latticeMoved, stage)
	}
}

/**
 * The selected points captured for a To Shape, in each shape its Start From row offers.  The strip's reruns replay it,
 * so it never reads the live model.
 *
 * @property ToShapeStart current     The shape shown when the To Shape ran.
 * @property ToShapeStart defaultForm The shape with the selected points at their default form; [current] itself when they
 *                                    are all there already.
 */
internal class ToShapeCapture(
	val current: ToShapeStart,
	val defaultForm: ToShapeStart,
) {
	/** Each covered mesh's covered vertices, which a mesh step names. */
	val movedIndicesByDrawable: Map<DrawableId, List<Int>>
		get() =
			current.geometryByOwner.values
				.filterIsInstance<DrawableWorldGeometry>()
				.associate { geometry -> geometry.drawableId to current.coveredByOwner[geometry.owner].orEmpty().toList() }

	/**
	 * The shape [settings] bends from.
	 *
	 * @param ToShapeSettings settings The settings.
	 * @return ToShapeStart The starting shape.
	 */
	fun startOf(settings: ToShapeSettings): ToShapeStart =
		when (settings.startFrom) {
			ShapeStart.CurrentShape -> current
			ShapeStart.DefaultForm -> defaultForm
		}

	/**
	 * Whether [settings] would move any point from where it is shown: a flat selection with no reach, or a factor of 0,
	 * bends nothing, though one starting from the default form may still go back to it.
	 *
	 * @param ToShapeSettings settings The shape to wrap onto.
	 * @return Boolean True when some point lands somewhere new.
	 */
	fun moves(settings: ToShapeSettings): Boolean = startOf(settings).landsAwayFrom(current.geometryByOwner, settings)

	/**
	 * Whether any strip setting can bend a point, tested with a full-turn sphere since it moves any point off the pivot.
	 *
	 * @return Boolean False for a selection with no reach in either starting shape, which no shape bends.
	 */
	fun canBend(): Boolean = listOf(current, defaultForm).any { start -> start.landsAwayFrom(start.geometryByOwner, ToShapeSettings(shape = TargetShape.Sphere)) }

	/**
	 * Bends the points from [settings]' starting shape onto its surface ([ToShapeStart.drive]).
	 *
	 * @param ToShapeSettings settings  The shape to wrap onto.
	 * @param PuppetModel     baseModel The model the moved rest shapes fold onto.
	 * @return MeshDriveResult The drive, landed by [commitDrive] or [amendDrive].
	 */
	fun drive(settings: ToShapeSettings, baseModel: PuppetModel): MeshDriveResult = startOf(settings).drive(settings, baseModel)
}

/**
 * Captures the points the session's selection covers across [geometries] for a To Shape, as they are shown and at their
 * default form.
 *
 * @param EditorSession                      session         The session: its selection, pivot mode, and 2D cursor.
 * @param List<OwnerWorldGeometry>           geometries      Every owner in the edit, as captured from the committed model.
 * @param Map<ElementOwner, ElementTopology> topologyByOwner Each owner's vertices, edges, and faces.
 * @param ElementEditStage                   stage           Where they were captured.
 * @return ToShapeCapture? The capture, or null when nothing is covered.
 */
internal fun toShapeCaptureOf(
	session: EditorSession,
	geometries: List<OwnerWorldGeometry>,
	topologyByOwner: Map<ElementOwner, ElementTopology>,
	stage: ElementEditStage,
): ToShapeCapture? {
	val current = toShapeStartOf(session, geometries, topologyByOwner, stage) ?: return null
	val model = session.model.value
	val lattices = latticesBackAtDefault(model, coveredVerticesOf(session.meshSelection.value, geometries, topologyByOwner))

	if (lattices.isEmpty()) {
		return ToShapeCapture(current, current)
	}

	// Captured as a Reset to Default would show them, so a warp inside another starts where that one's reset puts it.
	val resetStage = ElementEditStage.Posed(stage.pose, stage.formOverrides + DeformerFormOverrides(lattices = lattices))
	val resetByOwner = captureLatticeWorlds(model, geometries.mapNotNull { geometry -> geometry.owner.deformerId }, resetStage).associateBy { geometry -> geometry.owner }
	val defaultForm = toShapeStartOf(session, geometries.map { geometry -> resetByOwner[geometry.owner] ?: geometry }, topologyByOwner, resetStage)

	return ToShapeCapture(current, defaultForm ?: current)
}

/**
 * One starting shape of a To Shape: the points the session's selection covers across [geometries], wrapped in pieces by
 * the session's pivot mode as a Rotate would turn them.
 *
 * @param EditorSession                      session         The session: its selection, pivot mode, and 2D cursor.
 * @param List<OwnerWorldGeometry>           geometries      Every owner in the edit, in this shape.
 * @param Map<ElementOwner, ElementTopology> topologyByOwner Each owner's vertices, edges, and faces.
 * @param ElementEditStage                   stage           Where they were captured.
 * @return ToShapeStart? The starting shape, or null when nothing is covered.
 */
private fun toShapeStartOf(
	session: EditorSession,
	geometries: List<OwnerWorldGeometry>,
	topologyByOwner: Map<ElementOwner, ElementTopology>,
	stage: ElementEditStage,
): ToShapeStart? {
	val selection = session.meshSelection.value
	// The covered set Shift+S and the sidebar's Vertex / Median panel read too, so the three cannot disagree.
	val covered = coveredVerticesOf(selection, geometries, topologyByOwner)

	if (covered.isEmpty()) {
		return null
	}

	val geometryByOwner = LinkedHashMap<ElementOwner, OwnerWorldGeometry>(covered.size)
	val sources =
		covered.map { coveredOwner ->
			val frozen = coveredOwner.geometry.frozen()
			geometryByOwner[frozen.owner] = frozen
			ModalCaptureSource(frozen.owner, frozen.world, coveredOwner.topology, coveredOwner.indices)
		}
	val activeAnchor =
		selection.activeElement?.let { active ->
			val geometry = geometries.firstOrNull { geometry -> geometry.owner == active.owner }
			val topology = topologyByOwner[active.owner]

			if (geometry != null && topology != null) elementMedian(active.element, topology, geometry.world) else null
		}
	val cursor = session.cursor2dOrWorldOrigin()
	val pieces = shapePiecesOf(sources, session.pivotMode.value, activeAnchor, cursor.worldX to cursor.worldZ)

	if (pieces.isEmpty()) {
		return null
	}

	val activeOwner = selection.activeElement?.owner ?: selection.activeOwner
	val depthPiece = pieces.firstOrNull { piece -> activeOwner in piece.members } ?: pieces.first()

	return ToShapeStart(geometryByOwner, sources.associate { source -> source.owner to source.coveredIndices }, pieces, depthPiece, stage)
}

/**
 * Runs a To Shape over the selected points as one undo step, registered on the operation strip in [areaId] with its
 * Start From, Shape, Axis, Degrees, and Factor rows, and hands the depth rotation the depth of the shape's center over the
 * Unchanged surface.  It runs in Pose mode alone, never while a modal operator holds the session; a selection that
 * covers nothing or that no shape would bend posts a near-cursor notice and records nothing.  If the retained strip
 * settings bend nothing, the run opens the strip without recording an undo step.
 *
 * @param EditorSession                      session         The session owning the selection and the commits.
 * @param List<OwnerWorldGeometry>           geometries      The session owners' live world geometry.
 * @param Map<ElementOwner, ElementTopology> topologyByOwner Each owner's vertices, edges, and faces.
 * @param ElementEditStage                   stage           Where [geometries] were captured.
 * @param TargetShape                        shape           The surface the command named.
 * @param String                             areaId          The viewport that executes, where the strip shows.
 * @return AdjustableOperation? The registered record, or null when nothing was recorded.
 */
internal fun runToShape(
	session: EditorSession,
	geometries: List<OwnerWorldGeometry>,
	topologyByOwner: Map<ElementOwner, ElementTopology>,
	stage: ElementEditStage,
	shape: TargetShape,
	areaId: String,
): AdjustableOperation? {
	if (session.mode.value != EditorMode.Pose || session.activeMeshOperator.value != null) {
		return null
	}

	val settings = toShapeSettingsOf(session.adjustedRows(AdjustableOperationKind.ToShape)).copy(shape = shape)
	val capture = toShapeCaptureOf(session, geometries, topologyByOwner, stage)?.takeIf { captured -> captured.canBend() }

	if (capture == null) {
		session.emitNotice("notice.toShape.nothing", NoticePlacement.NearCursor)

		return null
	}

	val depthRotationBefore = session.depthRotationSetup
	val landed = capture.moves(settings) && session.commitDrive(capture.drive(settings, session.model.value), stage, ElementEditKind.ToShape, capture.movedIndicesByDrawable)

	if (landed) {
		session.handDepthRotationTheShape(capture.startOf(settings).depthPiece, settings, depthRotationBefore)
	}

	return registerToShapeAdjustment(session, areaId, capture, settings, depthRotationBefore, landed)
}

/**
 * Registers the To Shape that just ran as the session's adjustable operation: its rows start at [settings], and each
 * adjustment rebends the RETAINED [capture] over the record's base, landing over the same step and handing the depth
 * rotation the adjusted shape.
 *
 * @param EditorSession      session             The session the To Shape ran in.
 * @param String             areaId              The viewport it ran in (where the strip shows).
 * @param ToShapeCapture     capture             The frozen capture.
 * @param ToShapeSettings    settings            The shape it landed with.
 * @param DepthRotationSetup depthRotationBefore The depth rotation's setup before the To Shape ran, which an adjustment
 *                                               that bends nothing puts back.
 * @param Boolean            landed              Whether the To Shape recorded an undo step; if false, the first non-empty
 *                                               adjustment creates one.
 * @return AdjustableOperation? The record, or null when the session refused the registration.
 */
internal fun registerToShapeAdjustment(
	session: EditorSession,
	areaId: String,
	capture: ToShapeCapture,
	settings: ToShapeSettings,
	depthRotationBefore: DepthRotationSetup,
	landed: Boolean,
): AdjustableOperation? {
	val parameters = toShapeParameters(settings)

	/**
	 * Bends the captured points again by the record's rows.
	 *
	 * @param AdjustableOperation record The record with the rows the rigger set.
	 */
	fun bendAgain(record: AdjustableOperation) {
		val adjusted = toShapeSettingsOf(record.parameters)

		if (session.amendDrive(record, capture.drive(adjusted, record.baseSnapshot.model), capture.current.stage)) {
			session.handDepthRotationTheShape(capture.startOf(adjusted).depthPiece, adjusted, depthRotationBefore)
		}
	}

	if (landed) {
		return session.registerAdjustableOperation(AdjustableOperationKind.ToShape, session.model.value, areaId, parameters, ::bendAgain)
	}

	val change = DeformerChange.PoseLattice(capture.current.geometryByOwner.keys.filterIsInstance<ElementOwner.Deformer>().map { owner -> owner.id }, ElementEditKind.ToShape)

	return session.registerAdjustableOperationWithNoStep(AdjustableOperationKind.ToShape, change, areaId, parameters, ::bendAgain)
}