package org.umamo.edit.clipboard

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.mesh.RegenerationFixtures
import org.umamo.edit.mesh.VertexSource
import org.umamo.edit.mesh.withMeshTopologyEdit
import org.umamo.edit.setMeshSelectMode
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.meshOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what vertices get from a mesh they were not copied from, and when a mesh counts as the one they were.
 *
 * The mesh is the 3x3 grid of the regeneration tests, drawn at ten pixels to a pixel of its art, so a place is written
 * as the point of the art it is over.
 */
class VertexPasteTest {
	private val fixtures = RegenerationFixtures
	private val target = fixtures.drawableId
	private val bone = DeformerId("bone")

	/** Where points of the art are drawn, x right and z up. */
	private fun drawnAt(artPoints: FloatArray): FloatArray = FloatArray(artPoints.size) { component -> if (component % 2 == 0) artPoints[component] * 10f else artPoints[component] * -10f }

	private val gridWorld = drawnAt(fixtures.gridPoints)

	/** A copy, from another drawable, of vertices that were drawn over some points of this art. */
	private fun copyOver(
		vararg artPoints: Float,
		triangles: IntArray = intArrayOf(),
		looseEdges: IntArray = intArrayOf(),
		drawableId: DrawableId = DrawableId("elsewhere"),
	): VertexCopy =
		VertexCopy(drawableId, IntArray(artPoints.size / 2) { place -> place }, drawnAt(artPoints), triangles, looseEdges, triangles, looseEdges, artPoints.size / 2, worldOriginX = 0f, worldOriginZ = 0f)

	private fun PuppetModel.pasteOf(
		copy: VertexCopy,
		fromAnotherDocument: Boolean = false,
		world: FloatArray = gridWorld,
		existingMesh: ExistingMesh = ExistingMesh.Keep,
		joinRestsOf: (DeformerId) -> FloatArray? = { null },
	): VertexPaste? = vertexPasteInto(target, copy, fromAnotherDocument, world, joinRestsOf, existingMesh)

	/** What each pasted vertex blends: the vertices of the mesh, and how much of each. */
	private fun VertexPaste.blends(): List<Map<Int, Float>> =
		result.edit.vertexSources.drop(firstPasted).map { source -> assertIs<VertexSource.Weighted>(source).let { blend -> blend.oldIndices.toList().zip(blend.weights.toList()).toMap() } }

	private fun PuppetModel.applying(paste: VertexPaste): Drawable = withMeshTopologyEdit(target, paste.result.edit).drawables.single { drawable -> drawable.id == target }

	private fun PuppetModel.withTarget(change: (Drawable) -> Drawable): PuppetModel = copy(drawables = drawables.map { drawable -> if (drawable.id == target) change(drawable) else drawable })

	private fun PuppetModel.gluedPairs(): List<List<Number>> = glues.single().pairs.map { pair -> listOf(pair.indexA, pair.indexB, pair.weightA, pair.weightB) }

	private fun assertNear(expected: Float, actual: Float, label: String) = assertTrue(abs(expected - actual) <= 1e-5f, "$label: expected $expected and was $actual")

	// What they get.

	/** Art (24, 8) is in the face of vertices 0, 1, and 4, at a quarter, a half, and a quarter. */
	@Test
	fun aVertexOnAFaceBlendsTheKeysBlendShapesAndTextureOfItsCorners() {
		for (atlas in listOf(fixtures.unplacedAtlas(), fixtures.placedAtlas())) {
			val model = fixtures.model(atlas)
			val paste = assertNotNull(model.pasteOf(copyOver(24f, 8f)))
			assertEquals(listOf(mapOf(0 to 0.25f, 1 to 0.5f, 4 to 0.25f)), paste.blends())

			val edited = model.applying(paste)
			val before = model.drawables.single { drawable -> drawable.id == target }
			val keyed = assertNotNull(before.geometryGrid).cells.map { cell -> cell.form.positionDeltas } to assertNotNull(edited.geometryGrid).cells.map { cell -> cell.form.positionDeltas }
			val blendShaped = before.blendShapes.single().forms.mapNotNull { form -> form?.positionDeltas } to edited.blendShapes.single().forms.mapNotNull { form -> form?.positionDeltas }

			for ((old, new) in listOf(keyed, blendShaped).flatMap { (old, new) -> old.zip(new) }) {
				assertContentEquals(old, new.copyOf(old.size), "the vertices that were there keep theirs")
				assertEquals(20, new.size)

				for (axis in 0..1) {
					assertNear(old[axis] * 0.25f + old[2 + axis] * 0.5f + old[8 + axis] * 0.25f, new[18 + axis], "delta $axis")
				}
			}

			val expectedUvs = fixtures.storedUvsOf(atlas, floatArrayOf(24f, 8f))
			val uvs = assertNotNull(edited.mesh).uvs
			assertContentEquals(assertNotNull(before.mesh).uvs, uvs.copyOf(18))
			assertNear(expectedUvs[0], uvs[18], "u")
			assertNear(expectedUvs[1], uvs[19], "v")
		}
	}

	/** To the bit, so that a layout pasted back over its own mesh has the art it had. */
	@Test
	fun aVertexExactlyOverOneOfTheMeshTakesWhatThatOneHas() {
		val model = fixtures.model()
		val paste = assertNotNull(model.pasteOf(copyOver(32f, 32f)))

		assertEquals(listOf(mapOf(4 to 1f)), paste.blends())
		val edited = model.applying(paste)
		val uvs = assertNotNull(edited.mesh).uvs
		assertContentEquals(uvs.copyOfRange(8, 10), uvs.copyOfRange(18, 20))
		assertNotNull(edited.geometryGrid).cells.forEach { cell -> assertContentEquals(cell.form.positionDeltas.copyOfRange(8, 10), cell.form.positionDeltas.copyOfRange(18, 20)) }
	}

	/** Art (40, -8) is past the edge of vertices 1 and 2, a quarter of the way along. */
	@Test
	fun aVertexOffTheMeshMovesAsItsEdgeDoesAndContinuesTheTexture() {
		for (atlas in listOf(fixtures.unplacedAtlas(), fixtures.placedAtlas())) {
			val paste = assertNotNull(fixtures.model(atlas).pasteOf(copyOver(40f, -8f)))
			val blend = paste.blends().single()
			assertEquals(setOf(1, 2), blend.keys)
			assertNear(0.75f, blend.getValue(1), "the nearer one's share")

			val expectedUvs = fixtures.storedUvsOf(atlas, floatArrayOf(40f, -8f))
			assertNear(expectedUvs[0], paste.result.edit.newMesh.uvs[18], "u")
			assertNear(expectedUvs[1], paste.result.edit.newMesh.uvs[19], "v")
		}
	}

	/** Vertex 9 is on no face, where a pasted one lands: it is no part of the mesh's art. */
	@Test
	fun aVertexOnNoFaceIsNothingToLandOn() {
		val withLoose =
			fixtures.model().withTarget { drawable ->
				drawable.copy(mesh = fixtures.meshOver(fixtures.unplacedAtlas(), fixtures.gridPoints + floatArrayOf(24f, 8f), fixtures.gridIndices), geometryGrid = null, blendShapes = emptyList())
			}

		assertEquals(listOf(mapOf(0 to 0.25f, 1 to 0.5f, 4 to 0.25f)), assertNotNull(withLoose.pasteOf(copyOver(24f, 8f), world = gridWorld + drawnAt(floatArrayOf(24f, 8f)))).blends())
	}

	@Test
	fun theFacesAndEdgesComeAfterTheMeshsAndNothingElseChanges() {
		val model = fixtures.model().withTarget { drawable -> drawable.copy(mesh = drawable.mesh?.let { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, intArrayOf(0, 8)) }) }
		val mesh = assertNotNull(model.meshOf(target))
		val paste = assertNotNull(model.pasteOf(copyOver(8f, 8f, 24f, 8f, 24f, 24f, 32f, 32f, triangles = intArrayOf(0, 1, 2), looseEdges = intArrayOf(2, 3))))
		val pasted = paste.result.edit.newMesh

		assertEquals(9, paste.firstPasted)
		assertContentEquals(mesh.indices + intArrayOf(9, 10, 11), pasted.indices)
		assertContentEquals(intArrayOf(0, 8, 11, 12), pasted.looseEdges)
		assertContentEquals(mesh.positions, pasted.positions.copyOf(18))
		assertContentEquals(mesh.localPositions, pasted.localPositions.copyOf(18))
		assertEquals((9..12).mapTo(HashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) }, paste.result.newElements)
		assertTrue(4 in fixtures.gluedVertices, "probe: the last one lands on a glued vertex")
		assertEquals(model.gluedPairs(), model.withMeshTopologyEdit(target, paste.result.edit).gluedPairs(), "it takes no glue")
	}

	/** Back faces can be culled, and a mirrored drawable winds the other way than the one its layout was copied from. */
	@Test
	fun facesThatWindTheOtherWayThanTheMeshAreTurnedOver() {
		val turned = assertNotNull(fixtures.model().pasteOf(copyOver(8f, 8f, 24f, 8f, 24f, 24f, triangles = intArrayOf(0, 2, 1)))).result.edit.newMesh

		assertContentEquals(intArrayOf(9, 10, 11), turned.indices.copyOfRange(24, 27))
	}

	// Weights.

	/** The model with the target weighted to one bone at vertices 0 and 1. */
	private fun skinned(): PuppetModel = fixtures.model().withTarget { drawable -> drawable.copy(skin = SkinBinding(listOf(SkinInfluence(bone, intArrayOf(0, 1), floatArrayOf(1f, 0.8f), floatArrayOf(0f, 0f, 10f, 0f))))) }

	private fun Drawable.weightOf(vertexIndex: Int): Float? = assertNotNull(skin).influences.single().let { influence -> influence.vertices.indexOf(vertexIndex).takeIf { member -> member >= 0 }?.let(influence.weights::get) }

	@Test
	fun weightsAreBlendedWhereEachVertexLands() {
		val model = skinned()
		val joinRests: (DeformerId) -> FloatArray? = { FloatArray(18) { component -> component.toFloat() } }
		val paste = assertNotNull(model.pasteOf(copyOver(24f, 8f, 48f, 60f), joinRestsOf = joinRests))

		assertEquals(3, paste.blends().first().size, "probe: it blends a vertex the bone does not have")
		val edited = model.withMeshTopologyEdit(target, paste.result.edit, joinRests).drawables.single { drawable -> drawable.id == target }
		assertNear(1f * 0.25f + 0.8f * 0.5f, assertNotNull(edited.weightOf(9)), "over the group's edge")
		assertNull(edited.weightOf(10), "over vertices that are in no group")
	}

	/** A paste is never refused for its weights: with no rest to blend with, each vertex is weighted as the nearest one is. */
	@Test
	fun withNoRestForACornerEveryVertexTakesTheNearestOnesWeights() {
		val model = skinned()

		for (joinRests in listOf<(DeformerId) -> FloatArray?>({ null }, { FloatArray(18) { Float.NaN } })) {
			val paste = assertNotNull(model.pasteOf(copyOver(24f, 8f, 60f, 24f), joinRestsOf = joinRests))

			assertEquals(listOf(mapOf(1 to 1f), mapOf(5 to 1f)), paste.blends())
			val edited = model.withMeshTopologyEdit(target, paste.result.edit, joinRests).drawables.single { drawable -> drawable.id == target }
			assertEquals(0.8f, edited.weightOf(9))
			val expectedUvs = fixtures.storedUvsOf(fixtures.unplacedAtlas(), floatArrayOf(24f, 8f))
			assertNear(expectedUvs[0], assertNotNull(edited.mesh).uvs[18], "the texture is still the one where it lands")
		}
	}

	// Where they go, and into what.

	/** Only another document has a world origin of its own to be as far from. */
	@Test
	fun fromAnotherDocumentTheyKeepTheirDistanceFromTheWorldOriginInWholePixels() {
		val model = fixtures.model().copy(worldOriginX = 100.4f, worldOriginZ = -29.6f)
		val copy = copyOver(24f, 8f)

		assertContentEquals(floatArrayOf(240f, -80f), assertNotNull(model.pasteOf(copy)).places)
		assertContentEquals(floatArrayOf(340f, -110f), assertNotNull(model.pasteOf(copy, fromAnotherDocument = true)).places)
	}

	/** This is how vertices copied in another editor come: without the mesh they are from. */
	@Test
	fun fromAnotherDocumentTheirOwnMeshIsNotNeeded() {
		val model = fixtures.model()
		val copy = assertNotNull(model.vertexCopyOf(target, intArrayOf(1, 2, 4, 5), intArrayOf(1, 2, 4), intArrayOf(4, 5), gridWorld))

		/** What each vertex of the mesh takes after the paste. */
		fun VertexPaste.sources(): List<Any> = result.edit.vertexSources.map { source -> if (source is VertexSource.Weighted) source.oldIndices.toList() to source.weights.toList() else source }

		val saved = assertNotNull(vertexCopyFrom(copy.world, copy.triangles, copy.looseEdges, copy.worldOriginX, copy.worldOriginZ))

		for (existingMesh in ExistingMesh.entries) {
			val expected = assertNotNull(model.pasteOf(copy, fromAnotherDocument = true, existingMesh = existingMesh))
			val actual = assertNotNull(model.pasteOf(saved, fromAnotherDocument = true, existingMesh = existingMesh))

			assertContentEquals(expected.places, actual.places)
			assertEquals(expected.sources(), actual.sources())
			assertContentEquals(expected.result.edit.newMesh.indices, actual.result.edit.newMesh.indices)
			assertContentEquals(expected.result.edit.newMesh.looseEdges, actual.result.edit.newMesh.looseEdges)
		}
	}

	/** Their own mesh gives them what the originals have, wherever they are.  An id says nothing about another document. */
	@Test
	fun onlyTheirOwnMeshAsItWasNumberedGivesThemWhatTheOriginalsHave() {
		val model = fixtures.model()
		val copy = assertNotNull(model.vertexCopyOf(target, intArrayOf(0, 1, 4), intArrayOf(0, 1, 4), intArrayOf(), gridWorld))

		/** Whether the paste copies the original vertices outright. */
		fun PuppetModel.copiesOriginals(held: VertexCopy, fromAnotherDocument: Boolean = false): Boolean =
			assertNotNull(pasteOf(held, fromAnotherDocument)).let { paste -> paste.result.edit.vertexSources.drop(paste.firstPasted) == listOf(0, 1, 4).map { original -> VertexSource.FromOld(original) } }

		assertTrue(model.copiesOriginals(copy))
		assertTrue(!model.copiesOriginals(copy, fromAnotherDocument = true), "the same id in another document")
		assertTrue(!model.copiesOriginals(VertexCopy(DrawableId("elsewhere"), copy.vertices, copy.world, copy.triangles, copy.looseEdges, copy.meshIndices, copy.meshLooseEdges, copy.meshVertexCount, 0f, 0f)), "another drawable with the same faces")
		val renumbered = model.withTarget { drawable -> drawable.copy(mesh = fixtures.meshOver(fixtures.unplacedAtlas(), fixtures.gridPoints, fixtures.gridIndices.reversedArray())) }
		assertTrue(!renumbered.copiesOriginals(copy), "their drawable with other faces")
	}

	@Test
	fun aMeshWithNoFaceLargeEnoughTakesNothing() {
		val model = fixtures.model()
		val copy = copyOver(24f, 8f)
		val faceless = model.withTarget { drawable -> drawable.copy(mesh = drawable.mesh?.let { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, intArrayOf()) }) }
		val sliver = FloatArray(18) { component -> if (component % 2 == 0) gridWorld[component] else gridWorld[component] * 1e-4f }

		assertNull(faceless.pasteOf(copy), "it has none")
		assertNull(model.pasteOf(copy, world = FloatArray(18)), "they are drawn as one point")
		assertNull(model.pasteOf(copy, world = sliver), "they are under a pixel high, so how the texture goes on can't be told")
	}

	// In place of the mesh.

	/** A copied face away from both glued vertices, with an edge to a vertex of its own. */
	private val besideTheGlue = copyOver(2f, 2f, 20f, 2f, 20f, 18f, 8f, 40f, triangles = intArrayOf(0, 1, 2), looseEdges = intArrayOf(2, 3))

	@Test
	fun replacingLeavesThePastedVerticesAndTheGluedOnes() {
		val model = fixtures.model().withTarget { drawable -> drawable.copy(mesh = drawable.mesh?.let { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, intArrayOf(0, 8)) }) }
		val before = assertNotNull(model.meshOf(target))
		val added = assertNotNull(model.pasteOf(besideTheGlue))
		val replacing = assertNotNull(model.pasteOf(besideTheGlue, existingMesh = ExistingMesh.Replace))
		val mesh = replacing.result.edit.newMesh

		assertEquals(2 to 6, replacing.firstPasted to mesh.vertexCount)
		assertContentEquals(intArrayOf(2, 3, 4), mesh.indices)
		assertContentEquals(intArrayOf(4, 5), mesh.looseEdges)
		assertEquals(fixtures.gluedVertices.toSet(), replacing.gluedOffFaces)
		assertEquals(fixtures.gluedVertices.map { vertexIndex -> VertexSource.FromOld(vertexIndex) }, replacing.result.edit.vertexSources.take(2))

		fixtures.gluedVertices.forEachIndexed { place, vertexIndex ->
			assertEquals(before.positions.slice(vertexIndex * 2..vertexIndex * 2 + 1), mesh.positions.slice(place * 2..place * 2 + 1))
			assertEquals(before.uvs.slice(vertexIndex * 2..vertexIndex * 2 + 1), mesh.uvs.slice(place * 2..place * 2 + 1))
		}

		assertEquals(added.blends(), replacing.blends(), "they move as the mesh did")
		assertContentEquals(added.result.edit.newMesh.uvs.copyOfRange(18, 26), mesh.uvs.copyOfRange(4, 12), "and show its art")
		assertEquals((2..5).mapTo(HashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) }, replacing.result.newElements)
		assertEquals(emptySet(), added.gluedOffFaces)
		assertEquals(listOf(0, 1), model.withMeshTopologyEdit(target, replacing.result.edit).pairsOfTarget().map { (ours) -> ours }, "each keeps its glue")
	}

	/** The glue of the target, its own vertex first in each pair, whichever side of the glue it is. */
	private fun PuppetModel.pairsOfTarget(): List<List<Number>> =
		glues.single().let { glue -> glue.pairs.map { pair -> if (glue.meshA == target) listOf(pair.indexA, pair.indexB, pair.weightA, pair.weightB) else listOf(pair.indexB, pair.indexA, pair.weightB, pair.weightA) } }

	/** The model with the two ends of its glue the other way round. */
	private fun PuppetModel.withGlueTurned(): PuppetModel =
		copy(glues = glues.map { glue -> glue.copy(meshA = glue.meshB, meshB = glue.meshA, pairs = glue.pairs.map { pair -> GluePair(pair.indexB, pair.indexA, pair.weightB, pair.weightA) }) })

	/** Vertex 2 is at art (64, 0) and vertex 4 at (32, 32); a hundredth of a pixel of art is drawn a tenth of a pixel wide. */
	@Test
	fun aPastedVertexTakesOverTheGlueOfTheOneItReplaces() {
		for (model in listOf(fixtures.model(), fixtures.model().withGlueTurned())) {
			val taking = assertNotNull(model.pasteOf(copyOver(8f, 8f, 64f, 0f, 32.004f, 32f, triangles = intArrayOf(0, 1, 2)), existingMesh = ExistingMesh.Replace))
			assertEquals(0 to emptySet<Int>(), taking.firstPasted to taking.gluedOffFaces)
			assertEquals(listOf(VertexSource.FromOld(2), VertexSource.FromOld(4)), taking.result.edit.vertexSources.drop(1), "and moves exactly as it")
			val pairs = model.withMeshTopologyEdit(target, taking.result.edit).pairsOfTarget()
			assertEquals(model.pairsOfTarget().map { (_, theirs, ourWeight, theirWeight) -> listOf(theirs, ourWeight, theirWeight) }, pairs.map { pair -> pair.drop(1) }, "the rest of each pair is as it was")
			assertEquals(mapOf(2 to 1, 4 to 2), model.pairsOfTarget().map { (ours) -> ours.toInt() }.zip(pairs.map { (ours) -> ours.toInt() }).toMap())

			val pastReach = assertNotNull(model.pasteOf(copyOver(8f, 8f, 64f, 0f, 32.006f, 32f, triangles = intArrayOf(0, 1, 2)), existingMesh = ExistingMesh.Replace))
			assertEquals(setOf(4), pastReach.gluedOffFaces, "0.06 px away is another place")
			assertEquals(1, pastReach.firstPasted)
		}
	}

	@Test
	fun theClosestPastedVertexTakesOverTheGlueAndOnlyOneOnAFace() {
		val model = fixtures.model()
		val two = assertNotNull(model.pasteOf(copyOver(32.004f, 32f, 32.001f, 32f, 8f, 8f, triangles = intArrayOf(0, 1, 2)), existingMesh = ExistingMesh.Replace))
		assertEquals(listOf(null, VertexSource.FromOld(4), null), two.result.edit.vertexSources.drop(two.firstPasted).map { source -> source as? VertexSource.FromOld })

		val offFaces = assertNotNull(model.pasteOf(copyOver(8f, 8f, 24f, 8f, 24f, 24f, 32f, 32f, triangles = intArrayOf(0, 1, 2)), existingMesh = ExistingMesh.Replace))
		assertEquals(setOf(2, 4), offFaces.gluedOffFaces, "a vertex on no face holds none by its glue")
	}

	/** A split mesh keeps such vertices for the drawable at the other end, and they never were part of what is drawn. */
	@Test
	fun aGluedVertexThatWasOnNoFaceStaysAsItIs() {
		val withLoose =
			fixtures.model().let { model ->
				model
					.withTarget { drawable -> drawable.copy(mesh = fixtures.meshOver(fixtures.unplacedAtlas(), fixtures.gridPoints + floatArrayOf(24f, 8f), fixtures.gridIndices), geometryGrid = null, blendShapes = emptyList()) }
					.copy(glues = listOf(model.glues.single().let { glue -> glue.copy(pairs = listOf(GluePair(if (glue.meshA == target) 9 else 0, if (glue.meshA == target) 0 else 9, 0.5f, 0.5f))) }))
			}
		val paste = assertNotNull(withLoose.pasteOf(copyOver(8f, 8f, 24f, 8f, 24f, 24f, triangles = intArrayOf(0, 1, 2)), world = gridWorld + drawnAt(floatArrayOf(24f, 8f)), existingMesh = ExistingMesh.Replace))

		assertEquals(emptySet(), paste.gluedOffFaces)
		assertEquals(1, paste.firstPasted, "it is still there")
		assertTrue(paste.result.edit.vertexSources.drop(1).all { source -> source is VertexSource.Weighted }, "and none of the pasted ones is it")
	}

	/** This is what Replace is for: art is imported on a quad, and a layout made elsewhere goes over it. */
	@Test
	fun aLayoutInPlaceOfAQuadShowsTheSameArt() {
		val corners = floatArrayOf(0f, 0f, 64f, 0f, 64f, 64f, 0f, 64f)

		for (atlas in listOf(fixtures.unplacedAtlas(), fixtures.placedAtlas())) {
			val onAQuad = fixtures.model(atlas).withTarget { drawable -> drawable.copy(mesh = fixtures.meshOver(atlas, corners, intArrayOf(0, 1, 2, 0, 2, 3)), geometryGrid = null, blendShapes = emptyList()) }.copy(glues = emptyList())
			val paste = assertNotNull(onAQuad.pasteOf(copyOver(*fixtures.gridPoints, triangles = fixtures.gridIndices), world = drawnAt(corners), existingMesh = ExistingMesh.Replace))
			val mesh = paste.result.edit.newMesh

			assertEquals(9 to 0, mesh.vertexCount to paste.outsideArtCount)
			assertContentEquals(fixtures.gridIndices, mesh.indices)
			fixtures.storedUvsOf(atlas, fixtures.gridPoints).forEachIndexed { component, expected -> assertNear(expected, mesh.uvs[component], "texture coordinate $component") }
		}
	}

	@Test
	fun onlyAnotherMeshCanBeReplacedAndOnlyByFaces() {
		val model = fixtures.model()
		val own = assertNotNull(model.vertexCopyOf(target, intArrayOf(0, 1, 4), intArrayOf(0, 1, 4), intArrayOf(), gridWorld))
		val faceless = copyOver(8f, 8f, 24f, 8f, looseEdges = intArrayOf(0, 1))

		assertEquals(listOf(true, false, false), listOf(besideTheGlue, own, faceless).map { copy -> assertNotNull(model.pasteOf(copy)).canReplaceMesh })

		for (copy in listOf(own, faceless)) {
			val kept = assertNotNull(model.pasteOf(copy, existingMesh = ExistingMesh.Replace))
			assertContentEquals(assertNotNull(model.pasteOf(copy)).result.edit.newMesh.indices, kept.result.edit.newMesh.indices)
			assertEquals(9, kept.firstPasted, "the mesh is still there")
		}
	}

	@Test
	fun theRowHoldsTheChoiceAndKeepsTheMeshWithoutOne() {
		assertEquals(ExistingMesh.entries.toList(), ExistingMesh.entries.map { choice -> vertexPasteParameters(choice).existingMesh() })
		assertEquals(ExistingMesh.Keep, emptyList<OperatorParameter>().existingMesh())
	}

	// Off the art.

	@Test
	fun verticesPastTheEdgeOfTheArtAreCounted() {
		val copy = copyOver(24f, 8f, 64f, 64f, 64.05f, 10f, 64.5f, 10f, 40f, -8f, -3f, 70f)

		for (atlas in listOf(fixtures.unplacedAtlas(), fixtures.placedAtlas())) {
			assertEquals(3, assertNotNull(fixtures.model(atlas).pasteOf(copy)).outsideArtCount)
		}

		val untiled = fixtures.model().withTarget { drawable -> drawable.copy(atlasTileId = null) }
		assertEquals(0, assertNotNull(untiled.pasteOf(copy)).outsideArtCount, "with no tile there is no edge to go by")
		assertEquals(0, assertNotNull(fixtures.model().copy(atlas = PuppetAtlas()).pasteOf(copy)).outsideArtCount)
	}

	// The step.

	@Test
	fun aPasteIsOneStepThatSelectsWhatItAddedInTheModeItWasIn() {
		val session = EditorSession(fixtures.model())
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(target)), SelectionTarget.Drawable(target)))
		session.setMode(EditorMode.Edit)
		session.setMeshSelectMode(MeshSelectMode.Face)
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val paste = assertNotNull(before.pasteOf(copyOver(8f, 8f, 24f, 8f, 24f, 24f, triangles = intArrayOf(0, 1, 2))))
		var given: Int? = null

		assertTrue(session.commitVerticesPasted(paste) { edited, firstPasted -> edited.also { given = firstPasted } })

		assertEquals(9, given)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.mesh.paste", session.historyView.value.steps.last().labelKey)
		assertEquals(MeshSelectMode.Face, session.meshSelection.value.selectMode)
		assertEquals(setOf<MeshElement>(MeshElement.Face(8)), session.meshSelection.value.elementsOf(target))

		session.undo()
		assertSame(before, session.model.value)
	}
}