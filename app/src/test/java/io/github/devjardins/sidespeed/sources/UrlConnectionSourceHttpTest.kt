package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlConnectionSourceHttpTest {
    @Test fun relativeLocationResolvesAgainstCurrentUrl() {
        assertEquals(
            "https://example.com/c",
            resolveRedirect("https://example.com/a/b", "../c"),
        )
        assertEquals(
            "https://example.com/other.apk",
            resolveRedirect("https://example.com/a/b", "/other.apk"),
        )
    }

    @Test fun httpsToHttpRedirectIsRefused() {
        assertNull(resolveRedirect("https://example.com/a", "http://example.com/b"))
    }

    @Test fun absoluteHttpsRedirectIsKept() {
        assertEquals(
            "https://cdn.example.com/f.apk",
            resolveRedirect("https://example.com/a", "https://cdn.example.com/f.apk"),
        )
    }

    @Test fun sixthRedirectIsRefused() {
        assertTrue(mayFollowRedirect(4))
        assertFalse(mayFollowRedirect(5))
    }

    @Test fun redirectsCover301Through308Except304() {
        assertTrue(isRedirect(301))
        assertTrue(isRedirect(302))
        assertTrue(isRedirect(307))
        assertTrue(isRedirect(308))
        assertFalse(isRedirect(200))
        assertFalse(isRedirect(404))
    }

    @Test fun notModifiedIsNotARedirect() {
        assertFalse(isRedirect(304))
    }
}
