package org.umamo.edit

import org.umamo.runtime.model.ParameterId

/**
 * One selected keyform key, identified by parameter section, opaque sheet [rowKey], and key
 * ordinal (so near-coincident keys stay distinct).  The sheet resolves [rowKey] back to a track
 * and prunes stale ordinals on use.
 *
 * @property ParameterId parameterId The parameter whose section the key sits in.
 * @property String      rowKey      The owning row's stable key.
 * @property Int         keyIndex    The key's ordinal on that row's track.
 */
data class TrackKeyRef(val parameterId: ParameterId, val rowKey: String, val keyIndex: Int)