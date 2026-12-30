package org.umamo.testkit

import org.junit.AssumptionViolatedException
import java.io.File

/**
 * Ends the calling test as skipped with [reason], rather than returning silently as passed.
 *
 * @param String reason Why the test cannot run.
 * @return Nothing Never returns.
 */
fun skipTest(reason: String): Nothing = throw AssumptionViolatedException(reason)

/**
 * Resolves the file or directory a `-D` property names, skipping the calling test when there is none.
 *
 * @param String property The system property that carries the path.
 * @return File The file or directory, which exists.
 */
fun requireSample(property: String): File = System.getProperty(property)?.let(::File)?.takeIf { file -> file.exists() } ?: skipTest("absent -D$property")