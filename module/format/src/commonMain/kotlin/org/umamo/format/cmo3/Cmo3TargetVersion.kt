package org.umamo.format.cmo3

/**
 * The Cubism SDK version ladder encoded by `CModelSource.targetVersionNo`.
 *
 * On-disk values use era-specific literals (3.x = major*1000 + minor*10, 4.0 = major*100000,
 * 4.2+ = major*1_000_000 + minor*10_000).  Corpus evidence:
 *
 *   Cubism 3.0 -> 3000     (modelD - older editors)
 *   Cubism 3.3 -> 3030     (ModelWith[out]OffscreenSDK3.3)
 *   Cubism 4.0 -> 400000   (EricaTamamo, ModelWithoutOffscreenSDK4.0)
 *   Cubism 4.2 -> 4020000  (ModelWithoutOffscreenSDK4.2)
 *   Cubism 5.0 -> 5000000  (modelB, modelC)
 *   Cubism 5.3 -> 5030000  (modelA, ModelWithOffscreen family)
 *   SDK(N/A)   -> 9000000  (ModelWithoutOffscreenSDKNA) - see [LATEST_VERSION_NO]
 */
enum class Cmo3TargetVersion(val major: Int, val minor: Int, val versionNo: Int) {
	// CMO3: CModelSource field targetVersionNo - one entry per observed literal (table above).
	V30(3, 0, 3_000),
	V33(3, 3, 3_030),
	V40(4, 0, 400_000),
	V42(4, 2, 4_020_000),
	V50(5, 0, 5_000_000),
	V53(5, 3, 5_030_000),
	;

	/**
	 * The value this version would take under the modern 4.2+ scheme, accepted as a tolerant-read
	 * alias because a future editor revision normalizing old projects would most plausibly emit it.
	 */
	private val modernVersionNo: Int
		get() = major * 1_000_000 + minor * 10_000

	companion object {
		/**
		 * The value written for "SDK(N/A)/Latest Cubism" (no version ceiling).
		 * CMO3: CModelSource field targetVersionNo.  Excluded from the enum so [fromVersionNo]
		 * returns null for it.
		 */
		const val LATEST_VERSION_NO: Int = 9_000_000

		/**
		 * Decodes a raw `targetVersionNo`, matching era-specific literals first and modern-scheme
		 * equivalents as a fallback.  Returns null for absent, unknown, or [LATEST_VERSION_NO].
		 *
		 * @param Int? versionNo The raw field value, or null when the document carries none.
		 * @return Cmo3TargetVersion? The matching version, or null for no/unknown version.
		 */
		fun fromVersionNo(versionNo: Int?): Cmo3TargetVersion? {
			// CMO3: CModelSource field targetVersionNo.
			if (versionNo == null) {
				return null
			}

			return entries.firstOrNull { it.versionNo == versionNo }
				?: entries.firstOrNull { it.modernVersionNo == versionNo }
		}
	}
}