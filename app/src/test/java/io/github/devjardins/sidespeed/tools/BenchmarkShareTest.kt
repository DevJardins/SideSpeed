package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.compile.CompileMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkShareTest {
    private val result = LaunchResult(
        pkg = "com.example.tv",
        versionCode = 10,
        lastUpdateTime = 123,
        beforeMs = 800,
        afterMs = 1000,
        atMs = 456,
        benchmarkMode = CompileMode.SPEED,
    )

    private fun submission(
        r: LaunchResult = result,
        installedVersionCode: Long = r.versionCode,
        tvModel: String = "Example TV",
        api: Int = 34,
        appVersion: String = "0.9.0",
        removalId: String = "0".repeat(32),
    ) = benchmarkSubmission(r, installedVersionCode, tvModel, api, appVersion, removalId)

    @Test fun submission_validResult_buildsAllFields() {
        val s = submission()!!
        assertEquals("0".repeat(32), s.removalId)
        assertEquals("Example TV", s.tvModel)
        assertEquals(34, s.api)
        assertEquals("com.example.tv", s.pkg)
        assertEquals(10L, s.versionCode)
        assertEquals(CompileMode.SPEED, s.mode)
        assertEquals(800L, s.beforeMs)
        assertEquals(1000L, s.afterMs)
        assertEquals("0.9.0", s.appVersion)
    }

    @Test fun submission_staleVersion_isNull() {
        assertNull(submission(installedVersionCode = result.versionCode + 1))
    }

    @Test fun submission_missingBeforeOrMode_isNull() {
        assertNull(submission(r = result.copy(beforeMs = null)))
        assertNull(submission(r = result.copy(benchmarkMode = null)))
    }

    @Test fun submission_outOfRangeTimes_isNull() {
        assertNull(submission(r = result.copy(beforeMs = 0)))
        assertNull(submission(r = result.copy(beforeMs = -1)))
        assertNull(submission(r = result.copy(beforeMs = 600001)))
        assertNull(submission(r = result.copy(afterMs = 0)))
        assertNull(submission(r = result.copy(afterMs = 600001)))
    }

    @Test fun submission_cleansModel_sameValueShownAndSent() {
        val s = submission(tvModel = "  Shield\u0007 TV  ")!!
        assertEquals("Shield  TV", s.tvModel)
        assertEquals("Shield  TV", JSONObject(s.toJson()).getString("tv_model"))
    }

    @Test fun json_hasExactlyContractKeys() {
        assertEquals(
            setOf("v", "removal_id", "tv_model", "api", "package", "version_code", "mode", "before_ms", "after_ms", "app_version"),
            JSONObject(submission()!!.toJson()).keys().asSequence().toSet(),
        )
    }

    @Test fun everySentKey_isShown() {
        val s = submission()!!
        val shown = s.shownFields().map { it.jsonKey }.toSet() + "v"
        assertEquals(JSONObject(s.toJson()).keys().asSequence().toSet(), shown)
    }

    @Test fun removalId_is32LowercaseHex() = assertTrue(Regex("[0-9a-f]{32}").matches(newRemovalId()))
}
