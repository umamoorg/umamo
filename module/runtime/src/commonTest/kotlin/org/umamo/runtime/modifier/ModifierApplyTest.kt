package org.umamo.runtime.modifier

import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests which meshes a modifier reaches and in what order, incremental reuse across runs, and that a faulty modifier
 * kind leaves its mesh unchanged.
 *
 * Test rig: the arm is in part inner inside outer, parented to bone under warp; the leg is in outer, parented to
 * legBone; and the hat has no part or parent deformer and is skinned to bone.  The arm's warp and bone belong to a
 * fourth part (rigging) with no drawables.
 */
class ModifierApplyTest {
	private val outer = PartId("outer")
	private val inner = PartId("inner")
	private val rigging = PartId("rigging")
	private val warp = DeformerId("warp")
	private val bone = DeformerId("bone")
	private val legBone = DeformerId("legBone")
	private val arm = DrawableId("arm")
	private val leg = DrawableId("leg")
	private val hat = DrawableId("hat")

	/** First UV coordinate of each drawable's mesh, used to identify meshes inside test modifier kinds. */
	private val meshNames = mapOf(0.1f to "arm", 0.2f to "leg", 0.3f to "hat")

	/** Names of meshes processed by modifier kinds since the last [runsOf], in execution order. */
	private val runs = mutableListOf<String>()

	private val tag = ModifierSetting.Whole("tag", default = 0)

	/** Appends a vertex whose first UV coordinate equals the tag value, recording which modifiers ran and in what order. */
	private val tagKind = kind("test.tag") { input -> ModifierResult.Modified(input.geometry.withVertex(tag.readFrom(input.settings).toFloat())) }

	/** Appends a tagged vertex like [tagKind], placed at the first rest x-coordinate under [legBone]. */
	private val restKind =
		kind("test.rest") { input ->
			ModifierResult.Modified(input.geometry.withVertex(tag.readFrom(input.settings).toFloat(), x = input.restsOf(legBone)?.first() ?: -1f))
		}

	// The rig.

	private fun kind(id: String, owners: Set<ModifierOwnerKind> = ModifierOwnerKind.entries.toSet(), modify: (ModifierInput) -> ModifierResult): ModifierKind =
		ModifierKind(ModifierKindId(id), owners, listOf(tag)) { input ->
			runs.add(meshNames.getValue(input.geometry.mesh.uvs[0]))
			modify(input)
		}

	/** Returns this geometry with one vertex appended at ([x], 0) and zero deltas added to every keyform and blend shape. */
	private fun DrawableGeometry.withVertex(firstUv: Float, x: Float = 0f): DrawableGeometry {
		val positions = mesh.positions + floatArrayOf(x, 0f)

		return copy(
			mesh = DrawableMesh(positions, positions, mesh.uvs + floatArrayOf(firstUv, 0f), mesh.indices),
			geometryGrid = geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(cell.form.positionDeltas + floatArrayOf(0f, 0f))) }) },
			blendShapes = blendShapes.map { binding -> binding.copy(forms = binding.forms.map { form -> form?.let { MeshForm(form.positionDeltas + floatArrayOf(0f, 0f)) } }) },
		)
	}

	private fun modifier(kind: ModifierKind, tagged: Int, inViewport: Boolean = true, inExport: Boolean = true): ObjectModifier =
		ObjectModifier(ModifierId("m$tagged"), kind.id, "m$tagged", inViewport, inExport, mapOf(tag.name to ModifierValue.Number(tagged.toDouble())))

	private fun tags(vararg tagged: Int): List<ObjectModifier> = tagged.map { value -> modifier(tagKind, value) }

	private fun drawable(id: DrawableId, parent: DeformerId?, skin: SkinBinding? = null): Drawable {
		val name = meshNames.entries.single { entry -> entry.value == id.raw }.key
		val positions = floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f)

		return Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, floatArrayOf(name, 0f, name, 1f, 1f, 0f), intArrayOf(0, 1, 2)),
			geometryGrid = null,
			skin = skin,
		)
	}

	private fun boneOf(id: DeformerId, parent: DeformerId?): Deformer.Rotation = Deformer.Rotation(id, id.raw, parent, rigging, baseAngle = 0f, geometryGrid = null)

	private val rig =
		PuppetModel(
			parameters = listOf(Parameter(ParameterId("ParamX"), "X", min = -1f, max = 1f, default = 0f)),
			parts =
				listOf(
					Part(outer, "outer", listOf(OrgChild.Part(inner), OrgChild.Drawable(leg))),
					Part(inner, "inner", listOf(OrgChild.Drawable(arm))),
					Part(rigging, "rigging", emptyList()),
				),
			deformers = listOf(Deformer.Warp(warp, "warp", null, rigging, 1, 1, true, geometryGrid = null), boneOf(bone, warp), boneOf(legBone, null)),
			drawables =
				listOf(
					drawable(arm, bone),
					drawable(leg, legBone),
					drawable(hat, null, SkinBinding(listOf(SkinInfluence(bone, intArrayOf(0), floatArrayOf(1f), floatArrayOf(0f, 0f))))),
				),
			rootChildren = listOf(OrgChild.Part(outer), OrgChild.Part(rigging), OrgChild.Drawable(hat)),
			rootPartId = null,
		)

	private fun PuppetModel.withPart(id: PartId, edit: (Part) -> Part): PuppetModel = copy(parts = parts.map { part -> if (part.id == id) edit(part) else part })

	private fun PuppetModel.withDrawable(id: DrawableId, edit: (Drawable) -> Drawable): PuppetModel =
		copy(drawables = drawables.map { drawable -> if (drawable.id == id) edit(drawable) else drawable })

	private fun PuppetModel.withBone(id: DeformerId, edit: (Deformer.Rotation) -> Deformer.Rotation): PuppetModel =
		copy(deformers = deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == id) edit(deformer) else deformer })

	private fun PuppetModel.withWarpModifiers(modifiers: List<ObjectModifier>): PuppetModel =
		copy(deformers = deformers.map { deformer -> if (deformer is Deformer.Warp) deformer.copy(modifiers = modifiers) else deformer })

	/** Fake rest-position lookup returning the deformer's base angle for every vertex component. */
	private fun restsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? {
		val vertexCount = model.drawables.single { drawable -> drawable.id == drawableId }.mesh?.vertexCount ?: return null
		val deformer = model.deformerById[deformerId] as? Deformer.Rotation ?: return null

		return FloatArray(vertexCount * 2) { deformer.baseAngle }
	}

	private fun PuppetModel.applied(vararg kinds: ModifierKind, use: ModifierUse = ModifierUse.Viewport, previous: ModifiedPuppet? = null): ModifiedPuppet =
		withModifiersApplied(kinds.associateBy { kind -> kind.id }, use, TestRestPose(::restsOf), previous)

	private fun ModifiedPuppet.drawable(id: DrawableId): Drawable = model.drawables.single { drawable -> drawable.id == id }

	/** Tag values of the vertices appended to drawable [id], in order. */
	private fun ModifiedPuppet.tagsOn(id: DrawableId): List<Int> =
		drawable(id).mesh?.uvs.orEmptyUvs().drop(6).filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }.map { value -> value.toInt() }

	private fun FloatArray?.orEmptyUvs(): List<Float> = this?.toList().orEmpty()

	/** Returns the names of meshes processed by modifier kinds during [block]. */
	private fun runsOf(block: () -> Unit): List<String> {
		runs.clear()
		block()

		return runs.toList()
	}

	// Which modifiers reach a mesh, and in what order.

	@Test
	fun aMeshGetsItsOwnThenItsDeformersThenItsParts() {
		val model =
			rig
				.withPart(outer) { part -> part.copy(modifiers = tags(8)) }
				.withPart(inner) { part -> part.copy(modifiers = tags(6, 7)) }
				.withPart(rigging) { part -> part.copy(modifiers = tags(9)) }
				.withWarpModifiers(tags(5))
				.withBone(bone) { rotation -> rotation.copy(modifiers = tags(3, 4)) }
				.withDrawable(arm) { drawable -> drawable.copy(modifiers = tags(1, 2)) }
		val result = model.applied(tagKind)

		assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), result.tagsOn(arm), "the part its deformers belong to holds no mesh")
		assertEquals(listOf(8), result.tagsOn(leg))
		assertEquals(emptyList(), result.tagsOn(hat), "being weighted to a bone is not being under it")
		assertEquals(emptyList(), result.problems)
	}

	@Test
	fun eachUseRunsTheModifiersSwitchedOnForIt() {
		val model = rig.withDrawable(arm) { drawable -> drawable.copy(modifiers = listOf(modifier(tagKind, 1, inExport = false), modifier(tagKind, 2, inViewport = false), modifier(tagKind, 3))) }

		assertEquals(listOf(1, 3), model.applied(tagKind, use = ModifierUse.Viewport).tagsOn(arm))
		assertEquals(listOf(2, 3), model.applied(tagKind, use = ModifierUse.Export).tagsOn(arm))
	}

	@Test
	fun noObjectInTheResultHasAModifier() {
		val off = listOf(modifier(tagKind, 1, inViewport = false))
		val model =
			rig
				.withPart(outer) { part -> part.copy(modifiers = off) }
				.withWarpModifiers(off)
				.withBone(bone) { rotation -> rotation.copy(modifiers = tags(2)) }
				.withDrawable(hat) { drawable -> drawable.copy(modifiers = off) }
		val result = model.applied(tagKind).model

		assertTrue(result.parts.all { part -> part.modifiers.isEmpty() })
		assertTrue(result.deformers.all { deformer -> deformer.modifiers.isEmpty() })
		assertTrue(result.drawables.all { drawable -> drawable.modifiers.isEmpty() })
		assertEquals(rig.parts, result.parts, "nothing else about a part changes")
		assertEquals(rig.deformers, result.deformers, "nothing else about a deformer changes")
		assertEquals(rig.drawables.last(), result.drawables.last(), "nothing else about a drawable no modifier changes")
	}

	@Test
	fun aPuppetWithNoModifiersIsItsOwnResult() {
		val result = rig.applied(tagKind)

		assertSame(rig, result.model)
		assertSame(rig, rig.applied(tagKind, previous = rig.withPart(outer) { part -> part.copy(modifiers = tags(1)) }.applied(tagKind)).model, "also after a run that had some")
	}

	@Test
	fun aDrawableWithNoMeshIsLeftOut() {
		val model = rig.withDrawable(arm) { drawable -> drawable.copy(mesh = null, modifiers = tags(1)) }
		val result = model.applied(tagKind)

		assertEquals(emptyList(), result.problems)
		assertEquals(null, result.drawable(arm).mesh)
		assertEquals(emptyList(), result.drawable(arm).modifiers)
	}

	// Missing or incompatible modifier kinds.

	@Test
	fun aModifierThatCannotRunAnywhereIsReportedOnce() {
		val forBones = kind("test.bones", owners = setOf(ModifierOwnerKind.Bone)) { input -> ModifierResult.Modified(input.geometry.withVertex(50f)) }
		val unknown = ObjectModifier(ModifierId("unknown"), ModifierKindId("other.kind"), "unknown")
		val model =
			rig
				.withPart(outer) { part -> part.copy(modifiers = listOf(modifier(forBones, 1), unknown, modifier(tagKind, 2), unknown.copy(id = ModifierId("off"), isInViewport = false))) }
				.withBone(bone) { rotation -> rotation.copy(modifiers = listOf(modifier(forBones, 3))) }
		val result = model.applied(tagKind, forBones)

		assertEquals(
			listOf(
				ModifierProblem(ModifierOwner.Part(outer), ModifierId("m1"), null, ModifierProblemReason.OwnerNotAccepted),
				ModifierProblem(ModifierOwner.Part(outer), ModifierId("unknown"), null, ModifierProblemReason.UnknownKind),
			),
			result.problems,
		)
		assertEquals(listOf(50, 2), result.tagsOn(arm), "the ones that can run still do")
		assertEquals(listOf(2), result.tagsOn(leg))
	}

	@Test
	fun aWithdrawnKindStopsWorkingUntilItIsRegisteredAgain() {
		val registry = ModifierKindRegistry()
		val registration = registry.register(tagKind)
		val model = rig.withDrawable(arm) { drawable -> drawable.copy(modifiers = tags(1)) }

		fun applied(previous: ModifiedPuppet?): ModifiedPuppet = model.withModifiersApplied(registry.kinds, ModifierUse.Viewport, TestRestPose(::restsOf), previous)

		val before = applied(null)
		registration.dispose()
		val without = applied(before)

		assertEquals(emptyList(), without.tagsOn(arm))
		assertEquals(listOf(ModifierProblemReason.UnknownKind), without.problems.map { problem -> problem.reason })
		assertSame(rig.drawables.first().mesh, without.drawable(arm).mesh)

		registry.register(tagKind)
		val again = applied(without)

		assertEquals(listOf(1), again.tagsOn(arm))
		assertEquals(emptyList(), again.problems)
	}

	// Refused and faulty modifier kinds.

	@Test
	fun aRefusedMeshStaysAsItWasAndTheOthersDoNot() {
		val picky =
			kind("test.picky") { input ->
				if (input.geometry.mesh.uvs[0] == 0.1f) ModifierResult.Refused("modifier.tooMany", listOf("3")) else ModifierResult.Modified(input.geometry.withVertex(50f))
			}
		val model = rig.withPart(outer) { part -> part.copy(modifiers = listOf(modifier(picky, 1), modifier(tagKind, 2))) }
		val result = model.applied(tagKind, picky)
		val refused = ModifierProblem(ModifierOwner.Part(outer), ModifierId("m1"), arm, ModifierProblemReason.Refused("modifier.tooMany", listOf("3")))

		assertEquals(listOf(refused), result.problems)
		assertEquals(listOf(2), result.tagsOn(arm), "the modifier after it still runs")
		assertEquals(listOf(50, 2), result.tagsOn(leg))
		assertEquals(listOf(refused), model.applied(tagKind, picky, previous = result).problems, "a result that is used again is reported again")
	}

	@Test
	fun aFaultyKindLeavesItsMeshAlone() {
		fun meshFault(edit: (DrawableMesh) -> DrawableMesh): (ModifierInput) -> ModifierResult = { input -> ModifierResult.Modified(input.geometry.copy(mesh = edit(input.geometry.mesh))) }
		val axes = listOf(KeyformAxis(ParameterId("ParamX"), floatArrayOf(0f)))

		fun keyform(vararg deltas: Float): KeyformGrid<MeshDeltaForm> = KeyformGrid(axes, listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(deltas))))

		fun blendShape(keyCount: Int, vararg deltas: Float): List<BlendShapeBinding<MeshForm>> = listOf(BlendShapeBinding(ParameterId("ParamX"), FloatArray(keyCount) { index -> index.toFloat() }, 0, listOf(null, MeshForm(deltas))))
		val sixZeros = FloatArray(6)
		// Expected failure detail substrings mapped to the modifier functions that trigger them.
		val faults =
			mapOf<String, (ModifierInput) -> ModifierResult>(
				"a fault" to { error("a fault") },
				"2 vertices returned for 3" to meshFault { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions.copyOf(4), mesh.uvs.copyOf(4), intArrayOf()) },
				"the vertices given do not come first" to meshFault { mesh -> mesh.withUvs(mesh.uvs.reversedArray()) },
				"4 texture coordinates for 6 positions" to meshFault { mesh -> mesh.withUvs(mesh.uvs.copyOf(4)) },
				"localPositions holds 6 components against 8 positions" to meshFault { mesh -> DrawableMesh(mesh.positions + 1f + 1f, mesh.localPositions, mesh.uvs, mesh.indices) },
				"2 triangle corners do not make whole triangles" to meshFault { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 1)) },
				"a triangle names a vertex that is not there" to meshFault { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 1, 3)) },
				"a loose edge names a vertex that is not there" to meshFault { mesh -> DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, looseEdges = intArrayOf(-1, 2)) },
				"a position is not a finite number" to meshFault { mesh -> mesh.withPositions(FloatArray(6) { Float.NaN }, mesh.localPositions, mesh.defaultPositions) },
				"a texture coordinate is not a finite number" to
					meshFault { mesh -> DrawableMesh.withLocalEqualToCanvas(mesh.positions + 0f + 0f, mesh.uvs + Float.NaN + 0f, mesh.indices) },
				"a keyform does not have one offset per vertex" to { input -> ModifierResult.Modified(input.geometry.copy(geometryGrid = keyform(1f, 2f))) },
				"a keyform's offset is not a finite number" to { input -> ModifierResult.Modified(input.geometry.copy(geometryGrid = keyform(0f, 0f, 0f, 0f, 0f, Float.POSITIVE_INFINITY))) },
				"a blend shape does not have one offset per vertex" to { input -> ModifierResult.Modified(input.geometry.copy(blendShapes = blendShape(2, 1f, 2f))) },
				"a blend shape's offset is not a finite number" to { input -> ModifierResult.Modified(input.geometry.copy(blendShapes = blendShape(2, 0f, 0f, 0f, 0f, 0f, Float.NaN))) },
				"a blend shape's forms do not match its keys" to { input -> ModifierResult.Modified(input.geometry.copy(blendShapes = blendShape(3, *sixZeros))) },
				"6 midpoint ends for 1 added vertices" to { input -> ModifierResult.Modified(input.geometry.withVertex(1f), IntArray(6)) },
				"2 midpoint ends for 0 added vertices" to { input -> ModifierResult.Modified(input.geometry, intArrayOf(0, 1)) },
				"a midpoint's ends do not come before it" to { input -> ModifierResult.Modified(input.geometry.withVertex(1f), intArrayOf(0, input.geometry.mesh.vertexCount)) },
				"ends do not come before it" to { input -> ModifierResult.Modified(input.geometry.withVertex(1f), intArrayOf(0, NOT_A_MIDPOINT)) },
				"the weights are not valid" to
					{ input -> ModifierResult.Modified(input.geometry.copy(skin = SkinBinding(listOf(SkinInfluence(legBone, intArrayOf(3), floatArrayOf(1f), floatArrayOf(0f, 0f)))))) },
			)

		for ((fault, modify) in faults) {
			val faulty = kind("test.faulty", modify = modify)
			val model = rig.withDrawable(arm) { drawable -> drawable.copy(modifiers = listOf(modifier(tagKind, 1), modifier(faulty, 2), modifier(tagKind, 3))) }
			// The fault fixtures assume a three-vertex mesh, so run each faulty modifier alone rather than after tagKind (which adds a fourth).
			val alone = rig.withDrawable(arm) { drawable -> drawable.copy(modifiers = listOf(modifier(faulty, 2))) }.applied(faulty)
			val problem = alone.problems.single()

			assertEquals(arm, problem.drawableId, fault)
			assertContains(assertIs<ModifierProblemReason.Failed>(problem.reason, fault).detail, fault)
			assertSame(rig.drawables.first().mesh, alone.drawable(arm).mesh, fault)
			assertSame(rig.drawables.first().skin, alone.drawable(arm).skin, fault)
			assertEquals(listOf(1, 3), model.applied(tagKind, faulty).tagsOn(arm), "the others still run: $fault")
		}
	}

	@Test
	fun weightsThatWereNotValidBeforeAreNotTheKindsFault() {
		val overweight = SkinBinding(listOf(SkinInfluence(legBone, intArrayOf(0), floatArrayOf(7f), floatArrayOf(0f, 0f))))
		val model = rig.withDrawable(arm) { drawable -> drawable.copy(skin = overweight, modifiers = tags(1)) }
		val result = model.applied(tagKind)

		assertEquals(emptyList(), result.problems)
		assertEquals(listOf(1), result.tagsOn(arm))
	}

	// Modifier input contents.

	@Test
	fun aKindSeesAndChangesEverythingStoredByVertex() {
		val axis = KeyformAxis(ParameterId("ParamX"), floatArrayOf(0f))
		val grid = KeyformGrid(listOf(axis), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(6) { 2f }))))
		val blendShapes = listOf(BlendShapeBinding(ParameterId("ParamX"), floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(6) { 3f }))))
		val skin = SkinBinding(listOf(SkinInfluence(legBone, intArrayOf(0), floatArrayOf(1f), floatArrayOf(0f, 0f))))
		var given: DrawableGeometry? = null
		val reweighted = SkinBinding(listOf(SkinInfluence(legBone, intArrayOf(0, 3), floatArrayOf(1f, 1f), FloatArray(4))))
		val whole =
			kind("test.whole") { input ->
				given = input.geometry
				ModifierResult.Modified(input.geometry.withVertex(1f).copy(skin = reweighted))
			}
		val model = rig.withDrawable(arm) { drawable -> drawable.copy(geometryGrid = grid, blendShapes = blendShapes, skin = skin, modifiers = listOf(modifier(whole, 1))) }
		val result = model.applied(whole)
		val drawable = result.drawable(arm)

		assertEquals(emptyList(), result.problems)
		assertSame(grid, assertNotNull(given).geometryGrid)
		assertSame(blendShapes, assertNotNull(given).blendShapes)
		assertSame(skin, assertNotNull(given).skin)
		assertEquals(8, drawable.geometryGrid?.cells?.single()?.form?.positionDeltas?.size)
		assertEquals(8, drawable.blendShapes.single().forms.last()?.positionDeltas?.size)
		assertSame(reweighted, drawable.skin)
	}

	@Test
	fun restPositionsAreThoseOfTheMeshSoFar() {
		val restSizes = mutableListOf<Int?>()
		val asking =
			kind("test.asking") { input ->
				restSizes.add(input.restsOf(legBone)?.size)
				restSizes.add(input.restsOf(DeformerId("nowhere"))?.size)
				ModifierResult.Modified(input.geometry)
			}
		rig.withDrawable(arm) { drawable -> drawable.copy(modifiers = listOf(modifier(asking, 1), modifier(tagKind, 2), modifier(asking, 3))) }.applied(tagKind, asking)

		assertEquals(listOf(6, null, 8, null), restSizes, "two numbers for each vertex of the mesh the kind is given")
	}

	// Incremental reuse across runs.

	@Test
	fun anEditToOneMeshRunsThatMeshAlone() {
		val model = rig.withPart(outer) { part -> part.copy(modifiers = tags(1)) }.withDrawable(hat) { drawable -> drawable.copy(modifiers = tags(2)) }
		val before = model.applied(tagKind)
		val edited = model.withDrawable(leg) { drawable -> drawable.copy(mesh = assertNotNull(drawable.mesh).let { mesh -> mesh.withPositions(FloatArray(6) { 4f }, FloatArray(6) { 4f }, mesh.defaultPositions) }) }
		lateinit var after: ModifiedPuppet

		assertEquals(listOf("leg"), runsOf { after = edited.applied(tagKind, previous = before) })
		assertNotSame(before.drawable(leg), after.drawable(leg))
		assertEquals(4f, after.drawable(leg).mesh?.positions?.first())
		assertSame(before.drawable(arm), after.drawable(arm))
		assertSame(before.drawable(hat), after.drawable(hat))
		assertSame(before.model.parts, after.model.parts, "a list in which nothing changed")
		assertSame(rig.deformers, after.model.deformers, "a list that had no modifiers in it")
	}

	@Test
	fun anEditThatLeavesTheGeometryAloneRunsNothing() {
		val model = rig.withPart(outer) { part -> part.copy(modifiers = tags(1)) }.withDrawable(arm) { drawable -> drawable.copy(modifiers = tags(2)) }
		val before = model.applied(tagKind)
		val edits =
			mapOf<String, (PuppetModel) -> PuppetModel>(
				"nothing" to { same -> same },
				"a name" to { same -> same.withDrawable(arm) { drawable -> drawable.copy(name = "renamed") } },
				"an opacity" to { same -> same.withDrawable(arm) { drawable -> drawable.copy(opacity = 0.5f) } },
				"visibility" to { same -> same.withDrawable(arm) { drawable -> drawable.copy(isVisible = false) } },
				"a part's name" to { same -> same.withPart(outer) { part -> part.copy(name = "renamed") } },
				"a bone" to { same -> same.withBone(bone) { rotation -> rotation.copy(baseAngle = 30f) } },
				"a modifier's name" to { same -> same.withDrawable(arm) { drawable -> drawable.copy(modifiers = drawable.modifiers.map { modifier -> modifier.copy(name = "renamed") }) } },
			)

		for ((edit, edited) in edits.mapValues { (_, change) -> change(model) }) {
			lateinit var after: ModifiedPuppet

			assertEquals(emptyList(), runsOf { after = edited.applied(tagKind, previous = before) }, edit)
			assertSame(before.drawable(arm).mesh, after.drawable(arm).mesh, edit)
			assertSame(before.drawable(leg), after.drawable(leg), edit)
			assertEquals(edited.drawables.first().copy(mesh = null, modifiers = emptyList()), after.drawable(arm).copy(mesh = null), "the edit is in the result: $edit")
		}
	}

	@Test
	fun aModifiersOwnChangeRunsItAndTheOnesAfterIt() {
		val counted = kind("test.counted") { input -> ModifierResult.Modified(input.geometry.withVertex(tag.readFrom(input.settings).toFloat())) }
		val stack = listOf(modifier(tagKind, 1), modifier(counted, 2), modifier(tagKind, 3))

		fun model(modifiers: List<ObjectModifier>): PuppetModel = rig.withDrawable(arm) { drawable -> drawable.copy(modifiers = modifiers) }

		fun runsAfter(modifiers: List<ObjectModifier>, expectedTags: List<Int>): Int {
			val before = model(stack).applied(tagKind, counted)
			lateinit var after: ModifiedPuppet
			val count = runsOf { after = model(modifiers).applied(tagKind, counted, previous = before) }.size
			assertEquals(expectedTags, after.tagsOn(arm))

			return count
		}

		assertEquals(1, runsAfter(listOf(stack[0], stack[1], modifier(tagKind, 4)), listOf(1, 2, 4)), "the last one's setting")
		assertEquals(3, runsAfter(listOf(modifier(tagKind, 4), stack[1], stack[2]), listOf(4, 2, 3)), "the first one's setting")
		assertEquals(0, runsAfter(listOf(stack[0], stack[1]), listOf(1, 2)), "the last one removed")
		assertEquals(1, runsAfter(listOf(stack[0], modifier(counted, 2, inViewport = false), stack[2]), listOf(1, 3)), "the middle one switched off")
	}

	@Test
	fun aReplacedKindRunsAgain() {
		val model = rig.withPart(outer) { part -> part.copy(modifiers = tags(1)) }
		val before = model.applied(tagKind)
		val replacement = kind(tagKind.id.raw) { input -> ModifierResult.Modified(input.geometry.withVertex(50f)) }
		val after = model.applied(replacement, previous = before)

		assertEquals(listOf(50), after.tagsOn(arm))
		assertEquals(listOf(50), after.tagsOn(leg))
	}

	@Test
	fun aKindThatUsedRestPositionsRunsAgainWhenTheyCouldMove() {
		val onParts = rig.withPart(outer) { part -> part.copy(modifiers = listOf(modifier(restKind, 1))) }
		val before = onParts.applied(restKind)

		fun runsAfter(edited: PuppetModel): List<String> = runsOf { edited.applied(restKind, previous = before) }

		assertEquals(emptyList(), runsAfter(onParts))
		assertEquals(listOf("arm"), runsAfter(onParts.withBone(bone) { rotation -> rotation.copy(baseAngle = 30f) }), "the bone that carries the arm alone")
		assertEquals(listOf("arm"), runsAfter(onParts.withWarpModifiers(tags(7))), "a deformer further up")
		assertEquals(listOf("arm", "leg"), runsAfter(onParts.withBone(legBone) { rotation -> rotation.copy(baseAngle = 30f) }), "the bone both were measured in")
		assertEquals(listOf("arm"), runsAfter(onParts.withDrawable(arm) { drawable -> drawable.copy(parentDeformerId = null) }), "another parent")
		assertEquals(listOf("arm", "leg"), runsAfter(onParts.copy(parameters = listOf(Parameter(ParameterId("ParamX"), "X", min = -1f, max = 1f, default = 1f)))), "another default pose")

		val moved = onParts.withBone(legBone) { rotation -> rotation.copy(baseAngle = 30f) }.applied(restKind, previous = before)

		assertEquals(30f, moved.drawable(arm).mesh?.positions?.get(6), "the new rest position is used")
	}

	@Test
	fun twoRunsFromNothingGiveTheSame() {
		val model =
			rig
				.withPart(outer) { part -> part.copy(modifiers = listOf(modifier(restKind, 3), modifier(tagKind, 4))) }
				.withDrawable(hat) { drawable -> drawable.copy(modifiers = tags(5) + ObjectModifier(ModifierId("unknown"), ModifierKindId("other.kind"), "unknown")) }
		val first = model.applied(tagKind, restKind)
		val second = model.applied(tagKind, restKind)

		assertEquals(first.problems, second.problems)

		for (id in listOf(arm, leg, hat)) {
			val firstMesh = assertNotNull(first.drawable(id).mesh)
			val secondMesh = assertNotNull(second.drawable(id).mesh)

			assertNotSame(firstMesh, secondMesh)
			assertContentEquals(firstMesh.positions, secondMesh.positions)
			assertContentEquals(firstMesh.uvs, secondMesh.uvs)
			assertContentEquals(firstMesh.indices, secondMesh.indices)
			assertEquals(first.drawable(id).copy(mesh = null), second.drawable(id).copy(mesh = null))
		}

		assertEquals(first.model.copy(drawables = emptyList()), second.model.copy(drawables = emptyList()))
	}
}