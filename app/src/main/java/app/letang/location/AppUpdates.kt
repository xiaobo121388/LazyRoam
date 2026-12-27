package app.letang.location

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

private const val PROJECT = "xiaobo121388/LazyRoam"
private const val RELEASES = "https://github.com/$PROJECT/releases"
private const val API_LATEST = "https://api.github.com/repos/$PROJECT/releases/latest"
private const val TAG_PREFIX = "$RELEASES/tag/"
private const val MAX_METADATA_BYTES = 256 * 1024

internal data class NewRelease(
    val tag: String,
    val notes: String,
    val file: String?,
    val size: Long,
) {
    val page: String
        get() = "$TAG_PREFIX$tag"

    val download: String?
        get() = file?.let { "$RELEASES/download/$tag/$it" }
}

internal sealed interface UpdateResult {
    data class Available(val release: NewRelease) : UpdateResult

    data object Current : UpdateResult

    data object Unreachable : UpdateResult
}

internal fun releaseTag(location: String?): String? {
    if (location == null || !location.startsWith(TAG_PREFIX)) return null
    return location.removePrefix(TAG_PREFIX).takeIf {
        it.matches(Regex("[vV]?[0-9]+[.][0-9]+[.][0-9]+"))
    }
}

internal fun readRelease(input: InputStream): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(bytes.size() + count <= MAX_METADATA_BYTES)
        bytes.write(buffer, 0, count)
    }
    return bytes.toString("UTF-8")
}

// Only show a short plain-text preview. Do not activate links or render HTML from a release body.
internal fun releaseSummary(body: String): String {
    val link = Regex("""!?\[([^]]*)]\([^)]*\)""")
    val lines =
        body
            .lineSequence()
            .map { it.trim() }
            .dropWhile { it.isBlank() || it.startsWith('#') }
            .takeWhile { !it.startsWith('#') }
            .filter { it.isNotBlank() && !it.startsWith('|') && !it.startsWith("![") }
            .map {
                link
                    .replace(it, "$1")
                    .replace("**", "")
                    .replace("`", "")
                    .removePrefix("- ")
                    .removePrefix("* ")
                    .trim()
            }
            .filter { it.isNotBlank() && !it.startsWith('<') && !it.startsWith("http") }
            .take(4)
            .joinToString("\n")
    if (lines.length <= 300) return lines
    return lines.take(300).trimEnd().dropLastWhile(Char::isHighSurrogate) + "…"
}

internal class GitHubReply(
    val status: Int,
    val body: String? = null,
    val etag: String? = null,
    val location: String? = null,
    val resetAt: Long? = null,
    val retryAfter: Long? = null,
)

private fun github(url: String, etag: String?): GitHubReply {
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 4000
        connection.readTimeout = 4000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "LazyRoam-Android")
        if (url == API_LATEST) {
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            if (etag != null) connection.setRequestProperty("If-None-Match", etag)
        }
        val status = connection.responseCode
        return GitHubReply(
            status,
            body =
                if (url == API_LATEST && status == 200) connection.inputStream.use(::readRelease)
                else null,
            etag = connection.getHeaderField("ETag"),
            location = connection.getHeaderField("Location"),
            resetAt =
                if (connection.getHeaderField("X-RateLimit-Remaining") == "0")
                    connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
                else null,
            retryAfter = connection.getHeaderField("Retry-After")?.toLongOrNull(),
        )
    } finally {
        connection.disconnect()
    }
}

private fun parseRelease(key: String, value: String): UpdateResult {
    val response =
        Native.ask(
            "checkRelease",
            js("current" to BuildConfig.VERSION_NAME, "abi" to BuildConfig.APK_ABI, key to value),
        )
    if (!response.getBoolean("available")) return UpdateResult.Current
    return UpdateResult.Available(
        NewRelease(
            response.getString("tag"),
            releaseSummary(response.getString("body")),
            if (response.isNull("file")) null else response.getString("file"),
            response.optLong("size", 0L),
        )
    )
}

/** Accessed by one worker at a time. Only a validated response is kept, in memory. */
internal class ReleaseLookup(
    private val fetch: (String, String?) -> GitHubReply = ::github,
    private val decode: (String, String) -> UpdateResult = ::parseRelease,
) {
    private var cached: Pair<String, UpdateResult>? = null
    private var retryAt = 0L

    fun latest(now: Long = System.currentTimeMillis() / 1000): UpdateResult {
        if (now >= retryAt) {
            try {
                val reply = fetch(API_LATEST, cached?.first)
                when (reply.status) {
                    200 -> {
                        val update = decode("metadata", checkNotNull(reply.body))
                        cached = reply.etag?.let { it to update }
                        return update
                    }
                    304 ->
                        cached?.let {
                            return it.second
                        }
                    403,
                    429 -> {
                        val wait = reply.retryAfter?.takeIf { it > 0 } ?: 60L
                        retryAt = maxOf(now + wait, reply.resetAt ?: 0L)
                    }
                }
            } catch (_: Exception) {
                // Try the public link when the API is unavailable or the payload is invalid.
            }
        }
        // A shared IP may exhaust the anonymous API quota. Check the release link on every
        // visit even while backing off. Verify the redirect target without following it.
        return try {
            val reply = fetch("$RELEASES/latest", null)
            require(reply.status in setOf(301, 302, 303, 307, 308))
            decode("tag", checkNotNull(releaseTag(reply.location)))
        } catch (_: Exception) {
            UpdateResult.Unreachable
        }
    }
}

/** No activity, location or credentials are passed to the network worker. */
internal object GitHubUpdates {
    private val waiting = mutableListOf<(UpdateResult) -> Unit>()
    private val lookup = ReleaseLookup()

    // Calls and delivery run on the main thread. Several visits can share one network request.
    fun check(deliver: (UpdateResult) -> Unit) {
        waiting.add(deliver)
        if (waiting.size > 1) return
        thread(name = "lazyroam-release", isDaemon = true) {
            val result = lookup.latest()
            main.post {
                val callbacks = waiting.toList()
                waiting.clear()
                callbacks.forEach { it(result) }
            }
        }
    }
}

/** One foreground visit survives a configuration change without retaining the old Activity. */
internal class UpdateVisit(
    private val request: ((UpdateResult) -> Unit) -> Unit = GitHubUpdates::check
) {
    var onReady: (() -> Unit)? = null
    var pending: UpdateResult? = null
        private set

    private var checked = false
    private var checking = false
    private var feedback = false

    fun check(manual: Boolean = false) {
        if (!manual && checked) return
        if (pending is UpdateResult.Available) {
            onReady?.invoke()
            return
        }
        checked = true
        feedback = feedback || manual
        if (checking) return
        checking = true
        request { result ->
            checking = false
            pending = result.takeIf { feedback || it is UpdateResult.Available }
            feedback = false
            if (pending != null) onReady?.invoke()
        }
    }

    fun dismiss() {
        pending = null
    }
}
