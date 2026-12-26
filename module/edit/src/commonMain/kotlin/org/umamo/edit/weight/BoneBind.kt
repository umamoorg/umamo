package org.umamo.edit.weight

import org.umamo.geometry.mesh.PlanarTriangleMesh
import org.umamo.geometry.weight.HeatWeights
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.geometry.weight.WeightSegment
import org.umamo.geometry.weight.heatWeights
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.nearestBone
import kotlin.math.hypot

/*
 * A bind: the weights a drawable's vertices give a set of bones, worked out from where the bones lie over the art at
 * the default pose.
 *
 * Only the chosen deformers' groups are worked out.  By heat, the bones of the drawable's other groups take part, so a
 * bone worked out again takes only the vertices that are nearer to it than to them, and the other groups are scaled to
 * what it leaves.  A vertex none of the other groups gives weight to goes to the chosen bones whole.  A warp that is not
 * chosen lies no nearer than the bone it is under, so its group gives way where that bone is.  A group whose bone cannot
 * take part keeps its weights as a locked one does, since nothing says what it should give up.
 *
 * By envelope, a vertex gets what each envelope gives it there, all of its weights come down together where they pass 1,
 * and what is left is the parent's.
 *
 * A chosen deformer that is the drawable's own parent takes part as the others do.  Its share is what the groups leave,
 * since a skin never names the parent.  A parent that is not chosen can be let take part too ([BoneBind.parentTakesPart]):
 * it then keeps what is nearer to it than to the chosen deformers, on the vertices they hold or get.
 */

/** The weight under which a worked-out weight is dropped, as in Blender's bone heat. */
private const val DROPPED_WEIGHT = 0.025

/** The weight from which a worked-out weight stands as it is.  From [DROPPED_WEIGHT] up to here it grows from 0. */
private const val WHOLE_WEIGHT = 0.05

/** A default envelope's radius at the bone's head, as a share of the bone's length.  Blender's, as the next two are. */
private const val ENVELOPE_HEAD_RADIUS_SHARE = 0.1

/** A default envelope's radius at the bone's tail, as a share of the bone's length. */
private const val ENVELOPE_TAIL_RADIUS_SHARE = 0.05

/** How far past its radius a default envelope reaches, as a share of the bone's length. */
private const val ENVELOPE_FALLOFF_SHARE = 0.25

/**
 * How a bind works out weights.
 *
 * @property String parameterKey The stable choice key stored in the operation strip row.
 */
enum class BindMethod(val parameterKey: String) {
	/** By heat spreading over the mesh from the bones ([heatWeights]).  The bones carry each vertex whole. */
	Automatic("automatic"),

	/** By each bone's envelope ([WeightEnvelope]), fading into the drawable's parent. */
	Envelope("envelope"),

	/** Not at all: each deformer gets a group with no vertex in it, and a group that is there stays as it is. */
	EmptyGroups("empty"),
}

/**
 * Where a drawable's vertices go when they join a deformer's group.
 *
 * @property FloatArray                  rests   Where each mesh vertex rests in the deformer's space, x then y, NaN for a vertex
 *   the deformer cannot reach.
 * @property KeyformGrid<MeshDeltaForm>? offsets The drawable's own keyed shapes in the deformer's space, two floats per
 *   mesh vertex in each cell, or null for a drawable with none.
 */
class BindPlaces(val rests: FloatArray, val offsets: KeyformGrid<MeshDeltaForm>? = null)

/**
 * A drawable to bind, as the default pose draws it.
 *
 * @property DrawableId drawableId The drawable.
 * @property FloatArray positions  Where the default pose draws each mesh vertex in the world, two floats per vertex, in the
 *   same axes as the bones.
 * @property IntArray?  vertices   The vertices to weight, or null for all of them.  The weights are worked out over the
 *   whole mesh either way.
 * @property Function   placesOf   Where its vertices go when they join a deformer's group, or null when none can.
 */
class BindDrawable(val drawableId: DrawableId, val positions: FloatArray, val vertices: IntArray? = null, val placesOf: (DeformerId) -> BindPlaces?)

/**
 * What a bind runs with, whichever drawable it is for.
 *
 * @property Set<DeformerId> deformerIds     The chosen bones and warps.
 * @property BindMethod      method          How the weights are worked out.
 * @property Int             limit           The most deformers a vertex is left weighted to, the drawable's parent counted
 *   where it keeps weight.
 * @property Function        envelopeOf      A bone as the default pose draws it, with its envelope around it, or null for a bone
 *   it does not draw.
 * @property SkinShareRule?  rule            What each skin is held to beside the limit, or null for the limit alone.
 * @property Boolean         parentTakesPart Whether the drawable's own parent takes part where it is not chosen.  It gives way to
 *   a chosen deformer or a group that follows the same bone.
 */
class BoneBind(
	val deformerIds: Set<DeformerId>,
	val method: BindMethod,
	val limit: Int,
	val envelopeOf: (DeformerId) -> WeightEnvelope?,
	val rule: SkinShareRule? = null,
	val parentTakesPart: Boolean = false,
)

/**
 * What a bind could not do as asked on one drawable.
 *
 * @property DrawableId       drawableId        The drawable.
 * @property List<DeformerId> leftOut           The chosen bones no weight could be worked out from: not drawn at the default
 *   pose, or with no solution for the heat from them.  Their groups are as they were.
 * @property List<DeformerId> warpsWithNoBone   The chosen warps with no bone above them to take the weights of, or none that
 *   an earlier warp had not taken.  Each has a group, with no vertex in it unless it had some.
 * @property List<DeformerId> outOfReach        The deformers some vertex would have been weighted to, and could not join.
 * @property Int              islandsOutOfSight How many separate pieces of the art see no bone, and took their nearest.
 */
class BindFindings(
	val drawableId: DrawableId,
	val leftOut: List<DeformerId> = emptyList(),
	val warpsWithNoBone: List<DeformerId> = emptyList(),
	val outOfReach: List<DeformerId> = emptyList(),
	val islandsOutOfSight: Int = 0,
)

/**
 * A drawable's skin after a bind.
 *
 * @property SkinBinding  skin     The skin, the drawable's own when nothing in it changes.
 * @property BindFindings findings What the bind could not do as asked.
 */
internal class BoundSkin(val skin: SkinBinding, val findings: BindFindings)

/**
 * The part each deformer plays when a drawable is bound.
 *
 * @property Map<DeformerId, DeformerId> takerByBone     By each bone weights are worked out from, the chosen deformer that takes
 *   them: the bone, or a warp under it.
 * @property List<DeformerId>            competingBones  The bones of the groups that are not worked out, which take part
 *   so as to keep their vertices.
 * @property Set<DeformerId>             held            The deformers whose groups keep their members and weights: the locked
 *   ones, and the ones with no bone to take part by.
 * @property Set<DeformerId>             workedOut       The chosen deformers whose groups hold what the bind gives them and
 *   nothing from before.
 * @property List<DeformerId>            leftOut         As [BindFindings.leftOut].
 * @property List<DeformerId>            warpsWithNoBone As [BindFindings.warpsWithNoBone].
 */
private class BindRoles(
	val takerByBone: Map<DeformerId, DeformerId>,
	val competingBones: List<DeformerId>,
	val held: Set<DeformerId>,
	val workedOut: Set<DeformerId>,
	val leftOut: List<DeformerId>,
	val warpsWithNoBone: List<DeformerId>,
)

/**
 * One vertex's weights as a bind settles them.
 *
 * @property DoubleArray takers What each taker gets.
 * @property Double?     others What the drawable's other groups are scaled to together, the held ones left out, or null to leave them.
 */
private class SettledVertex(val takers: DoubleArray, val others: Double?)

/**
 * The envelope a bone has where nothing sets one: Blender's sizes for a bone of its length.
 *
 * @param WeightSegment bone The bone, head to tail.
 * @return WeightEnvelope The envelope around it.
 */
fun defaultEnvelopeAround(bone: WeightSegment): WeightEnvelope {
	val length = hypot(bone.endX - bone.startX, bone.endY - bone.startY)

	return WeightEnvelope(bone, length * ENVELOPE_HEAD_RADIUS_SHARE, length * ENVELOPE_TAIL_RADIUS_SHARE, length * ENVELOPE_FALLOFF_SHARE)
}

/**
 * A worked-out weight with the small ones taken off: 0 under [DROPPED_WEIGHT], and eased up to [WHOLE_WEIGHT] so that no
 * weight jumps from one vertex to the next.
 *
 * @param Double weight The weight.
 * @return Double The trimmed weight.
 */
private fun trimmed(weight: Double): Double =
	when {
		weight < DROPPED_WEIGHT -> 0.0
		weight < WHOLE_WEIGHT -> (weight - DROPPED_WEIGHT) / (WHOLE_WEIGHT - DROPPED_WEIGHT) * WHOLE_WEIGHT
		else -> weight
	}

/**
 * Works out the skin a bind gives a drawable.  A group keeps its members' rest positions and keyed offsets, and a vertex
 * that joins one takes [BindDrawable.placesOf]'s.  A locked group keeps its members and their weights.  A bone that
 * ends up with no vertex of the drawable gets no group on it.
 *
 * @param BoneBind        bind   What the bind runs with.
 * @param BindDrawable    art    The drawable.
 * @param Set<DeformerId> locked The deformers whose groups on the drawable are locked.
 * @param Function        heatOf Works out weights by heat from the drawn mesh and the bones.
 * @return BoundSkin? The skin, or null for a drawable the model lacks, or one whose mesh is not the one [art] was drawn from.
 */
internal fun PuppetModel.boundSkinOf(
	bind: BoneBind,
	art: BindDrawable,
	locked: Set<DeformerId>,
	heatOf: (PlanarTriangleMesh, List<WeightSegment>) -> HeatWeights = { mesh, segments -> mesh.heatWeights(segments) },
): BoundSkin? {
	val drawable = drawableOf(art.drawableId) ?: return null
	val mesh = drawable.mesh?.takeIf { drawn -> drawn.vertexCount * 2 == art.positions.size } ?: return null
	val skin = drawable.skin ?: SkinBinding(emptyList())
	val chosen = deformers.filter { deformer -> deformer.id in bind.deformerIds }

	if (bind.method == BindMethod.EmptyGroups) {
		return BoundSkin(skin.withGroupsOf(chosen.map(Deformer::id), drawable), BindFindings(drawable.id))
	}

	val unsolvedBones = HashSet<DeformerId>()
	val canWeight = { boneId: DeformerId -> boneId !in unsolvedBones && bind.envelopeOf(boneId) != null }

	while (true) {
		val withoutParent = bindRolesOf(skin, chosen, locked, canWeight)
		val parentAlongside = drawable.parentDeformerId?.takeIf { parentId -> bind.parentTakesPart && parentId !in bind.deformerIds && parentCanTakePart(parentId, withoutParent, canWeight) }
		val roles = if (parentAlongside == null) withoutParent else bindRolesOf(skin, deformers.filter { deformer -> deformer.id in bind.deformerIds || deformer.id == parentAlongside }, locked, canWeight)

		if (roles.takerByBone.isEmpty()) {
			return BoundSkin(skin.withGroupsOf(roles.warpsWithNoBone, drawable), BindFindings(drawable.id, roles.leftOut, roles.warpsWithNoBone))
		}

		val weigher =
			if (bind.method == BindMethod.Envelope) {
				EnvelopeWeigher(art.positions, roles.takerByBone.keys.mapNotNull(bind.envelopeOf))
			} else {
				HeatWeigher(PlanarTriangleMesh(art.positions, mesh.indices, IntArray(0)), roles, { boneId -> bind.envelopeOf(boneId)?.segment }, heatOf)
			}

		if (weigher.unsolved.isEmpty()) {
			return boundSkinWith(bind, art, drawable, mesh, skin, roles, parentAlongside, weigher)
		}

		// Worked out again without them, so their groups keep the vertices they have.
		unsolvedBones.addAll(weigher.unsolved)
	}
}

/**
 * This skin with a group of each deformer that has none, the drawable's own parent left out.
 *
 * @param List<DeformerId> deformerIds The deformers.
 * @param Drawable         drawable    The drawable the skin is of.
 * @return SkinBinding The skin, or this one when it has every group.
 */
private fun SkinBinding.withGroupsOf(deformerIds: List<DeformerId>, drawable: Drawable): SkinBinding =
	deformerIds.filter { deformerId -> deformerId != drawable.parentDeformerId }.fold(this) { skin, deformerId -> skin.withGroup(deformerId) }

/**
 * Decides who takes each bone's weights.  A chosen warp takes those of the nearest bone above it, in that bone's place
 * where both are chosen, since the warp already follows it.  Of two warps under one bone the first in the model's order
 * takes them.
 *
 * @param SkinBinding    skin      The drawable's skin.
 * @param List<Deformer> chosen    The chosen deformers, in the model's order.
 * @param Set            locked    The deformers whose groups are locked, which are not worked out.
 * @param Function       canWeight Whether weights can be worked out from a bone.
 * @return BindRoles The parts.
 */
private fun PuppetModel.bindRolesOf(skin: SkinBinding, chosen: List<Deformer>, locked: Set<DeformerId>, canWeight: (DeformerId) -> Boolean): BindRoles {
	val takerByBone = LinkedHashMap<DeformerId, DeformerId>()
	val leftOut = ArrayList<DeformerId>()
	val warpsWithNoBone = ArrayList<DeformerId>()
	val open = chosen.filter { deformer -> deformer.id !in locked }

	for (warp in open.filterIsInstance<Deformer.Warp>()) {
		val boneId = nearestBone(this, warp.id)

		if (boneId == null || boneId in takerByBone || !canWeight(boneId)) {
			warpsWithNoBone.add(warp.id)
		} else {
			takerByBone[boneId] = warp.id
		}
	}

	for (bone in open.filterIsInstance<Deformer.Rotation>()) {
		when {
			!canWeight(bone.id) -> leftOut.add(bone.id)
			bone.id !in takerByBone -> takerByBone[bone.id] = bone.id
		}
	}

	val workedOut =
		buildSet {
			addAll(open.map(Deformer::id).toSet())
			removeAll(leftOut.toSet())
			removeAll(warpsWithNoBone.toSet())
		}
	val competingBones = LinkedHashSet<DeformerId>()
	val held = HashSet(locked)

	for (influence in skin.influences) {
		if (influence.deformerId in workedOut) {
			continue
		}

		val boneId = nearestBone(this, influence.deformerId)?.takeIf(canWeight)

		if (boneId == null) {
			held.add(influence.deformerId)
		} else if (boneId !in takerByBone) {
			competingBones.add(boneId)
		}
	}

	return BindRoles(takerByBone, competingBones.toList(), held, workedOut, leftOut, warpsWithNoBone)
}

/**
 * Whether the drawable's parent can take part in a bind it was not chosen for: a bone it follows can be weighed, and is
 * not one that a chosen deformer or another group follows already.
 *
 * @param DeformerId parentId  The parent.
 * @param BindRoles  roles     The parts the others play without it.
 * @param Function   canWeight Whether weights can be worked out from a bone.
 * @return Boolean True when it takes part.
 */
private fun PuppetModel.parentCanTakePart(parentId: DeformerId, roles: BindRoles, canWeight: (DeformerId) -> Boolean): Boolean {
	val boneId = nearestBone(this, parentId) ?: return false

	// With no chosen deformer to take a vertex there is nothing for the parent to keep it from.
	return roles.takerByBone.isNotEmpty() && boneId !in roles.takerByBone && boneId !in roles.competingBones && canWeight(boneId)
}

/** How one method works out and settles a vertex's weights.  Takers are named by their place in [BindRoles.takerByBone]. */
private interface VertexWeigher {
	/** The bones whose weights could not be worked out. */
	val unsolved: List<DeformerId>

	/** How many separate pieces of the art see no bone. */
	val islandsOutOfSight: Int

	/**
	 * What the bones of the takers give a vertex, before anything is taken off.
	 *
	 * @param Int    vertexIndex The vertex.
	 * @param Double othersSum   What the drawable's other groups give it now, the held ones left out.
	 * @return DoubleArray One weight per taker.
	 */
	fun weightsAt(vertexIndex: Int, othersSum: Double): DoubleArray

	/**
	 * A vertex's weights with the small ones taken off, fitted to the room there is.
	 *
	 * @param Int         vertexIndex The vertex.
	 * @param DoubleArray weights     What [weightsAt] gave, with 0 for a taker the vertex cannot join.
	 * @param Double      othersSum   What the drawable's other groups give it now, the held ones left out.
	 * @param Double      room        What its held groups leave.
	 * @return SettledVertex? The weights, or null when there is nothing to go by and the vertex stays as it is.
	 */
	fun settled(vertexIndex: Int, weights: DoubleArray, othersSum: Double, room: Double): SettledVertex?
}

/**
 * Weights by heat.  They fill the vertex: the takers get their shares of the heat, and the drawable's other groups the
 * rest, or the takers all of it where no other group gives the vertex weight.
 *
 * @property List<DeformerId> unsolved          See [VertexWeigher.unsolved].
 * @property Int              islandsOutOfSight See [VertexWeigher.islandsOutOfSight].
 * @param PlanarTriangleMesh mesh      The drawn mesh.
 * @param BindRoles          roles     The part each deformer plays.
 * @param Function           segmentOf A bone as the default pose draws it.
 * @param Function           heatOf    Works out weights by heat.
 */
private class HeatWeigher(
	mesh: PlanarTriangleMesh,
	roles: BindRoles,
	segmentOf: (DeformerId) -> WeightSegment?,
	heatOf: (PlanarTriangleMesh, List<WeightSegment>) -> HeatWeights,
) : VertexWeigher {
	private val takerCount = roles.takerByBone.size
	private val bones = roles.takerByBone.keys + roles.competingBones
	private val takersAlone = heatOf(mesh, bones.take(takerCount).mapNotNull(segmentOf))
	private val amongOthers = if (roles.competingBones.isEmpty()) takersAlone else heatOf(mesh, bones.mapNotNull(segmentOf))

	override val unsolved: List<DeformerId> = (takersAlone.unsolvedSegments + amongOthers.unsolvedSegments).distinct().map(bones::elementAt)

	override val islandsOutOfSight: Int = amongOthers.islandsOutOfSight

	/**
	 * The heat a vertex is weighted by: with the other groups' bones where such a group gives it weight, and without
	 * them where none does, as there is no group for their share to go to.
	 *
	 * @param Double othersSum What the other groups give the vertex, the held ones left out.
	 * @return HeatWeights The weights, the takers' first.
	 */
	private fun heatFor(othersSum: Double): HeatWeights = if (othersSum > 0.0) amongOthers else takersAlone

	override fun weightsAt(vertexIndex: Int, othersSum: Double): DoubleArray = DoubleArray(takerCount) { takerIndex -> heatFor(othersSum).weights[takerIndex][vertexIndex].toDouble() }

	override fun settled(vertexIndex: Int, weights: DoubleArray, othersSum: Double, room: Double): SettledVertex? {
		val heat = heatFor(othersSum)
		val competing = (takerCount until heat.weights.size).sumOf { segmentIndex -> heat.weights[segmentIndex][vertexIndex].toDouble() }
		val total = weights.sum() + competing

		if (!(total > 0.0)) {
			return null
		}

		val kept = DoubleArray(takerCount) { takerIndex -> trimmed(weights[takerIndex] / total) }
		val keptCompeting = trimmed(competing / total)

		// So many takers that each is under what is dropped: the vertex goes to the strongest.
		if (kept.sum() + keptCompeting == 0.0) {
			kept[weights.indices.maxBy { takerIndex -> weights[takerIndex] }] = 1.0
		}

		val keptByTakers = kept.sum()
		val takersShare = minOf(keptByTakers / (keptByTakers + keptCompeting), 1.0)
		val takersTotal = if (othersSum > 0.0) minOf(takersShare, room) else takersShare * room

		return SettledVertex(DoubleArray(takerCount) { takerIndex -> if (keptByTakers > 0.0) kept[takerIndex] / keptByTakers * takersTotal else 0.0 }, room - takersTotal)
	}
}

/**
 * Weights by envelope.  They leave the parent whatever they do not reach, and come down together with the drawable's
 * other groups only where the vertex has no room for them all.
 *
 * @property List<DeformerId> unsolved          None: an envelope always has an answer.
 * @property Int              islandsOutOfSight None: an envelope does not ask what a vertex sees.
 * @param FloatArray           positions Where each vertex is drawn.
 * @param List<WeightEnvelope> envelopes The takers' envelopes.
 */
private class EnvelopeWeigher(private val positions: FloatArray, private val envelopes: List<WeightEnvelope>) : VertexWeigher {
	override val unsolved: List<DeformerId> = emptyList()

	override val islandsOutOfSight: Int = 0

	override fun weightsAt(vertexIndex: Int, othersSum: Double): DoubleArray =
		DoubleArray(envelopes.size) { takerIndex -> envelopes[takerIndex].weightAt(positions[vertexIndex * 2].toDouble(), positions[vertexIndex * 2 + 1].toDouble()) }

	override fun settled(vertexIndex: Int, weights: DoubleArray, othersSum: Double, room: Double): SettledVertex {
		val kept = DoubleArray(weights.size) { takerIndex -> trimmed(weights[takerIndex]) }
		val keptSum = kept.sum()
		// What was taken off goes to the envelopes that stay, so that a vertex well inside one does not lean on the parent.
		val wanted = if (keptSum > 0.0) trimmed(weights.sum()) else 0.0
		val fits = wanted + othersSum <= room + WEIGHT_SUM_STEP
		val scale = if (fits) 1.0 else room / (wanted + othersSum)

		return SettledVertex(DoubleArray(weights.size) { takerIndex -> if (keptSum > 0.0) kept[takerIndex] / keptSum * wanted * scale else 0.0 }, if (fits) null else othersSum * scale)
	}
}

/**
 * The skin with the drawable's vertices to weight weighed, limited, and fitted.
 *
 * @param BoneBind      bind            What the bind runs with.
 * @param BindDrawable  art             The drawable as it is drawn.
 * @param Drawable      drawable        The drawable.
 * @param DrawableMesh  mesh            Its mesh.
 * @param SkinBinding   skin            Its skin before the bind.
 * @param BindRoles     roles           The part each deformer plays.
 * @param DeformerId?   parentAlongside The drawable's parent where it is a taker without being chosen, or null.
 * @param VertexWeigher weigher         Works the weights out.
 * @return BoundSkin The skin and what could not be done.
 */
private fun PuppetModel.boundSkinWith(
	bind: BoneBind,
	art: BindDrawable,
	drawable: Drawable,
	mesh: DrawableMesh,
	skin: SkinBinding,
	roles: BindRoles,
	parentAlongside: DeformerId?,
	weigher: VertexWeigher,
): BoundSkin {
	val vertexCount = mesh.vertexCount
	val placesByDeformer = HashMap<DeformerId, BindPlaces?>()

	/**
	 * Where the vertices go when they join a deformer's group, asked for once.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @return BindPlaces? The places, or null when no vertex can join.
	 */
	fun placesOf(deformerId: DeformerId): BindPlaces? = placesByDeformer.getOrPut(deformerId) { art.placesOf(deformerId) }

	val grouped = skin.withGroupsOf(deformers.map(Deformer::id).filter { deformerId -> deformerId in roles.workedOut || deformerId in roles.warpsWithNoBone }, drawable)
	val table = WeightTable(grouped, vertexCount)
	val takers = roles.takerByBone.values.toList()
	// The parent has no group: -1 where it is the taker.
	val takerGroups = takers.map { deformerId -> grouped.influences.indexOfFirst { influence -> influence.deformerId == deformerId } }
	val chosenTakers = takers.indices.filter { takerIndex -> takers[takerIndex] != parentAlongside }
	val workedOutGroups = grouped.influences.indices.filter { influenceIndex -> grouped.influences[influenceIndex].deformerId in roles.workedOut }
	val outOfReach = LinkedHashSet<DeformerId>()
	val vertices = art.vertices ?: IntArray(vertexCount) { vertexIndex -> vertexIndex }

	for (vertexIndex in vertices) {
		val others = table.othersOf(vertexIndex, workedOutGroups, roles.held)
		val othersSum = others.unlockedSum.toDouble()
		val weights = weigher.weightsAt(vertexIndex, othersSum)

		for ((takerIndex, groupIndex) in takerGroups.withIndex()) {
			val canTake = groupIndex < 0 || !table.weightAt(groupIndex, vertexIndex).isNaN() || placesOf(takers[takerIndex])?.rests.hasRestFor(vertexIndex, vertexCount)

			if (!canTake) {
				if (weights[takerIndex] >= DROPPED_WEIGHT) {
					outOfReach.add(takers[takerIndex])
				}

				weights[takerIndex] = 0.0
			}
		}

		val settled = weigher.settled(vertexIndex, weights, othersSum, (1.0 - others.lockedSum).coerceAtLeast(0.0)) ?: continue
		val gaveWeight = workedOutGroups.any { influenceIndex -> table.weightAt(influenceIndex, vertexIndex) > 0f }
		workedOutGroups.forEach { influenceIndex -> table.put(influenceIndex, vertexIndex, Float.NaN) }

		// A vertex the chosen deformers neither held nor get is none of this bind's business.
		if (!gaveWeight && chosenTakers.all { takerIndex -> settled.takers[takerIndex] <= 0.0 }) {
			continue
		}

		val taking = takerGroups.indices.filter { takerIndex -> takerGroups[takerIndex] >= 0 && settled.takers[takerIndex] > 0.0 }
		taking.forEach { takerIndex -> table.put(takerGroups[takerIndex], vertexIndex, settled.takers[takerIndex].toFloat()) }
		table.scaleTo(taking.map { takerIndex -> takerGroups[takerIndex] }, vertexIndex, taking.sumOf { takerIndex -> settled.takers[takerIndex] }.toFloat())
		settled.others?.let { target -> table.scaleTo(others.unlocked, vertexIndex, target.toFloat()) }
	}

	val fitted = skinLimitedTo(drawable.copy(skin = table.rebuilt()), vertices, bind.limit, bind.rule, roles.held) { deformerId -> placesOf(deformerId)?.rests }
	// Read back over the groups as they were, so that a vertex that ends where it began keeps its own rest and offsets.
	val result = WeightTable(grouped, vertexCount)

	for ((influenceIndex, influence) in grouped.influences.withIndex()) {
		val weights = fitted?.groupWeights(influence.deformerId, vertexCount) ?: continue
		weights.forEachIndexed { vertexIndex, weight -> result.put(influenceIndex, vertexIndex, weight) }
	}

	val bound = result.rebuilt(joinOffsetsOf = { deformerId -> placesOf(deformerId)?.offsets }, joinRestsOf = { deformerId -> placesOf(deformerId)?.rests })
	val holding = bound.influences.filter { influence -> influence.memberCount > 0 || influence.deformerId in roles.warpsWithNoBone || skin.influenceOf(influence.deformerId) != null }
	val findings = BindFindings(drawable.id, roles.leftOut, roles.warpsWithNoBone, outOfReach.toList(), weigher.islandsOutOfSight)

	return BoundSkin(if (holding.size == bound.influences.size) bound else SkinBinding(holding), findings)
}