package org.umamo.ui.workspace.layout

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.umamo.settings.Settings

/** The settings key the whole interface layout is stored under. */
const val INTERFACE_LAYOUT_KEY: String = "interface.layout"

/**
 * JSON codec for the area-tree layout.  `classDiscriminator = "type"` pairs with each [AreaNode]
 * subtype's `@SerialName`; `encodeDefaults` keeps ratios explicit; `ignoreUnknownKeys` lets layouts
 * written by newer builds still load.
 */
internal val LayoutJson: Json =
	Json {
		classDiscriminator = "type"
		encodeDefaults = true
		ignoreUnknownKeys = true
		prettyPrint = false
	}

/** Pretty-printed variant of [LayoutJson] for exported workspace files; [LayoutJson] reads both. */
internal val LayoutExportJson: Json =
	Json {
		classDiscriminator = "type"
		encodeDefaults = true
		ignoreUnknownKeys = true
		prettyPrint = true
	}

/**
 * Encodes an [InterfaceLayout] to a [JsonElement] for storage under [INTERFACE_LAYOUT_KEY].
 *
 * @param InterfaceLayout layout The layout to encode.
 * @return JsonElement The encoded tree.
 */
fun encodeLayout(layout: InterfaceLayout): JsonElement = LayoutJson.encodeToJsonElement(InterfaceLayout.serializer(), layout)

/**
 * Decodes an [InterfaceLayout] from [element], returning null on malformed data or an empty
 * workspace list so the caller falls back to defaults.
 *
 * @param JsonElement element The stored layout element.
 * @return InterfaceLayout? The decoded layout, or null to signal "use defaults".
 */
fun decodeLayout(element: JsonElement): InterfaceLayout? =
	runCatching { LayoutJson.decodeFromJsonElement(InterfaceLayout.serializer(), element) }
		.getOrNull()
		?.takeIf { layout -> layout.workspaces.isNotEmpty() }

/**
 * Loads the persisted layout, or seeds and saves [defaultLayout] when none is stored or decoding
 * fails.
 *
 * @param Settings settings The settings store to read/seed.
 * @return InterfaceLayout The loaded or freshly-seeded layout.
 */
fun loadLayout(settings: Settings): InterfaceLayout {
	val stored = settings.get(INTERFACE_LAYOUT_KEY)?.let { element -> decodeLayout(element) }

	if (stored != null) {
		return stored
	}

	val seeded = defaultLayout()
	saveLayout(settings, seeded)

	return seeded
}

/**
 * Persists [layout] under the interface.layout settings key.
 *
 * @param Settings        settings The settings store to write to.
 * @param InterfaceLayout layout   The layout to persist.
 */
fun saveLayout(settings: Settings, layout: InterfaceLayout) {
	settings.set(INTERFACE_LAYOUT_KEY, encodeLayout(layout))
}

/**
 * Parses a whole-layout JSON file into a validated [InterfaceLayout], or null when invalid or shaped
 * as a single workspace (no `workspaces` array).
 *
 * @param String text The raw JSON file contents.
 * @return InterfaceLayout? The decoded layout, or null when it is not a valid full layout.
 */
fun decodeLayoutText(text: String): InterfaceLayout? =
	runCatching { LayoutJson.parseToJsonElement(text) }.getOrNull()?.let { element -> decodeLayout(element) }

/**
 * Parses a single-workspace JSON file into a [Workspace], or null when invalid or shaped as a full
 * layout.  Callers re-mint ids before inserting.
 *
 * @param String text The raw JSON file contents.
 * @return Workspace? The decoded workspace, or null when it is not a valid single workspace.
 */
fun decodeWorkspaceText(text: String): Workspace? =
	runCatching { LayoutJson.decodeFromString(Workspace.serializer(), text) }.getOrNull()

/**
 * Renders the persisted layout as pretty-printed JSON, preserving any unknown keys written by newer
 * builds, or null when nothing is stored yet.
 *
 * @param Settings settings The settings store to read the layout from.
 * @return String? The pretty-printed layout JSON, or null when nothing is stored.
 */
fun exportLayoutText(settings: Settings): String? =
	settings.get(INTERFACE_LAYOUT_KEY)?.let { element -> LayoutExportJson.encodeToString(JsonElement.serializer(), element) }

/**
 * Renders a single [workspace] as pretty-printed JSON.
 *
 * @param Workspace workspace The workspace to serialize.
 * @return String The pretty-printed workspace JSON.
 */
fun exportWorkspaceText(workspace: Workspace): String = LayoutExportJson.encodeToString(Workspace.serializer(), workspace)