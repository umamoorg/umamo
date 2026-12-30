package org.umamo.ui.workspace

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Editor space types an area can host.  Serialized by stable [key] rather than ordinal or enum name so
 * reordering entries preserves saved layouts.
 *
 * @property String key The stable serialization token (never reorder-sensitive).
 */
@Serializable(with = SpaceKindSerializer::class)
enum class SpaceKind(val key: String) {
	/** The 2D modelling viewport (the GL work surface: mesh + deformers). */
	Viewport2D("viewport2d"),

	/** The UV / texture-atlas editor. */
	UvEditor("uv"),

	/**
	 * The source-art linking table: each artwork file, its layers, the tiles bound to them, and the
	 * drawables over each tile - where art is added to a document, reloaded, relinked, and matched.
	 */
	Sources("sources"),

	/** The parts and deformer hierarchy. */
	Outliner("outliner"),

	/** The parameter cockpit: sliders and the multi-key 2D pad. */
	Parameters("parameters"),

	/**
	 * The keyform sheet showing per-(item, channel) tracks over the targeted parameter's range.  The
	 * `dopesheet` key is reserved for the time-based animation editor.
	 */
	KeyformSheet("keyformsheet"),

	/** A tabbed mega-panel (Document / Object / Data) of the document and the selected item. */
	Properties("properties"),

	/** Settings for the active tool. */
	ToolDetails("tooldetails"),

	/** The undo-history stack: every step, the live one highlighted, click to jump. */
	History("history"),

	/** The diagnostic log console. */
	Logs("logs"),
	;

	companion object {
		/**
		 * Resolves a serialized [key] back to its [SpaceKind], or null when unknown.
		 *
		 * @param String key The stored key token.
		 * @return SpaceKind? The matching kind, or null.
		 */
		fun fromKey(key: String): SpaceKind? = entries.firstOrNull { kind -> kind.key == key }
	}
}

/**
 * Whether a space hosts the operation settings strip ([SpaceScope.WorkSurfaces]: the 2D viewport and UV
 * editor).  Commands fired over a panel place their strip in the last-touched work surface
 * (CommandRouting.operationStripArea).
 */
internal val SpaceKind.hostsOperationStrip: Boolean
	get() = SpaceScope.WorkSurfaces.appliesIn(this)

/**
 * Serializes [SpaceKind] as its stable [SpaceKind.key] string.  An unknown key (a layout written by a
 * newer build that has a space this build lacks) decodes to a neutral [SpaceKind.Outliner] rather
 * than failing the whole layout - a forward-compatible, non-destructive fallback that also avoids
 * spinning up a GL viewport for an unknown kind.
 */
object SpaceKindSerializer : KSerializer<SpaceKind> {
	override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("org.umamo.ui.workspace.SpaceKind", PrimitiveKind.STRING)

	/**
	 * Writes the kind's stable key.
	 *
	 * @param Encoder   encoder The output encoder.
	 * @param SpaceKind value   The kind to write.
	 */
	override fun serialize(encoder: Encoder, value: SpaceKind) {
		encoder.encodeString(value.key)
	}

	/**
	 * Reads a key and resolves it, falling back to [SpaceKind.Outliner] for an unrecognised key.
	 *
	 * @param Decoder decoder The input decoder.
	 * @return SpaceKind The resolved kind.
	 */
	override fun deserialize(decoder: Decoder): SpaceKind = SpaceKind.fromKey(decoder.decodeString()) ?: SpaceKind.Outliner
}