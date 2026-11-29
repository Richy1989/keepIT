package org.hyperstarit.keepitapp.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Holds [SortKeys] to `SortKeyCases.json` in the API's test project, made by the reference
 * `fractional-indexing` package, which the server's and the web's copies are tested against as well.
 * The app places notes by itself — offline, before the server answers, and always in standalone
 * mode — so a key it makes that the server wouldn't is a note that jumps once the server's arrives.
 */
class SortKeysTest {

    /** Gradle runs unit tests from the module directory, `app/app`; the API is a sibling. */
    private val cases by lazy {
        val file = File("../../keepIT/keepITCore.Tests/SortKeyCases.json")
        assertTrue("SortKeyCases.json not found at ${file.absolutePath}", file.isFile)
        Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    }

    @Test
    fun `every key matches the reference implementation's`() {
        assertTrue("no cases read", cases.size >= 100)
        for (case in cases) {
            fun bound(name: String) = case.getValue(name).let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val (a, b) = bound("a") to bound("b")
            val key = SortKeys.between(a, b)
            assertEquals("between($a, $b)", case.getValue("key").jsonPrimitive.content, key)
            if (a != null) assertTrue("$a < $key", a < key)
            if (b != null) assertTrue("$key < $b", key < b)
        }
    }

    @Test
    fun `malformed or unordered bounds make no key`() {
        assertNull(SortKeys.betweenOrNull("a1", "a0"))
        assertNull(SortKeys.betweenOrNull("a0", "a0"))
        assertNull(SortKeys.betweenOrNull("a10", null))
        assertNull(SortKeys.betweenOrNull("b", null))
    }

    @Test
    fun `keys compare by code unit, not by locale`() {
        assertEquals(listOf("Zz", "a0", "a0V"), listOf("a0", "Zz", "a0V").sorted())
    }
}
