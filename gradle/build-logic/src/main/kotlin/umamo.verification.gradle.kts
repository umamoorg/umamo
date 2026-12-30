// Root-project convention plugin for verification reporting and targeted checks:
//
//   1. Build summary with a `VERDICT:` line distinguishing OK, INCOMPLETE (skipped/no-source requested
//      tasks), and FAILED runs.  See VerificationSummaryService.
//   2. `./gradlew verifyChanged` (optional `-PverifyBase=<ref>`), wiring tests, compile gates, and lint
//      for changed files.  See planVerification.
//   3. `checkModuleBoundaries`, comparing module dependencies to gradle/module-dependencies.txt.
//      See CheckModuleBoundariesTask.

import org.umamo.buildlogic.BuildEventServices
import org.umamo.buildlogic.CheckModuleBoundariesTask
import org.umamo.buildlogic.ModuleFacts
import org.umamo.buildlogic.VerificationSummaryService
import org.umamo.buildlogic.VerifyChangedTask
import org.umamo.buildlogic.isTestConfiguration
import org.umamo.buildlogic.planVerification

// Plain strings, so the configuration cache stores values and no project reference.
val projectDirectories = allprojects.associate { module -> module.path to module.projectDir.absolutePath } + gradle.includedBuilds.associate { includedBuild -> ":" + includedBuild.name to includedBuild.projectDir.absolutePath }
val requestedTaskNames = gradle.startParameter.taskNames

val verificationSummary =
	gradle.sharedServices.registerIfAbsent("umamoVerificationSummary", VerificationSummaryService::class) {
		parameters.projectDirectories.set(projectDirectories)
		parameters.requestedTasks.set(requestedTaskNames)
	}

objects.newInstance<BuildEventServices>().listenerRegistry.onTaskCompletion(verificationSummary)

// Only compute the plan when requested so git status does not invalidate the configuration cache on unrelated builds.
val verifyChangedRequested = requestedTaskNames.any { taskName -> taskName.trimStart(':') == "verifyChanged" }

val verifyChanged =
	tasks.register<VerifyChangedTask>("verifyChanged") {
		group = "verification"
		description = "Runs the tests, compile gates, and lint that cover the files changed in the working tree."
		planned.set(verifyChangedRequested)
		report.set(emptyList())
	}

/**
 * Asks git for a list of paths.
 *
 * @param String arguments The git arguments, after the options that keep its output plain.
 * @return List<String> The paths git printed, from the repository root.
 */
fun gitPaths(vararg arguments: String): List<String> =
	providers
		.exec {
			workingDir = rootDir
			// Keep non-ASCII paths unescaped.
			commandLine(listOf("git", "-c", "core.quotePath=false") + arguments)
		}.standardOutput.asText
		.get()
		.lines()
		.filter { line -> line.isNotBlank() }

if (verifyChangedRequested) {
	val baseRef = providers.gradleProperty("verifyBase").orNull
	// With a base ref, include commits since the merge base plus uncommitted changes.
	val trackedChanges = if (baseRef == null) gitPaths("diff", "--name-only", "HEAD") else gitPaths("diff", "--name-only", "--merge-base", baseRef)
	val changedFiles = (trackedChanges + gitPaths("ls-files", "--others", "--exclude-standard")).distinct().sorted()
	val repositoryRoot = rootDir

	// Which tasks a module has, and what it depends on, is only known once every module is configured.
	gradle.projectsEvaluated {
		val modules =
			subprojects.map { module ->
				ModuleFacts(
					path = module.path,
					directory = module.projectDir.relativeTo(repositoryRoot).invariantSeparatorsPath,
					taskNames = module.tasks.names.toSet(),
					dependencies =
						module.configurations
							.flatMap { configuration -> configuration.dependencies.withType<ProjectDependency>().map { dependency -> dependency.path } }
							.toSet() - module.path,
				)
			}
		val plan = planVerification(changedFiles, modules)

		verifyChanged.configure {
			dependsOn(plan.taskPaths)

			if (plan.ruleSetTests) {
				dependsOn(gradle.includedBuild("ktlint-rules").task(":test"))
			}

			if (plan.buildLogicTests) {
				dependsOn(gradle.includedBuild("build-logic").task(":test"))
			}

			report.set(plan.report)
		}
	}
}

tasks.register<CheckModuleBoundariesTask>("checkModuleBoundaries") {
	group = "verification"
	description = "Fails if a module's shipping source sets depend on a module that gradle/module-dependencies.txt does not list for it."
	table.set(layout.projectDirectory.file("gradle/module-dependencies.txt"))
	report.set(layout.buildDirectory.file("reports/module-dependencies.txt"))
	// Read when the task graph is built, by which time every module has declared its dependencies.
	actualEdges.set(
		provider {
			subprojects.associate { module ->
				module.path to
					module.configurations
						.filter { configuration -> !isTestConfiguration(configuration.name) }
						.flatMap { configuration -> configuration.dependencies.withType<ProjectDependency>().map { dependency -> dependency.path } }
						.filter { dependencyPath -> dependencyPath != module.path }
						.distinct()
						.sorted()
			}
		},
	)
}