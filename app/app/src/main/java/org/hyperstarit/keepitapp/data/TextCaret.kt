package org.hyperstarit.keepitapp.data

/**
 * Where a caret at [at] in [before] belongs in [after]: with the text around it, when someone else's
 * edit comes into the text being read or typed. The web's `moveCaret` (`draftSaver.ts`), same cases.
 */
fun moveCaret(before: String, after: String, at: Int): Int {
    val head = before.commonPrefixWith(after).length
    if (at <= head) return at
    val tail = before.drop(head).commonSuffixWith(after.drop(head)).length
    return if (at >= before.length - tail) at + after.length - before.length else head
}
