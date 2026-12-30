package org.umamo.ui.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.relation.RelationSlot
import org.umamo.edit.relation.relationAdmitter
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.partByDrawable
import org.umamo.ui.transform.bindRelation

/**
 * Supplies the [RelationPickController] the shell shares with the picking fields and the surfaces that
 * resolve them.  Defaults to a standalone instance so a panel hosted without the shell still composes (its
 * eyedropper simply never resolves).
 */
val LocalRelationPick = staticCompositionLocalOf { RelationPickController() }

/**
 * The kinds of rig entity a relation pick will accept, mirroring [SelectionTarget]'s taxonomy without
 * carrying an id.  A request names the kinds its field can bind, so the viewport overlay and the outliner
 * both know which clicks to honour and which to ignore.
 */
enum class PickKind {
	/** An organizational tree part. */
	Part,

	/** A textured drawable mesh. */
	Drawable,

	/** A warp or rotation deformer. */
	Deformer,
}

/**
 * The kind of [target], so a request's accepted set can be tested against a concrete pick.
 *
 * @return PickKind The target's kind.
 */
fun SelectionTarget.pickKind(): PickKind =
	when (this) {
		is SelectionTarget.Part -> PickKind.Part
		is SelectionTarget.Drawable -> PickKind.Drawable
		is SelectionTarget.Deformer -> PickKind.Deformer
	}

/**
 * Returns the pick kinds accepted for [slot]: a part for a parent part, a deformer for a parent deformer,
 * and clip masks (drawables, plus parts for a part's composite).
 *
 * @param RelationSlot slot The relation.
 * @return Set<PickKind> The accepted kinds.
 */
fun pickKindsOf(slot: RelationSlot): Set<PickKind> =
	when (slot) {
		is RelationSlot.ParentPart -> setOf(PickKind.Part)
		is RelationSlot.ParentDeformer -> setOf(PickKind.Deformer)
		is RelationSlot.Masks, is RelationSlot.Mask -> if (slot.owner is SelectionTarget.Part) setOf(PickKind.Drawable, PickKind.Part) else setOf(PickKind.Drawable)
	}

/**
 * Outcome of clicking an entity while a relation pick may be armed.  Surfaces suppress normal selection
 * while armed so the Properties panel cannot swap out the arming field mid-pick.
 */
enum class PickClickOutcome {
	/** The click bound the entity; the pick is over.  The surface should not also select. */
	Resolved,

	/** A pick is armed but this entity is not one it accepts: swallow the click and stay armed. */
	Swallowed,

	/** No pick is armed; the surface should handle the click normally (select it). */
	Ignored,
}

/**
 * One in-flight relation pick: accepted kinds, admission predicate, arming field identity, optional
 * model lookup, and a single-shot [onPicked] callback.
 *
 * @property Set      accepts  The entity kinds this pick will honour; a click on anything else is ignored.
 * @property Any?     owner    The arming field's identity, so only that field lights its eyedropper.
 * @property Function admits   Whether an entity of an accepted kind may be bound (e.g. excluding self-parenting).
 * @property Function model    The document the pick binds in, allowing a drawable to stand for its part or parent
 *                             deformer ([targetFor]); null when unavailable.
 * @property Function onPicked Receives the picked entity.
 */
class RelationPickRequest(
	val accepts: Set<PickKind>,
	val owner: Any?,
	val admits: (SelectionTarget) -> Boolean,
	private val model: () -> PuppetModel? = { null },
	val onPicked: (SelectionTarget) -> Unit,
) {
	/** The drawable lookups [targetFor] reads, kept until the model changes. */
	private var artLookups: ArtLookups? = null

	/**
	 * Whether this pick would bind [target]: its kind is accepted and the field admits it.
	 *
	 * @param SelectionTarget target The entity under the pointer.
	 * @return Boolean True when a click on it resolves the pick.
	 */
	fun takes(target: SelectionTarget): Boolean = target.pickKind() in accepts && admits(target)

	/**
	 * Resolves what a click on [entity] binds, or null if not accepted.  Parts and deformers stand for
	 * themselves; a drawable maps to itself, its parent part, or its parent deformer (first accepted kind,
	 * no fallback chain).
	 *
	 * @param SelectionTarget entity The entity under the pointer.
	 * @return SelectionTarget? The target a click on it binds, or null.
	 */
	fun targetFor(entity: SelectionTarget): SelectionTarget? {
		val target =
			if (entity !is SelectionTarget.Drawable || PickKind.Drawable in accepts) {
				entity
			} else {
				artStandIn(entity.id)
			}

		return target?.takeIf { candidate -> takes(candidate) }
	}

	/**
	 * Resolves a drawable's parent part or parent deformer when the pick does not accept drawables directly.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return SelectionTarget? The part or the deformer, or null when it has none or the pick has no model.
	 */
	private fun artStandIn(drawableId: DrawableId): SelectionTarget? {
		val current = model() ?: return null
		val lookups = artLookups?.takeIf { cached -> cached.model === current } ?: ArtLookups(current).also { built -> artLookups = built }

		return when {
			PickKind.Part in accepts -> lookups.partOf(drawableId)?.let { partId -> SelectionTarget.Part(partId) }
			PickKind.Deformer in accepts -> lookups.deformerOf(drawableId)?.let { deformerId -> SelectionTarget.Deformer(deformerId) }
			else -> null
		}
	}
}

/**
 * The parent part and the parent deformer of each drawable in [model], each table built on first use and kept for the
 * model's life: a viewport asks on every pointer move, and the parent parts take a walk of the whole org tree.
 *
 * @property PuppetModel model The model the tables describe.
 */
private class ArtLookups(val model: PuppetModel) {
	private val partByDrawable by lazy { model.partByDrawable() }
	private val deformerByDrawable by lazy { model.drawables.associate { drawable -> drawable.id to drawable.parentDeformerId } }

	/**
	 * The part that holds [drawableId] in the org tree.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return PartId? The part, or null at the root.
	 */
	fun partOf(drawableId: DrawableId): PartId? = partByDrawable[drawableId]

	/**
	 * The deformer that deforms [drawableId].
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return DeformerId? The deformer, or null for none.
	 */
	fun deformerOf(drawableId: DrawableId): DeformerId? = deformerByDrawable[drawableId]
}

/**
 * Shell slot holding the single in-flight relation pick, allowing resolution from both viewports and the
 * outliner without changing selection (which records undo and swaps the Properties panel).
 *
 * @property RelationPickRequest? request The in-flight pick, or null when none is armed.
 */
class RelationPickController {
	var request: RelationPickRequest? by mutableStateOf(null)
		private set

	/**
	 * What the pointer is currently over, as the in-flight pick would resolve it, or null when it is over
	 * nothing pickable.  Published by the resolving surfaces (the viewport's hit test, an outliner row) so
	 * the shell's cursor overlay can name the target before the user commits to it.
	 */
	var hoveredTarget: SelectionTarget? by mutableStateOf(null)
		private set

	/** The entity a surface last reported under the pointer, which [unhover] matches: [hoveredTarget] is what it binds. */
	private var hoveredEntity: SelectionTarget? = null

	/**
	 * Arms a pick, replacing any already in flight.
	 *
	 * @param Set      accepts  The entity kinds to honour.
	 * @param Any?     owner    The arming field's identity, so only it lights its eyedropper.
	 * @param Function admits   Whether an entity of an accepted kind may be bound; every one by default.
	 * @param Function model    The document the pick binds in, so a drawable can stand for its part or its parent
	 *                          deformer; none by default.
	 * @param Function onPicked Receives the picked entity.
	 */
	fun arm(
		accepts: Set<PickKind>,
		owner: Any? = null,
		admits: (SelectionTarget) -> Boolean = { true },
		model: () -> PuppetModel? = { null },
		onPicked: (SelectionTarget) -> Unit,
	) {
		hoveredTarget = null
		hoveredEntity = null
		request = RelationPickRequest(accepts, owner, admits, model, onPicked)
	}

	/**
	 * Arms a pick for [slot], using the slot as owner and binding via bindRelation when resolved.
	 *
	 * @param RelationSlot  slot      The relation.
	 * @param EditorSession session   The session the binding is made in.
	 * @param Function      stripArea The area the operation strip shows in, asked as the pick lands.
	 */
	fun armFor(slot: RelationSlot, session: EditorSession, stripArea: () -> String?) {
		// The admitter is built once per model, not per test: an armed deformer pick filters every lattice the viewport
		// lists through it, and each build walks the hierarchy.
		var admitterModel: PuppetModel? = null
		var admitter: (SelectionTarget) -> Boolean = { false }
		val admits = { target: SelectionTarget ->
			val model = session.model.value

			if (model !== admitterModel) {
				admitter = model.relationAdmitter(slot)
				admitterModel = model
			}

			admitter(target)
		}
		arm(pickKindsOf(slot), owner = slot, admits = admits, model = { session.model.value }) { target ->
			session.bindRelation(slot, target, stripArea())
		}
	}

	/**
	 * Publishes the resolved target under the pointer ([RelationPickRequest.targetFor]), or null when
	 * unaccepted.  Ignored when no pick is armed.
	 *
	 * @param SelectionTarget? target The entity under the pointer, or null for nothing pickable.
	 */
	fun hover(target: SelectionTarget?) {
		val pending = request ?: return
		hoveredEntity = target
		hoveredTarget = target?.let { entity -> pending.targetFor(entity) }
	}

	/**
	 * Withdraws [target] as the hover, but only when it is still the reported one - so a surface the pointer
	 * has left cannot clear a hover another surface has since published.
	 *
	 * @param SelectionTarget target The entity this surface last reported.
	 */
	fun unhover(target: SelectionTarget) {
		if (hoveredEntity == target) {
			hoveredEntity = null
			hoveredTarget = null
		}
	}

	/**
	 * Whether the in-flight pick was armed by [owner] - the field's cue to light its eyedropper.
	 *
	 * @param Any? owner The field identity to test.
	 * @return Boolean True when a pick armed by that field is in flight.
	 */
	fun isPickingFor(owner: Any?): Boolean = owner != null && request?.owner == owner

	/** Cancels the in-flight pick, if any (a key press, any command, a right-click, or the arming field going away). */
	fun cancel() {
		request = null
		hoveredTarget = null
		hoveredEntity = null
	}

	/**
	 * Cancels the in-flight pick only when [owner] armed it.  Scoped rather than blanket so a field tearing
	 * down cannot cancel a pick some other field owns.
	 *
	 * @param Any? owner The field identity whose pick should be dropped.
	 */
	fun cancelFor(owner: Any?) {
		if (isPickingFor(owner)) {
			cancel()
		}
	}

	/**
	 * Reports how a selecting surface should handle a click on [target].  While any pick is armed, the
	 * surface must not change selection.
	 *
	 * @param SelectionTarget target The entity the user clicked.
	 * @return PickClickOutcome Resolved (bound it), Swallowed (armed but unaccepted), or Ignored (no pick).
	 */
	fun click(target: SelectionTarget): PickClickOutcome =
		when {
			request == null -> PickClickOutcome.Ignored
			resolve(target) -> PickClickOutcome.Resolved
			else -> PickClickOutcome.Swallowed
		}

	/**
	 * Resolves the in-flight pick with [target] if accepted, clearing the request before calling
	 * [RelationPickRequest.onPicked].  Leaves the pick armed if unaccepted.
	 *
	 * @param SelectionTarget target The entity the user clicked.
	 * @return Boolean True when the pick was resolved (the caller should consume the click).
	 */
	fun resolve(target: SelectionTarget): Boolean {
		val pending = request ?: return false
		val bound = pending.targetFor(target) ?: return false
		request = null
		hoveredTarget = null
		hoveredEntity = null
		pending.onPicked(bound)

		return true
	}
}

/**
 * Returns whether a pick armed by [owner] is in flight, and cancels it when this composable leaves the
 * composition so a disappearing field cannot strand the editor in pick mode.
 *
 * @param Any? owner The field identity to test.
 * @return Boolean True when a pick armed by that field is in flight.
 */
@Composable
fun RelationPickController.pickingFor(owner: Any?): Boolean {
	DisposableEffect(this, owner) {
		onDispose { cancelFor(owner) }
	}

	return isPickingFor(owner)
}