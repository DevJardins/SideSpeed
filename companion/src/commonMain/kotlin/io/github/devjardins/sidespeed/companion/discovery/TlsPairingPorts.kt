package io.github.devjardins.sidespeed.companion.discovery

fun interface PairPortFinder {
    /** The wireless-debugging pairing port for exactly [host], if it is advertising. */
    suspend fun find(host: String): Int?
}

class KadbMdnsPairPorts(private val browser: SharedMdnsBrowser) : PairPortFinder {
    override suspend fun find(host: String): Int? = portForHost(host, browser.pairingServices())
}
