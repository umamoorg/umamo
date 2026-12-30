package org.umamo.format.cmo3

import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test

/**
 * Debugging aid: re-saves -Dcmo3.resave files through Cmo3.read and Cmo3.write into build/ for
 * byte comparison and manual checks in Cubism Editor.  Explicit-only so plain test runs skip it.
 */
class Cmo3ResaveDumpTest {
	@Test
	fun dumpResaves() {
		val spec = System.getProperty("cmo3.resave") ?: skipTest("cmo3.resave not present; skipping resave dump")

		for (file in spec.split(',').map { File(it.trim()) }.filter { it.isFile }) {
			val resaved = Cmo3.write(Cmo3.read(file.readBytes()))
			val target = File("build/resave-${file.name}")
			target.parentFile.mkdirs()
			target.writeBytes(resaved)
			println("wrote ${target.absolutePath} (${resaved.size} bytes, original ${file.length()})")
		}
	}
}