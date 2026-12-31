package org.umamo.edit.transform

import org.umamo.edit.DepthSurface
import org.umamo.edit.MAX_PROPORTIONAL_RADIUS_WORLD
import org.umamo.edit.MIN_PROPORTIONAL_RADIUS_WORLD
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.PIVOT_DEPTH_LIMIT
import org.umamo.edit.ParameterChoice
import org.umamo.edit.ParameterUnit
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.booleanValue
import org.umamo.edit.choiceValue
import org.umamo.edit.floatValue
import kotlin.math.PI

/*
 * Geometry-free side of the modal transforms' operation settings strip: parameter keys, row builders, and
 * proportional row state.  The 2D viewport registrations live in :ui (TransformAdjustRegistration.kt in
 * org.umamo.ui.transform) because they need :render's evaluator.  The UV editor's registration lives in
 * UvTransformAdjust.kt beside this file.
 *
 * Axis locks have no dedicated row because locking only zeroes a Grab component or pins a Scale factor to 1,
 * which the per-component rows already express.  A Rotate's Axis row is separate: it identifies the turn axis.
 */

/** The widest angle an Angle row accepts, in degrees either way. */
const val TRANSFORM_ANGLE_LIMIT = 360f

/** The smallest factor a Scale row accepts - a zero scale would collapse the geometry. */
const val TRANSFORM_SCALE_MIN = 0.01f

/** The largest factor a Scale row accepts. */
const val TRANSFORM_SCALE_MAX = 100f

/** The Scale rows' scrub step. */
const val TRANSFORM_SCALE_STEP = 0.01f

/** The farthest a Move row reaches either way, in the gesture space's units (world px or texels). */
private const val TRANSFORM_MOVE_LIMIT = 100_000f

/** The Proportional Size row's scrub step, in the gesture space's units. */
private const val PROPORTIONAL_SIZE_STEP = 1f

/** The Vertex Slide Factor row's scrub step. */
private const val SLIDE_FACTOR_STEP = 0.01f

/**
 * Transform parameters applied in the gesture's coordinate space: world space in the 2D viewport (x right,
 * y world Z up) and display texels in the UV editor (x right, y up).  Depth fields apply only in world space.
 *
 * For Rotate, Y is the in-plane view axis; X and Z rotate in depth about [pivotDepth] over [depthSurface].
 *
 * @property Float        deltaX          The Grab translation's x, in the positions' space (identity 0 for other
 *                                        operators).
 * @property Float        deltaY          The Grab translation's y, in the positions' space (up: world Z in the 2D viewport).
 * @property Float        factorX         The Scale factor along x, unitless (identity 1 for other operators).
 * @property Float        factorY         The Scale factor along y, unitless.
 * @property Float        rotationRadians The Rotate angle in the positions' sense (identity 0 for others); about X
 *                                        or Z, positive turns the front toward +x or tilts it toward -z.
 * @property RotationAxis rotationAxis    The axis the Rotate turns about (Y for other operators).
 * @property Float        pivotDepth      The pivot's depth along world Y, positive into the screen, in world px.
 * @property DepthSurface depthSurface    How deep the points sit before a turn about X or Z.
 * @property Float        deltaDepth      The Grab's move along world Y, positive into the screen, in world px (identity 0;
 *                                        read only for points that carry depth).
 */
class TransformGestureParameters(
	val deltaX: Float,
	val deltaY: Float,
	val factorX: Float,
	val factorY: Float,
	val rotationRadians: Float,
	val rotationAxis: RotationAxis = RotationAxis.Y,
	val pivotDepth: Float = 0f,
	val depthSurface: DepthSurface = DepthSurface.Unchanged,
	val deltaDepth: Float = 0f,
) {
	/**
	 * The axis a Scale by these factors is locked to, or null for none.  An axis lock pins the other axis's factor at 1,
	 * so two factors that differ, one of them 1, are a Scale locked to the other one's axis.
	 */
	val scaleLockAxis: TransformAxisConstraint?
		get() =
			when {
				factorX == factorY -> null
				factorY == 1f -> TransformAxisConstraint.AxisX
				factorX == 1f -> TransformAxisConstraint.AxisZ
				else -> null
			}

	/**
	 * The one factor a Scale by these factors gives whatever scales by one number, as a whole bone does: the locked
	 * axis's factor under an axis lock, which pins the other at 1, and the x factor otherwise.
	 */
	val uniformFactor: Float get() = if (scaleLockAxis == TransformAxisConstraint.AxisZ) factorY else factorX

	companion object {
		/** The parameters that move nothing. */
		val IDENTITY = TransformGestureParameters(0f, 0f, 1f, 1f, 0f)
	}
}

/** The parameter keys the transform gestures' rows carry (the strip maps them to labels). */
object TransformParameterKeys {
	const val MOVE_X = "transform.moveX"
	const val MOVE_Y = "transform.moveY"
	const val MOVE_Z = "transform.moveZ"
	const val MOVE_DEPTH = "transform.moveDepth"
	const val ANGLE = "transform.angle"
	const val SCALE_X = "transform.scaleX"
	const val SCALE_Y = "transform.scaleY"
	const val SCALE_Z = "transform.scaleZ"
	const val PROPORTIONAL = "transform.proportional"
	const val FALLOFF = "transform.falloff"
	const val PROPORTIONAL_SIZE = "transform.proportionalSize"
	const val CONNECTED_ONLY = "transform.connectedOnly"
	const val SLIDE_FACTOR = "transform.slideFactor"
	const val ENVELOPE_FACTOR = "transform.envelopeFactor"
	const val AXIS = "transform.axis"
	const val PIVOT_DEPTH = "transform.pivotDepth"
	const val DEPTH_SURFACE = "transform.depthSurface"

	/** The label-key prefix of the Axis row's choices; the axis's [RotationAxis.choiceKey] follows it. */
	const val AXIS_CHOICE_PREFIX = "transform.axis."

	/** The label-key prefix of the Surface row's choices; the surface's [DepthSurface.choiceKey] follows it. */
	const val DEPTH_SURFACE_CHOICE_PREFIX = "transform.depthSurface."

	/** The label-key prefix of the Falloff row's choices; the curve's [ProportionalFalloff.choiceKey] follows it. */
	const val FALLOFF_CHOICE_PREFIX = "transform.falloff."

	/**
	 * Keys for the proportional rows.  An adjustment that set one of them is the rigger setting proportional editing, which
	 * the session then takes up.  A transform whose rows did not start from the session's own state (a value typed
	 * in a panel registers them off) writes back only on these, so moving a Move row never switches it off.
	 */
	val PROPORTIONAL_ROWS: Set<String> = setOf(PROPORTIONAL, FALLOFF, PROPORTIONAL_SIZE, CONNECTED_ONLY)

	/**
	 * The depth rows a depth rotation's strip writes back: the pivot's depth and the surface stick for the next
	 * turn, as the proportional rows do; the Axis row is the one gesture's own.
	 */
	val DEPTH_ROWS: Set<String> = setOf(PIVOT_DEPTH, DEPTH_SURFACE)
}

/**
 * The space a transform's rows read in - which decides the axis labels and the sign conventions.
 */
enum class TransformRowSpace {
	/**
	 * World units in a 2D viewport, where positions' y runs up and is world Z (right-handed, Y into the screen, Z up).
	 */
	World,

	/**
	 * Display texels in the UV editor, where the vertical row reads y down and the angle sign flips to match.
	 */
	UvDisplay,
}

/**
 * The proportional-editing rows' values: whether it applied, the curve, the radius in the gesture
 * space's units, and Connected Only.  Built from the session state at confirm and read back from the
 * rows at each adjustment.
 *
 * @property Boolean             enabled       Whether the halo applies.
 * @property ProportionalFalloff falloff       The falloff curve.
 * @property Float               radius        The influence radius, in the gesture space's units.
 * @property Boolean             connectedOnly Whether influence spreads only along mesh edges.
 */
class ProportionalRows(
	val enabled: Boolean,
	val falloff: ProportionalFalloff,
	val radius: Float,
	val connectedOnly: Boolean,
) {
	/**
	 * Returns the proportional state described by these rows, or null when disabled.  Callers writing back
	 * to the session's world radius from another space substitute their own radius.
	 *
	 * @return ProportionalEditState? The state, or null.
	 */
	fun asState(): ProportionalEditState? = if (enabled) ProportionalEditState(falloff, radius, connectedOnly) else null

	companion object {
		/**
		 * The rows for the session's live state at confirm, with [radius] the radius the gesture actually
		 * used (the session's world radius in the viewport, the editor's texel radius in the UV editor)
		 * and the defaults standing in for the curve and the flag while the state is off.
		 *
		 * @param ProportionalEditState? state  The session's proportional state, or null while off.
		 * @param Float                  radius The radius the gesture ran with, in the gesture space's units.
		 * @return ProportionalRows The rows.
		 */
		fun of(state: ProportionalEditState?, radius: Float): ProportionalRows =
			ProportionalRows(
				enabled = state != null,
				falloff = state?.falloff ?: ProportionalFalloff.Smooth,
				radius = radius,
				connectedOnly = state?.connectedOnly ?: false,
			)
	}
}

/**
 * Builds the operation settings strip rows for a committed transform operator.  Vertex Slide has no rows here
 * (see [slideParameters]).
 *
 * @param MeshOperatorKind           kind            The operator that ran.
 * @param TransformGestureParameters parameters      The numbers it landed with, in the gesture space's units.
 * @param TransformRowSpace          space           The space the rows read in.
 * @param ProportionalRows?          proportional    The proportional rows, or null when the gesture took no
 *                                                   weights (Object mode, a suppressed auto-grab).
 * @param Boolean                    rotatesInDepth  True when a Rotate could turn in depth (Pose mode).
 * @param Boolean                    movesInDepth    True when a Grab moved points that carry depth (a lattice).
 * @param Boolean                    scalesUniformly True when a Scale moved a whole bone (uniform or axis-locked
 *                                                   single-number scale).
 * @return List The rows, empty for an operator that has none.
 */
fun transformParameters(
	kind: MeshOperatorKind,
	parameters: TransformGestureParameters,
	space: TransformRowSpace,
	proportional: ProportionalRows?,
	rotatesInDepth: Boolean = false,
	movesInDepth: Boolean = false,
	scalesUniformly: Boolean = false,
): List<OperatorParameter> {
	val rows = ArrayList<OperatorParameter>()

	when (kind) {
		MeshOperatorKind.Grab -> {
			rows.add(moveRow(TransformParameterKeys.MOVE_X, parameters.deltaX))
			rows.add(moveRow(space.verticalMoveKey, space.rowVertical(parameters.deltaY)))

			if (movesInDepth) {
				rows.add(moveRow(TransformParameterKeys.MOVE_DEPTH, parameters.deltaDepth))
			}
		}

		MeshOperatorKind.Rotate -> {
			rows.add(
				OperatorParameter.FloatParameter(
					TransformParameterKeys.ANGLE,
					TransformParameterKeys.ANGLE,
					space.rowDegrees(parameters.rotationRadians),
					-TRANSFORM_ANGLE_LIMIT,
					TRANSFORM_ANGLE_LIMIT,
					unit = ParameterUnit.Degrees,
				),
			)

			if (rotatesInDepth) {
				rows.addAll(depthRotationParameters(parameters))
			}
		}

		MeshOperatorKind.Scale -> {
			// One number locked to an axis is that axis's row alone.  The row left out reads back as the 1 the lock
			// pinned it at, so a rerun keeps the lock.
			when (if (scalesUniformly) parameters.scaleLockAxis else null) {
				null -> {
					rows.add(scaleRow(TransformParameterKeys.SCALE_X, parameters.factorX, ratioPartnerKey = space.verticalScaleKey, uniformWithPartner = scalesUniformly))
					rows.add(scaleRow(space.verticalScaleKey, parameters.factorY))
				}

				TransformAxisConstraint.AxisX -> {
					rows.add(scaleRow(TransformParameterKeys.SCALE_X, parameters.factorX))
				}

				TransformAxisConstraint.AxisZ -> {
					rows.add(scaleRow(space.verticalScaleKey, parameters.factorY))
				}
			}
		}

		MeshOperatorKind.VertexSlide -> {
			return emptyList()
		}

		// An envelope's size can be 0, so the row goes down to a factor of 0 where a Scale row stops short.
		MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> {
			rows.add(
				OperatorParameter.FloatParameter(
					TransformParameterKeys.ENVELOPE_FACTOR,
					TransformParameterKeys.ENVELOPE_FACTOR,
					parameters.uniformFactor,
					0f,
					TRANSFORM_SCALE_MAX,
					TRANSFORM_SCALE_STEP,
				),
			)
		}
	}

	if (proportional != null) {
		rows.addAll(proportionalParameters(proportional))
	}

	return rows
}

/**
 * The gesture parameters the strip's rows mean - the inverse of [transformParameters], back into the
 * gesture space's form the operator math takes.  A missing row reads as identity, so the rows of one
 * operator never move another, and a Rotate without depth rows turns in the plane.
 *
 * @param MeshOperatorKind  kind       The operator the rows belong to.
 * @param TransformRowSpace space      The space the rows read in.
 * @param List              parameters The rows, possibly edited.
 * @return TransformGestureParameters The parameters to apply.
 */
fun transformGestureParametersOf(
	kind: MeshOperatorKind,
	space: TransformRowSpace,
	parameters: List<OperatorParameter>,
): TransformGestureParameters =
	when (kind) {
		MeshOperatorKind.Grab -> {
			TransformGestureParameters(
				deltaX = parameters.floatValue(TransformParameterKeys.MOVE_X, 0f),
				deltaY = space.rowVertical(parameters.floatValue(space.verticalMoveKey, 0f)),
				factorX = 1f,
				factorY = 1f,
				rotationRadians = 0f,
				deltaDepth = parameters.floatValue(TransformParameterKeys.MOVE_DEPTH, 0f),
			)
		}

		MeshOperatorKind.Rotate -> {
			TransformGestureParameters(
				deltaX = 0f,
				deltaY = 0f,
				factorX = 1f,
				factorY = 1f,
				rotationRadians = space.radiansOfRow(parameters.floatValue(TransformParameterKeys.ANGLE, 0f)),
				rotationAxis = rotationAxisOf(parameters.choiceValue(TransformParameterKeys.AXIS, RotationAxis.Y.choiceKey)),
				pivotDepth = parameters.floatValue(TransformParameterKeys.PIVOT_DEPTH, 0f),
				depthSurface = depthSurfaceOf(parameters.choiceValue(TransformParameterKeys.DEPTH_SURFACE, DepthSurface.Unchanged.choiceKey)),
			)
		}

		MeshOperatorKind.Scale -> {
			TransformGestureParameters(
				deltaX = 0f,
				deltaY = 0f,
				factorX = parameters.floatValue(TransformParameterKeys.SCALE_X, 1f),
				factorY = parameters.floatValue(space.verticalScaleKey, 1f),
				rotationRadians = 0f,
			)
		}

		MeshOperatorKind.VertexSlide -> {
			TransformGestureParameters.IDENTITY
		}

		MeshOperatorKind.EnvelopeRadius, MeshOperatorKind.EnvelopeFalloff -> {
			val factor = parameters.floatValue(TransformParameterKeys.ENVELOPE_FACTOR, 1f)

			TransformGestureParameters(deltaX = 0f, deltaY = 0f, factorX = factor, factorY = factor, rotationRadians = 0f)
		}
	}

/**
 * The proportional rows the strip's rows carry, or null when the gesture registered none.
 *
 * @param List parameters The rows, possibly edited.
 * @return ProportionalRows? The rows' values, or null.
 */
fun proportionalRowsOf(parameters: List<OperatorParameter>): ProportionalRows? {
	if (parameters.none { parameter -> parameter.key == TransformParameterKeys.PROPORTIONAL }) {
		return null
	}

	return ProportionalRows(
		enabled = parameters.booleanValue(TransformParameterKeys.PROPORTIONAL, false),
		falloff = parameters.falloffValue(TransformParameterKeys.FALLOFF),
		radius = parameters.floatValue(TransformParameterKeys.PROPORTIONAL_SIZE, MIN_PROPORTIONAL_RADIUS_WORLD),
		connectedOnly = parameters.booleanValue(TransformParameterKeys.CONNECTED_ONLY, false),
	)
}

/**
 * Re-derives [transform]'s proportional halos from its frozen positions using the rows' proportional
 * settings, when present.  Safe only for a retained (non-live) capture.
 *
 * @param ModalTransformCapture transform  The frozen capture.
 * @param List                  parameters The rows, possibly edited.
 * @return ProportionalRows? The rows the halos were derived under, or null when the rows carry none
 *                           (the capture is left as it was).
 */
fun rederiveProportionalHalos(transform: ModalTransformCapture, parameters: List<OperatorParameter>): ProportionalRows? {
	val rows = proportionalRowsOf(parameters) ?: return null
	val state = rows.asState()
	transform.applyProportional(state, state?.radiusWorld ?: 0f)

	return rows
}

/**
 * Builds the strip's Factor row for a Vertex Slide, recording how far along its edge the vertex landed.
 *
 * @param Float factor The landed factor in [0, 1].
 * @return List The Factor row.
 */
fun slideParameters(factor: Float): List<OperatorParameter> =
	listOf(OperatorParameter.FloatParameter(TransformParameterKeys.SLIDE_FACTOR, TransformParameterKeys.SLIDE_FACTOR, factor, 0f, 1f, SLIDE_FACTOR_STEP))

/**
 * The stable key of a falloff curve, spelled in lower camel case (smooth, inverseSquare) as
 * the Falloff row stores and the mesh.proportional.falloff command ids end with.
 */
val ProportionalFalloff.choiceKey: String
	get() = name.replaceFirstChar { first -> first.lowercaseChar() }

/**
 * Creates a Falloff choice parameter listing every curve.
 *
 * @param String              key     The parameter key.
 * @param ProportionalFalloff falloff The selected curve.
 * @return OperatorParameter The choice parameter.
 */
internal fun falloffRow(key: String, falloff: ProportionalFalloff): OperatorParameter =
	OperatorParameter.ChoiceParameter(
		key,
		key,
		falloff.choiceKey,
		ProportionalFalloff.entries.map { curve -> ParameterChoice(curve.choiceKey, TransformParameterKeys.FALLOFF_CHOICE_PREFIX + curve.choiceKey) },
	)

/**
 * Reads the falloff curve stored in a [falloffRow], defaulting to [ProportionalFalloff.Smooth] when absent.
 *
 * @param String key The parameter key.
 * @return ProportionalFalloff The curve.
 */
internal fun List<OperatorParameter>.falloffValue(key: String): ProportionalFalloff {
	val choice = choiceValue(key, ProportionalFalloff.Smooth.choiceKey)

	return ProportionalFalloff.entries.firstOrNull { falloff -> falloff.choiceKey == choice } ?: ProportionalFalloff.Smooth
}

/**
 * The rotation axis a stored key names, falling back to Y (the in-plane turn) for a key no axis has.
 *
 * @param String key The axis's [RotationAxis.choiceKey].
 * @return RotationAxis The axis.
 */
fun rotationAxisOf(key: String): RotationAxis = RotationAxis.entries.firstOrNull { axis -> axis.choiceKey == key } ?: RotationAxis.Y

/**
 * The depth surface a stored key names, falling back to Unchanged, the default, for a key no surface has.
 *
 * @param String key The surface's [DepthSurface.choiceKey].
 * @return DepthSurface The surface.
 */
fun depthSurfaceOf(key: String): DepthSurface = DepthSurface.entries.firstOrNull { surface -> surface.choiceKey == key } ?: DepthSurface.Unchanged

/**
 * A depth rotation's rows: the axis it turned about, the pivot's depth, and the surface.
 *
 * @param TransformGestureParameters parameters The numbers the Rotate landed with.
 * @return List The Axis, Depth, and Surface rows.
 */
private fun depthRotationParameters(parameters: TransformGestureParameters): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			TransformParameterKeys.AXIS,
			TransformParameterKeys.AXIS,
			parameters.rotationAxis.choiceKey,
			RotationAxis.entries.map { axis -> ParameterChoice(axis.choiceKey, TransformParameterKeys.AXIS_CHOICE_PREFIX + axis.choiceKey) },
		),
		OperatorParameter.FloatParameter(
			TransformParameterKeys.PIVOT_DEPTH,
			TransformParameterKeys.PIVOT_DEPTH,
			parameters.pivotDepth,
			-PIVOT_DEPTH_LIMIT,
			PIVOT_DEPTH_LIMIT,
			unit = ParameterUnit.Pixels,
		),
		OperatorParameter.ChoiceParameter(
			TransformParameterKeys.DEPTH_SURFACE,
			TransformParameterKeys.DEPTH_SURFACE,
			parameters.depthSurface.choiceKey,
			DepthSurface.entries.map { surface -> ParameterChoice(surface.choiceKey, TransformParameterKeys.DEPTH_SURFACE_CHOICE_PREFIX + surface.choiceKey) },
		),
	)

/**
 * The proportional rows: the flag, the curve, the size, and Connected Only.
 *
 * @param ProportionalRows proportional The proportional-editing settings to show.
 * @return List<OperatorParameter> The rows, in panel order.
 */
private fun proportionalParameters(proportional: ProportionalRows): List<OperatorParameter> =
	listOf(
		OperatorParameter.BooleanParameter(TransformParameterKeys.PROPORTIONAL, TransformParameterKeys.PROPORTIONAL, proportional.enabled),
		falloffRow(TransformParameterKeys.FALLOFF, proportional.falloff),
		OperatorParameter.FloatParameter(
			TransformParameterKeys.PROPORTIONAL_SIZE,
			TransformParameterKeys.PROPORTIONAL_SIZE,
			proportional.radius,
			MIN_PROPORTIONAL_RADIUS_WORLD,
			MAX_PROPORTIONAL_RADIUS_WORLD,
			PROPORTIONAL_SIZE_STEP,
			ParameterUnit.Pixels,
		),
		OperatorParameter.BooleanParameter(TransformParameterKeys.CONNECTED_ONLY, TransformParameterKeys.CONNECTED_ONLY, proportional.connectedOnly),
	)

/**
 * A Move row in the gesture space's pixel units.
 *
 * @param String key   The row's parameter key.
 * @param Float  value The row's value, in pixels.
 * @return OperatorParameter The row.
 */
private fun moveRow(key: String, value: Float): OperatorParameter =
	OperatorParameter.FloatParameter(key, key, value, -TRANSFORM_MOVE_LIMIT, TRANSFORM_MOVE_LIMIT, unit = ParameterUnit.Pixels)

/**
 * A Scale row, naming the row whose ratio it can be locked with when it is the first of the pair.
 *
 * @param String  key                The row's parameter key.
 * @param Float   value              The row's scale factor.
 * @param String? ratioPartnerKey    The key of the row it locks its ratio with, or null.
 * @param Boolean uniformWithPartner True when the row and its partner are one number.
 * @return OperatorParameter The row.
 */
private fun scaleRow(key: String, value: Float, ratioPartnerKey: String? = null, uniformWithPartner: Boolean = false): OperatorParameter =
	OperatorParameter.FloatParameter(
		key,
		key,
		value,
		TRANSFORM_SCALE_MIN,
		TRANSFORM_SCALE_MAX,
		TRANSFORM_SCALE_STEP,
		ratioPartnerKey = ratioPartnerKey,
		uniformWithPartner = uniformWithPartner,
	)

/** The key of the vertical Move row: Z in world space, Y on the page. */
private val TransformRowSpace.verticalMoveKey: String
	get() =
		when (this) {
			TransformRowSpace.World -> TransformParameterKeys.MOVE_Z
			TransformRowSpace.UvDisplay -> TransformParameterKeys.MOVE_Y
		}

/** The key of the vertical Scale row: Z in world space, Y on the page. */
private val TransformRowSpace.verticalScaleKey: String
	get() =
		when (this) {
			TransformRowSpace.World -> TransformParameterKeys.SCALE_Z
			TransformRowSpace.UvDisplay -> TransformParameterKeys.SCALE_Y
		}

/**
 * The vertical component as the row reads it - and, being its own inverse, as the gesture reads a
 * row: world Z is up and shown as-is; display y is flipped to read down like the page.
 *
 * @param Float value A vertical component, from the gesture or from a row.
 * @return Float The same component in the other one's convention.
 */
private fun TransformRowSpace.rowVertical(value: Float): Float =
	when (this) {
		TransformRowSpace.World -> value
		TransformRowSpace.UvDisplay -> -value
	}

/**
 * Converts a gesture rotation into degrees for the angle row, applying the page space's sign flip.
 *
 * @param Float rotationRadians The gesture's rotation, in radians.
 * @return Float The angle the row shows, in degrees.
 */
private fun TransformRowSpace.rowDegrees(rotationRadians: Float): Float = rowVertical((rotationRadians * 180.0 / PI).toFloat())

/**
 * Converts an angle row's degrees back into a gesture rotation, inverting [rowDegrees].
 *
 * @param Float degrees The angle a row shows, in degrees.
 * @return Float The gesture rotation, in radians.
 */
private fun TransformRowSpace.radiansOfRow(degrees: Float): Float = (rowVertical(degrees) * PI / 180.0).toFloat()