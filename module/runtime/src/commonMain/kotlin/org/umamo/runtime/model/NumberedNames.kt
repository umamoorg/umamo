package org.umamo.runtime.model

/**
 * [name] without one trailing ".NNN" number: the base a numbered name was made from (d.002 -> d).  A new item named
 * after an existing one starts from this, so a chain of them counts up (d.001, d.002) where numbering the whole name
 * would grow it (d.001.001).
 *
 * @param String name An id or a display name.
 * @return String The name without its number, or the name itself when it ends in none or is nothing but one.
 */
fun unsuffixed(name: String): String {
	val dot = name.lastIndexOf('.')

	if (dot <= 0 || dot == name.lastIndex || !name.substring(dot + 1).all { character -> character in '0'..'9' }) {
		return name
	}

	return name.substring(0, dot)
}