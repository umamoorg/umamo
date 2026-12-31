package org.umamo.ui.workspace.operationstrip

import org.umamo.edit.BrushKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.TargetShape
import org.umamo.edit.WeightTool
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.strokeRows
import org.umamo.edit.clipboard.KeyPasteMerge
import org.umamo.edit.clipboard.KeyPastePosition
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.keyPasteParameters
import org.umamo.edit.clipboard.objectPasteParameters
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.latticeSizeParameters
import org.umamo.edit.mesh.latticeSplitParameters
import org.umamo.edit.mesh.mergeParameters
import org.umamo.edit.structure.rehomeParameters
import org.umamo.edit.structure.warpCreationParameters
import org.umamo.edit.transform.ProportionalRows
import org.umamo.edit.transform.ToShapeSettings
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.TransformRowSpace
import org.umamo.edit.transform.slideParameters
import org.umamo.edit.transform.toShapeParameters
import org.umamo.edit.transform.transformParameters
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.assignParameters
import org.umamo.edit.weight.automaticWeightsParameters
import org.umamo.edit.weight.limitTotalParameters
import org.umamo.edit.weight.normalizeAllParameters
import org.umamo.edit.weight.weightToolParameters
import org.umamo.format.atlas.AtlasPackOptions
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.mesh.ArtMeshPreset
import org.umamo.ui.model.artwork.addArtworkParameters
import org.umamo.ui.model.artwork.matchArtworkParameters
import org.umamo.ui.model.mesh.MeshGenerationOptions
import org.umamo.ui.model.mesh.QuadMeshOptions
import org.umamo.ui.model.mesh.meshGenerationParameters
import org.umamo.ui.model.repack.repackParameters
import org.umamo.ui.viewport.uv.PlacementDragStatus
import org.umamo.ui.viewport.uv.placementParameters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies every operation strip row has a unique description and choice entries map to none.
 */
class OperationStripLabelsTest {
	/** Rows produced by all adjustable-operation parameter builders. */
	private val everyRow: List<OperatorParameter> =
		buildList {
			addAll(repackParameters(AtlasPackOptions()))

			for (kind in listOf(MeshOperatorKind.Grab, MeshOperatorKind.Rotate, MeshOperatorKind.Scale)) {
				addAll(placementParameters(PlacementDragStatus(kind, 0, 0, 0f, 1f, 1f, 0, false), 1024, 1024))

				for (space in TransformRowSpace.entries) {
					addAll(transformParameters(kind, TransformGestureParameters.IDENTITY, space, ProportionalRows(true, ProportionalFalloff.Smooth, 50f, false)))
				}
			}

			addAll(addArtworkParameters(SourceArtImportOptions(), placed = true))
			addAll(matchArtworkParameters(0.8f, SourceArtImportOptions()))
			addAll(BrushStroke(listOf(BrushSample(0f, 0f, 10f)), 1f, ProportionalFalloff.Smooth).strokeRows(BrushKind.Smooth, 40f, 5f..500f))
			addAll(slideParameters(0.5f))
			addAll(transformParameters(MeshOperatorKind.EnvelopeRadius, TransformGestureParameters.IDENTITY, TransformRowSpace.World, proportional = null))
			addAll(toShapeParameters(ToShapeSettings(TargetShape.Cylinder)))
			addAll(mergeParameters(MergeTarget.AtCenter))
			addAll(latticeSizeParameters(4, 4))
			addAll(latticeSplitParameters(2, 2))
			addAll(rehomeParameters(keepInPlace = true))
			addAll(warpCreationParameters(5, 5, 10f, quad = true))
			addAll(keyPasteParameters(KeyPastePosition.AtPlayhead, KeyPasteMerge.Mix))
			addAll(objectPasteParameters(MatchingParameters.UseDocuments))
			addAll(meshGenerationParameters(MeshGenerationOptions.of(ArtMeshPreset.Standard), minimumAlphaThreshold = 1))
			addAll(QuadMeshOptions().rows(minimumAlphaThreshold = 1))
			addAll(assignParameters(1f))
			addAll(limitTotalParameters(2))
			addAll(automaticWeightsParameters(WeightSubset.AllGroups, 2))
			addAll(normalizeAllParameters(lockActive = true))

			for (tool in listOf(WeightTool.Normalize, WeightTool.Invert(), WeightTool.Clean(), WeightTool.Quantize(), WeightTool.Levels(), WeightTool.Smooth())) {
				addAll(weightToolParameters(tool, WeightSubset.ActiveGroup))
			}
		}

	/** Distinct label keys across [everyRow]. */
	private val everyLabelKey: List<String> = everyRow.map { row -> row.labelKey }.distinct()

	/** Every strip row resolves to a description resource. */
	@Test
	fun everyRowHasADescription() {
		for (labelKey in everyLabelKey) {
			assertNotNull(operatorParameterDescriptionRes(labelKey), "the strip row $labelKey has no description")
		}
	}

	/** Distinct row keys must not collide onto the same description resource. */
	@Test
	fun noTwoRowsShareADescription() {
		val descriptions = everyLabelKey.mapNotNull { labelKey -> operatorParameterDescriptionRes(labelKey) }
		assertEquals(descriptions.size, descriptions.distinct().size, "two strip rows share one description")
	}

	/** Choice dropdown entries do not resolve to row descriptions. */
	@Test
	fun choiceEntriesHaveNoDescription() {
		val entryKeys = everyRow.filterIsInstance<OperatorParameter.ChoiceParameter>().flatMap { row -> row.choices.mapNotNull { choice -> choice.labelKey } }
		assertTrue(entryKeys.isNotEmpty(), "the strip has choice rows whose entries carry label keys")

		for (entryKey in entryKeys) {
			assertNull(operatorParameterDescriptionRes(entryKey), "the choice entry $entryKey resolved a row description")
		}
	}

	/** Unknown keys return null. */
	@Test
	fun anUnknownKeyHasNoDescription() {
		assertNull(operatorParameterDescriptionRes("not.a.row"))
	}
}