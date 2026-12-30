package org.umamo.format.cmo3.type

/**
 * List type that serializes as `<carray_list>` instead of `<array_list>`.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Primitive & collection tags</a>
 */
public class CArrayList<E> private constructor(private val backing: MutableList<E>) : MutableList<E> by backing {
	public constructor() : this(mutableListOf())
	public constructor(initialCapacity: Int) : this(ArrayList(initialCapacity))
	public constructor(elements: Collection<E>) : this(ArrayList(elements))

	// Forward explicitly because `by` delegation does not forward equals/hashCode/toString.
	override fun equals(other: Any?): Boolean = backing == other

	override fun hashCode(): Int = backing.hashCode()

	override fun toString(): String = backing.toString()
}