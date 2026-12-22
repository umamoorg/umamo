package org.umamo.ui.document

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.weight.weightEditDrawableId
import org.umamo.interop.ExportNotice
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.skinProblems
import org.umamo.runtime.model.weightsAt
import org.umamo.testkit.requireSample
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.vertexGroupCommands
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The weight commands through a real file and back.  A skinning chain's weights are edited by the commands a rigger
 * runs, the puppet is exported as a CMO3 onto the file it came from, and the file reopens merged and equal to what the
 * session held: the weight a vertex was assigned, a vertex that joined a group resting where the session put it, a
 * vertex taken out of a group, and a vertex's weight left with the chain's parent.
 *
 * The exports are kept under build/weights for the shape gate and the official editor.
 */
class WeightExportGateTest {
	private val exportDirectory = File("build/weights")

	/**
	 * A session on [document] in Edit mode over [drawable] with one of its vertices selected.
	 *
	 * @param Cmo3Document document    The document.
	 * @param Drawable     drawable    The mesh to edit.
	 * @param Int          vertexIndex The vertex to select.
	 * @return EditorSession The session.
	 */
	private fun editing(document: Cmo3Document, drawable: Drawable, vertexIndex: Int): EditorSession {
		val session = EditorSession(document.puppet, document.liveParams.values)
		val target = SelectionTarget.Drawable(drawable.id)
		val owner = ElementOwner.Drawable(drawable.id)
		session.setSelection(Selection(setOf(target), target))
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to setOf<MeshElement>(MeshElement.Vertex(vertexIndex)))))
		assertEquals(drawable.id, session.weightEditDrawableId(), "the session edits the chain's mesh")

		return session
	}

	/**
	 * Runs one of the vertex group commands on a session, as the palette would.
	 *
	 * @param EditorSession session   The session.
	 * @param String        commandId The command.
	 */
	private fun run(session: EditorSession, commandId: String) {
		val command = vertexGroupCommands(session, CommandRouting { HoveredSurface("viewport-1", SpaceKind.Viewport2D) }).first { candidate -> candidate.id == commandId }

		assertTrue(command.isAvailable(), "$commandId applies")
		command.handler.run(null)
	}

	@Test
	fun aChainTheCommandsReweightedExportsAndReopensAsTheSessionLeftIt() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val chain = skinnedOf(document.puppet).first()
		val skin = assertNotNull(chain.skin)
		val vertexCount = assertNotNull(chain.mesh).vertexCount
		val groupsOf = (0 until vertexCount).map { vertexIndex -> skin.weightsAt(vertexIndex) }
		val shape = "${chain.id.raw}: ${skin.influences.map { influence -> "${influence.deformerId.raw} holds ${influence.memberCount}" }}, vertices by group count ${groupsOf.groupingBy { entries -> entries.size }.eachCount()}"
		// A vertex two groups share with weight on both, and a vertex one group holds alone.
		val seam = assertNotNull((0 until vertexCount).firstOrNull { vertexIndex -> groupsOf[vertexIndex].size == 2 && groupsOf[vertexIndex].all { entry -> entry.weight > 0f } }, "no vertex between two groups in $shape")
		val seamGroup = VertexGroupRef.OfDeformer(groupsOf[seam].first().deformerId)
		val single = assertNotNull((0 until vertexCount).firstOrNull { vertexIndex -> groupsOf[vertexIndex].size == 1 }, "no vertex one group holds alone in $shape")
		val singleGroup = VertexGroupRef.OfDeformer(groupsOf[single].single().deformerId)
		val otherGroup = VertexGroupRef.OfDeformer(skin.influences.first { influence -> influence.deformerId != singleGroup.deformerId }.deformerId)
		val cases: List<Pair<String, () -> EditorSession>> =
			listOf(
				"Reweighted" to {
					editing(document, chain, seam).also { session ->
						session.setActiveVertexGroup(chain.id, seamGroup)
						session.setVertexGroupWeight(0.25f)
						run(session, "vertexGroup.assign")
					}
				},
				"Joined" to {
					editing(document, chain, single).also { session ->
						session.setActiveVertexGroup(chain.id, otherGroup)
						session.setVertexGroupWeight(0.5f)
						run(session, "vertexGroup.assign")
					}
				},
				"RemovedFromGroup" to {
					editing(document, chain, seam).also { session ->
						session.setActiveVertexGroup(chain.id, seamGroup)
						run(session, "vertexGroup.removeFrom")
					}
				},
				"LeftToTheParent" to {
					editing(document, chain, single).also { session ->
						session.setActiveVertexGroup(chain.id, singleGroup)
						session.setAutoNormalize(false)
						session.setVertexGroupWeight(0.5f)
						run(session, "vertexGroup.assign")
					}
				},
			)
		val redrawsAMesh = setOf("Joined", "RemovedFromGroup")
		val failures = ArrayList<String>()

		for ((label, edit) in cases) {
			val session = edit()
			val model = exportedModelFor(document, session)
			val edited = model.drawables.first { drawable -> drawable.id == chain.id }

			assertTrue(assertNotNull(edited.skin) !== skin, "$label changed the chain's weights")
			assertEquals(emptyList(), edited.skinProblems(), label)

			val exported = renderCmo3Export(document, model, document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
			exportDirectory.mkdirs()
			File(exportDirectory, "${file.nameWithoutExtension}Weights${label}ExportTest.cmo3").writeBytes(exported.bytes)
			val reopened = loadCmo3(exported.bytes, "gate.cmo3")
			val difference = diffPuppetModels(asAFileGivesIt(reopened.puppet), asAFileGivesIt(model))

			// A vertex that joins or leaves a group is a vertex more or less in that group's mesh in the file, which the
			// export reports as it reports any mesh of the file it redrew.  A weight alone redraws none.
			val expectedNotices = if (label in redrawsAMesh) listOf<ExportNotice>(ExportNotice.WeldDivergence(listOf(chain.name))) else emptyList()

			if (exported.report.notices != expectedNotices) {
				failures.add("$label: the export reported ${exported.report.notices.take(3)}")
			}

			if (reopened.refusedChains.isNotEmpty()) {
				failures.add("$label: ${reopened.refusedChains.first().violations.take(3).map { violation -> violation.description }}")
			}

			if (!difference.isEmpty) {
				failures.add("$label: reopened, the file is not the session: drawables ${difference.drawables.take(4)}, deformers ${difference.deformers.take(4)}, parts ${difference.parts.take(4)}, glues ${difference.glues.take(4)}")
			}
		}

		assertEquals(emptyList(), failures, "what the weight commands did to a chain is not what the file holds")
	}
}