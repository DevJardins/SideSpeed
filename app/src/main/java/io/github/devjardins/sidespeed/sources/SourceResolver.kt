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

/** A plain HTTP GET seam so resolvers are tested with fixtures, never the network. */
fun interface HttpGet {
    /** Returns null on network failure. Follows at most 5 redirects, all https. */
    suspend fun get(url: String, headers: Map<String, String>): HttpResponse?
}

class HttpResponse(
    val code: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
)
