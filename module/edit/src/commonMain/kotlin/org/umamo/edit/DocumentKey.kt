package org.umamo.edit

/**
 * Identifies one open document: two keys are the same document when they are the same instance.  It holds nothing of the
 * document, so what outlives one, like the clipboard, can keep its key without keeping the document in memory.
 */
class DocumentKey