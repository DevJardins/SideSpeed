package io.github.devjardins.sidespeed.sources

/**
 * Checks one source over the network. Implementations make only the requests
 * their kind needs, accept only https, and never throw: every failure is a
 * [ResolveOutcome.Failed]. [etag] is the value stored from the last good check.
 */
interface SourceResolver {
    val kind: SourceKind
    suspend fun resolve(source: AppSource, etag: String?): ResolveOutcome
}

/** Normalizes a 64-character ASCII hex SHA-256 from source metadata. */
internal fun String.toSha256(): String? =
    takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' } }
        ?.lowercase()

/** The HTTP seam, so resolvers are tested with fixtures, never the network. */
interface SourceHttp {
    /**
     * GET [url]. Returns null on network failure, a non-https URL or redirect,
     * more than 5 redirects, or a body over [maxBytes].
     */
    suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse?

    /** HEAD [url] under the same rules; the body is empty. */
    suspend fun head(url: String, headers: Map<String, String>): HttpResponse?

    /**
     * GET [url] streamed straight to [dest]. Same redirect, status and header
     * handling as [get]; the body is written to [dest] instead of memory and
     * refused past [maxBytes]. Returns null on the same failures as [get].
     */
    suspend fun getToFile(url: String, headers: Map<String, String>, maxBytes: Long, dest: java.io.File): HttpFileResponse?
}

/** Header names are lowercase. */
class HttpResponse(
    val code: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
)

/** Header names are lowercase; [bytes] is the number of body bytes written. */
class HttpFileResponse(
    val code: Int,
    val headers: Map<String, String>,
    val bytes: Long,
)
