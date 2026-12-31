package org.umamo.ui.workspace.operationstrip

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.DocumentKey
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.OperatorParameter
import org.umamo.edit.RowMemory
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TargetShape
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.transform.ToShapeParameterKeys
import org.umamo.edit.weight.BindDrawable
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.BindPlaces
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.edit.weight.bindToBones
import org.umamo.edit.withParameter
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.geometry.weight.WeightSegment
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.OrgChild
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteHost
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.model.mesh.GenerateMeshFlowFixtures
import org.umamo.ui.model.mesh.MeshGenerationRunState
import org.umamo.ui.model.mesh.MeshGenerationSessionOptions
import org.umamo.ui.model.mesh.generateMeshLauncher
import org.umamo.ui.model.mesh.generateQuadMeshLauncher
import org.umamo.ui.model.repack.AtlasRepackSessionOptions
import org.umamo.ui.model.repack.atlasRepackLauncher
import org.umamo.ui.transform.SkinTestRig
import org.umamo.ui.transform.StructureTestRig
import org.umamo.ui.transform.copySelectedVertices
import org.umamo.ui.transform.elementEditStage
import org.umamo.ui.transform.pasteVertices
import org.umamo.ui.viewport.viewport2d.editOwnerGeometries
import org.umamo.ui.viewport.viewport2d.handleToShapeRequest
import org.umamo.ui.workspace.commands.everyCommandTable
import org.umamo.ui.workspace.spaces.keyformsheet.SheetKeys
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies that every [AdjustableOperationKind] with persistent row memory initializes subsequent runs from the
 * values last set in the operation strip.
 */
class OperationStripMemoryTest {
	/**
	 * Executable test case for one operation strip entry.
	 *
	 * @property EditorSession session         Session with the operation's target selected.
	 * @property Set<String>   setByTheCommand Parameter keys initialized by the command instead of remembered state.
	 * @property Function      run             Invokes the operation.
	 */
	private class StripCase(val session: EditorSession, val setByTheCommand: Set<String> = emptySet(), val run: () -> Unit)

	/**
	 * Builds an Object-mode session on the skin rig with [target] selected.
	 *
	 * @param SelectionTarget target Target to select.
	 * @return EditorSession Configured session.
	 */
	private fun rigSession(target: SelectionTarget): EditorSession {
		val rig = SkinTestRig.model()
		val session = EditorSession(rig.copy(rootChildren = rig.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }))
		session.setSelection(Selection(setOf(target), target))

		return session
	}

	/**
	 * Builds a session with [points] selected on [owner] in [mode].
	 *
	 * @param SelectionTarget target Drawable or deformer target.
	 * @param ElementOwner    owner  Element owner corresponding to [target].
	 * @param EditorMode      mode   Interaction mode to enter.
	 * @param IntRange        points Vertex indices to select.
	 * @return EditorSession Configured session.
	 */
	private fun pointSession(target: SelectionTarget, owner: ElementOwner, mode: EditorMode, points: IntRange): EditorSession {
		val session = rigSession(target)
		session.setMode(mode)
		assertEquals(mode, session.mode.value)
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to points.map { pointIndex -> MeshElement.Vertex(pointIndex) }.toSet())))

		return session
	}

	/**
	 * Builds a case that runs [commandId] from the command tables.
	 *
	 * @param String        commandId Command id.
	 * @param EditorSession session   Target session.
	 * @return StripCase Constructed case.
	 */
	private fun commandCase(commandId: String, session: EditorSession): StripCase = StripCase(session) { everyCommandTable(session).single { command -> command.id == commandId }.handler.run(null) }

	/**
	 * Builds a weight tool case targeting the skinned strip.
	 *
	 * @param String commandId Weight tool command id.
	 * @return StripCase Constructed case.
	 */
	private fun weightCase(commandId: String): StripCase = commandCase(commandId, rigSession(SelectionTarget.Drawable(SkinTestRig.strip)))

	/**
	 * Builds a case with a 64 px disc drawable for pixel-reading operations.
	 *
	 * @param Function launcherOf Factory returning the launcher to invoke.
	 * @return StripCase Constructed case.
	 */
	private fun artCase(launcherOf: (EditorSession) -> (String?) -> Unit): StripCase {
		val drawable = GenerateMeshFlowFixtures.quad(GenerateMeshFlowFixtures.drawableA, GenerateMeshFlowFixtures.tileA, 10f, 10f, 54f, 54f)
		val session = EditorSession(GenerateMeshFlowFixtures.model(listOf(drawable), GenerateMeshFlowFixtures.unplacedAtlas(listOf(GenerateMeshFlowFixtures.tileA))))
		val target = SelectionTarget.Drawable(GenerateMeshFlowFixtures.drawableA)
		session.setSelection(Selection(setOf(target), target))
		val launcher = launcherOf(session)

		return StripCase(session) { launcher(null) }
	}

	/**
	 * Returns the strip test case for [kind], or null if [kind] does not remember row values.
	 *
	 * @param AdjustableOperationKind kind  Operation kind.
	 * @param CoroutineScope          scope Coroutine scope for asynchronous operations.
	 * @return StripCase? Constructed case, or null.
	 */
	private fun caseOf(kind: AdjustableOperationKind, scope: CoroutineScope): StripCase? {
		val art = GenerateMeshFlowFixtures.rasters(GenerateMeshFlowFixtures.tileA to GenerateMeshFlowFixtures.disc())

		return when (kind) {
			AdjustableOperationKind.AddWarp -> {
				commandCase("deformer.addWarp", rigSession(SelectionTarget.Drawable(SkinTestRig.parentShare)))
			}

			AdjustableOperationKind.AddBone -> {
				commandCase("deformer.addBone", rigSession(SelectionTarget.Drawable(SkinTestRig.parentShare)))
			}

			AdjustableOperationKind.SubdivideLattice -> {
				commandCase("lattice.subdivide", rigSession(SelectionTarget.Deformer(SkinTestRig.cage)))
			}

			AdjustableOperationKind.ToShape -> {
				val session = pointSession(SelectionTarget.Deformer(SkinTestRig.cage), ElementOwner.Deformer(SkinTestRig.cage), EditorMode.Pose, 0..3)

				StripCase(session, setByTheCommand = setOf(ToShapeParameterKeys.SHAPE)) {
					val stage = session.elementEditStage()
					handleToShapeRequest(session, editOwnerGeometries(session.model.value, session.meshSelection.value.owners, stage), stage, TargetShape.Cylinder, "area")
				}
			}

			AdjustableOperationKind.PasteKeys -> {
				val session = EditorSession(StructureTestRig.model())
				val commands = everyCommandTable(session)
				val spin = KeyformTrackRef.Geometry(KeyformOwner.Deformer(StructureTestRig.spin))
				commands.single { command -> command.id == "edit.copy" }.handler.run(SheetKeys(listOf(Triple(spin, session.model.value.parameters.single(), 1))))

				StripCase(session) { commands.single { command -> command.id == "edit.paste" }.handler.run(null) }
			}

			AdjustableOperationKind.PasteObjects -> {
				val session = EditorSession(StructureTestRig.model())
				val copied = checkNotNull(StructureTestRig.model().objectCopyOf(listOf(StructureTestRig.deformer(StructureTestRig.spin))))
				val held = ClipboardContent.Objects(copied, DocumentKey(), SourceArtRasters { null })
				val launcher = pasteObjectsLauncher(pasteHost(session, scope), EditorClipboard().apply { content = held })

				StripCase(session) { launcher(held, null, "area") { true } }
			}

			AdjustableOperationKind.PasteVertices -> {
				val vertices = 0..2
				val copied = pointSession(SelectionTarget.Drawable(SkinTestRig.parentShare), ElementOwner.Drawable(SkinTestRig.parentShare), EditorMode.Edit, vertices).copySelectedVertices()
				val session = pointSession(SelectionTarget.Drawable(SkinTestRig.strip), ElementOwner.Drawable(SkinTestRig.strip), EditorMode.Edit, vertices)

				StripCase(session) { session.pasteVertices(checkNotNull(copied), fromAnotherDocument = false, areaId = "area") }
			}

			AdjustableOperationKind.NormalizeAllWeights -> {
				weightCase("weights.normalizeAll")
			}

			AdjustableOperationKind.LimitTotalWeights -> {
				weightCase("weights.limitTotal")
			}

			AdjustableOperationKind.BindToBones -> {
				val session = rigSession(SelectionTarget.Drawable(SkinTestRig.strip))
				val vertexCount = checkNotNull(session.model.value.drawables.first { drawable -> drawable.id == SkinTestRig.strip }.mesh).vertexCount
				val strip = BindDrawable(SkinTestRig.strip, FloatArray(vertexCount * 2) { component -> (component * component).toFloat() }) { BindPlaces(FloatArray(vertexCount * 2)) }

				StripCase(session, setByTheCommand = setOf(WeightParameterKeys.BIND_METHOD)) {
					session.bindToBones(listOf(strip), setOf(SkinTestRig.upper), BindMethod.Automatic, { WeightEnvelope(WeightSegment(0.0, 0.0, 1.0, 0.0), startRadius = 0.1, endRadius = 0.05, falloff = 0.25) }, areaId = "area")
				}
			}

			AdjustableOperationKind.AutomaticWeights -> {
				weightCase("weights.automatic")
			}

			AdjustableOperationKind.NormalizeWeights -> {
				weightCase("weights.normalize")
			}

			AdjustableOperationKind.InvertWeights -> {
				weightCase("weights.invert")
			}

			AdjustableOperationKind.CleanWeights -> {
				weightCase("weights.clean")
			}

			AdjustableOperationKind.QuantizeWeights -> {
				weightCase("weights.quantize")
			}

			AdjustableOperationKind.LevelsWeights -> {
				weightCase("weights.levels")
			}

			AdjustableOperationKind.SmoothWeights -> {
				weightCase("weights.smooth")
			}

			AdjustableOperationKind.AssignWeight -> {
				commandCase("vertexGroup.assign", pointSession(SelectionTarget.Drawable(SkinTestRig.strip), ElementOwner.Drawable(SkinTestRig.strip), EditorMode.Edit, 0..2))
			}

			AdjustableOperationKind.RepackAtlas -> {
				artCase { session -> atlasRepackLauncher(session, art, null, false, scope, AtlasRepackSessionOptions(), report = {}) }
			}

			AdjustableOperationKind.GenerateMesh -> {
				artCase { session -> generateMeshLauncher(session, art, null, false, scope, MeshGenerationSessionOptions(), MeshGenerationRunState()) { null } }
			}

			AdjustableOperationKind.GenerateQuadMesh -> {
				artCase { session -> generateQuadMeshLauncher(session, art, null, false, scope, MeshGenerationSessionOptions(), MeshGenerationRunState()) }
			}

			AdjustableOperationKind.TransformElements,
			AdjustableOperationKind.BrushStroke,
			AdjustableOperationKind.SlideVertex,
			AdjustableOperationKind.TransformObjects,
			AdjustableOperationKind.PoseBones,
			AdjustableOperationKind.TransformUvs,
			AdjustableOperationKind.PlaceTiles,
			AdjustableOperationKind.ResizeLattice,
			AdjustableOperationKind.MergeVertices,
			AdjustableOperationKind.Reparent,
			AdjustableOperationKind.AddArtwork,
			AdjustableOperationKind.ReloadArtwork,
			AdjustableOperationKind.RelinkArtwork,
			AdjustableOperationKind.MatchArtwork,
			AdjustableOperationKind.ReplaceArtwork,
			-> {
				null
			}
		}
	}

	/**
	 * Returns a copy of this parameter stepped to a neighboring value.
	 *
	 * @return OperatorParameter Adjusted parameter.
	 */
	private fun OperatorParameter.moved(): OperatorParameter =
		when (this) {
			is OperatorParameter.IntParameter -> copy(value = if (value + step <= max) value + step else value - step)
			is OperatorParameter.FloatParameter -> copy(value = if (value + step <= max) value + step else value - step)
			is OperatorParameter.BooleanParameter -> copy(value = !value)
			is OperatorParameter.ChoiceParameter -> copy(value = choices[(choices.indexOfFirst { choice -> choice.key == value } + 1) % choices.size].key)
		}

	/**
	 * Returns this parameter's current value without its range bounds.
	 *
	 * @return Any Parameter value.
	 */
	private fun OperatorParameter.setting(): Any =
		when (this) {
			is OperatorParameter.IntParameter -> value
			is OperatorParameter.FloatParameter -> value
			is OperatorParameter.BooleanParameter -> value
			is OperatorParameter.ChoiceParameter -> value
		}

	/**
	 * Maps each parameter key to its current value.
	 *
	 * @return Map<String, Any> Values keyed by parameter key.
	 */
	private fun List<OperatorParameter>.settings(): Map<String, Any> = associate { row -> row.key to row.setting() }

	/** Joins child jobs launched by the operation. */
	private suspend fun CoroutineScope.settle() {
		coroutineContext.job.children.toList().joinAll()
	}

	/**
	 * Runs [case], adjusts each strip parameter, undoes, reruns, and returns any mismatched initial values.
	 *
	 * @param AdjustableOperationKind kind Operation kind.
	 * @param StripCase               case Test case to execute.
	 * @return List<String> Failure descriptions, or empty on success.
	 */
	private suspend fun CoroutineScope.problemsOf(kind: AdjustableOperationKind, case: StripCase): List<String> {
		val session = case.session
		val live: () -> AdjustableOperation? = { session.adjustableOperation.value }
		val stepsBefore = session.historyView.value.steps.size
		case.run()
		settle()
		val first = live() ?: return listOf("$kind: its first run shows nothing on the strip")

		if (first.kind != kind) {
			return listOf("$kind: its case ran ${first.kind}")
		}

		val ran = first.parameters.settings()

		for (key in ran.keys) {
			val rows = live()?.parameters.orEmpty()
			val moved = rows.single { row -> row.key == key }.moved()
			// Dependent parameters (e.g. presets) may reset other rows, so step again if unchanged.
			val apart = if (moved.setting() == ran[key]) moved.moved() else moved
			session.adjustLastOperation(rows.withParameter(key, apart), adjustedKey = key)
			settle()
		}

		val set = live()?.parameters?.settings() ?: return listOf("$kind: setting its rows took it off the strip")
		val unmoved = set.keys.filter { key -> set[key] == ran[key] }

		if (unmoved.isNotEmpty()) {
			return listOf("$kind: $unmoved were not set, so the case says nothing about them")
		}

		if (session.historyView.value.steps.size > stepsBefore) {
			session.undo()
		}

		case.run()
		settle()
		val second = live()?.takeIf { record -> record.kind == kind && record !== first } ?: return listOf("$kind: its second run shows nothing on the strip")
		val shown = second.parameters.settings()
		val wanted = set.mapValues { (key, setting) -> if (key in case.setByTheCommand) ran[key] else setting }

		return wanted.filter { (key, setting) -> shown[key] != setting }.map { (key, setting) -> "$kind: the next run starts $key at ${shown[key]}, not at $setting" }
	}

	@Test
	fun everyOperationsNextRunStartsFromTheRowsTheRiggerSet() =
		runBlocking {
			val problems = ArrayList<String>()

			for (kind in AdjustableOperationKind.entries) {
				val case = caseOf(kind, this)

				when {
					case != null -> problems += problemsOf(kind, case)
					kind.memory != RowMemory.None -> problems += "$kind: something keeps its rows, and it has no case here"
				}

				if (case != null && kind.memory == RowMemory.None) {
					problems += "$kind: nothing keeps its rows, and it has a case here"
				}
			}

			assertEquals(emptyList(), problems, problems.joinToString("\n"))
		}
}