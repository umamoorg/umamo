package org.umamo.ui.workspace

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * The closed inventory of editor space types an area can host.  This is the Blender "editor type":
 * any area can be switched to any of these via its header dropdown, so the set is agnostic, not tied
 * to a fixed dock position.
 *
 * Each entry carries a stable string [key] used for serialization - we serialize by key, not by
 * ordinal or enum name, so reordering or renaming an entry never corrupts a saved layout.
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

	/** The parts + deformer hierarchy (Blender's Outliner equivalent). */
	Outliner("outliner"),

	/** The parameter cockpit: sliders and the multi-key 2D pad. */
	Parameters("parameters"),

	/**
	 * The keyform sheet: per-(item, channel) tracks over the targeted parameter's range.
	 *
	 * Named for what it shows rather than "dope sheet", which is left free for the time-based animation
	 * editor - both will exist, and a serialized key cannot be renamed without resetting saved layouts.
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
 * Whether a space hosts the operation settings strip: the work surfaces ([SpaceScope.WorkSurfaces], the 2D
 * viewport and the UV editor), and nothing else.  A panel never shows the strip - Blender's redo panel is a region of the
 * editors that have one - so a command fired over a panel places its strip in the last work surface the
 * pointer touched instead (CommandRouting.operationStripArea), and a work surface switched to a panel
 * after the operation stops showing it until it is switched back.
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