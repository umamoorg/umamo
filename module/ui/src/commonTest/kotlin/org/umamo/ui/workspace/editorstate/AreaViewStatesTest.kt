package org.umamo.ui.workspace.editorstate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.AreaCameraKey
import org.umamo.ui.viewport.CameraSurface
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.PersistentSpaceState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * Tests [AreaViewStates] (docs/format/UMA.md §7.3, §7.5): scope lifetime, per-area seeding, and
 * layout-ordered gathering.
 */
class AreaViewStatesTest {
	/** A stand-in for a space's view state holding one list. */
	private class ListState : PersistentSpaceState {
		var values: List<String> = emptyList()

		/**
		 * The state's member of its area block.
		 *
		 * @return JsonObject The member.
		 */
		override fun toJson(): JsonObject = buildJsonObject { put("values", stringArrayOrNull(values)) }

		/**
		 * Takes the saved member.
		 *
		 * @param JsonObject tree The member as the file held it.
		 */
		override fun restore(tree: JsonObject) {
			values = stringListOf(tree, "values").orEmpty()
		}
	}

	/**
	 * A saved `areas` member holding one list per area id.
	 *
	 * @param Map valuesByAreaId Each area's list.
	 * @return JsonObject The member.
	 */
	private fun savedAreas(valuesByAreaId: Map<String, List<String>>): JsonObject =
		buildJsonObject {
			for ((areaId, values) in valuesByAreaId) {
				put(areaId, buildJsonObject { put("outliner", buildJsonObject { put("values", JsonArray(values.map(::JsonPrimitive))) }) })
			}
		}

	/** A scope outlives the leaf that requested it. */
	@Test
	fun aScopeLivesAsLongAsTheHolder() {
		val holder = AreaViewStates()
		val firstMount = holder.scopeFor("area-1").spaceState("outliner") { ListState() }
		firstMount.values = listOf("part:1")

		val afterATabSwitch = holder.scopeFor("area-1").spaceState("outliner") { ListState() }

		assertSame(firstMount, afterATabSwitch)
		assertEquals(listOf("part:1"), afterATabSwitch.values)
		assertNotSame(firstMount, AreaViewStates().scopeFor("area-1").spaceState("outliner") { ListState() }, "another document starts over")
	}

	/** A saved block seeds the area whose id it carries, and only that one. */
	@Test
	fun aSavedBlockSeedsOnlyItsOwnArea() {
		val holder = AreaViewStates(savedAreas(mapOf("area-1" to listOf("part:1"))))

		assertEquals(listOf("part:1"), holder.scopeFor("area-1").spaceState("outliner") { ListState() }.values)
		assertEquals(emptyList(), holder.scopeFor("area-2").spaceState("outliner") { ListState() }.values, "an id the file does not have starts at its defaults")
	}

	/** A state that is not persistent is parked like any other and never written. */
	@Test
	fun aPlainStateIsNeverWritten() {
		val holder = AreaViewStates()
		holder.layoutAreaIds = listOf("area-1")
		holder.scopeFor("area-1").spaceState("logs") { Any() }

		assertEquals(JsonObject(emptyMap()), holder.gather()["area-1"])
	}

	/**
	 * A gather writes shown areas in layout order, omits unshown areas so saved blocks survive, and
	 * nulls ids absent from the layout.
	 */
	@Test
	fun aGatherWritesTheLayoutAndDropsTheRest() {
		val holder = AreaViewStates(savedAreas(mapOf("area-stale" to listOf("part:9"), "area-unshown" to listOf("part:7"))))
		holder.layoutAreaIds = listOf("area-2", "area-unshown", "area-1")
		holder.scopeFor("area-1").spaceState("outliner") { ListState() }.values = listOf("part:1")
		holder.scopeFor("area-2").spaceState("outliner") { ListState() }.values = listOf("part:2")
		holder.scopeFor("area-closed").spaceState("outliner") { ListState() }.values = listOf("part:3")

		val gathered = holder.gather()

		assertEquals(listOf("area-stale", "area-2", "area-1"), gathered.keys.toList(), "the removal first, then the layout's order")
		assertEquals(JsonNull, gathered["area-stale"], "an id the layout lacks leaves the file")
		assertEquals(null, gathered["area-unshown"], "an area never shown keeps the block the file had")
		assertEquals(null, gathered["area-closed"], "an area closed in the session is not written")
		assertEquals(savedAreas(mapOf("area-1" to listOf("part:1")))["area-1"], gathered["area-1"]!!.jsonObject)
	}

	/** A state back at its default names its member as a null, which is what takes the deviation out of the file. */
	@Test
	fun aStateAtItsDefaultWritesANull() {
		val holder = AreaViewStates(savedAreas(mapOf("area-1" to listOf("part:1"))))
		holder.layoutAreaIds = listOf("area-1")
		holder.scopeFor("area-1").spaceState("outliner") { ListState() }.values = emptyList()

		assertEquals(JsonNull, holder.gather()["area-1"]!!.jsonObject["outliner"]!!.jsonObject["values"])
	}

	/**
	 * A camera view as the entry writes it.
	 *
	 * @param Float centerX The view's center x.
	 * @param Float centerY The view's center y.
	 * @param Float zoom    The view's zoom.
	 * @return JsonArray The `[centerX, centerY, zoom]` triple.
	 */
	private fun viewJson(centerX: Float, centerY: Float, zoom: Float): JsonArray = JsonArray(listOf(JsonPrimitive(centerX), JsonPrimitive(centerY), JsonPrimitive(zoom)))

	/**
	 * Cameras are restored and gathered per area and surface, leading each area block.  Separate
	 * surfaces keep a UV editor's view from leaking into a 2D viewport.
	 */
	@Test
	fun camerasAreRestoredAndGatheredByAreaAndSurface() {
		val saved =
			buildJsonObject {
				put(
					"area-both",
					buildJsonObject {
						put(
							"cameras",
							buildJsonObject {
								put("viewport", viewJson(10f, -20f, 1.5f))
								put("uv", viewJson(512f, 512f, 0.25f))
							},
						)
					},
				)
				put("area-flat", buildJsonObject { put("cameras", buildJsonObject { put("viewport", viewJson(0f, 0f, 0f)) }) })
				put("area-junk", buildJsonObject { put("cameras", JsonPrimitive("wide")) })
			}
		val holder = AreaViewStates(saved)
		assertEquals(
			mapOf(
				AreaCameraKey("area-both", CameraSurface.Viewport) to ViewportCamera(10f, -20f, 1.5f),
				AreaCameraKey("area-both", CameraSurface.Uv) to ViewportCamera(512f, 512f, 0.25f),
			),
			holder.restoredCameras(),
			"a zoom of zero and a member of the wrong shape are skipped",
		)

		holder.layoutAreaIds = listOf("area-view", "area-both", "area-panel")
		holder.scopeFor("area-both").spaceState("outliner") { ListState() }.values = listOf("part:1")
		holder.scopeFor("area-panel").spaceState("outliner") { ListState() }
		val cameras =
			mapOf(
				AreaCameraKey("area-view", CameraSurface.Viewport) to ViewportCamera(1f, 2f, 3f),
				AreaCameraKey("area-both", CameraSurface.Uv) to ViewportCamera(4f, 5f, 6f),
				AreaCameraKey("area-closed", CameraSurface.Viewport) to ViewportCamera(7f, 8f, 9f),
			)

		val gathered = holder.gather(cameras)

		assertEquals(buildJsonObject { put("viewport", viewJson(1f, 2f, 3f)) }, gathered["area-view"]!!.jsonObject["cameras"])
		assertEquals(listOf("cameras", "outliner"), gathered["area-both"]!!.jsonObject.keys.toList(), "the cameras lead the block")
		assertEquals(setOf("uv"), gathered["area-both"]!!.jsonObject["cameras"]!!.jsonObject.keys, "only a surface the engine holds is named, so the saved viewport view survives the merge")
		assertEquals(listOf("outliner"), gathered["area-panel"]!!.jsonObject.keys.toList(), "an area with no camera names none")
		assertEquals(null, gathered["area-closed"], "a camera for an area the layout lacks is not written")
	}

	/** An area block's members come out in the spec's order whatever order the spaces were shown in. */
	@Test
	fun aBlockOrdersItsMembersByTheSpec() {
		val scope = AreaScope("area-1")
		scope.spaceState("uv") { ListState() }
		scope.spaceState("outliner") { ListState() }
		scope.spaceState("viewport") { ListState() }
		scope.spaceState("keyformSheet") { ListState() }

		assertEquals(listOf("viewport", "outliner", "keyformSheet", "uv"), scope.gather().keys.toList())
	}
}