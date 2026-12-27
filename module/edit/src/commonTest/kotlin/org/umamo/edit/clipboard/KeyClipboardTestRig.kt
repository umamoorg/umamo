package org.umamo.edit.clipboard

import org.umamo.edit.Pose
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.keyform.trackKeyIndexAt
import org.umamo.runtime.eval.meshGridDefaultDeltas
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.eval.warpControlPointsAt
import org.umamo.runtime.eval.warpDepthAt
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.withDerivedRenderRoot

/**
 * The rig the key copy and paste tests share: two or more of each kind of object with a shape, so that keys can go from
 * one to another, at different places, so that a shape pasted where it does not belong shows.
 */
internal object KeyClipboardTestRig {
	/** -30 to 30, at 0 by default. */
	val turn = Parameter(ParameterId("Turn"), "Turn", -30f, 30f, 0f)

	/** -30 to 30, at 0 by default. */
	val nod = Parameter(ParameterId("Nod"), "Nod", -30f, 30f, 0f)

	/** 0 to 1, at 0 by default. */
	val show = Parameter(ParameterId("Show"), "Show", 0f, 1f, 0f)

	/** A parameter with no range. */
	val flat = Parameter(ParameterId("Flat"), "Flat", 0f, 0f, 0f)

	/** Three points, its shape keyed on turn and nod and its opacity on turn. */
	val face = DrawableId("face")

	/** Three points, its shape keyed on turn. */
	val ear = DrawableId("ear")

	/** Three points and no keys. */
	val cheek = DrawableId("cheek")

	/** Four points and no keys. */
	val collar = DrawableId("collar")

	/** Three points under [fringe]. */
	val strand = DrawableId("strand")

	/** A warp keyed on turn, with depth. */
	val fringe = DeformerId("fringe")

	/** A warp of the same size at another place, keyed on nod. */
	val tuft = DeformerId("tuft")

	/** A warp with twice the columns. */
	val cape = DeformerId("cape")

	/** A bone keyed on turn. */
	val leftArm = DeformerId("leftArm")

	/** A bone at another place, twice the size, keyed on nod. */
	val rightArm = DeformerId("rightArm")

	/** A bone whose grid is missing. */
	val hollow = DeformerId("hollow")
	val body = PartId("body")

	val faceShape = KeyformTrackRef.Geometry(KeyformOwner.Drawable(face))
	val earShape = KeyformTrackRef.Geometry(KeyformOwner.Drawable(ear))
	val fringeShape = KeyformTrackRef.Geometry(KeyformOwner.Deformer(fringe))
	val leftArmShape = KeyformTrackRef.Geometry(KeyformOwner.Deformer(leftArm))
	val faceOpacity = opacityOf(KeyformOwner.Drawable(face))
	val glueIntensity = KeyformTrackRef.Channel(KeyableTarget(KeyformOwner.Glue(face, ear), FormChannel.GLUE_INTENSITY))

	/** The opacity of [owner]. */
	fun opacityOf(owner: KeyformOwner): KeyformTrackRef.Channel = KeyformTrackRef.Channel(KeyableTarget(owner, FormChannel.OPACITY))

	/** The shape of a drawable. */
	fun shapeOf(id: DrawableId): KeyformTrackRef.Geometry = KeyformTrackRef.Geometry(KeyformOwner.Drawable(id))

	/** The shape of a warp or bone. */
	fun shapeOf(id: DeformerId): KeyformTrackRef.Geometry = KeyformTrackRef.Geometry(KeyformOwner.Deformer(id))

	/** A track keyed on one parameter. */
	fun <TForm> keyed(parameter: Parameter, vararg forms: Pair<Float, TForm>): KeyformGrid<TForm> =
		KeyformGrid(listOf(KeyformAxis(parameter.id, FloatArray(forms.size) { index -> forms[index].first })), forms.mapIndexed { index, (_, form) -> KeyformCell(intArrayOf(index), form) })

	/** Every point of a mesh moved by ([x], [y]). */
	fun moved(x: Float, y: Float, pointCount: Int = 3): MeshDeltaForm = MeshDeltaForm(FloatArray(pointCount * 2) { index -> if (index % 2 == 0) x else y })

	/** A one-cell lattice of side 10 with its corner at ([x], [y]), its last corner pulled out by [pull]. */
	fun lattice(x: Float, y: Float, pull: Float = 0f, depth: LatticeDepth = LatticeDepth.Flat): WarpLatticeForm =
		WarpLatticeForm(floatArrayOf(x, y, x + 10f, y, x, y + 10f, x + 10f + pull, y + 10f + pull), depth)

	private fun opacities(grid: KeyformGrid<ChannelValue>): ChannelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to grid))

	private fun mesh(pointCount: Int): DrawableMesh {
		val positions = FloatArray(pointCount * 2) { index -> index.toFloat() }

		return DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(pointCount * 2), intArrayOf(0, 1, 2))
	}

	private fun drawable(id: DrawableId, pointCount: Int = 3, parent: DeformerId? = null): Drawable =
		Drawable(id = id, name = id.raw, parentDeformerId = parent, blendMode = BlendMode.Normal, maskedBy = emptyList(), mesh = mesh(pointCount), geometryGrid = null)

	/** The move the face makes at one key of turn and one of nod: no sum of the two, so a key read at the wrong nod shows. */
	fun faceMove(turnKey: Float, nodKey: Float): MeshDeltaForm = moved(turnKey, nodKey + turnKey * nodKey / 100f)

	/** The rig. */
	fun model(): PuppetModel {
		val keys = floatArrayOf(-30f, 0f, 30f)
		val faceGrid =
			KeyformGrid(
				listOf(KeyformAxis(turn.id, keys), KeyformAxis(nod.id, keys)),
				keys.indices.flatMap { nodIndex -> keys.indices.map { turnIndex -> KeyformCell(intArrayOf(turnIndex, nodIndex), faceMove(keys[turnIndex], keys[nodIndex])) } },
			)

		return PuppetModel(
			parameters = listOf(turn, nod, show, flat),
			parts = listOf(Part(body, "body", children = listOf(OrgChild.Drawable(face), OrgChild.Drawable(ear)))),
			deformers =
				listOf(
					Deformer.Warp(
						id = fringe,
						name = "fringe",
						parent = null,
						partId = null,
						rows = 1,
						columns = 1,
						isQuadTransform = true,
						geometryGrid = keyed(turn, -30f to lattice(-5f, 0f), 0f to lattice(0f, 0f), 30f to lattice(4f, 2f, pull = 3f, depth = LatticeDepth.PerPoint(floatArrayOf(0f, 1f, 2f, 3f)))),
					),
					Deformer.Warp(
						id = tuft,
						name = "tuft",
						parent = null,
						partId = null,
						rows = 1,
						columns = 1,
						isQuadTransform = true,
						geometryGrid = keyed(nod, -30f to lattice(100f, 90f), 0f to lattice(100f, 100f), 30f to lattice(100f, 110f)),
					),
					Deformer.Warp(id = cape, name = "cape", parent = null, partId = null, rows = 1, columns = 2, isQuadTransform = true, geometryGrid = keyed(turn, -30f to WarpLatticeForm(FloatArray(12)), 30f to WarpLatticeForm(FloatArray(12)))),
					Deformer.Rotation(
						id = leftArm,
						name = "leftArm",
						parent = null,
						partId = null,
						baseAngle = 0f,
						geometryGrid = keyed(turn, -30f to RotationPivotForm(0f, 0f, -20f, 1f), 0f to RotationPivotForm(0f, 0f, 0f, 1f), 30f to RotationPivotForm(3f, 1f, 45f, 1.5f)),
						length = 4f,
					),
					Deformer.Rotation(
						id = rightArm,
						name = "rightArm",
						parent = null,
						partId = null,
						baseAngle = 90f,
						geometryGrid = keyed(nod, -30f to RotationPivotForm(50f, 0f, 5f, 2f), 0f to RotationPivotForm(50f, 0f, 10f, 2f), 30f to RotationPivotForm(50f, 6f, 10f, 2f)),
						length = 4f,
					),
					Deformer.Rotation(id = hollow, name = "hollow", parent = null, partId = null, baseAngle = 0f, geometryGrid = null, length = 4f),
				),
			drawables =
				listOf(
					drawable(face).copy(geometryGrid = faceGrid, channelGrids = opacities(keyed(turn, -30f to ChannelValue.Scalar(1f), 0f to ChannelValue.Scalar(0.8f), 30f to ChannelValue.Scalar(0.2f)))),
					drawable(ear).copy(geometryGrid = keyed(turn, -30f to moved(-2f, 0f), 0f to moved(0f, 0f), 30f to moved(2f, 0f))),
					drawable(cheek),
					drawable(collar, pointCount = 4),
					drawable(strand, parent = fringe),
				),
			rootChildren = listOf(OrgChild.Part(body), OrgChild.Drawable(cheek), OrgChild.Drawable(collar), OrgChild.Drawable(strand)),
			rootPartId = null,
			glues = listOf(Glue(face, ear, listOf(GluePair(0, 0, 0.5f, 0.5f)), channelGrids = ChannelGrids(mapOf(FormChannel.GLUE_INTENSITY to keyed<ChannelValue>(turn, -30f to ChannelValue.Scalar(0f), 30f to ChannelValue.Scalar(1f)))))),
			parameterLinks = emptyList(),
			parameterTree = emptyList(),
			canvasWidth = 64f,
			canvasHeight = 64f,
		).withDerivedRenderRoot()
	}

	/** The keys of [track] at [values] of [parameter], as the keyform sheet hands them over. */
	fun PuppetModel.keysAt(track: KeyformTrackRef, parameter: Parameter, vararg values: Float): List<Triple<KeyformTrackRef, Parameter, Int>> =
		values.map { value -> Triple(track, parameter, trackKeyIndexAt(track, parameter, value).also { keyIndex -> check(keyIndex >= 0) { "$track has no key at $value" } }) }

	/** How far a drawable's points are moved at [pose], or null while it has no shape keys. */
	fun PuppetModel.movesOf(id: DrawableId, pose: Pose = emptyMap()): List<Float>? = meshGridDefaultDeltas(drawables.single { drawable -> drawable.id == id }.geometryGrid, poseValueLookup(pose))?.toList()

	/** A warp's points at [pose]. */
	fun PuppetModel.pointsOf(id: DeformerId, pose: Pose = emptyMap()): List<Float>? = warpControlPointsAt((deformerById.getValue(id) as Deformer.Warp).geometryGrid, poseValueLookup(pose))?.toList()

	/** A warp's depth at [pose]. */
	fun PuppetModel.depthOf(id: DeformerId, pose: Pose = emptyMap()): LatticeDepth? = warpDepthAt((deformerById.getValue(id) as Deformer.Warp).geometryGrid, poseValueLookup(pose))

	/** A bone's origin, angle, and scale at [pose]. */
	fun PuppetModel.pivotOf(id: DeformerId, pose: Pose = emptyMap()): List<Float>? =
		rotationFormAt((deformerById.getValue(id) as Deformer.Rotation).geometryGrid, poseValueLookup(pose))?.let { form -> listOf(form.originX, form.originY, form.angle, form.scale) }

	/** A key as a sheet might name it. */
	fun keyRefOf(track: KeyformTrackRef, parameter: Parameter, keyIndex: Int): TrackKeyRef = TrackKeyRef(parameter.id, track.toString(), keyIndex)
}