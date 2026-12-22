package org.hyperstarit.keepitapp.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Which server a typed address means, and that nobody lands on http without being asked. */
class ServerAddressTest {

    private val asked = mutableListOf<String>()

    private fun find(input: String, vararg answering: String): ServerAddress = runBlocking {
        findServer(input) { url ->
            asked += url
            if (url !in answering) throw IOException("nothing at $url")
        }
    }

    @Test
    fun `a bare address uses https and never looks at http when that answers`() {
        assertEquals(ServerAddress.Found("https://notes.example.com/"), find(" notes.example.com ", "https://notes.example.com/"))
        assertEquals(listOf("https://notes.example.com/"), asked)
    }

    @Test
    fun `a server without https is reported, not used`() {
        assertEquals(ServerAddress.OnlyUnencrypted("http://192.168.1.5:8080/"), find("192.168.1.5:8080", "http://192.168.1.5:8080/"))
    }

    @Test
    fun `nothing there says why https failed`() {
        val result = find("nowhere.example.com") as ServerAddress.NotFound
        assertTrue(result.cause.message!!.contains("https://"))
    }

    @Test
    fun `a typed scheme is taken at its word`() {
        assertEquals(ServerAddress.Found("http://10.0.2.2:5025/"), find("http://10.0.2.2:5025"))
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `what is no address is not tried`() {
        assertEquals(ServerAddress.Invalid, find("my server"))
        assertEquals(emptyList<String>(), asked)
    }
}
