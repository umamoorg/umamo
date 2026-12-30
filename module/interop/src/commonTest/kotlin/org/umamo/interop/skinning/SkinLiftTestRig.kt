package org.umamo.interop.skinning

import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm

/*
 * A skinning chain built by hand, shaped as the Skinning command leaves one: a strip of six vertices cut into two
 * segments that share its middle two, a glue between them, the hidden original beside their part, and one more
 * drawable masked by both segments.
 *
 * The strip's vertices, in the order this file calls v0 to v5, sit on a 10 by 20 grid:
 *
 *   v0 - v1     the root segment holds v0, v1, v2, v3 in that order, under the first bone
 *   |  / |
 *   v2 - v3     the tip segment holds v3, v2, v4, v5 in that order, under the second bone
 *   |  / |
 *   v4 - v5     the original holds all six in reverse, v5 first
 */

/** The original's parent, a bone above both of the chain's bones. */
val RIG_HEAD = DeformerId("Head")

/** The root segment's bone. */
val RIG_BONE_ROOT = DeformerId("Bone1")

/** The tip segment's bone. */
val RIG_BONE_TIP = DeformerId("Bone2")

/** A third bone under the tip's, for a chain of three. */
val RIG_BONE_END = DeformerId("Bone3")

/** The hidden original. */
val RIG_ORIGINAL = DrawableId("Strip")

/** The root segment. */
val RIG_SEGMENT_ROOT = DrawableId("Strip0")

/** The tip segment. */
val RIG_SEGMENT_TIP = DrawableId("Strip1")

/** A drawable outside the chain, masked by both segments. */
val RIG_OTHER = DrawableId("Other")

/** The part that holds the original, the segments' part, and the other drawable. */
val RIG_PART = PartId("Hair")

/** The part the Skinning command made for the segments. */
val RIG_SKINNING_PART = PartId("Strip_Skinning")

/** The art the strip samples. */
val RIG_TILE = AtlasTileId("strip-art")

/** The parameter the root segment and the original are keyed on. */
val RIG_PARAMETER = ParameterId("Swing")

/** The canvas position of v0 to v5, interleaved x then y. */
val RIG_CANVAS: FloatArray = floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f, 10f, 10f, 0f, 20f, 10f, 20f)

/** The strip vertex each of the root segment's vertices is. */
val RIG_ROOT_VERTICES: IntArray = intArrayOf(0, 1, 2, 3)

/** The strip vertex each of the tip segment's vertices is. */
val RIG_TIP_VERTICES: IntArray = intArrayOf(3, 2, 4, 5)

/** The strip vertex each of the original's vertices is. */
val RIG_ORIGINAL_VERTICES: IntArray = intArrayOf(5, 4, 3, 2, 1, 0)

/** The UID counter the rig's three graph meshes share, as the Skinning command leaves it. */
const val RIG_NEXT_POINT_UID: Int = 16

/**
 * The values of the listed strip vertices, in list order.
 *
 * @param FloatArray values   Per strip vertex, interleaved x then y.
 * @param IntArray   vertices The strip vertices to take.
 * @return FloatArray Their values, interleaved x then y.
 */
fun rigValues(values: FloatArray, vertices: IntArray): FloatArray = FloatArray(vertices.size * 2) { componentIndex -> values[vertices[componentIndex / 2] * 2 + componentIndex % 2] }

/**
 * The strip's canvas positions moved along x, standing for a mesh's positions in a deformer's own space.
 *
 * @param Float shift How far along x.
 * @return FloatArray Per strip vertex, interleaved x then y.
 */
fun rigShifted(shift: Float): FloatArray = FloatArray(RIG_CANVAS.size) { componentIndex -> if (componentIndex % 2 == 0) RIG_CANVAS[componentIndex] + shift else RIG_CANVAS[componentIndex] }

/**
 * Returns the strip's UVs by scaling each vertex's canvas position into the unit square.
 *
 * @return FloatArray Per strip vertex, interleaved u then v.
 */
fun rigUvs(): FloatArray = FloatArray(RIG_CANVAS.size) { componentIndex -> RIG_CANVAS[componentIndex] / 20f }

/**
 * A three-key grid on the rig's parameter whose deltas tell every vertex and every key apart.
 *
 * @param Int   vertexCount The mesh's vertex count.
 * @param Float scale       What the deltas are multiplied by, so two meshes' grids differ.
 * @return KeyformGrid<MeshDeltaForm> The grid.
 */
fun rigGrid(vertexCount: Int, scale: Float): KeyformGrid<MeshDeltaForm> =
	KeyformGrid(
		listOf(KeyformAxis(RIG_PARAMETER, floatArrayOf(-1f, 0f, 1f))),
		List(3) { keyIndex -> KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(vertexCount * 2) { componentIndex -> scale * (keyIndex * 100 + componentIndex) })) },
	)

/**
 * An unkeyed bone.
 *
 * @param DeformerId  id     The bone.
 * @param DeformerId? parent The bone it hangs from.
 * @param PartId?     partId The part it is filed under.
 * @return Deformer.Rotation The bone.
 */
fun rigBone(id: DeformerId, parent: DeformerId?, partId: PartId? = RIG_PART): Deformer.Rotation =
	Deformer.Rotation(
		id = id,
		name = id.raw,
		parent = parent,
		partId = partId,
		baseAngle = 0f,
		geometryGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), RotationPivotForm(0f, 0f, 0f, 1f)))),
	)

/**
 * One mesh of the rig over the listed strip vertices.
 *
 * @param DrawableId                  id             The drawable.
 * @param String                      name           Its name.
 * @param DeformerId?                 parent         Its parent deformer.
 * @param IntArray                    vertices       The strip vertex each of its vertices is.
 * @param Float                       localShift     How far along x its base positions sit from the canvas positions.
 * @param IntArray                    stripTriangles Its triangles, as strip vertices.
 * @param KeyformGrid<MeshDeltaForm>? grid           Its keyforms.
 * @return Drawable The drawable, shown, at draw order 420 and half opacity.
 */
fun rigMesh(
	id: DrawableId,
	name: String,
	parent: DeformerId?,
	vertices: IntArray,
	localShift: Float,
	stripTriangles: IntArray,
	grid: KeyformGrid<MeshDeltaForm>?,
): Drawable {
	val indexOfStripVertex = vertices.withIndex().associate { (vertexIndex, stripVertex) -> stripVertex to vertexIndex }

	return Drawable(
		id = id,
		name = name,
		parentDeformerId = parent,
		blendMode = BlendMode.Normal,
		maskedBy = emptyList(),
		mesh =
			DrawableMesh(
				positions = rigValues(RIG_CANVAS, vertices),
				localPositions = rigValues(rigShifted(localShift), vertices),
				uvs = rigValues(rigUvs(), vertices),
				indices = IntArray(stripTriangles.size) { cornerIndex -> indexOfStripVertex.getValue(stripTriangles[cornerIndex]) },
			),
		geometryGrid = grid,
		drawOrder = 420f,
		opacity = 0.5f,
		atlasTileId = RIG_TILE,
	)
}

/**
 * Builds the test rig with the strip as two segments, a glue, and its hidden original.
 *
 * The tip segment is listed first among the drawables, so it draws behind the root segment.
 *
 * @return PuppetModel The puppet.
 */
fun stripPuppet(): PuppetModel {
	val root = rigMesh(RIG_SEGMENT_ROOT, "Strip[0]", RIG_BONE_ROOT, RIG_ROOT_VERTICES, 100f, intArrayOf(0, 1, 2, 1, 3, 2), rigGrid(4, 1f))
	val tip = rigMesh(RIG_SEGMENT_TIP, "Strip[1]", RIG_BONE_TIP, RIG_TIP_VERTICES, 200f, intArrayOf(2, 3, 4, 3, 5, 4), null)
	// The original keeps the look it had before the cut, which its segments no longer share.
	val original =
		rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, RIG_ORIGINAL_VERTICES, 300f, intArrayOf(0, 1, 2, 1, 3, 2, 2, 3, 4, 3, 5, 4), rigGrid(6, 7f))
			.copy(isVisible = false, drawOrder = 500f, opacity = 1f)
	val other = rigMesh(RIG_OTHER, "Other", RIG_HEAD, intArrayOf(0, 1, 2), 0f, intArrayOf(0, 1, 2), null).copy(maskedBy = listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), atlasTileId = null)
	// v2 is the root segment's vertex 2 and the tip's vertex 1; v3 is the root's vertex 3 and the tip's vertex 0.
	val glue = Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.25f, 0.75f), GluePair(3, 0, 0.5f, 0.5f)))

	return PuppetModel(
		parameters = listOf(Parameter(RIG_PARAMETER, "Swing", -1f, 1f, 0f)),
		parts =
			listOf(
				Part(id = RIG_PART, name = "Hair", children = listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_SKINNING_PART), OrgChild.Drawable(RIG_OTHER))),
				Part(id = RIG_SKINNING_PART, name = "Strip(Skinning)", children = listOf(OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(RIG_SEGMENT_TIP)), drawOrder = 420),
			),
		deformers = listOf(rigBone(RIG_HEAD, null), rigBone(RIG_BONE_ROOT, RIG_HEAD), rigBone(RIG_BONE_TIP, RIG_BONE_ROOT), rigBone(RIG_BONE_END, RIG_BONE_TIP)),
		drawables = listOf(other, tip, root, original),
		rootChildren = listOf(OrgChild.Part(RIG_PART)),
		rootPartId = null,
		glues = listOf(glue),
		canvasWidth = 100f,
		canvasHeight = 100f,
	)
}

/**
 * The rig's chain as a detector hands it to the lift, built from the puppet's own glue.
 *
 * @param PuppetModel puppet       The rig, or a changed copy of it.
 * @param Boolean     withOriginal Whether the detector matched the hidden original.
 * @return SegmentChain The chain.
 */
fun stripChain(puppet: PuppetModel, withOriginal: Boolean = true): SegmentChain =
	SegmentChain(
		segmentIds = listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP),
		glues = puppet.glues.filter { glue -> glue.meshA == RIG_SEGMENT_ROOT && glue.meshB == RIG_SEGMENT_TIP },
		original = if (withOriginal) ChainOriginal(RIG_ORIGINAL, listOf(originalVerticesOf(RIG_ROOT_VERTICES), originalVerticesOf(RIG_TIP_VERTICES))) else null,
	)

/**
 * The original's vertex for each strip vertex of a segment.
 *
 * @param IntArray stripVertices The strip vertex each of the segment's vertices is.
 * @return IntArray The original's vertex each of the segment's vertices is.
 */
fun originalVerticesOf(stripVertices: IntArray): IntArray = IntArray(stripVertices.size) { vertexIndex -> RIG_ORIGINAL_VERTICES.indexOf(stripVertices[vertexIndex]) }

/**
 * The puppet with one drawable changed.
 *
 * @param DrawableId id     The drawable.
 * @param Function   change What it becomes.
 * @return PuppetModel The changed puppet.
 */
fun PuppetModel.withDrawable(id: DrawableId, change: (Drawable) -> Drawable): PuppetModel = copy(drawables = drawables.map { drawable -> if (drawable.id == id) change(drawable) else drawable })

/**
 * The puppet with one part changed.
 *
 * @param PartId   id     The part.
 * @param Function change What it becomes.
 * @return PuppetModel The changed puppet.
 */
fun PuppetModel.withPart(id: PartId, change: (Part) -> Part): PuppetModel = copy(parts = parts.map { part -> if (part.id == id) change(part) else part })

/**
 * The puppet's drawable of an id.
 *
 * @param DrawableId id The drawable.
 * @return Drawable The drawable.
 */
fun PuppetModel.drawable(id: DrawableId): Drawable = drawables.first { drawable -> drawable.id == id }

/**
 * The puppet's part of an id.
 *
 * @param PartId id The part.
 * @return Part The part.
 */
fun PuppetModel.part(id: PartId): Part = parts.first { part -> part.id == id }

/**
 * The UID a strip vertex has in every mesh of the rig that holds it.
 *
 * @param Int stripVertex The strip vertex.
 * @return Int Its UID.
 */
fun rigUid(stripVertex: Int): Int = 10 + stripVertex

/**
 * One of the rig's drawables as a CMO3 graph would store it, each vertex carrying its strip vertex's UID.
 *
 * @param PuppetModel puppet        The rig.
 * @param DrawableId  id            The drawable.
 * @param IntArray    stripVertices The strip vertex each of its vertices is.
 * @return GraphMesh The mesh as the graph holds it.
 */
fun rigGraphMesh(puppet: PuppetModel, id: DrawableId, stripVertices: IntArray): GraphMesh {
	val drawable = puppet.drawable(id)
	val mesh = checkNotNull(drawable.mesh)

	return GraphMesh(
		drawableId = id,
		uuid = "uuid-${id.raw}",
		uids = IntArray(stripVertices.size) { vertexIndex -> rigUid(stripVertices[vertexIndex]) },
		nextPointUid = RIG_NEXT_POINT_UID,
		positions = mesh.positions,
		uvs = mesh.uvs,
		indices = mesh.indices,
		isVisible = drawable.isVisible,
		partUuid = null,
		modelImageUuid = "image-strip",
	)
}

/**
 * Builds the rig as the detector would survey it, with its two segments, their glue with pairs
 * still keyed by UID, and the hidden original.
 *
 * @param PuppetModel puppet           The rig, or a changed copy of it.
 * @param IntArray    originalVertices The strip vertex each of the original's vertices is, as the graph has it.
 * @param FloatArray  weightsA         The glue's A weight for v2, then for v3.
 * @param FloatArray  weightsB         The glue's B weights, what the A weights leave of 1 unless given.
 * @return SkinningSurvey The survey.
 */
fun stripSurvey(
	puppet: PuppetModel,
	originalVertices: IntArray = RIG_ORIGINAL_VERTICES,
	weightsA: FloatArray = floatArrayOf(0.25f, 0.5f),
	weightsB: FloatArray = FloatArray(weightsA.size) { pairIndex -> 1f - weightsA[pairIndex] },
): SkinningSurvey {
	val root = rigGraphMesh(puppet, RIG_SEGMENT_ROOT, RIG_ROOT_VERTICES)
	val tip = rigGraphMesh(puppet, RIG_SEGMENT_TIP, RIG_TIP_VERTICES)
	val original = rigGraphMesh(puppet, RIG_ORIGINAL, originalVertices)
	val shared = intArrayOf(rigUid(2), rigUid(3))
	val glue =
		GraphGlue(
			meshA = RIG_SEGMENT_ROOT,
			meshB = RIG_SEGMENT_TIP,
			uidsA = shared,
			uidsB = shared,
			weightsA = weightsA,
			weightsB = weightsB,
			intensity = GlueIntensity.StaticOne,
		)
	val chain = SkinningChain(listOf(root, tip), listOf(glue), original, originalNamedByPart = true, originalMatchedByUid = true, skinningPartIdStr = RIG_SKINNING_PART.raw)

	return SkinningSurvey(
		meshes = listOf(root, tip, original).associateBy { mesh -> mesh.drawableId },
		glues = listOf(glue),
		chains = listOf(chain),
		handPlacedGlues = emptyList(),
	)
}

/**
 * A lowered puppet as it reads back from a file, which binds every drawable's art to the drawable itself: no segment
 * samples through the mesh it was cut from.
 *
 * @param LoweredSkins lowered What a lowering gave.
 * @return PuppetModel The lowered puppet, each chain's segments bound by their own ids.
 */
fun asAFileHolds(lowered: LoweredSkins): PuppetModel {
	val cutMeshOf = HashMap<DrawableId, DrawableId>()

	for (chain in lowered.chains) {
		chain.segmentIds.forEach { segmentId -> cutMeshOf[segmentId] = chain.drawableId }
	}

	return lowered.puppet.copy(drawables = lowered.puppet.drawables.map { drawable -> if (drawable.textureSourceId != null && drawable.textureSourceId == cutMeshOf[drawable.id]) drawable.copy(textureSourceId = null) else drawable })
}

/**
 * A lowered puppet lifted again, as an import lifts the file it was written to: each chain's segments, the glue
 * between them, its hidden mesh as the original, and whatever the checks a bake's chain is put through find
 * against it.
 *
 * @param LoweredSkins lowered What a lowering gave.
 * @return SkinLift The lift.
 */
fun liftedAgain(lowered: LoweredSkins): SkinLift {
	val held = asAFileHolds(lowered)
	val chains =
		lowered.chains.map { chain ->
			val segmentIds = chain.segmentIds.toSet()
			val glues = held.glues.filter { glue -> glue.meshA in segmentIds && glue.meshB in segmentIds }

			SegmentChain(
				segmentIds = chain.segmentIds,
				glues = glues,
				original = chain.originalId?.let { originalId -> ChainOriginal(originalId, chain.segmentVertices) },
				violations = intensityViolations(glues) + agreementViolations(chain.segmentIds.map(held::drawable), held),
			)
		}

	return liftSkinningChains(held, chains)
}

/**
 * A puppet's skins written out with no file at hand, and lifted again from what that wrote.
 *
 * @param PuppetModel session The puppet.
 * @return SkinLift The lift of the lowered puppet.
 */
fun reliftedAfterLowering(session: PuppetModel): SkinLift = liftedAgain(lowerSkins(session))