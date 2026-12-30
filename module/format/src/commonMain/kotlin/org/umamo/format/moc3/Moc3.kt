package org.umamo.format.moc3

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.umamo.format.FileKind
import org.umamo.format.FormatCodec
import org.umamo.format.FormatVersion
import org.umamo.format.moc3.decode.MocDecoder
import org.umamo.format.moc3.encode.MocEncoder
import org.umamo.format.moc3.json.Cdi3Json
import org.umamo.format.moc3.json.Exp3Json
import org.umamo.format.moc3.json.Model3Json
import org.umamo.format.moc3.json.Motion3Json
import org.umamo.format.moc3.json.Physics3Json
import org.umamo.format.moc3.json.Pose3Json
import org.umamo.format.moc3.json.SidecarJson
import org.umamo.format.moc3.json.UserData3Json
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.MocModel
import org.umamo.format.moc3.moc.MocVersion

/**
 * Reads and writes Live2D Cubism `.moc3` runtime binaries and their JSON sidecars.
 *
 * Implements [FormatCodec] at the semantic tier: [read] decodes to [MocDocument] and [write]
 * synthesizes every section back from it.  Byte-exact container round-tripping lives in [MocCodec];
 * reach it through [decode] and [bake] when raw sections are needed.  Text sidecars (`model3.json`,
 * `physics3.json`, etc.) sit outside [FormatCodec] as `String` helpers.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §8</a>
 */
public object Moc3 : FormatCodec<MocDocument> {
	/** This codec handles [FileKind.Moc3]. */
	override val kind: FileKind get() = FileKind.Moc3

	/**
	 * True if [candidateBytes] starts with the `MOC3` magic and is at least header-sized.
	 *
	 * @param ByteArray candidateBytes Candidate file contents.
	 * @return Boolean Whether this looks like a `.moc3`.
	 */
	override fun matches(candidateBytes: ByteArray): Boolean = MocCodec.isMoc3(candidateBytes)

	/**
	 * Cheap version probe: reads the version byte without parsing the section table.
	 *
	 * @param ByteArray bytes The complete file contents.
	 * @return FormatVersion? The `.moc3` version, or null when the magic or byte is unrecognized.
	 */
	override fun getVersion(bytes: ByteArray): FormatVersion? {
		if (!MocCodec.isMoc3(bytes)) {
			return null
		}

		// MOC3.md §version gating: version byte @ +0x04.
		val versionByte = bytes[4].toInt() and 0xFF

		return MocVersion.entries.firstOrNull { it.byteValue == versionByte }
	}

	/**
	 * Parses a `.moc3` and decodes it to the full semantic [MocDocument].
	 *
	 * @param ByteArray bytes The file contents.
	 * @return MocDocument The decoded document.
	 */
	override fun read(bytes: ByteArray): MocDocument = MocDecoder.decode(MocCodec.read(bytes))

	/**
	 * Bakes [model] to runtime-valid `.moc3` bytes without a reference container.  Use [MocCodec]
	 * for byte-exact re-emission of an unedited container.
	 *
	 * @param MocDocument model The document to bake.
	 * @return ByteArray The complete `.moc3` file bytes.
	 */
	override fun write(model: MocDocument): ByteArray = MocEncoder.bakeFresh(model.version, model)

	/**
	 * Decodes an already-parsed [MocModel] into [MocDocument], paired with [MocCodec.read].
	 *
	 * @param MocModel model The parsed model.
	 * @return MocDocument The decoded document.
	 */
	public fun decode(model: MocModel): MocDocument = MocDecoder.decode(model)

	/**
	 * Bakes [doc] onto [reference], synthesizing lowered sections and carrying the rest from
	 * [reference].
	 *
	 * @param MocModel    reference The decoded source providing the carried sections and the version.
	 * @param MocDocument doc       The document to bake.
	 * @return ByteArray The baked `.moc3` file bytes.
	 */
	public fun bake(reference: MocModel, doc: MocDocument): ByteArray = MocEncoder.bake(reference, doc)

	/**
	 * Parses a `model3.json` manifest.
	 *
	 * @param String text The file contents.
	 * @return Model3Json The parsed manifest.
	 */
	public fun readModel3(text: String): Model3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes a `model3.json` manifest (matches the editor's formatting).
	 *
	 * @param Model3Json model The manifest to write.
	 * @return String The serialized JSON.
	 */
	public fun writeModel3(model: Model3Json): String = SidecarJson.encodeToString(model)

	/**
	 * Parses a `physics3.json` rig definition.
	 *
	 * @param String text The file contents.
	 * @return Physics3Json The parsed rig definition.
	 */
	public fun readPhysics3(text: String): Physics3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes a `physics3.json` rig definition.
	 *
	 * @param Physics3Json physics The rig definition to write.
	 * @return String The serialized JSON.
	 */
	public fun writePhysics3(physics: Physics3Json): String = SidecarJson.encodeToString(physics)

	/**
	 * Parses a `cdi3.json` display-info file.
	 *
	 * @param String text The file contents.
	 * @return Cdi3Json The parsed display info.
	 */
	public fun readCdi3(text: String): Cdi3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes a `cdi3.json` display-info file.
	 *
	 * @param Cdi3Json displayInfo The display info to write.
	 * @return String The serialized JSON.
	 */
	public fun writeCdi3(displayInfo: Cdi3Json): String = SidecarJson.encodeToString(displayInfo)

	/**
	 * Parses a `userdata3.json` file.
	 *
	 * @param String text The file contents.
	 * @return UserData3Json The parsed user data.
	 */
	public fun readUserData3(text: String): UserData3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes a `userdata3.json` file.
	 *
	 * @param UserData3Json userData The user data to write.
	 * @return String The serialized JSON.
	 */
	public fun writeUserData3(userData: UserData3Json): String = SidecarJson.encodeToString(userData)

	/**
	 * Parses an `exp3.json` expression.
	 *
	 * @param String text The file contents.
	 * @return Exp3Json The parsed expression.
	 */
	public fun readExp3(text: String): Exp3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes an `exp3.json` expression.
	 *
	 * @param Exp3Json expression The expression to write.
	 * @return String The serialized JSON.
	 */
	public fun writeExp3(expression: Exp3Json): String = SidecarJson.encodeToString(expression)

	/**
	 * Parses a `motion3.json` motion.
	 *
	 * @param String text The file contents.
	 * @return Motion3Json The parsed motion.
	 */
	public fun readMotion3(text: String): Motion3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes a `motion3.json` motion.
	 *
	 * @param Motion3Json motion The motion to write.
	 * @return String The serialized JSON.
	 */
	public fun writeMotion3(motion: Motion3Json): String = SidecarJson.encodeToString(motion)

	/**
	 * Parses a `pose3.json` pose definition.
	 *
	 * @param String text The file contents.
	 * @return Pose3Json The parsed pose definition.
	 */
	public fun readPose3(text: String): Pose3Json = SidecarJson.decodeFromString(text)

	/**
	 * Serializes a `pose3.json` pose definition.
	 *
	 * @param Pose3Json pose The pose definition to write.
	 * @return String The serialized JSON.
	 */
	public fun writePose3(pose: Pose3Json): String = SidecarJson.encodeToString(pose)
}