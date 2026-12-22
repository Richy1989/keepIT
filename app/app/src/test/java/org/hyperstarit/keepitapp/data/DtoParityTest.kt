package org.hyperstarit.keepitapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `Dtos.kt` against the API it copies by hand, read from the web's generated `schema.d.ts` (which CI
 * keeps equal to the server's own document). A field the server renamed, or one this app never
 * learned of, is a value that is silently missing: nothing fails to compile and nothing throws.
 */
class DtoParityTest {

    /** [nullable]: the server may send null; in the app, null has somewhere to go (a null type, or the default). */
    private class Field(val name: String, val nullable: Boolean)

    private fun repoFile(path: String): File =
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, path) }.first { it.exists() }

    /** The schema's object types: `        NoteDto: {` … fields at one level deeper … `        };`. */
    private val server: Map<String, List<Field>> by lazy {
        val schemas = repoFile("web/src/api/schema.d.ts").readText().substringAfter("    schemas: {\n").substringBefore("\n    };")
        Regex("""^ {8}(\w+): \{\n(.*?)^ {8}\};""", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL)).findAll(schemas)
            .associate { type ->
                type.groupValues[1] to Regex("""^ {12}(\w+)(\??): (.+)$""", RegexOption.MULTILINE).findAll(type.groupValues[2])
                    .map { Field(it.groupValues[1], nullable = it.groupValues[3].startsWith("null |")) }.toList()
            }
    }

    private val app: Map<String, List<Field>> by lazy {
        val source = repoFile("app/app/src/main/java/org/hyperstarit/keepitapp/data/Dtos.kt").readText()
        Regex("""data class (\w+)\((.*?)\n?\)(?=\s*(\{|\n|$))""", RegexOption.DOT_MATCHES_ALL).findAll(source).associate { type ->
            type.groupValues[1] to Regex("""\bval (\w+): ([^=,\n]+)( = )?""").findAll(type.groupValues[2])
                .map {
                    // ApiClient's Json coerces a null for a non-null field to its default.
                    val takesNull = it.groupValues[2].trim().endsWith("?") || it.groupValues[2].endsWith(" ") || it.groupValues[3].isNotEmpty()
                    Field(it.groupValues[1], nullable = takesNull)
                }.toList()
        }
    }

    private val shared get() = app.keys.intersect(server.keys)

    @Test
    fun `both files are read`() {
        assertTrue("shared types: $shared", shared.size >= 20)
        assertTrue(app.getValue("NoteDto").size > 15)
        assertTrue(server.getValue("NoteDto").size > 15)
    }

    @Test
    fun `every field the app names is one the server has`() {
        val unknown = shared.flatMap { type ->
            app.getValue(type).map { it.name }.minus(server.getValue(type).map { it.name }.toSet()).map { "$type.$it" }
        }
        assertEquals(emptyList<String>(), unknown)
    }

    @Test
    fun `every field the server has is in the app or left out on purpose`() {
        val missing = shared.flatMap { type ->
            server.getValue(type).map { it.name }.minus(app.getValue(type).map { it.name }.toSet()).map { "$type.$it" }
        }
        assertEquals(LEFT_OUT, missing.toSet())
    }

    @Test
    fun `what the server may send as null the app can take`() {
        val refused = shared.flatMap { type ->
            val nullable = server.getValue(type).filter { it.nullable }.map { it.name }.toSet()
            app.getValue(type).filter { !it.nullable && it.name in nullable }.map { "$type.${it.name}" }
        }
        assertEquals(emptyList<String>(), refused)
    }

    private companion object {
        /** Fields the app has no use for. A new one belongs in `Dtos.kt`, or here with the reason. */
        val LEFT_OUT = setOf<String>()
    }
}
