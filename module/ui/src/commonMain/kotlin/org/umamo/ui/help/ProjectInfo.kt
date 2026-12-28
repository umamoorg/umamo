package org.umamo.ui.help

/**
 * Application version and project URLs.  `gradle/project-version.gradle.kts` parses the [VERSION]
 * line directly for Android and desktop packaging, so do not define the version elsewhere.  Between
 * releases, `master` carries the next `MAJOR.MINOR.PATCH` with a `-dev` suffix (`RELEASING.md`).
 */
object ProjectInfo {
	const val VERSION = "0.7.0-dev"
	const val WEB_SITE_URL = "https://umamo.org"
	const val SOURCE_CODE_URL = "https://github.com/umamoorg/umamo"
	const val DOCUMENTATION_URL = "https://docs.umamo.org/"
	const val RELEASES_URL = "https://github.com/umamoorg/umamo/releases"
	const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/umamoorg/umamo/releases/latest"
	const val DOWNLOAD_URL = "https://www.umamo.org/#download"
}