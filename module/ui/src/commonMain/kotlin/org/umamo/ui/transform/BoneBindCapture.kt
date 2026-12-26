package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.weight.BindDrawable
import org.umamo.edit.weight.BindFindings
import org.umamo.edit.weight.BindMethod
import org.umamo.edit.weight.BindPlaces
import org.umamo.edit.weight.bindTargets
import org.umamo.edit.weight.bindToBones
import org.umamo.edit.weight.runAutomaticWeights
import org.umamo.edit.weight.weightTargets
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.geometry.weight.WeightSegment
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.keyedOffsetsUnder
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.envelopeOrDefault
import org.umamo.storage.UmamoLog

/*
 * Binding the selected drawables to the selected bones and warps, and working out the weights of bound ones again.
 *
 * The weights are :edit's to work out, from where the default pose draws the art and the bones.  That takes the evaluator
 * :edit cannot see, so it is measured here and handed over as plain numbers.  Whatever a bind could not do as asked is
 * said here as well, as one notice near the cursor and a line for each case in the log.
 */

/**
 * What a bind reads of one model at the default pose, each thing measured when it is first asked for.  It holds on to the
 * model, so a rerun from the operation strip reads the numbers the first run did.
 *
 * @property PuppetModel model The model.
 */
private class BindMeasure(private val model: PuppetModel) {
	private val spaceByDeformer = HashMap<DeformerId, ParentSpaceMapping?>()
	private val bonePoses by lazy(LazyThreadSafetyMode.NONE) { captureBonePoses(model, model.deformers.filterIsInstance<Deformer.Rotation>().map { bone -> bone.id }) }

	/**
	 * A bone as the default pose draws it, with its envelope around it.
	 *
	 * @param DeformerId boneId The bone.
	 * @return WeightEnvelope? The envelope, or null for a bone the pose does not draw.
	 */
	fun envelopeOf(boneId: DeformerId): WeightEnvelope? {
		val pose = bonePoses[boneId] ?: return null
		val envelope = (model.deformerById[boneId] as? Deformer.Rotation)?.envelopeOrDefault ?: return null
		val drawnScale = pose.drawnScale.toDouble()

		return WeightEnvelope(
			segment = WeightSegment(pose.headWorldX.toDouble(), pose.headWorldZ.toDouble(), pose.tailWorldX.toDouble(), pose.tailWorldZ.toDouble()),
			startRadius = envelope.headRadius * drawnScale,
			endRadius = envelope.tailRadius * drawnScale,
			falloff = envelope.falloff * drawnScale,
		)
	}

	/**
	 * A drawable as the bind takes it.
	 *
	 * @param DrawableWorldGeometry captured The drawable, captured at the default pose.
	 * @param IntArray?             vertices The vertices to weight, or null for all of them.
	 * @return BindDrawable The drawable.
	 */
	fun drawableOf(captured: DrawableWorldGeometry, vertices: IntArray? = null): BindDrawable {
		val drawable = model.drawables.first { candidate -> candidate.id == captured.drawableId }
		val placesByDeformer = HashMap<DeformerId, BindPlaces?>()

		return BindDrawable(captured.drawableId, captured.world, vertices) { deformerId ->
			if (deformerId !in placesByDeformer) {
				placesByDeformer[deformerId] = placesUnder(drawable, captured, deformerId)
			}

			placesByDeformer[deformerId]
		}
	}

	/**
	 * Where a drawable's vertices go when they join a deformer's group.
	 *
	 * @param Drawable              drawable   The drawable.
	 * @param DrawableWorldGeometry captured   Its capture at the default pose.
	 * @param DeformerId            deformerId The deformer.
	 * @return BindPlaces? The places, or null for a deformer the default pose does not draw.
	 */
	private fun placesUnder(drawable: Drawable, captured: DrawableWorldGeometry, deformerId: DeformerId): BindPlaces? {
		if (deformerId !in spaceByDeformer) {
			spaceByDeformer[deformerId] = parentSpaceAt(model, deformerId)
		}

		val deformerSpace = spaceByDeformer[deformerId] ?: return null
		val rests = restsIn(deformerSpace, captured.world)

		return BindPlaces(rests, keyedOffsetsUnder(model, drawable, captured.mapping, captured.displayed, deformerSpace, rests))
	}
}

/**
 * One thing a bind could not do as asked.
 *
 * @property String       messageKey The notice that says so.
 * @property List<String> arguments  What the notice formats in.
 * @property String       logLine    What the log says, with every name.
 */
private class BindNote(val messageKey: String, val arguments: List<String>, val logLine: String)

/**
 * Binds the selected drawables to the selected bones and warps ([bindTargets]) as one undo step, and says what could not
 * be done as asked.  With no drawable to bind it records nothing and says why.  A rerun from the operation strip speaks up
 * only when what it could not do has changed.
 *
 * @param BindMethod method How the weights are worked out.
 * @param String?    areaId The area the operation strip shows in, or null.
 */
internal fun EditorSession.bindSelectionToBones(method: BindMethod, areaId: String?) {
	val targets = bindTargets() ?: return
	val current = model.value
	val measure = BindMeasure(current)
	val captured = captureDrawableWorlds(current, emptyMap(), targets.drawableIds)
	val notDrawn = targets.drawableIds - captured.map { drawable -> drawable.drawableId }.toSet()

	if (captured.isEmpty()) {
		sayBindNotes(bindNotes(targets.withoutMesh, notDrawn, emptyList()))

		return
	}

	bindToBones(
		captured.map { drawable -> measure.drawableOf(drawable) },
		targets.deformerIds,
		method,
		measure::envelopeOf,
		areaId = areaId,
		rule = exportedTriangles,
		reported = saidWhenNew { findings -> bindNotes(targets.withoutMesh, notDrawn, findings) },
	)
}

/**
 * Works out the weights of the vertices the session's selection is on, as [weightTargets] has it, again from the groups
 * their drawables have, with the groups and the limit the rigger last ran it with.  It says what could not be done as
 * asked the way a bind does.
 *
 * @param String? areaId The area the operation strip shows in, or null.
 */
internal fun EditorSession.automaticWeightsOnSelection(areaId: String?) {
	val current = model.value
	val measure = BindMeasure(current)
	val verticesByDrawable = weightTargets().associate { target -> target.drawableId to target.vertices }
	val captured = captureDrawableWorlds(current, emptyMap(), verticesByDrawable.keys.toList())
	val notDrawn = verticesByDrawable.keys - captured.map { drawable -> drawable.drawableId }.toSet()
	// A drawable some bone moves already has lost those vertices to its blend shapes before this.
	val alreadyWeighted = current.drawables.filter { drawable -> drawable.isWeighted() }.mapTo(HashSet()) { drawable -> drawable.id }

	if (captured.isEmpty()) {
		sayBindNotes(bindNotes(emptyList(), notDrawn.toList(), emptyList()))

		return
	}

	runAutomaticWeights(
		captured.map { drawable -> measure.drawableOf(drawable, verticesByDrawable[drawable.drawableId]) },
		measure::envelopeOf,
		areaId = areaId,
		rule = exportedTriangles,
		reported = saidWhenNew { findings -> bindNotes(emptyList(), notDrawn.toList(), findings, alreadyWeighted) },
	)
}

/**
 * Whether some vertex of a drawable is in a vertex group.
 *
 * @return Boolean True when one is.
 */
private fun Drawable.isWeighted(): Boolean = skin?.influences?.any { influence -> influence.memberCount > 0 } == true

/**
 * What to call after each run of a bind, so that a rerun from the operation strip speaks up only when what it could not do
 * has changed.
 *
 * @param Function notesOf What a run could not do as asked, from its findings.
 * @return Function Says a run's notes when they are not the ones said last.
 */
private fun EditorSession.saidWhenNew(notesOf: (List<BindFindings>) -> List<BindNote>): (List<BindFindings>) -> Unit {
	var said = emptyList<String>()

	return { findings ->
		val notes = notesOf(findings)
		val lines = notes.map { note -> note.logLine }

		if (lines != said) {
			said = lines
			sayBindNotes(notes)
		}
	}
}

/**
 * What a bind could not do as asked, one note for each case.
 *
 * @param List<DrawableId>   withoutMesh     The drawables with no mesh to weight.
 * @param List<DrawableId>   notDrawn        The drawables the default pose does not draw.
 * @param List<BindFindings> findings        What each bound drawable's bind reported.
 * @param Set<DrawableId>    alreadyWeighted The drawables whose blend shapes are not worth a note, as a bone moved some of their
 *   vertices before.
 * @return List<BindNote> The notes, empty when all of it was done.
 */
private fun EditorSession.bindNotes(
	withoutMesh: List<DrawableId>,
	notDrawn: List<DrawableId>,
	findings: List<BindFindings>,
	alreadyWeighted: Set<DrawableId> = emptySet(),
): List<BindNote> {
	val current = model.value
	val drawableById = current.drawables.associateBy { drawable -> drawable.id }

	/**
	 * The names of some drawables, for the log.
	 *
	 * @param List<DrawableId> drawableIds The drawables.
	 * @return String The names.
	 */
	fun drawableNames(drawableIds: List<DrawableId>): String = drawableIds.joinToString { drawableId -> drawableById[drawableId]?.name ?: drawableId.raw }

	/**
	 * A deformer's name.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @return String The name.
	 */
	fun nameOf(deformerId: DeformerId): String = current.deformerById[deformerId]?.name ?: deformerId.raw

	val leftOut = findings.flatMap(BindFindings::leftOut).distinct()
	val warpsWithNoBone = findings.flatMap(BindFindings::warpsWithNoBone).distinct()
	val outOfReach = findings.flatMap(BindFindings::outOfReach).distinct()
	// A blend shape moves the parent's share alone, so it is lost on the vertices that share no longer holds whole.
	val withBlendShapes =
		findings.map(BindFindings::drawableId).filter { drawableId ->
			drawableId !in alreadyWeighted && drawableById[drawableId]?.let { drawable -> drawable.blendShapes.isNotEmpty() && drawable.isWeighted() } == true
		}

	for (found in findings) {
		if (found.islandsOutOfSight > 0) {
			UmamoLog.info("bind: ${drawableNames(listOf(found.drawableId))}: ${found.islandsOutOfSight} separate piece(s) see no bone, and took the nearest")
		}
	}

	return buildList {
		if (withoutMesh.isNotEmpty()) {
			add(BindNote("notice.bind.noMesh", listOf(withoutMesh.size.toString()), "not bound, with no mesh: ${drawableNames(withoutMesh)}"))
		}

		if (notDrawn.isNotEmpty()) {
			add(BindNote("notice.bind.notDrawn", listOf(notDrawn.size.toString()), "skipped, not drawn at the default pose: ${drawableNames(notDrawn)}"))
		}

		if (leftOut.isNotEmpty()) {
			add(BindNote("notice.bind.bonesLeftOut", listOf(leftOut.size.toString()), "bones no weight could be worked out from: ${leftOut.joinToString(transform = ::nameOf)}"))
		}

		if (warpsWithNoBone.isNotEmpty()) {
			add(BindNote("notice.bind.warpsWithNoBone", listOf(warpsWithNoBone.size.toString()), "warp deformers with no bone to take weights from: ${warpsWithNoBone.joinToString(transform = ::nameOf)}"))
		}

		if (outOfReach.isNotEmpty()) {
			add(BindNote("notice.weights.groupOutOfReach", listOf(nameOf(outOfReach.first())), "deformers some vertices could not join: ${outOfReach.joinToString(transform = ::nameOf)}"))
		}

		if (withBlendShapes.isNotEmpty()) {
			add(BindNote("notice.bind.blendShapes", listOf(withBlendShapes.size.toString()), "blend shapes not carried into the weights: ${drawableNames(withBlendShapes)}"))
		}
	}
}

/**
 * Says what a bind could not do as asked: in the log a line for each case, naming what it is about, and near the cursor
 * the case itself, or that there are several.
 *
 * @param List<BindNote> notes The cases.
 */
private fun EditorSession.sayBindNotes(notes: List<BindNote>) {
	for (note in notes) {
		UmamoLog.warn("bind: ${note.logLine}")
	}

	when (notes.size) {
		0 -> {}

		1 -> {
			emitNotice(notes.single().messageKey, NoticePlacement.NearCursor, notes.single().arguments)
		}

		else -> {
			emitNotice("notice.bind.notes", NoticePlacement.NearCursor)
		}
	}
}