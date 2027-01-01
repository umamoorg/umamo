package org.umamo.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.ElementEditKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.MeshChange
import org.umamo.edit.change.ModifierChange
import org.umamo.edit.change.WeightChange
import org.umamo.edit.clipboard.ExistingMesh
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.objectPasteParameters
import org.umamo.edit.clipboard.vertexPasteParameters
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.WEIGHT_LIMIT_DEFAULT
import org.umamo.edit.weight.WeightParameterKeys
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.bindParameters
import org.umamo.edit.weight.weightToolParameters
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierOwner
import org.umamo.runtime.modifier.ModifierUse
import org.umamo.ui.l10n.ProvideAppLocale
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.history_default_form_set
import org.umamo.ui.resources.history_lattice_reset_to_default
import org.umamo.ui.resources.history_mesh_paste
import org.umamo.ui.resources.history_mesh_reset_to_default
import org.umamo.ui.resources.history_mesh_reset_to_uv_shape
import org.umamo.ui.resources.history_modifier_add
import org.umamo.ui.resources.history_modifier_export
import org.umamo.ui.resources.history_modifier_move
import org.umamo.ui.resources.history_modifier_remove
import org.umamo.ui.resources.history_modifier_rename
import org.umamo.ui.resources.history_modifier_setting
import org.umamo.ui.resources.history_modifier_viewport
import org.umamo.ui.resources.history_object_cut
import org.umamo.ui.resources.history_object_paste
import org.umamo.ui.resources.history_pose_reset_to_default
import org.umamo.ui.resources.history_unknown
import org.umamo.ui.resources.notice_clipboard_baked_atlas
import org.umamo.ui.resources.notice_clipboard_copied
import org.umamo.ui.resources.notice_clipboard_copied_vertices
import org.umamo.ui.resources.notice_clipboard_cut
import org.umamo.ui.resources.notice_clipboard_no_faces_to_paste_onto
import org.umamo.ui.resources.notice_clipboard_page_art
import org.umamo.ui.resources.notice_clipboard_pasted
import org.umamo.ui.resources.notice_clipboard_pasted_notes
import org.umamo.ui.resources.notice_clipboard_pasted_too_large
import org.umamo.ui.resources.notice_clipboard_pasted_vertices
import org.umamo.ui.resources.notice_clipboard_pasted_vertices_glue_off_faces
import org.umamo.ui.resources.notice_clipboard_pasted_vertices_outside_art
import org.umamo.ui.resources.notice_clipboard_pasted_without_links
import org.umamo.ui.resources.notice_clipboard_pasted_without_uncopied
import org.umamo.ui.resources.notice_clipboard_superseded
import org.umamo.ui.resources.notice_clipboard_unreadable_art
import org.umamo.ui.resources.notice_clipboard_vertices_not_drawn
import org.umamo.ui.resources.notice_default_form_already_reset
import org.umamo.ui.resources.notice_default_form_already_set
import org.umamo.ui.resources.notice_default_form_already_uv_shape
import org.umamo.ui.resources.notice_default_form_no_uv_shape
import org.umamo.ui.resources.notice_default_form_nothing_selected
import org.umamo.ui.resources.notice_default_form_nothing_to_set
import org.umamo.ui.resources.notice_default_form_set
import org.umamo.ui.resources.notice_edit_bone_copy_needs_whole
import org.umamo.ui.resources.notice_edit_skin_weights_differ
import org.umamo.ui.resources.notice_import_skinning_kept
import org.umamo.ui.resources.notice_layers_past_mesh_edges
import org.umamo.ui.resources.notice_mesh_generated
import org.umamo.ui.resources.notice_mesh_generated_with_skips
import org.umamo.ui.resources.notice_mesh_skinned
import org.umamo.ui.resources.notice_two_sentences
import org.umamo.ui.resources.notice_unknown
import org.umamo.ui.resources.notice_weights_group_not_drawn
import org.umamo.ui.resources.notice_weights_group_out_of_reach
import org.umamo.ui.resources.paste_objects_matching_add
import org.umamo.ui.resources.paste_objects_matching_use_own
import org.umamo.ui.resources.paste_objects_options_matching
import org.umamo.ui.resources.paste_vertices_existing_keep
import org.umamo.ui.resources.paste_vertices_existing_replace
import org.umamo.ui.resources.paste_vertices_options_existing
import org.umamo.ui.resources.weights_options_limit
import org.umamo.ui.resources.weights_options_lock_active
import org.umamo.ui.resources.weights_options_weight
import org.umamo.ui.workspace.operationstrip.operatorParameterLabel
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Verifies that skinning, weight, and clipboard notices, History labels, and strip rows resolve to distinct localized messages. */
@OptIn(ExperimentalTestApi::class)
class NoticeTextTest {
	@Test
	fun theSkinNoticesReadTheirOwnMessages() =
		runComposeUiTest {
			var weightsDiffer = ""
			var weightsDifferMessage = ""
			var skinned = ""
			var skinnedMessage = ""
			var skinningKept = ""
			var skinningKeptMessage = ""
			var unknown = ""

			setContent {
				weightsDiffer = noticeText("notice.edit.skinWeightsDiffer")
				weightsDifferMessage = stringResource(Res.string.notice_edit_skin_weights_differ)
				skinned = noticeText("notice.mesh.skinned", listOf("3", "2"))
				skinnedMessage = twoSentences(pluralStringResource(Res.plurals.notice_mesh_generated, 3, 3), pluralStringResource(Res.plurals.notice_mesh_skinned, 2, 2))
				skinningKept = noticeText("notice.import.skinningKept", listOf("2"))
				skinningKeptMessage = pluralStringResource(Res.plurals.notice_import_skinning_kept, 2, 2)
				unknown = stringResource(Res.string.notice_unknown)
			}

			waitForIdle()

			assertEquals(weightsDifferMessage, weightsDiffer, "the topology refusal")
			assertEquals(skinnedMessage, skinned, "the Generate Mesh skip, with its two counts")
			assertEquals(skinningKeptMessage, skinningKept, "the import's unmerged chains, with their count")
			assertNotEquals(unknown, weightsDiffer, "probe sanity: not the generic message")
			assertNotEquals(unknown, skinned)
			assertNotEquals(unknown, skinningKept)
			assertNotEquals("", unknown, "probe sanity: the resources loaded")
		}

	/** Each reason Subdivide leaves a mesh as it is has a message of its own, and the limit shows in the two about it. */
	@Test
	fun theSubdivideRefusalsReadTheirOwnMessages() =
		runComposeUiTest {
			var tooManyVertices = ""
			var tooManyTogether = ""
			var outOfReach = ""
			var unknown = ""

			setContent {
				tooManyVertices = noticeText("notice.modifier.subdivide.tooManyVertices", listOf("37"))
				tooManyTogether = noticeText("notice.modifier.subdivide.tooManyVerticesTogether", listOf("37"))
				outOfReach = noticeText("notice.modifier.subdivide.outOfReach")
				unknown = stringResource(Res.string.notice_unknown)
			}

			waitForIdle()

			assertTrue("37" in tooManyVertices, tooManyVertices)
			assertTrue("37" in tooManyTogether, tooManyTogether)
			assertEquals(4, setOf(tooManyVertices, tooManyTogether, outOfReach, unknown).size, "$tooManyVertices / $tooManyTogether / $outOfReach")
		}

	/** A count of one reads its own form in English, and Japanese has a single form for every count. */
	@Test
	fun aCountPicksTheFormOfTheUiLanguage() =
		runComposeUiTest {
			val systemLocale = Locale.getDefault()
			var languageTag by mutableStateOf("en")
			var one = ""
			var two = ""

			try {
				setContent {
					ProvideAppLocale(languageTag) {
						one = noticeText("notice.clipboard.cut", listOf("1"))
						two = noticeText("notice.clipboard.cut", listOf("2"))
					}
				}

				waitForIdle()
				assertTrue("1" in one && "2" in two, "each form keeps its number: $one / $two")
				assertNotEquals(one.replace("1", "2"), two, "the two English forms differ in more than the number")

				languageTag = "ja"
				waitForIdle()
				assertEquals(one.replace("1", "2"), two, "the Japanese form is the same for both")
			} finally {
				Locale.setDefault(systemLocale)
			}
		}

	/** Each of a notice's two counts picks the form of its own sentence, and the UI language sets the gap between the two. */
	@Test
	fun twoCountsReadAsTwoSentences() =
		runComposeUiTest {
			val systemLocale = Locale.getDefault()
			var languageTag by mutableStateOf("en")
			var oneThenTwo = ""
			var twoThenOne = ""
			var generated = emptyList<String>()
			var skipped = emptyList<String>()

			try {
				setContent {
					ProvideAppLocale(languageTag) {
						oneThenTwo = noticeText("notice.mesh.generatedWithSkips", listOf("1", "2"))
						twoThenOne = noticeText("notice.mesh.generatedWithSkips", listOf("2", "1"))
						generated = listOf(1, 2).map { count -> pluralStringResource(Res.plurals.notice_mesh_generated, count, count) }
						skipped = listOf(1, 2).map { count -> pluralStringResource(Res.plurals.notice_mesh_generated_with_skips, count, count) }
					}
				}

				waitForIdle()
				assertEquals("${generated[0]}  ${skipped[1]}", oneThenTwo, "one mesh, two skipped")
				assertEquals("${generated[1]}  ${skipped[0]}", twoThenOne, "two meshes, one skipped")
				assertNotEquals(skipped[0].replace("1", "2"), skipped[1], "the two English forms differ in more than the number")

				languageTag = "ja"
				waitForIdle()
				assertEquals(generated[0] + skipped[1], oneThenTwo, "Japanese puts no gap between sentences")
			} finally {
				Locale.setDefault(systemLocale)
			}
		}

	/** Every notice of two sentences shows each count it is handed, and no two read the same. */
	@Test
	fun everyNoticeOfTwoSentencesShowsItsCounts() =
		runComposeUiTest {
			val systemLocale = Locale.getDefault()
			val counts = listOf("37", "41", "53", "67")
			val shownCounts =
				mapOf(
					"notice.mesh.generatedWithSkips" to 2,
					"notice.mesh.generatedCoarser" to 2,
					"notice.mesh.generatedRefit" to 2,
					"notice.mesh.pinnedWithoutRoom" to 2,
					"notice.mesh.overBudget" to 2,
					"notice.mesh.gluedThroughout" to 2,
					"notice.mesh.skinned" to 2,
					"notice.clipboard.pastedWithoutLinks" to 2,
					"notice.clipboard.pastedWithoutUncopied" to 2,
					"notice.clipboard.pastedTooLarge" to 2,
					"notice.clipboard.pastedNotes" to 2,
					"notice.clipboard.pastedKeysInRange" to 2,
					"notice.clipboard.pastedKeysThatFit" to 2,
					"notice.clipboard.pastedVerticesOutsideArt" to 2,
					"notice.clipboard.pastedVerticesGlueOffFaces" to 2,
					"notice.reload.outgrown" to 4,
					"notice.match.outgrown" to 2,
					"notice.replace.outgrown" to 3,
					"notice.relink.outgrown" to 0,
					"notice.lattice.resampled" to 0,
					"notice.lattice.resampledChildrenMoved" to 1,
				)
			var languageTag by mutableStateOf("en")
			var messages = emptyMap<String, String>()
			var pastMeshEdges = ""

			try {
				setContent {
					ProvideAppLocale(languageTag) {
						messages = shownCounts.mapValues { (messageKey, shownCount) -> noticeText(messageKey, counts.take(shownCount)) }
						pastMeshEdges = stringResource(Res.string.notice_layers_past_mesh_edges)
					}
				}

				for (tag in listOf("en", "ja")) {
					languageTag = tag
					waitForIdle()

					for ((messageKey, message) in messages) {
						assertEquals(counts.take(shownCounts.getValue(messageKey)), counts.filter { count -> count in message }, "$tag $messageKey: $message")
						assertEquals(messageKey.endsWith(".outgrown"), message.endsWith(pastMeshEdges), "$tag $messageKey: $message")
					}

					assertEquals(messages.size, messages.values.distinct().size, "$tag: ${messages.values}")
				}
			} finally {
				Locale.setDefault(systemLocale)
			}
		}

	/** Bind notices format their counts, and the method parameter and choices resolve to distinct labels. */
	@Test
	fun theBindReadsItsOwnNoticesAndStripRow() =
		runComposeUiTest {
			val counted = listOf("notice.bind.noMesh", "notice.bind.notDrawn", "notice.bind.bonesLeftOut", "notice.bind.warpsWithNoBone", "notice.bind.blendShapes")
			val methodRow = bindParameters(BindMethod.Automatic, WEIGHT_LIMIT_DEFAULT).filterIsInstance<OperatorParameter.ChoiceParameter>().single()
			var messages = emptyList<String>()
			var several = ""
			var unknown = ""
			var rowLabels = emptyList<String>()

			setContent {
				messages = counted.map { messageKey -> noticeText(messageKey, listOf("37")) }
				several = noticeText("notice.bind.notes", emptyList())
				unknown = stringResource(Res.string.notice_unknown)
				rowLabels = (listOf(methodRow.labelKey) + methodRow.choices.map { choice -> assertNotNull(choice.labelKey) }).map { labelKey -> operatorParameterLabel(labelKey) }
			}

			waitForIdle()

			assertTrue(messages.all { message -> "37" in message }, "each says how many: $messages")
			assertEquals(counted.size, messages.distinct().size, "and what: $messages")
			assertTrue(several.isNotEmpty() && several != unknown && several !in messages)
			assertEquals(1 + BindMethod.entries.size, rowLabels.distinct().size, "$rowLabels")
			assertTrue(rowLabels.none { label -> label.isEmpty() || label == methodRow.labelKey || methodRow.choices.any { choice -> choice.labelKey == label } }, "$rowLabels")
		}

	/** Weight notices interpolate the deformer name, and weight edits and strip rows resolve to distinct labels. */
	@Test
	fun theWeightEditsReadTheirOwnNoticeHistoryLabelsAndStripRows() =
		runComposeUiTest {
			val drawableId = DrawableId("strip")
			val deformerId = DeformerId("bone")
			val weightTools = listOf(WeightTool.Normalize, WeightTool.Invert(), WeightTool.Clean(), WeightTool.Quantize(), WeightTool.Levels(), WeightTool.Smooth())
			val changes =
				listOf(
					WeightChange.AddGroup(drawableId, deformerId),
					WeightChange.RemoveGroup(drawableId, deformerId),
					WeightChange.Assign(drawableId, VertexGroupRef.ParentShare),
					WeightChange.RemoveFromGroup(drawableId, deformerId),
					WeightChange.RemoveFromAllGroups(listOf(drawableId)),
					WeightChange.NormalizeAll(listOf(drawableId)),
					WeightChange.LimitTotal(listOf(drawableId)),
					WeightChange.Bind(listOf(drawableId)),
					WeightChange.Automatic(listOf(drawableId)),
					WeightChange.RemoveAllGroups(listOf(drawableId)),
				) + weightTools.map { tool -> WeightChange.Rework(listOf(drawableId), tool) }
			val toolRows = weightTools.flatMap { tool -> weightToolParameters(tool, WeightSubset.ActiveGroup) }.distinctBy { row -> row.key }
			val subsetKeys = toolRows.filterIsInstance<OperatorParameter.ChoiceParameter>().single().choices.map { choice -> assertNotNull(choice.labelKey) }
			var notDrawn = ""
			var notDrawnMessage = ""
			var notDrawnOther = ""
			var outOfReach = ""
			var outOfReachMessage = ""
			var unknownLabel = ""
			var labels = emptyList<String>()
			var rowLabels = emptyList<String>()
			var rowTexts = emptyList<String>()
			var toolRowLabels = emptyMap<String, String>()
			var subsetLabels = emptyList<String>()

			setContent {
				notDrawn = noticeText("notice.weights.groupNotDrawn", listOf("Tail Warp"))
				notDrawnMessage = stringResource(Res.string.notice_weights_group_not_drawn, "Tail Warp")
				notDrawnOther = noticeText("notice.weights.groupNotDrawn", listOf("Another"))
				outOfReach = noticeText("notice.weights.groupOutOfReach", listOf("Tail Warp"))
				outOfReachMessage = stringResource(Res.string.notice_weights_group_out_of_reach, "Tail Warp")
				unknownLabel = stringResource(Res.string.history_unknown)
				labels = changes.map { change -> changeLabel(change.labelKey) }
				rowLabels = listOf(WeightParameterKeys.WEIGHT, WeightParameterKeys.LIMIT, WeightParameterKeys.LOCK_ACTIVE).map { labelKey -> operatorParameterLabel(labelKey) }
				toolRowLabels = toolRows.associate { row -> row.key to operatorParameterLabel(row.labelKey) }
				subsetLabels = subsetKeys.map { labelKey -> operatorParameterLabel(labelKey) }
				rowTexts = listOf(stringResource(Res.string.weights_options_weight), stringResource(Res.string.weights_options_limit), stringResource(Res.string.weights_options_lock_active))
			}

			waitForIdle()

			assertEquals(notDrawnMessage, notDrawn)
			assertTrue("Tail Warp" in notDrawn, "the notice names the deformer")
			assertNotEquals(notDrawn, notDrawnOther, "and names whichever it is handed")
			assertEquals(outOfReachMessage, outOfReach)
			assertTrue("Tail Warp" in outOfReach)
			assertEquals(changes.size, labels.size)
			assertTrue(labels.none { label -> label == unknownLabel || label.isEmpty() }, "every weight edit has a label: $labels")
			assertEquals(labels.size, labels.distinct().size, "and no two share one: $labels")
			assertEquals(rowTexts, rowLabels, "Weight, Limit, and Lock Active each read their own label")
			assertEquals(rowLabels.size, rowLabels.distinct().size, "and no two share one: $rowLabels")
			assertTrue(toolRowLabels.none { (key, label) -> label == key || label.isEmpty() }, "every row of a tool has a label: $toolRowLabels")
			assertEquals(toolRowLabels.size, toolRowLabels.values.distinct().size, "and no two share one: $toolRowLabels")
			assertTrue(subsetLabels.none { label -> label in subsetKeys } && subsetLabels.distinct().size == 2, "as has each choice of groups: $subsetLabels")
		}

	/** Verifies each modifier edit resolves to a distinct History label. */
	@Test
	fun eachModifierEditReadsItsOwnHistoryLabel() =
		runComposeUiTest {
			val owner = ModifierOwner.Drawable(DrawableId("a"))
			val modifierId = ModifierId("subdivide")
			val changes =
				listOf(
					ModifierChange.Add(owner, modifierId),
					ModifierChange.Remove(owner, modifierId),
					ModifierChange.Rename(owner, modifierId, "Name"),
					ModifierChange.Move(owner, modifierId, 0),
					ModifierChange.Switch(owner, modifierId, ModifierUse.Viewport, isOn = false),
					ModifierChange.Switch(owner, modifierId, ModifierUse.Export, isOn = false),
					ModifierChange.SetSetting(owner, modifierId, "levels"),
				)
			var labels = emptyList<String>()
			var labelTexts = emptyList<String>()

			setContent {
				labels = changes.map { change -> changeLabel(change.labelKey) }
				labelTexts =
					listOf(
						stringResource(Res.string.history_modifier_add),
						stringResource(Res.string.history_modifier_remove),
						stringResource(Res.string.history_modifier_rename),
						stringResource(Res.string.history_modifier_move),
						stringResource(Res.string.history_modifier_viewport),
						stringResource(Res.string.history_modifier_export),
						stringResource(Res.string.history_modifier_setting),
					)
			}

			waitForIdle()

			assertEquals(labelTexts, labels)
			assertEquals(labels.size, labels.distinct().size, "no two share one: $labels")
		}

	/** Object clipboard notices and History labels resolve to distinct localized strings. */
	@Test
	fun theClipboardReadsItsOwnNoticesAndHistoryLabels() =
		runComposeUiTest {
			var shown = emptyList<String>()
			var messages = emptyList<String>()
			var labels = emptyList<String>()
			var labelTexts = emptyList<String>()

			setContent {
				shown =
					listOf(
						noticeText("notice.clipboard.cut", listOf("3")),
						noticeText("notice.clipboard.copied", listOf("3")),
						noticeText("notice.clipboard.pasted", listOf("3")),
						noticeText("notice.clipboard.pastedWithoutLinks", listOf("3", "2")),
						noticeText("notice.clipboard.pastedWithoutUncopied", listOf("3", "2")),
						noticeText("notice.clipboard.pastedTooLarge", listOf("3", "2")),
						noticeText("notice.clipboard.pastedNotes", listOf("3", "2")),
						noticeText("notice.clipboard.superseded", emptyList()),
						noticeText("notice.clipboard.bakedAtlas", emptyList()),
						noticeText("notice.clipboard.pageArt", emptyList()),
						noticeText("notice.clipboard.unreadableArt", listOf("3")),
						noticeText("notice.edit.boneCopyNeedsWhole"),
					)
				messages =
					listOf(
						pluralStringResource(Res.plurals.notice_clipboard_cut, 3, 3),
						pluralStringResource(Res.plurals.notice_clipboard_copied, 3, 3),
						pluralStringResource(Res.plurals.notice_clipboard_pasted, 3, 3),
						twoSentences(pluralStringResource(Res.plurals.notice_clipboard_pasted, 3, 3), pluralStringResource(Res.plurals.notice_clipboard_pasted_without_links, 2, 2)),
						twoSentences(pluralStringResource(Res.plurals.notice_clipboard_pasted, 3, 3), pluralStringResource(Res.plurals.notice_clipboard_pasted_without_uncopied, 2, 2)),
						twoSentences(pluralStringResource(Res.plurals.notice_clipboard_pasted, 3, 3), pluralStringResource(Res.plurals.notice_clipboard_pasted_too_large, 2, 2)),
						twoSentences(pluralStringResource(Res.plurals.notice_clipboard_pasted, 3, 3), pluralStringResource(Res.plurals.notice_clipboard_pasted_notes, 2, 2)),
						stringResource(Res.string.notice_clipboard_superseded),
						stringResource(Res.string.notice_clipboard_baked_atlas),
						stringResource(Res.string.notice_clipboard_page_art),
						pluralStringResource(Res.plurals.notice_clipboard_unreadable_art, 3, 3),
						stringResource(Res.string.notice_edit_bone_copy_needs_whole),
					)
				labels = listOf(changeLabel(ClipboardChange.Cut(emptyList()).labelKey), changeLabel(ClipboardChange.Paste(emptyList()).labelKey))
				labelTexts = listOf(stringResource(Res.string.history_object_cut), stringResource(Res.string.history_object_paste))
			}

			waitForIdle()

			assertEquals(messages, shown)
			assertEquals(12, messages.distinct().size)
			assertEquals(labelTexts, labels)
		}

	@Test
	fun theVertexClipboardNoticesAndHistoryLabelReadTheirOwnTexts() =
		runComposeUiTest {
			var shown = emptyList<String>()
			var texts = emptyList<String>()

			setContent {
				shown =
					listOf(
						noticeText("notice.clipboard.copiedVertices", listOf("3")),
						noticeText("notice.clipboard.pastedVertices", listOf("3")),
						noticeText("notice.clipboard.pastedVerticesOutsideArt", listOf("3", "2")),
						noticeText("notice.clipboard.pastedVerticesGlueOffFaces", listOf("3", "2")),
						noticeText("notice.clipboard.noFacesToPasteOnto"),
						noticeText("notice.clipboard.verticesNotDrawn"),
						changeLabel(MeshChange.TopologyEdit(DrawableId("a"), "change.mesh.paste").labelKey),
					)
				texts =
					listOf(
						pluralStringResource(Res.plurals.notice_clipboard_copied_vertices, 3, 3),
						pluralStringResource(Res.plurals.notice_clipboard_pasted_vertices, 3, 3),
						twoSentences(pluralStringResource(Res.plurals.notice_clipboard_pasted_vertices, 3, 3), pluralStringResource(Res.plurals.notice_clipboard_pasted_vertices_outside_art, 2, 2)),
						twoSentences(pluralStringResource(Res.plurals.notice_clipboard_pasted_vertices, 3, 3), pluralStringResource(Res.plurals.notice_clipboard_pasted_vertices_glue_off_faces, 2, 2)),
						stringResource(Res.string.notice_clipboard_no_faces_to_paste_onto),
						stringResource(Res.string.notice_clipboard_vertices_not_drawn),
						stringResource(Res.string.history_mesh_paste),
					)
			}

			waitForIdle()

			assertEquals(texts, shown)
			assertEquals(7, texts.distinct().size)
		}

	@Test
	fun theDefaultFormNoticesAndHistoryLabelsReadTheirOwnTexts() =
		runComposeUiTest {
			val warps = listOf(DeformerId("w"))
			var shown = emptyList<String>()
			var texts = emptyList<String>()

			setContent {
				shown =
					listOf(
						noticeText("notice.defaultForm.set", listOf("3")),
						noticeText("notice.defaultForm.alreadySet"),
						noticeText("notice.defaultForm.nothingToSet"),
						noticeText("notice.defaultForm.nothingSelected"),
						noticeText("notice.defaultForm.alreadyReset"),
						noticeText("notice.defaultForm.alreadyUvShape"),
						noticeText("notice.defaultForm.noUvShape", listOf("4")),
						changeLabel(MeshChange.SetDefaultForm(emptyList(), warps).labelKey),
						changeLabel(MeshChange.TransformVertices(emptyMap(), ElementEditKind.ResetToDefault).labelKey),
						changeLabel(MeshChange.TransformVertices(emptyMap(), ElementEditKind.ResetToUvShape).labelKey),
						changeLabel(DeformerChange.ReshapeLattice(warps, ElementEditKind.ResetToDefault).labelKey),
						changeLabel(DeformerChange.PoseLattice(warps, ElementEditKind.ResetToDefault).labelKey),
					)
				texts =
					listOf(
						pluralStringResource(Res.plurals.notice_default_form_set, 3, 3),
						stringResource(Res.string.notice_default_form_already_set),
						stringResource(Res.string.notice_default_form_nothing_to_set),
						stringResource(Res.string.notice_default_form_nothing_selected),
						stringResource(Res.string.notice_default_form_already_reset),
						stringResource(Res.string.notice_default_form_already_uv_shape),
						pluralStringResource(Res.plurals.notice_default_form_no_uv_shape, 4, 4),
						stringResource(Res.string.history_default_form_set),
						stringResource(Res.string.history_mesh_reset_to_default),
						stringResource(Res.string.history_mesh_reset_to_uv_shape),
						stringResource(Res.string.history_lattice_reset_to_default),
						stringResource(Res.string.history_pose_reset_to_default),
					)
			}

			waitForIdle()

			assertEquals(texts, shown)
			assertTrue("3" in shown.first(), "the notice says how many")
			assertEquals(texts.size, texts.distinct().size)
		}

	@Test
	fun aPasteOfObjectsAndOneOfVerticesReadTheirOwnStripRows() =
		runComposeUiTest {
			val rows = (objectPasteParameters(MatchingParameters.UseDocuments) + vertexPasteParameters(ExistingMesh.Keep)).filterIsInstance<OperatorParameter.ChoiceParameter>()
			var shown = emptyList<String>()
			var texts = emptyList<String>()

			setContent {
				shown = rows.flatMap { row -> listOf(row.labelKey) + row.choices.map { choice -> assertNotNull(choice.labelKey) } }.map { labelKey -> operatorParameterLabel(labelKey) }
				texts =
					listOf(
						stringResource(Res.string.paste_objects_options_matching),
						stringResource(Res.string.paste_objects_matching_use_own),
						stringResource(Res.string.paste_objects_matching_add),
						stringResource(Res.string.paste_vertices_options_existing),
						stringResource(Res.string.paste_vertices_existing_keep),
						stringResource(Res.string.paste_vertices_existing_replace),
					)
			}

			waitForIdle()

			assertEquals(texts, shown)
			assertEquals(6, texts.distinct().size)
		}

	/** Joins two sentences the way the UI language does. */
	@Composable
	private fun twoSentences(first: String, second: String): String = stringResource(Res.string.notice_two_sentences, first, second)
}