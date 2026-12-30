package org.umamo.runtime.model

/*
 * Addressing types for keyform channels and tracks.  Lives in :runtime because both :edit and
 * :render need them (for per-channel preview overrides).
 */

/**
 * The entity a keyform channel belongs to.  Separate from [SelectionTarget] because glues are
 * keyable without being selectable and are addressed by mesh pair instead of an id.
 */
sealed interface KeyformOwner {
	/** A textured drawable mesh. */
	data class Drawable(val id: DrawableId) : KeyformOwner

	/** An organizational tree part. */
	data class Part(val id: PartId) : KeyformOwner

	/** A warp or rotation deformer. */
	data class Deformer(val id: DeformerId) : KeyformOwner

	/** A glue affecter, addressed by the pair of meshes it welds. */
	data class Glue(val meshA: DrawableId, val meshB: DrawableId) : KeyformOwner
}

/**
 * One keyable property: an entity and one of its channels.
 *
 * This is what a keyform insert aims at, and what the properties panel and the keyform sheet both resolve
 * a hover or a click into.
 *
 * @property KeyformOwner owner   The entity.
 * @property FormChannel  channel The channel on it.
 */
data class KeyableTarget(
	val owner: KeyformOwner,
	val channel: FormChannel,
)

/**
 * One keyform track: an entity's geometry or one of its channels.
 *
 * Keeps geometry separate from [FormChannel] so a scalar track cannot be passed to the
 * delta-texture builder.
 */
sealed interface KeyformTrackRef {
	/** The entity the track belongs to. */
	val owner: KeyformOwner

	/** A channel track, holding [ChannelValue] cells. */
	data class Channel(val target: KeyableTarget) : KeyformTrackRef {
		override val owner: KeyformOwner get() = target.owner
	}

	/** The owner's geometry track, holding whichever form type that owner deforms with. */
	data class Geometry(override val owner: KeyformOwner) : KeyformTrackRef
}

/**
 * This model's track for [target]'s channel, or null when the entity is absent or the channel has no track, in
 * which case every parameter reads the owner's static value.
 *
 * @param KeyableTarget target The entity and channel to look up.
 * @return KeyformGrid<ChannelValue>? The channel's track, or null.
 */
fun PuppetModel.channelTrackOf(target: KeyableTarget): KeyformGrid<ChannelValue>? = channelGridsOf(target.owner)?.get(target.channel)

/**
 * This model's channel tracks for [owner], or null when absent.
 *
 * @param KeyformOwner owner The entity to look up.
 * @return ChannelGrids? Its tracks, or null when the entity is absent.
 */
fun PuppetModel.channelGridsOf(owner: KeyformOwner): ChannelGrids? =
	when (owner) {
		is KeyformOwner.Drawable -> drawables.firstOrNull { it.id == owner.id }?.channelGrids
		is KeyformOwner.Part -> parts.firstOrNull { it.id == owner.id }?.channelGrids
		is KeyformOwner.Deformer -> deformers.firstOrNull { it.id == owner.id }?.channelGrids
		is KeyformOwner.Glue -> glues.firstOrNull { it.meshA == owner.meshA && it.meshB == owner.meshB }?.channelGrids
	}