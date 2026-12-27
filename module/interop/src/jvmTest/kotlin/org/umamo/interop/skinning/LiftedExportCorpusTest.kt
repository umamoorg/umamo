package org.umamo.interop.skinning

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CAffecterSourceSet
import org.umamo.format.cmo3.model.gen.CGlueSource
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.PuppetDiff
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.render.withSkinsRestingAtTheDefaultPose
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.withDerivedRenderRoot
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The CMO3 export of a session whose import merged the file's skinning chains, over every corpus file that holds
 * one.  An untouched session writes main.xml as read.  A session that changed only what stands beside the chains
 * exports those changes, and the file reopens both ways: merged, as the session has it, and as stored, with every
 * segment, glue, and part of every chain as the file had them.  A session that changed a merged drawable, or
 * anything that names it, is written onto the chain's segments: the file as stored is the session's model with its
 * skins written out, and merged again it is the session.
 *
 * Exports are kept under build/skin for the shape gate and the official editor.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class LiftedExportCorpusTest {
	private val exportDirectory = File("build/skin")

	/**
	 * One corpus file, read for an export.
	 *
	 * @property String             name    The file name without its extension.
	 * @property ByteArray          bytes   The file.
	 * @property SkinningCorpusFile imports The file imported as stored and with its chains merged.
	 */
	private class Sample(val name: String, val bytes: ByteArray, val imports: SkinningCorpusFile) {
		/** The puppet with the file's chains merged. */
		val lifted: PuppetModel get() = checkNotNull(imports.lifted).puppet

		/** The chains that merged. */
		val chains: List<LiftedChain> get() = checkNotNull(imports.lifted).liftedChains

		/** The puppet as the file stores it. */
		val stored: PuppetModel get() = checkNotNull(imports.puppet)

		/** The file's chains, for a lowering to write a session's skins back onto. */
		val storedChains: StoredChains get() = checkNotNull(checkNotNull(imports.lifted).storedChains)
	}

	/**
	 * One change to a merged drawable or to something that names it.
	 *
	 * @property String          label          What the session did, as a file name's part.
	 * @property PuppetModel     session        The session's model.
	 * @property Boolean         movesItsMesh   Whether the session moved or redrew the merged drawable's own mesh, which an
	 *   export says in one notice naming it.  Weights alone never do, however the file's segments are drawn for them.
	 * @property Boolean         reducesWeights Whether the session's weights have no exact form in a file, so the export
	 *   says which drawable was written as near as it could be, and the file is then not the session's model.
	 * @property Set<DrawableId> created        The drawables the session made, which sample another's art until they are
	 *   written and their own from then on.
	 * @property DrawableId?     chainId        The merged drawable the session changed, where it is not the file's first.
	 */
	private class ChainCase(
		val label: String,
		val session: PuppetModel,
		val movesItsMesh: Boolean = false,
		val reducesWeights: Boolean = false,
		val created: Set<DrawableId> = emptySet(),
		val chainId: DrawableId? = null,
	)

	/**
	 * A session's changes to what stands beside the chains, named by ids both imports of a file hold.
	 *
	 * @property DrawableId renamedDrawable A drawable of no chain, renamed.
	 * @property DrawableId deletedDrawable A drawable of no chain that nothing names, deleted.
	 * @property PartId?    reversedPart    A part no chain stands in, its children reversed; null when the file has none.
	 * @property DeformerId renamedBone     A deformer one of the chains is weighted to, renamed.
	 */
	private class BesideEdits(val renamedDrawable: DrawableId, val deletedDrawable: DrawableId, val reversedPart: PartId?, val renamedBone: DeformerId)

	private fun samples(): List<Sample> {
		val fileByName = SkinningCorpus.cmo3Files.associateBy { file -> file.nameWithoutExtension }
		val samples = SkinningCorpus.skinnedFiles.filter { file -> file.lifted?.liftedChains?.isNotEmpty() == true }.map { file -> Sample(file.name, fileByName.getValue(file.name).readBytes(), file) }

		if (samples.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the lifted export gate")
		}

		return samples
	}

	private fun mainXmlOf(cmo3Bytes: ByteArray): ByteArray = assertNotNull(CaffCodec.read(cmo3Bytes).firstByTag(CaffArchive.TAG_MAIN_XML)).content

	private fun rootOf(model: Cmo3Model): CModelSource = assertIs<CModelSource>(model.root)

	/** The id of the child list a drawable stands in; null is the root's. */
	private fun PuppetModel.listHolding(id: DrawableId): PartId? = parts.firstOrNull { part -> OrgChild.Drawable(id) in part.children }?.id

	private fun PuppetModel.withoutDrawable(id: DrawableId): PuppetModel =
		copy(
			drawables = drawables.filter { drawable -> drawable.id != id }.map { drawable -> if (id in drawable.maskedBy) drawable.copy(maskedBy = drawable.maskedBy - id) else drawable },
			parts =
				parts.map { part ->
					val children = part.children.filter { child -> child != OrgChild.Drawable(id) }
					val masks = part.composite.maskedBy - id

					if (children.size == part.children.size && masks.size == part.composite.maskedBy.size) part else part.copy(children = children, composite = part.composite.copy(maskedBy = masks))
				},
			rootChildren = rootChildren.filter { child -> child != OrgChild.Drawable(id) },
			glues = glues.filter { glue -> glue.meshA != id && glue.meshB != id },
		).withDerivedRenderRoot()

	private fun PuppetModel.withDrawableRenamed(id: DrawableId): PuppetModel = copy(drawables = drawables.map { drawable -> if (drawable.id == id) drawable.copy(name = "${drawable.name} (edited)") else drawable })

	private fun PuppetModel.withChildrenReversed(partId: PartId?): PuppetModel =
		if (partId == null) {
			copy(rootChildren = rootChildren.reversed()).withDerivedRenderRoot()
		} else {
			copy(parts = parts.map { part -> if (part.id == partId) part.copy(children = part.children.reversed()) else part }).withDerivedRenderRoot()
		}

	private fun PuppetModel.withDeformerRenamed(id: DeformerId): PuppetModel =
		copy(
			deformers =
				deformers.map { deformer ->
					when {
						deformer.id != id -> deformer
						deformer is Deformer.Warp -> deformer.copy(name = "${deformer.name} (edited)")
						deformer is Deformer.Rotation -> deformer.copy(name = "${deformer.name} (edited)")
						else -> deformer
					}
				},
		)

	/**
	 * Picks changes that stand beside every chain of a file: nothing a chain holds, no list a chain stands in, and
	 * nothing a glue or a mask names, so each has one file object of its own to be written onto.
	 *
	 * @param Sample sample The file.
	 * @return BesideEdits The changes.
	 */
	private fun besideEditsOf(sample: Sample): BesideEdits {
		val lifted = sample.lifted
		val chainLists = sample.chains.flatMapTo(HashSet()) { chain -> chain.childLists }
		val liftedIds = sample.chains.mapTo(HashSet()) { chain -> chain.drawableId }
		val named = HashSet<DrawableId>()
		lifted.drawables.flatMapTo(named) { drawable -> drawable.maskedBy }
		lifted.parts.flatMapTo(named) { part -> part.composite.maskedBy }
		lifted.glues.flatMapTo(named) { glue -> listOf(glue.meshA, glue.meshB) }
		val free = lifted.drawables.filter { drawable -> drawable.isVisible && drawable.mesh != null && drawable.id !in liftedIds && drawable.id !in named && lifted.listHolding(drawable.id) !in chainLists }
		val deleted = free.first()
		val renamed = free.first { drawable -> drawable.id != deleted.id }
		val reversed = lifted.parts.firstOrNull { part -> part.id !in chainLists && part.children.size >= 2 && part.id != lifted.listHolding(deleted.id) }
		val bone = assertNotNull(lifted.drawables.first { drawable -> drawable.id == sample.chains.first().drawableId }.skin).influences.first().deformerId

		return BesideEdits(renamed.id, deleted.id, reversed?.id, bone)
	}

	private fun PuppetModel.with(edits: BesideEdits): PuppetModel {
		val renamed = withDrawableRenamed(edits.renamedDrawable).withDeformerRenamed(edits.renamedBone).withoutDrawable(edits.deletedDrawable)

		return if (edits.reversedPart == null) renamed else renamed.withChildrenReversed(edits.reversedPart)
	}

	private fun describe(diff: PuppetDiff): String =
		"parameters ${diff.parameters.size}, groups ${diff.parameterGroups.size}, parts ${diff.parts.take(4)}, deformers ${diff.deformers.take(4)}, drawables ${diff.drawables.take(4)}, " +
			"glues ${diff.glues.take(4)}, tiles ${diff.atlasTiles.size}, document ${diff.document}"

	@Test
	fun anUntouchedLiftedSessionWritesTheFileAsRead() {
		for (sample in samples()) {
			val target = Cmo3.read(sample.bytes)
			val report = Cmo3Export.apply(sample.lifted, target)

			assertEquals(emptyList(), report.notices, "${sample.name}: an untouched session has nothing to say")
			assertContentEquals(mainXmlOf(sample.bytes), mainXmlOf(Cmo3.write(target)), "${sample.name}: main.xml as read")
			// Probe sanity: against the file as stored, the merged session is a session full of changes.
			assertTrue(!diffPuppetModels(sample.stored, sample.lifted).isEmpty, "${sample.name}: the merged import differs from the stored one")
		}
	}

	@Test
	fun changesBesideTheChainsExportAndReopenBothWays() {
		val report = StringBuilder("## Changes beside the chains, exported\n\n| File | Chains | Renamed | Deleted | Reversed | Renamed bone | Notices |\n| --- | --- | --- | --- | --- | --- | --- |\n")

		for (sample in samples()) {
			val edits = besideEditsOf(sample)
			val session = sample.lifted.with(edits)
			val target = Cmo3.read(sample.bytes)
			val exported = Cmo3Export.apply(session, target)
			val written = Cmo3.write(target)
			exportDirectory.mkdirs()
			File(exportDirectory, "${sample.name}LiftedUnrelatedEditExportTest.cmo3").writeBytes(written)
			report.append("| ${sample.name} | ${sample.chains.size} | ${edits.renamedDrawable.raw} | ${edits.deletedDrawable.raw} | ${edits.reversedPart?.raw} | ${edits.renamedBone.raw} | ${exported.notices.size} |\n")

			assertEquals(emptyList(), exported.notices, "${sample.name}: every change is written")
			assertTrue(!mainXmlOf(sample.bytes).contentEquals(mainXmlOf(written)), "${sample.name}: the file changed")
			val reopened = rootOf(Cmo3.read(written))
			val mergedAgain = Cmo3Import.importModelSource(reopened, liftSkinning = true)
			val asMerged = diffPuppetModels(mergedAgain.puppet, session)
			assertTrue(asMerged.isEmpty, "${sample.name}: reopened merged, it is the session: ${describe(asMerged)}")
			assertEquals(sample.chains.map { chain -> chain.drawableId }, mergedAgain.liftedChains.map { chain -> chain.drawableId }, "${sample.name}: the same chains merge")
			assertEquals(emptyList(), mergedAgain.refusedChains, "${sample.name}: and none is refused")
			// As stored, the file differs from the one read only by the same changes, so every segment, glue, and
			// part of every chain is as it was.
			val asStored = diffPuppetModels(Cmo3Import.fromModelSource(reopened), sample.stored.with(edits))
			assertTrue(asStored.isEmpty, "${sample.name}: reopened as stored, only the changes differ: ${describe(asStored)}")
		}

		println(report)
	}

	/**
	 * A chain with no hidden mesh is opened resting where its skin draws it, which the app's loader sees to and this
	 * class's other cases do not.  With a bone taken off such a chain, the weight goes to a segment under no deformer
	 * whose base is that resting place, off the canvas mesh.  The file still reads back merged, as the session once it
	 * is rested the same way, and exports again untouched.
	 */
	@Test
	fun aBoneTakenOffARestedChainWithNoHiddenMeshIsFoundAgain() {
		var exported = 0

		for (sample in samples()) {
			val bare = sample.chains.filter { chain -> chain.originalId == null }
			val rested = withSkinsRestingAtTheDefaultPose(sample.lifted, bare.map { chain -> chain.drawableId })

			// A file with no such chain, or one whose chain already rests where it is drawn, shows nothing here.
			if (rested === sample.lifted) {
				continue
			}

			val chain = bare.first()
			val session = rested.withChanged(chain.drawableId) { drawable -> drawable.copy(skin = SkinBinding(assertNotNull(drawable.skin).influences.dropLast(1))) }
			val target = Cmo3.read(sample.bytes)

			Cmo3Export.apply(session, target)
			val written = Cmo3.write(target)
			exportDirectory.mkdirs()
			File(exportDirectory, "${sample.name}LiftedBoneRemovedRestedExportTest.cmo3").writeBytes(written)
			val reopened = Cmo3Import.importModelSource(rootOf(Cmo3.read(written)), liftSkinning = true)

			assertEquals(emptyList(), reopened.refusedChains.map { refused -> refused.violations.map { violation -> violation.description } }, "${sample.name}: no chain is refused")
			assertEquals(sample.chains.map { lifted -> lifted.drawableId }, reopened.liftedChains.map { lifted -> lifted.drawableId }, "${sample.name}: the same chains merge")

			val reopenedRested = withSkinsRestingAtTheDefaultPose(reopened.puppet, reopened.liftedChains.filter { lifted -> lifted.originalId == null }.map { lifted -> lifted.drawableId })
			val asSession = diffPuppetModels(reopenedRested, session)

			assertTrue(asSession.isEmpty, "${sample.name}: reopened and rested, it is the session: ${describe(asSession)}")

			val again = Cmo3.read(written)

			assertEquals(emptyList(), Cmo3Export.apply(reopenedRested, again).notices, "${sample.name}: untouched, there is nothing to say")
			assertContentEquals(mainXmlOf(written), mainXmlOf(Cmo3.write(again)), "${sample.name}: and main.xml is written as read")
			exported++
		}

		if (exported == 0) {
			skipTest("cmo3.probe lists no file whose chain with no hidden mesh rests off its canvas mesh; skipping the rested export")
		}
	}

	/**
	 * The puppet with one drawable changed.
	 *
	 * @param DrawableId id     The drawable.
	 * @param Function   change What it becomes.
	 * @return PuppetModel The puppet.
	 */
	private fun PuppetModel.withChanged(id: DrawableId, change: (Drawable) -> Drawable): PuppetModel = copy(drawables = drawables.map { drawable -> if (drawable.id == id) change(drawable) else drawable })

	/**
	 * The puppet with a drawable added directly after another in its list and among the drawables.
	 *
	 * @param DrawableId afterId The drawable it follows.
	 * @param Drawable   added   The new drawable.
	 * @return PuppetModel The puppet, its render order derived again.
	 */
	private fun PuppetModel.withAddedAfter(afterId: DrawableId, added: Drawable): PuppetModel {
		/**
		 * A child list with the new drawable's entry after the one it follows.
		 *
		 * @param List<OrgChild> children The list.
		 * @return List<OrgChild> The list.
		 */
		fun withEntry(children: List<OrgChild>): List<OrgChild> = children.flatMap { child -> if (child == OrgChild.Drawable(afterId)) listOf(child, OrgChild.Drawable(added.id)) else listOf(child) }

		return copy(
			drawables = drawables.flatMap { drawable -> if (drawable.id == afterId) listOf(drawable, added) else listOf(drawable) },
			parts = parts.map { part -> if (OrgChild.Drawable(afterId) in part.children) part.copy(children = withEntry(part.children)) else part },
			rootChildren = withEntry(rootChildren),
		).withDerivedRenderRoot()
	}

	/**
	 * The changes that reach a file's first chain: each thing a session can do to the merged drawable or to what
	 * names it, where the file has segments, glue, and a part to write it onto.
	 *
	 * @param Sample sample The file.
	 * @return List<ChainCase> The cases.
	 */
	private fun chainCasesOf(sample: Sample): List<ChainCase> {
		val lifted = sample.lifted
		val chain = sample.chains.first()
		val liftedId = chain.drawableId
		val liftedDrawable = lifted.drawables.first { drawable -> drawable.id == liftedId }
		val skin = assertNotNull(liftedDrawable.skin)
		val mesh = assertNotNull(liftedDrawable.mesh)
		val beside = besideEditsOf(sample)
		val free = lifted.drawables.first { drawable -> drawable.id == beside.renamedDrawable }
		// A vertex two bones carry between them, to move weight on.
		val shared = (0 until mesh.vertexCount).first { vertexIndex -> skin.influences.count { influence -> vertexIndex in influence.vertices } == 2 }
		val (giver, taker) = skin.influences.filter { influence -> shared in influence.vertices }

		return buildList {
			add(ChainCase("Renamed", lifted.withDrawableRenamed(liftedId)))
			// A chain with no mesh it was cut from holds its drawable's name on its first segment.
			sample.chains.firstOrNull { record -> record.originalId == null }?.let { record -> add(ChainCase("RenamedWithNoHiddenMesh", lifted.withDrawableRenamed(record.drawableId))) }
			add(ChainCase("Deleted", lifted.withoutDrawable(liftedId)))
			add(ChainCase("Hidden", lifted.withChanged(liftedId) { drawable -> drawable.copy(isVisible = false) }))
			add(ChainCase("OpacityChanged", lifted.withChanged(liftedId) { drawable -> drawable.copy(opacity = drawable.opacity * 0.5f) }))

			val reversed = lifted.withChildrenReversed(lifted.listHolding(liftedId))

			if (!diffPuppetModels(lifted, reversed).isEmpty) {
				add(ChainCase("ListReversed", reversed))
			}

			add(ChainCase("MaskNamesIt", lifted.withChanged(free.id) { drawable -> drawable.copy(maskedBy = drawable.maskedBy + liftedId) }))

			// A duplicate counts up from its source's id, and the lifted puppet does not hold the segments' ids.
			val underSegmentId = free.copy(id = chain.segmentIds.first(), name = "${free.name} copy", textureSourceId = free.textureSourceId ?: free.id)
			add(ChainCase("SegmentIdTaken", lifted.withAddedAfter(free.id, underSegmentId), created = setOf(underSegmentId.id)))

			chain.refiledDeformerIds.firstOrNull()?.let { deformerId ->
				val elsewhere = lifted.parts.first { part -> part.id != lifted.deformerById.getValue(deformerId).partId }.id

				add(ChainCase("DeformerRefiled", lifted.copy(deformers = lifted.deformers.map { deformer -> if (deformer.id == deformerId) deformer.filedUnder(elsewhere) else deformer })))
			}

			add(
				ChainCase(
					"VertexMoved",
					lifted.withChanged(liftedId) { drawable -> drawable.copy(mesh = DrawableMesh(mesh.positions.copyOf().also { positions -> positions[shared * 2] += 3f }, mesh.localPositions, mesh.uvs, mesh.indices)) },
					movesItsMesh = true,
				),
			)

			val moved = giver.weights[giver.vertices.indexOf(shared)] * 0.5f
			val reweighted =
				SkinBinding(
					skin.influences.map { influence ->
						when (influence) {
							giver -> influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(shared)] = moved })
							taker -> influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(shared)] = 1f - moved })
							else -> influence
						}
					},
				)
			add(ChainCase("WeightChanged", lifted.withChanged(liftedId) { drawable -> drawable.copy(skin = reweighted) }))
			// A vertex under three deformers has no form in a file, which welds a vertex between two meshes at most.
			skin.influences.firstOrNull { influence -> shared !in influence.vertices }?.let { third ->
				val threeWay =
					SkinBinding(
						skin.influences.map { influence ->
							when (influence) {
								giver, taker -> influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(shared)] *= 0.75f })
								third -> withMember(influence, shared, 0.25f)
								else -> influence
							}
						},
					)

				add(ChainCase("ThirdBoneOnAVertex", lifted.withChanged(liftedId) { drawable -> drawable.copy(skin = threeWay) }, reducesWeights = true))
			}

			// With its last bone gone from the skin, what that bone carried is the parent's.
			add(ChainCase("BoneRemoved", lifted.withChanged(liftedId) { drawable -> drawable.copy(skin = SkinBinding(skin.influences.dropLast(1))) }))

			// With no skin left the drawable is one mesh again, the one its chain was cut from.
			add(ChainCase("EveryBoneRemoved", lifted.withChanged(liftedId) { drawable -> drawable.copy(skin = null) }))

			val triangles = mesh.indices.asList().chunked(3).reversed().flatten().toIntArray()
			add(ChainCase("TrianglesReordered", lifted.withChanged(liftedId) { drawable -> drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, triangles)) }, movesItsMesh = true))

			// A chain with no hidden mesh is under no deformer, and so is what its last bone leaves behind.
			sample.chains.firstOrNull { other -> other.originalId == null }?.let { bare ->
				add(ChainCase("BoneRemovedWithNoHiddenMesh", lifted.withChanged(bare.drawableId) { drawable -> drawable.copy(skin = SkinBinding(assertNotNull(drawable.skin).influences.dropLast(1))) }))
				// With no hidden mesh to show the move, the segments alone say the session moved the mesh.
				add(
					ChainCase(
						"VertexMovedWithNoHiddenMesh",
						lifted.withChanged(bare.drawableId) { drawable ->
							val own = assertNotNull(drawable.mesh)

							drawable.copy(mesh = DrawableMesh(own.positions.copyOf().also { positions -> positions[0] += 3f }, own.localPositions.copyOf().also { positions -> positions[0] += 3f }, own.uvs, own.indices))
						},
						movesItsMesh = true,
						chainId = bare.drawableId,
					),
				)
			}

			// Two triangles of one segment drawn the other way round: the mesh is redrawn, and its other segments are
			// as the file has them but for the numbers their vertices go by.
			val swapped = mesh.indices.copyOfRange(3, 6) + mesh.indices.copyOfRange(0, 3) + mesh.indices.copyOfRange(6, mesh.indices.size)
			add(ChainCase("TwoTrianglesSwapped", lifted.withChanged(liftedId) { drawable -> drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, swapped)) }, movesItsMesh = true))

			val copy = liftedDrawable.copy(id = DrawableId("${liftedId.raw}_copy"), name = "${liftedDrawable.name} copy", textureSourceId = liftedDrawable.textureSourceId ?: liftedId)
			add(ChainCase("Duplicated", lifted.withAddedAfter(liftedId, copy), created = setOf(copy.id)))
			add(ChainCase("DisplayModeSwitched", lifted.copy(rendersFromSourceLayers = !lifted.rendersFromSourceLayers)))
		}
	}

	/**
	 * An influence with one more vertex weighted to it, resting at its deformer's origin and keyed nowhere.
	 *
	 * @param SkinInfluence influence   The influence.
	 * @param Int           vertexIndex The vertex, which it does not hold yet.
	 * @param Float         weight      The vertex's weight.
	 * @return SkinInfluence The influence with the member in its place.
	 */
	private fun withMember(influence: SkinInfluence, vertexIndex: Int, weight: Float): SkinInfluence {
		val place = influence.vertices.count { held -> held < vertexIndex }

		/**
		 * An interleaved array with two zeros put in at the new member's place.
		 *
		 * @param FloatArray pairs The array, two floats per member.
		 * @return FloatArray The array, two floats longer.
		 */
		fun withPair(pairs: FloatArray): FloatArray = pairs.copyOfRange(0, place * 2) + floatArrayOf(0f, 0f) + pairs.copyOfRange(place * 2, pairs.size)

		return SkinInfluence(
			deformerId = influence.deformerId,
			vertices = influence.vertices.copyOfRange(0, place) + intArrayOf(vertexIndex) + influence.vertices.copyOfRange(place, influence.vertices.size),
			weights = influence.weights.copyOfRange(0, place) + floatArrayOf(weight) + influence.weights.copyOfRange(place, influence.weights.size),
			restPositions = withPair(influence.restPositions),
			offsetGrid = influence.offsetGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(withPair(cell.form.positionDeltas))) }) },
		)
	}

	/**
	 * The puppet with no drawable sampling through another: a file binds every drawable's art to the drawable itself.
	 *
	 * @param Set<DrawableId>? ids The drawables to clear, or null for all.
	 * @return PuppetModel The puppet.
	 */
	private fun PuppetModel.boundAsAFileBinds(ids: Set<DrawableId>? = null): PuppetModel =
		copy(drawables = drawables.map { drawable -> if (drawable.textureSourceId != null && (ids == null || drawable.id in ids)) drawable.copy(textureSourceId = null) else drawable })

	/**
	 * The puppet with each skinned drawable's triangles in one fixed order.  A file draws a skinned mesh segment by
	 * segment, so where weights moved a triangle to another segment it comes back elsewhere in the list.
	 *
	 * @return PuppetModel The puppet.
	 */
	private fun PuppetModel.withSkinnedTrianglesSorted(): PuppetModel =
		copy(
			drawables =
				drawables.map { drawable ->
					val mesh = drawable.mesh

					if (drawable.skin == null || mesh == null) {
						drawable
					} else {
						val sorted = mesh.indices.asList().chunked(3).sortedWith(compareBy({ triangle -> triangle[0] }, { triangle -> triangle[1] }, { triangle -> triangle[2] })).flatten().toIntArray()

						drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, sorted))
					}
				},
		)

	@Test
	fun aChangeOnAChainIsWrittenOntoItsSegments() {
		val report =
			StringBuilder("## Changes on a chain, exported\n\n| File | Case | Notices | As stored | Chains merged again | Merged again | Triangles in the session's order |\n| --- | --- | --- | --- | --- | --- | --- |\n")
		val failures = ArrayList<String>()
		var caseCount = 0

		for (sample in samples()) {
			for (case in chainCasesOf(sample)) {
				caseCount++
				val target = Cmo3.read(sample.bytes)
				val exported = Cmo3Export.apply(case.session, target)
				val written = Cmo3.write(target)

				if (sample.name in KEPT_WHOLE || (sample.name in KEPT_IN_PART && case.label in KEPT_CASES)) {
					exportDirectory.mkdirs()
					File(exportDirectory, "${sample.name}Lifted${case.label}ExportTest.cmo3").writeBytes(written)
				}

				val reopened = rootOf(Cmo3.read(written))
				// What an export is asked to write: the session's model with each skin as its segments and glue.
				val lowered = lowerSkins(case.session, sample.storedChains)
				val asStored = diffPuppetModels(Cmo3Import.fromModelSource(reopened), lowered.puppet.boundAsAFileBinds())
				val mergedAgain = Cmo3Import.importModelSource(reopened, liftSkinning = true)
				val session = case.session.boundAsAFileBinds(case.created)
				val asMerged = diffPuppetModels(mergedAgain.puppet.withSkinnedTrianglesSorted(), session.withSkinnedTrianglesSorted())
				val inOrder = diffPuppetModels(mergedAgain.puppet, session).isEmpty
				val skinned = case.session.drawables.filter { drawable -> drawable.skin != null }.map { drawable -> drawable.id }
				// A display mode a drawable has no texture input for is reported for any drawable, skinned or not.
				val notices = exported.notices.filterNot { notice -> notice is ExportNotice.UnsupportedChange && notice.reason == ExportNoticeReason.NoTextureInputForDisplayMode }
				val liftedName = sample.lifted.drawables.first { drawable -> drawable.id == (case.chainId ?: sample.chains.first().drawableId) }.name
				val liftedMesh = assertNotNull(sample.lifted.drawables.first { drawable -> drawable.id == sample.chains.first().drawableId }.mesh)
				// Weights with no exact form are said first.  A mesh the session moved or redrew is named once, as the
				// session names it.  Weights that send a triangle to another segment have those segments drawn anew, which
				// is no edit of the mesh and is not said.
				val expectedNotices =
					listOfNotNull<ExportNotice>(
						ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinWeightsReduced(listOf(liftedName))).takeIf { case.reducesWeights },
						ExportNotice.WeldDivergence(listOf(liftedName)).takeIf { case.movesItsMesh },
					)
				val label = "${sample.name}, ${case.label}"
				report.append(
					"| ${sample.name} | ${case.label} | ${exported.notices.size} | ${if (asStored.isEmpty) "as lowered" else "differs"} | ${mergedAgain.liftedChains.size} of ${skinned.size}, ${mergedAgain.refusedChains.size} refused | " +
						"${if (asMerged.isEmpty) "the session" else "differs"} | ${if (inOrder) "yes" else "no"} |\n",
				)

				if (notices != expectedNotices) {
					failures.add("$label: ${notices.take(3)} where $expectedNotices was expected")
				}

				if (!asStored.isEmpty) {
					failures.add("$label: as stored, the file is not the session's model lowered: ${describe(asStored)}".take(DIFFERENCE_LENGTH))
				}

				// A glue is found by its two meshes, so one left naming a mesh the file no longer holds reads as no glue,
				// and only the file's own count of them shows it.
				val glueSources = elementsOf((reopened.affecterSourceSet as? CAffecterSourceSet)?._sources).filterIsInstance<CGlueSource>().size
				val readGlues = surveySkinning(reopened).glues.size

				if (glueSources != readGlues) {
					failures.add("$label: the file holds $glueSources glues, of which $readGlues name two meshes it holds")
				}

				if (mergedAgain.refusedChains.isNotEmpty()) {
					failures.add("$label: ${mergedAgain.refusedChains.first().segmentIds.first().raw} is refused: ${mergedAgain.refusedChains.first().violations.take(3).map { violation -> violation.description }}")
				}

				if (mergedAgain.liftedChains.map { merged -> merged.drawableId }.toSet() != skinned.toSet()) {
					failures.add("$label: merged again, ${mergedAgain.liftedChains.map { merged -> merged.drawableId.raw }} are skinned where the session has ${skinned.map { id -> id.raw }}")
				}

				// A chain whose mesh the session did not redraw keeps the vertex ids the file gave it, on every segment,
				// so a segment written anew joins the ones that are left alone.  A vertex is told by where it sits.
				val keepsItsMesh = case.session.drawables.firstOrNull { drawable -> drawable.id == sample.chains.first().drawableId }?.mesh?.indices?.contentEquals(liftedMesh.indices) == true

				if (keepsItsMesh && !case.movesItsMesh) {
					val storedUidsAt = HashMap<Pair<Int, Int>, MutableSet<Int>>()

					for (segmentId in sample.chains.first().segmentIds) {
						val stored = sample.imports.survey.meshes.getValue(segmentId)
						stored.uids.forEachIndexed { vertexIndex, uid -> storedUidsAt.getOrPut(stored.positions[vertexIndex * 2].toRawBits() to stored.positions[vertexIndex * 2 + 1].toRawBits()) { HashSet() }.add(uid) }
					}

					val reopenedMeshes = surveySkinning(reopened).meshes
					val renumbered =
						lowered.chains.firstOrNull { chain -> chain.drawableId == sample.chains.first().drawableId }?.segmentIds.orEmpty().filter { segmentId ->
							val written = reopenedMeshes.getValue(segmentId)

							written.uids.indices.any { vertexIndex -> written.uids[vertexIndex] !in storedUidsAt[written.positions[vertexIndex * 2].toRawBits() to written.positions[vertexIndex * 2 + 1].toRawBits()].orEmpty() }
						}

					if (renumbered.isNotEmpty()) {
						failures.add("$label: ${renumbered.map { id -> id.raw }} no longer carry the file's vertex ids")
					}
				}

				if (!case.reducesWeights && !asMerged.isEmpty) {
					failures.add("$label: merged again, the file is not the session: ${describe(asMerged)}".take(DIFFERENCE_LENGTH))
				}

				if (case.reducesWeights && lowered.limitedDrawableIds != listOf(sample.chains.first().drawableId)) {
					failures.add("$label: ${lowered.limitedDrawableIds} gave weight up")
				}

				if (case.label == "TrianglesReordered" && !inOrder) {
					failures.add("$label: the triangles come back in another order than the session draws them in")
				}
			}
		}

		println(report)
		assertTrue(failures.isEmpty(), "a change on a chain is not written onto it:\n" + failures.joinToString("\n"))
		assertTrue(caseCount > 0)
	}

	private companion object {
		/** The file every case's export is kept of: the smallest. */
		val KEPT_WHOLE = setOf("modelE")

		/** The file whose exports the official editor is shown. */
		val KEPT_IN_PART = setOf("EricaTamamo")

		/** The cases kept of it: the ones that write objects the Skinning command would not have. */
		val KEPT_CASES = setOf("BoneRemoved", "WeightChanged", "TrianglesReordered", "Duplicated", "Deleted")

		/** How much of a difference is printed. */
		const val DIFFERENCE_LENGTH = 1200
	}
}