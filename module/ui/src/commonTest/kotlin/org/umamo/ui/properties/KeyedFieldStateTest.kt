package org.umamo.ui.properties

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.kit.field.KeyedFieldState
import kotlin.test.Test
import kotlin.test.assertEquals

/** Pins the keyed-field tint states that signal whether an edit sits on a key, between keys, or unkeyed. */
class KeyedFieldStateTest {
	private val angleX = ParameterId("ParamAngleX")
	private val angleY = ParameterId("ParamAngleY")
	private val drawableId = DrawableId("d")
	private val target = KeyableTarget(KeyformOwner.Drawable(drawableId), FormChannel.OPACITY)

	private fun opacityTrack(): KeyformGrid<ChannelValue> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, floatArrayOf(-30f, 0f, 30f))),
			listOf(
				KeyformCell<ChannelValue>(intArrayOf(0), ChannelValue.Scalar(0f)),
				KeyformCell<ChannelValue>(intArrayOf(1), ChannelValue.Scalar(0.5f)),
				KeyformCell<ChannelValue>(intArrayOf(2), ChannelValue.Scalar(1f)),
			),
		)

	/** Opacity keyed on both parameters at -30 / 0 / 30 each. */
	private fun twoAxisOpacityTrack(): KeyformGrid<ChannelValue> =
		KeyformGrid(
			listOf(KeyformAxis(angleX, floatArrayOf(-30f, 0f, 30f)), KeyformAxis(angleY, floatArrayOf(-30f, 0f, 30f))),
			(0..2).flatMap { yIndex ->
				(0..2).map { xIndex ->
					KeyformCell<ChannelValue>(intArrayOf(xIndex, yIndex), ChannelValue.Scalar(0.5f))
				}
			},
		)

	private fun model(channelGrids: ChannelGrids): PuppetModel =
		PuppetModel(
			parameters =
				listOf(
					Parameter(angleX, angleX.raw, min = -30f, max = 30f, default = 0f),
					Parameter(angleY, angleY.raw, min = -30f, max = 30f, default = 0f),
				),
			parts = emptyList(),
			deformers = emptyList(),
			drawables =
				listOf(
					Drawable(
						id = drawableId,
						name = "d",
						parentDeformerId = null,
						blendMode = BlendMode.Normal,
						maskedBy = emptyList(),
						mesh = null,
						geometryGrid = null,
						channelGrids = channelGrids,
					),
				),
			rootChildren = emptyList(),
			rootPartId = null,
		)

	private fun stateAt(
		channelGrids: ChannelGrids,
		pose: Map<ParameterId, Float>,
		pending: Map<KeyableTarget, ChannelValue> = emptyMap(),
	): KeyedFieldState =
		keyedFieldStateOf(
			puppet = model(channelGrids),
			target = target,
			pose = pose,
			pendingEdits = pending,
		)

	/** An untracked channel is not keyed, so the field looks ordinary. */
	@Test
	fun anUntrackedChannelIsNone() {
		assertEquals(KeyedFieldState.None, stateAt(ChannelGrids.Empty, mapOf(angleX to 0f)))
	}

	/** The state follows the track's own axes, ignoring unrelated pose parameters. */
	@Test
	fun theStateFollowsTheTracksOwnAxes() {
		val grids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityTrack()))
		assertEquals(KeyedFieldState.OnKey, stateAt(grids, mapOf(angleX to 0f)), "on a key of its own axis")
		assertEquals(
			KeyedFieldState.OnKey,
			stateAt(grids, mapOf(angleX to 0f, angleY to 17f)),
			"an unrelated parameter's value is irrelevant",
		)
	}

	/** Exactly on a key: editing here writes that key. */
	@Test
	fun onAKeyIsOnKey() {
		val grids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityTrack()))
		assertEquals(KeyedFieldState.OnKey, stateAt(grids, mapOf(angleX to 0f)))
		assertEquals(KeyedFieldState.OnKey, stateAt(grids, mapOf(angleX to 30f)))
	}

	/** A parameter absent from the pose resolves at its default, matching the evaluator. */
	@Test
	fun aMissingPoseValueResolvesAtTheParameterDefault() {
		val grids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityTrack()))
		assertEquals(KeyedFieldState.OnKey, stateAt(grids, emptyMap()), "the default, 0, is a key")
	}

	/** A multi-axis track is on-key only when every axis sits on a key. */
	@Test
	fun aMultiAxisTrackNeedsEveryAxisOnAKey() {
		val grids = ChannelGrids(mapOf(FormChannel.OPACITY to twoAxisOpacityTrack()))
		assertEquals(KeyedFieldState.OnKey, stateAt(grids, mapOf(angleX to 0f, angleY to 30f)))
		assertEquals(
			KeyedFieldState.BetweenKeys,
			stateAt(grids, mapOf(angleX to 0f, angleY to 15f)),
			"between keys on the second axis is still between keys",
		)
	}

	/** Within the evaluator's snap tolerance still counts as on-key, matching what is rendered. */
	@Test
	fun withinTheSnapToleranceIsStillOnKey() {
		val grids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityTrack()))
		assertEquals(KeyedFieldState.OnKey, stateAt(grids, mapOf(angleX to 0.0005f)))
	}

	/** Between keys: an edit here is lost unless explicitly keyed. */
	@Test
	fun betweenKeysIsBetweenKeys() {
		assertEquals(
			KeyedFieldState.BetweenKeys,
			stateAt(ChannelGrids(mapOf(FormChannel.OPACITY to opacityTrack())), mapOf(angleX to 15f)),
		)
	}

	/** A pending edit outranks every other state - it is the one carrying a warning. */
	@Test
	fun aPendingEditWinsOverEveryOtherState() {
		val pending = mapOf(target to ChannelValue.Scalar(0.9f))
		val grids = ChannelGrids(mapOf(FormChannel.OPACITY to opacityTrack()))
		assertEquals(
			KeyedFieldState.ModifiedUnkeyed,
			stateAt(grids, mapOf(angleX to 0f), pending),
			"even sitting on a key",
		)
		assertEquals(KeyedFieldState.ModifiedUnkeyed, stateAt(grids, mapOf(angleX to 15f), pending), "and between keys")
	}

	/** An untracked channel is never tinted, even while a scrub writes to the pending buffer. */
	@Test
	fun anUntrackedChannelIsNeverTintedEvenMidScrub() {
		val pending = mapOf(target to ChannelValue.Scalar(0.9f))
		assertEquals(KeyedFieldState.None, stateAt(ChannelGrids.Empty, mapOf(angleX to 0f), pending))
		assertEquals(KeyedFieldState.None, stateAt(ChannelGrids.Empty, emptyMap(), pending), "and at any pose")
	}
}