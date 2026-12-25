package org.umamo.ui.sidebar

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.MeshSelection
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.ui.kit.StackPosition
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.field.NumberField
import org.umamo.ui.kit.field.PropertyFieldRow
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.model.PuppetRenderSync
import org.umamo.ui.model.rememberShownEditStage
import org.umamo.ui.properties.MutedNote
import org.umamo.ui.properties.UNBOUNDED_RANGE
import org.umamo.ui.properties.WorldPositionFields
import org.umamo.ui.properties.rememberFieldScrubPreview
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.transform.CoveredMedianMove
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.MedianCoordinate
import org.umamo.ui.transform.MeshDriveResult
import org.umamo.ui.transform.coveredMedian
import org.umamo.ui.transform.coveredMedianMove
import org.umamo.ui.transform.coveredVerticesOf
import org.umamo.ui.transform.medianCoordinate
import org.umamo.ui.transform.moveCoveredMedianAdjustable
import org.umamo.ui.transform.previewCoveredMedianMove
import org.umamo.ui.viewport.LiveMeshPreview
import org.umamo.ui.viewport.LocalLiveMeshPreview
import org.umamo.ui.viewport.viewport2d.EditOwnerGeometry
import org.umamo.ui.viewport.viewport2d.editOwnerGeometries

/**
 * The move the panel's writes drive, captured at the first write and kept for the selection and geometry it was built
 * from: every frame of a scrub drives the same capture, and a commit changes the model, which brings a fresh one.
 *
 * @param MeshSelection           selection The mesh selection whose covered vertices the move captures.
 * @param List<EditOwnerGeometry> edit      Every owner in the edit, as the panel captured it.
 * @param ElementEditStage        stage     Where they were captured.
 */
private class MedianWrites(
	private val selection: MeshSelection,
	private val edit: List<EditOwnerGeometry>,
	private val stage: ElementEditStage,
) {
	private var captured: CoveredMedianMove? = null

	/**
	 * The move, captured on first use.
	 *
	 * @return CoveredMedianMove? The move, or null when nothing is covered.
	 */
	fun move(): CoveredMedianMove? =
		captured
			?: coveredMedianMove(selection, edit.map { geometry -> geometry.worldGeometry }, edit.associate { geometry -> geometry.owner to geometry.topology }, stage)
				.also { move -> captured = move }
}

/**
 * A median scrub's moved lattices and bones, carried to the 2D viewport while the scrub is in flight: at rest their
 * moved points go to the cage alone, since shaping a rest lattice or a bone holds the art still; at the pose a
 * lattice's pending forms go to the cage and the renderer, since the art follows.  The scrub's end puts both back on
 * what is committed.
 *
 * @param LiveMeshPreview? livePreview The window's live mesh preview, or null outside a shell.
 * @param Function         renderSync  The render-sync handle, read when used, or null outside a renderer.
 */
private class LatticeScrubPreview(
	private val livePreview: LiveMeshPreview?,
	private val renderSync: () -> PuppetRenderSync?,
) {
	private var previewing = false
	private var posed = false

	/**
	 * Shows [result]'s lattices and bones as the scrub's current frame.
	 *
	 * @param MeshDriveResult result The scrub's drive, which moved at least one lattice or bone.
	 */
	fun preview(result: MeshDriveResult) {
		val preview = livePreview ?: return
		previewing = true
		preview.showLattices(result.latticeWorld, result.latticeForms, result.latticeDepth)
		preview.showBones(result.boneWorld)

		if (result.latticeForms.isNotEmpty()) {
			posed = true
			renderSync()?.previewPose(DeformerFormOverrides(lattices = result.latticeForms))
		}
	}

	/** Ends the preview, returning the cage (and, after a posed scrub, the renderer) to what is committed. */
	fun end() {
		if (!previewing) {
			return
		}

		previewing = false
		livePreview?.clearLattices()
		livePreview?.clearBones()

		if (posed) {
			posed = false
			renderSync()?.resync()
		}
	}
}

/**
 * The Item tab's Transform panel in Edit and Pose mode that displays mean values of vertices for meshes and lattices.
 *
 * @param SidebarContext context The sidebar's context.
 */
@Composable
internal fun EditMedianPanel(context: SidebarContext) {
	val session = context.session ?: return
	val puppet = context.puppet
	val selection = context.meshSelection
	val stage = rememberShownEditStage(session, puppet)
	val capture = remember(puppet, selection.owners, stage) { editOwnerGeometries(puppet, selection.owners, stage) }
	val covered =
		remember(capture, selection) {
			coveredVerticesOf(
				selection,
				capture.map { geometry -> geometry.worldGeometry },
				capture.associate { geometry -> geometry.owner to geometry.topology },
			)
		}

	// Snapshot reads, so a running transform recomposes the panel with each frame it publishes.
	val livePreview = LocalLiveMeshPreview.current
	val live = livePreview?.restByDrawable
	val liveLattices = livePreview?.latticeWorldByDeformer
	val liveDepths = livePreview?.latticeDepthByDeformer
	val liveBones = livePreview?.boneWorldByDeformer
	val median = remember(covered, live, liveLattices, liveDepths, liveBones) { coveredMedian(covered, live.orEmpty(), liveLattices.orEmpty(), liveDepths.orEmpty(), liveBones.orEmpty()) }
	val renderSync = rememberUpdatedState(LocalPuppetRenderSync.current)
	val latticeScrub = remember(livePreview) { LatticeScrubPreview(livePreview) { renderSync.value } }

	DisposableEffect(latticeScrub) {
		onDispose {
			latticeScrub.end()
		}
	}

	if (median == null) {
		MutedNote(Res.string.sidebar_item_nothing_selected)

		return
	}

	val writes = remember(capture, selection, stage) { MedianWrites(selection, capture, stage) }
	val scrub = rememberFieldScrubPreview(enabled = true)
	val areaId = context.areaId

	// A typed value, a chevron step, or a scrub's release puts the median's coordinate there.
	val commit = { coordinate: MedianCoordinate, worldValue: Float ->
		scrub.commit { writes.move()?.let { move -> session.moveCoveredMedianAdjustable(move, coordinate, worldValue, areaId) } }
		latticeScrub.end()
	}

	// A lattice's or a bone's frame moves the cage (and, at the pose, the art through a lattice's pending forms); a
	// mesh's rides the renderer's model preview.
	val preview = { coordinate: MedianCoordinate, worldValue: Float ->
		val previewed = writes.move()?.let { move -> session.previewCoveredMedianMove(move, coordinate, worldValue) }

		if (previewed != null && (previewed.latticeWorld.isNotEmpty() || previewed.boneWorld.isNotEmpty())) {
			latticeScrub.preview(previewed)
		} else {
			latticeScrub.end()
			scrub.preview(previewed?.folded)
		}
	}

	val cancel = {
		scrub.end()
		latticeScrub.end()
	}

	val depth = median.depth
	// Only a lattice's points carry depth, measured from the art plane rather than the world axes.
	val depthRows: List<@Composable (StackPosition) -> Unit> =
		if (depth == null) {
			emptyList()
		} else {
			listOf { position ->
				PropertyFieldRow(stringResource(Res.string.properties_field_depth), description = stringResource(Res.string.sidebar_median_depth_description)) {
					NumberField(
						value = depth,
						onValueChange = { newDepth -> commit(MedianCoordinate.Depth, newDepth) },
						onPreview = { newDepth -> preview(MedianCoordinate.Depth, newDepth) },
						onScrubCancel = cancel,
						modifier = Modifier.fillMaxWidth(),
						range = UNBOUNDED_RANGE,
						decimals = 1,
						stackPosition = position,
					)
				}
			}
		}

	Text(
		text = stringResource(if (median.vertexCount == 1) Res.string.sidebar_edit_vertex else Res.string.sidebar_edit_median),
		style = LocalUmamoTypography.current.labelMedium,
		color = LocalUmamoColors.current.text,
	)

	WorldPositionFields(
		puppet = puppet,
		worldX = median.worldX,
		worldZ = median.worldZ,
		xDescription = Res.string.sidebar_median_x_description,
		zDescription = Res.string.sidebar_median_z_description,
		onCommit = { axis, worldValue -> commit(axis.medianCoordinate, worldValue) },
		onPreview = { axis, worldValue -> preview(axis.medianCoordinate, worldValue) },
		onScrubCancel = cancel,
		extraRows = depthRows,
	)
}