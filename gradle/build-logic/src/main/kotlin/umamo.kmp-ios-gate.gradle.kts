// Convention plugin: wire iosArm64 main and test compiles into `check`.
//
// iosArm64 is a device target with no runnable test task, so `check` skips compiling it unless
// wired explicitly.  Both main and test source sets are included to catch commonMain/commonTest
// platform leaks during `./gradlew check`.

// `withId` avoids depending on plugin application order.
plugins.withId("org.jetbrains.kotlin.multiplatform") {
	tasks.named("check") {
		dependsOn("compileKotlinIosArm64", "compileTestKotlinIosArm64")
	}
}