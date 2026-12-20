package org.umamo.edit

/*
 * How Add Bone bears a bone.  The session's tool settings remember the last birth, so the types sit beside them;
 * the operation's strip rows are in structure/BoneCreationEdits.kt.
 */

/**
 * Where Add Bone puts a new bone's head.
 *
 * @property String choiceKey The key the strip's Head At row stores for it.
 */
enum class BoneHeadAt(val choiceKey: String) {
	/** The middle of what the selection carries at rest; the 2D cursor when nothing is selected. */
	SelectionCenter("selectionCenter"),

	/** The 2D cursor. */
	Cursor("cursor"),
}

/**
 * How a bone is born.
 *
 * @property BoneHeadAt headAt          Where its head goes.
 * @property Boolean    createParameter Whether an angle parameter is made with it and the bone keyed on it.
 */
data class BoneBirth(val headAt: BoneHeadAt = BoneHeadAt.SelectionCenter, val createParameter: Boolean = false)