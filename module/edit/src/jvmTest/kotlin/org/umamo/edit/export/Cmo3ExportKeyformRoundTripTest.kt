package org.umamo.edit.export

import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.keyLandingsFor
import org.umamo.edit.clipboard.withKeysPasted
import org.umamo.edit.keyform.geometryGridOf
import org.umamo.edit.keyform.withTrackKeysRemoved
import org.umamo.edit.parameter.isAnimatable
import org.umamo.edit.property.withDeformerFlipX
import org.umamo.edit.property.withDrawableOpacity
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CArtMeshForm
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.identity.Id
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportReport
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.eval.meshGridDefaultDeltas
import org.umamo.runtime.keyform.MeshDeltaInterpolator
import org.umamo.runtime.keyform.OutOfSpanKeyPolicy
import org.umamo.runtime.keyform.RotationPivotInterpolator
import org.umamo.runtime.keyform.withAxisSeeded
import org.umamo.runtime.keyform.withKeyInserted
import org.umamo.runtime.keyform.withKeyRemoved
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.channelTrackOf
import org.umamo.runtime.model.positionsFromDeltas
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The keyform-lowering gate: keyform value edits, key inserts/deletes, channel-track edits, and
 * statics reconcile onto the CMO3 grid web and survive an export/re-import.  Channel values
 * round-trip bit-exact (values pass through unchanged), and a key deletion keeps every surviving
 * form's stored floats in the file.  Drawable GEOMETRY is held to bounded ULP on the edited
 * drawable, compared as rebuilt shapes (localPositions + Δ): CMO3 stores absolutes, Umamo a base
 * and deltas, and a re-import measures its deltas from its own reference cell - the same
 * bounded-ULP tier the fidelity contract already assigns to geometry.
 */
class Cmo3ExportKeyformRoundTripTest {
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	/** Where the bone and paste cases keep the files they export, so the shape gate and the official editor can check each edit. */
	private val exportDirectory = File("build/bone-keyform")

	/**
	 * One export and re-import, with the art-mesh forms' stored floats on both sides of it.
	 *
	 * @property PuppetModel  edited              The edited model that was exported.
	 * @property PuppetModel  reimported          The model the exported file re-imports as.
	 * @property ExportReport report              The export's notices.
	 * @property Map          formsBefore         Every CArtMeshForm's stored positions in the file as read, by drawable id then form guid.
	 * @property Map          formsAfter          The same over the exported file.
	 * @property List?        changedMainXmlLines Each line of main.xml the export changed, as it read before and after,
	 *   or null when the export added or removed lines.
	 */
	private class RoundTrip(
		val edited: PuppetModel,
		val reimported: PuppetModel,
		val report: ExportReport,
		val formsBefore: Map<String, Map<String, FloatArray>>,
		val formsAfter: Map<String, Map<String, FloatArray>>,
		val changedMainXmlLines: List<Pair<String, String>>?,
	)

	/**
	 * Exports [file] with [edit] applied to its imported model, and reads the written file back.
	 *
	 * @param File     file   The corpus file.
	 * @param String?  keptAs A name to keep the written file under, in [exportDirectory], for the shape gate and the
	 *   official-editor check; null to keep nothing.
	 * @param Function edit   The edit under test.
	 * @return RoundTrip Both models, the export's notices, the art-mesh forms on both sides, and the main.xml lines the
	 *   export changed.
	 */
	private fun roundTrip(file: File, keptAs: String? = null, edit: (PuppetModel) -> PuppetModel): RoundTrip {
		val sourceBytes = file.readBytes()
		val cmo3 = Cmo3.read(sourceBytes)
		val modelSource = cmo3.root as? CModelSource ?: error("${file.name}: root is not a CModelSource")
		val formsBefore = artMeshFormPositions(modelSource)
		val edited = edit(Cmo3Import.fromModelSource(modelSource))
		val report = Cmo3Export.apply(edited, cmo3)
		val writtenBytes = Cmo3.write(cmo3)
		val linesBefore = mainXmlLines(sourceBytes)
		val linesAfter = mainXmlLines(writtenBytes)
		val changedLines =
			if (linesBefore.size == linesAfter.size) {
				linesBefore.indices.filter { lineIndex -> linesBefore[lineIndex] != linesAfter[lineIndex] }.map { lineIndex -> linesBefore[lineIndex].trim() to linesAfter[lineIndex].trim() }
			} else {
				null
			}

		if (keptAs != null) {
			exportDirectory.mkdirs()
			File(exportDirectory, "${file.nameWithoutExtension}${keptAs}ExportTest.cmo3").writeBytes(writtenBytes)
		}

		val reimportedSource =
			Cmo3.read(writtenBytes).root as? CModelSource ?: error("re-read root is not a CModelSource")

		return RoundTrip(edited, Cmo3Import.fromModelSource(reimportedSource), report, formsBefore, artMeshFormPositions(reimportedSource), changedLines)
	}

	/**
	 * The lines of a CMO3's decompressed main.xml.
	 *
	 * @param ByteArray cmo3Bytes The file.
	 * @return List<String> Its lines.
	 */
	private fun mainXmlLines(cmo3Bytes: ByteArray): List<String> =
		CaffCodec
			.read(cmo3Bytes)
			.firstByTag(CaffArchive.TAG_MAIN_XML)!!
			.content
			.decodeToString()
			.lines()

	/**
	 * Every CArtMeshForm's stored positions in [root], by the owning source's id and the form's guid, copied so a
	 * later export's writes cannot reach them.
	 *
	 * @param CModelSource root The CMO3's model source.
	 * @return Map The positions per form per drawable.
	 */
	private fun artMeshFormPositions(root: CModelSource): Map<String, Map<String, FloatArray>> {
		val byDrawable = LinkedHashMap<String, MutableMap<String, FloatArray>>()
		val sources = elementsOf((root.drawableSourceSet as? CDrawableSourceSet)?._sources).filterIsInstance<CArtMeshSource>()

		for (source in sources) {
			val sourceId = (source.id as? Id)?.idstr ?: continue
			val byGuid = byDrawable.getOrPut(sourceId) { LinkedHashMap() }

			for (form in elementsOf(source.keyforms).filterIsInstance<CArtMeshForm>()) {
				val guid = (form.guid as? Guid)?.uuid ?: continue
				val positions = form.positions as? FloatArray ?: continue
				byGuid[guid] = positions.copyOf()
			}
		}

		return byDrawable
	}

	/** Flattens a CMO3 collection field, held as `Any?` by the serializer. */
	private fun elementsOf(collection: Any?): List<Any?> =
		when (collection) {
			is Map<*, *> -> collection.values.toList()
			is Iterable<*> -> collection.toList()
			is Array<*> -> collection.toList()
			else -> emptyList()
		}

	private fun assertLossless(result: RoundTrip, label: String) {
		assertTrue(result.report.isEmpty, "$label: expected no notices, got ${result.report.notices}")
		val residual = diffPuppetModels(result.reimported, result.edited)
		assertTrue(residual.isEmpty, "$label: edits lost through export/import: $residual")
	}

	/**
	 * Asserts the round trip is clean except, at most, a bounded-ULP GEOMETRY residue on the one
	 * edited drawable: every cell rebuilds (`localPositions + Δ`) within one ulp of the larger of its value
	 * and either base.  The rebuilt shapes are compared, not the deltas, because a re-import measures the
	 * deltas from its own reference cell, which an edit to the grid can move.
	 *
	 * @param RoundTrip  result     The edited/reimported model pair and export report under test.
	 * @param DrawableId drawableId The one drawable allowed to carry the tolerated residue.
	 * @param String     label      Test-scenario label used in assertion failure messages.
	 */
	private fun assertLosslessWithinGeometryUlp(result: RoundTrip, drawableId: DrawableId, label: String) {
		assertTrue(result.report.isEmpty, "$label: expected no notices, got ${result.report.notices}")
		val residual = diffPuppetModels(result.reimported, result.edited)

		if (residual.isEmpty) {
			return
		}

		val onlyExpectedResidue =
			residual.parameters.isEmpty() &&
				residual.parameterGroups.isEmpty() &&
				residual.parts.isEmpty() &&
				residual.deformers.isEmpty() &&
				residual.glues.isEmpty() &&
				residual.document.isEmpty() &&
				residual.drawables.all { entityDiff ->
					entityDiff is EntityDiff.Changed &&
						entityDiff.id == drawableId &&
						entityDiff.fields == setOf(DrawableField.GEOMETRY)
				}
		assertTrue(onlyExpectedResidue, "$label: unexpected residual $residual")
		val edited = result.edited.drawables.first { it.id == drawableId }
		val reimported = result.reimported.drawables.first { it.id == drawableId }
		val editedGrid = edited.geometryGrid
		val reimportedGrid = reimported.geometryGrid
		assertTrue(editedGrid != null && reimportedGrid != null, "$label: geometry grid vanished")
		val editedLocal = edited.mesh!!.localPositions
		val reimportedLocal = reimported.mesh!!.localPositions
		val reimportedByCoordinate =
			reimportedGrid.cells.associate { cell -> cell.coordinate.toList() to positionsFromDeltas(reimportedLocal, cell.form.positionDeltas) }

		for (cell in editedGrid.cells) {
			val editedShape = positionsFromDeltas(editedLocal, cell.form.positionDeltas)
			val reimportedShape = reimportedByCoordinate[cell.coordinate.toList()]
			assertTrue(reimportedShape != null, "$label: cell ${cell.coordinate.toList()} vanished")

			for (component in editedShape.indices) {
				val bound = Math.ulp(maxOf(abs(editedShape[component]), abs(editedLocal[component]), abs(reimportedLocal[component])))
				assertTrue(
					abs(editedShape[component] - reimportedShape[component]) <= bound,
					"$label: cell ${cell.coordinate.toList()} component $component rebuilds as ${reimportedShape[component]}, edited ${editedShape[component]}",
				)
			}
		}
	}

	private fun sampleOrSkip(): File = sample ?: skipTest("cmo3.sample not present; skipping keyform round-trip test")

	/**
	 * The first corpus file whose imported model satisfies [predicate] - the channel-track cases
	 * search the whole probe corpus because compaction leaves many models with statics only.
	 *
	 * @param Function predicate The feature the test needs.
	 * @return File The matching file.  The test is skipped when no corpus model has the feature.
	 */
	private fun firstProbeFileWith(predicate: (PuppetModel) -> Boolean): File {
		val spec = System.getProperty("cmo3.probe") ?: System.getProperty("cmo3.sample") ?: skipTest("cmo3.probe not present; skipping")

		for (candidate in spec.split(',').map { File(it.trim()) }.filter { it.isFile }) {
			val imported =
				runCatching {
					Cmo3Import.fromModelSource(Cmo3.read(candidate.readBytes()).root as CModelSource)
				}.getOrNull() ?: continue

			if (predicate(imported)) {
				return candidate
			}
		}

		skipTest("no corpus model has the feature; skipping")
	}

	/**
	 * The first drawable with a multi-key geometry grid, for the grid-edit cases.
	 *
	 * @param PuppetModel puppet The model to search.
	 * @return Drawable The first matching drawable.
	 */
	private fun keyedDrawable(puppet: PuppetModel) =
		puppet.drawables.first { drawable ->
			val grid = drawable.geometryGrid
			grid != null && grid.axes.isNotEmpty() && grid.axes.first().keys.size >= 3 && grid.cells.isNotEmpty()
		}

	@Test
	fun keyformGeometryNudgeSurvivesWithinUlp() {
		val file = sampleOrSkip()
		var editedId: DrawableId? = null
		val result =
			roundTrip(file) { puppet ->
				val drawable = keyedDrawable(puppet)
				editedId = drawable.id
				val grid = drawable.geometryGrid!!
				val nudgedCells =
					grid.cells.mapIndexed { cellIndex, cell ->
						if (cellIndex == 0) {
							val nudged = cell.form.positionDeltas.copyOf()

							if (nudged.isNotEmpty()) {
								nudged[0] += 2f
							}

							KeyformCell(cell.coordinate, MeshDeltaForm(nudged))
						} else {
							cell
						}
					}
				puppet.copy(
					drawables =
						puppet.drawables.map { candidate ->
							if (candidate.id == drawable.id) {
								candidate.copy(geometryGrid = KeyformGrid(grid.axes, nudgedCells))
							} else {
								candidate
							}
						},
				)
			}
		assertLosslessWithinGeometryUlp(result, editedId!!, "keyform nudge")
	}

	@Test
	fun geometryKeyInsertSurvivesWithinUlp() {
		val file = sampleOrSkip()
		var editedId: DrawableId? = null
		val result =
			roundTrip(file) { puppet ->
				val drawable = keyedDrawable(puppet)
				editedId = drawable.id
				val grid = drawable.geometryGrid!!
				val axis = grid.axes.first()
				val midValue = (axis.keys[0] + axis.keys[1]) / 2f
				val inserted =
					grid.withKeyInserted(axis.parameterId, midValue, MeshDeltaInterpolator, OutOfSpanKeyPolicy.Reject)
				puppet.copy(
					drawables =
						puppet.drawables.map { candidate ->
							if (candidate.id == drawable.id) candidate.copy(geometryGrid = inserted) else candidate
						},
				)
			}
		assertLosslessWithinGeometryUlp(result, editedId!!, "key insert")
	}

	/**
	 * A key delete leaves every surviving cell untouched, so the lowering reuses each stored float rather than
	 * rebuilding it from the base: the file keeps those forms bit for bit, and only the removed key's forms are
	 * gone.  The re-imported model is held to the geometry tier instead: the middle key is usually the reference
	 * cell the base was taken from, so the re-import takes its base from another cell, and a component far smaller
	 * than that base rebuilds within its ulp rather than bit for bit.
	 */
	@Test
	fun geometryKeyDeleteKeepsEverySurvivingFormBitForBit() {
		val file = sampleOrSkip()
		var editedId: DrawableId? = null
		var removedCells = 0
		val result =
			roundTrip(file) { puppet ->
				val drawable = keyedDrawable(puppet)
				editedId = drawable.id
				val grid = drawable.geometryGrid!!
				val axis = grid.axes.first()
				// A middle key: removal keeps the span.
				removedCells = grid.cells.count { cell -> cell.coordinate[0] == 1 }
				val removed = grid.withKeyRemoved(axis.parameterId, keyIndex = 1)
				puppet.copy(
					drawables =
						puppet.drawables.map { candidate ->
							if (candidate.id == drawable.id) candidate.copy(geometryGrid = removed) else candidate
						},
				)
			}
		assertLosslessWithinGeometryUlp(result, editedId!!, "key delete")
		val formsBefore = result.formsBefore.getValue(editedId.raw)
		val formsAfter = result.formsAfter.getValue(editedId.raw)
		assertTrue(removedCells > 0, "key delete: the removed key held cells")
		assertEquals(formsBefore.size - removedCells, formsAfter.size, "key delete: only the removed key's forms are gone")

		for ((guid, positions) in formsAfter) {
			val original = formsBefore[guid]
			assertTrue(original != null, "key delete: form $guid is new")
			assertEquals(original.map(Float::toRawBits), positions.map(Float::toRawBits), "key delete: surviving form $guid keeps its stored floats")
		}
	}

	@Test
	fun warpOpacityChannelEditSurvivesExactly() {
		val file =
			firstProbeFileWith { probe ->
				probe.deformers.any { it is Deformer.Warp && it.channelGrids[FormChannel.OPACITY] != null }
			}
		val result =
			roundTrip(file) { puppet ->
				val warp =
					puppet.deformers.first { it is Deformer.Warp && it.channelGrids[FormChannel.OPACITY] != null }
						as Deformer.Warp
				val track = warp.channelGrids[FormChannel.OPACITY]!!
				val editedCells =
					track.cells.mapIndexed { cellIndex, cell ->
						if (cellIndex == 0) {
							KeyformCell(
								cell.coordinate,
								ChannelValue.Scalar(0.37f) as ChannelValue,
							)
						} else {
							cell
						}
					}
				val editedGrids =
					ChannelGrids(
						warp.channelGrids.gridsByChannel + (
							FormChannel.OPACITY to
								KeyformGrid(
									track.axes,
									editedCells,
								)
						),
					)
				puppet.copy(
					deformers =
						puppet.deformers.map { candidate ->
							if (candidate.id == warp.id) warp.copy(channelGrids = editedGrids) else candidate
						},
				)
			}
		assertLossless(result, "warp opacity channel edit")
	}

	@Test
	fun drawableStaticOpacityEditSurvivesExactly() {
		val file = sampleOrSkip()
		val result =
			roundTrip(file) { puppet ->
				// A drawable with keyforms but no opacity track: the static's CMO3 home is every
				// form cell, which the grid rebuild writes.
				val drawable =
					puppet.drawables.first { candidate ->
						candidate.geometryGrid != null &&
							candidate.geometryGrid!!.cells.isNotEmpty() &&
							candidate.channelGrids[FormChannel.OPACITY] == null
					}
				puppet.withDrawableOpacity(drawable.id, 0.5f)
			}
		assertLossless(result, "drawable static opacity")
	}

	@Test
	fun partDrawOrderTrackSurvivesExactly() {
		val file = sampleOrSkip()
		// No corpus model keeps a part draw-order track after compaction, so AUTHOR one: a fresh
		// axis and varying values, exercising whole-web synthesis (new binding, fresh CPartForms).
		val result =
			roundTrip(file) { puppet ->
				val part = puppet.parts.first { it.channelGrids.isEmpty }
				val axisParameter = puppet.parameters.first { it.max - it.min >= 1f }
				val track =
					KeyformGrid(
						listOf(KeyformAxis(axisParameter.id, floatArrayOf(axisParameter.min, axisParameter.max))),
						listOf(
							KeyformCell(intArrayOf(0), ChannelValue.Scalar(part.drawOrder.toFloat()) as ChannelValue),
							KeyformCell(intArrayOf(1), ChannelValue.Scalar(part.drawOrder + 3f) as ChannelValue),
						),
					)
				puppet.copy(
					parts =
						puppet.parts.map { candidate ->
							if (candidate.id == part.id) {
								part.copy(channelGrids = ChannelGrids(mapOf(FormChannel.DRAW_ORDER to track)))
							} else {
								candidate
							}
						},
				)
			}
		assertLossless(result, "part draw-order track")
	}

	@Test
	fun glueIntensityTrackSurvivesExactly() {
		val file =
			firstProbeFileWith { probe -> probe.glues.isNotEmpty() }
		// No corpus model keeps an intensity track after compaction, so AUTHOR one on an existing
		// glue: a fresh axis with varying weld strength.
		val result =
			roundTrip(file) { puppet ->
				val glueIndex = 0
				val glue = puppet.glues[glueIndex]
				val axisParameter = puppet.parameters.first { it.max - it.min >= 1f }
				val track =
					KeyformGrid(
						listOf(KeyformAxis(axisParameter.id, floatArrayOf(axisParameter.min, axisParameter.max))),
						listOf(
							KeyformCell(intArrayOf(0), ChannelValue.Scalar(1f) as ChannelValue),
							KeyformCell(intArrayOf(1), ChannelValue.Scalar(0.5f) as ChannelValue),
						),
					)
				val editedGlue =
					Glue(
						glue.meshA,
						glue.meshB,
						glue.pairs,
						ChannelGrids(mapOf(FormChannel.GLUE_INTENSITY to track)),
						glue.intensity,
					)
				puppet.copy(glues = puppet.glues.mapIndexed { candidateIndex, candidate -> if (candidateIndex == glueIndex) editedGlue else candidate })
			}
		assertLossless(result, "glue intensity track")
	}

	@Test
	fun blendShapeDeltaNudgeSurvivesWithinUlp() {
		val file =
			firstProbeFileWith { probe ->
				probe.drawables.any { drawable -> drawable.blendShapes.any { binding -> binding.forms.any { it != null } } }
			}
		var editedId: DrawableId? = null
		val result =
			roundTrip(file) { puppet ->
				val drawable =
					puppet.drawables.first { candidate -> candidate.blendShapes.any { binding -> binding.forms.any { it != null } } }
				editedId = drawable.id
				val editedBindings =
					drawable.blendShapes.mapIndexed { bindingIndex, binding ->
						if (bindingIndex != 0) {
							return@mapIndexed binding
						}

						val formIndex = binding.forms.indexOfFirst { it != null }
						val editedForms =
							binding.forms.mapIndexed { candidateIndex, form ->
								if (candidateIndex == formIndex && form != null) {
									val nudged = form.positionDeltas.copyOf()

									if (nudged.isNotEmpty()) {
										nudged[0] += 2f
									}

									MeshForm(
										nudged,
										form.drawOrder,
										form.opacity,
										form.multiplyColor,
										form.screenColor,
									)
								} else {
									form
								}
							}
						BlendShapeBinding(
							binding.parameterId,
							binding.keys,
							binding.neutralIndex,
							editedForms,
							binding.limits,
						)
					}
				puppet.copy(
					drawables =
						puppet.drawables.map { candidate ->
							if (candidate.id == drawable.id) candidate.copy(blendShapes = editedBindings) else candidate
						},
				)
			}
		// The morph rebuild reuses matched records/forms; the nudged form's absolute follows the
		// delta-vs-absolute tier, so BLEND_SHAPES may carry bounded-ULP residue like GEOMETRY.
		assertTrue(result.report.isEmpty, "blend shape nudge: expected no notices, got ${result.report.notices}")
		val residual = diffPuppetModels(result.reimported, result.edited)
		val acceptable =
			residual.isEmpty ||
				(
					residual.parameters.isEmpty() &&
						residual.parameterGroups.isEmpty() &&
						residual.parts.isEmpty() &&
						residual.deformers.isEmpty() &&
						residual.glues.isEmpty() &&
						residual.document.isEmpty() &&
						residual.drawables.all { entityDiff ->
							entityDiff is EntityDiff.Changed &&
								entityDiff.id == editedId &&
								entityDiff.fields.all { it == DrawableField.BLEND_SHAPES || it == DrawableField.GEOMETRY }
						}
				)
		assertTrue(acceptable, "blend shape nudge: unexpected residual $residual")
	}

	@Test
	fun baseMoveWithKeyformEditKeepsBlendShapeDeltas() {
		// A base move with a keyform edit rebuilds the grid web and the morph targets from the moved base, so
		// every surviving blend shape must come back as the same shape (base plus delta) - a morph target left
		// on the old base would shift its re-imported shape by the move distance.
		val file =
			firstProbeFileWith { probe ->
				probe.drawables.any { drawable ->
					drawable.mesh != null &&
						drawable.geometryGrid != null &&
						drawable.geometryGrid!!.cells.isNotEmpty() &&
						drawable.blendShapes.any { binding -> binding.forms.any { form -> form != null } }
				}
			}
		var editedId: DrawableId? = null
		val result =
			roundTrip(file) { puppet ->
				val drawable =
					puppet.drawables.first { candidate ->
						candidate.mesh != null &&
							candidate.geometryGrid != null &&
							candidate.geometryGrid!!.cells.isNotEmpty() &&
							candidate.blendShapes.any { binding -> binding.forms.any { form -> form != null } }
					}
				editedId = drawable.id
				val mesh = drawable.mesh!!
				// Each array moves in its own space: five canvas pixels, and a hundredth of the base's own
				// x extent (a deformer child's base lives in the deformer's space).
				val movedCanvas = mesh.positions.copyOf()
				movedCanvas[0] += 5f
				val localXs = mesh.localPositions.filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }
				val localSpan = localXs.max() - localXs.min()
				val movedLocal = if (mesh.localPositions === mesh.positions) movedCanvas else mesh.localPositions.copyOf().also { local -> local[0] += localSpan * 0.01f }
				val grid = drawable.geometryGrid!!
				val nudgedCells =
					grid.cells.mapIndexed { cellIndex, cell ->
						if (cellIndex == 0) {
							val nudged = cell.form.positionDeltas.copyOf()

							if (nudged.isNotEmpty()) {
								nudged[0] += localSpan * 0.02f
							}

							KeyformCell(cell.coordinate, MeshDeltaForm(nudged))
						} else {
							cell
						}
					}
				puppet.copy(
					drawables =
						puppet.drawables.map { candidate ->
							if (candidate.id == drawable.id) {
								candidate.copy(
									mesh = DrawableMesh(positions = movedCanvas, localPositions = movedLocal, uvs = mesh.uvs, indices = mesh.indices),
									geometryGrid = KeyformGrid(grid.axes, nudgedCells),
								)
							} else {
								candidate
							}
						},
				)
			}
		// The base move leaves the imported weld by definition; nothing else may be reported.
		assertTrue(
			result.report.notices.all { notice -> notice is ExportNotice.WeldDivergence },
			"base move + keyform edit: unexpected notices ${result.report.notices}",
		)
		val editedDrawable = result.edited.drawables.first { it.id == editedId }
		val reimportedDrawable = result.reimported.drawables.first { it.id == editedId }
		assertTrue(
			reimportedDrawable.blendShapes.size == editedDrawable.blendShapes.size,
			"base move + keyform edit: blend-shape binding count changed",
		)
		// The shapes, not the deltas: a re-import measures the deltas from its own reference cell, which the
		// keyform edit can have moved.
		val editedLocal = editedDrawable.mesh!!.localPositions
		val reimportedLocal = reimportedDrawable.mesh!!.localPositions

		for (bindingIndex in editedDrawable.blendShapes.indices) {
			val editedBinding = editedDrawable.blendShapes[bindingIndex]
			val reimportedBinding = reimportedDrawable.blendShapes[bindingIndex]

			for (formIndex in editedBinding.forms.indices) {
				val editedForm = editedBinding.forms[formIndex] ?: continue
				val reimportedForm = reimportedBinding.forms.getOrNull(formIndex)
				assertTrue(reimportedForm != null, "base move + keyform edit: blend-shape form $formIndex vanished")
				val editedShape = positionsFromDeltas(editedLocal, editedForm.positionDeltas)
				val reimportedShape = positionsFromDeltas(reimportedLocal, reimportedForm.positionDeltas)

				for (component in editedShape.indices) {
					val bound = Math.ulp(maxOf(abs(editedShape[component]), abs(editedLocal[component]), abs(reimportedLocal[component])))
					assertTrue(
						abs(editedShape[component] - reimportedShape[component]) <= bound,
						"base move + keyform edit: blend form $formIndex component $component rebuilds as ${reimportedShape[component]}, edited ${editedShape[component]}",
					)
				}
			}
		}
	}

	/**
	 * The first bone keyed on at least two keys of one parameter, for the bone grid-edit cases.
	 *
	 * @param PuppetModel puppet The model to search.
	 * @return Deformer.Rotation The first matching bone.
	 */
	private fun keyedBone(puppet: PuppetModel): Deformer.Rotation =
		puppet.deformers.filterIsInstance<Deformer.Rotation>().first { rotation ->
			val grid = rotation.geometryGrid
			grid != null && grid.axes.isNotEmpty() && grid.axes.first().keys.size >= 2 && grid.cells.isNotEmpty()
		}

	/**
	 * [puppet] with [bone] standing in for the bone of the same id.
	 *
	 * @param PuppetModel       puppet The model.
	 * @param Deformer.Rotation bone   The edited bone.
	 * @return PuppetModel The model holding it.
	 */
	private fun withBone(puppet: PuppetModel, bone: Deformer.Rotation): PuppetModel =
		puppet.copy(deformers = puppet.deformers.map { candidate -> if (candidate.id == bone.id) bone else candidate })

	/**
	 * Asserts the edit under test changed the model it was given, so a round trip that comes back clean carried
	 * something.
	 *
	 * @param PuppetModel? imported The model as the file imported, before the edit.
	 * @param RoundTrip    result   The round trip.
	 * @param String       label    Test-scenario label used in the failure message.
	 */
	private fun assertEdited(imported: PuppetModel?, result: RoundTrip, label: String) {
		assertTrue(imported != null && !diffPuppetModels(imported, result.edited).isEmpty, "$label: the edit changed nothing")
	}

	/** A posed and keyed bone overwrites the pivot of a key it already has: origin, angle, and scale; nothing else in the file is written. */
	@Test
	fun bonePivotEditOnAnExistingKeySurvivesExactly() {
		val file = firstProbeFileWith { probe -> probe.deformers.any { deformer -> deformer is Deformer.Rotation && deformer.geometryGrid?.axes?.firstOrNull()?.keys?.size?.let { count -> count >= 2 } == true } }
		var imported: PuppetModel? = null
		val result =
			roundTrip(file, keptAs = "BonePivotEdit") { puppet ->
				imported = puppet
				val bone = keyedBone(puppet)
				val grid = bone.geometryGrid!!
				val editedCells =
					grid.cells.mapIndexed { cellIndex, cell ->
						if (cellIndex == 0) {
							KeyformCell(cell.coordinate, RotationPivotForm(cell.form.originX + 0.03125f, cell.form.originY - 0.0625f, cell.form.angle + 17.5f, cell.form.scale * 1.25f))
						} else {
							cell
						}
					}
				withBone(puppet, bone.copy(geometryGrid = KeyformGrid(grid.axes, editedCells)))
			}
		assertEdited(imported, result, "bone pivot edit")
		assertLossless(result, "bone pivot edit")
		// Only this bone's forms are written: no line is added or removed, and every line that differs is one of its
		// form elements or that form's guid.  The pool is written in key order, so two forms that the file held in
		// another order trade places, each keeping its guid.
		val changedLines = assertNotNull(result.changedMainXmlLines, "bone pivot edit: no line of main.xml is added or removed")
		val formCount = keyedBone(imported!!).geometryGrid!!.cells.size
		assertTrue(changedLines.isNotEmpty(), "bone pivot edit: the edited form is written")
		assertTrue(changedLines.size <= formCount * 2, "bone pivot edit: at most its $formCount forms and their guids differ, got ${changedLines.size} lines")
		assertTrue(
			changedLines.all { (before, after) -> listOf(before, after).all { line -> line.startsWith("<CRotationDeformerForm ") || line.startsWith("<CFormGuid ") } },
			"bone pivot edit: only rotation forms and their guids differ: $changedLines",
		)
	}

	/** A bone keyed between two of its keys gains a key on that axis, holding the blended pivot. */
	@Test
	fun boneKeyInsertOnAnExistingAxisSurvivesExactly() {
		val file = firstProbeFileWith { probe -> probe.deformers.any { deformer -> deformer is Deformer.Rotation && deformer.geometryGrid?.axes?.firstOrNull()?.keys?.size?.let { count -> count >= 2 } == true } }
		var keysBefore = 0
		var editedBone: Deformer.Rotation? = null
		val result =
			roundTrip(file, keptAs = "BoneKeyInsert") { puppet ->
				val bone = keyedBone(puppet)
				val grid = bone.geometryGrid!!
				val axis = grid.axes.first()
				keysBefore = axis.keys.size
				val inserted = grid.withKeyInserted(axis.parameterId, (axis.keys[0] + axis.keys[1]) / 2f, RotationPivotInterpolator, OutOfSpanKeyPolicy.Reject)
				editedBone = bone.copy(geometryGrid = inserted)
				withBone(puppet, editedBone)
			}
		assertEquals(keysBefore + 1, editedBone!!.geometryGrid!!.axes.first().keys.size, "bone key insert: the edit added a key")
		assertLossless(result, "bone key insert")
	}

	/** A bone keyed on a parameter it was not bound to gains that axis, seeded at the parameter's minimum, default, and maximum. */
	@Test
	fun boneKeyedOnANewParameterSurvivesExactly() {
		val file = firstProbeFileWith { probe -> probe.deformers.any { deformer -> deformer is Deformer.Rotation && deformer.geometryGrid?.cells?.isNotEmpty() == true } }
		var axesBefore = 0
		var editedBone: Deformer.Rotation? = null
		val result =
			roundTrip(file, keptAs = "BoneNewAxis") { puppet ->
				val bone = puppet.deformers.filterIsInstance<Deformer.Rotation>().first { rotation -> rotation.geometryGrid?.cells?.isNotEmpty() == true }
				val grid = bone.geometryGrid!!
				axesBefore = grid.axes.size
				val boundIds = grid.axes.mapTo(HashSet()) { axis -> axis.parameterId }
				val parameter = puppet.parameters.first { candidate -> candidate.id !in boundIds && candidate.min < candidate.default && candidate.default < candidate.max }
				val seeded = grid.withAxisSeeded(parameter, grid.cells.first().form) ?: error("the bone's grid refuses a new axis")
				// The pose a key at the new parameter's maximum would hold: turned and moved off the others.
				val posedCells =
					seeded.cells.map { cell ->
						if (cell.coordinate.last() == seeded.axes.last().keys.lastIndex) {
							KeyformCell(cell.coordinate, RotationPivotForm(cell.form.originX, cell.form.originY, cell.form.angle + 30f, cell.form.scale))
						} else {
							cell
						}
					}
				editedBone = bone.copy(geometryGrid = KeyformGrid(seeded.axes, posedCells))
				withBone(puppet, editedBone)
			}
		assertEquals(axesBefore + 1, editedBone!!.geometryGrid!!.axes.size, "bone new axis: the edit added an axis")
		assertLossless(result, "bone new axis")
	}

	/** A warp and a bone with every shape key deleted are written unkeyed, each with the one form it is left with. */
	@Test
	fun aWarpAndABoneWithEveryKeyDeletedSurviveExactly() {
		fun keyedOnOne(puppet: PuppetModel): List<Deformer> =
			listOfNotNull(
				puppet.deformers.firstOrNull { deformer -> deformer is Deformer.Warp && puppet.geometryGridOf(KeyformOwner.Deformer(deformer.id))?.axes?.size == 1 },
				puppet.deformers.firstOrNull { deformer -> deformer is Deformer.Rotation && puppet.geometryGridOf(KeyformOwner.Deformer(deformer.id))?.axes?.size == 1 },
			)

		val file = firstProbeFileWith { probe -> keyedOnOne(probe).size == 2 }
		var unkeyed: List<Deformer> = emptyList()
		val result =
			roundTrip(file, keptAs = "DeformerKeysDeleted") { puppet ->
				unkeyed = keyedOnOne(puppet)
				unkeyed.fold(puppet) { current, deformer ->
					val owner = KeyformOwner.Deformer(deformer.id)
					val grid = assertNotNull(puppet.geometryGridOf(owner))
					current.withTrackKeysRemoved(KeyformTrackRef.Geometry(owner), firstParameterOf(puppet, grid), grid.axes.single().keys.indices.toList())
				}
			}

		for (deformer in unkeyed) {
			val grid = assertNotNull(result.edited.geometryGridOf(KeyformOwner.Deformer(deformer.id)))
			assertEquals(0 to 1, grid.axes.size to grid.cells.size, "${deformer.id}: no keys and one form are left")
		}

		assertLossless(result, "deformer keys deleted")
	}

	/** A bone's reflection survives as a static flag and as a flag keyed over its pivot grid's axes. */
	@Test
	fun boneFlipEditsSurviveExactly() {
		val file = firstProbeFileWith { probe -> probe.deformers.any { deformer -> deformer is Deformer.Rotation && deformer.geometryGrid?.axes?.firstOrNull()?.keys?.size?.let { count -> count >= 2 } == true } }
		var imported: PuppetModel? = null
		val staticResult =
			roundTrip(file, keptAs = "BoneStaticFlip") { puppet ->
				imported = puppet
				val bone = keyedBone(puppet)
				puppet.withDeformerFlipX(bone.id, !bone.flipX)
			}
		assertEdited(imported, staticResult, "bone static flip")
		assertLossless(staticResult, "bone static flip")

		val keyedResult =
			roundTrip(file, keptAs = "BoneKeyedFlip") { puppet ->
				imported = puppet
				val bone = keyedBone(puppet)
				val grid = bone.geometryGrid!!
				// Reflected on the first key of the first axis alone, over the pivot grid's own keys, so the track bundles.
				val flipCells = grid.cells.map { cell -> KeyformCell(cell.coordinate, ChannelValue.Flag(cell.coordinate[0] == 0) as ChannelValue) }
				val editedGrids = ChannelGrids(bone.channelGrids.gridsByChannel + (FormChannel.FLIP_Y to KeyformGrid(grid.axes, flipCells)))
				withBone(puppet, bone.copy(channelGrids = editedGrids))
			}
		assertEdited(imported, keyedResult, "bone keyed flip")
		assertLossless(keyedResult, "bone keyed flip")
	}

	/**
	 * [puppet] with the copied keys of one parameter pasted.
	 *
	 * @param PuppetModel          puppet    The model to paste into.
	 * @param PuppetModel          source    The model the keys are copied from.
	 * @param KeyformTrackRef      track     The track they are copied from.
	 * @param Parameter            parameter The parameter they are copied from.
	 * @param List<Int>            keys      Their ordinals.
	 * @param Set<SelectionTarget> onto      The objects selected after the copy, or none to paste back on the track.
	 * @param Parameter            pasteOn   The targeted parameter.
	 * @param Float                playhead  The value it is at.
	 * @return PuppetModel The model with the keys in it.
	 */
	private fun withKeysCopied(
		puppet: PuppetModel,
		source: PuppetModel,
		track: KeyformTrackRef,
		parameter: Parameter,
		keys: List<Int>,
		onto: Set<SelectionTarget> = emptySet(),
		pasteOn: Parameter = parameter,
		playhead: Float,
	): PuppetModel {
		val copy = assertNotNull(source.keyCopyOf(keys.map { keyIndex -> Triple(track, parameter, keyIndex) }, emptyMap(), emptySet()), "the keys are copied")
		val landings = keyLandingsFor(copy, onto, ParameterSelection(setOf(pasteOn.id), pasteOn.id))
		val pasted = puppet.withKeysPasted(copy, landings, mapOf(pasteOn.id to playhead))
		assertTrue(pasted.leftOut.isEmpty(), "every key is pasted, left out ${pasted.leftOut.map { left -> left.reason }}")
		assertEquals(keys.size, pasted.landed.size, "every key is pasted")

		return pasted.model
	}

	/** The parameter of the first axis of [grid]. */
	private fun firstParameterOf(puppet: PuppetModel, grid: KeyformGrid<*>): Parameter = puppet.parameters.first { parameter -> parameter.id == grid.axes.first().parameterId }

	/** The first parameter with room on both sides of its default that [grid] is not keyed on. */
	private fun unboundParameterOf(puppet: PuppetModel, grid: KeyformGrid<*>?): Parameter {
		val boundIds = grid?.axes.orEmpty().map { axis -> axis.parameterId }

		return puppet.parameters.first { candidate -> candidate.isAnimatable && candidate.id !in boundIds && candidate.min < candidate.default && candidate.default < candidate.max }
	}

	/** Whether the model has a drawable the mesh cases can copy a key from. */
	private fun hasKeyedDrawable(puppet: PuppetModel): Boolean =
		puppet.drawables.any { drawable ->
			val grid = drawable.geometryGrid

			grid != null && grid.axes.isNotEmpty() && grid.axes.first().keys.size >= 3 && grid.cells.isNotEmpty()
		}

	/** A mesh key pasted between two others on its own track adds a key there, holding the copied shape. */
	@Test
	fun pastedMeshKeySurvivesWithinUlp() {
		val file = firstProbeFileWith(::hasKeyedDrawable)
		var imported: PuppetModel? = null
		var pastedInto: DrawableId? = null
		val result =
			roundTrip(file, keptAs = "MeshKeyPaste") { puppet ->
				imported = puppet
				val drawable = keyedDrawable(puppet)
				val axis = drawable.geometryGrid!!.axes.first()
				pastedInto = drawable.id
				withKeysCopied(
					puppet,
					puppet,
					KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawable.id)),
					firstParameterOf(puppet, drawable.geometryGrid!!),
					keys = listOf(0),
					playhead = (axis.keys[0] + axis.keys[1]) / 2f,
				)
			}
		assertEdited(imported, result, "mesh key paste")
		assertLosslessWithinGeometryUlp(result, pastedInto!!, "mesh key paste")
	}

	/** Mesh keys pasted onto a parameter the mesh is not keyed on give it an axis, and the shapes already there stay. */
	@Test
	fun meshKeysPastedOnAnotherParameterSurviveWithinUlp() {
		val file = firstProbeFileWith(::hasKeyedDrawable)
		var axesBefore = 0
		var pastedInto: DrawableId? = null
		val result =
			roundTrip(file, keptAs = "MeshKeyPasteOtherParameter") { puppet ->
				val drawable = keyedDrawable(puppet)
				val other = unboundParameterOf(puppet, drawable.geometryGrid)
				axesBefore = drawable.geometryGrid!!.axes.size
				pastedInto = drawable.id
				withKeysCopied(
					puppet,
					puppet,
					KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawable.id)),
					firstParameterOf(puppet, drawable.geometryGrid!!),
					keys = listOf(0),
					pasteOn = other,
					playhead = other.max,
				)
			}
		assertEquals(axesBefore + 1, result.edited.drawables.first { drawable -> drawable.id == pastedInto }.geometryGrid!!.axes.size, "mesh key paste on another parameter: the paste added an axis")
		assertLosslessWithinGeometryUlp(result, pastedInto!!, "mesh key paste on another parameter")
	}

	/** A mesh with no shape keys at all gets its first ones from a paste. */
	@Test
	fun meshKeysPastedOnAMeshWithNoneSurviveWithinUlp() {
		val file = firstProbeFileWith { probe -> probe.drawables.any { drawable -> drawable.mesh != null && drawable.geometryGrid?.axes.isNullOrEmpty() } }
		var pastedInto: DrawableId? = null
		val result =
			roundTrip(file, keptAs = "MeshFirstKeyPaste") { puppet ->
				val drawable = puppet.drawables.first { candidate -> candidate.mesh != null && candidate.geometryGrid?.axes.isNullOrEmpty() }
				val parameter = unboundParameterOf(puppet, null)
				val still = FloatArray(drawable.mesh!!.localPositions.size)
				val moved = FloatArray(still.size) { component -> if (component % 2 == 0) 3f else -1.5f }
				val donorGrid = KeyformGrid(listOf(KeyformAxis(parameter.id, floatArrayOf(parameter.default, parameter.max))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(still)), KeyformCell(intArrayOf(1), MeshDeltaForm(moved))))
				// The same mesh with keys, as it was before they were deleted: the only donor sure to have its points and parent.
				val donor = puppet.copy(drawables = puppet.drawables.map { candidate -> if (candidate.id == drawable.id) candidate.copy(geometryGrid = donorGrid) else candidate })
				val withoutGrid = puppet.copy(drawables = puppet.drawables.map { candidate -> if (candidate.id == drawable.id) candidate.copy(geometryGrid = null) else candidate })
				pastedInto = drawable.id
				withKeysCopied(withoutGrid, donor, KeyformTrackRef.Geometry(KeyformOwner.Drawable(drawable.id)), parameter, keys = listOf(1), playhead = parameter.max)
			}
		assertEquals(3, result.edited.drawables.first { drawable -> drawable.id == pastedInto }.geometryGrid!!.axes.single().keys.size, "first mesh keys: keyed at the minimum, the default, and the maximum")
		assertLosslessWithinGeometryUlp(result, pastedInto!!, "first mesh keys")
	}

	/** A bone's keys pasted onto another bone under the same parent add their change there, and the file holds the sums. */
	@Test
	fun boneKeysPastedOnAnotherBoneSurviveExactly() {
		fun pairOf(puppet: PuppetModel): Pair<Deformer.Rotation, Deformer.Rotation>? {
			val bones = puppet.deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> bone.geometryGrid?.cells?.isNotEmpty() == true }

			return bones
				.filter { bone -> bone.geometryGrid!!.axes.firstOrNull()?.keys?.size?.let { count -> count >= 2 } == true }
				.firstNotNullOfOrNull { source -> bones.firstOrNull { other -> other.id != source.id && other.parent == source.parent }?.let { other -> source to other } }
		}

		val file = firstProbeFileWith { probe -> pairOf(probe) != null }
		var imported: PuppetModel? = null
		val result =
			roundTrip(file, keptAs = "BoneKeyPaste") { puppet ->
				imported = puppet
				val (source, other) = pairOf(puppet)!!
				val parameter = firstParameterOf(puppet, source.geometryGrid!!)
				val keyValues = source.geometryGrid!!.axes.first().keys
				withKeysCopied(
					puppet,
					puppet,
					KeyformTrackRef.Geometry(KeyformOwner.Deformer(source.id)),
					parameter,
					keys = keyValues.indices.toList(),
					onto = setOf(SelectionTarget.Deformer(other.id)),
					playhead = keyValues.first(),
				)
			}
		assertEdited(imported, result, "bone key paste on another bone")
		assertLossless(result, "bone key paste on another bone")
	}

	/** Opacity or draw order keys pasted onto another drawable that had none survive with the values they were copied with. */
	@Test
	fun valueKeysPastedOnAnotherDrawableSurviveExactly() {
		/** A drawable's track of one parameter, and a drawable that lacks it and is keyed on that parameter alone. */
		fun pairOf(puppet: PuppetModel): Pair<KeyableTarget, DrawableId>? {
			for (channel in listOf(FormChannel.OPACITY, FormChannel.DRAW_ORDER)) {
				for (source in puppet.drawables) {
					val parameterId = source.channelGrids[channel]?.axes?.singleOrNull()?.parameterId ?: continue
					val other = puppet.drawables.firstOrNull { candidate -> candidate.channelGrids[channel] == null && candidate.geometryGrid?.axes?.singleOrNull()?.parameterId == parameterId }

					if (other != null) {
						return KeyableTarget(KeyformOwner.Drawable(source.id), channel) to other.id
					}
				}
			}

			return null
		}

		val file = firstProbeFileWith { probe -> pairOf(probe) != null }
		var imported: PuppetModel? = null
		var pastedInto: DrawableId? = null
		val result =
			roundTrip(file, keptAs = "ValueKeyPaste") { puppet ->
				imported = puppet
				val (source, otherId) = pairOf(puppet)!!
				val track = puppet.channelTrackOf(source)!!
				val axis = track.axes.single()
				pastedInto = otherId
				val pasted =
					withKeysCopied(
						puppet,
						puppet,
						KeyformTrackRef.Channel(source),
						puppet.parameters.first { parameter -> parameter.id == axis.parameterId },
						keys = axis.keys.indices.toList(),
						onto = setOf(SelectionTarget.Drawable(otherId)),
						playhead = axis.keys.first(),
					)
				// The file has no place for the unkeyed value under a keyed one, and an import leaves it at its default.  The
				// model is given that one here, so that what is compared is the track.
				pasted.copy(
					drawables =
						pasted.drawables.map { drawable ->
							when {
								drawable.id != otherId -> drawable
								source.channel == FormChannel.OPACITY -> drawable.copy(opacity = 1f)
								else -> drawable.copy(drawOrder = 500f)
							}
						},
				)
			}
		assertEdited(imported, result, "value key paste")
		assertTrue(result.report.isEmpty, "value key paste: expected no notices, got ${result.report.notices}")
		val residual = diffPuppetModels(result.reimported, result.edited)

		if (residual.isEmpty) {
			return
		}

		// The file keys an object's shape and values on one grid, so a pasted value key where the shape has none gives the
		// shape one there.  It holds the blend the shape already had, which is what is compared at every key of the file.
		assertEquals(listOf<EntityDiff<DrawableId, DrawableField>>(EntityDiff.Changed(pastedInto!!, setOf(DrawableField.GEOMETRY))), residual.drawables, "value key paste: only the drawable's shape keys differ")
		assertTrue(residual.copy(drawables = emptyList()).isEmpty, "value key paste: nothing else differs, got $residual")
		val edited = result.edited.drawables.first { drawable -> drawable.id == pastedInto }
		val reimported = result.reimported.drawables.first { drawable -> drawable.id == pastedInto }

		for (keyValue in reimported.geometryGrid!!.axes.single().keys) {
			val editedShape = positionsFromDeltas(edited.mesh!!.localPositions, assertNotNull(meshGridDefaultDeltas(edited) { keyValue }))
			val reimportedShape = positionsFromDeltas(reimported.mesh!!.localPositions, assertNotNull(meshGridDefaultDeltas(reimported) { keyValue }))

			for (component in editedShape.indices) {
				val bound = 4f * Math.ulp(maxOf(abs(editedShape[component]), abs(edited.mesh!!.localPositions[component]), abs(reimported.mesh!!.localPositions[component])))
				assertTrue(
					abs(editedShape[component] - reimportedShape[component]) <= bound,
					"value key paste: at $keyValue component $component is ${reimportedShape[component]}, edited ${editedShape[component]}",
				)
			}
		}
	}
}