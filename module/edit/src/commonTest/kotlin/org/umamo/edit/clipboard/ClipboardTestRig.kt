package org.umamo.edit.clipboard

import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.BlendWeightLimit
import org.umamo.runtime.model.BlendWeightLimitPoint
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
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterKind
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartForm
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.withDerivedRenderRoot

/**
 * The rig the copy and paste tests share: small, with one of every link a copy has to carry or repoint, and each
 * parameter keyed by one kind of track alone, so that a parameter a copy lacks names the track that was missed.
 *
 * The parts tree, in panel order, is body > (hand, inner > (mask, meshless), arm), then loose, then extra.  The
 * deformers are warp > upper > lower, and spare > patch.  The arm is under upper, weighted to lower and spare, clipped by mask,
 * and glued to the hand.
 */
internal object ClipboardTestRig {
	val body = PartId("body")
	val inner = PartId("inner")
	val extra = PartId("extra")
	val arm = DrawableId("arm")
	val hand = DrawableId("hand")
	val mask = DrawableId("mask")
	val meshless = DrawableId("meshless")
	val loose = DrawableId("loose")
	val warp = DeformerId("warp")
	val upper = DeformerId("upper")
	val lower = DeformerId("lower")
	val spare = DeformerId("spare")
	val patch = DeformerId("patch")

	/** Keys the arm's geometry. */
	val armGeometry = ParameterId("ArmGeometry")

	/** Keys the arm's opacity track. */
	val armOpacity = ParameterId("ArmOpacity")

	/** Drives the arm's blend shape. */
	val armBlend = ParameterId("ArmBlend")

	/** Limits the arm's blend shape. */
	val armLimit = ParameterId("ArmLimit")

	/** Keys the offsets of the arm's weights to lower. */
	val armOffsets = ParameterId("ArmOffsets")

	/** Keys the intensity of the glue. */
	val glueIntensity = ParameterId("GlueIntensity")

	/** Keys the pivot of upper. */
	val upperPivot = ParameterId("UpperPivot")

	/** Keys the lattice of the warp. */
	val warpLattice = ParameterId("WarpLattice")

	/** Keys the draw order of body. */
	val bodyOrder = ParameterId("BodyOrder")

	/** Drives the blend shape of body. */
	val bodyBlend = ParameterId("BodyBlend")

	/** Keys nothing. */
	val unused = ParameterId("Unused")

	/** The panel group holding the first two parameters. */
	val armGroup = ParameterGroupId("ArmGroup")

	private val ungroupedParameters = listOf(armBlend, armLimit, armOffsets, glueIntensity, upperPivot, warpLattice, bodyOrder, bodyBlend, unused)

	/** What the hand's texture is keyed by: a drawable that is no longer there. */
	val handTexture = DrawableId("hand-original")
	val armTile = AtlasTileId("arm")
	val maskTile = AtlasTileId("mask")
	val looseTile = AtlasTileId("loose")
	val armArt = ArtSourceId("arm-art")
	val looseArt = ArtSourceId("loose-art")

	/**
	 * A grid over [parameter] at 0 and 1, holding [first] and then [second].
	 *
	 * @param ParameterId parameter The parameter.
	 * @param TForm       first     The form at 0.
	 * @param TForm       second    The form at 1.
	 * @return KeyformGrid<TForm> The grid.
	 */
	fun <TForm> keyed(parameter: ParameterId, first: TForm, second: TForm): KeyformGrid<TForm> =
		KeyformGrid(listOf(KeyformAxis(parameter, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), first), KeyformCell(intArrayOf(1), second)))

	/**
	 * One scalar channel keyed on [parameter].
	 *
	 * @param FormChannel channel   The channel.
	 * @param ParameterId parameter The parameter.
	 * @return ChannelGrids The track.
	 */
	private fun track(channel: FormChannel, parameter: ParameterId): ChannelGrids =
		ChannelGrids(mapOf(channel to keyed<ChannelValue>(parameter, ChannelValue.Scalar(0f), ChannelValue.Scalar(1f))))

	/**
	 * A triangle with texture coordinates of its own, at the top level unless [parent] says otherwise.
	 *
	 * @param DrawableId   id     The drawable, which is also its name.
	 * @param AtlasTileId? tile   The tile it samples.
	 * @param DeformerId?  parent Its parent deformer.
	 * @return Drawable The drawable.
	 */
	fun triangle(id: DrawableId, tile: AtlasTileId? = null, parent: DeformerId? = null): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh(floatArrayOf(0f, 0f, 8f, 0f, 0f, 8f), floatArrayOf(0f, 0f, 4f, 0f, 0f, 4f), floatArrayOf(0.1f, 0.1f, 0.2f, 0.1f, 0.1f, 0.2f), intArrayOf(0, 1, 2)),
			geometryGrid = null,
			atlasTileId = tile,
		)

	/**
	 * A tile on the first page, from a layer of [art].
	 *
	 * @param AtlasTileId id   The tile.
	 * @param ArtSourceId art  The artwork file.
	 * @param Float       left Its left edge on the page.
	 * @return AtlasTile The tile.
	 */
	private fun tile(id: AtlasTileId, art: ArtSourceId, left: Float): AtlasTile =
		AtlasTile(id, id.raw, width = 16, height = 16, placement = AtlasPlacement(pageIndex = 0, positionX = left, positionY = 0f, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f), source = SourceLayerRef(art, "layer-${id.raw}", stableKey = true))

	/**
	 * What a caller reads of the pixels of a copy, with other pixels for every tile and every document.
	 *
	 * @param ObjectCopy objects  The copy.
	 * @param String     document Names the document it is from.
	 * @return Map<AtlasTileId, CopiedTile> The art, for a paste into another document.
	 */
	fun artOf(objects: ObjectCopy, document: String = "there"): Map<AtlasTileId, CopiedTile> =
		objects.model.atlas.tiles.associate { tile -> tile.id to CopiedTile(AtlasTileId("pasted/$document-${tile.id.raw}"), "$document-${tile.id.raw}") }

	/**
	 * The rig.
	 *
	 * @return PuppetModel The model.
	 */
	fun model(): PuppetModel {
		val armDrawable =
			triangle(arm, armTile, upper).copy(
				maskedBy = listOf(mask),
				geometryGrid = keyed(armGeometry, MeshDeltaForm(FloatArray(6)), MeshDeltaForm(FloatArray(6) { 1f })),
				channelGrids = track(FormChannel.OPACITY, armOpacity),
				blendShapes =
					listOf(
						BlendShapeBinding(
							parameterId = armBlend,
							keys = floatArrayOf(0f),
							neutralIndex = 0,
							forms = listOf(null),
							limits = listOf(BlendWeightLimit(armLimit, listOf(BlendWeightLimitPoint(0f, 1f)))),
						),
					),
				skin =
					SkinBinding(
						listOf(
							SkinInfluence(
								deformerId = lower,
								vertices = intArrayOf(1),
								weights = floatArrayOf(0.5f),
								restPositions = floatArrayOf(2f, 0f),
								offsetGrid = keyed(armOffsets, MeshDeltaForm(FloatArray(2)), MeshDeltaForm(FloatArray(2) { 1f })),
							),
							SkinInfluence(spare, vertices = intArrayOf(2), weights = floatArrayOf(0.25f), restPositions = floatArrayOf(0f, 3f)),
						),
					),
			)

		return PuppetModel(
			parameters =
				(listOf(armGeometry, armOpacity) + ungroupedParameters).map { id ->
					Parameter(id, id.raw, 0f, 1f, 0f, kind = if (id == armBlend || id == bodyBlend) ParameterKind.BLEND_SHAPE else ParameterKind.NORMAL, note = "note of ${id.raw}")
				},
			parts =
				listOf(
					Part(
						id = body,
						name = "body",
						children = listOf(OrgChild.Drawable(hand), OrgChild.Part(inner), OrgChild.Drawable(arm)),
						groupMode = PartGroupMode.Isolated,
						channelGrids = track(FormChannel.DRAW_ORDER, bodyOrder),
						composite = PartComposite(maskedBy = listOf(loose), maskedByParts = listOf(inner)),
						blendShapes = listOf(BlendShapeBinding(bodyBlend, floatArrayOf(0f, 1f), neutralIndex = 0, forms = listOf(null, PartForm(600f)))),
					),
					Part(inner, "inner", children = listOf(OrgChild.Drawable(mask), OrgChild.Drawable(meshless))),
					Part(extra, "extra", children = emptyList()),
				),
			deformers =
				listOf(
					Deformer.Warp(
						id = warp,
						name = "warp",
						parent = null,
						partId = extra,
						rows = 1,
						columns = 1,
						isQuadTransform = true,
						geometryGrid = keyed(warpLattice, WarpLatticeForm(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)), WarpLatticeForm(floatArrayOf(1f, 0f, 2f, 0f, 1f, 1f, 2f, 1f))),
					),
					Deformer.Rotation(
						id = upper,
						name = "upper",
						parent = warp,
						partId = body,
						baseAngle = 0f,
						geometryGrid = keyed(upperPivot, RotationPivotForm(0f, 0f, 0f, 1f), RotationPivotForm(0f, 0f, 30f, 1f)),
						length = 4f,
					),
					Deformer.Rotation(id = lower, name = "lower", parent = upper, partId = null, baseAngle = 0f, geometryGrid = null, length = 4f),
					Deformer.Rotation(id = spare, name = "spare", parent = null, partId = null, baseAngle = 0f, geometryGrid = null, length = 4f),
					Deformer.Warp(id = patch, name = "patch", parent = spare, partId = null, rows = 1, columns = 1, isQuadTransform = true, geometryGrid = null),
				),
			drawables =
				listOf(
					armDrawable,
					triangle(hand, armTile, lower).copy(textureSourceId = handTexture),
					triangle(mask, maskTile),
					triangle(meshless).copy(mesh = null),
					triangle(loose, looseTile),
				),
			rootChildren = listOf(OrgChild.Part(body), OrgChild.Drawable(loose), OrgChild.Part(extra)),
			rootPartId = null,
			glues = listOf(Glue(arm, hand, listOf(GluePair(1, 0, 0.5f, 0.5f)), channelGrids = track(FormChannel.GLUE_INTENSITY, glueIntensity), id = "Glue__arm__hand")),
			parameterLinks = listOf(ParameterLink(armGeometry, armOpacity)),
			parameterTree = listOf(ParameterNode.Group(armGroup, "arm", initiallyOpen = true, children = listOf(ParameterNode.Param(armGeometry), ParameterNode.Param(armOpacity)))) + ungroupedParameters.map { id -> ParameterNode.Param(id) },
			canvasWidth = 64f,
			canvasHeight = 64f,
			atlas = PuppetAtlas(pages = listOf(AtlasPage(64, 64)), tiles = listOf(tile(armTile, armArt, 0f), tile(maskTile, armArt, 16f).copy(replaces = AtlasTileId("mask-before-a-reload")), tile(looseTile, looseArt, 32f))),
			sources = listOf(ArtSource(armArt, "arm.psd", "/art/arm.psd", "psd"), ArtSource(looseArt, "loose.psd", "/art/loose.psd", "psd")),
		).withDerivedRenderRoot()
	}
}