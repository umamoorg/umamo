package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies canvas positioning when pasting from another document and when adopting its canvas. */
class PastePositionTest {
	private val rig = ClipboardTestRig
	private val pivot = KeyformGrid(emptyList<KeyformAxis>(), listOf(KeyformCell(intArrayOf(), RotationPivotForm(3f, 4f, 0f, 1f))))

	/** Source rig with a positioned bone and layers listed in its arm source file. */
	private val there =
		rig.model().let { model ->
			model.copy(
				canvasWidth = 200f,
				canvasHeight = 100f,
				worldOriginX = 100f,
				worldOriginZ = -50f,
				rendersFromSourceLayers = true,
				deformers = model.deformers.map { deformer -> if (deformer.id == rig.spare) (deformer as Deformer.Rotation).copy(geometryGrid = pivot) else deformer },
				sources = model.sources.map { source -> if (source.id == rig.armArt) source.copy(layers = listOf(row("layer-arm"), row("layer-mask")), offsetX = 5, offsetZ = -6) else source },
			)
		}

	/** Target document with its world origin offset by (+30, +20) relative to [there]. */
	private val here = rig.model().copy(worldOriginX = 130f, worldOriginZ = -30f, sources = emptyList())

	private val empty = PuppetModel(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null, canvasWidth = 1200f, canvasHeight = 1200f, worldOriginX = 600f, worldOriginZ = -600f)

	private fun row(key: String) = ArtSourceLayer(key, key, "", 10, 20, 16, 16, visible = true)

	private fun drawable(id: DrawableId) = SelectionTarget.Drawable(id)

	private fun PuppetModel.pasted(vararg targets: SelectionTarget, copied: PuppetModel = there): PastedObjects {
		val objects = assertNotNull(copied.objectCopyOf(targets.toList()))

		return withObjectsPasted(objects, PasteLanding.WhereCopiedFrom, CopiedFrom.AnotherDocument(this, rig.artOf(objects))) { _, unwrapped, _ -> unwrapped }
	}

	private fun PastedObjects.copyOf(id: DrawableId): Drawable = model.drawables.single { drawable -> drawable.id == drawableCopies.getValue(id) }

	private fun PastedObjects.tileOf(id: DrawableId): AtlasTile = model.atlas.tileById.getValue(assertNotNull(copyOf(id).atlasTileId))

	private fun pivotsOf(model: PuppetModel, id: DeformerId): List<Pair<Float, Float>> =
		assertNotNull((model.deformerById.getValue(id) as Deformer.Rotation).geometryGrid).cells.map { cell -> cell.form.originX to cell.form.originY }

	private fun moved(positions: FloatArray, right: Float, down: Float): FloatArray = FloatArray(positions.size) { component -> positions[component] + if (component % 2 == 0) right else down }

	@Test
	fun whatHasNoParentKeepsItsDistanceFromTheOrigin() {
		val pasted = here.pasted(drawable(rig.loose), SelectionTarget.Deformer(rig.warp), SelectionTarget.Deformer(rig.spare))
		val loose = assertNotNull(there.drawables.single { drawable -> drawable.id == rig.loose }.mesh)
		val mesh = assertNotNull(pasted.copyOf(rig.loose).mesh)
		assertContentEquals(moved(loose.positions, 30f, -20f), mesh.positions)
		assertContentEquals(moved(loose.localPositions, 30f, -20f), mesh.localPositions)

		val lattices = { model: PuppetModel, id: DeformerId -> assertNotNull((model.deformerById.getValue(id) as Deformer.Warp).geometryGrid).cells.map { cell -> cell.form.controlPoints } }
		lattices(there, rig.warp).zip(lattices(pasted.model, pasted.deformerCopies.getValue(rig.warp))).forEach { (original, copy) -> assertContentEquals(moved(original, 30f, -20f), copy, "every keyform moves alike") }

		assertEquals(listOf(33f to -16f), pivotsOf(pasted.model, pasted.deformerCopies.getValue(rig.spare)))
	}

	/** Parented objects inherit the offset through their parent rather than moving twice. */
	@Test
	fun whatHasAParentFollowsIt() {
		val pasted = here.pasted(drawable(rig.hand), SelectionTarget.Deformer(rig.warp), SelectionTarget.Deformer(rig.upper), SelectionTarget.Deformer(rig.lower))
		val hand = assertNotNull(there.drawables.single { drawable -> drawable.id == rig.hand }.mesh)
		val mesh = assertNotNull(pasted.copyOf(rig.hand).mesh)

		assertContentEquals(moved(hand.positions, 30f, -20f), mesh.positions, "its canvas mesh is where it is drawn")
		assertContentEquals(hand.localPositions, mesh.localPositions)
		assertEquals(pivotsOf(there, rig.upper), pivotsOf(pasted.model, pasted.deformerCopies.getValue(rig.upper)))
	}

	@Test
	fun aMeshAndItsBaseStayOneArray() {
		val shared = there.copy(drawables = there.drawables.map { drawable -> drawable.copy(mesh = drawable.mesh?.let { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, mesh.indices) }) })
		val mesh = assertNotNull(here.pasted(drawable(rig.loose), copied = shared).copyOf(rig.loose).mesh)

		assertSame(mesh.positions, mesh.localPositions)
		assertSame(mesh.localPositions, mesh.defaultPositions)
	}

	/** A pasted object moves with its default form, so a reset keeps it where it was pasted. */
	@Test
	fun theDefaultFormMovesWithWhatHasNoParent() {
		val original = floatArrayOf(1f, 1f, 5f, 1f, 1f, 5f)
		val lattice = WarpLatticeForm(FloatArray(8) { component -> component.toFloat() }, LatticeDepth.PerPoint(floatArrayOf(1f, 2f, 3f, 4f)))
		val reshaped =
			there.copy(
				drawables = there.drawables.map { drawable -> drawable.copy(mesh = drawable.mesh?.let { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, defaultPositions = original) }) },
				deformers = there.deformers.map { deformer -> if (deformer.id == rig.warp) (deformer as Deformer.Warp).copy(defaultLattice = lattice) else deformer },
			)
		val pasted = here.pasted(drawable(rig.loose), drawable(rig.hand), SelectionTarget.Deformer(rig.warp), SelectionTarget.Deformer(rig.upper), copied = reshaped)
		val copiedLattice = assertNotNull((pasted.model.deformerById.getValue(pasted.deformerCopies.getValue(rig.warp)) as Deformer.Warp).defaultLattice)

		assertContentEquals(moved(original, 30f, -20f), assertNotNull(pasted.copyOf(rig.loose).mesh).defaultPositions)
		assertContentEquals(original, assertNotNull(pasted.copyOf(rig.hand).mesh).defaultPositions, "a parented one follows its parent")
		assertContentEquals(moved(lattice.controlPoints, 30f, -20f), copiedLattice.controlPoints)
		assertSame(lattice.depth, copiedLattice.depth)
	}

	/** Reload places layers relative to the source file offset, so the file moves with the art. */
	@Test
	fun theArtworkFileMovesWithTheArt() {
		val pasted = here.pasted(drawable(rig.mask))
		val file = pasted.model.sources.single()

		assertEquals(35 to 14, file.offsetX to file.offsetZ)
		assertEquals(listOf(40 to 0, 40 to 0), file.layers.map { layer -> layer.left to layer.top })
	}

	@Test
	fun artFromNoFileIsListedUnderItsMovedMeshes() {
		val withoutFile = { model: PuppetModel -> model.copy(atlas = model.atlas.copy(tiles = model.atlas.tiles.map { tile -> tile.copy(source = null) })) }
		val place = { document: PuppetModel -> document.pasted(drawable(rig.loose), copied = withoutFile(there)).let { pasted -> pasted.model.sources.single { source -> source.id == assertNotNull(pasted.tileOf(rig.loose).source).sourceId }.layers.single() } }
		val unmoved = place(here.copy(worldOriginX = there.worldOriginX, worldOriginZ = there.worldOriginZ))
		val moved = place(here)

		assertEquals(unmoved.left + 30 to unmoved.top - 20, moved.left to moved.top)
	}

	/** Source file offsets are integers, so pasted objects shift by whole pixels to stay aligned. */
	@Test
	fun theyMoveByWholePixels() {
		val pasted = here.copy(worldOriginX = 130.4f, worldOriginZ = -30.4f).pasted(drawable(rig.loose))

		assertEquals(30f to -20f, assertNotNull(pasted.copyOf(rig.loose).mesh).positions.let { positions -> positions[0] to positions[1] })
	}

	@Test
	fun anEmptyDocumentTakesTheCanvasTheyWereOn() {
		val pasted = empty.pasted(drawable(rig.loose))

		assertEquals(listOf(200f, 100f, 100f, -50f), pasted.model.run { listOf(canvasWidth, canvasHeight, worldOriginX, worldOriginZ) })
		assertTrue(pasted.model.rendersFromSourceLayers)
		assertContentEquals(there.drawables.single { drawable -> drawable.id == rig.loose }.mesh?.positions, pasted.copyOf(rig.loose).mesh?.positions, "they are exactly where they were")
	}

	@Test
	fun aDocumentWithAnythingInItKeepsItsCanvas() {
		val full = rig.model()
		val withSomething =
			listOf(
				empty.copy(deformers = full.deformers.filter { deformer -> deformer.id == rig.spare }),
				empty.copy(drawables = full.drawables.filter { drawable -> drawable.id == rig.meshless }),
				empty.copy(atlas = full.atlas),
			)

		for (document in withSomething) {
			val pasted = document.pasted(drawable(rig.loose)).model

			assertEquals(listOf(1200f, 1200f, 600f, -600f), pasted.run { listOf(canvasWidth, canvasHeight, worldOriginX, worldOriginZ) })
			assertTrue(!pasted.rendersFromSourceLayers)
		}
	}

	/** MOC3 imports may omit canvas dimensions. */
	@Test
	fun aCopyFromNoCanvasBringsNone() {
		val pasted = empty.pasted(drawable(rig.loose), copied = there.copy(canvasWidth = 0f, canvasHeight = 0f, worldOriginX = 0f, worldOriginZ = 0f))

		assertEquals(1200f to 1200f, pasted.model.canvasWidth to pasted.model.canvasHeight)
		assertEquals(600f to 600f, assertNotNull(pasted.copyOf(rig.loose).mesh).positions.let { positions -> positions[0] to positions[1] }, "it goes by the origin all the same")
	}

	/** Changing the origin within the same document does not reposition existing art. */
	@Test
	fun inItsOwnDocumentAPasteGoesByTheCanvas() {
		val objects = assertNotNull(there.objectCopyOf(listOf(drawable(rig.loose))))
		val pasted = there.copy(worldOriginX = 0f, canvasWidth = 999f).withObjectsPasted(objects, PasteLanding.WhereCopiedFrom) { _, unwrapped, _ -> unwrapped }

		assertContentEquals(assertNotNull(there.drawables.single { drawable -> drawable.id == rig.loose }.mesh).positions, assertNotNull(pasted.copyOf(rig.loose).mesh).positions)
		assertEquals(999f, pasted.model.canvasWidth)
	}
}