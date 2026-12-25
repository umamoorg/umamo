package org.umamo.runtime.model

/** The fewest digits a copy's number is written with (d.001, d_001). */
private const val COPY_NUMBER_DIGITS = 3

/**
 * What stands between an id and its copy number (d_001).  A display name takes "." there, which an id cannot hold: a
 * Cubism id is letters, digits, and "_" alone (docs/format/CMO3.md § 6, Created-Entity Conventions).
 */
private const val ID_NUMBER_SEPARATOR = '_'

/**
 * [name] without one trailing ".NNN" number: the base a numbered name was made from (d.002 -> d).  A new item named
 * after an existing one starts from this, so a chain of them counts up (d.001, d.002) where numbering the whole name
 * would grow it (d.001.001).
 *
 * @param String name A display name.
 * @return String The name without its number, or the name itself when it ends in none or is nothing but one.
 */
fun unsuffixed(name: String): String {
	val dot = name.lastIndexOf('.')

	if (dot <= 0 || dot == name.lastIndex || !name.substring(dot + 1).all { character -> character in '0'..'9' }) {
		return name
	}

	return name.substring(0, dot)
}

/**
 * Display name [base] with copy number [number] after it (d, 2 -> d.002).
 *
 * @param String base   The name to number, with no number of its own ([unsuffixed]).
 * @param Int    number The copy number, from 1.
 * @return String The numbered name.
 */
fun numberedName(base: String, number: Int): String = "$base.${number.toString().padStart(COPY_NUMBER_DIGITS, '0')}"

/**
 * [id] without one trailing "_NNN" number: the base a numbered id was made from (d_002 -> d), as [unsuffixed] is for a
 * name.  An id often ends in a number of its own (D_HAIR_BACK_00), so only one of at least three digits, the form
 * [numberedId] writes, is taken for a copy's.
 *
 * @param String id An id.
 * @return String The id without its number, or the id itself when it ends in none or is nothing but one.
 */
fun unsuffixedId(id: String): String {
	val separator = id.lastIndexOf(ID_NUMBER_SEPARATOR)
	val digits = id.length - separator - 1

	if (separator <= 0 || digits < COPY_NUMBER_DIGITS || !id.substring(separator + 1).all { character -> character in '0'..'9' }) {
		return id
	}

	return id.substring(0, separator)
}

/**
 * Id [base] with copy number [number] after it (d, 2 -> d_002).
 *
 * @param String base   The id to number, with no number of its own ([unsuffixedId]).
 * @param Int    number The copy number, from 1.
 * @return String The numbered id.
 */
fun numberedId(base: String, number: Int): String = base + ID_NUMBER_SEPARATOR + number.toString().padStart(COPY_NUMBER_DIGITS, '0')