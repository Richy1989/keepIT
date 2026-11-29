package org.hyperstarit.keepitapp.data

/**
 * Fractional order keys for the custom note order (issue #66) — the app's copy of the server's
 * `Notes/SortKeys.cs`, itself a port of the `fractional-indexing` npm package (CC0). A key between
 * any two others can always be made, so a moved note gets one new key and nothing is renumbered.
 *
 * The app never sends a key: a queued move names the note's neighbours and the server makes the key
 * it stores. This copy places notes locally — a drop, a note made offline, and every note in
 * standalone mode, where there is no server — and it has to make the key the server would, or a note
 * would jump when the server's answer arrives. All three ports are held to
 * `keepIT/keepITCore.Tests/SortKeyCases.json`, made by the reference package (`SortKeysTest`).
 *
 * Keys compare by UTF-16 code unit ([String.compareTo]), never a [java.text.Collator], which puts
 * `a0` before `Zz`. Free of Android types for the JVM tests.
 */
object SortKeys {
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val ZERO = '0'
    private val SMALLEST_INTEGER = "A" + ZERO.toString().repeat(26)

    /**
     * A key strictly between [a] and [b]: null for [a] means "before everything", null for [b]
     * "after everything".
     *
     * @throws IllegalArgumentException a key is malformed, or [a] ≥ [b].
     */
    fun between(a: String?, b: String?): String {
        if (a != null) validate(a)
        if (b != null) validate(b)
        require(a == null || b == null || a < b) { "$a >= $b" }

        if (a == null) {
            if (b == null) return "a$ZERO"
            val ib = integerPart(b)
            val fb = b.substring(ib.length)
            if (ib == SMALLEST_INTEGER) return ib + midpoint("", fb)
            if (ib < b) return ib
            return requireNotNull(decrement(ib)) { "No key fits before $b" }
        }

        if (b == null) {
            val ia = integerPart(a)
            return increment(ia) ?: (ia + midpoint(a.substring(ia.length), null))
        }

        val ia = integerPart(a)
        val fa = a.substring(ia.length)
        val ib = integerPart(b)
        if (ia == ib) return ia + midpoint(fa, b.substring(ib.length))
        val next = requireNotNull(increment(ia)) { "No key fits after $a" }
        return if (next < b) next else ia + midpoint(fa, null)
    }

    /** [between], or null when it can't be made (a malformed key, or bounds that tie). */
    fun betweenOrNull(a: String?, b: String?): String? = runCatching { between(a, b) }.getOrNull()

    /** [count] ascending keys, all after [after] (null: from the start). */
    fun sequence(count: Int, after: String? = null): List<String> {
        var previous = after
        return List(count) { between(previous, null).also { previous = it } }
    }

    private fun midpoint(a: String, b: String?): String {
        require(b == null || a < b) { "$a >= $b" }
        require(!a.endsWith(ZERO) && (b == null || !b.endsWith(ZERO))) { "Trailing zero" }

        if (b != null) {
            // The common prefix, reading a short a as padded with zeros.
            var n = 0
            while (n < b.length && (a.getOrNull(n) ?: ZERO) == b[n]) n++
            if (n > 0) return b.substring(0, n) + midpoint(if (n < a.length) a.substring(n) else "", b.substring(n))
        }

        val digitA = if (a.isNotEmpty()) DIGITS.indexOf(a[0]) else 0
        val digitB = if (b != null) DIGITS.indexOf(b[0]) else DIGITS.length
        if (digitB - digitA > 1) return DIGITS[(digitA + digitB + 1) / 2].toString()
        if (b != null && b.length > 1) return b.substring(0, 1)
        return DIGITS[digitA].toString() + midpoint(if (a.isNotEmpty()) a.substring(1) else "", null)
    }

    private fun validate(key: String) {
        require(key.isNotEmpty()) { "Empty key" }
        require(key.all { it in DIGITS }) { "Invalid character in key: $key" }
        require(key != SMALLEST_INTEGER) { "Invalid key: $key" }
        require(!key.substring(integerPart(key).length).endsWith(ZERO)) { "Trailing zero: $key" }
    }

    private fun integerLength(head: Char): Int = when (head) {
        in 'a'..'z' -> head - 'a' + 2
        in 'A'..'Z' -> 'Z' - head + 2
        else -> throw IllegalArgumentException("Invalid key head: $head")
    }

    private fun integerPart(key: String): String {
        val length = integerLength(key[0])
        require(length <= key.length) { "Invalid key: $key" }
        return key.substring(0, length)
    }

    /** The next integer part, or null past the largest. */
    private fun increment(integer: String): String? {
        val head = integer[0]
        val digits = integer.substring(1).toMutableList()
        var carry = true
        var i = digits.size - 1
        while (carry && i >= 0) {
            val d = DIGITS.indexOf(digits[i]) + 1
            if (d == DIGITS.length) digits[i] = ZERO else {
                digits[i] = DIGITS[d]
                carry = false
            }
            i--
        }
        if (!carry) return head.toString() + digits.joinToString("")
        if (head == 'Z') return "a$ZERO"
        if (head == 'z') return null
        val next = head + 1
        if (next > 'a') digits.add(ZERO) else digits.removeAt(digits.size - 1)
        return next.toString() + digits.joinToString("")
    }

    /** The previous integer part, or null below the smallest. */
    private fun decrement(integer: String): String? {
        val head = integer[0]
        val digits = integer.substring(1).toMutableList()
        val last = DIGITS.last()
        var borrow = true
        var i = digits.size - 1
        while (borrow && i >= 0) {
            val d = DIGITS.indexOf(digits[i]) - 1
            if (d == -1) digits[i] = last else {
                digits[i] = DIGITS[d]
                borrow = false
            }
            i--
        }
        if (!borrow) return head.toString() + digits.joinToString("")
        if (head == 'a') return "Z$last"
        if (head == 'A') return null
        val previous = head - 1
        if (previous < 'Z') digits.add(last) else digits.removeAt(digits.size - 1)
        return previous.toString() + digits.joinToString("")
    }
}
