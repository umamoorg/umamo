package org.umamo.edit

import org.umamo.runtime.model.PuppetModel

/**
 * Interaction mode scoping hit-testing and tool behavior.  Posing is separate from Object mode so
 * Object drags always move rest placement.
 */
enum class EditorMode {
	/** Whole-entity selection and rest placement — the default. */
	Object,

	/** Interior editing of the active entity, at rest. */
	Edit,

	/** Posing deformers at the current parameter values, for keying. */
	Pose,
}

/**
 * True when this mode pins the displayed rig to rest (Edit mode).  The Object-mode pose is held
 * unchanged and returns when Edit mode exits.
 */
val EditorMode.pinsPose: Boolean get() = this == EditorMode.Edit

/**
 * True when this mode edits interior elements (mesh vertices/edges/faces or lattice points/lines/cells)
 * in Edit or Pose mode.  Use [pinsPose] or Edit mode directly for rest-only checks.
 */
val EditorMode.editsElements: Boolean get() = this != EditorMode.Object

/**
 * True when the UV editor's tools work in this mode: every mode but Pose, where the UV editor is view-only because posing
 * does not change the texture.
 */
val EditorMode.editsUvs: Boolean get() = this != EditorMode.Pose

/**
 * The sole object kind selectable whole in this mode, or null if unrestricted.  In Pose mode warps are
 * posed via their lattice points, so only bones are selected whole.
 */
val EditorMode.onlyObjectKind: SelectableKind? get() = if (this == EditorMode.Pose) SelectableKind.RotationDeformer else null

/**
 * True when this mode selects whole objects given [meshSelection] (in Pose mode, only while no
 * lattice is being posed).
 *
 * @param MeshSelection meshSelection The session's element selection.
 * @return Boolean True when whole objects are what is selected here.
 */
fun EditorMode.selectsObjects(meshSelection: MeshSelection): Boolean =
	when (this) {
		EditorMode.Object -> true
		EditorMode.Edit -> false
		EditorMode.Pose -> meshSelection.owners.isEmpty()
	}

/**
 * Whether a brush can edit the current selection: meshes or lattices in an element-editing mode, excluding bones.  In a UV
 * editor it is meshes in Edit mode alone, since nothing else has UVs and posing does not change them.
 *
 * @param MeshSelection meshSelection The session's element selection.
 * @param Boolean       editsUvs      Whether the brush is for a UV editor.
 * @return Boolean True when a brush can be armed and remain armed.
 */
fun EditorMode.takesBrush(meshSelection: MeshSelection, editsUvs: Boolean = false): Boolean =
	if (editsUvs) {
		this == EditorMode.Edit && meshSelection.editsMeshes
	} else {
		editsElements && meshSelection.owners.isNotEmpty() && !meshSelection.editsBones
	}

/**
 * Whether this mode selects whole objects of [kind] ([selectsObjects], within [onlyObjectKind]): what a viewport
 * pick filters its candidates by, and what the by-kind selection commands run under.
 *
 * @param SelectableKind kind          The kind of object.
 * @param MeshSelection  meshSelection The session's element selection.
 * @return Boolean True when an object of the kind is selected whole here.
 */
fun EditorMode.selectsObjectsOf(kind: SelectableKind, meshSelection: MeshSelection): Boolean = selectsObjects(meshSelection) && (onlyObjectKind == null || onlyObjectKind == kind)

/**
 * True when keyform keys may be inserted, removed, or moved (disabled in Edit mode, which edits rest state only).
 */
val EditorMode.editsKeys: Boolean get() = this != EditorMode.Edit

/**
 * Returns the pose displayed in this mode: [pose], or an explicit map of every parameter's default
 * while [pinsPose] is true.
 *
 * @param PuppetModel model The document model, whose parameters supply the defaults.
 * @param Pose        pose  The rig's pose (the session's pose, held as it is while pinned).
 * @return Pose The pose to show.
 */
fun EditorMode.shownPose(model: PuppetModel, pose: Pose): Pose =
	if (pinsPose) {
		model.parameters.associate { parameter -> parameter.id to parameter.default }
	} else {
		pose
	}