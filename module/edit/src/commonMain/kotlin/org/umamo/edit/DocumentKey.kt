package org.umamo.edit

/**
 * Identity token for an open document (compared by reference).  Holds no document state, so long-lived
 * objects like the clipboard can retain it without keeping the document in memory.
 */
class DocumentKey