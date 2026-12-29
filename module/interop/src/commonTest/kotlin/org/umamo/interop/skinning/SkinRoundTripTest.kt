package org.umamo.interop.skinning

import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.diffPuppetModels
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The lift over what the lowering writes: a skin written out as segments and glue with no file at hand comes back
 * as the skin it was, whatever its deformers and weights, so a skin that an export wrote is a skin again when the
 * file is opened.
 */
class SkinRoundTripTest {
	private val stored = stripPuppet().withDerivedRenderRoot()
	private val lifted = liftSkinningChains(stored, listOf(stripChain(stored))).puppet

	/** The skinned mesh's vertex each strip vertex is: the lifted drawable holds the original's order. */
	private val vertexOf = IntArray(6) { stripVertex -> RIG_ORIGINAL_VERTICES.indexOf(stripVertex) }

	/**
	 * The rig's lifted puppet with its skin replaced.
	 *
	 * @param Function change What the skin becomes.
	 * @return PuppetModel The puppet.
	 */
	private fun withSkin(change: (SkinBinding) -> SkinBinding): PuppetModel = lifted.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = change(checkNotNull(drawable.skin))) }

	/**
	 * The strip as two triangles with no vertex in common, each blended throughout between two deformers the other has
	 * none of.
	 *
	 * @param Drawable drawable The strip.
	 * @return Drawable The two islands.
	 */
	private fun asBlendedIslands(drawable: Drawable): Drawable {
		val mesh = checkNotNull(drawable.mesh)

		return drawable.copy(
			mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, intArrayOf(0, 1, 2, 3, 5, 4)),
			skin =
				SkinBinding(
					listOf(
						SkinInfluence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), floatArrayOf(0.25f, 0.5f, 0.75f), rigValues(rigShifted(100f), intArrayOf(0, 1, 2))),
						SkinInfluence(RIG_BONE_TIP, intArrayOf(0, 1, 2), floatArrayOf(0.75f, 0.5f, 0.25f), rigValues(rigShifted(200f), intArrayOf(0, 1, 2))),
						SkinInfluence(RIG_BONE_END, intArrayOf(3, 4, 5), FloatArray(3) { 0.5f }, rigValues(rigShifted(400f), intArrayOf(3, 4, 5))),
					),
				),
		)
	}

	/**
	 * An influence with only some of its members.
	 *
	 * @param SkinInfluence influence The influence.
	 * @param Function      keeps     Whether a member's vertex stays.
	 * @return SkinInfluence The influence over the members kept.
	 */
	private fun without(influence: SkinInfluence, keeps: (Int) -> Boolean): SkinInfluence {
		val kept = (0 until influence.memberCount).filter { memberIndex -> keeps(influence.vertices[memberIndex]) }

		return SkinInfluence(
			deformerId = influence.deformerId,
			vertices = IntArray(kept.size) { place -> influence.vertices[kept[place]] },
			weights = FloatArray(kept.size) { place -> influence.weights[kept[place]] },
			restPositions = pairsAt(influence.restPositions, kept.toIntArray()),
			offsetGrid = influence.offsetGrid?.pickedAt(kept.toIntArray()),
		)
	}

	/**
	 * An influence with one member's weight replaced.
	 *
	 * @param SkinInfluence influence   The influence.
	 * @param Int           vertexIndex The member's vertex.
	 * @param Float         weight      Its new weight.
	 * @return SkinInfluence The influence.
	 */
	private fun weighted(influence: SkinInfluence, vertexIndex: Int, weight: Float): SkinInfluence =
		influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(vertexIndex)] = weight })

	/**
	 * Holds a puppet to coming back from a lowering as it went in: nothing refused, nothing a model diff reports, and
	 * every list as it was.
	 *
	 * @param PuppetModel session The puppet.
	 * @return PuppetModel The puppet as lifted again.
	 */
	private fun assertComesBack(session: PuppetModel): PuppetModel {
		val relift = reliftedAfterLowering(session)
		val diff = diffPuppetModels(session, relift.puppet)

		assertEquals(emptyList(), relift.refused.flatMap { refused -> refused.violations.map { violation -> violation.description } })
		assertTrue(diff.isEmpty, "the puppet came back changed: $diff")
		assertEquals(session.drawables.map { drawable -> drawable.id }, relift.puppet.drawables.map { drawable -> drawable.id })
		assertEquals(session.parts, relift.puppet.parts)
		assertEquals(session.rootChildren, relift.puppet.rootChildren)
		assertEquals(session.renderRoot, relift.puppet.renderRoot)
		assertEquals(emptyList(), relift.puppet.drawables.flatMap { drawable -> drawable.skinProblems() })

		return relift.puppet
	}

	/**
	 * Holds a puppet whose skin is written with something added or given up to lifting again, and to lowering from
	 * then on to exactly what was written the first time.  The hidden mesh alone may differ, in the order of its
	 * triangles: it is written in the session's order, and read back in the order its segments draw.
	 *
	 * @param PuppetModel session The puppet.
	 * @return Drawable The rig's skinned drawable as lifted again.
	 */
	private fun assertSettles(session: PuppetModel): Drawable {
		val first = lowerSkins(session)
		val relift = liftedAgain(first)

		assertEquals(emptyList(), relift.refused.flatMap { refused -> refused.violations.map { violation -> violation.description } })

		val second = lowerSkins(relift.puppet)
		val diff = diffPuppetModels(first.puppet, second.puppet)
		val beyondTheHiddenMesh = diff.drawables.filterNot { entry -> entry is EntityDiff.Changed && entry.id == RIG_ORIGINAL && entry.fields == setOf(DrawableField.MESH_TOPOLOGY) }

		assertTrue(diff.copy(drawables = beyondTheHiddenMesh).isEmpty, "the second lowering wrote something else: $diff")
		assertEquals(first.puppet.drawables.map { drawable -> drawable.id }, second.puppet.drawables.map { drawable -> drawable.id })
		assertEquals(emptyList(), second.limitedDrawableIds, "what was written has an exact form")
		assertComesBack(relift.puppet)

		return relift.puppet.drawable(RIG_ORIGINAL)
	}

	@Test
	fun aChainOfBonesComesBack() {
		val back = assertComesBack(lifted)

		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(back.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
	}

	/** Weights are whatever the skin holds: a third is no step of the editor's 1/24. */
	@Test
	fun weightsOffTheEditorsGridComeBack() {
		assertComesBack(withSkin { skin -> SkinBinding(listOf(weighted(skin.influences[0], vertexOf[2], 2f / 3f), weighted(skin.influences[1], vertexOf[2], 1f - 2f / 3f))) })
	}

	/** With a bone gone from the skin, what it carried is the parent's, and comes back as the parent's and no influence. */
	@Test
	fun weightLeftToTheParentComesBack() {
		for (kept in listOf(RIG_BONE_ROOT, RIG_BONE_TIP)) {
			val back = assertComesBack(withSkin { skin -> SkinBinding(skin.influences.filter { influence -> influence.deformerId == kept }) })

			assertEquals(listOf(kept), assertNotNull(back.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
		}

		// One vertex half the parent's, between two bones that carry the rest.
		val back = assertComesBack(withSkin { skin -> SkinBinding(listOf(weighted(skin.influences[0], vertexOf[0], 0.5f), skin.influences[1])) })

		assertEquals(0.5f, assertNotNull(back.drawable(RIG_ORIGINAL).skin).parentWeightAt(vertexOf[0]))
	}

	/** A drawable under no deformer keeps its parent's share under none. */
	@Test
	fun weightLeftToNoParentComesBack() {
		val session = withSkin { skin -> SkinBinding(skin.influences.filter { influence -> influence.deformerId == RIG_BONE_TIP }) }.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(parentDeformerId = null) }

		assertComesBack(session)
	}

	/** Two bones side by side under one parent come back in the order the skin lists them. */
	@Test
	fun siblingBonesComeBack() {
		val siblings = lifted.copy(deformers = lifted.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_HEAD) else deformer })
		val reversed = siblings.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.reversed())) }

		assertComesBack(siblings)
		assertEquals(listOf(RIG_BONE_TIP, RIG_BONE_ROOT), assertNotNull(reliftedAfterLowering(reversed).puppet.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
	}

	/** A skin that lists a bone before the one above it comes back listing them root first, and is the same skin from then on. */
	@Test
	fun aSkinListedTipFirstComesBackRootFirst() {
		val back = assertSettles(withSkin { skin -> SkinBinding(skin.influences.reversed()) })

		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(back.skin).influences.map { influence -> influence.deformerId })
	}

	/** A bone that carries a branch of the mesh beside the chain comes back with it: three segments, two of them welded to the first. */
	@Test
	fun aBranchOfBonesComesBack() {
		val branch = DeformerId("Branch")
		val session =
			lifted
				.copy(deformers = lifted.deformers + rigBone(branch, RIG_BONE_ROOT))
				.withDrawable(RIG_ORIGINAL) { drawable ->
					val skin = checkNotNull(drawable.skin)
					val root = skin.influences[0]

					// The branch takes a quarter of v0 and half of v1 from the root bone, resting where the root's hold does.
					drawable.copy(
						skin =
							SkinBinding(
								listOf(
									weighted(weighted(root, vertexOf[0], 0.75f), vertexOf[1], 0.5f),
									skin.influences[1],
									SkinInfluence(branch, intArrayOf(vertexOf[1], vertexOf[0]), floatArrayOf(0.5f, 0.25f), rigValues(rigShifted(100f), intArrayOf(1, 0))),
								),
							),
					)
				}
		val lowered = lowerSkins(session)
		val back = assertComesBack(session)

		assertEquals(3, lowered.chains.single().segmentIds.size)
		assertEquals(listOf(0 to 1, 0 to 2), lowered.puppet.glues.map { glue -> lowered.chains.single().segmentIds.indexOf(glue.meshA) to lowered.chains.single().segmentIds.indexOf(glue.meshB) }, "both welded to the root bone's segment")
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP, branch), assertNotNull(back.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
	}

	/** A copy the cut adds for a triangle no deformer held whole comes back as a member at no weight, which moves nothing. */
	@Test
	fun aCopyTheCutAddedComesBackAsAMemberAtNoWeight() {
		// The root bone carries v0 to v3 whole and the tip v4 and v5, so no vertex is shared.
		val session =
			withSkin { skin ->
				val root = skin.influences[0]

				SkinBinding(listOf(root.copy(weights = FloatArray(root.memberCount) { 1f }), without(skin.influences[1]) { vertexIndex -> vertexIndex == vertexOf[4] || vertexIndex == vertexOf[5] }))
			}
		val back = assertNotNull(assertSettles(session).skin)
		val before = assertNotNull(session.drawable(RIG_ORIGINAL).skin)

		for ((influenceIndex, influence) in back.influences.withIndex()) {
			val carried = without(influence) { vertexIndex -> influence.weights[influence.vertices.indexOf(vertexIndex)] > 0f }

			assertContentEquals(before.influences[influenceIndex].vertices, carried.vertices, "what carries weight is what did")
			assertContentEquals(before.influences[influenceIndex].weights, carried.weights)
			assertContentEquals(before.influences[influenceIndex].restPositions, carried.restPositions)
		}

		assertEquals(listOf(5, 3), back.influences.map { influence -> influence.memberCount }, "v4 joined the root bone's hold and v3 the tip's")
	}

	/** A vertex under three bones is written under two, and what was written comes back and stays. */
	@Test
	fun aSkinWrittenAsNearAsItCouldBeSettlesOnWhatWasWritten() {
		val session =
			withSkin { skin ->
				SkinBinding(
					listOf(weighted(skin.influences[0], vertexOf[2], 0.5f), weighted(skin.influences[1], vertexOf[2], 0.25f), SkinInfluence(RIG_BONE_END, intArrayOf(vertexOf[2]), floatArrayOf(0.25f), floatArrayOf(0f, 0f))),
				)
			}

		assertEquals(listOf(RIG_ORIGINAL), lowerSkins(session).limitedDrawableIds)
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(assertSettles(session).skin).influences.map { influence -> influence.deformerId })
	}

	/** A glue welding the skinned drawable to another mesh is written onto a segment and comes back onto the drawable. */
	@Test
	fun aGlueOnTheSkinnedDrawableComesBackOnIt() {
		val seam = Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(0, vertexOf[4], 0.5f, 0.5f), GluePair(1, vertexOf[5], 0.25f, 0.75f)), intensity = 0.5f, id = "Seam")
		val back = assertComesBack(lifted.copy(glues = listOf(seam))).glues.single()

		assertEquals("Seam", back.id)
		assertEquals(seam.pairs.map { pair -> pair.indexA to pair.indexB }, back.pairs.map { pair -> pair.indexA to pair.indexB })

		// Pairs on vertices two segments carry most of are two glues in the file, and so two when it is read again.
		val across = Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(0, vertexOf[1], 0.5f, 0.5f), GluePair(1, vertexOf[4], 0.5f, 0.5f)), id = "Seam")
		val split = reliftedAfterLowering(lifted.copy(glues = listOf(across))).puppet.glues

		assertEquals(listOf(RIG_OTHER to RIG_ORIGINAL, RIG_OTHER to RIG_ORIGINAL), split.map { glue -> glue.meshA to glue.meshB })
		assertEquals(across.pairs.map { pair -> pair.indexA to pair.indexB }, split.flatMap { glue -> glue.pairs.map { pair -> pair.indexA to pair.indexB } })
	}

	/** Two skinned drawables weighted to the same bones are two chains, and each comes back as its own. */
	@Test
	fun twoSkinsOnTheSameBonesComeBack() {
		val band = DrawableId("Band7")
		val session =
			lifted
				.copy(drawables = lifted.drawables + lifted.drawable(RIG_ORIGINAL).copy(id = band, name = "Band"))
				.withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(band)) }
				.withDerivedRenderRoot()

		assertComesBack(session)
	}

	/** Written back onto a file's chain that has no hidden mesh, weight left to no parent is a segment under no deformer, and comes back. */
	@Test
	fun weightLeftToNoParentComesBackOntoAChainWithNoHiddenMesh() {
		val lift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))
		val session = lift.puppet.withDrawable(RIG_SEGMENT_ROOT) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.take(1))) }
		val lowered = lowerSkins(session, StoredChains(stored, lift.puppet, lift.lifted))
		val relift = liftedAgain(lowered)
		val diff = diffPuppetModels(session, relift.puppet)

		assertEquals(null, lowered.chains.single().originalId, "the file's chain has no hidden mesh, and none is made")
		assertEquals(listOf<DeformerId?>(null, RIG_BONE_ROOT), lowered.chains.single().segmentIds.map { id -> lowered.puppet.drawable(id).parentDeformerId })
		assertEquals(emptyList(), relift.refused.flatMap { refused -> refused.violations.map { violation -> violation.description } })
		assertTrue(diff.isEmpty, "the puppet came back changed: $diff")
	}

	/** A chain lifted with no original is written with one, the drawable itself, and comes back as that drawable. */
	@Test
	fun aSkinThatIsItsRootSegmentComesBack() {
		val session = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false))).puppet
		val back = assertComesBack(session)

		assertEquals(null, back.drawable(RIG_SEGMENT_ROOT).parentDeformerId)
	}

	/** One bone carries the whole mesh: written with the parent's segment to be glued to, it comes back as it was. */
	@Test
	fun aSkinOneBoneCarriesWholeComesBack() {
		val session = withSkin { SkinBinding(listOf(SkinInfluence(RIG_BONE_ROOT, IntArray(6) { vertexIndex -> vertexIndex }, FloatArray(6) { 1f }, rigShifted(100f)))) }
		val lowered = lowerSkins(session)
		val segments = lowered.chains.single().segmentIds.map(lowered.puppet::drawable)

		assertEquals(listOf<DeformerId?>(RIG_HEAD, RIG_BONE_ROOT), segments.map { segment -> segment.parentDeformerId })
		assertEquals(listOf(0, 12), segments.map { segment -> assertNotNull(segment.mesh).indices.size }, "the parent's segment draws nothing")
		assertEquals(listOf(1f to 0f, 1f to 0f, 1f to 0f), lowered.puppet.glues.single().pairs.map { pair -> pair.weightA to pair.weightB }, "each copy is welded onto the bone's")

		val back = assertNotNull(assertComesBack(session).drawable(RIG_ORIGINAL).skin)

		assertEquals(listOf(RIG_BONE_ROOT), back.influences.map { influence -> influence.deformerId })
		assertEquals(false, back.parentKeepsWeight(6))
	}

	/** Two bones each carry an island of the mesh whole: the copy that joins their segments comes back as a member at no weight, and stays. */
	@Test
	fun bonesThatShareNoVertexComeBackJoined() {
		val session =
			withSkin {
				SkinBinding(
					listOf(
						SkinInfluence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), FloatArray(3) { 1f }, rigValues(rigShifted(100f), intArrayOf(0, 1, 2))),
						SkinInfluence(RIG_BONE_TIP, intArrayOf(3, 4, 5), FloatArray(3) { 1f }, rigValues(rigShifted(200f), intArrayOf(3, 4, 5))),
					),
				)
			}.withDrawable(RIG_ORIGINAL) { drawable ->
				val mesh = checkNotNull(drawable.mesh)

				drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, intArrayOf(0, 1, 2, 3, 5, 4)))
			}
		val back = assertNotNull(assertSettles(session).skin)

		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), back.influences.map { influence -> influence.deformerId })
		assertContentEquals(intArrayOf(0, 3, 4, 5), back.influences[1].vertices)
		assertContentEquals(floatArrayOf(0f, 1f, 1f, 1f), back.influences[1].weights)
	}

	/**
	 * Two islands, each blended between two bones throughout: no vertex has room for the copy that would join their
	 * segments, so no glue runs from one island to the other.  The hidden mesh holds both, and the skin comes back whole.
	 * With no hidden mesh nothing says they are one, and the chain is refused.
	 */
	@Test
	fun islandsNoGlueJoinsComeBackAsTheHiddenMeshTheyWereCutFrom() {
		val session = lifted.withDrawable(RIG_ORIGINAL, ::asBlendedIslands)
		val lowered = lowerSkins(session)
		val held = asAFileHolds(lowered)

		assertEquals(2, held.glues.size, "a glue within each island and none between them")
		assertComesBack(session)

		val refused = liftSkinningChains(held, listOf(SegmentChain(lowered.chains.single().segmentIds, held.glues))).refused.single()

		assertTrue(refused.violations.all { violation -> violation is ChainViolation.SegmentNotGlued }, "${refused.violations}")
	}

	/**
	 * Islands no glue joins are reported by name wherever the file is read back with each as a drawable of its own: in
	 * every bake, and in a project where no part names a hidden mesh that holds them all.
	 */
	@Test
	fun islandsThatComeBackApartAreReported() {
		val inPieces = { name: String -> listOf<ExportNotice>(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinReopensInPieces(listOf(name)))) }
		val session = lifted.withDrawable(RIG_ORIGINAL, ::asBlendedIslands)
		val lowered = lowerSkins(session)

		assertEquals(emptyList(), lowered.notices(session, partJoinsPieces = true, holdsLooseEdges = true), "the part names the hidden mesh")
		assertEquals(inPieces("Strip"), lowered.notices(session, partJoinsPieces = false, holdsLooseEdges = false))
		assertTrue(inPieces("Strip").single() in Moc3Export.toMocDocument(session, MocVersion.V50).report.notices)

		// The part's id is taken, so the segments' part is numbered and no longer names the hidden mesh.
		val taken = session.copy(parts = session.parts + Part(id = RIG_SKINNING_PART, name = "Taken", children = emptyList()))
		assertEquals(inPieces("Strip"), lowerSkins(taken).notices(taken, partJoinsPieces = true, holdsLooseEdges = true))

		// A file's chain with no hidden mesh is written back without one.
		val lift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))
		val named = lift.puppet.withDrawable(RIG_SEGMENT_ROOT, ::asBlendedIslands)
		val onto = lowerSkins(named, StoredChains(stored, lift.puppet, lift.lifted))
		assertEquals(null, onto.chains.single().originalId)
		assertEquals(inPieces(named.drawable(RIG_SEGMENT_ROOT).name), onto.notices(named, partJoinsPieces = true, holdsLooseEdges = true))

		for (joined in listOf(lifted, withSkin { skin -> SkinBinding(skin.influences.take(1)) })) {
			assertEquals(emptyList(), lowerSkins(joined).notices(joined, partJoinsPieces = false, holdsLooseEdges = false), "glue joins the segments")
		}
	}

	/** Two weights a little short of 1, which the model takes as leaving the parent nothing, are written to sum to 1 and come back. */
	@Test
	fun weightsALittleShortOfOneComeBackSummingToOne() {
		val session = withSkin { skin -> SkinBinding(listOf(weighted(skin.influences[0], vertexOf[2], 0.3333334f), weighted(skin.influences[1], vertexOf[2], 0.6666663f))) }
		val back = assertNotNull(assertSettles(session).skin)
		val (root, tip) = back.influences

		assertEquals(1f, root.weights[root.vertices.indexOf(vertexOf[2])] + tip.weights[tip.vertices.indexOf(vertexOf[2])])
		assertEquals(emptyList(), lowerSkins(session).limitedDrawableIds, "nothing is given up, so nothing is reported")
	}

	/** A blend shape that fades a skinned drawable is written onto every segment, each fading and none moving, and comes back as the drawable's one shape. */
	@Test
	fun aBlendShapeThatFadesTheDrawableComesBack() {
		val fades = listOf(BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12), drawOrder = 420f, opacity = 0f))))
		val session = lifted.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(blendShapes = fades) }
		val lowered = lowerSkins(session)

		for (segmentId in lowered.chains.single().segmentIds) {
			assertEquals(listOf(0f), lowered.puppet.drawable(segmentId).blendShapes.map { binding -> assertNotNull(binding.forms[1]).opacity }, "${segmentId.raw} fades")
		}

		assertEquals(fades, assertComesBack(session).drawable(RIG_ORIGINAL).blendShapes)
	}

	/** Written onto a chain with no hidden mesh, the shape is on the segments alone, the one under no deformer too, and is read back from them. */
	@Test
	fun aBlendShapeOnAChainWithNoHiddenMeshComesBack() {
		val lift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))
		val fades = listOf(BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12), drawOrder = 420f, opacity = 0f))))

		// With both bones, and with the tip's weight left to no parent, whose segment hangs from no deformer.
		for (kept in listOf(2, 1)) {
			val session = lift.puppet.withDrawable(RIG_SEGMENT_ROOT) { drawable -> drawable.copy(blendShapes = fades, skin = SkinBinding(checkNotNull(drawable.skin).influences.take(kept))) }
			val lowered = lowerSkins(session, StoredChains(stored, lift.puppet, lift.lifted))
			val relift = liftedAgain(lowered)
			val diff = diffPuppetModels(session, relift.puppet)

			assertEquals(null, lowered.chains.single().originalId)
			assertEquals(emptyList(), relift.refused.flatMap { refused -> refused.violations.map { violation -> violation.description } }, "$kept bones")
			assertTrue(diff.isEmpty, "$kept bones: the puppet came back changed: $diff")
			assertEquals(listOf(0f), relift.puppet.drawable(RIG_SEGMENT_ROOT).blendShapes.map { binding -> assertNotNull(binding.forms[1]).opacity })
		}
	}
}