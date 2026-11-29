package org.umamo.format.moc3.json

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `*.cdi3.json` - display info: human-readable names and grouping for parameters, parts, and art
 * meshes, plus 2-axis "combined parameter" hints.  Purely cosmetic (no runtime effect).
 *
 * Keys and their order follow the cdi3 specification, which is also what the editor exports.
 * `ArtMeshes` is the specification's optional array of art-mesh display names, the one place those
 * names live, since the `.moc3` itself has no field for them.  `CombinedParameters` is an
 * array-of-pairs (`[horizontal, vertical]`).
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §cdi3.json</a>
 */
@Serializable
public data class Cdi3Json(
	@SerialName("Version") val version: Int,
	@SerialName("Parameters") val parameters: List<DisplayParameter>,
	@SerialName("ParameterGroups") val parameterGroups: List<DisplayParameterGroup>,
	@SerialName("Parts") val parts: List<DisplayPart>,
	// cdi3: ArtMeshes (MOC3.md §6.3), optional, between Parts and CombinedParameters.
	@SerialName("ArtMeshes") val artMeshes: List<DisplayArtMesh>? = null,
	@SerialName("CombinedParameters") val combinedParameters: List<List<String>>? = null,
)

/** A parameter's display name and owning group. */
@Serializable
public data class DisplayParameter(
	@SerialName("Id") val id: String,
	@SerialName("GroupId") val groupId: String,
	@SerialName("Name") val name: String,
)

/** A parameter group's display name and (optional) parent group. */
@Serializable
public data class DisplayParameterGroup(
	@SerialName("Id") val id: String,
	@SerialName("GroupId") val groupId: String,
	@SerialName("Name") val name: String,
)

/** A part's display name. */
@Serializable
public data class DisplayPart(
	@SerialName("Id") val id: String,
	@SerialName("Name") val name: String,
)

/** An art mesh's display name, keyed by the art-mesh id the `.moc3` stores. */
@Serializable
public data class DisplayArtMesh(
	@SerialName("Id") val id: String,
	@SerialName("Name") val name: String,
)