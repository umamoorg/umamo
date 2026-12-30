package org.umamo.buildlogic

import java.io.File

/**
 * One path-valued system property a module forwards to its test JVMs.
 *
 * @param String  name                  The system property name, e.g. "cmo3.sample".
 * @param String? corpusRelativeDefault A module-specific default, relative to test/corpus, or null to
 *                                      take whatever [sharedCorpusDefault] has for this name (which may itself be nothing,
 *                                      leaving the property explicit-`-D`-only).
 */
data class CorpusSampleProperty(
	val name: String,
	val corpusRelativeDefault: String?,
)

/**
 * Declares which corpus-backed system properties a module's test JVMs receive.
 *
 * Registered by the `umamo.test-corpus` convention plugin as `umamoTestCorpus`; see that plugin for
 * the resolution rules, and org.umamo.buildlogic.sharedCorpusDefault for the shared default table.
 */
abstract class TestCorpusExtension {
	/** The declared path-valued properties, in declaration order.  Read by the convention plugin. */
	val sampleProperties: MutableList<CorpusSampleProperty> = mutableListOf()

	/** The declared plain flags.  Read by the convention plugin. */
	val flagProperties: MutableList<String> = mutableListOf()

	/** The test JVM heap, or null to leave Gradle's default.  Read by the convention plugin. */
	var testMaxHeap: String? = null
		private set

	/**
	 * Forwards path-valued sample properties, defaulted from the shared corpus table.
	 *
	 * A name the shared table has no entry for is still forwarded — it simply has no default, so it
	 * only reaches the test JVM when an explicit `-D` is passed.
	 *
	 * @param String propertyNames The system property names.
	 */
	fun sample(vararg propertyNames: String) {
		for (propertyName in propertyNames) {
			sampleProperties += CorpusSampleProperty(propertyName, null)
		}
	}

	/**
	 * Forwards one path-valued sample property with a module-specific default.
	 *
	 * Use when the shared table intentionally omits the property (e.g., `moc3.sample`, which only
	 * `:ui` defaults while `:interop` and `:render` keep it explicit-only).
	 *
	 * @param String propertyName       The system property name.
	 * @param String corpusRelativePath The default, relative to test/corpus; used only if it exists.
	 */
	fun sampleWithCorpusDefault(
		propertyName: String,
		corpusRelativePath: String,
	) {
		sampleProperties += CorpusSampleProperty(propertyName, corpusRelativePath)
	}

	/**
	 * Forwards on/off flags verbatim without path resolution or existence checks.
	 *
	 * @param String propertyNames The system property names.
	 */
	fun flag(vararg propertyNames: String) {
		flagProperties += propertyNames
	}

	/**
	 * Sets the heap for this module's test JVMs.
	 *
	 * @param String size A JVM heap size, e.g. "4g".
	 */
	fun maxHeap(size: String) {
		testMaxHeap = size
	}
}

/**
 * Returns the shared corpus default for [propertyName], or null when none is configured.
 *
 * @param File   corpusDirectory The local golden corpus root (gitignored; may be absent).
 * @param String propertyName    The system property name.
 * @return String? The default value, or null when there is none.
 */
fun sharedCorpusDefault(
	corpusDirectory: File,
	propertyName: String,
): String? {
	if (!corpusDirectory.isDirectory) {
		return null
	}

	return when (propertyName) {
		// Pinned to EricaTamamo.cmo3: :format tests assert its exact counts (180 image resources, 926
		// CAFF entries, 158 import PIs), and it carries glue affecters for :render's glue gates.
		"cmo3.sample" -> {
			corpusDirectory.resolve("cmo3/EricaTamamo.cmo3").takeIf { it.isFile }?.absolutePath
		}

		// Every .cmo3 in the corpus (Cubism 3.x/4.x/5.3) so cross-version checks and ModelGenerator
		// cover the union of fields and enum constants across all samples.
		"cmo3.probe", "cmo3.gensample" -> {
			corpusDirectory
				.resolve("cmo3")
				.listFiles { candidate -> candidate.isFile && candidate.extension == "cmo3" }
				?.sortedBy { it.name }
				?.joinToString(",") { it.absolutePath }
				?.takeIf { it.isNotEmpty() }
		}

		// The whole moc3 tree — the decode/lowering/bake/probe gates walk it.
		"moc3.samples" -> {
			corpusDirectory.resolve("moc3").takeIf { it.isDirectory }?.absolutePath
		}

		// Largest corpus model (1330 drawables, 220k vertices), used by perf probes in :ui and :render.
		"moc3.perfSample" -> {
			corpusDirectory.resolve("moc3/modelF/modelF.moc3").takeIf { it.isFile }?.absolutePath
		}

		// `moc3.sample` (singular) is intentionally absent: :ui sets a module-specific default while
		// :interop and :render keep it explicit-only.
		else -> {
			null
		}
	}
}

/**
 * Resolves [sampleProperty] for test JVMs, or returns null so gated tests skip.
 *
 * Checks an explicit `-D` value first (relative paths resolve against the repo root and must
 * exist, or the build fails), then falls back to the module default or [sharedCorpusDefault].
 *
 * @param File                 repositoryRoot  The repo root, which relative `-D` values resolve against.
 * @param File                 corpusDirectory The local golden corpus root (test/corpus).
 * @param CorpusSampleProperty sampleProperty  The property being resolved.
 * @return String? The absolute path (or comma-separated paths), or null.
 */
fun resolveCorpusSample(
	repositoryRoot: File,
	corpusDirectory: File,
	sampleProperty: CorpusSampleProperty,
): String? {
	val explicitValue =
		System.getProperty(sampleProperty.name)
			?: return moduleOrSharedDefault(corpusDirectory, sampleProperty)

	// Some properties (cmo3.probe) carry a comma-separated list; resolve each element.  File.resolve
	// returns an absolute argument unchanged, so this handles both forms.
	val resolvedValue =
		explicitValue
			.split(',')
			.filter { it.isNotBlank() }
			.joinToString(",") { path -> repositoryRoot.resolve(path.trim()).absolutePath }

	// Fail loudly rather than let the gated test skip-and-pass on a typo.
	for (path in resolvedValue.split(',')) {
		require(File(path).exists()) {
			"-D${sampleProperty.name}=$explicitValue resolves to '$path', which does not exist. " +
				"Relative values resolve against the repo root ($repositoryRoot)."
		}
	}

	return resolvedValue
}

/**
 * The default for [sampleProperty]: its own corpus-relative path when it declared one, else the table.
 *
 * @param File                 corpusDirectory The local golden corpus root.
 * @param CorpusSampleProperty sampleProperty  The property being defaulted.
 * @return String? The absolute path, or null when there is no default or no corpus.
 */
private fun moduleOrSharedDefault(
	corpusDirectory: File,
	sampleProperty: CorpusSampleProperty,
): String? {
	val corpusRelativeDefault =
		sampleProperty.corpusRelativeDefault
			?: return sharedCorpusDefault(corpusDirectory, sampleProperty.name)

	return corpusDirectory.resolve(corpusRelativeDefault).takeIf { it.exists() }?.absolutePath
}