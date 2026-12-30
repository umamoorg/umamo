// :testkit provides JVM test helpers for skipping tests when corpus samples or other prerequisites are absent.
// JVM-only because gated tests are jvmTest and JUnit's AssumptionViolatedException is JVM-only.
plugins {
	alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
	jvmToolchain(21)
	jvm()

	sourceSets {
		jvmMain {
			dependencies {
				// The JUnit 4 the Kotlin plugin gives every jvmTest, by the same coordinate, so the exception a
				// skip throws is the class the tests' runner catches.
				implementation(kotlin("test-junit"))
			}
		}
		jvmTest {
			dependencies {
				implementation(kotlin("test"))
			}
		}
	}
}