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
 * Holds every operation on the strip to what its [AdjustableOperationKind] says about its rows: where something keeps
 * them, a row the rigger sets is what the operation's next run starts from.
 *
 * [caseOf] covers the kinds exhaustively, so an operation new to the strip does not compile here until it has a case, and
 * the case fails until its next run reads the rows back.
 */
class OperationStripMemoryTest {
	/**
	 * One operation ready to be run as the app runs it.
	 *
	 * @property EditorSession session         The session, with what the operation acts on selected.
	 * @property Set<String>   setByTheCommand The keys of the rows the command itself sets, whatever the strip last had.
	 * @property Function      run             Runs it.
	 */
	private class StripCase(val session: EditorSession, val setByTheCommand: Set<String> = emptySet(), val run: () -> Unit)

	/**
	 * A session on the skin rig in Object mode with one thing selected.
	 *
	 * @param SelectionTarget target What to select.
	 * @return EditorSession The session.
	 */
	private fun rigSession(target: SelectionTarget): EditorSession {
		val rig = SkinTestRig.model()
		val session = EditorSession(rig.copy(rootChildren = rig.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }))
		session.setSelection(Selection(setOf(target), target))

		return session
	}

	/**
	 * A session with some of one mesh's or lattice's points selected.
	 *
	 * @param SelectionTarget target The mesh or the warp.
	 * @param ElementOwner    owner  The same, as the owner of the points.
	 * @param EditorMode      mode   The mode to work in.
	 * @param IntRange        points The points.
	 * @return EditorSession The session.
	 */
	private fun pointSession(target: SelectionTarget, owner: ElementOwner, mode: EditorMode, points: IntRange): EditorSession {
		val session = rigSession(target)
		session.setMode(mode)
		assertEquals(mode, session.mode.value)
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to points.map { pointIndex -> MeshElement.Vertex(pointIndex) }.toSet())))

		return session
	}

	/**
	 * A case that dispatches a command from the shell's own tables.
	 *
	 * @param String        commandId The command.
	 * @param EditorSession session   The session it runs in.
	 * @return StripCase The case.
	 */
	private fun commandCase(commandId: String, session: EditorSession): StripCase = StripCase(session) { everyCommandTable(session).single { command -> command.id == commandId }.handler.run(null) }

	/**
	 * The case for a weight tool, over the whole skinned strip.
	 *
	 * @param String commandId The tool's command.
	 * @return StripCase The case.
	 */
	private fun weightCase(commandId: String): StripCase = commandCase(commandId, rigSession(SelectionTarget.Drawable(SkinTestRig.strip)))

	/**
	 * A case over one drawable of 64 px disc art, for the operations that read pixels.
	 *
	 * @param Function launcherOf Makes the launcher the command calls, over the session.
	 * @return StripCase The case.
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
	 * How to run an operation, or null for one whose rows nothing keeps.
	 *
	 * @param AdjustableOperationKind kind  The operation.
	 * @param CoroutineScope          scope Where an operation that works in the background runs.
	 * @return StripCase? The case, or null.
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
	 * A row at another value than the one it has, one step away so that the operation still lands under it.
	 *
	 * @return OperatorParameter The row.
	 */
	private fun OperatorParameter.moved(): OperatorParameter =
		when (this) {
			is OperatorParameter.IntParameter -> copy(value = if (value + step <= max) value + step else value - step)
			is OperatorParameter.FloatParameter -> copy(value = if (value + step <= max) value + step else value - step)
			is OperatorParameter.BooleanParameter -> copy(value = !value)
			is OperatorParameter.ChoiceParameter -> copy(value = choices[(choices.indexOfFirst { choice -> choice.key == value } + 1) % choices.size].key)
		}

	/**
	 * What a row is set to.  Its range is left out, since another row can move it.
	 *
	 * @return Any The value.
	 */
	private fun OperatorParameter.setting(): Any =
		when (this) {
			is OperatorParameter.IntParameter -> value
			is OperatorParameter.FloatParameter -> value
			is OperatorParameter.BooleanParameter -> value
			is OperatorParameter.ChoiceParameter -> value
		}

	/**
	 * What each row is set to, by its key.
	 *
	 * @return Map<String, Any> The settings.
	 */
	private fun List<OperatorParameter>.settings(): Map<String, Any> = associate { row -> row.key to row.setting() }

	/** Waits for everything the operation launched. */
	private suspend fun CoroutineScope.settle() {
		coroutineContext.job.children.toList().joinAll()
	}

	/**
	 * Runs an operation, sets each of its rows on the strip, takes it back, and runs it again.
	 *
	 * @param AdjustableOperationKind kind The operation.
	 * @param StripCase               case How to run it.
	 * @return List<String> What is wrong with the rows the second run starts from; empty when nothing is.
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
			// One row can set others (a preset sets the spacings), so a step may land on what the first run had.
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