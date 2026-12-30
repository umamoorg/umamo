package org.umamo.format.cmo3.type

/**
 * Order-preserving map that serializes as `<hash_map>` so entries re-emit in document order.
 *
 * Delegates to a [LinkedHashMap] because `LinkedHashMap` is final on Kotlin/Native.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Primitive & collection tags</a>
 */
public class CHashMap<K, V> private constructor(private val backing: MutableMap<K, V>) : MutableMap<K, V> by backing {
	public constructor() : this(LinkedHashMap())

	// Forward explicitly because `by` delegation does not forward equals/hashCode/toString.
	override fun equals(other: Any?): Boolean = backing == other

	override fun hashCode(): Int = backing.hashCode()

	override fun toString(): String = backing.toString()
}