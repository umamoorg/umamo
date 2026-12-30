package org.umamo.ui.workspace.export

import org.umamo.interop.ChannelDemotionCause
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.KeyformBundleRejection
import org.umamo.runtime.model.FormChannel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies localization coverage for [ExportNoticeReason] and [KeyformBundleRejection]: every case maps to a
 * distinct resource key whose placeholder count matches its supplied argument count.
 */
class ExportNoticeLabelsTest {
	/** Sample instance for each [ExportNoticeReason] subtype; values are arbitrary. */
	private val sampleReasons: List<ExportNoticeReason> =
		listOf(
			ExportNoticeReason.DrawableHasNoMesh,
			ExportNoticeReason.LatticeDepthFlattened(listOf("Face", "Hair")),
			ExportNoticeReason.BoneEnvelopesDropped(listOf("Shoulder", "Elbow")),
			ExportNoticeReason.LooseEdgesDropped(listOf("Tail", "Sleeve")),
			ExportNoticeReason.SkinEdgesDropped(listOf("Tail", "Sleeve")),
			ExportNoticeReason.SkinWeightsReduced(listOf("Tail", "Sleeve")),
			ExportNoticeReason.SkinGlueWeakened(listOf("Tail", "Sleeve")),
			ExportNoticeReason.SkinReopensInPieces(listOf("Tail", "Sleeve")),
			ExportNoticeReason.DeformPathsDropped(listOf("Tail", "Sleeve")),
			ExportNoticeReason.ChannelDemotedToStatic(FormChannel.OPACITY, ChannelDemotionCause.ChannelCannotRefineOntoUnion),
			ExportNoticeReason.ChannelDemotedToStatic(FormChannel.OPACITY, ChannelDemotionCause.GeometryCannotRefineOntoChannelKeys),
			ExportNoticeReason.KeyformsDemotedToStatic(KeyformBundleRejection.KeysOutsideGeometrySpan),
			ExportNoticeReason.SketchPartIsNotRuntimeContent,
			ExportNoticeReason.HiddenPartOmittedByExportOption,
			ExportNoticeReason.HiddenDrawableOmittedByExportOption,
			ExportNoticeReason.VertexCountExceedsIndexWidth(70000, 65536),
			ExportNoticeReason.NoAtlasPageBound,
			ExportNoticeReason.ClippingMaskNotInExport(listOf("Mask01", "Mask02")),
			ExportNoticeReason.OffscreenMaskNotInExport,
			ExportNoticeReason.WarpDeformerHasNoLattice,
			ExportNoticeReason.RotationDeformerHasNoPivot,
			ExportNoticeReason.GlueNamesAnUnknownDrawable,
			ExportNoticeReason.IdTruncated(64, "Param01"),
			ExportNoticeReason.IdTruncatedAndDisambiguated(64, "Param01-2"),
			ExportNoticeReason.NoMatchingSourceToReconcile,
			ExportNoticeReason.ParameterKindChangeNotLowered,
			ExportNoticeReason.DeformerKindChangeNotLowered,
			ExportNoticeReason.DeformerEditNeedsWarpSource,
			ExportNoticeReason.DeformerEditNeedsRotationSource,
			ExportNoticeReason.TextureSourceRebindingIsEditorOnly,
			ExportNoticeReason.BaseGeometryVertexCountMismatch,
			ExportNoticeReason.NoUvsToReconcile,
			ExportNoticeReason.DeformerHasNoPartToMoveTo,
			ExportNoticeReason.StaticDrawOrderShadowedByKeyforms,
			ExportNoticeReason.CompositeStaticsShadowedByKeyforms,
			ExportNoticeReason.PartMasksFlattenToDrawables,
			ExportNoticeReason.NoSourceSetToCreateInto,
			ExportNoticeReason.CreatedEntityHasNoSourceYet,
			ExportNoticeReason.CreatedGroupIsNotInTheEditedTree,
			ExportNoticeReason.CreatedDrawableHasNoTextureSource,
			ExportNoticeReason.GluedDrawableHasNoSource,
			ExportNoticeReason.VertexCountExceedsEdgeTable(40000, 32767),
			ExportNoticeReason.GluedMeshHasNoUidTable,
			ExportNoticeReason.GluePairIndexesPastUidTable,
			ExportNoticeReason.KeyformCannotBundle(KeyformBundleRejection.KeysOutsideGeometrySpan),
			ExportNoticeReason.AxisParameterHasNoSource("ParamAngleX"),
			ExportNoticeReason.BlendShapeParameterHasNoSource("ParamSmile"),
			ExportNoticeReason.PhysicsNamesDeletedParameter(listOf("Hair Front", "Hair Back")),
			ExportNoticeReason.SidecarNamesUnwrittenParameters("rig.physics3.json", listOf("ParamGone")),
			ExportNoticeReason.SidecarNamesUnwrittenParts("rig.pose3.json", listOf("PartGone")),
			ExportNoticeReason.KeyformsWithoutBaseMesh,
			ExportNoticeReason.FractionalDrawOrderNotStorable,
			ExportNoticeReason.StaticGlueIntensityWithoutKeyforms,
			ExportNoticeReason.NoAuthoredWorldOrigin,
			ExportNoticeReason.NoRootParameterGroup,
			ExportNoticeReason.NoRootPart,
			ExportNoticeReason.NoParameterSourceSet,
			ExportNoticeReason.CombinedPairReordered("ParamAngleX", "ParamAngleY"),
			ExportNoticeReason.NoCanvasToReconcile,
			ExportNoticeReason.FractionalCanvasSizeNotStorable,
			ExportNoticeReason.NoTextureManagerToReconcile,
			ExportNoticeReason.NoTextureInputForDisplayMode,
			ExportNoticeReason.NoAtlasEntryToReconcile,
			ExportNoticeReason.AtlasPageNotRecomposed,
			ExportNoticeReason.AtlasTileMetadataNotReconcilable,
			ExportNoticeReason.AtlasTileRebindingNotLowered,
			ExportNoticeReason.SourceLayerBindingNotInExport("a.psd", "lyid:99"),
		)

	private val sampleRejections: List<KeyformBundleRejection> =
		listOf(
			KeyformBundleRejection.KeysOutsideGeometrySpan,
			KeyformBundleRejection.ChannelKeysWithoutGeometry,
			KeyformBundleRejection.KeysOutsideChannelSpan(FormChannel.OPACITY),
		)

	@Test
	fun everySampleCoversItsSealedHierarchy() {
		val declaredReasons = ExportNoticeReason::class.sealedSubclasses.map { it.simpleName }.toSet()
		val declaredRejections = KeyformBundleRejection::class.sealedSubclasses.map { it.simpleName }.toSet()
		// Guard against missing kotlin-reflect turning the sealedSubclasses checks into tautologies.
		assertTrue(declaredReasons.isNotEmpty(), "sealedSubclasses is empty; is kotlin-reflect missing?")
		assertTrue(declaredRejections.isNotEmpty(), "sealedSubclasses is empty; is kotlin-reflect missing?")

		assertEquals(
			declaredReasons,
			sampleReasons.map { reason -> reason::class.simpleName }.toSet(),
			"add the new ExportNoticeReason case to sampleReasons",
		)
		assertEquals(
			declaredRejections,
			sampleRejections.map { rejection -> rejection::class.simpleName }.toSet(),
			"add the new KeyformBundleRejection case to sampleRejections",
		)
	}

	@Test
	fun everyReasonMapsToADistinctSentence() {
		val resources = sampleReasons.map { reason -> exportNoticeReasonPhrase(reason).key }
		assertEquals(sampleReasons.size, resources.toSet().size, "two reasons share one sentence")

		val categoryResources =
			ExportEntityCategory.entries.map { category -> exportEntityCategoryLabelRes(category) }
		assertEquals(ExportEntityCategory.entries.size, categoryResources.toSet().size)
	}

	@Test
	fun everyPhraseSuppliesExactlyThePlaceholdersItsTemplateHas() {
		val placeholderCounts = placeholderCountsByKey()

		for (reason in sampleReasons) {
			val phrase = exportNoticeReasonPhrase(reason)
			val key = phrase.key
			assertEquals(
				placeholderCounts[key],
				phrase.arguments.size,
				"$key: template placeholders disagree with the arguments ${reason::class.simpleName} supplies",
			)
		}
	}

	/**
	 * Counts distinct `%N$` placeholders per key by parsing the default `strings.xml` directly; every form of a
	 * plural must hold the same ones.
	 *
	 * @return Map<String, Int> Placeholder count per resource key.
	 */
	private fun placeholderCountsByKey(): Map<String, Int> {
		val catalog = File("src/commonMain/composeResources/values/strings.xml")
		assertTrue(catalog.isFile, "the default string catalog is missing at ${catalog.absolutePath}")
		val text = catalog.readText()
		val counts = HashMap<String, Int>()
		val entryPattern = Regex("""<(string|plurals) name="([^"]+)">(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
		val formPattern = Regex("""<item [^>]*>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
		val placeholderPattern = Regex("""%(\d+)\$""")

		for (match in entryPattern.findAll(text)) {
			val (kind, key, body) = match.destructured
			val forms = if (kind == "plurals") formPattern.findAll(body).map { form -> form.groupValues[1] }.toList() else listOf(body)
			val formCounts = forms.map { form -> placeholderPattern.findAll(form).map { it.groupValues[1] }.toSet().size }
			assertEquals(1, formCounts.distinct().size, "$key: its forms hold different placeholders")
			counts[key] = formCounts.first()
		}

		return counts
	}
}