package org.umamo.render.puppet

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Tests [diffModel]'s upload, keep, reupload, and removal decisions without a GPU. */
class ModelDiffTest {
	private val paramA = ParameterId("A")

	private fun grid(positions: FloatArray): KeyformGrid<MeshDeltaForm> =
		KeyformGrid(
			listOf(KeyformAxis(paramA, floatArrayOf(0f))),
			listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size)))),
		)

	private fun drawable(
		id: String,
		positions: FloatArray,
		uvs: FloatArray = FloatArray(positions.size),
		indices: IntArray = intArrayOf(0, 1, 2),
		keyforms: KeyformGrid<MeshDeltaForm>? = null,
	): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, uvs, indices),
			geometryGrid = keyforms ?: grid(positions),
		)

	private fun model(vararg drawables: Drawable): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables.toList(),
			rootChildren = drawables.map { OrgChild.Drawable(it.id) },
			rootPartId = null,
			canvasWidth = 0f,
			canvasHeight = 0f,
			worldOriginX = 0f,
			worldOriginZ = 0f,
		)

	private fun resident(vararg pairs: Pair<String, Int>): Map<DrawableId, Int> = pairs.associate { DrawableId(it.first) to it.second }

	@Test
	fun diffModelKeepsAnUntouchedDrawableWithNoWork() {
		// Copy-on-write preserves array instances on untouched drawables, avoiding uploads.
		val source = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val diff = diffModel(model(source), model(source), resident("a" to 3))
		val keep = assertIs<DrawableAction.Keep>(diff.actions.single())
		assertNull(keep.positions, "an untouched mesh re-uploads no positions")
		assertNull(keep.uvs, "and no UVs")
		assertTrue(diff.removed.isEmpty())
	}

	@Test
	fun diffModelUploadsADrawableTheBackendHasNeverSeen() {
		val existing = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val added = drawable("copy", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		// "copy" is not in the resident map (e.g. a duplicate or a drawable skipped at load).
		val diff = diffModel(model(existing), model(existing, added), resident("a" to 3))
		val upload = assertIs<DrawableAction.Upload>(diff.actions[1])
		assertEquals(DrawableId("copy"), upload.drawableId)
		assertTrue(diff.removed.isEmpty())
	}

	@Test
	fun diffModelRemovesAResidentTheEditDropped() {
		val kept = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val dropped = drawable("gone", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val diff = diffModel(model(kept, dropped), model(kept), resident("a" to 3, "gone" to 3))
		assertEquals(listOf(DrawableId("gone")), diff.removed)
	}

	@Test
	fun diffModelReuploadsOnEachTopologyTrigger() {
		val positions = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f)
		val before = drawable("a", positions)

		// 1. The vertex count changed against what the backend uploaded.
		val grown = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 2f, 2f))
		assertIs<DrawableAction.Reupload>(diffModel(model(before), model(grown), resident("a" to 3)).actions.single(), "vertex count")

		// 2. The indices array instance changed (a merge / rip / connect).
		val reindexed = drawable("a", positions, indices = intArrayOf(0, 2, 1))
		assertIs<DrawableAction.Reupload>(diffModel(model(before), model(reindexed), resident("a" to 3)).actions.single(), "indices")

		// 3. The keyform grid instance changed, so the delta texture's striding is stale.
		val rekeyed = drawable("a", positions, keyforms = grid(positions))
		assertIs<DrawableAction.Reupload>(diffModel(model(before), model(rekeyed), resident("a" to 3)).actions.single(), "keyforms")
	}

	@Test
	fun diffModelReuploadsPositionsOnlyWhenTheArrayInstanceChanged() {
		val before = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val movedPositions = floatArrayOf(5f, 5f, 6f, 5f, 6f, 6f)
		// withMeshPositions shares the uvs array by reference; only positions is a new instance.
		val after = drawable("a", movedPositions, uvs = before.mesh!!.uvs, indices = before.mesh!!.indices, keyforms = before.geometryGrid)
		val keep = assertIs<DrawableAction.Keep>(diffModel(model(before), model(after), resident("a" to 3)).actions.single())
		assertSame(movedPositions, keep.positions, "the moved positions re-upload")
		assertNull(keep.uvs, "the shared uvs array does not")
	}

	@Test
	fun diffModelReuploadsUvsOnlyWhenTheArrayInstanceChanged() {
		val before = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val movedUvs = floatArrayOf(0.5f, 0.5f, 1f, 0.5f, 1f, 1f)
		val after =
			drawable("a", before.mesh!!.positions, uvs = movedUvs, indices = before.mesh!!.indices, keyforms = before.geometryGrid)
		val keep = assertIs<DrawableAction.Keep>(diffModel(model(before), model(after), resident("a" to 3)).actions.single())
		assertNull(keep.positions)
		assertSame(movedUvs, keep.uvs, "a UV edit re-uploads the UV buffer only")
	}

	@Test
	fun diffModelSkipsUvsWhoseLengthDisagreesWithTheResident() {
		// Re-uploading a shorter UV array would leave the resident tail stale.
		val before = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f), uvs = FloatArray(6))
		val after = drawable("a", before.mesh!!.positions, uvs = FloatArray(2), indices = before.mesh!!.indices, keyforms = before.geometryGrid)
		val keep = assertIs<DrawableAction.Keep>(diffModel(model(before), model(after), resident("a" to 3)).actions.single())
		assertNull(keep.uvs, "a length mismatch leaves the resident's UVs alone")
	}

	@Test
	fun diffModelNeverBothActionsAndRemovesTheSameDrawable() {
		// A re-uploaded drawable must not also be listed in removed, or the driver can free a recycled name.
		val before = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val emptied = drawable("a", floatArrayOf(0f, 0f), indices = IntArray(0))
		val diff = diffModel(model(before), model(emptied), resident("a" to 3))
		assertIs<DrawableAction.Reupload>(diff.actions.single())
		assertTrue(diff.removed.isEmpty(), "a re-uploaded drawable is never also removed")
	}

	@Test
	fun diffModelKeepsResidentWhoseMeshWentNull() {
		// Resident vertex count comes from the backend when the new mesh is null.
		val before = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val meshless =
			Drawable(DrawableId("a"), "a", null, BlendMode.Normal, emptyList(), mesh = null, geometryGrid = before.geometryGrid)
		val diff = diffModel(model(before), model(meshless), resident("a" to 3))
		val keep = assertIs<DrawableAction.Keep>(diff.actions.single())
		assertNull(keep.positions)
		assertNull(keep.uvs)
		assertTrue(diff.removed.isEmpty(), "it stays resident rather than being freed")
	}

	@Test
	fun diffModelActionsFollowNewModelOrderThroughAReorder() {
		// Actions follow the new model order so residency matches it after a reorder.
		val first = drawable("a", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val second = drawable("b", floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f))
		val diff = diffModel(model(first, second), model(second, first), resident("a" to 3, "b" to 3))
		assertEquals(listOf(DrawableId("b"), DrawableId("a")), diff.actions.map { it.drawableId })
		assertTrue(diff.actions.all { it is DrawableAction.Keep }, "a reorder needs no buffer work")
		assertTrue(diff.removed.isEmpty())
	}

	@Test
	fun diffModelReuploadsWhenWarpParentingFlips() {
		// Control-point texture ownership is fixed at upload, so flipping warp parenting requires Reupload.
		val positions = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f)
		val warp = Deformer.Warp(DeformerId("warp"), "warp", parent = null, partId = null, rows = 2, columns = 2, isQuadTransform = true, geometryGrid = null)
		val rotation = Deformer.Rotation(DeformerId("rot"), "rot", parent = null, partId = null, baseAngle = 0f, geometryGrid = null)

		val rotationParented = drawable("a", positions).copy(parentDeformerId = DeformerId("rot"))
		val warpParented = rotationParented.copy(parentDeformerId = DeformerId("warp"))
		// Non-warp parent → warp parent: gains a cp texture, so Reupload.
		val gained = diffModel(modelOf(listOf(rotation, warp), rotationParented), modelOf(listOf(rotation, warp), warpParented), resident("a" to 3))
		assertIs<DrawableAction.Reupload>(gained.actions.single(), "warp parenting gained")
		// Warp parent → non-warp parent: loses the cp texture, so Reupload.
		val lost = diffModel(modelOf(listOf(rotation, warp), warpParented), modelOf(listOf(rotation, warp), rotationParented), resident("a" to 3))
		assertIs<DrawableAction.Reupload>(lost.actions.single(), "warp parenting lost")
		// Warp parent to the same warp parent: control-point ownership unchanged, so Keep.
		val unchanged = diffModel(modelOf(listOf(rotation, warp), warpParented), modelOf(listOf(rotation, warp), warpParented), resident("a" to 3))
		assertIs<DrawableAction.Keep>(unchanged.actions.single(), "unchanged warp parent needs no re-upload")
	}

	/**
	 * Builds a model with explicit deformers.
	 *
	 * @param List<Deformer> deformers The deformer list.
	 * @param Drawable       drawables The drawables to include.
	 * @return PuppetModel The constructed model.
	 */
	private fun modelOf(deformers: List<Deformer>, vararg drawables: Drawable): PuppetModel =
		model(*drawables).copy(deformers = deformers)
}