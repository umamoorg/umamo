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
 * Reflects over [PuppetModel] to verify every id reference field is covered by [ClipboardTestRig]
 * and properly remapped or cleared during paste.
 */
class ObjectCopyReferenceTest {
	/** ID fields intentionally left unchanged by paste, with reasons. */
	private val leftAlone =
		mapOf(
			"Drawable.textureSourceId" to "a key into the texture pages, which outlives the drawable it names",
			"AtlasTile.replaces" to "the tile a reload superseded, which is not in the atlas any more",
			"PuppetModel.rootPartId" to "the document's own, and a copy has none",
			"ParameterNode.Group.id" to "the group's own, which nothing names",
			"ObjectModifier.id" to "unique within its object alone, so a copy keeps it",
			"ObjectModifier.kindId" to "a registered kind, which is nothing in the document",
		)

	private val rig = ClipboardTestRig
	private val model = rig.model()

	/** Every part, drawable, and deformer of the rig. */
	private val everything: List<SelectionTarget> =
		model.parts.map { part -> SelectionTarget.Part(part.id) } +
			model.drawables.map { drawable -> SelectionTarget.Drawable(drawable.id) } +
			model.deformers.map { deformer -> SelectionTarget.Deformer(deformer.id) }

	/** An id occurrence paired with its declaring `Class.field`. */
	private data class FoundId(val field: String, val id: Any)

	/** Detects model typed value-class ids by shape (`raw` property). */
	private fun isId(type: KClass<*>): Boolean = type.isValue && type.qualifiedName?.startsWith("org.umamo.") == true && stateOf(type).singleOrNull()?.name == "raw"

	/** Detects nullable value-class ids boxed with a null `raw` field. */
	private fun isEmpty(id: Any): Boolean = id::class.java.getDeclaredField("raw").apply { isAccessible = true }.get(id) == null

	/** Returns primary-constructor state properties, excluding derived properties. */
	private fun stateOf(type: KClass<*>): List<KProperty1<out Any, *>> {
		val parameterNames = type.primaryConstructor?.parameters.orEmpty().mapNotNullTo(HashSet()) { parameter -> parameter.name }

		return type.memberProperties.filter { property -> property.name in parameterNames }
	}

	private fun nameOf(type: KClass<*>): String = assertNotNull(type.qualifiedName).removePrefix("${type.java.packageName}.")

	/** Recursively collects every field reachable from [root] holding an id, as `Class.field`. */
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

	/** Recursively collects every non-empty id value inside [root] with its declaring field. */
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

	/** Returns all entity, parameter, tile, and source ids defined in [model]. */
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

	/** Returns the parts, drawables, deformers, and glues added by [pasted]. */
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

	/** Objects pasted into an empty model reference only other copied objects. */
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

	/** Copying the whole rig produces copies that reference only other copies. */
	@Test
	fun aPasteOfEverythingNamesOnlyTheCopies() {
		val pasted = model.pasted(assertNotNull(model.objectCopyOf(everything)))
		val copies: Set<Any> = (pasted.drawableCopies.values + pasted.deformerCopies.values + pasted.partCopies.values).toSet()
		val pastedObjects = objectsIn(pasted)
		val named = pastedObjects.flatMap(::idsIn).filter { found -> found.id is PartId || found.id is DrawableId || found.id is DeformerId }

		assertEquals(model.parts.size + model.drawables.size + model.deformers.size + model.glues.size, pastedObjects.size)
		assertEquals(emptyList(), named.filter { found -> found.field !in leftAlone && found.id !in copies })
	}

	/** Cross-document paste references only objects included in the same copy. */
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

	/** Under [MatchingParameters.AddAsNew], pasted objects reference only newly added parameters. */
	@Test
	fun aPasteThatAddsItsParametersNamesNoneOfThisDocuments() {
		val objects = assertNotNull(model.objectCopyOf(everything))
		val pasted = model.pasted(objects, CopiedFrom.AnotherDocument(model, ClipboardTestRig.artOf(objects), matchingParameters = MatchingParameters.AddAsNew))
		val named = objectsIn(pasted).flatMap(::idsIn).filter { found -> found.id is ParameterId }

		assertTrue(named.isNotEmpty())
		assertEquals(emptyList(), named.filter { found -> found.id !in pasted.addedParameters.values })
	}
}