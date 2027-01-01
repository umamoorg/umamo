package org.umamo.ui.workspace.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalPuppetViewportService
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.StubPuppetViewportService
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.uv.UV_RIG_OTHER
import org.umamo.ui.viewport.uv.UV_RIG_QUAD
import org.umamo.ui.viewport.uv.uvRigModel
import org.umamo.ui.viewport.uv.uvRigPlacedModel
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.inMemorySettings
import org.umamo.ui.workspace.layout.InterfaceLayout
import org.umamo.ui.workspace.layout.LeafArea
import org.umamo.ui.workspace.layout.Workspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The one area of the mounted shell. */
private const val UV_AREA = "uv-area"

/** The keys of Box Select and Circle Select. */
private val SELECT_TOOL_KEYS = listOf(Key.B, Key.C)

/** Grab, Rotate, and Scale shortcuts. */
private val TRANSFORM_KEYS = listOf(Key.G, Key.R, Key.S)

/** Tests select-tool and transform shortcuts over a UV editor in Object mode, with and without a displayed texture. */
@OptIn(ExperimentalTestApi::class)
class ShellUvToolKeysTest {
	/** Mounts a shell holding one UV editor over [session], with the pointer at its center. */
	private fun ComposeUiTest.mountUvEditor(session: EditorSession) {
		assertEquals(EditorMode.Object, session.mode.value, "fixture: the mode")
		val settings = inMemorySettings(runBlocking { defaultSettingsJson() })
		val layout = InterfaceLayout("uv", listOf(Workspace("uv", LeafArea(UV_AREA, SpaceKind.UvEditor))))
		setContent {
			CompositionLocalProvider(
				LocalSettings provides settings,
				LocalBrushSettings provides bundledBrushSettings(),
				LocalEditorSession provides session,
				LocalPuppet provides session.model.value,
				LocalPuppetViewportService provides StubPuppetViewportService(),
			) {
				EditorShell(initialLayout = layout, commandRegistry = CommandRegistry())
			}
		}
		waitForIdle()
		onRoot().performMouseInput { moveTo(center) }
		waitForIdle()
	}

	/** Presses and releases [key]. */
	private fun ComposeUiTest.typeKey(key: Key) {
		onRoot().performKeyInput { pressKey(key) }
		waitForIdle()
	}

	@Test
	fun aSelectToolIsArmedOverAShownTexture() {
		for (key in SELECT_TOOL_KEYS) {
			runComposeUiTest {
				val session = EditorSession(uvRigModel())
				mountUvEditor(session)

				typeKey(key)
				assertEquals(UV_AREA, session.activeSelectTool.value?.areaId, "$key")
			}
		}
	}

	/** A blank UV editor mounts nothing that could drive a tool, so none is armed: with no art, or with a selected drawable that has no mesh. */
	@Test
	fun noSelectToolIsArmedOverABlankEditor() {
		val rig = uvRigModel()
		val quad = SelectionTarget.Drawable(UV_RIG_QUAD)
		val sessions =
			mapOf<String, () -> EditorSession>(
				"a document with no art" to { EditorSession(rig.copy(drawables = emptyList(), rootChildren = emptyList())) },
				"a drawable without a mesh" to { EditorSession(withMeshlessQuad(rig)).also { session -> session.setSelection(Selection(setOf(quad), quad)) } },
			)

		for ((name, openSession) in sessions) {
			for (key in SELECT_TOOL_KEYS) {
				runComposeUiTest {
					val session = openSession()
					mountUvEditor(session)

					typeKey(key)
					assertNull(session.activeSelectTool.value, "$key over $name")
				}
			}
		}
	}

	/** Verifies a transform starts over a displayed page for placed art, but not when a meshless active drawable blanks the editor. */
	@Test
	fun aTransformBeginsOnlyOverAShownTexture() {
		val other = SelectionTarget.Drawable(UV_RIG_OTHER)
		val quad = SelectionTarget.Drawable(UV_RIG_QUAD)

		for ((model, begins) in listOf(uvRigPlacedModel() to true, withMeshlessQuad(uvRigPlacedModel()) to false)) {
			for (key in TRANSFORM_KEYS) {
				runComposeUiTest {
					val session = EditorSession(model)
					session.setSelection(Selection(setOf(other, quad), quad))
					mountUvEditor(session)

					typeKey(key)
					assertEquals(if (begins) UV_AREA else null, session.activeUvOperator.value?.areaId, "$key")
				}
			}
		}
	}

	/** Returns [model] with the quad drawable's mesh cleared while retaining its placed artwork. */
	private fun withMeshlessQuad(model: PuppetModel): PuppetModel =
		model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == UV_RIG_QUAD) drawable.copy(mesh = null) else drawable })
}