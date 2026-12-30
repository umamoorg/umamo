// Build script for the convention plugins.  `kotlin-dsl` turns each *.gradle.kts under
// src/main/kotlin into a precompiled script plugin whose id matches its filename without the
// extension; plain .kt files alongside them hold shared helpers (org.umamo.buildlogic).

import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
	`kotlin-dsl`
}

// Pin the same JDK 21 toolchain as the modules so script compilation does not depend on the daemon JVM.
kotlin {
	jvmToolchain(21)
}

dependencies {
	// Library coordinate (not the plugin marker): build-logic configures KGP via its API without
	// applying it, while sharing the catalog's kotlin version so the two stay in sync.
	implementation(libs.kotlinGradlePlugin)

	testImplementation(kotlin("test"))
}

tasks.test {
	useJUnitPlatform()

	testLogging {
		events("passed", "skipped", "failed")
		exceptionFormat = TestExceptionFormat.FULL
	}
}