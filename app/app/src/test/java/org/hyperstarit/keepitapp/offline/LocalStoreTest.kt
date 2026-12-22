package org.hyperstarit.keepitapp.offline

import kotlinx.coroutines.runBlocking
import org.hyperstarit.keepitapp.data.CreateNoteDto
import org.hyperstarit.keepitapp.data.offline.CacheSnapshot
import org.hyperstarit.keepitapp.data.offline.LocalStore
import org.hyperstarit.keepitapp.data.offline.PendingOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The files behind the offline cache and queue, and above all what happens to one that can't be read. */
class LocalStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val told = mutableListOf<Pair<String, String>>()
    private val store by lazy { LocalStore(folder.root) { name, content -> told += name to content } }
    private val outbox get() = File(folder.root, "outbox.json")
    private fun setAside() = folder.root.listFiles()!!.filter { ".unreadable-" in it.name }

    private val ops = listOf(
        PendingOp.Create("temp-1", CreateNoteDto(title = "one")),
        PendingOp.Create("temp-2", CreateNoteDto(title = "two")),
    )

    @Test
    fun `what is saved is read back`() = runBlocking {
        store.saveOutbox(ops)
        store.saveOutbox(ops)
        store.saveCache(CacheSnapshot(userId = "u"))

        assertEquals(ops, store.loadOutbox())
        assertEquals("u", store.loadCache()?.userId)
        assertEquals(emptyList<Pair<String, String>>(), told)
        assertEquals(setOf("outbox.json", "cache.json"), folder.root.list()!!.toSet())
    }

    @Test
    fun `no files is an empty store and no problem`() = runBlocking {
        assertEquals(emptyList<PendingOp>(), store.loadOutbox())
        assertNull(store.loadCache())
        assertEquals(0, told.size)
    }

    @Test
    fun `a broken queue is set aside and told, not written over`() = runBlocking {
        store.saveOutbox(ops)
        val broken = outbox.readText().dropLast(20)
        outbox.writeText(broken)

        assertEquals(emptyList<PendingOp>(), store.loadOutbox())
        store.saveOutbox(emptyList())

        assertEquals(listOf("outbox.json" to broken), told)
        assertEquals(broken, setAside().single().readText())
    }

    @Test
    fun `one change that can't be read does not take the others with it`() = runBlocking {
        store.saveOutbox(ops)
        outbox.writeText(outbox.readText().replaceFirst("\"create\"", "\"from-the-future\""))

        assertEquals(listOf(ops[1]), store.loadOutbox())
        assertEquals(1, told.size)
    }

    @Test
    fun `clearing takes what was set aside too`() = runBlocking {
        outbox.writeText("{")
        store.loadOutbox()
        store.clear()
        assertEquals(0, folder.root.list()!!.size)
    }
}
