package org.umamo.ui.workspace.spaces.parameters

import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterGroupId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the pure Parameters-panel row model: every parameter has a row, flat ones included; link pairs fold
 * into 2D pads (the vertical member is never emitted on its own); group boundaries flush runs; and the
 * link-candidate rules - the candidate is the run's immediately-next parameter, refused when it is absent or
 * when either side already belongs to a link.
 */
class ParameterRowsTest {
	private val angleX = ParameterId("ParamAngleX")
	private val angleY = ParameterId("ParamAngleY")
	private val angleZ = ParameterId("ParamAngleZ")
	private val breath = ParameterId("ParamBreath")

	/**
	 * A parameter over -1..1, or a flat one at 0 when [flat] is set.
	 *
	 * @param ParameterId id   The parameter id.
	 * @param Boolean     flat Whether the range has zero width.
	 * @return Parameter The fixture parameter.
	 */
	private fun parameter(id: ParameterId, flat: Boolean = false): Parameter =
		Parameter(id, id.raw, min = if (flat) 0f else -1f, max = if (flat) 0f else 1f, default = 0f)

	/**
	 * An animatable parameter whose display name differs from its id - what the search tests need to tell
	 * a name match from an id match.
	 *
	 * @param ParameterId id   The parameter id.
	 * @param String      name The display name.
	 * @return Parameter The fixture parameter.
	 */
	private fun named(id: ParameterId, name: String): Parameter = Parameter(id, name, min = -1f, max = 1f, default = 0f)

	/**
	 * A drawable-less model holding just [parameters], [links], and an optional group [tree].
	 *
	 * @param List parameters The parameters in document order.
	 * @param List links      The parameter links.
	 * @param List tree       The group tree (empty = the flat fallback).
	 * @return PuppetModel The fixture model.
	 */
	private fun model(
		parameters: List<Parameter>,
		links: List<ParameterLink> = emptyList(),
		tree: List<ParameterNode> = emptyList(),
	): PuppetModel =
		PuppetModel(
			parameters = parameters,
			parts = emptyList(),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			parameterLinks = links,
			parameterTree = tree,
		)

	/**
	 * The rows the panel would render for [puppet] with every group expanded as saved.
	 *
	 * @param PuppetModel puppet The fixture model.
	 * @return List<ParameterRow> The built rows.
	 */
	private fun rowsOf(puppet: PuppetModel): List<ParameterRow> =
		buildParameterRows(puppet, buildLinkInfo(puppet), puppet.parameters.associateBy { it.id }, expanded = emptyMap())

	/**
	 * The rows the panel would render for [puppet] under the "affects selection" filter set [visible].
	 *
	 * @param PuppetModel puppet  The fixture model.
	 * @param Set         visible The visible-parameter filter set.
	 * @return List<ParameterRow> The filtered rows.
	 */
	private fun filteredRowsOf(puppet: PuppetModel, visible: Set<ParameterId>): List<ParameterRow> =
		buildParameterRows(puppet, buildLinkInfo(puppet), puppet.parameters.associateBy { it.id }, expanded = emptyMap(), visibleParamIds = visible)

	/** A linked pair folds into one Pair2D and its vertical member is never emitted as a Single. */
	@Test
	fun linkedPairFoldsIntoPad() {
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY), parameter(breath)),
				links = listOf(ParameterLink(angleX, angleY)),
			)
		val rows = rowsOf(puppet)
		assertEquals(2, rows.size)
		val pad = rows[0] as ParameterRow.Pair2D
		assertEquals(angleX, pad.horizontal.id)
		assertEquals(angleY, pad.vertical.id)
		assertTrue(rows.none { row -> row is ParameterRow.Single && row.parameter.id == angleY })
	}

	/** In the flat fallback, adjacent unlinked parameters are link candidates of each other. */
	@Test
	fun adjacentUnlinkedParametersAreCandidates() {
		val puppet = model(parameters = listOf(parameter(angleX), parameter(angleY)))
		val rows = rowsOf(puppet)
		assertEquals(angleY, (rows[0] as ParameterRow.Single).linkCandidateId)
		assertNull((rows[1] as ParameterRow.Single).linkCandidateId, "the last parameter has nothing below to link")
	}

	/** A flat parameter has a row like any other, and links like any other, so its range can be widened again. */
	@Test
	fun aFlatParameterHasARowAndIsACandidate() {
		val puppet = model(parameters = listOf(parameter(angleX), parameter(angleY, flat = true)))
		val rows = rowsOf(puppet)
		assertEquals(listOf(angleX, angleY), rows.map { row -> (row as ParameterRow.Single).parameter.id })
		assertEquals(angleY, (rows[0] as ParameterRow.Single).linkCandidateId)
	}

	/** A parameter whose next neighbour already belongs to a link gets no candidate. */
	@Test
	fun nextAlreadyLinkedIsNoCandidate() {
		val puppet =
			model(
				parameters = listOf(parameter(breath), parameter(angleX), parameter(angleY)),
				links = listOf(ParameterLink(angleX, angleY)),
			)
		val rows = rowsOf(puppet)
		assertNull((rows[0] as ParameterRow.Single).linkCandidateId, "the neighbour is a link's horizontal member")
	}

	/** A link with a flat member folds into a pad like any other, so it can still be unlinked, and its neighbour offers no link onto it. */
	@Test
	fun aLinkWithAFlatMemberFoldsIntoAPad() {
		val puppet =
			model(
				parameters = listOf(parameter(breath), parameter(angleX), parameter(angleY, flat = true)),
				links = listOf(ParameterLink(angleX, angleY)),
			)
		val rows = rowsOf(puppet)
		assertEquals(2, rows.size)
		assertNull((rows[0] as ParameterRow.Single).linkCandidateId, "the neighbour is a link's horizontal member")
		val pad = rows[1] as ParameterRow.Pair2D
		assertEquals(angleX, pad.horizontal.id)
		assertEquals(angleY, pad.vertical.id)
	}

	/** A link naming a missing parameter makes no pad: the member that exists keeps its slider row, and offers no second link. */
	@Test
	fun aLinkToAMissingParameterHidesNoRow() {
		val puppet = model(parameters = listOf(parameter(angleY), parameter(breath)), links = listOf(ParameterLink(angleX, angleY)))
		val rows = rowsOf(puppet)
		assertEquals(listOf(angleY, breath), rows.map { row -> (row as ParameterRow.Single).parameter.id })
		assertNull((rows[0] as ParameterRow.Single).linkCandidateId, "the member is still occupied by its link")
	}

	/** A group whose only parameter is flat still shows under a filter that keeps that parameter. */
	@Test
	fun filterKeepsAGroupHoldingOnlyAFlatParameter() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY, flat = true)),
				tree =
					listOf(
						ParameterNode.Param(angleX),
						ParameterNode.Group(groupId, "Group", initiallyOpen = true, children = listOf(ParameterNode.Param(angleY))),
					),
			)
		val rows = filteredRowsOf(puppet, setOf(angleY))
		assertEquals(2, rows.size)
		assertEquals("group:group1", rowKey(rows[0]))
		assertEquals(angleY, (rows[1] as ParameterRow.Single).parameter.id)
	}

	/** A group boundary flushes the run: candidacy never crosses groups, and the header row lands between. */
	@Test
	fun groupBoundaryBreaksCandidacy() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY)),
				tree =
					listOf(
						ParameterNode.Param(angleX),
						ParameterNode.Group(groupId, "Group", initiallyOpen = true, children = listOf(ParameterNode.Param(angleY))),
					),
			)
		val rows = rowsOf(puppet)
		assertEquals(3, rows.size)
		assertNull((rows[0] as ParameterRow.Single).linkCandidateId, "the next parameter sits across a group boundary")
		assertEquals("group:group1", rowKey(rows[1]))
		assertEquals(1, (rows[2] as ParameterRow.Single).depth)
	}

	/** Row keys are unique across a mixed list of groups, sliders, and pads. */
	@Test
	fun rowKeysAreUniqueAcrossKinds() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY), parameter(angleZ), parameter(breath)),
				links = listOf(ParameterLink(angleX, angleY)),
				tree =
					listOf(
						ParameterNode.Param(angleX),
						ParameterNode.Param(angleY),
						ParameterNode.Param(angleZ),
						ParameterNode.Group(groupId, "Group", initiallyOpen = true, children = listOf(ParameterNode.Param(breath))),
					),
			)
		val rows = rowsOf(puppet)
		val keys = rows.map { row -> rowKey(row) }
		assertEquals(keys.size, keys.toSet().size, "every row key must be unique")
	}

	/** The filter keeps only the sliders whose parameter is in the visible set. */
	@Test
	fun filterKeepsOnlyVisibleSingles() {
		val puppet = model(parameters = listOf(parameter(angleX), parameter(angleY), parameter(angleZ)))
		val rows = filteredRowsOf(puppet, setOf(angleY))
		assertEquals(1, rows.size)
		assertEquals(angleY, (rows[0] as ParameterRow.Single).parameter.id)
	}

	/** A pad survives the filter when EITHER of its axes is visible (it is one control). */
	@Test
	fun filterKeepsPadWhenEitherMemberVisible() {
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY), parameter(breath)),
				links = listOf(ParameterLink(angleX, angleY)),
			)
		// Only the vertical member (angleY) is visible; the pad still shows, and the unrelated breath drops.
		val rows = filteredRowsOf(puppet, setOf(angleY))
		assertEquals(1, rows.size)
		assertEquals(angleX, (rows[0] as ParameterRow.Pair2D).horizontal.id)
	}

	/** A group whose every child is filtered out is dropped - no empty header. */
	@Test
	fun filterDropsEmptyGroup() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY)),
				tree =
					listOf(
						ParameterNode.Param(angleX),
						ParameterNode.Group(groupId, "Group", initiallyOpen = true, children = listOf(ParameterNode.Param(angleY))),
					),
			)
		// Only angleX is visible; the group holds only angleY, so it vanishes rather than showing empty.
		val rows = filteredRowsOf(puppet, setOf(angleX))
		assertEquals(1, rows.size)
		assertEquals(angleX, (rows[0] as ParameterRow.Single).parameter.id)
		assertTrue(rows.none { row -> row is ParameterRow.GroupHeader })
	}

	/** The group being named keeps its header through a filter that leaves it nothing to show. */
	@Test
	fun filterKeepsTheGroupBeingNamed() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY)),
				tree =
					listOf(
						ParameterNode.Group(groupId, "Group", initiallyOpen = true, children = listOf(ParameterNode.Param(angleY))),
						ParameterNode.Param(angleX),
					),
			)
		val rows =
			buildParameterRows(
				puppet,
				buildLinkInfo(puppet),
				puppet.parameters.associateBy { it.id },
				expanded = emptyMap(),
				visibleParamIds = setOf(angleX),
				namingGroupId = groupId,
			)
		assertEquals(2, rows.size)
		assertEquals(groupId, (rows[0] as ParameterRow.GroupHeader).groupId)
		assertEquals(angleX, (rows[1] as ParameterRow.Single).parameter.id, "the filter still holds for the group's own rows")
	}

	/** A group being named inside another brings the outer header with it, or it would have nowhere to show. */
	@Test
	fun filterKeepsTheGroupsAroundTheOneBeingNamed() {
		val outerId = ParameterGroupId("outer")
		val innerId = ParameterGroupId("inner")
		val besideId = ParameterGroupId("beside")
		val puppet =
			model(
				parameters = listOf(parameter(angleX)),
				tree =
					listOf(
						ParameterNode.Group(
							outerId,
							"Outer",
							initiallyOpen = true,
							children = listOf(ParameterNode.Group(innerId, "Inner", initiallyOpen = true, children = emptyList())),
						),
						ParameterNode.Group(besideId, "Beside", initiallyOpen = true, children = emptyList()),
						ParameterNode.Param(angleX),
					),
			)
		val rows =
			buildParameterRows(
				puppet,
				buildLinkInfo(puppet),
				puppet.parameters.associateBy { it.id },
				expanded = emptyMap(),
				visibleParamIds = setOf(angleX),
				namingGroupId = innerId,
			)
		assertEquals(listOf(outerId, innerId), rows.filterIsInstance<ParameterRow.GroupHeader>().map { header -> header.groupId })
		assertEquals(1, (rows[1] as ParameterRow.GroupHeader).depth)
	}

	/** With no filter on, the group being named changes nothing: every group shows already. */
	@Test
	fun theGroupBeingNamedChangesNothingUnfiltered() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX)),
				tree = listOf(ParameterNode.Group(groupId, "Group", initiallyOpen = true, children = emptyList()), ParameterNode.Param(angleX)),
			)
		val parameterById = puppet.parameters.associateBy { it.id }
		assertEquals(
			buildParameterRows(puppet, buildLinkInfo(puppet), parameterById, expanded = emptyMap()),
			buildParameterRows(puppet, buildLinkInfo(puppet), parameterById, expanded = emptyMap(), namingGroupId = groupId),
		)
	}

	/** The header search matches a parameter's display name, case-insensitively. */
	@Test
	fun searchMatchesDisplayName() {
		val puppet = model(parameters = listOf(named(angleX, "Head Turn"), named(breath, "Breathing")))
		assertEquals(setOf(angleX), parameterIdsMatching(puppet, "head"))
	}

	/** It matches the parameter id too, so a renamed row is still reachable by the axis a rigger knows. */
	@Test
	fun searchMatchesParameterId() {
		val puppet = model(parameters = listOf(named(angleX, "Head Turn"), named(breath, "Breathing")))
		assertEquals(setOf(angleX), parameterIdsMatching(puppet, "anglex"))
	}

	/** A query matching neither field yields an empty set, which filters the panel down to nothing. */
	@Test
	fun searchMissMatchesNothing() {
		val puppet = model(parameters = listOf(named(angleX, "Head Turn"), named(breath, "Breathing")))
		assertTrue(parameterIdsMatching(puppet, "eyelid").isEmpty())
	}

	/**
	 * A search renders a collapsed group open, so a match inside it is reachable - without touching the
	 * fold state the rigger set (the same map still says closed).
	 */
	@Test
	fun forceExpandedOpensACollapsedGroup() {
		val groupId = ParameterGroupId("group1")
		val puppet =
			model(
				parameters = listOf(parameter(angleX), parameter(angleY)),
				tree =
					listOf(
						ParameterNode.Param(angleX),
						ParameterNode.Group(groupId, "Group", initiallyOpen = false, children = listOf(ParameterNode.Param(angleY))),
					),
			)
		val folded = mapOf(groupId to false)
		val closedRows = buildParameterRows(puppet, buildLinkInfo(puppet), puppet.parameters.associateBy { it.id }, expanded = folded)
		assertTrue(closedRows.none { row -> row is ParameterRow.Single && row.parameter.id == angleY }, "the group is closed")
		val searchingRows =
			buildParameterRows(puppet, buildLinkInfo(puppet), puppet.parameters.associateBy { it.id }, expanded = folded, forceExpanded = true)
		assertTrue(searchingRows.any { row -> row is ParameterRow.Single && row.parameter.id == angleY }, "the search opens it")
		assertTrue((searchingRows.first { row -> row is ParameterRow.GroupHeader } as ParameterRow.GroupHeader).expanded)
		assertEquals(false, folded[groupId], "the rigger's own fold state is untouched")
	}
}