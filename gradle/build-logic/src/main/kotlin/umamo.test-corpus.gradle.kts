// Convention plugin that forwards the golden corpus and `-D` overrides to a module's test JVMs.
//
// Usage:
//     umamoTestCorpus {
//         maxHeap("4g")
//         sample("cmo3.sample", "cmo3.probe")
//         sampleWithCorpusDefault("moc3.sample", "moc3/modelA/modelA.moc3")
//         flag("umamo.requireGl")
//     }
//
// See org.umamo.buildlogic.resolveCorpusSample and org.umamo.buildlogic.sharedCorpusDefault.

import org.umamo.buildlogic.TestCorpusExtension
import org.umamo.buildlogic.resolveCorpusSample

val umamoTestCorpus = extensions.create<TestCorpusExtension>("umamoTestCorpus")

// Captured as plain Files so the configuration cache stores values, not a project reference.
val repositoryRoot = rootDir

/** The local golden corpus root.  Gitignored, so absent on CI and on a fresh clone. */
val corpusDirectory = rootDir.resolve("test/corpus")

tasks.withType<Test>().configureEach {
	// Read at task-realization time, which is after the module's `umamoTestCorpus { }` block has run.
	umamoTestCorpus.testMaxHeap?.let { heapSize ->
		maxHeapSize = heapSize
	}

	for (sampleProperty in umamoTestCorpus.sampleProperties) {
		resolveCorpusSample(repositoryRoot, corpusDirectory, sampleProperty)?.let { resolvedValue ->
			systemProperty(sampleProperty.name, resolvedValue)
		}
	}

	for (flagName in umamoTestCorpus.flagProperties) {
		System.getProperty(flagName)?.let { flagValue ->
			systemProperty(flagName, flagValue)
		}
	}
}