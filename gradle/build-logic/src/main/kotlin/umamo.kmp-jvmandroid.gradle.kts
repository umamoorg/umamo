// Convention plugin: defines the `jvmAndroidMain` source-set group shared by desktop JVM and Android.
// Applied as `id("umamo.kmp-jvmandroid")` after the Kotlin Multiplatform plugin.

// `applyDefaultHierarchyTemplate` with a describe block is still experimental in KGP.
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

// `withId` avoids depending on plugin application order.
plugins.withId("org.jetbrains.kotlin.multiplatform") {
	extensions.configure<KotlinMultiplatformExtension> {
		// Using a template group (rather than raw `dependsOn`) keeps the auto-wired commonMain edges
		// intact and avoids the "default hierarchy not applied" warning.
		applyDefaultHierarchyTemplate {
			common {
				group("jvmAndroid") {
					withJvm()
					withAndroidTarget()
				}
			}
		}

		// withAndroidTarget() matches only the legacy android target, not AGP 9's KMP android-library
		// target (`com.android.kotlin.multiplatform.library`), so wire androidMain -> jvmAndroidMain
		// explicitly regardless of which source set is configured last.
		val kotlinSourceSets = sourceSets
		kotlinSourceSets.configureEach {
			val configuredSourceSet = this

			when (configuredSourceSet.name) {
				"jvmAndroidMain" -> {
					kotlinSourceSets.findByName("androidMain")?.dependsOn(configuredSourceSet)
				}

				"androidMain" -> {
					kotlinSourceSets.findByName("jvmAndroidMain")?.let { jvmAndroidMain ->
						configuredSourceSet.dependsOn(jvmAndroidMain)
					}
				}
			}
		}
	}
}