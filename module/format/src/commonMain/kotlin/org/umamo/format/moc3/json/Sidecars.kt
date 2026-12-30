package org.umamo.format.moc3.json

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * `Json` configuration matching the Cubism editor's sidecar output.
 *
 * Decoding ignores unknown keys so newer Cubism fields (e.g. Cubism 5's
 * `FileReferences.MotionSync`) do not fail parsing; round-tripping through decode/encode drops
 * those unmodeled keys, so preservation requires raw `JsonObject` passthrough.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §JSON sidecars</a>
 */
@OptIn(ExperimentalSerializationApi::class)
internal val SidecarJson: Json =
	Json {
		prettyPrint = true
		prettyPrintIndent = "\t"
		explicitNulls = false
		encodeDefaults = true
		ignoreUnknownKeys = true
	}