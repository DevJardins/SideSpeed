package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class PhoneRelayTest {
    private val base = "https://example.invalid/s"
    // Eight Crockford-base32 chars (no I, L, O, U) and a 43-char base64url token.
    private val code = "ABCDEFGH"
    private val token = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEF-"

    private data class Call(val method: String, val url: String, val bearer: String?)

    private fun slot() = RelaySlot(code, token)

    /** A relay whose calls are recorded and whose answers come from [responses] in order. */
    private fun relay(
        responses: List<RelayResponse>,
        calls: MutableList<Call> = mutableListOf(),
    ): Pair<PhoneRelay, MutableList<Call>> {
        var next = 0
        val http: suspend (String, String, String?) -> RelayResponse = { method, url, bearer ->
            calls += Call(method, url, bearer)
            responses[next++] ?: error("no more fake relay answers")
        }
        return PhoneRelay(baseUrl = base, http = http) to calls
    }

    private fun openBody(c: String = code, t: String = token): String = """{"code":"$c","token":"$t"}"""

    @Test fun open_201_parsesSlot() = runTest {
        val (relay, calls) = relay(listOf(RelayResponse(201, openBody())))
        assertEquals(slot(), relay.open())
        // No bearer on open: the token only exists after this answer.
        assertEquals(listOf(Call("POST", "$base/new", null)), calls)
    }

    @Test fun open_201_withExtraFields_parses() = runTest {
        val (relay, _) = relay(
            listOf(RelayResponse(201, """{"code":"$code","token":"$token","expires_in":600}""")),
        )
        assertEquals(slot(), relay.open())
    }

    @Test fun open_badCode_isNull() = runTest {
        // I is not in the code alphabet.
        val (relay, _) = relay(listOf(RelayResponse(201, openBody(c = "IABCDEFG"))))
        assertNull(relay.open())
    }

    @Test fun open_shortCode_isNull() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(201, openBody(c = "ABCDEFG"))))
        assertNull(relay.open())
    }

    @Test fun open_badToken_isNull() = runTest {
        // 42 chars is one short.
        val (relay, _) = relay(listOf(RelayResponse(201, openBody(t = token.dropLast(1)))))
        assertNull(relay.open())
    }

    @Test fun open_non201_isNull() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(503, openBody())))
        assertNull(relay.open())
    }

    @Test fun open_garbageJson_isNull() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(201, "not json")))
        assertNull(relay.open())
    }

    private fun pollBody(url: String) = """{"url":"$url"}"""

    @Test fun poll_204_isEmpty() = runTest {
        val (relay, calls) = relay(listOf(RelayResponse(204, null)))
        assertEquals(RelayPoll.Empty, relay.poll(slot()))
        // The bearer token goes on every poll.
        assertEquals(listOf(Call("GET", "$base/$code", token)), calls)
    }

    @Test fun poll_200_goodUrl_isUrl() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(200, pollBody("https://github.com/owner/app"))))
        assertEquals(RelayPoll.Url("https://github.com/owner/app"), relay.poll(slot()))
    }

    @Test fun poll_200_httpUrl_isGone() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(200, pollBody("http://github.com/owner/app"))))
        assertEquals(RelayPoll.Gone, relay.poll(slot()))
    }

    @Test fun poll_200_javascriptUrl_isGone() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(200, pollBody("javascript:alert(1)"))))
        assertEquals(RelayPoll.Gone, relay.poll(slot()))
    }

    @Test fun poll_200_urlOver2048Chars_isGone() = runTest {
        val prefix = "https://example.invalid/"
        val url = prefix + "a".repeat(2049 - prefix.length)
        assertEquals(2049, url.length)
        val (relay, _) = relay(listOf(RelayResponse(200, pollBody(url))))
        assertEquals(RelayPoll.Gone, relay.poll(slot()))
    }

    @Test fun poll_200_urlWithSpace_isGone() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(200, """{"url":"https://example.invalid/a b"}""")))
        assertEquals(RelayPoll.Gone, relay.poll(slot()))
    }

    @Test fun poll_200_nonJson_isGone() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(200, "nope")))
        assertEquals(RelayPoll.Gone, relay.poll(slot()))
    }

    @Test fun poll_404_isGone() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(404, null)))
        assertEquals(RelayPoll.Gone, relay.poll(slot()))
    }

    @Test fun poll_500_isFailed() = runTest {
        val (relay, _) = relay(listOf(RelayResponse(500, "boom")))
        assertEquals(RelayPoll.Failed, relay.poll(slot()))
    }

    @Test fun close_sendsDeleteWithBearer() = runTest {
        val calls = mutableListOf<Call>()
        val (relay, seen) = relay(listOf(RelayResponse(204, null)), calls)
        assertEquals(seen, calls)
        relay.close(slot())
        assertEquals(listOf(Call("DELETE", "$base/$code", token)), calls)
    }

    @Test fun close_ioException_isSwallowed() = runTest {
        val http: suspend (String, String, String?) -> RelayResponse = { _, _, _ -> throw IOException("offline") }
        val relay = PhoneRelay(baseUrl = base, http = http)
        relay.close(slot()) // must not throw
    }

    @Test fun phoneLink_pointsAtPhonePageFragment() = runTest {
        assertEquals("https://sidespeed.app/add/#$code", PhoneRelay.phoneLink(code))
    }

    @Test fun acceptPoll_keepsAnAddressReadInTime() {
        val url = RelayPoll.Url("https://github.com/a/b")
        assertEquals(url, acceptPoll(url, openedAtMs = 1_000, nowMs = 1_000 + RELAY_CODE_LIFETIME_MS - 1))
    }

    @Test fun acceptPoll_dropsAnAddressReadAfterExpiry() {
        // A poll that started just before expiry and finished after it must not fill the field.
        val url = RelayPoll.Url("https://github.com/a/b")
        assertEquals(RelayPoll.Gone, acceptPoll(url, openedAtMs = 1_000, nowMs = 1_000 + RELAY_CODE_LIFETIME_MS))
    }
}
