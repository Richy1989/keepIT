package org.hyperstarit.keepitapp.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import org.hyperstarit.keepitapp.data.ListDto
import org.hyperstarit.keepitapp.data.NoteDto
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Everything the app persists for offline use, in one snapshot keyed by the signed-in user. */
@Serializable
data class CacheSnapshot(
    val userId: String = "",
    val notes: List<NoteDto> = emptyList(),
    val lists: List<ListDto> = emptyList(),
    /**
     * The `noteOrder` setting as the server last gave it ([org.hyperstarit.keepitapp.data.NoteOrders]);
     * null before it was ever read. In standalone mode the choice lives in the outbox instead
     * ([PendingOp.SetNoteOrder]), so this stays null there.
     */
    val noteOrder: String? = null,
)

/**
 * Disk persistence for the offline cache and the mutation outbox: two JSON files under
 * `filesDir/offline/`, written atomically (temp file, flushed to the disk, + rename) so neither a
 * crash mid-write nor a dead battery can cost the previous good copy.
 *
 * A file that can't be read anyway is never taken for an empty one: the next save would write over
 * it, and for a change that never synced it is the only copy there is. It is set aside under
 * another name and [onUnreadable] is told, with what was in it. Deliberately not Room — the whole dataset already lives in
 * memory as `StateFlow<List<NoteDto>>` and is personal-note-scale, so indexed queries buy nothing,
 * while kotlinx-serialization is already on the classpath. If the store ever outgrows this, swap
 * the implementation behind these methods for a database without touching callers.
 */
class LocalStore(
    private val dir: File,
    private val onUnreadable: suspend (fileName: String, content: String) -> Unit = { _, _ -> },
) {
    private val cacheFile = File(dir, "cache.json")
    private val outboxFile = File(dir, "outbox.json")
    private val mutex = Mutex()

    /** Lenient like the API's Json so cached data from an older app version still decodes. */
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    suspend fun loadCache(): CacheSnapshot? = read(cacheFile) { json.decodeFromString<CacheSnapshot>(it) }

    suspend fun saveCache(snapshot: CacheSnapshot) = write(cacheFile, json.encodeToString(snapshot))

    /** The queue; from a file that can't be read as a whole, every change in it that can be. */
    suspend fun loadOutbox(): List<PendingOp> =
        read(outboxFile, salvage = ::readableOps) { json.decodeFromString<List<PendingOp>>(it) } ?: emptyList()

    private fun readableOps(content: String): List<PendingOp> =
        runCatching { json.parseToJsonElement(content).jsonArray }.getOrNull().orEmpty()
            .mapNotNull { runCatching { json.decodeFromJsonElement<PendingOp>(it) }.getOrNull() }

    suspend fun saveOutbox(ops: List<PendingOp>) = write(outboxFile, json.encodeToString(ops))

    /** Wipes both files — sign-out or a different user signing in. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            cacheFile.delete()
            outboxFile.delete()
            dir.listFiles { f -> ".unreadable-" in f.name }?.forEach { it.delete() }
        }
    }

    private suspend fun <T> read(
        file: File,
        salvage: (String) -> T? = { null },
        decode: (String) -> T,
    ): T? = withContext(Dispatchers.IO) {
        var unreadable: String? = null
        val result = mutex.withLock {
            if (!file.exists()) return@withLock null
            val content = file.readText()
            runCatching { decode(content) }.getOrElse {
                unreadable = content
                file.copyTo(File(dir, "${file.name}.unreadable-${System.currentTimeMillis()}"), overwrite = true)
                salvage(content)
            }
        }
        unreadable?.let { onUnreadable(file.name, it) }
        result
    }

    private suspend fun write(file: File, content: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                // On the disk before the rename is: the other way round, a power cut leaves the new
                // name on an empty file.
                out.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            Unit
        }
    }
}
