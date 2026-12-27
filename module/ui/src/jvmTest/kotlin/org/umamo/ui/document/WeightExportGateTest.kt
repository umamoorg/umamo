package org.umamo.ui.document

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.keyform.addBoneAngleParameters
import org.umamo.edit.keyform.angleParameterBones
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.operationKind
import org.umamo.edit.structure.boneCreationParameters
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.addVertexGroup
import org.umamo.edit.weight.weightEditDrawableId
import org.umamo.edit.weight.weightToolParameters
import org.umamo.edit.weight.weightsAt
import org.umamo.format.FileKind
import org.umamo.format.art.LayerBounds
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.art.BirthMeshMode
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.mesh.ArtMeshPreset
import org.umamo.interop.diffPuppetModels
import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.boneId
import org.umamo.runtime.model.skinProblems
import org.umamo.testkit.requireSample
import org.umamo.ui.transform.boneRestOf
import org.umamo.ui.transform.bonesOf
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.commitBoneRestEdit
import org.umamo.ui.transform.createBoneAdjustable
import org.umamo.ui.transform.exportWeightLossOf
import org.umamo.ui.transform.nearestBones
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.structureCommands
import org.umamo.ui.workspace.commands.vertexGroupCommands
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** How far a vertex of a reopened CMO3 may be drawn from where the session draws it, in pixels: what adding a keyed offset to its base rounds by. */
private const val REOPENED_SLACK = 0.001f

/** How far a vertex of a reopened MOC3 may be drawn from where the session draws it, in pixels: the bake rounds each piece in its own deformer's space. */
private const val BAKE_SLACK = 0.05f

/**
 * The weight commands through a real file and back.  A skinning chain's weights are edited by the commands a rigger
 * runs, the puppet is exported as a CMO3 onto the file it came from, and the file reopens merged and equal to what the
 * session held: the weight a vertex was assigned, a vertex that joined a group resting where the session put it, a
 * vertex taken out of a group, a vertex's weight left with the chain's parent, and a whole chain a weight tool went
 * over.  A vertex under three deformers is reported and Limit Total clears the report.  A skin made over fresh art, by
 * hand or by a bind, exports to a CMO3 and to a MOC3, and so does a bind in the project itself: of all of its plain art,
 * and of a chain it came with.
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
		session.selectVertices(drawable.id, setOf(vertexIndex))

		return session
	}

	/**
	 * Puts the session in Edit mode over a mesh with the given vertices selected.
	 *
	 * @param DrawableId drawableId The mesh to edit.
	 * @param Set<Int>   vertices   The vertices to select.
	 */
	private fun EditorSession.selectVertices(drawableId: DrawableId, vertices: Set<Int>) {
		val target = SelectionTarget.Drawable(drawableId)
		val owner = ElementOwner.Drawable(drawableId)
		setMode(EditorMode.Object)
		setSelection(Selection(setOf(target), target))
		setMode(EditorMode.Edit)
		setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
		assertEquals(drawableId, weightEditDrawableId(), "the session edits the mesh")
	}

	/**
	 * Runs one of the vertex group or structure commands on a session, as the palette would.
	 *
	 * @param EditorSession session   The session.
	 * @param String        commandId The command.
	 */
	private fun run(session: EditorSession, commandId: String) {
		val routing = CommandRouting { HoveredSurface("viewport-1", SpaceKind.Viewport2D) }
		val command = (vertexGroupCommands(session, routing) + structureCommands(session, routing)).first { candidate -> candidate.id == commandId }

		assertTrue(command.isAvailable(), "$commandId applies")
		command.handler.run(null)
	}

	/**
	 * Runs a weight tool over every group of the selected drawable, with the given settings.
	 *
	 * @param EditorSession session   The session, in Object mode.
	 * @param String        commandId The tool's command.
	 * @param WeightTool    tool      The tool with its settings.
	 */
	private fun runTool(session: EditorSession, commandId: String, tool: WeightTool) {
		session.keepAdjustedRows(tool.operationKind, weightToolParameters(tool, WeightSubset.AllGroups))
		run(session, commandId)
	}

	/**
	 * Gives the selected vertices a weight in a group, as Assign does.
	 *
	 * @param EditorSession session    The session, in Edit mode.
	 * @param DrawableId    drawableId The mesh.
	 * @param DeformerId    deformerId The group's deformer.
	 * @param Float         weight     The weight.
	 */
	private fun assign(session: EditorSession, drawableId: DrawableId, deformerId: DeformerId, weight: Float) {
		session.setActiveVertexGroup(drawableId, VertexGroupRef.OfDeformer(deformerId))
		session.setVertexGroupWeight(weight)
		run(session, "vertexGroup.assign")
	}

	/**
	 * A puppet without the groups no vertex is in.  A file holds a group as the mesh of the group's vertices, so it holds
	 * nothing of one that has none.
	 *
	 * @param PuppetModel puppet The puppet.
	 * @return PuppetModel The puppet with the groups a file can hold.
	 */
	private fun withoutEmptyGroups(puppet: PuppetModel): PuppetModel =
		puppet.copy(
			drawables =
				puppet.drawables.map { drawable ->
					drawable.copy(skin = drawable.skin?.let { skin -> SkinBinding(skin.influences.filter { influence -> influence.memberCount > 0 }) })
				},
		)

	/**
	 * A puppet without the members a group holds at weight 0.  A file draws a triangle from one group's mesh, so a corner
	 * with room for another group is put in one at weight 0 where the three have none in common (docs/format/CMO3.md §6,
	 * "Skins: The Lowering").  Nothing moves by it, and it reads back as such a member.  A vertex two other groups carry
	 * is let go by a group that holds it at weight 0.
	 *
	 * @param PuppetModel puppet The puppet.
	 * @return PuppetModel The puppet with the members that carry weight.
	 */
	private fun withoutWeightlessMembers(puppet: PuppetModel): PuppetModel {
		/**
		 * The members of a group that carry weight.
		 *
		 * @param SkinInfluence influence The group.
		 * @return SkinInfluence The group with them alone.
		 */
		fun carrying(influence: SkinInfluence): SkinInfluence {
			val members = influence.weights.indices.filter { memberIndex -> influence.weights[memberIndex] > 0f }
			val pointsOf = { points: FloatArray -> FloatArray(members.size * 2) { componentIndex -> points[members[componentIndex / 2] * 2 + componentIndex % 2] } }

			return influence.copy(
				vertices = IntArray(members.size) { index -> influence.vertices[members[index]] },
				weights = FloatArray(members.size) { index -> influence.weights[members[index]] },
				restPositions = pointsOf(influence.restPositions),
				offsetGrid = influence.offsetGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(pointsOf(cell.form.positionDeltas))) }) },
			)
		}

		return puppet.copy(drawables = puppet.drawables.map { drawable -> drawable.copy(skin = drawable.skin?.let { skin -> SkinBinding(skin.influences.map(::carrying)) }) })
	}

	/**
	 * A puppet over the art of a file it was written to on a fresh graph, where each piece of art has an id of the
	 * file's own.
	 *
	 * @param PuppetModel puppet   The puppet.
	 * @param PuppetModel reopened The file's.
	 * @return PuppetModel The puppet with the file's atlas, each drawable on the tile the file has it on.
	 */
	private fun overTheArtOf(puppet: PuppetModel, reopened: PuppetModel): PuppetModel {
		val tileOf = reopened.drawables.associate { drawable -> drawable.id to drawable.atlasTileId }

		return puppet.copy(atlas = reopened.atlas, sources = reopened.sources, drawables = puppet.drawables.map { drawable -> drawable.copy(atlasTileId = tileOf[drawable.id]) })
	}

	/**
	 * Exports a session to a CMO3, keeps the file, and says how it differs from the session once opened again.
	 *
	 * @param PuppetDocument document     The document the session is on.
	 * @param EditorSession  session      The session.
	 * @param String         name         The kept file's name, without the ending every kept export takes.
	 * @param Boolean        weightedAnew Whether the weights are the session's own and not the file's worked over, so that the
	 *   file puts corners of its triangles in groups at weight 0 as it needs them.
	 * @param Boolean        asDrawn      Whether the groups are held to what they draw alone ([asItsGroupsDraw]), and not to how
	 *   they are listed and stored.
	 * @return List<String> What is not as the session has it, empty when the file is the session.
	 */
	private fun faultsOfCmo3Export(document: PuppetDocument, session: EditorSession, name: String, weightedAnew: Boolean = document !is Cmo3Document, asDrawn: Boolean = false): List<String> {
		val model = exportedModelFor(document, session)
		assertSame(session.model.value, model, "$name: what is exported is the session")
		val exported = renderCmo3Export(document, model, document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)
		exportDirectory.mkdirs()
		File(exportDirectory, "${name}ExportTest.cmo3").writeBytes(exported.bytes)
		val reopened = loadCmo3(exported.bytes, "gate.cmo3")
		val expected = if (document is Cmo3Document) model else overTheArtOf(model, reopened.puppet)
		// Onto the file a chain came from its meshes are the file's own, so there every member is compared.
		val read = if (weightedAnew) withoutWeightlessMembers(reopened.puppet) else reopened.puppet
		val held = { puppet: PuppetModel -> asAFileGivesIt(if (asDrawn) asItsGroupsDraw(puppet) else puppet) }
		val difference = diffPuppetModels(held(read), held(withoutEmptyGroups(expected)))

		return buildList {
			// A vertex that joins or leaves a group is a vertex more or less in that group's mesh in the file.  The
			// export draws that mesh anew and reports nothing: the chain's own mesh is as the file has it.
			if (exported.report.notices.isNotEmpty()) {
				add("$name: the export reported ${exported.report.notices.take(3)}")
			}

			if (reopened.refusedChains.isNotEmpty()) {
				add("$name: ${reopened.refusedChains.first().violations.take(3).map { violation -> violation.description }}")
			}

			for (pose in posesOf(model)) {
				val inSession = CpuDeformationEvaluator().evaluate(model, pose).worldPositions
				val drawn = CpuDeformationEvaluator().evaluate(reopened.puppet, pose).worldPositions
				val stray = inSession.entries.maxOf { (drawableId, places) -> drawn[drawableId]?.takeIf { positions -> positions.size == places.size }?.let { positions -> places.indices.maxOf { index -> abs(places[index] - positions[index]) } } ?: Float.POSITIVE_INFINITY }

				if (stray > REOPENED_SLACK) {
					add("$name: at $pose the file is drawn $stray px off")
				}
			}

			if (!difference.isEmpty) {
				add("$name: reopened, the file is not the session: drawables ${difference.drawables.take(4)}, deformers ${difference.deformers.take(4)}, parts ${difference.parts.take(4)}, glues ${difference.glues.take(4)}, parameters ${difference.parameters.take(4)}, art ${difference.atlasTiles.take(4)}, document ${difference.document}")
			}
		}
	}

	/**
	 * A puppet with only what its groups draw: the members that carry weight, by group id, and the keyed offsets of the
	 * groups some key moves.  A file lists a drawable's groups root first and says nothing of two that neither is above the
	 * other, and it keys each group's mesh on every parameter the drawable is keyed on, one that only fades it too.
	 *
	 * @param PuppetModel puppet The puppet.
	 * @return PuppetModel The puppet.
	 */
	private fun asItsGroupsDraw(puppet: PuppetModel): PuppetModel =
		withoutEmptyGroups(withoutWeightlessMembers(puppet)).let { carrying ->
			carrying.copy(
				drawables =
					carrying.drawables.map { drawable ->
						val influences = drawable.skin?.influences?.sortedBy { influence -> influence.deformerId.raw }

						drawable.copy(skin = influences?.map { influence -> influence.copy(offsetGrid = influence.offsetGrid?.takeUnless { grid -> grid.cells.all { cell -> cell.form.positionDeltas.all { delta -> delta == 0f } } }) }?.let(::SkinBinding))
					},
			)
		}

	/**
	 * The poses a file is held to its session at: the default, and every parameter a share of the way through its range.
	 *
	 * @param PuppetModel puppet The puppet.
	 * @return List<Map<ParameterId, Float>> The poses.
	 */
	private fun posesOf(puppet: PuppetModel): List<Map<ParameterId, Float>> =
		listOf(emptyMap<ParameterId, Float>()) + listOf(0f, 0.3f, 0.7f, 1f).map { share -> puppet.parameters.associate { parameter -> parameter.id to parameter.min + (parameter.max - parameter.min) * share } }

	/**
	 * What an export's report says of weights it had to give up.
	 *
	 * @param List<ExportNotice> notices The report's notices.
	 * @return List<ExportNotice> The notices about reduced weights.
	 */
	private fun reducedWeightsIn(notices: List<ExportNotice>): List<ExportNotice> = notices.filter { notice -> notice is ExportNotice.UnsupportedChange && notice.reason is ExportNoticeReason.SkinWeightsReduced }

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
		val seamGroup = groupsOf[seam].first().deformerId
		val single = assertNotNull((0 until vertexCount).firstOrNull { vertexIndex -> groupsOf[vertexIndex].size == 1 }, "no vertex one group holds alone in $shape")
		val singleGroup = groupsOf[single].single().deformerId
		val otherGroup = skin.influences.first { influence -> influence.deformerId != singleGroup }.deformerId
		val cases: List<Pair<String, () -> EditorSession>> =
			listOf(
				"Reweighted" to { editing(document, chain, seam).also { session -> assign(session, chain.id, seamGroup, 0.25f) } },
				"Joined" to { editing(document, chain, single).also { session -> assign(session, chain.id, otherGroup, 0.5f) } },
				"RemovedFromGroup" to {
					editing(document, chain, seam).also { session ->
						session.setActiveVertexGroup(chain.id, VertexGroupRef.OfDeformer(seamGroup))
						run(session, "vertexGroup.removeFrom")
					}
				},
				"LeftToTheParent" to {
					editing(document, chain, single).also { session ->
						session.setAutoNormalize(false)
						assign(session, chain.id, singleGroup, 0.5f)
					}
				},
			)
		val failures = ArrayList<String>()

		for ((label, edit) in cases) {
			val session = edit()
			val edited = session.model.value.drawables.first { drawable -> drawable.id == chain.id }

			assertTrue(assertNotNull(edited.skin) !== skin, "$label changed the chain's weights")
			assertEquals(emptyList(), edited.skinProblems(), label)
			failures.addAll(faultsOfCmo3Export(document, session, "${file.nameWithoutExtension}Weights$label"))
		}

		assertEquals(emptyList(), failures, "what the weight commands did to a chain is not what the file holds")
	}

	/**
	 * Weight tools over every group of every chain, in Object mode.  Smooth spreads a group past its edge, and Levels
	 * leaves the parent some of a vertex two groups share, so each is followed by Limit Total, as a rigger exporting to
	 * Cubism runs it.  At five passes of Smooth one of the sample's groups ends on as many vertices as it began with and
	 * not the same ones, and Clean takes the last vertex out of that one.
	 */
	@Test
	fun aChainTheWeightToolsWentOverExportsAndReopensAsTheSessionLeftIt() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val cases: List<Pair<String, (EditorSession) -> Unit>> =
			listOf(
				"Smoothed" to { session ->
					runTool(session, "weights.smooth", WeightTool.Smooth(iterations = 5))
					run(session, "weights.limitTotal")
				},
				"Automatic" to { session -> run(session, "weights.automatic") },
				"Ungrouped" to { session -> run(session, "vertexGroup.removeAll") },
				"Quantized" to { session -> runTool(session, "weights.quantize", WeightTool.Quantize(steps = 10)) },
				"Cleaned" to { session -> runTool(session, "weights.clean", WeightTool.Clean(limit = 0.1f)) },
				"Leveled" to { session ->
					runTool(session, "weights.levels", WeightTool.Levels(offset = -0.05f))
					run(session, "weights.limitTotal")
				},
			)
		val chains = skinnedOf(document.puppet)
		val targets = chains.mapTo(LinkedHashSet<SelectionTarget>()) { chain -> SelectionTarget.Drawable(chain.id) }
		val failures = ArrayList<String>()

		for ((label, edit) in cases) {
			val session = EditorSession(document.puppet, document.liveParams.values)
			session.setSelection(Selection(targets, targets.first()))
			edit(session)

			for (chain in chains) {
				val edited = session.model.value.drawables.first { drawable -> drawable.id == chain.id }

				assertTrue(edited.skin !== chain.skin, "$label changed ${chain.id.raw}'s weights")
				assertEquals(emptyList(), edited.skinProblems(), "$label, ${chain.id.raw}")
			}

			failures.addAll(faultsOfCmo3Export(document, session, "${file.nameWithoutExtension}Weights$label", weightedAnew = label == "Automatic"))
		}

		assertEquals(emptyList(), failures, "what a weight tool did to a chain is not what the file holds")
	}

	/**
	 * A file welds a vertex between two meshes at most.  A vertex put in a third group is reported by both exports, by
	 * the drawable's name, and Limit Total leaves nothing to report.
	 */
	@Test
	fun aVertexUnderThreeDeformersIsReportedUntilLimitTotalClearsIt() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val chain = skinnedOf(document.puppet).first()
		val skin = assertNotNull(chain.skin)
		val weightedTo = { vertexIndex: Int -> skin.weightsAt(vertexIndex).filter { entry -> entry.weight > 0f }.map { entry -> entry.deformerId } }
		val seam = (0 until assertNotNull(chain.mesh).vertexCount).first { vertexIndex -> weightedTo(vertexIndex).size == 2 }
		val third = skin.influences.first { influence -> influence.deformerId !in weightedTo(seam) }.deformerId
		val session = editing(document, chain, seam)
		val reduced = listOf<ExportNotice>(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinWeightsReduced(listOf(chain.name))))
		val cmo3Notices = { renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0).report.notices }
		val moc3Notices = { reducedWeightsIn(prepareMoc3Export(document, exportedModelFor(document, session), document.textures, "gate", moc3ExportDialogDefaults()).report.notices) }

		// Asked for a target with the limit, since the export has it whatever the file's own target is.
		val lossInEditor = { exportWeightLossOf(session.model.value.copy(runtimeTarget = RuntimeTarget.Cubism53), session.model.value.drawables.first { drawable -> drawable.id == chain.id }) }

		assertEquals(emptyList(), moc3Notices(), "as read, the chain has nothing to give up")
		assertNull(lossInEditor(), "and the editor marks nothing")
		assign(session, chain.id, third, 0.4f)
		assertTrue(seam in assertNotNull(lossInEditor()).vertices, "the editor marks the vertex")
		assertEquals(3, session.model.value.drawables.first { drawable -> drawable.id == chain.id }.skin?.weightsAt(seam)?.count { entry -> entry.weight > 0f }, "the vertex is under three deformers")
		assertEquals(reduced, cmo3Notices(), "the CMO3 export says so")
		assertEquals(reduced, moc3Notices(), "and so does the MOC3 export")

		run(session, "weights.limitTotal")
		assertEquals(emptyList(), moc3Notices(), "limited, the MOC3 export has nothing to give up")
		assertNull(lossInEditor(), "nor has the editor anything to mark")
		assertEquals(emptyList(), faultsOfCmo3Export(document, session, "${file.nameWithoutExtension}WeightsLimited"), "and the CMO3 is the session")
	}

	/**
	 * A file draws a triangle from one mesh.  Three corners each under two deformers with none in common are reported by
	 * both exports, and Limit Total leaves nothing to report.
	 */
	@Test
	fun aTriangleWithNoDeformerInCommonIsReportedUntilLimitTotalClearsIt() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val chain = skinnedOf(document.puppet).first { drawable -> assertNotNull(drawable.skin).influences.size >= 3 }
		val (first, second, third) = assertNotNull(chain.skin).influences.map { influence -> influence.deformerId }
		val corners = assertNotNull(chain.mesh).indices.take(3)
		val session = editing(document, chain, corners.first())

		// Each corner is given one group whole and then shares it with the next, so no group has all three.
		for ((vertexIndex, groups) in corners.zip(listOf(first to second, second to third, third to first))) {
			session.selectVertices(chain.id, setOf(vertexIndex))
			assign(session, chain.id, groups.first, 1f)
			assign(session, chain.id, groups.second, 0.4f)
		}

		val reduced = listOf<ExportNotice>(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinWeightsReduced(listOf(chain.name))))
		val cmo3Notices = { reducedWeightsIn(renderCmo3Export(document, exportedModelFor(document, session), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0).report.notices) }
		val moc3Notices = { reducedWeightsIn(prepareMoc3Export(document, exportedModelFor(document, session), document.textures, "gate", moc3ExportDialogDefaults()).report.notices) }

		// Asked for a target with the limit, since the export has it whatever the file's own target is.
		val lossInEditor = { exportWeightLossOf(session.model.value.copy(runtimeTarget = RuntimeTarget.Cubism53), session.model.value.drawables.first { drawable -> drawable.id == chain.id }) }

		assertEquals(reduced, cmo3Notices(), "the CMO3 export says so")
		assertEquals(reduced, moc3Notices(), "and so does the MOC3 export")
		assertTrue(0 in assertNotNull(lossInEditor()).triangles, "and the editor marks the triangle")

		session.setMode(EditorMode.Object)
		run(session, "weights.limitTotal")

		assertEquals(emptyList(), session.model.value.drawables.first { drawable -> drawable.id == chain.id }.skinProblems())
		assertEquals(emptyList(), moc3Notices(), "limited, the MOC3 export has nothing to give up")
		assertNull(lossInEditor(), "nor has the editor anything to mark")
		assertEquals(emptyList(), faultsOfCmo3Export(document, session, "${file.nameWithoutExtension}WeightsShared"), "and the CMO3 is the session")
	}

	/**
	 * Where a drawable's vertices are drawn.
	 *
	 * @param PuppetModel puppet     The puppet.
	 * @param Map         pose       The parameter values.
	 * @param DrawableId  drawableId The drawable.
	 * @return FloatArray The vertices' places, x then y.
	 */
	private fun drawnAt(puppet: PuppetModel, pose: Map<ParameterId, Float>, drawableId: DrawableId): FloatArray = assertNotNull(CpuDeformationEvaluator().evaluate(puppet, pose).worldPositions[drawableId], "${drawableId.raw} is drawn")

	/**
	 * How far a reopened mesh is drawn from the session's, each of its vertices held against the one of the session's it
	 * rests on.
	 *
	 * @param FloatArray restHeld Where the session's vertices rest.
	 * @param FloatArray held     Where they are drawn.
	 * @param FloatArray restRead Where the file's vertices rest.
	 * @param FloatArray read     Where they are drawn.
	 * @return Float The farthest a vertex is off, in pixels.
	 */
	private fun strayBetween(restHeld: FloatArray, held: FloatArray, restRead: FloatArray, read: FloatArray): Float =
		(0 until restRead.size / 2).maxOf { vertexIndex ->
			val matching = (0 until restHeld.size / 2).minBy { candidate -> hypot(restHeld[candidate * 2] - restRead[vertexIndex * 2], restHeld[candidate * 2 + 1] - restRead[vertexIndex * 2 + 1]) }

			hypot(held[matching * 2] - read[vertexIndex * 2], held[matching * 2 + 1] - read[vertexIndex * 2 + 1])
		}

	/**
	 * Bakes a session to a MOC3, keeps the files, and opens them again, holding the bake to giving no weight up, to
	 * every chain in it merging, and to its report naming every drawable that opens as several, and no other.
	 *
	 * @param PuppetDocument document The document the session is on.
	 * @param EditorSession  session  The session.
	 * @param String         name     The kept folder's name, without the ending every kept bake takes.
	 * @return PuppetModel The bake, opened.
	 */
	private fun reopenedBakeOf(document: PuppetDocument, session: EditorSession, name: String): PuppetModel {
		val model = session.model.value
		assertSame(model, exportedModelFor(document, session), "$name: what is baked is the session")
		val bundle = prepareMoc3Export(document, model, document.textures, "gate", moc3ExportDialogDefaults())
		val bakeDirectory = File(exportDirectory, "${name}Bake").also { directory -> directory.mkdirs() }

		for (written in bundle.files) {
			File(bakeDirectory, written.name).also { file -> file.parentFile.mkdirs() }.writeBytes(written.bytes)
		}

		val reloaded = loadMoc3Family(bundle)

		assertEquals(emptyList(), reducedWeightsIn(bundle.report.notices), "$name: the bake gives no weight up")
		assertEquals(emptyList(), reloaded.refusedChains.map { chain -> chain.violations.map { violation -> violation.description } }, "$name: the bake's chains merge")

		val heldIds = model.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		// A piece past the first is named after the drawable, with its segment's place in brackets.
		val openedAsSeveral = model.drawables.filter { held -> reloaded.puppet.drawables.count { read -> read.id == held.id || (read.id !in heldIds && read.name.substringBefore('[') == held.name) } > 1 }
		val reported = bundle.report.notices.mapNotNull { notice -> (notice as? ExportNotice.UnsupportedChange)?.reason as? ExportNoticeReason.SkinReopensInPieces }.flatMap { reason -> reason.drawableNames }
		assertEquals(openedAsSeveral.map { held -> held.name }, reported, "$name: the report names the drawables that open in pieces")

		return reloaded.puppet
	}

	/**
	 * A tail drawn as one tall strip and rigged from nothing: a trunk bone at its foot that the art hangs from, two
	 * bones above it extruded one from the other, and an angle parameter on each.
	 *
	 * @property ArtDocument   document The document, as the art was imported.
	 * @property EditorSession session  The session on it, in Object mode.
	 * @property DrawableId    artId    The strip.
	 * @property DeformerId    trunkId  The bone the strip hangs from.
	 * @property DeformerId    middleId The bone above it.
	 * @property DeformerId    tipId    The bone above that.
	 */
	private class RiggedTail(val document: ArtDocument, val session: EditorSession, val artId: DrawableId, val trunkId: DeformerId, val middleId: DeformerId, val tipId: DeformerId)

	/**
	 * Imports the tail and rigs it.
	 *
	 * @param ParameterId? wave A parameter to key a wave of the art on before any bone is made, or null for art with no keys.
	 * @return RiggedTail The tail.
	 */
	private fun riggedTail(wave: ParameterId? = null): RiggedTail {
		val strip = InMemoryLayer("lyid:1", "Tail", 0, LayerBounds(100, 60, 40, 480), solidRaster(40, 480, 120))
		val options = SourceArtImportOptions(birthMesh = BirthMeshMode.Automatic(ArtMeshPreset.Standard.settings))
		val document = assertIs<ArtDocument>(assertIs<DocumentLoad.Loaded>(buildArtDocument(InMemoryArt(listOf(strip), widthPx = 240, heightPx = 640), FileKind.Psd, "tail.psd", "/art/tail.psd", options)).document)
		val session = EditorSession(document.puppet, document.liveParams.values)

		if (wave != null) {
			session.mutate(ParameterChange.SetValue(listOf(wave))) { puppet -> puppet.withAWave(wave) }
		}

		val artId = session.model.value.drawables.single().id
		val artTarget = SelectionTarget.Drawable(artId)

		// The trunk, made over the art with its head at the strip's foot, so the art goes under it.
		session.setSelection(Selection(setOf(artTarget), artTarget))
		session.keepAdjustedRows(AdjustableOperationKind.AddBone, boneCreationParameters(BoneBirth(BoneHeadAt.Cursor, createParameter = true)))
		session.setCursor2d(120f, -540f)
		session.createBoneAdjustable(null)
		val trunkId = assertIs<SelectionTarget.Deformer>(session.selection.value.active, "the new bone is selected").id
		assertEquals(trunkId, session.model.value.drawables.single().parentDeformerId, "the art hangs from the trunk")

		// The two bones above it, each pulled out of the tail below.
		session.setMode(EditorMode.Edit)
		session.commitBoneRestEdit(boneRestOf(session.model.value, mapOf(trunkId to floatArrayOf(120f, -540f, 120f, -400f))), ElementEditKind.Grab)
		val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(trunkId) to setOf<MeshElement>(tail)), activeElement = ActiveMeshElement(ElementOwner.Bone(trunkId), tail)))
		val upperBones =
			listOf(-400f to -240f, -240f to -80f).map { (headZ, tailZ) ->
				assertTrue(session.extrudeBones("gate"), "the selected tail extrudes")
				val bornId = assertNotNull(session.meshSelection.value.activeOwner?.boneId, "the new bone is the session's active one")
				assertTrue(session.commitBoneRestEdit(boneRestOf(session.model.value, mapOf(bornId to floatArrayOf(120f, headZ, 120f, tailZ))), ElementEditKind.Grab), "the pull lands")
				session.clearMeshOperator()
				bornId
			}
		val (middleId, tipId) = upperBones
		session.setMode(EditorMode.Object)
		session.setSelection(Selection(upperBones.mapTo(LinkedHashSet<SelectionTarget>()) { boneId -> SelectionTarget.Deformer(boneId) }, SelectionTarget.Deformer(tipId)))
		assertEquals(2, session.addBoneAngleParameters(session.angleParameterBones()).size, "each upper bone takes an angle parameter")

		return RiggedTail(document, session, artId, trunkId, middleId, tipId)
	}

	/**
	 * Bakes the tail to a MOC3, keeps the files, and holds what the bake draws against the session: at rest, with every
	 * parameter at either end alone, and with all of them on at once.
	 *
	 * @param RiggedTail tail  The tail, with its skin.
	 * @param String     name  The kept folder's name, without the ending every kept bake takes.
	 * @param Float      moves How far each of those poses must move some vertex, so that it shows something.
	 */
	private fun assertTheBakeDrawsTheTail(tail: RiggedTail, name: String, moves: Float) {
		val model = tail.session.model.value
		val reopened = reopenedBakeOf(tail.document, tail.session, name)
		val swings =
			buildList<Map<ParameterId, Float>> {
				model.parameters.forEach { parameter -> addAll(listOf(mapOf(parameter.id to parameter.min), mapOf(parameter.id to parameter.max))) }
				add(model.parameters.associate { parameter -> parameter.id to parameter.max * 0.6f })
			}

		assertEquals(listOf(tail.artId), skinnedOf(reopened).map { drawable -> drawable.id }, name)

		val rest = drawnAt(model, emptyMap(), tail.artId)
		val restRead = drawnAt(reopened, emptyMap(), tail.artId)

		for (pose in listOf(emptyMap<ParameterId, Float>()) + swings) {
			val stray = strayBetween(rest, drawnAt(model, pose, tail.artId), restRead, drawnAt(reopened, pose, tail.artId))

			assertTrue(stray <= BAKE_SLACK, "$name: the bake draws the tail where the session does at $pose, off by $stray px")
		}

		for (pose in swings) {
			val swung = drawnAt(model, pose, tail.artId)

			assertTrue((0 until rest.size / 2).maxOf { vertexIndex -> hypot(swung[vertexIndex * 2] - rest[vertexIndex * 2], swung[vertexIndex * 2 + 1] - rest[vertexIndex * 2 + 1]) } > moves, "$name: and $pose moves it")
		}
	}

	/**
	 * The tail weighted to its upper two bones by hand.  The foot of the strip is left with the trunk, so the skin has a
	 * parent's share.
	 *
	 * It goes to a CMO3 that reopens as the session has it, with nothing reported, and to a MOC3 that draws the tail
	 * where the session does with every bone swung.
	 */
	@Test
	fun aSkinMadeByHandOnFreshArtExportsToACmo3AndAMoc3() {
		val tail = riggedTail()
		val session = tail.session

		// Each upper bone takes the art beside it, then the edges between them are smoothed.
		val mesh = assertNotNull(session.model.value.drawables.single().mesh)
		val beside = { fromY: Float, toY: Float -> (0 until mesh.vertexCount).filterTo(LinkedHashSet()) { vertexIndex -> mesh.positions[vertexIndex * 2 + 1] in fromY..<toY } }

		for ((boneId, vertices) in listOf(tail.middleId to beside(240f, 400f), tail.tipId to beside(0f, 240f))) {
			assertTrue(session.addVertexGroup(tail.artId, boneId), "the bone becomes a group")
			session.selectVertices(tail.artId, vertices)
			assign(session, tail.artId, boneId, 1f)
		}

		session.setMode(EditorMode.Object)
		runTool(session, "weights.smooth", WeightTool.Smooth(iterations = 4))
		run(session, "weights.limitTotal")
		val made = session.model.value.drawables.single()
		val sharesOf = (0 until mesh.vertexCount).map { vertexIndex -> assertNotNull(made.skin).weightsAt(vertexIndex).filter { entry -> entry.weight > 0f } }

		assertEquals(emptyList(), made.skinProblems())
		assertTrue(sharesOf.any { shares -> shares.isEmpty() }, "the trunk carries the strip's foot alone")
		assertTrue(sharesOf.any { shares -> shares.size == 1 && shares.single().weight < 1f }, "and shares the vertices above it")
		assertTrue(sharesOf.any { shares -> shares.size == 2 }, "and the two bones share the ones between them")
		assertEquals(3, session.model.value.parameters.size, "each bone swings on a parameter of its own")
		assertEquals(emptyList(), faultsOfCmo3Export(tail.document, session, "HandMadeSkin"), "the CMO3 is the session")
		assertTheBakeDrawsTheTail(tail, "HandMadeSkin", moves = 100f)
	}

	/** Selects the tail's art and its three bones, as a bind takes them. */
	private fun RiggedTail.selectArtAndBones() {
		val targets = listOf(trunkId, middleId, tipId).mapTo(LinkedHashSet<SelectionTarget>()) { boneId -> SelectionTarget.Deformer(boneId) } + SelectionTarget.Drawable(artId)
		session.setSelection(Selection(targets, targets.last()))
	}

	/**
	 * The tail bound to its three bones from the selection alone, by heat and by envelope, with a wave of its own keyed on
	 * the art before there is a bone.  Nothing moves at rest, the wave plays as it did, and with no other tool run the
	 * CMO3 reopens as the session has it with nothing reported and the MOC3 draws the tail where the session does.
	 */
	@Test
	fun aBindOnFreshArtExportsToACmo3AndAMoc3() {
		val wave = ParameterId("ParamWave")

		for ((commandId, name) in listOf("object.bindAutomatic" to "BoundAutomatic", "object.bindEnvelope" to "BoundEnvelope")) {
			val tail = riggedTail(wave)
			val session = tail.session
			val unbound = session.model.value
			tail.selectArtAndBones()

			run(session, commandId)

			val bound = session.model.value
			val art = bound.drawables.single()
			val skin = assertNotNull(art.skin, name)
			val sharesOf = (0 until assertNotNull(art.mesh).vertexCount).map { vertexIndex -> skin.weightsAt(vertexIndex).filter { entry -> entry.weight > 0f } }

			assertNull(session.notice.value, "$name: all of it could be done")
			assertEquals(emptyList(), art.skinProblems(), name)
			assertEquals(setOf(tail.middleId, tail.tipId), skin.influences.filter { influence -> influence.memberCount > 0 }.map { influence -> influence.deformerId }.toSet(), "$name: the trunk is the art's parent, so its share is what the others leave")
			assertTrue(sharesOf.any { shares -> shares.isEmpty() }, "$name: which is all of the foot")
			assertTrue(sharesOf.any { shares -> shares.size == 2 }, "$name: and the upper bones share the vertices between them")

			for (pose in listOf(emptyMap(), mapOf(wave to -1f), mapOf(wave to 0.5f), mapOf(wave to 1f))) {
				val was = drawnAt(unbound, pose, tail.artId)
				val now = drawnAt(bound, pose, tail.artId)

				assertTrue(was.indices.all { componentIndex -> abs(was[componentIndex] - now[componentIndex]) < 0.01f }, "$name: the bind moves the art at $pose")
			}

			assertEquals(emptyList(), faultsOfCmo3Export(tail.document, session, name), "$name: the CMO3 is the session")
			assertTheBakeDrawsTheTail(tail, name, moves = 10f)
		}
	}

	/**
	 * Selects a drawable with the deformers to bind it to, and runs a bind.
	 *
	 * @param DrawableId       drawableId  The drawable.
	 * @param List<DeformerId> deformerIds The bones and warps.
	 * @param String           commandId   The bind.
	 */
	private fun EditorSession.bind(drawableId: DrawableId, deformerIds: List<DeformerId>, commandId: String = "object.bindAutomatic") {
		val targets = deformerIds.mapTo(LinkedHashSet<SelectionTarget>()) { deformerId -> SelectionTarget.Deformer(deformerId) } + SelectionTarget.Drawable(drawableId)
		setSelection(Selection(targets, targets.last()))
		run(this, commandId)
	}

	/**
	 * Bakes a project whose every drawable is skinned to a MOC3, keeps the files, and holds each drawable the bake draws to
	 * where the session draws it.  A bake leaves the hidden drawables out, the meshes its chains were cut from among them, so
	 * a mesh whose islands no glue joins comes back as a drawable per island: one under its id, the others named after it.
	 *
	 * @param PuppetDocument document The document the session is on.
	 * @param EditorSession  session  The session.
	 * @param String         name     The kept folder's name, without the ending every kept bake takes.
	 * @return PuppetModel The bake, opened.
	 */
	private fun assertTheBakeDrawsTheProject(document: PuppetDocument, session: EditorSession, name: String): PuppetModel {
		val model = session.model.value
		val reopened = reopenedBakeOf(document, session, name)
		val shown = model.drawables.filter { drawable -> drawable.isVisible }
		val ownerOf = reopened.drawables.associate { drawable -> drawable.id to (shown.firstOrNull { held -> held.id == drawable.id } ?: shown.single { held -> held.name == drawable.name.substringBefore('[') }).id }
		val evaluator = CpuDeformationEvaluator()
		val restHeld = evaluator.evaluate(model, emptyMap()).worldPositions
		val restRead = evaluator.evaluate(reopened, emptyMap()).worldPositions

		assertEquals(shown.map { drawable -> drawable.id }.toSet(), ownerOf.values.toSet(), "$name: every drawable the session shows is in the bake")
		assertEquals(shown.sumOf { drawable -> assertNotNull(drawable.mesh).vertexCount }, reopened.drawables.sumOf { drawable -> assertNotNull(drawable.mesh).vertexCount }, "$name: with every vertex of it, once")
		assertTrue(reopened.drawables.all { drawable -> drawable.skin != null }, "$name: and its weights")

		for (pose in posesOf(model)) {
			val held = evaluator.evaluate(model, pose).worldPositions
			val read = evaluator.evaluate(reopened, pose).worldPositions

			for ((drawableId, ownerId) in ownerOf) {
				val stray = strayBetween(restHeld.getValue(ownerId), held.getValue(ownerId), restRead.getValue(drawableId), read.getValue(drawableId))

				assertTrue(stray <= BAKE_SLACK, "$name: at $pose the bake draws ${drawableId.raw} $stray px from where the session does")
			}
		}

		return reopened
	}

	/**
	 * Every plain drawable of an imported project bound to the six bones nearest to it, a mesh of separate islands and
	 * the masks of other art among them.  Each becomes a chain in the project's own file, with nothing given up, and the
	 * bake draws each where the session does.
	 */
	@Test
	fun aBindOfAllTheArtOfAnImportedProjectExportsAndReopensAsTheSessionLeftIt() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val bones = bonesOf(document.puppet)
		val session = EditorSession(document.puppet, document.liveParams.values)
		val plain = document.puppet.drawables.filter { drawable -> drawable.skin == null && drawable.mesh != null && captureDrawableWorlds(document.puppet, emptyMap(), listOf(drawable.id)).isNotEmpty() }

		for (drawable in plain) {
			session.bind(drawable.id, nearestBones(document.puppet, drawable, bones, boneCount = 6))
		}

		assertTrue(plain.size > 100, "the sample is a whole rig: ${plain.size} plain drawables")
		assertEquals(document.puppet.drawables.size, skinnedOf(session.model.value).size, "all of it is bound")
		assertEquals(emptyList(), faultsOfCmo3Export(document, session, "${file.nameWithoutExtension}ProjectBound", weightedAnew = true, asDrawn = true))
		val baked = assertTheBakeDrawsTheProject(document, session, "${file.nameWithoutExtension}ProjectBound")
		assertTrue(baked.drawables.size > document.puppet.drawables.count { drawable -> drawable.isVisible }, "the sample has a mesh whose islands open as drawables of their own")
	}

	/** A chain the project came with, whose groups are warps, bound again to bones, and to its own warps by either method. */
	@Test
	fun aBindOfAnImportedChainExportsAndReopensAsTheSessionLeftIt() {
		val file = requireSample("cmo3.sample")
		val document = loadCmo3(file.readBytes(), file.name)
		val bones = bonesOf(document.puppet)
		val chains = skinnedOf(document.puppet)
		val groupsOf = { drawable: Drawable -> assertNotNull(drawable.skin).influences.map { influence -> influence.deformerId } }
		val cases: List<Triple<String, (Drawable) -> List<DeformerId>, String>> =
			listOf(
				Triple("BoundToBones", { chain -> nearestBones(document.puppet, chain, bones, boneCount = 3) }, "object.bindAutomatic"),
				Triple("BoundToItsWarps", groupsOf, "object.bindAutomatic"),
				Triple("BoundToItsWarpsByEnvelope", groupsOf, "object.bindEnvelope"),
			)
		val failures = ArrayList<String>()

		assertTrue(chains.flatMap(groupsOf).none { groupId -> groupId in bones }, "the sample's groups are warps")

		for ((label, deformersOf, commandId) in cases) {
			val session = EditorSession(document.puppet, document.liveParams.values)

			for (chain in chains) {
				session.bind(chain.id, deformersOf(chain), commandId)
				val bound = session.model.value.drawables.first { drawable -> drawable.id == chain.id }

				assertTrue(bound.skin !== chain.skin, "$label changed ${chain.id.raw}'s weights")
				assertEquals(emptyList(), bound.skinProblems(), "$label, ${chain.id.raw}")
				assertTrue(deformersOf(chain).any { deformerId -> assertNotNull(bound.skin).influences.any { influence -> influence.deformerId == deformerId && influence.memberCount > 0 } }, "$label: ${chain.id.raw} is weighted to what it was bound to")
			}

			failures.addAll(faultsOfCmo3Export(document, session, "${file.nameWithoutExtension}$label", weightedAnew = true, asDrawn = true))
		}

		assertEquals(emptyList(), failures)
	}

	/**
	 * The tail bound to its three bones, then taken off them all.  The art is the trunk's alone again, where it was and as
	 * it waved, and exports as a plain drawable does.
	 */
	@Test
	fun aBoundDrawableWithEveryGroupRemovedIsThePlainDrawableItWas() {
		val tail = riggedTail(ParameterId("ParamWave"))
		val session = tail.session
		val unbound = session.model.value.drawables.single()
		tail.selectArtAndBones()
		run(session, "object.bindAutomatic")
		assertNotNull(session.model.value.drawables.single().skin)

		run(session, "vertexGroup.removeAll")

		assertEquals(unbound, session.model.value.drawables.single())
		assertEquals(emptyList(), faultsOfCmo3Export(tail.document, session, "GroupsRemoved"))
	}

	/** The trunk is the art's parent and so has no group.  It takes part all the same, as it did when the art was bound to it. */
	@Test
	fun automaticWeightsOfABoundDrawableAreTheOnesABindByHeatGives() {
		val weightsAfter =
			listOf(listOf("object.bindAutomatic"), listOf("object.bindAutomatic", "weights.automatic"), listOf("object.bindEnvelope", "weights.automatic")).map { commandIds ->
				val tail = riggedTail()
				tail.selectArtAndBones()
				commandIds.forEach { commandId -> run(tail.session, commandId) }
				val art = tail.session.model.value.drawables.single()

				(0 until assertNotNull(art.mesh).vertexCount).map { vertexIndex -> assertNotNull(art.skin).weightsAt(vertexIndex).filter { entry -> entry.weight > 0f } }
			}
		val byHeat = weightsAfter.first()

		// A bound drawable is measured through its skin, which rounds where it is drawn, and its weights by as little.
		for (workedOutAgain in weightsAfter.drop(1)) {
			for ((expected, actual) in byHeat.zip(workedOutAgain)) {
				assertEquals(expected.map { entry -> entry.deformerId }, actual.map { entry -> entry.deformerId })
				expected.zip(actual).forEach { (one, other) -> assertEquals(one.weight, other.weight, 1e-5f) }
			}
		}
	}

	/**
	 * A puppet of one drawable with a sideways wave keyed on it: the art bends one way and the other, the more the higher
	 * up it is.
	 *
	 * @param ParameterId wave The parameter to key it on, which the puppet lacks.
	 * @return PuppetModel The puppet.
	 */
	private fun PuppetModel.withAWave(wave: ParameterId): PuppetModel {
		val positions = assertNotNull(drawables.single().mesh).positions
		val keys = floatArrayOf(-1f, 0f, 1f)
		val cells =
			keys.mapIndexed { keyIndex, key ->
				KeyformCell(intArrayOf(keyIndex), MeshDeltaForm(FloatArray(positions.size) { componentIndex -> if (componentIndex % 2 == 0) key * 30f * (1f - positions[componentIndex + 1] / 540f) else 0f }))
			}

		return copy(parameters = parameters + Parameter(wave, "Wave", -1f, 1f, 0f), drawables = drawables.map { drawable -> drawable.copy(geometryGrid = KeyformGrid(listOf(KeyformAxis(wave, keys)), cells)) })
	}
}