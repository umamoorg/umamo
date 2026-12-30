// Shared application-version resolution for :desktop and :android.  Parses ProjectInfo.VERSION via
// providers.fileContents so the configuration cache invalidates when it changes.
//
// Exposes two extra properties:
//   umamoVersion        — full string, e.g. "0.4.0-dev" (jar names, Android versionName)
//   umamoVersionNumeric — MAJOR.MINOR.PATCH, e.g. "0.4.0" (jpackage rejects suffixes)

val projectInfoFile =
	rootProject.layout.projectDirectory.file("module/ui/src/commonMain/kotlin/org/umamo/ui/help/ProjectInfo.kt")
val projectInfoText = providers.fileContents(projectInfoFile).asText.get()
val versionMatch =
	Regex("""VERSION\s*=\s*"([^"]+)"""").find(projectInfoText)
		?: error("ProjectInfo.kt: VERSION constant not found; the build derives its version from it")
val fullVersion = versionMatch.groupValues[1]
val numericVersion = fullVersion.substringBefore('-')
require(numericVersion.matches(Regex("""\d+\.\d+\.\d+"""))) {
	"ProjectInfo.VERSION '$fullVersion' does not start with numeric MAJOR.MINOR.PATCH"
}

extra["umamoVersion"] = fullVersion
extra["umamoVersionNumeric"] = numericVersion
