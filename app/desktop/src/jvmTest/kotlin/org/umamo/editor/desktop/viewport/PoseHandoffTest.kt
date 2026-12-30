package org.umamo.editor.desktop.viewport

import org.umamo.render.puppet.ModelUpdateKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests [poseFollowsHandoff] without a render thread. */
class PoseHandoffTest {
	@Test
	fun changedPoseInputsRebuildThePose() {
		assertTrue(poseFollowsHandoff(poseInputsChanged = true, modelUpdate = null))
		assertTrue(poseFollowsHandoff(poseInputsChanged = true, modelUpdate = ModelUpdateKind.PositionsOnly))
	}

	@Test
	fun aPositionsOnlyPushAloneKeepsThePose() {
		assertFalse(poseFollowsHandoff(poseInputsChanged = false, modelUpdate = ModelUpdateKind.PositionsOnly))
	}

	@Test
	fun aStructuralPushRebuildsThePose() {
		assertTrue(poseFollowsHandoff(poseInputsChanged = false, modelUpdate = ModelUpdateKind.Structural))
	}

	@Test
	fun nothingChangedKeepsThePose() {
		assertFalse(poseFollowsHandoff(poseInputsChanged = false, modelUpdate = null))
	}
}