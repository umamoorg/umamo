package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CArtMeshForm
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.identity.Id
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Corpus end-to-end test for draw order: bumps the backmost drawable's keyform draw order in memory
 * and asserts the import, eval, and [paintOrder] pipeline moves it to the front.
 * Gated on `-Dcmo3.sample`; self-skips without it.
 */
class RenderOrderCorpusTest {
	private fun elements(collection: Any?): List<Any?> =
		when (collection) {
			is Map<*, *> -> collection.values.toList()
			is Iterable<*> -> collection.toList()
			is Array<*> -> collection.toList()
			else -> emptyList()
		}

	@Test
	fun bumpedDrawOrderPaintsFrontmostOnCorpus() {
		val file = File(System.getProperty("cmo3.sample") ?: "")
		Assume.assumeTrue("[ord-e2e] no cmo3.sample corpus model", file.isFile)
		val root = Cmo3.read(file).root as? CModelSource ?: skipTest("[ord-e2e] ${file.name}: root is not a CModelSource")

		// Find the backmost drawable under default order (all equal, so base parts-tree order applies).
		val baseline = Cmo3Import.fromModelSource(root)
		val backmost = baseline.drawables.firstOrNull() ?: skipTest("[ord-e2e] ${file.name} has no drawables")
		val defaultOrder = paintOrder(baseline.drawables.map { it.id }, emptyMap())
		assertEquals(backmost.id, defaultOrder.first(), "precondition: target starts backmost")
		assertNotEquals(backmost.id, defaultOrder.last(), "precondition: target is not already frontmost")

		// Raise that drawable's keyform draw order on the shared graph, then re-run the full pipeline.
		val artMeshes = elements((root.drawableSourceSet as? CDrawableSourceSet)?._sources).filterIsInstance<CArtMeshSource>()
		val target = artMeshes.firstOrNull { (it.id as? Id)?.idstr == backmost.id.raw } ?: skipTest("[ord-e2e] ${file.name}: the backmost drawable has no art mesh source")
		elements(target.keyforms).filterIsInstance<CArtMeshForm>().forEach { it.drawOrder = 999 }

		val puppet = Cmo3Import.fromModelSource(root)
		val geometry = CpuDeformationEvaluator().evaluate(puppet, emptyMap())
		val order = paintOrder(puppet.drawables.map { it.id }, geometry.drawOrder)
		assertEquals(backmost.id, order.last(), "raised draw order should paint frontmost")
	}
}