package org.hyperstarit.keepitapp.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What typing a server address without `http://` or `https://` turned out to mean. */
sealed interface ServerAddress {
    /** Use [url]: it was typed whole, or a keepIT answered there over https. */
    data class Found(val url: String) : ServerAddress

    /**
     * keepIT answers at [url], but only without encryption. The user is asked before anything is
     * sent there: the password would cross the network as plain text. Connecting without asking was
     * the default for a bare address once, also for a server that had https.
     */
    data class OnlyUnencrypted(val url: String) : ServerAddress

    /** Nothing answered; [cause] is why the https attempt failed. */
    data class NotFound(val cause: Throwable) : ServerAddress

    /** It can't be an address at all. */
    data object Invalid : ServerAddress
}

/**
 * The address [input] stands for. A scheme that was typed is taken at its word. Without one, https
 * is tried first, and http only looked at when that fails. [answers] asks a keepIT at a base URL
 * for its public metadata and throws when there is none.
 */
suspend fun findServer(input: String, answers: suspend (baseUrl: String) -> Unit): ServerAddress {
    val typed = input.trim()
    val address = ApiClient.normalizeServerUrl(typed)
    if (address.toHttpUrlOrNull() == null) return ServerAddress.Invalid
    if ("://" in typed) return ServerAddress.Found(address)

    val refused = runCatchingUnlessCancelled { answers(address) } ?: return ServerAddress.Found(address)
    val plain = "http://" + address.removePrefix("https://")
    return if (runCatchingUnlessCancelled { answers(plain) } == null) ServerAddress.OnlyUnencrypted(plain)
    else ServerAddress.NotFound(refused)
}

/** What [block] threw, or null; a cancellation goes through. */
private suspend fun runCatchingUnlessCancelled(block: suspend () -> Unit): Throwable? = try {
    block()
    null
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (t: Exception) {
    t
}
