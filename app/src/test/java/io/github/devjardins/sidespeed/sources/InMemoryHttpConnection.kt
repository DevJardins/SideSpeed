package io.github.devjardins.sidespeed.sources

import java.net.HttpURLConnection
import java.net.URL

internal class InMemoryHttpConnection(
    url: URL,
    private val code: Int,
    private val headers: Map<String, String> = emptyMap(),
    private val body: () -> java.io.InputStream = { ByteArray(0).inputStream() },
) : HttpURLConnection(url) {
    var disconnected = false
        private set

    override fun connect() = Unit
    override fun disconnect() {
        disconnected = true
    }
    override fun usingProxy(): Boolean = false
    override fun getResponseCode(): Int = code
    override fun getHeaderField(name: String): String? = headers[name]
    override fun getHeaderFields(): Map<String, List<String>> = headers.mapValues { listOf(it.value) }
    override fun getInputStream(): java.io.InputStream = body()
}
