package org.umamo.ui.workspace.spaces.keyformsheet

import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter

/**
 * The keys a keyform sheet's menu was opened on, as the argument of the commands its rows run.
 *
 * @property List keys The (track, parameter, key ordinal) triples.
 */
internal class SheetKeys(val keys: List<Triple<KeyformTrackRef, Parameter, Int>>)

/**
 * The key of an object's group row in the keyform sheet.  A glue goes by the two meshes it joins, because its place in
 * the list of glues changes when another is removed.
 *
 * @param KeyformOwner owner The object.
 * @return String The row's key.
 */
internal fun sheetRowKeyOf(owner: KeyformOwner): String =
	when (owner) {
		is KeyformOwner.Part -> "part:${owner.id.raw}"
		is KeyformOwner.Deformer -> "deformer:${owner.id.raw}"
		is KeyformOwner.Drawable -> "drawable:${owner.id.raw}"
		is KeyformOwner.Glue -> "glue:${owner.meshA.raw}:${owner.meshB.raw}"
	}

/**
 * The key of a track's row in the keyform sheet, whether or not a sheet is showing it.
 *
 * @param KeyformTrackRef track The track.
 * @return String The row's key.
 */
internal fun sheetRowKeyOf(track: KeyformTrackRef): String =
	when (track) {
		is KeyformTrackRef.Geometry -> "${sheetRowKeyOf(track.owner)}/geometry"
		is KeyformTrackRef.Channel -> "${sheetRowKeyOf(track.owner)}/${track.target.channel.name}"
	}

/**
 * A key as the keyform sheet and the key selection name it.
 *
 * @param KeyformTrackRef track     The key's track.
 * @param Parameter       parameter The parameter it is on.
 * @param Int             keyIndex  Its ordinal there.
 * @return TrackKeyRef The name.
 */
internal fun sheetKeyRefOf(track: KeyformTrackRef, parameter: Parameter, keyIndex: Int): TrackKeyRef = TrackKeyRef(parameter.id, sheetRowKeyOf(track), keyIndex)