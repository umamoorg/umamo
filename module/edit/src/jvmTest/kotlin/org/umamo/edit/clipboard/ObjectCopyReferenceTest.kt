package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Holds the copy and paste rule to every reference in the model, by reading the model's own classes: each field that
 * holds an id, wherever it is.  A reference added to the model later fails here until the test rig has one and a paste
 * repoints it.
 */
class ObjectCopyReferenceTest {
	/** The fields that hold an id a paste is right to leave alone, each with the reason. */
	private val leftAlone =
		mapOf(
			"Drawable.textureSourceId" to "a key into the texture pages, which outlives the drawable it names",
			"AtlasTile.replaces" to "the tile a reload superseded, which is not in the atlas any more",
			"PuppetModel.rootPartId" to "the document's own, and a copy has none",
			"ParameterNode.Group.id" to "the group's own, which nothing names",
		)

	private val rig = ClipboardTestRig
	private val model = rig.model()

	/** Every part, drawable, and deformer of the rig. */
	private val everything: List<SelectionTarget> =
		model.parts.map { part -> SelectionTarget.Part(part.id) } +
			model.drawables.map { drawable -> SelectionTarget.Drawable(drawable.id) } +
			model.deformers.map { deformer -> SelectionTarget.Deformer(deformer.id) }

	/** An id found in a value, with the class and field that hold it. */
	private data class FoundId(val field: String, val id: Any)

	/** Whether a class is one of the model's typed ids, told by its shape so that a new kind of id counts at once. */
	private fun isId(type: KClass<*>): Boolean = type.isValue && type.qualifiedName?.startsWith("org.umamo.") == true && stateOf(type).singleOrNull()?.name == "raw"

	/** Whether an id was read from an empty field: reflection hands one over as an id around null, and not as null. */
	private fun isEmpty(id: Any): Boolean = id::class.java.getDeclaredField("raw").apply { isAccessible = true }.get(id) == null

	/** The fields that are a class's state: the ones its constructor takes.  The rest is derived from them. */
	private fun stateOf(type: KClass<*>): List<KProperty1<out Any, *>> {
		val parameterNames = type.primaryConstructor?.parameters.orEmpty().mapNotNullTo(HashSet()) { parameter -> parameter.name }

		return type.memberProperties.filter { property -> property.name in parameterNames }
	}

	private fun nameOf(type: KClass<*>): String = assertNotNull(type.qualifiedName).removePrefix("org.umamo.runtime.model.")

	/** Every field reachable from [root] whose type holds an id, as "Class.field". */
	private fun idFieldsOf(root: KClass<*>): Set<String> {
		val fields = LinkedHashSet<String>()
		val visited = HashSet<KClass<*>>()

		fun classesIn(type: KType): List<KClass<*>> = listOfNotNull(type.classifier as? KClass<*>) + type.arguments.mapNotNull { argument -> argument.type }.flatMap(::classesIn)

		fun visit(type: KClass<*>) {
			if (isId(type) || type.qualifiedName?.startsWith("org.umamo.") != true || !visited.add(type)) {
				return
			}

			type.sealedSubclasses.forEach(::visit)

			for (property in stateOf(type)) {
				val held = classesIn(property.returnType)

				if (held.any(::isId)) {
					fields.add("${nameOf(type)}.${property.name}")
				}

				held.forEach(::visit)
			}
		}

		visit(root)

		return fields
	}

	/** Every id [root] holds, however deep, with the field that holds it. */
	private fun idsIn(root: Any): List<FoundId> {
		val found = ArrayList<FoundId>()

		fun visit(value: Any?, field: String) {
			when {
				value == null -> {}

				isId(value::class) -> {
					if (!isEmpty(value)) {
						found.add(FoundId(field, value))
					}
				}

				value is Iterable<*> -> {
					value.forEach { element -> visit(element, field) }
				}

				value is Map<*, *> -> {
					value.forEach { (key, element) ->
						visit(key, field)
						visit(element, field)
					}
				}

				value is Enum<*> || value::class.qualifiedName?.startsWith("org.umamo.") != true -> {}

				else -> {
					for (property in stateOf(value::class)) {
						property.isAccessible = true
						visit(property.getter.call(value), "${nameOf(value::class)}.${property.name}")
					}
				}
			}
		}

		visit(root, "")

		return found
	}

	/** Every id that names something [model] has. */
	private fun heldBy(model: PuppetModel): Set<Any> =
		buildSet {
			model.parts.forEach { part -> add(part.id) }
			model.drawables.forEach { drawable -> add(drawable.id) }
			model.deformers.forEach { deformer -> add(deformer.id) }
			model.parameters.forEach { parameter -> add(parameter.id) }
			model.atlas.tiles.forEach { tile -> add(tile.id) }
			model.sources.forEach { source -> add(source.id) }
		}

	private fun PuppetModel.pasted(objects: ObjectCopy, from: CopiedFrom = CopiedFrom.ThisDocument): PastedObjects =
		withObjectsPasted(objects, PasteLanding.BesideOriginals(), from) { _, unwrapped, _ -> unwrapped }

	/** What [pasted] added to the rig that names something else: its parts, drawables, deformers, and glue. */
	private fun objectsIn(pasted: PastedObjects): List<Any> {
		val copies: Set<Any> = (pasted.drawableCopies.values + pasted.deformerCopies.values + pasted.partCopies.values).toSet()

		return pasted.model.parts.filter { part -> part.id in copies } +
			pasted.model.drawables.filter { drawable -> drawable.id in copies } +
			pasted.model.deformers.filter { deformer -> deformer.id in copies } +
			pasted.model.glues.filterNot { glue -> model.glues.any { original -> original === glue } }
	}

	@Test
	fun theRigHasOneOfEveryReference() {
		val fields = idFieldsOf(PuppetModel::class)
		val filled = idsIn(model).mapTo(HashSet()) { found -> found.field }

		assertTrue(fields.size > 20, "the walk over the classes found too little to mean anything: $fields")
		assertEquals(emptySet(), leftAlone.keys - fields, "exceptions for a field that holds no id")
		assertEquals(emptySet(), fields - filled - leftAlone.keys, "fields holding an id that ClipboardTestRig leaves empty")
	}

	/** Copied alone or together, objects pasted where none of the rest is must name only each other. */
	@Test
	fun aPasteIntoAnEmptyModelNamesNothingThatIsNotThere() {
		val empty = PuppetModel(parameters = emptyList(), parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList(), rootPartId = null)

		for (targets in everything.map { target -> listOf(target) } + listOf(everything)) {
			val objects = model.objectCopyOf(targets) ?: continue

			for (from in listOf(CopiedFrom.ThisDocument, CopiedFrom.AnotherDocument(empty, ClipboardTestRig.artOf(objects)))) {
				val pasted = empty.pasted(objects, from).model
				val held = heldBy(pasted)

				assertEquals(emptyList(), idsIn(pasted).filter { found -> found.field !in leftAlone && found.id !in held }, "pasting $targets from $from")
			}
		}
	}

	/** Copied together and pasted beside the originals, the copies must name each other and never an original. */
	@Test
	fun aPasteOfEverythingNamesOnlyTheCopies() {
		val pasted = model.pasted(assertNotNull(model.objectCopyOf(everything)))
		val copies: Set<Any> = (pasted.drawableCopies.values + pasted.deformerCopies.values + pasted.partCopies.values).toSet()
		val pastedObjects = objectsIn(pasted)
		val named = pastedObjects.flatMap(::idsIn).filter { found -> found.id is PartId || found.id is DrawableId || found.id is DeformerId }

		assertEquals(model.parts.size + model.drawables.size + model.deformers.size + model.glues.size, pastedObjects.size)
		assertEquals(emptyList(), named.filter { found -> found.field !in leftAlone && found.id !in copies })
	}

	/**
	 * Pasted from another document that has every id this one has, an object must name only what was copied with it: no
	 * part, drawable, or deformer by the same id, and none by the key of a texture either.
	 */
	@Test
	fun aPasteFromAnotherDocumentNamesNothingOfThisOne() {
		for (targets in everything.map { target -> listOf(target) } + listOf(everything)) {
			val objects = model.objectCopyOf(targets) ?: continue
			val pasted = model.pasted(objects, CopiedFrom.AnotherDocument(model, ClipboardTestRig.artOf(objects)))
			val copies: Set<Any> = (pasted.drawableCopies.values + pasted.deformerCopies.values + pasted.partCopies.values).toSet()
			val named = objectsIn(pasted).flatMap(::idsIn).filter { found -> found.id is PartId || found.id is DrawableId || found.id is DeformerId }

			assertEquals(emptyList(), named.filter { found -> found.id !in copies }, "pasting $targets")
		}
	}

	/** Added as new, no pasted object may be left on a parameter of this document's. */
	@Test
	fun aPasteThatAddsItsParametersNamesNoneOfThisDocuments() {
		val objects = assertNotNull(model.objectCopyOf(everything))
		val pasted = model.pasted(objects, CopiedFrom.AnotherDocument(model, ClipboardTestRig.artOf(objects), matchingParameters = MatchingParameters.AddAsNew))
		val named = objectsIn(pasted).flatMap(::idsIn).filter { found -> found.id is ParameterId }

		assertTrue(named.isNotEmpty())
		assertEquals(emptyList(), named.filter { found -> found.id !in pasted.addedParameters.values })
	}
}