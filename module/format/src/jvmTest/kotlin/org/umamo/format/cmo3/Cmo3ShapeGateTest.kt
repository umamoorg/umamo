package org.umamo.format.cmo3

import org.jdom.Element
import org.umamo.format.cmo3.caff.CaffArchive
import org.umamo.format.cmo3.caff.CaffCodec
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.custom.GEditableMesh2
import org.umamo.format.cmo3.model.drawable.MeshPointRef
import org.umamo.format.cmo3.model.drawable.PointInTriangle
import org.umamo.format.cmo3.model.gen.CArtMeshForm
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CControllerExtension
import org.umamo.format.cmo3.model.gen.CControllerPoint
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CEditableMeshExtension
import org.umamo.format.cmo3.model.gen.CTopologyObserverExtension
import org.umamo.format.cmo3.model.gen.TargetPoint
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.identity.Id
import org.umamo.format.cmo3.xml.XmlCodec
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Element-SHAPE gate: every class element an Umamo-written CMO3 emits must carry a field set the
 * official editor also writes somewhere in the corpus.
 *
 * The editor's custom deserializers dereference fields unconditionally, so a shape it has never
 * produced is a shape it may not survive - and the failure is a load-time NPE, not a validation
 * message.  Two rounds of official-editor rejection were exactly this: a CPartForm carrying
 * drawOrder + opacity but no multiply/screen colors (the corpus only ever has all five, or the
 * pre-5.3 drawOrder-only shape), and forms missing the mandatory notes string.  Presence audits
 * per field miss these because each individual field IS legal - it is the COMBINATION that is
 * novel.
 *
 * Corpus files whose name contains "ExportTest" are Umamo-written (promoted conversion outputs);
 * every other corpus file is editor-written and defines the legal shape vocabulary.
 *
 * The gate also holds every id to the editor's rule.  The editor opens a file with an id outside the
 * rule, and reports each one in its log as an invalid object id.
 *
 * Also checks that deform paths reference valid faces and vertices on their target meshes.
 */
class Cmo3ShapeGateTest {
	/** Serializer-owned tags whose children are elements rather than named fields. */
	private val collectionTags: Set<String> = CMO3_STRUCTURAL_TAGS

	/**
	 * Editor object id rule: ASCII letter or underscore followed by up to 62 ASCII letters, digits, or
	 * underscores (docs/format/CMO3.md § 6, Created-Entity Conventions).
	 */
	private val editorId = Regex("[A-Za-z_][A-Za-z0-9_]{0,62}")

	@Test
	fun writtenElementShapesAllOccurInAnEditorWrittenFile() {
		val (ours, official) = probedFiles()

		val knownShapes = HashMap<String, MutableSet<List<String>>>()

		for (file in official) {
			collectShapes(rootOf(file)) { tag, shape ->
				knownShapes.getOrPut(tag) { HashSet() }.add(shape)
			}
		}

		val violations = ArrayList<String>()

		for (file in ours) {
			val seen = HashSet<Pair<String, List<String>>>()
			collectShapes(rootOf(file)) { tag, shape ->
				// A tag absent from every editor-written file is not a shape question (the coverage
				// and prologue gates own unknown tags); only novel shapes of KNOWN tags are reported.
				val known = knownShapes[tag] ?: return@collectShapes

				if (shape !in known && seen.add(tag to shape)) {
					violations.add(
						"${file.name}: <$tag> field set $shape occurs in no editor-written corpus file " +
							"(closest known: ${known.minByOrNull { candidate -> candidate.size }})",
					)
				}
			}
		}

		assertTrue(violations.isEmpty(), "novel element shapes:\n" + violations.joinToString("\n"))
	}

	@Test
	fun writtenIdsAreOnesTheEditorTakes() {
		val (ours, official) = probedFiles()

		// An editor-written id outside the rule would mean the rule is not the editor's, so those are read too.
		val violations = ArrayList<String>()

		for (file in official + ours) {
			val refused = LinkedHashSet<String>()
			collectIds(rootOf(file)) { tag, id ->
				if (!editorId.matches(id)) {
					refused.add("<$tag> \"$id\"")
				}
			}

			if (refused.isNotEmpty()) {
				violations.add("${file.name}: $refused")
			}
		}

		assertTrue(violations.isEmpty(), "ids the editor reports as invalid:\n" + violations.joinToString("\n"))
	}

	/**
	 * Validates deform path mesh references (docs/format/CMO3.md § 3, Deform Paths).  The editor drops paths
	 * whose control points do not lie on a mesh face and logs an error.
	 */
	@Test
	fun deformPathsNameVerticesTheirMeshesHave() {
		val (ours, official) = probedFiles()
		var pathCount = 0
		val violations = ArrayList<String>()

		for (file in official + ours) {
			val model = Cmo3.read(file.readBytes()).root as? CModelSource ?: continue
			val sources = elementsOf((model.drawableSourceSet as? CDrawableSourceSet)?._sources).filterIsInstance<CArtMeshSource>()
			val sourceByUuid = sources.associateBy { source -> (source.guid as? Guid)?.uuid }

			val paths = sources.flatMap { source -> elementsOf(source._extensions).filterIsInstance<CControllerExtension>() }

			for (source in sources) {
				// CMO3: CTopologyObserverExtension field observers.
				val watching = elementsOf(source._extensions).filterIsInstance<CTopologyObserverExtension>().flatMap { extension -> elementsOf(extension.observers) }

				if (watching.any { observer -> paths.none { path -> path === observer } }) {
					violations.add("${file.name}: a path on no mesh of the file watches ${(source.id as? Id)?.idstr}")
				}

				for (path in elementsOf(source._extensions).filterIsInstance<CControllerExtension>()) {
					pathCount++
					pathFaults(path, source, sourceByUuid).groupingBy { fault -> fault }.eachCount().forEach { (fault, count) ->
						violations.add("${file.name}: the path on ${(source.id as? Id)?.idstr} has $count $fault")
					}
				}
			}
		}

		if (pathCount == 0) {
			skipTest("no probed file has a deform path; skipping")
		}

		assertTrue(violations.isEmpty(), "deform paths that do not fit their meshes:\n" + violations.joinToString("\n"))
	}

	/**
	 * Returns one fault description per invalid control point or target entry on [path].
	 *
	 * @param CControllerExtension path         The deform path to check.
	 * @param CArtMeshSource       source       The mesh owning [path].
	 * @param Map                  sourceByUuid All meshes in the file keyed by guid (targets may reference deleted meshes).
	 * @return List<String> The collected faults.
	 */
	private fun pathFaults(path: CControllerExtension, source: CArtMeshSource, sourceByUuid: Map<String?, CArtMeshSource>): List<String> {
		val faces = (source.indices as? IntArray ?: IntArray(0)).toList().chunked(3).mapTo(HashSet()) { corners -> corners.toSet() }
		val faults = ArrayList<String>()

		// CMO3: CControllerPoint field pointInTriangle -> PointInTriangle fields ptIndex1 / ptIndex2 / ptIndex3.
		for (corners in elementsOf(path.controlPoints).mapNotNull { point -> (point as? CControllerPoint)?.pointInTriangle as? PointInTriangle }) {
			if (setOf(corners.ptIndex1, corners.ptIndex2, corners.ptIndex3) !in faces) {
				faults.add("control points on no face")
			}
		}

		// CMO3: TargetPoint field _point -> MeshPointRef fields pointUid / _index / keyForm / positions / artMeshGuid.
		val points = elementsOf(path.targetPoints).mapNotNull { target -> (target as? TargetPoint)?._point as? MeshPointRef }

		if (points.isEmpty()) {
			faults.add("list with no entry")
		}

		for (point in points) {
			if (point.positions !== (point.keyForm as? CArtMeshForm)?.positions) {
				faults.add("entries with positions that are not their form's")
			}

			val named = sourceByUuid[point.artMeshGuid?.uuid] ?: continue
			val uids = uidsOf(named)

			if (point.pointUid != -1L && uids != null && uids.getOrNull(point._index)?.toLong() != point.pointUid) {
				faults.add("entries that name no vertex by its id")
			}
		}

		return faults
	}

	/**
	 * Returns the vertex uid array for [source], or null if it has no editable mesh.
	 *
	 * @param CArtMeshSource source The mesh source.
	 * @return IntArray? The vertex uids, or null.
	 */
	private fun uidsOf(source: CArtMeshSource): IntArray? {
		// CMO3: CEditableMeshExtension field editableMesh -> GEditableMesh2 field pointUid.
		val extension = elementsOf(source._extensions).filterIsInstance<CEditableMeshExtension>().firstOrNull()

		return (extension?.editableMesh as? GEditableMesh2)?.pointUid as? IntArray
	}

	/**
	 * Returns the elements of a serialized list field, or an empty iterable if [list] is not an [Iterable].
	 *
	 * @param Any? list The field value.
	 * @return Iterable<Any?> The list entries.
	 */
	private fun elementsOf(list: Any?): Iterable<Any?> = list as? Iterable<*> ?: emptyList<Any?>()

	/**
	 * Loads the probed corpus files partitioned into Umamo-written and editor-written lists, skipping the
	 * test when either group is absent.
	 *
	 * @return Pair<List<File>, List<File>> Umamo-written files, then editor-written files.
	 */
	private fun probedFiles(): Pair<List<File>, List<File>> {
		val probe = System.getProperty("cmo3.probe") ?: skipTest("cmo3.probe not present; skipping shape gate")
		val files = probe.split(',').map { path -> File(path.trim()) }.filter { file -> file.isFile }
		val (ours, official) = files.partition { file -> file.name.contains("ExportTest") }

		if (ours.isEmpty() || official.isEmpty()) {
			skipTest("shape gate needs both Umamo-written and editor-written corpus files; skipping")
		}

		return ours to official
	}

	/**
	 * Parses a CMO3's decompressed main.xml and returns its root element.
	 *
	 * @param File file The corpus file.
	 * @return Element The parsed root.
	 */
	private fun rootOf(file: File): Element {
		val mainXml =
			CaffCodec.read(file.readBytes()).firstByTag(CaffArchive.TAG_MAIN_XML)
				?: error("${file.name}: no main.xml entry")

		return XmlCodec.parse(mainXml.content).rootElement
	}

	/**
	 * Walks [element] depth-first, reporting each id it holds.
	 *
	 * @param Element  element The subtree root.
	 * @param Function report  Receives (tag, id) per id element.
	 */
	private fun collectIds(element: Element, report: (String, String) -> Unit) {
		// CMO3: every id class (CDrawableId, CDeformerId, CPartId, CAffecterId, CParameterId, ...) attribute idstr
		element.getAttributeValue("idstr")?.let { id -> report(element.name, id) }

		@Suppress("UNCHECKED_CAST")
		val children = element.children as List<Element>

		for (child in children) {
			collectIds(child, report)
		}
	}

	/**
	 * Walks [element] depth-first, reporting each class element's direct-child field-name sequence.
	 *
	 * @param Element  element The subtree root.
	 * @param Function report  Receives (tag, field-name sequence) per class element.
	 */
	private fun collectShapes(element: Element, report: (String, List<String>) -> Unit) {
		@Suppress("UNCHECKED_CAST")
		val children = element.children as List<Element>

		if (element.name !in collectionTags) {
			report(element.name, children.map { child -> child.getAttributeValue("xs.n") ?: child.name })
		}

		for (child in children) {
			collectShapes(child, report)
		}
	}
}