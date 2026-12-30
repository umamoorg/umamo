package org.umamo.render.puppet

import org.umamo.render.eval.RenderPlanComposite
import org.umamo.render.eval.RenderPlanDrawable
import org.umamo.render.eval.flattenRenderPlan
import org.umamo.render.eval.preparePose
import org.umamo.render.glsl.MAX_GLUES
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.DEFAULT_DRAW_ORDER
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
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Tests [resolvePose]: posed vs drawn filtering and the glue both-posed gate. */
class PoseResolveTest {
	private val paramA = ParameterId("A")

	private fun drawable(id: String, indices: IntArray = intArrayOf(0, 1, 2)): Drawable {
		val positions = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f)

		return Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), indices),
			geometryGrid =
				KeyformGrid(
					listOf(KeyformAxis(paramA, floatArrayOf(0f))),
					listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(positions.size)))),
				),
		)
	}

	private fun model(drawables: List<Drawable>, glues: List<Glue> = emptyList()): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(paramA, "A", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = drawables,
			rootChildren = drawables.map { OrgChild.Drawable(it.id) },
			rootPartId = null,
			glues = glues,
			canvasWidth = 0f,
			canvasHeight = 0f,
			worldOriginX = 0f,
			worldOriginZ = 0f,
		)

	private fun resolve(
		source: PuppetModel,
		renderable: Map<DrawableId, Boolean>,
		shown: Set<DrawableId> = source.drawables.map { it.id }.toSet(),
		renderRoot: RenderGroup = RenderGroup(null, DEFAULT_DRAW_ORDER, emptyList()),
	) = resolvePose(
		inputs = preparePose(source, emptyMap()),
		renderableById = renderable,
		shownIds = shown,
		baseOrder = source.drawables.map { it.id },
		renderRoot = renderRoot,
		glueIntensities = FloatArray(MAX_GLUES) { 1f },
	)

	@Test
	fun resolvePoseDrawsOnlyResidentRenderableShownDrawables() {
		val source = model(listOf(drawable("a"), drawable("b"), drawable("hidden")))
		val resolved =
			resolve(
				source,
				renderable = mapOf(DrawableId("a") to true, DrawableId("b") to true, DrawableId("hidden") to true),
				shown = setOf(DrawableId("a"), DrawableId("b")),
			)
		assertEquals(listOf(DrawableId("a"), DrawableId("b")), resolved.drawOrder, "the hidden drawable is not drawn")
		assertTrue(DrawableId("hidden") in resolved.posed, "but it still POSES - it may be a mask source")
	}

	@Test
	fun resolvePosePosesAnIndexLessAnchorButDoesNotDrawIt() {
		// An index-less glue anchor must deform so its partner can weld to it, while drawing nothing.
		val source = model(listOf(drawable("anchor", indices = IntArray(0)), drawable("b")))
		val resolved = resolve(source, renderable = mapOf(DrawableId("anchor") to false, DrawableId("b") to true))
		assertTrue(
			DrawableId("anchor") in resolved.posed,
			"the anchor poses: its deformed positions are a weld partner",
		)
		assertEquals(listOf(DrawableId("b")), resolved.drawOrder, "but it draws nothing")
	}

	@Test
	fun resolvePoseSkipsADrawableTheBackendNeverUploaded() {
		val source = model(listOf(drawable("a"), drawable("absent")))
		val resolved = resolve(source, renderable = mapOf(DrawableId("a") to true))
		assertTrue(DrawableId("absent") !in resolved.posed, "a non-resident drawable cannot pose")
		assertEquals(listOf(DrawableId("a")), resolved.drawOrder)
	}

	@Test
	fun resolvePoseGlueIntensityHoldsWhenBothMeshesPose() {
		val source =
			model(
				listOf(drawable("a"), drawable("b")),
				listOf(Glue(DrawableId("a"), DrawableId("b"), listOf(GluePair(0, 0, 0.5f, 0.5f)))),
			)
		val resolved = resolve(source, renderable = mapOf(DrawableId("a") to true, DrawableId("b") to true))
		assertEquals(1f, resolved.glueIntensities[0], "both posed, so the weld runs at full intensity")
	}

	@Test
	fun resolvePoseZeroesGlueIntensityWhenAPartnerIsUnposed() {
		// "b" is not resident, so zeroing intensity skips reading its uninitialized store region.
		val source =
			model(
				listOf(drawable("a"), drawable("b")),
				listOf(Glue(DrawableId("a"), DrawableId("b"), listOf(GluePair(0, 0, 0.5f, 0.5f)))),
			)
		val resolved = resolve(source, renderable = mapOf(DrawableId("a") to true))
		assertEquals(0f, resolved.glueIntensities[0], "an unposed partner disables the weld")
	}

	@Test
	fun resolvePoseGateAsksWhetherThePartnerPosedNotWhetherItDraws() {
		// An index-less anchor poses even though it does not draw, so the weld stays active.
		val source =
			model(
				listOf(drawable("anchor", indices = IntArray(0)), drawable("b")),
				listOf(Glue(DrawableId("anchor"), DrawableId("b"), listOf(GluePair(0, 0, 0f, 1f)))),
			)
		val resolved = resolve(source, renderable = mapOf(DrawableId("anchor") to false, DrawableId("b") to true))
		assertEquals(1f, resolved.glueIntensities[0], "a non-drawing anchor still counts as posed")
	}

	@Test
	fun resolvePoseKeepsIsolatedBoundariesInThePlanAndFlattensToDrawOrder() {
		val source = model(listOf(drawable("a"), drawable("b")))
		val isolatedRoot =
			RenderGroup(
				partId = null,
				drawOrder = DEFAULT_DRAW_ORDER,
				children =
					listOf(
						RenderDrawable(DrawableId("b")),
						RenderGroup(
							PartId("fx"),
							600,
							listOf(RenderDrawable(DrawableId("a"))),
							ChannelGrids.Empty,
							PartComposite(),
						),
					),
			)
		val resolved =
			resolve(
				source,
				renderable = mapOf(DrawableId("a") to true, DrawableId("b") to true),
				renderRoot = isolatedRoot,
			)
		assertEquals(2, resolved.renderPlan.size)
		assertEquals(DrawableId("b"), assertIs<RenderPlanDrawable>(resolved.renderPlan[0]).id)
		val compositeNode = assertIs<RenderPlanComposite>(resolved.renderPlan[1])
		assertEquals(PartId("fx"), compositeNode.partId)
		assertEquals(flattenRenderPlan(resolved.renderPlan), resolved.drawOrder, "the flat order IS the plan flattened")
		assertEquals(listOf(DrawableId("b"), DrawableId("a")), resolved.drawOrder)
	}

	@Test
	fun resolvePoseDropsACompositeNodeWhoseSubtreeFilteredAway() {
		// An isolated part whose subtree filters away drops its composite node.
		val source = model(listOf(drawable("a"), drawable("b")))
		val isolatedRoot =
			RenderGroup(
				partId = null,
				drawOrder = DEFAULT_DRAW_ORDER,
				children =
					listOf(
						RenderDrawable(DrawableId("b")),
						RenderGroup(
							PartId("fx"),
							600,
							listOf(RenderDrawable(DrawableId("a"))),
							ChannelGrids.Empty,
							PartComposite(),
						),
					),
			)
		val resolved =
			resolve(
				source,
				renderable = mapOf(DrawableId("a") to true, DrawableId("b") to true),
				shown = setOf(DrawableId("b")),
				renderRoot = isolatedRoot,
			)
		assertEquals(1, resolved.renderPlan.size, "the empty composite node is dropped")
		assertEquals(DrawableId("b"), assertIs<RenderPlanDrawable>(resolved.renderPlan.single()).id)
		assertEquals(listOf(DrawableId("b")), resolved.drawOrder)
	}

	@Test
	fun resolvePoseGlueIntensitiesBeyondTheShaderArrayAreDropped() {
		// MAX_GLUES matches the shader uniform array size; glues beyond it remain unwelded.
		val drawables = listOf(drawable("a"), drawable("b"))
		val glues = List(70) { Glue(DrawableId("a"), DrawableId("b"), listOf(GluePair(0, 0, 0.5f, 0.5f))) }
		val resolved =
			resolve(model(drawables, glues), renderable = mapOf(DrawableId("a") to true, DrawableId("b") to true))
		assertEquals(64, resolved.glueIntensities.size, "the array is exactly the shader's")
		assertEquals(1f, resolved.glueIntensities[63], "the last addressable glue resolves")
	}
}