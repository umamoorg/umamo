package org.umamo.ui.workspace.spaces.keyformsheet

import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.kit.container.matchesQuery
import org.umamo.ui.tracks.TrackKeyMark
import org.umamo.ui.tracks.TrackKeyShape
import org.umamo.ui.tracks.TrackRow
import org.umamo.ui.tracks.TrackRowTone
import org.umamo.ui.tracks.summarizedMarks

/*
 * Compose-free projection from PuppetModel to keyform sheet track rows.
 * org.umamo.ui.tracks stays domain-agnostic so a future dope sheet can reuse its widgets.
 */

/** Group row owner categories used to pick icons and subtitles. */
enum class KeyformOwnerKind {
	Drawable,
	WarpDeformer,
	RotationDeformer,
	Part,
	Glue,
}

/**
 * Track kinds and names included in the projection.  Applied during projection build so hidden tracks
 * drop empty group rows and are excluded from summary marks.
 *
 * @property Boolean geometry    Include geometry tracks.
 * @property Boolean channels    Include channel tracks.
 * @property Boolean blendShapes Include blend-shape tracks.
 * @property String  query       The search text; an owner whose name contains it keeps every track, any other only the
 *                               tracks whose label does.  Blank includes every name.
 */
class KeyformTrackFilter(
	val geometry: Boolean = true,
	val channels: Boolean = true,
	val blendShapes: Boolean = true,
	val query: String = "",
) {
	/**
	 * Whether the search text is in [label].
	 *
	 * @param String label An owner's name or a track's label.
	 * @return Boolean True when it is, or when there is no search text.
	 */
	fun matches(label: String): Boolean = matchesQuery(listOf(label), query)

	companion object {
		/** Everything shown - the default, and what an unfiltered sheet uses. */
		val All: KeyformTrackFilter = KeyformTrackFilter()
	}
}

/**
 * Pre-resolved localized labels injected into the Compose-free projection.
 * Item names are user data and stay verbatim.
 *
 * @property Function channelName   Short display label per channel.
 * @property String   geometry      Label for geometry tracks.
 * @property String   blendShape    Label for blend-shape tracks.
 * @property Function ownerKindName Display label per owner kind.
 */
class KeyformTrackLabels(
	val channelName: (FormChannel) -> String,
	val geometry: String,
	val blendShape: String,
	val ownerKindName: (KeyformOwnerKind) -> String,
)

/**
 * Keyform sheet projection of a rig for one parameter: display rows alongside model bindings.
 * All collections must remain immutable after construction so Compose skips equal projections.
 *
 * @property List    rows                   Group rows with their child track rows.
 * @property Map     tracksByRowKey         Editable [KeyformTrackRef] per row key; group, blend-shape, and bone-weight rows are absent (read-only).
 * @property Map     ownerKindByRowKey      Owner kind per group row key.
 * @property Map     ownerByRowKey [KeyformOwner] per group row key.
 * @property Set     groupRowKeys           All group row keys.
 * @property Map     summaryMembersByRowKey Child keys represented by each group row's summary mark ordinals.
 * @property Boolean hiddenByFilter         True when the track-kind filter hid at least one row.
 * @property Boolean hiddenBySearch         True when the search text hid at least one row.
 * @property Set     heldGroupRowKeys       Group row keys containing at least one track with an unkeyed edit.
 */
data class KeyformSheetProjection(
	val rows: List<TrackRow>,
	val tracksByRowKey: Map<String, KeyformTrackRef>,
	val ownerKindByRowKey: Map<String, KeyformOwnerKind>,
	val ownerByRowKey: Map<String, KeyformOwner>,
	val groupRowKeys: Set<String>,
	val summaryMembersByRowKey: Map<String, List<List<TrackKeyRef>>>,
	val hiddenByFilter: Boolean = false,
	val hiddenBySearch: Boolean = false,
	val heldGroupRowKeys: Set<String> = emptySet(),
) {
	/**
	 * Returns the child keys represented by a group row's summary mark, or null for non-summary marks.
	 *
	 * @param String rowKey       Row key.
	 * @param Int    summaryIndex Summary mark ordinal.
	 * @return List<TrackKeyRef>? Represented keys, or null.
	 */
	fun summaryMembers(rowKey: String, summaryIndex: Int): List<TrackKeyRef>? =
		summaryMembersByRowKey[rowKey]?.getOrNull(summaryIndex)
}

/**
 * Projects all tracks keyed on [parameterId] in outliner order, grouped by owner.
 *
 * @param PuppetModel          puppet      Rig model.
 * @param ParameterId          parameterId Parameter to project.
 * @param KeyformTrackLabels   labels      Pre-resolved chrome labels.
 * @param KeyformTrackFilter   filter      Track-kind and name filter.
 * @param Set<KeyformTrackRef> heldTracks  Tracks holding unkeyed edits; listed with a pending mark at [poseValue].
 * @param Float?               poseValue   Current pose value on [parameterId].
 * @return KeyformSheetProjection Rows and bindings for the parameter.
 */
fun keyformSheetRows(
	puppet: PuppetModel,
	parameterId: ParameterId,
	labels: KeyformTrackLabels,
	filter: KeyformTrackFilter = KeyformTrackFilter.All,
	heldTracks: Set<KeyformTrackRef> = emptySet(),
	poseValue: Float? = null,
): KeyformSheetProjection {
	val builder = ProjectionBuilder(labels, parameterId, filter, heldTracks, poseValue)

	for (part in puppet.parts) {
		builder.addOwner(
			ownerName = part.name,
			ownerKind = KeyformOwnerKind.Part,
			owner = KeyformOwner.Part(part.id),
			geometryMarks = null,
			boneWeightTracks = emptyList(),
			channelGrids = part.channelGrids,
			blendShapeMarks = emptyList(),
			parameterId = parameterId,
		)
	}

	for (deformer in puppet.deformers) {
		val geometry =
			when (deformer) {
				is Deformer.Warp -> deformer.geometryGrid
				is Deformer.Rotation -> deformer.geometryGrid
			}
		val blendShapes =
			when (deformer) {
				is Deformer.Warp -> deformer.blendShapes
				is Deformer.Rotation -> deformer.blendShapes
			}
		builder.addOwner(
			ownerName = deformer.name,
			ownerKind =
				when (deformer) {
					is Deformer.Warp -> KeyformOwnerKind.WarpDeformer
					is Deformer.Rotation -> KeyformOwnerKind.RotationDeformer
				},
			owner = KeyformOwner.Deformer(deformer.id),
			geometryMarks = marksOf(geometry, parameterId, TrackKeyShape.Circle),
			boneWeightTracks = emptyList(),
			channelGrids = deformer.channelGrids,
			blendShapeMarks = blendShapeMarksOf(blendShapes.map { it.parameterId to it.keys }, parameterId),
			parameterId = parameterId,
		)
	}

	for (drawable in puppet.drawables) {
		builder.addOwner(
			ownerName = drawable.name,
			ownerKind = KeyformOwnerKind.Drawable,
			owner = KeyformOwner.Drawable(drawable.id),
			geometryMarks = marksOf(drawable.geometryGrid, parameterId, TrackKeyShape.Circle),
			boneWeightTracks = boneWeightTracksOf(drawable, puppet, parameterId),
			channelGrids = drawable.channelGrids,
			blendShapeMarks = blendShapeMarksOf(drawable.blendShapes.map { it.parameterId to it.keys }, parameterId),
			parameterId = parameterId,
		)
	}

	val drawableNameById = puppet.drawables.associate { drawable -> drawable.id to drawable.name }

	for (glue in puppet.glues) {
		// Labeled with display names, not raw ids.
		builder.addOwner(
			ownerName = "${drawableNameById[glue.meshA] ?: glue.meshA.raw} ↔ ${drawableNameById[glue.meshB] ?: glue.meshB.raw}",
			ownerKind = KeyformOwnerKind.Glue,
			owner = KeyformOwner.Glue(glue.meshA, glue.meshB),
			geometryMarks = null,
			boneWeightTracks = emptyList(),
			channelGrids = glue.channelGrids,
			blendShapeMarks = emptyList(),
			parameterId = parameterId,
		)
	}

	return builder.build()
}

/**
 * The keyed offsets of one deformer a skinned drawable is weighted to, as the sheet lists them.
 *
 * @property String             deformerKey  The deformer's raw id, which the row's key is built from.
 * @property String             deformerName The deformer's display name (user data - never translated).
 * @property List<TrackKeyMark> marks        Where its offsets are keyed on the listed parameter.
 */
private class BoneWeightTrack(val deformerKey: String, val deformerName: String, val marks: List<TrackKeyMark>)

/**
 * Accumulates owner group rows and binding maps in a single pass so row keys stay consistent across maps.
 *
 * @property KeyformTrackLabels   labels      Pre-resolved chrome labels.
 * @property ParameterId          parameterId Parameter being projected.
 * @property KeyformTrackFilter   filter      Track-kind and name filter.
 * @property Set<KeyformTrackRef> heldTracks  Tracks holding unkeyed edits.
 * @property Float?               poseValue   Current pose value for pending marks.
 */
private class ProjectionBuilder(
	private val labels: KeyformTrackLabels,
	private val parameterId: ParameterId,
	private val filter: KeyformTrackFilter,
	private val heldTracks: Set<KeyformTrackRef>,
	private val poseValue: Float?,
) {
	private val rows = ArrayList<TrackRow>()
	private val tracks = HashMap<String, KeyformTrackRef>()
	private val ownerKinds = HashMap<String, KeyformOwnerKind>()
	private val owners = HashMap<String, KeyformOwner>()
	private var hiddenByFilter = false
	private var hiddenBySearch = false

	/**
	 * Adds one owner's group row and its tracks, or nothing at all when it keys nothing on the parameter and
	 * holds no edit.
	 *
	 * @param String                ownerName        The owner's display name (user data - never translated).
	 * @param KeyformOwnerKind      ownerKind        What the owner is, for its icon and subtitle.
	 * @param KeyformOwner          owner            The model reference the tracks edit.
	 * @param List<TrackKeyMark>?   geometryMarks    Its geometry track's marks, or null when it has none.
	 * @param List<BoneWeightTrack> boneWeightTracks The keyed offsets of each deformer it is weighted to.
	 * @param ChannelGrids          channelGrids     Its channel tracks.
	 * @param List                  blendShapeMarks  Its blend-shape tracks' marks, one list per binding.
	 * @param ParameterId           parameterId      The parameter being listed.
	 */
	fun addOwner(
		ownerName: String,
		ownerKind: KeyformOwnerKind,
		owner: KeyformOwner,
		geometryMarks: List<TrackKeyMark>?,
		boneWeightTracks: List<BoneWeightTrack>,
		channelGrids: ChannelGrids,
		blendShapeMarks: List<List<TrackKeyMark>>,
		parameterId: ParameterId,
	) {
		val ownerKey = sheetRowKeyOf(owner)
		val children = ArrayList<TrackRow>()
		// Track rows with unkeyed edits stay visible before their first key on this parameter.
		val shownGeometryMarks = geometryMarks ?: emptyList<TrackKeyMark>().takeIf { KeyformTrackRef.Geometry(owner) in heldTracks }

		// Track per dropped row so an unused filter flag does not report an empty sheet as filtered.
		if (shownGeometryMarks != null && !filter.geometry) {
			hiddenByFilter = true
		}

		if (shownGeometryMarks != null && filter.geometry) {
			val track = KeyformTrackRef.Geometry(owner)
			val rowKey = sheetRowKeyOf(track)
			children.add(
				TrackRow(
					key = rowKey,
					label = labels.geometry,
					tone = TrackRowTone.Primary,
					marks = shownGeometryMarks,
					pendingAt = pendingAtOf(track),
				),
			)
			// Geometry key positions are editable via standard grid algebra.
			tracks[rowKey] = track
		}

		// Weighted deformer offsets share the geometry filter and are read-only in the sheet.
		if (boneWeightTracks.isNotEmpty() && !filter.geometry) {
			hiddenByFilter = true
		}

		for (boneWeightTrack in (if (filter.geometry) boneWeightTracks else emptyList())) {
			children.add(
				TrackRow(
					key = "$ownerKey/weight:${boneWeightTrack.deformerKey}",
					label = boneWeightTrack.deformerName,
					tone = TrackRowTone.Alternate,
					marks = boneWeightTrack.marks,
				),
			)
		}

		// Only a channel with a track can hold an edit (org.umamo.edit.heldTracks), so one held here but keyed on
		// another parameter lists with its ring, and a channel keyed nowhere never lists.
		for (channel in channelGrids.gridsByChannel.keys) {
			val channelTrack = KeyformTrackRef.Channel(KeyableTarget(owner, channel))
			val marks = marksOf(channelGrids[channel], parameterId, TrackKeyShape.Circle) ?: emptyList<TrackKeyMark>().takeIf { channelTrack in heldTracks } ?: continue

			if (!filter.channels) {
				hiddenByFilter = true

				continue
			}

			val rowKey = sheetRowKeyOf(channelTrack)
			children.add(
				TrackRow(
					key = rowKey,
					label = labels.channelName(channel),
					tone = TrackRowTone.Secondary,
					marks = marks,
					pendingAt = pendingAtOf(channelTrack),
				),
			)
			tracks[rowKey] = channelTrack
		}

		// Blend-shape bindings are not keyform grids, so they omit a track ref and stay read-only.
		if (blendShapeMarks.isNotEmpty() && !filter.blendShapes) {
			hiddenByFilter = true
		}

		for ((bindingIndex, marks) in (if (filter.blendShapes) blendShapeMarks else emptyList()).withIndex()) {
			children.add(
				TrackRow(
					key = "$ownerKey/blend$bindingIndex",
					label = labels.blendShape,
					tone = TrackRowTone.Alternate,
					marks = marks,
				),
			)
		}

		val (shown, unmatched) = if (filter.matches(ownerName)) children to emptyList() else children.partition { child -> filter.matches(child.label) }

		if (unmatched.isNotEmpty()) {
			hiddenBySearch = true
			unmatched.forEach { child -> tracks.remove(child.key) }
		}

		if (shown.isEmpty()) {
			return
		}

		rows.add(
			TrackRow(
				key = ownerKey,
				label = ownerName,
				detail = labels.ownerKindName(ownerKind),
				tone = TrackRowTone.Group,
				children = shown,
			),
		)
		ownerKinds[ownerKey] = ownerKind
		owners[ownerKey] = owner
	}

	/**
	 * Where [track]'s row marks an edit it holds - the pose, since a key on that row stores the edit there - or null
	 * when it holds none.
	 *
	 * @param KeyformTrackRef track The row's track.
	 * @return Float? The mark's position, or null.
	 */
	private fun pendingAtOf(track: KeyformTrackRef): Float? = poseValue?.takeIf { track in heldTracks }

	/**
	 * Resolves the child keys for each summary mark using [summarizedMarks] so ordinals match drawing.
	 *
	 * @param TrackRow groupRow Group row to resolve.
	 * @return List Member keys per summary ordinal.
	 */
	private fun summaryMembersOf(groupRow: TrackRow): List<List<TrackKeyRef>> =
		summarizedMarks(groupRow).map { summaryMark ->
			groupRow.children.flatMap { child ->
				child.marks
					.filter { mark -> mark.editable && mark.position == summaryMark.position }
					.map { mark -> TrackKeyRef(parameterId, child.key, mark.keyIndex) }
			}
		}

	/**
	 * The accumulated projection.
	 *
	 * @return KeyformSheetProjection The rows and their model bindings.
	 */
	fun build(): KeyformSheetProjection =
		KeyformSheetProjection(
			rows = rows,
			tracksByRowKey = tracks,
			ownerKindByRowKey = ownerKinds,
			ownerByRowKey = owners,
			groupRowKeys = rows.map { row -> row.key }.toSet(),
			summaryMembersByRowKey = rows.associate { row -> row.key to summaryMembersOf(row) },
			hiddenByFilter = hiddenByFilter,
			hiddenBySearch = hiddenBySearch,
			heldGroupRowKeys = rows.filter { row -> row.children.any { child -> child.pendingAt != null } }.map { row -> row.key }.toSet(),
		)
}

/**
 * The marks for one grid's axis on [parameterId], or null when the grid does not key on it.
 *
 * @param KeyformGrid?  grid        The grid to read.
 * @param ParameterId   parameterId The parameter to look for.
 * @param TrackKeyShape shape       The mark shape to emit.
 * @return List<TrackKeyMark>? The marks, or null when the grid has no such axis.
 */
private fun marksOf(grid: KeyformGrid<*>?, parameterId: ParameterId, shape: TrackKeyShape): List<TrackKeyMark>? {
	val axis = grid?.axes?.firstOrNull { axis -> axis.parameterId == parameterId } ?: return null

	return axis.keys.mapIndexed { keyIndex, keyValue -> TrackKeyMark(keyIndex, keyValue, shape) }
}

/**
 * The keyed offsets of each deformer [drawable] is weighted to that are keyed on [parameterId], in the skin's own
 * order.  The marks are circles, since each is a key of a keyform grid, and not editable.
 *
 * @param Drawable    drawable    The drawable.
 * @param PuppetModel puppet      The rig, for the deformers' names.
 * @param ParameterId parameterId The parameter being listed.
 * @return List<BoneWeightTrack> One entry per weighted deformer keyed on the parameter; empty with no skin.
 */
private fun boneWeightTracksOf(drawable: Drawable, puppet: PuppetModel, parameterId: ParameterId): List<BoneWeightTrack> {
	val skin = drawable.skin ?: return emptyList()

	return skin.influences.mapNotNull { influence ->
		val marks = marksOf(influence.offsetGrid, parameterId, TrackKeyShape.Circle) ?: return@mapNotNull null
		val deformerName = puppet.deformerById[influence.deformerId]?.name ?: influence.deformerId.raw

		BoneWeightTrack(influence.deformerId.raw, deformerName, marks.map { mark -> mark.copy(editable = false) })
	}
}

/**
 * Marks for each blend-shape binding driven by [parameterId], drawn as non-editable squares.
 *
 * @param List        bindings    Binding parameter ids and key positions.
 * @param ParameterId parameterId Parameter being projected.
 * @return List Marks per matching binding, in binding order.
 */
private fun blendShapeMarksOf(
	bindings: List<Pair<ParameterId, FloatArray>>,
	parameterId: ParameterId,
): List<List<TrackKeyMark>> =
	bindings
		.filter { (bindingParameter, _) -> bindingParameter == parameterId }
		.map { (_, keys) ->
			keys.mapIndexed { keyIndex, keyValue ->
				// Not editable because a blend row has no track ref, so none of the sheet's ops can apply - an
				// editable mark would accept a drag that snaps back and a selection Delete cannot resolve.
				TrackKeyMark(keyIndex, keyValue, TrackKeyShape.Square, editable = false)
			}
		}

/**
 * The axis domain for [parameter] - its authored range, which is what the sheet rules against.
 *
 * @param Parameter parameter The parameter.
 * @return Pair<Float, Float> The domain start and end.
 */
fun parameterDomain(parameter: Parameter): Pair<Float, Float> = parameter.min to parameter.max