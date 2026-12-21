package org.umamo.render.eval

import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import java.io.File
import kotlin.math.abs

/*
 * Shared helpers for differential-oracle tests that shell out to the rebuilt dump_model tool
 * (the Umamo C++ Runtime harness's dump_model.c).  Mirrors DeformationOracleTest's hashing/comparison exactly -
 * that test's default-pose gate is deliberately left textually untouched (see its 156 re-pin
 * note), so the shared pieces live here for the posed tests instead of being extracted from it.
 */

/**
 * One dumped drawable: its vertex count, the oracle's position/uv rolling hashes, and the
 * post-update scalar channels ([opacity] and the multiply/screen RGBA the `--channels` flag adds).
 *
 * The channels are the cascade result, not the drawable's own keyform value - the oracle folds its
 * parent deformer chain and its ancestor parts in before exposing them - which is exactly what makes
 * them a usable gate on our own cascade.
 */
internal data class OracleEntry(
	val vtx: Int,
	val vposH: Double,
	val vuvH: Double,
	val opacity: Float,
	val multiplyRgba: List<Float>,
	val screenRgba: List<Float>,
	/** The runtime's post-update draw order (its rounded integer form of the blended float). */
	val drawOrder: Int = 0,
	/** The runtime's post-update RENDER order - the drawable's slot after draw-group depth sorting. */
	val renderOrder: Int = 0,
)

/**
 * One dumped offscreen (an `O` line): the static moc fields plus the post-update interpolated
 * channels (opacity, multiply/screen RGBA - the oracle's evalOffscreens output).
 */
internal data class OracleOffscreen(
	val ownerPartIndex: Int,
	val blendMode: Int,
	val constantFlags: Int,
	val maskIndices: List<Int>,
	val opacity: Float,
	val multiplyRgba: List<Float>,
	val screenRgba: List<Float>,
)

/**
 * A parsed dump: the model-space canvas header plus the per-drawable entries by id.
 *
 * The two index->id lists exist because a moc addresses parts and drawables positionally while the
 * export re-derives its own ordering, so ANY cross-file comparison of an index (an offscreen's owner,
 * a mask list) has to travel through the id or it compares two different numbering schemes.
 */
internal data class OracleDump(
	val pixelsPerUnit: Float,
	val originX: Float,
	val originY: Float,
	val entries: Map<String, OracleEntry>,
	val offscreens: List<OracleOffscreen> = emptyList(),
	/** Part ids in file-index order, from the `T` lines. */
	val partIds: List<String> = emptyList(),
	/** Drawable ids in file-index order, from the `D` lines. */
	val drawableIds: List<String> = emptyList(),
	/** Each drawable's deformed vertices in model units, x then y, from the `VP` lines; empty unless asked for. */
	val positions: Map<String, FloatArray> = emptyMap(),
)

/**
 * Reads the `# consistency=` verdict dump_model prints under `--check-consistency`.
 *
 * @param String output The dump's combined output.
 * @param File   moc3   The dumped model, for the failure message.
 * @return Boolean True when the runtime's consistency check accepted the file.
 */
private fun consistencyVerdict(output: String, moc3: File): Boolean =
	when {
		output.contains("# consistency=1") -> true

		output.contains("# consistency=0") -> false

		// A dump_model built before the flag ignores it, and a gate that cannot see the verdict must not
		// read as one that passed.
		else -> error("dump_model printed no consistency verdict for ${moc3.path}: rebuild it (make -C test/relive build/dump_model)")
	}

/**
 * Runs dump_model against [runtimeLib] and [moc3] at [pose] (empty = default pose) and parses the
 * canvas header plus the `T` (part), `O` (offscreen), and `D` (drawable) lines.
 *
 * Fails unless the runtime's consistency check accepts the file, so every oracle gate that dumps an
 * export also gates its consistency: a runtime that checks before loading refuses every file the
 * check rejects, and some of them still load without it.
 *
 * @param File    dumpModel     The dump_model binary.
 * @param File    runtimeLib    .so to dlopen - Must be compatible with the official Cubism API.
 * @param File    moc3          The model to dump.
 * @param Map     pose          Parameter id -> value written before csmUpdateModel.
 * @param Boolean withPositions Whether to read every drawable's deformed vertices too, for a per-vertex comparison.
 * @return OracleDump The parsed dump.
 */
internal fun runOracleDump(dumpModel: File, runtimeLib: File, moc3: File, pose: Map<String, Float>, withPositions: Boolean = false): OracleDump {
	val command = ArrayList<String>()
	command.add(dumpModel.absolutePath)
	command.add(runtimeLib.absolutePath)
	command.add(moc3.absolutePath)
	command.add("--update")
	// Adds mul=/scr= to each D line.  Always on: the extra columns cost nothing to parse and the
	// alternative is two dump invocations for tests that want geometry AND color.
	command.add("--channels")
	command.add("--check-consistency")

	if (withPositions) {
		command.add("--positions")
	}

	for ((parameterId, value) in pose) {
		command.add("--param")
		command.add("$parameterId=$value")
	}

	val process = ProcessBuilder(command).redirectErrorStream(true).start()
	val output = process.inputStream.bufferedReader().readText()
	val exit = process.waitFor()

	check(consistencyVerdict(output, moc3)) { "the runtime's consistency check rejected ${moc3.path}" }

	// The file is named because a non-zero exit IS the "does it even load" gate: without it a rejected
	// export reads as an unattributable crash in whichever model happened to be next.
	check(exit == 0) { "dump_model failed on ${moc3.path} (exit $exit): ${output.take(300)}" }

	val canvasRegex = Regex("""# canvas size=(\S+),(\S+) origin=(\S+),(\S+) ppu=(\S+)""")
	val canvas = canvasRegex.find(output) ?: error("no canvas header in dump")
	val idRegex = Regex("""id=(\S+)""")
	val vtxRegex = Regex("""vtx=(\d+)""")
	val vposRegex = Regex("""vpos_h=(\S+)""")
	val vuvRegex = Regex("""vuv_h=(\S+)""")
	// D-line channels: op= comes from --update, mul=/scr= from --channels.  Anchored to ` op=` with a
	// leading space so it cannot match the `vpos_h=`/`vuv_h=` suffixes or an id containing "op=".
	val opacityRegex = Regex(""" op=(\S+)""")
	val drawOrderRegex = Regex(""" draw=(-?\d+)""")
	val renderOrderRegex = Regex(""" render=(-?\d+)""")
	val multiplyRegex = Regex(""" mul=(\S+)""")
	val screenRegex = Regex(""" scr=(\S+)""")
	// O <i> owner=<d> blend=<d> cflag=0x<hex> masks=<n>:<i0>,<i1>,… op=<g> mul=<r>,<g>,<b>,<a> scr=<r>,<g>,<b>,<a>
	val offscreenRegex =
		Regex("""O \d+ owner=(-?\d+) blend=(-?\d+) cflag=0x([0-9a-fA-F]+) masks=\d+:(\S*) op=(\S+) mul=(\S+) scr=(\S+)""")
	val entries = HashMap<String, OracleEntry>()
	val positions = HashMap<String, FloatArray>()
	val offscreens = ArrayList<OracleOffscreen>()
	val partIds = ArrayList<String>()
	val drawableIds = ArrayList<String>()
	// T <index> id=<partId> parent=<index>
	val partRegex = Regex("""T \d+ id=(\S+)""")

	for (line in output.lineSequence()) {
		if (line.startsWith("T ")) {
			partRegex.find(line)?.let { partIds.add(it.groupValues[1]) }

			continue
		}

		if (line.startsWith("O ")) {
			val match = offscreenRegex.find(line) ?: continue
			offscreens.add(
				OracleOffscreen(
					ownerPartIndex = match.groupValues[1].toInt(),
					blendMode = match.groupValues[2].toInt(),
					constantFlags = match.groupValues[3].toInt(16),
					maskIndices = match.groupValues[4].split(',').mapNotNull { it.toIntOrNull() },
					opacity = match.groupValues[5].toFloat(),
					multiplyRgba = match.groupValues[6].split(',').map { it.toFloat() },
					screenRgba = match.groupValues[7].split(',').map { it.toFloat() },
				),
			)

			continue
		}

		// VP <drawableId> <x0> <y0> <x1> <y1> ...
		if (line.startsWith("VP ")) {
			val fields = line.split(' ')
			positions[fields[1]] = FloatArray(fields.size - 2) { componentIndex -> fields[componentIndex + 2].toFloatOrNull() ?: Float.NaN }

			continue
		}

		if (!line.startsWith("D ")) {
			continue
		}

		val id = idRegex.find(line)?.groupValues?.get(1) ?: continue
		// Recorded before the geometry parse: the id list is the file's INDEX ordering, so a line this
		// parser gives up on would silently shift every later index.
		drawableIds.add(id)
		val vtx = vtxRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
		// Non-finite hashes are kept rather than skipped, for the same reason: a dropped entry reads as
		// "the exported file has no such drawable", which points at the wrong thing entirely.
		val vposH = vposRegex.find(line)?.let { it.groupValues[1].toDoubleOrNull() ?: Double.NaN } ?: continue
		val vuvH = vuvRegex.find(line)?.let { it.groupValues[1].toDoubleOrNull() ?: Double.NaN } ?: continue
		val opacity = opacityRegex.find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: Float.NaN
		// A non-finite channel is DATA, not a parse error: the runtime prints "-nan" for a drawable whose
		// inputs went bad, and that is exactly the kind of thing a differential gate exists to catch.
		// Throwing here would turn a reportable mismatch into an unattributable test crash.
		val multiplyRgba =
			multiplyRegex.find(line)?.groupValues?.get(1)?.split(',')?.map { it.toFloatOrNull() ?: Float.NaN }
				?: emptyList()
		val screenRgba =
			screenRegex.find(line)?.groupValues?.get(1)?.split(',')?.map { it.toFloatOrNull() ?: Float.NaN }
				?: emptyList()
		val drawOrder = drawOrderRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
		val renderOrder = renderOrderRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
		entries[id] = OracleEntry(vtx, vposH, vuvH, opacity, multiplyRgba, screenRgba, drawOrder, renderOrder)
	}

	return OracleDump(
		pixelsPerUnit = canvas.groupValues[5].toFloat(),
		originX = canvas.groupValues[3].toFloat(),
		originY = canvas.groupValues[4].toFloat(),
		entries = entries,
		offscreens = offscreens,
		partIds = partIds,
		drawableIds = drawableIds,
		positions = positions,
	)
}

/**
 * A dumped drawable's deformed vertices in canvas pixels, the space our eval's world positions are in.
 *
 * @param OracleDump dump       A dump read with its positions.
 * @param String     drawableId The drawable.
 * @return FloatArray? The vertices, x then y, or null when the dump holds none for it or the runtime never
 *   evaluated it.
 */
internal fun oracleCanvasPositions(dump: OracleDump, drawableId: String): FloatArray? {
	val entry = dump.entries[drawableId] ?: return null
	val model = dump.positions[drawableId] ?: return null

	if (oracleNeverEvaluated(entry)) {
		return null
	}

	// The inverse of the mapping oracleTransformedHash hashes our positions through.
	return FloatArray(model.size) { componentIndex -> if (componentIndex % 2 == 0) model[componentIndex] * dump.pixelsPerUnit + dump.originX else model[componentIndex] * dump.pixelsPerUnit - dump.originY }
}

/**
 * The corpus's CMO3 projects that have a MOC3 bake, joined by base name: `cmo3.probe`'s files against the mocs under
 * `moc3.samples`, outside any `work/` directory.
 *
 * @return List<Triple<String, File, File>> Each (base name, cmo3, moc3) triple, by name; empty when either
 *   property is unset.
 */
internal fun corpusTwins(): List<Triple<String, File, File>> {
	val cmo3Files =
		System.getProperty("cmo3.probe")
			?.split(',')
			?.map { path -> File(path.trim()) }
			?.filter { file -> file.isFile }
			?.associateBy { file -> file.nameWithoutExtension }
			.orEmpty()
	val moc3Files =
		System.getProperty("moc3.samples")
			?.let(::File)
			?.takeIf { directory -> directory.isDirectory }
			?.walkTopDown()
			?.filter { file -> file.isFile && file.extension == "moc3" && file.parentFile?.name != "work" }
			?.associateBy { file -> file.nameWithoutExtension }
			.orEmpty()

	return cmo3Files.keys
		.intersect(moc3Files.keys)
		.sorted()
		.map { name -> Triple(name, cmo3Files.getValue(name), moc3Files.getValue(name)) }
}

/**
 * The corpus's MOC3 files: every moc under `moc3.samples`, outside any `work/` directory, by name.
 *
 * @return List<File> The files; empty when the property is unset.
 */
internal fun corpusMocs(): List<File> =
	System.getProperty("moc3.samples")
		?.let(::File)
		?.takeIf { directory -> directory.isDirectory }
		?.walkTopDown()
		?.filter { file -> file.isFile && file.extension == "moc3" && file.parentFile?.name != "work" }
		?.sortedBy { file -> file.nameWithoutExtension }
		?.toList()
		.orEmpty()

/** The oracle's rolling hash, `hp = hp*1.0000001 + v`, over canvas->model transformed vertices. */
internal fun oracleTransformedHash(world: FloatArray, offsetX: Float, offsetY: Float, scale: Float): Double {
	var hash = 0.0
	var index = 0

	while (index < world.size) {
		hash = hash * 1.0000001 + (world[index] - offsetX) / scale
		hash = hash * 1.0000001 + (world[index + 1] - offsetY) / scale
		index += 2
	}

	return hash
}

/** Relative/absolute closeness at the oracle's 1e-5 tolerance (mirrors DeformationOracleTest). */
internal fun oracleCloseEnough(first: Double, second: Double): Boolean {
	val scale = maxOf(1.0, abs(first), abs(second))

	return abs(first - second) <= 1e-5 * scale
}

/**
 * Compares one RGBA channel row, recording a mismatch per differing component.
 *
 * @param ArrayList mismatches The shared collector.
 * @param String    fileName   The model being compared.
 * @param String    subject    The drawable id or offscreen being compared.
 * @param String    channel    The channel name for the message.
 * @param List      expected   The source file's row.
 * @param List      actual     The exported file's row.
 */
internal fun compareOracleChannel(
	mismatches: ArrayList<String>,
	fileName: String,
	subject: String,
	channel: String,
	expected: List<Float>,
	actual: List<Float>,
) {
	if (expected.size != actual.size) {
		mismatches.add("$fileName $subject $channel arity: ${expected.size} vs ${actual.size}")

		return
	}

	for (component in expected.indices) {
		if (!oracleCloseEnough(expected[component].toDouble(), actual[component].toDouble())) {
			mismatches.add("$fileName $subject $channel[$component]: ${expected[component]} vs ${actual[component]}")

			return
		}
	}
}

/**
 * Whether the oracle never evaluated [entry] - an all-zero row rather than a real result.
 *
 * The runtime leaves a drawable untouched when nothing drives it at this pose, and the zeroed row is
 * indistinguishable from a legitimately transparent one by value alone; the combination of a zero
 * position hash AND zero opacity AND a zero (not white) multiply is what separates them, since an
 * evaluated drawable still reports real geometry and a white multiply.
 *
 * @param OracleEntry entry The dumped drawable.
 * @return Boolean True when the oracle never evaluated it.
 */
internal fun oracleNeverEvaluated(entry: OracleEntry): Boolean =
	entry.vposH == 0.0 &&
		entry.opacity == 0f &&
		entry.multiplyRgba.size == 4 &&
		entry.multiplyRgba[0] == 0f &&
		entry.multiplyRgba[1] == 0f &&
		entry.multiplyRgba[2] == 0f

/**
 * How our CPU eval of a puppet lines up with the runtime's dump of a moc at one pose, drawable by drawable.
 *
 * @property Int         compared           Drawables the dump lists that our eval draws.
 * @property Int         positionMatched    Of [compared], those whose position hash matches the dump's.
 * @property Double      worstPositionError The worst relative position-hash error among the rest of [compared], 0 when none.
 * @property Set<String> agreed             Drawables both sides agree on: hidden on both, or drawn on both with a matching position
 *   hash and opacity.
 */
internal class OraclePoseComparison(
	val compared: Int,
	val positionMatched: Int,
	val worstPositionError: Double,
	val agreed: Set<String>,
)

/**
 * Evaluates [puppet] at [pose] on the CPU and compares each drawable against the runtime's dump of [moc3] at the same pose.
 *
 * The positions go through the moc's own canvas transform, `(x - ox) / ppu, (y + oy) / ppu` (our eval has already negated
 * y), so [puppet] must be canvas-space: a `.cmo3` import, or a moc import passed through `restMeshesToCanvasSpace`.
 *
 * @param PuppetModel        puppet     The rig to evaluate.
 * @param File               dumpModel  The dump_model binary.
 * @param File               runtimeLib The runtime to dlopen.
 * @param File               moc3       The model the runtime dumps.
 * @param Map<String, Float> pose       Parameter id -> value, handed to both sides unchanged.
 * @return OraclePoseComparison The comparison.
 */
internal fun compareWithOracle(
	puppet: PuppetModel,
	dumpModel: File,
	runtimeLib: File,
	moc3: File,
	pose: Map<String, Float>,
): OraclePoseComparison {
	val geometry = CpuDeformationEvaluator().evaluate(puppet, pose.mapKeys { (parameterId, _) -> ParameterId(parameterId) })
	val dump = runOracleDump(dumpModel, runtimeLib, moc3, pose)
	var compared = 0
	var positionMatched = 0
	var worst = 0.0
	val agreed = HashSet<String>()

	for (drawable in puppet.drawables) {
		val entry = dump.entries[drawable.id.raw] ?: continue
		val world = geometry.worldPositions[drawable.id]

		if (world == null) {
			if (oracleNeverEvaluated(entry)) {
				agreed.add(drawable.id.raw)
			}

			continue
		}

		compared++
		val hash = oracleTransformedHash(world, dump.originX, -dump.originY, dump.pixelsPerUnit)
		val positionMatches = oracleCloseEnough(hash, entry.vposH)

		if (positionMatches) {
			positionMatched++
		} else {
			worst = maxOf(worst, abs(hash - entry.vposH) / maxOf(1.0, abs(entry.vposH)))
		}

		val opacity = geometry.opacity[drawable.id]

		if (positionMatches && opacity != null && !oracleNeverEvaluated(entry) && oracleCloseEnough(opacity.toDouble(), entry.opacity.toDouble())) {
			agreed.add(drawable.id.raw)
		}
	}

	return OraclePoseComparison(compared, positionMatched, worst, agreed)
}