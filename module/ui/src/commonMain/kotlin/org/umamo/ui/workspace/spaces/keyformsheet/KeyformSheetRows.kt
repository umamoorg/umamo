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
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.tracks.TrackKeyMark
import org.umamo.ui.tracks.TrackKeyShape
import org.umamo.ui.tracks.TrackRow
import org.umamo.ui.tracks.TrackRowTone
import org.umamo.ui.tracks.summarizedMarks

/*
 * The PuppetModel -> track rows projection: everything the keyform sheet knows about the document.
 *
 * This is the ONLY place the sheet touches the model.  org.umamo.ui.tracks stays domain-agnostic so the
 * eventual time-based animation dope sheet can reuse the same widgets, which means the mapping from
 * "keyform grids on a parameter" to "rows of marks" has to live on this side of the boundary.
 *
 * Compose-free so the projection is unit-testable without a composition.
 */

/**
 * The kinds of thing that can own keyform tracks, which is what decides a group row's icon and its type
 * subtitle.
 *
 * Coarser than the model's own type hierarchy on purpose: the sheet only needs enough to pick an icon,
 * and every one of these already has art in the icon set.
 */
enum class KeyformOwnerKind {
	Drawable,
	WarpDeformer,
	RotationDeformer,
	Part,
	Glue,
}

/**
 * Which kinds of track the sheet lists.
 *
 * Applied while BUILDING the projection rather than while drawing, so a filtered-out track is absent from
 * the row tree entirely - an owner left with nothing loses its group row too, and a summary mark never
 * stands for a key the user cannot see.
 *
 * @property Boolean geometry    Whether geometry (deformation) tracks are listed.
 * @property Boolean channels    Whether channel (property) tracks are listed.
 * @property Boolean blendShapes Whether blend-shape tracks are listed.
 */
class KeyformTrackFilter(
	val geometry: Boolean = true,
	val channels: Boolean = true,
	val blendShapes: Boolean = true,
) {
	companion object {
		/** Everything shown - the default, and what an unfiltered sheet uses. */
		val All: KeyformTrackFilter = KeyformTrackFilter()
	}
}

/**
 * The labels the projection needs, resolved by the caller from string resources.
 *
 * Injected rather than looked up here so the projection stays Compose-free AND localized: these are Umamo
 * chrome, and the guardrail is that no UI string is hardcoded.  Item names are NOT here - those are the
 * user's own document data and are never translated.
 *
 * @property Function channelName   A channel's short display label.
 * @property String   geometry      The label for a geometry track.
 * @property String   blendShape    The label for a blend-shape track.
 * @property Function ownerKindName An owner kind's display label, shown as a group row's subtitle.
 */
class KeyformTrackLabels(
	val channelName: (FormChannel) -> String,
	val geometry: String,
	val blendShape: String,
	val ownerKindName: (KeyformOwnerKind) -> String,
)

/**
 * The sheet's projection of a rig: rows to draw, and what each row edits.
 *
 * The targets and owner kinds ride alongside rather than inside [TrackRow] because a row is a
 * domain-agnostic widget input - org.umamo.ui.tracks must never learn what a keyform channel is - so the
 * mapping back to the model stays on this side of the boundary, keyed by the row's own identity.
 *
 * @property List    rows                   The group rows, each carrying its tracks as children.
 * @property Map     tracksByRowKey         What each track row edits.  A GROUP row has no entry (it names the owner,
 *   not a track), neither does a blend-shape row (a blend binding is not a keyform grid, so the sheet's
 *   grid ops cannot touch it), and neither does a bone-weight row (the sheet has no op that writes a
 *   weighted deformer's offsets) - so a null lookup is the sheet's "this row is read-only" signal.
 * @property Map     ownerKindByRowKey      The owner kind behind each GROUP row, for its icon.
 * @property Map     ownerByRowKey          The model reference behind each GROUP row, so the row's own menu can act on
 *   the thing it names rather than on a track.
 * @property Set     groupRowKeys           Every group row's key, so a caller can seed "expand all".
 * @property Map     summaryMembersByRowKey What each GROUP row's summary marks stand for, indexed by the
 *   summary ordinal the collapsed row draws them under.
 * @property Boolean hiddenByFilter         Whether the filter dropped at least one row that would otherwise be
 *   listed - what lets an empty sheet say "hidden by filters" instead of "nothing is keyed here", which
 *   are opposite diagnoses and only one of them is the user's own doing.
 * @property Set     heldGroupRowKeys       The group rows with a track holding an edit, so the sheet can open them and show
 *   the ring (a group row carries none of its own).
 *
 * Equal by value: a projection is built again from every model an edit publishes, and a section handed
 * one equal to the last skips.  Nothing may change a list or a map of it once it is built.
 */
data class KeyformSheetProjection(
	val rows: List<TrackRow>,
	val tracksByRowKey: Map<String, KeyformTrackRef>,
	val ownerKindByRowKey: Map<String, KeyformOwnerKind>,
	val ownerByRowKey: Map<String, KeyformOwner>,
	val groupRowKeys: Set<String>,
	val summaryMembersByRowKey: Map<String, List<List<TrackKeyRef>>>,
	val hiddenByFilter: Boolean = false,
	val heldGroupRowKeys: Set<String> = emptySet(),
) {
	/**
	 * The child keys a summary mark stands for, or null when the row is not a collapsed group's.
	 *
	 * Null is the caller's signal that the mark is an ordinary one addressing a single key, so a summary
	 * and a plain mark never have to be told apart by anything but this lookup.
	 *
	 * @param String rowKey       The row the mark was drawn on.
	 * @param Int    summaryIndex The mark's ordinal within that row's summary.
	 * @return List<TrackKeyRef>? The keys it stands for, or null.
	 */
	fun summaryMembers(rowKey: String, summaryIndex: Int): List<TrackKeyRef>? =
		summaryMembersByRowKey[rowKey]?.getOrNull(summaryIndex)
}

/**
 * The per-(item, channel) tracks keyed on [parameterId], in outliner order, grouped under their owner.
 *
 * One row per channel rather than one per item, because an item can key opacity on a parameter its geometry
 * never touches, and collapsing those into one row would hide exactly the thing the sheet exists to show.
 * The tracks hang under a per-owner group row so a rig with hundreds of deformers can be folded down to the
 * handful being worked on; a collapsed group still shows its subtree's key positions, so folding hides the
 * detail, never the fact that keys are there.
 *
 * @param PuppetModel          puppet      The rig.
 * @param ParameterId          parameterId The parameter whose tracks to list.
 * @param KeyformTrackLabels   labels      The localized chrome labels.
 * @param KeyformTrackFilter   filter      Which kinds of track to list.
 * @param Set<KeyformTrackRef> heldTracks  The tracks holding an edit not yet keyed, as the viewport shows them
 *   (org.umamo.edit.heldTracks); each one's row marks it at [poseValue], where a key on that row would store it,
 *   and is listed even when its track keys only other parameters.
 * @param Float?               poseValue   The pose's value on [parameterId].
 * @return KeyformSheetProjection The rows and their model bindings; empty when nothing keys on it or holds an edit.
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
			ownerKey = "part:${part.id.raw}",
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
			ownerKey = "deformer:${deformer.id.raw}",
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
			ownerKey = "drawable:${drawable.id.raw}",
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
		// Keyed by the MESH PAIR, the same stable identity KeyformOwner.Glue encodes - a list ordinal
		// renumbers every later glue when one is removed, silently migrating selection and collapse state
		// (and so a Delete) onto a different glue's rows.  Labeled with display names, not raw ids.
		builder.addOwner(
			ownerKey = "glue:${glue.meshA.raw}:${glue.meshB.raw}",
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
 * Accumulates one owner at a time into the group rows, targets, and kind map that make up a projection.
 *
 * A builder rather than three separate passes because the row key is the join between all three maps, and
 * deriving it in more than one place would let them drift apart.
 *
 * @property KeyformTrackLabels   labels      The localized chrome labels.
 * @property ParameterId          parameterId The parameter being listed, which is part of a key ref's identity.
 * @property KeyformTrackFilter   filter      Which kinds of track to list.
 * @property Set<KeyformTrackRef> heldTracks  The tracks holding an edit not yet keyed.
 * @property Float?               poseValue   Where a held track's row marks its edit.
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

	/**
	 * Adds one owner's group row and its tracks, or nothing at all when it keys nothing on the parameter and
	 * holds no edit.
	 *
	 * @param String                ownerKey         The owner's stable row-key prefix.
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
		ownerKey: String,
		ownerName: String,
		ownerKind: KeyformOwnerKind,
		owner: KeyformOwner,
		geometryMarks: List<TrackKeyMark>?,
		boneWeightTracks: List<BoneWeightTrack>,
		channelGrids: ChannelGrids,
		blendShapeMarks: List<List<TrackKeyMark>>,
		parameterId: ParameterId,
	) {
		val children = ArrayList<TrackRow>()
		// A track holding an edit lists before it keys on this parameter, so its ring shows where the sheet's I
		// stores the edit; that key seeds the axis.
		val shownGeometryMarks = geometryMarks ?: emptyList<TrackKeyMark>().takeIf { KeyformTrackRef.Geometry(owner) in heldTracks }

		// Recorded per DROPPED row rather than per enabled flag: a flag that is off but hides nothing on this
		// rig must not make an empty sheet blame the filter for a rig that simply keys nothing here.
		if (shownGeometryMarks != null && !filter.geometry) {
			hiddenByFilter = true
		}

		if (shownGeometryMarks != null && filter.geometry) {
			val rowKey = "$ownerKey/geometry"
			val track = KeyformTrackRef.Geometry(owner)
			children.add(
				TrackRow(
					key = rowKey,
					label = labels.geometry,
					tone = TrackRowTone.Primary,
					marks = shownGeometryMarks,
					pendingAt = pendingAtOf(track),
				),
			)
			// A geometry row is editable: its key POSITIONS are ordinary grid algebra.  Leaving it unaddressable
			// would make the sheet silently swallow every gesture on what is, after compaction, nearly every row a
			// corpus rig shows.
			tracks[rowKey] = track
		}

		// A weighted deformer's offsets are keys of the drawable's deformation, so they list beside its geometry
		// track and under the same filter.  The sheet has no op that writes them, so each gets a row but no
		// track ref, as a blend shape does.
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

			val rowKey = "$ownerKey/${channel.name}"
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

		// A blend-shape binding is not a keyform grid, so it gets a row but no track ref: the sheet's ops
		// would have nothing to apply, and offering a drag that reverts is worse than offering none.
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

		if (children.isEmpty()) {
			return
		}

		rows.add(
			TrackRow(
				key = ownerKey,
				label = ownerName,
				detail = labels.ownerKindName(ownerKind),
				tone = TrackRowTone.Group,
				children = children,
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
	 * The keys each group row's summary marks stand for.
	 *
	 * Built from the same `summarizedMarks` the collapsed row draws with, so the ordinals line up by
	 * construction rather than by two implementations agreeing.  A child key with no track ref (a
	 * blend-shape binding) is excluded at source - `summarizedMarks` only summarizes editable marks - so a
	 * summary mark never promises to move something that cannot move.
	 *
	 * @param TrackRow groupRow The group row to resolve.
	 * @return List The member keys per summary ordinal.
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
 * The marks for each blend-shape binding driven by [parameterId], drawn as squares.
 *
 * Squares rather than circles because a blend-shape key is not a keyform-grid key and cannot be moved or
 * removed by the sheet's ops - the shape is the affordance saying so, and matches the parameter slider.
 *
 * @param List        bindings    Each binding's driving parameter and its key positions.
 * @param ParameterId parameterId The parameter being listed.
 * @return List The marks per matching binding, in binding order.
 */
private fun blendShapeMarksOf(
	bindings: List<Pair<ParameterId, FloatArray>>,
	parameterId: ParameterId,
): List<List<TrackKeyMark>> =
	bindings
		.filter { (bindingParameter, _) -> bindingParameter == parameterId }
		.map { (_, keys) ->
			keys.mapIndexed { keyIndex, keyValue ->
				// NOT editable: a blend row has no track ref, so none of the sheet's ops can apply - an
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