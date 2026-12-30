// :cli (app/cli) — headless diagnostic tool for dump / extract / atlas / convert / diff over cmo3,
// moc3, and source artwork files.  JVM-only; avoids :ui (which pulls in Compose) and :edit.
plugins {
	alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
	jvmToolchain(21)
	jvm()

	sourceSets {
		jvmMain {
			dependencies {
				// :interop api-exposes :format and :runtime, so those come transitively.
				implementation(project(":interop"))
				// restMeshesToCanvasSpace / canvasToParentSpaceFor and the atlas texture helpers.
				implementation(project(":render"))
			}
		}
	}
}

// Hand-registered JavaExec to avoid applying the compose.desktop application plugin.  Captures only
// file collections (never Project) to stay configuration-cache safe.
val cliMainCompilation = kotlin.jvm().compilations.getByName("main")
val repositoryRoot = rootDir

tasks.register<JavaExec>("run") {
	group = "application"
	description = "Runs the Umamo diagnostic CLI; pass arguments with --args=\"dump model.moc3\"."
	mainClass.set("org.umamo.cli.MainKt")
	classpath(cliMainCompilation.output.allOutputs, cliMainCompilation.runtimeDependencyFiles)
	// Resolve relative file arguments against the repo root instead of this subproject's directory.
	workingDir = repositoryRoot
	// Atlas packing holds every source layer's pixels plus the composed pages in memory.
	maxHeapSize = "6g"
}