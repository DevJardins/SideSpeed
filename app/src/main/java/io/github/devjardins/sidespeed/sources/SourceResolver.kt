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

/** The HTTP seam, so resolvers are tested with fixtures, never the network. */
interface SourceHttp {
    /**
     * GET [url]. Returns null on network failure, a non-https URL or redirect,
     * more than 5 redirects, or a body over [maxBytes].
     */
    suspend fun get(url: String, headers: Map<String, String>, maxBytes: Long): HttpResponse?

    /** HEAD [url] under the same rules; the body is empty. */
    suspend fun head(url: String, headers: Map<String, String>): HttpResponse?
}

/** Header names are lowercase. */
class HttpResponse(
    val code: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
)
