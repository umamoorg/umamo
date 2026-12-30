package org.umamo.ui.workspace.spaces.keyformsheet

import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.ui.tracks.TrackKeyShape
import org.umamo.ui.tracks.TrackMarkSelection
import org.umamo.ui.tracks.TrackRow
import org.umamo.ui.tracks.TrackRowTone
import org.umamo.ui.tracks.summarizedMarks
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HEAD
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.latticeRigModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies keyform sheet row identities, filter flags, pending-edit rings, and non-editable mark flags.
 */
class KeyformSheetRowsTest {
	private val angleX = ParameterId("ParamAngleX")

	/** Plain string labels for Compose-free projection tests. */
	private fun labels(): KeyformTrackLabels =
		KeyformTrackLabels(
			channelName = { channel -> channel.name },
			geometry = "Geometry",
			blendShape = "Blend Shape",
			ownerKindName = { kind -> kind.name },
		)

	/** Single-axis intensity track on [angleX]. */
	private fun intensityTrack(): KeyformGrid<ChannelValue> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, floatArrayOf(-1f, 1f))),
			listOf<KeyformCell<ChannelValue>>(
				KeyformCell(intArrayOf(0), ChannelValue.Scalar(0.5f)),
				KeyformCell(intArrayOf(1), ChannelValue.Scalar(1f)),
			),
		)

	/** Glue connecting [meshA] and [meshB] with a keyed intensity track. */
	private fun glue(meshA: String, meshB: String): Glue =
		Glue(DrawableId(meshA), DrawableId(meshB), emptyList(), ChannelGrids(mapOf(FormChannel.GLUE_INTENSITY to intensityTrack())))

	/** Model containing [glues] and [drawables] with one [angleX] parameter. */
	private fun model(glues: List<Glue> = emptyList(), drawables: List<Drawable> = emptyList()): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(angleX, angleX.raw, min = -1f, max = 1f, default = 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = emptyList(),
			rootPartId = null,
			glues = glues,
		)

	/**
	 * Meshless drawable keying opacity and draw order on [angleX].
	 *
	 * @param String id The drawable's id and name.
	 * @return Drawable The fixture drawable.
	 */
	private fun channelKeyedDrawable(id: String): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = null,
			geometryGrid = null,
			channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to intensityTrack(), FormChannel.DRAW_ORDER to intensityTrack())),
		)

	/** Flattens the row tree in pre-order. */
	private fun allRows(rows: List<TrackRow>): List<TrackRow> = rows.flatMap { row -> listOf(row) + allRows(row.children) }

	/** Row keys derive solely from their track or owner so pastes can reference keys without a sheet. */
	@Test
	fun aRowsKeyFollowsFromItsTrack() {
		val lattice = latticeRigModel()
		val projections =
			listOf(
				keyformSheetRows(model(glues = listOf(glue("a", "b"), glue("b", "c")), drawables = listOf(channelKeyedDrawable("d"))), angleX, labels()),
				keyformSheetRows(lattice, LATTICE_RIG_PARAMETER, labels()),
			)

		for (projection in projections) {
			assertTrue(projection.tracksByRowKey.isNotEmpty())
			assertEquals(projection.tracksByRowKey.keys.toList(), projection.tracksByRowKey.values.map(::sheetRowKeyOf))
			assertEquals(projection.ownerByRowKey.keys.toList(), projection.ownerByRowKey.values.map(::sheetRowKeyOf))
		}

		assertTrue("glue:a:b/GLUE_INTENSITY" in projections.first().tracksByRowKey && "drawable:d/OPACITY" in projections.first().tracksByRowKey, "the keys a saved fold state names")
		assertTrue("deformer:${LATTICE_RIG_HEAD.raw}/geometry" in projections.last().tracksByRowKey)
	}

	/** A folded summary mark reports partly selected when only a subset of its stacked keys is selected. */
	@Test
	fun aFoldedStackWithSomeKeysSelectedIsPartlySelected() {
		val projection = keyformSheetRows(model(drawables = listOf(channelKeyedDrawable("d"))), angleX, labels())
		val opacityKey = TrackKeyRef(angleX, "drawable:d/OPACITY", 1)
		val drawOrderKey = TrackKeyRef(angleX, "drawable:d/DRAW_ORDER", 1)

		/**
		 * Summary mark selection at position 1 for the given [selected] keys.
		 *
		 * @param Set selected The selected keys.
		 * @return TrackMarkSelection The summary selection state.
		 */
		fun summaryAtOne(selected: Set<TrackKeyRef>): TrackMarkSelection =
			summarizedMarks(projection.rows.single().withSelection(angleX, selected)).single { mark -> mark.position == 1f }.selection

		assertEquals(TrackMarkSelection.PartlySelected, summaryAtOne(setOf(opacityKey)), "the first track's key alone")
		assertEquals(TrackMarkSelection.PartlySelected, summaryAtOne(setOf(drawOrderKey)), "the second track's key alone")
		assertEquals(TrackMarkSelection.Selected, summaryAtOne(setOf(opacityKey, drawOrderKey)), "the whole stack")
		assertEquals(TrackMarkSelection.Unselected, summaryAtOne(emptySet()), "none of it")
	}

	/** Glue row keys derive from the mesh pair so removing an earlier glue preserves later keys. */
	@Test
	fun glueRowKeysSurviveAnEarlierRemoval() {
		val glueAB = glue("a", "b")
		val glueCD = glue("c", "d")
		val bothProjection = keyformSheetRows(model(glues = listOf(glueAB, glueCD)), angleX, labels())
		val cdOnlyProjection = keyformSheetRows(model(glues = listOf(glueCD)), angleX, labels())

		val cdKeysBefore = bothProjection.tracksByRowKey.keys.filter { key -> key.startsWith("glue:c:d") }
		val cdKeysAfter = cdOnlyProjection.tracksByRowKey.keys.filter { key -> key.startsWith("glue:c:d") }
		assertTrue(cdKeysBefore.isNotEmpty(), "the glue's track rows are keyed by its mesh pair")
		assertEquals(cdKeysBefore, cdKeysAfter, "removing another glue leaves this glue's row keys untouched")
	}

	/** Glue group rows display mesh names rather than raw ids. */
	@Test
	fun glueRowsAreLabeledWithDisplayNames() {
		val eyeLeft =
			Drawable(
				id = DrawableId("a"),
				name = "Eye L",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = null,
				geometryGrid = null,
			)
		val eyeRight = eyeLeft.copy(id = DrawableId("b"), name = "Eye R")
		val projection = keyformSheetRows(model(glues = listOf(glue("a", "b")), drawables = listOf(eyeLeft, eyeRight)), angleX, labels())

		val glueGroupRow = allRows(projection.rows).first { row -> row.key == "glue:a:b" }
		assertEquals("Eye L ↔ Eye R", glueGroupRow.label)
	}

	/** Drawable carrying geometry, channel, and blend-shape tracks. */
	private fun drawableWithEveryTrackKind(): Drawable =
		Drawable(
			id = DrawableId("d"),
			name = "d",
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = null,
			geometryGrid =
				KeyformGrid(
					listOf(KeyformAxis(angleX, floatArrayOf(-1f, 1f))),
					listOf(
						KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(0f, 0f))),
						KeyformCell(intArrayOf(1), MeshDeltaForm(floatArrayOf(1f, 0f))),
					),
				),
			channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to intensityTrack())),
			blendShapes =
				listOf(
					BlendShapeBinding(
						parameterId = angleX,
						keys = floatArrayOf(0f, 1f),
						neutralIndex = 0,
						forms = listOf(null, MeshForm(floatArrayOf(0f, 0f))),
					),
				),
		)

	/** Track filters drop matching rows during projection so summary marks omit hidden keys. */
	@Test
	fun eachFilterFlagDropsOnlyItsOwnRows() {
		val puppet = model(drawables = listOf(drawableWithEveryTrackKind()))
		val unfiltered = allRows(keyformSheetRows(puppet, angleX, labels()).rows)
		assertTrue(unfiltered.any { row -> row.key.endsWith("/geometry") }, "the unfiltered sheet lists geometry")
		assertTrue(unfiltered.any { row -> row.key.endsWith("/OPACITY") }, "and the channel track")
		assertTrue(unfiltered.any { row -> row.key.contains("/blend") }, "and the blend shape")

		val withoutGeometry = allRows(keyformSheetRows(puppet, angleX, labels(), KeyformTrackFilter(geometry = false)).rows)
		assertFalse(withoutGeometry.any { row -> row.key.endsWith("/geometry") }, "the geometry row is gone")
		assertTrue(withoutGeometry.any { row -> row.key.endsWith("/OPACITY") }, "the channel row is untouched")
		assertTrue(withoutGeometry.any { row -> row.key.contains("/blend") }, "so is the blend row")

		val withoutChannels = allRows(keyformSheetRows(puppet, angleX, labels(), KeyformTrackFilter(channels = false)).rows)
		assertFalse(withoutChannels.any { row -> row.key.endsWith("/OPACITY") }, "the channel row is gone")
		assertTrue(withoutChannels.any { row -> row.key.endsWith("/geometry") }, "the geometry row is untouched")

		val withoutBlends = allRows(keyformSheetRows(puppet, angleX, labels(), KeyformTrackFilter(blendShapes = false)).rows)
		assertFalse(withoutBlends.any { row -> row.key.contains("/blend") }, "the blend row is gone")
		assertTrue(withoutBlends.any { row -> row.key.endsWith("/geometry") }, "the geometry row is untouched")
	}

	/** An owner with all child tracks filtered out drops its group row as well. */
	@Test
	fun anOwnerWithEveryTrackFilteredOutLosesItsGroupRow() {
		val puppet = model(glues = listOf(glue("a", "b")))
		assertTrue(
			allRows(keyformSheetRows(puppet, angleX, labels()).rows).any { row -> row.key == "glue:a:b" },
			"the glue's only tracks are channels, so unfiltered it has a group row",
		)
		val filtered = keyformSheetRows(puppet, angleX, labels(), KeyformTrackFilter(channels = false))
		assertTrue(filtered.rows.isEmpty(), "with channels hidden the glue has no children left, so no group row either")
	}

	/** `hiddenByFilter` is true only when an active filter actually excluded rows. */
	@Test
	fun theProjectionReportsWhetherTheFilterDroppedAnything() {
		val puppet = model(drawables = listOf(drawableWithEveryTrackKind()))
		assertFalse(keyformSheetRows(puppet, angleX, labels()).hiddenByFilter, "nothing is filtered by default")
		assertTrue(
			keyformSheetRows(puppet, angleX, labels(), KeyformTrackFilter(geometry = false)).hiddenByFilter,
			"the drawable has a geometry track, so hiding geometry hid something",
		)

		// Glues have no geometry track, so disabling geometry hides nothing.
		val glueOnly = model(glues = listOf(glue("a", "b")))
		assertFalse(
			keyformSheetRows(glueOnly, angleX, labels(), KeyformTrackFilter(geometry = false)).hiddenByFilter,
			"a glue has no geometry track, so the geometry filter dropped nothing",
		)
		assertTrue(keyformSheetRows(glueOnly, angleX, labels(), KeyformTrackFilter(channels = false)).hiddenByFilter)
	}

	/** A search keeps every track of an owner it names, and only the named tracks of any other. */
	@Test
	fun aSearchKeepsNamedOwnersWholeAndNamedTracksAlone() {
		val eye = drawableWithEveryTrackKind().copy(id = DrawableId("eye"), name = "Eye")
		val puppet = model(drawables = listOf(eye, channelKeyedDrawable("mouth")))
		val rowKeysFor = { query: String -> allRows(keyformSheetRows(puppet, angleX, labels(), KeyformTrackFilter(query = query)).rows).map { row -> row.key } }
		val everything = allRows(keyformSheetRows(puppet, angleX, labels()).rows).map { row -> row.key }

		assertEquals(everything.filter { rowKey -> rowKey.startsWith("drawable:eye") }, rowKeysFor(" eYe "), "case and the spaces around it do not count")
		assertEquals(listOf("drawable:eye", "drawable:eye/OPACITY", "drawable:mouth", "drawable:mouth/OPACITY"), rowKeysFor("opacity"))
		assertEquals(listOf("drawable:mouth", "drawable:mouth/DRAW_ORDER"), rowKeysFor("draw_order"), "an owner with no such track is not listed")
		assertEquals(everything, rowKeysFor("  "))
	}

	/** A track a search hides has no binding or summary mark left, so no edit can reach its keys. */
	@Test
	fun aTrackASearchHidesCannotBeEdited() {
		val projection = keyformSheetRows(model(drawables = listOf(channelKeyedDrawable("mouth"))), angleX, labels(), KeyformTrackFilter(query = "opacity"))

		assertEquals(setOf("drawable:mouth/OPACITY"), projection.tracksByRowKey.keys)
		assertEquals(listOf(TrackKeyRef(angleX, "drawable:mouth/OPACITY", 0)), projection.summaryMembers("drawable:mouth", 0))
	}

	/** `hiddenBySearch` is true only when the search text left something out that the kind filter lists. */
	@Test
	fun theProjectionReportsWhetherTheSearchDroppedAnything() {
		val puppet = model(glues = listOf(glue("a", "b")))
		val projectionFor = { filter: KeyformTrackFilter -> keyformSheetRows(puppet, angleX, labels(), filter) }

		assertFalse(projectionFor(KeyformTrackFilter.All).hiddenBySearch)
		assertFalse(projectionFor(KeyformTrackFilter(query = "glue_intensity")).hiddenBySearch, "it names the only track")
		assertTrue(projectionFor(KeyformTrackFilter(query = "nose")).let { projection -> projection.hiddenBySearch && projection.rows.isEmpty() })
		assertTrue(projectionFor(KeyformTrackFilter(channels = false, query = "nose")).let { projection -> projection.hiddenByFilter && !projection.hiddenBySearch }, "the filter left it nothing to search")
	}

	/** Group rows populate `ownerByRowKey` alongside `ownerKindByRowKey`. */
	@Test
	fun groupRowsCarryTheirOwner() {
		val puppet = model(drawables = listOf(drawableWithEveryTrackKind()), glues = listOf(glue("a", "b")))
		val projection = keyformSheetRows(puppet, angleX, labels())
		assertEquals(KeyformOwner.Drawable(DrawableId("d")), projection.ownerByRowKey["drawable:d"])
		assertEquals(KeyformOwner.Glue(DrawableId("a"), DrawableId("b")), projection.ownerByRowKey["glue:a:b"])
		assertEquals(
			projection.ownerKindByRowKey.keys,
			projection.ownerByRowKey.keys,
			"the two group-row maps are keyed alike - a row with an icon but no owner would show a dead menu",
		)
	}

	/** Blend-shape marks have no track ref and are not editable. */
	@Test
	fun blendShapeMarksAreNotEditable() {
		val binding =
			BlendShapeBinding(
				parameterId = angleX,
				keys = floatArrayOf(0f, 1f),
				neutralIndex = 0,
				forms = listOf(null, MeshForm(floatArrayOf(0f, 0f))),
			)
		val drawable =
			Drawable(
				id = DrawableId("d"),
				name = "d",
				parentDeformerId = null,
				blendMode = BlendMode.Normal,
				maskedBy = emptyList(),
				mesh = null,
				geometryGrid = null,
				blendShapes = listOf(binding),
			)
		val projection = keyformSheetRows(model(drawables = listOf(drawable)), angleX, labels())

		val blendRows = allRows(projection.rows).filter { row -> row.key.contains("/blend") }
		assertTrue(blendRows.isNotEmpty(), "the binding projects a blend row")
		val blendMarks = blendRows.flatMap { row -> row.marks }
		assertTrue(blendMarks.isNotEmpty(), "the blend row carries its key marks")
		assertTrue(blendMarks.none { mark -> mark.editable }, "no blend mark may accept a drag or a selection")
	}

	/** Unkeyed Pose-mode lattice edits show a pending ring on the warp's geometry row only. */
	@Test
	fun aPendingLatticeRingsItsGeometryRowAtThePose() {
		val held = setOf<KeyformTrackRef>(KeyformTrackRef.Geometry(KeyformOwner.Deformer(LATTICE_RIG_BODY)))
		val rows = allRows(keyformSheetRows(latticeRigModel(), LATTICE_RIG_PARAMETER, labels(), heldTracks = held, poseValue = 0.5f).rows)

		assertEquals(0.5f, rows.single { row -> row.key == "deformer:${LATTICE_RIG_BODY.raw}/geometry" }.pendingAt)
		assertNull(rows.single { row -> row.key == "deformer:${LATTICE_RIG_HEAD.raw}/geometry" }.pendingAt)
		assertTrue(rows.filter { row -> row.key != "deformer:${LATTICE_RIG_BODY.raw}/geometry" }.all { row -> row.pendingAt == null }, "a row holding nothing carries no ring")
		assertEquals(setOf("deformer:${LATTICE_RIG_BODY.raw}"), keyformSheetRows(latticeRigModel(), LATTICE_RIG_PARAMETER, labels(), heldTracks = held, poseValue = 0.5f).heldGroupRowKeys)
	}

	/** Held channel values show a pending ring on that owner's channel row only. */
	@Test
	fun aHeldValueRingsItsChannelRowAtThePose() {
		val held = setOf<KeyformTrackRef>(KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Drawable(DrawableId("a")), FormChannel.OPACITY)))
		val rows = allRows(keyformSheetRows(model(drawables = listOf(channelKeyedDrawable("a"), channelKeyedDrawable("b"))), angleX, labels(), heldTracks = held, poseValue = 0.25f).rows)

		assertEquals(0.25f, rows.single { row -> row.key == "drawable:a/OPACITY" }.pendingAt)
		assertNull(rows.single { row -> row.key == "drawable:a/DRAW_ORDER" }.pendingAt, "the owner's other channel")
		assertNull(rows.single { row -> row.key == "drawable:b/OPACITY" }.pendingAt, "another owner's same channel")
		assertNull(rows.single { row -> row.key == "drawable:a" }.pendingAt, "group rows carry no ring")
	}

	/** A warp with a held lattice appears even on parameters it does not key yet. */
	@Test
	fun aHeldLatticeListsBeforeItKeysOnTheParameter() {
		val held = setOf<KeyformTrackRef>(KeyformTrackRef.Geometry(KeyformOwner.Deformer(LATTICE_RIG_BODY)))
		val projection = keyformSheetRows(latticeRigModel(), ParameterId("ParamOther"), labels(), heldTracks = held, poseValue = 0.5f)
		val groupKey = "deformer:${LATTICE_RIG_BODY.raw}"
		val rowKey = "$groupKey/geometry"

		assertEquals(listOf(groupKey), projection.rows.map { row -> row.key }, "only the held warp lists")
		val geometryRow = projection.rows.single().children.single()
		assertEquals(rowKey, geometryRow.key)
		assertTrue(geometryRow.marks.isEmpty(), "no keys on this parameter yet")
		assertEquals(0.5f, geometryRow.pendingAt)
		assertEquals(KeyformTrackRef.Geometry(KeyformOwner.Deformer(LATTICE_RIG_BODY)), projection.tracksByRowKey[rowKey], "the row aims I at the warp")
		assertEquals(setOf(groupKey), projection.heldGroupRowKeys)
	}

	/** Held channel values list on unkeyed parameters only when the owner keys that channel elsewhere. */
	@Test
	fun aHeldValueListsBeforeItKeysOnTheParameter() {
		val held =
			setOf<KeyformTrackRef>(
				KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Drawable(DrawableId("keyedElsewhere")), FormChannel.OPACITY)),
				KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Drawable(DrawableId("unkeyed")), FormChannel.OPACITY)),
			)
		val drawables = listOf(channelKeyedDrawable("keyedElsewhere"), channelKeyedDrawable("unkeyed").copy(channelGrids = ChannelGrids(emptyMap())))
		val projection = keyformSheetRows(model(drawables = drawables), ParameterId("ParamOther"), labels(), heldTracks = held, poseValue = 0.25f)
		val rows = allRows(projection.rows)

		assertEquals(listOf("drawable:keyedElsewhere", "drawable:keyedElsewhere/OPACITY"), rows.map { row -> row.key })
		val opacityRow = rows.single { row -> row.key == "drawable:keyedElsewhere/OPACITY" }
		assertTrue(opacityRow.marks.isEmpty(), "no keys on this parameter yet")
		assertEquals(0.25f, opacityRow.pendingAt)
		assertEquals(setOf("drawable:keyedElsewhere"), projection.heldGroupRowKeys)
	}

	/** Kind filters hide held rows and report `hiddenByFilter`. */
	@Test
	fun theKindFilterHidesAHeldRowToo() {
		val held = setOf<KeyformTrackRef>(KeyformTrackRef.Geometry(KeyformOwner.Deformer(LATTICE_RIG_BODY)))
		val projection = keyformSheetRows(latticeRigModel(), ParameterId("ParamOther"), labels(), KeyformTrackFilter(geometry = false), held, 0.5f)

		assertTrue(projection.rows.isEmpty())
		assertTrue(projection.hiddenByFilter)
		assertTrue(projection.heldGroupRowKeys.isEmpty())
	}

	/**
	 * Skin rig with its lower bone's offsets keyed on [parameterId] and no drawable geometry grid.
	 *
	 * @param ParameterId parameterId The parameter.
	 * @return PuppetModel The modified rig.
	 */
	private fun rigKeyedOnlyThroughAWeight(parameterId: ParameterId): PuppetModel {
		val rig = SkinTestRig.model()
		val offsets = KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(6))), KeyformCell(intArrayOf(1), MeshDeltaForm(FloatArray(6)))))

		return rig.copy(
			drawables =
				rig.drawables.map { drawable ->
					val skin = drawable.skin ?: return@map drawable
					drawable.copy(geometryGrid = null, skin = SkinBinding(listOf(skin.influences[0], skin.influences[1].copy(offsetGrid = offsets))))
				},
		)
	}

	/**
	 * Skinned drawables list read-only rows for weighted deformers with keyed offsets, excluded from group summaries.
	 */
	@Test
	fun aSkinnedDrawableListsEachWeightedDeformersKeyedOffsets() {
		// Rename the lower bone to verify the row label uses its name while its key uses its id.
		val rig = SkinTestRig.model().let { model -> model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == SkinTestRig.lower) deformer.copy(name = "Lower Arm") else deformer }) }
		val projection = keyformSheetRows(rig, SkinTestRig.turn, labels())
		val strip = projection.rows.single { row -> row.key == "drawable:strip" }
		val weightRow = strip.children.last()

		assertEquals(listOf("drawable:strip/geometry", "drawable:strip/weight:lower"), strip.children.map { child -> child.key }, "the upper bone keys no offsets, so it has no row")
		assertEquals("Lower Arm", weightRow.label, "the deformer's own name")
		assertEquals(TrackRowTone.Alternate, weightRow.tone)
		assertEquals(listOf(-1f, 0f, 1f), weightRow.marks.map { mark -> mark.position })
		assertTrue(weightRow.marks.all { mark -> mark.shape == TrackKeyShape.Circle && !mark.editable }, "keys of a keyform grid, and not editable")
		assertNull(projection.tracksByRowKey[weightRow.key], "no track stands behind the row")
		assertEquals(KeyformTrackRef.Geometry(KeyformOwner.Drawable(SkinTestRig.strip)), projection.tracksByRowKey["drawable:strip/geometry"], "the drawable's own track is still its own")
		assertTrue(projection.summaryMembersByRowKey.getValue("drawable:strip").flatten().all { key -> key.rowKey == "drawable:strip/geometry" }, "the summary stands for the editable keys alone")
		assertEquals(3, summarizedMarks(strip).size)
	}

	/** Drawables keyed only through a weighted deformer's offsets still appear on that parameter. */
	@Test
	fun aDrawableKeyedOnlyThroughAWeightedDeformerStillLists() {
		val sway = ParameterId("Sway")
		val rig = rigKeyedOnlyThroughAWeight(sway)
		val projection = keyformSheetRows(rig, sway, labels())
		val strip = projection.rows.single()

		assertEquals("drawable:strip", strip.key, "nothing else in the rig keys the parameter")
		assertEquals(listOf("drawable:strip/weight:lower"), strip.children.map { child -> child.key })
		assertEquals(listOf(0f, 1f), strip.children.single().marks.map { mark -> mark.position })
		assertEquals(emptyList(), summarizedMarks(strip), "a row of keys that cannot be edited gives the folded drawable no summary")
		assertTrue(allRows(keyformSheetRows(rig, SkinTestRig.turn, labels()).rows).none { row -> row.key.startsWith("drawable:strip") }, "on a parameter the offsets do not key, the strip has no row")
	}

	/** Weight offset rows are controlled by the geometry filter. */
	@Test
	fun theWeightRowsFollowTheGeometryFilter() {
		val sway = ParameterId("Sway")
		val rig = rigKeyedOnlyThroughAWeight(sway)
		val withoutGeometry = keyformSheetRows(rig, sway, labels(), KeyformTrackFilter(geometry = false))
		val geometryAlone = keyformSheetRows(rig, sway, labels(), KeyformTrackFilter(channels = false, blendShapes = false))

		assertEquals(emptyList(), withoutGeometry.rows)
		assertTrue(withoutGeometry.hiddenByFilter, "and the empty sheet can say a filter hid them")
		assertEquals(listOf("drawable:strip/weight:lower"), geometryAlone.rows.single().children.map { child -> child.key })
		assertFalse(geometryAlone.hiddenByFilter)
	}
}