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
        beforeFilter = "verify",
        afterFilter = "speed",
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
        assertEquals("verify", s.beforeFilter)
        assertEquals("speed", s.afterFilter)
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

    @Test fun submission_missingOrInvalidFilters_isNull() {
        assertNull(submission(r = result.copy(beforeFilter = null)))
        assertNull(submission(r = result.copy(afterFilter = null)))
        for (bad in listOf("unknown", "error", "fast", "")) {
            assertNull(submission(r = result.copy(beforeFilter = bad)))
            assertNull(submission(r = result.copy(afterFilter = bad)))
        }
    }

    @Test fun submission_sameBeforeAndAfterFilter_isNull() {
        assertNull(submission(r = result.copy(benchmarkMode = CompileMode.SPEED, beforeFilter = "speed", afterFilter = "speed")))
        assertNull(
            submission(
                r = result.copy(
                    benchmarkMode = CompileMode.SPEED_PROFILE,
                    beforeFilter = "speed-profile",
                    afterFilter = "speed-profile",
                ),
            ),
        )
    }

    @Test fun submission_mismatchedModeAndAfterFilter_isNull() {
        assertNull(
            submission(
                r = result.copy(
                    benchmarkMode = CompileMode.SPEED,
                    beforeFilter = "verify",
                    afterFilter = "speed-profile",
                ),
            ),
        )
        assertNull(
            submission(
                r = result.copy(
                    benchmarkMode = CompileMode.SPEED_PROFILE,
                    beforeFilter = "verify",
                    afterFilter = "speed",
                ),
            ),
        )
    }

    @Test fun submission_speedProfileToSpeed_isValid() {
        val s = submission(
            r = result.copy(
                benchmarkMode = CompileMode.SPEED,
                beforeFilter = "speed-profile",
                afterFilter = "speed",
            ),
        )!!
        assertEquals("speed-profile", s.beforeFilter)
        assertEquals("speed", s.afterFilter)
    }

    @Test fun json_hasExactlyContractKeys() {
        val obj = JSONObject(submission()!!.toJson())
        assertEquals(2, obj.getInt("v"))
        assertEquals(
            setOf(
                "v", "removal_id", "tv_model", "api", "package", "version_code",
                "mode", "before_filter", "after_filter", "before_ms", "after_ms", "app_version",
            ),
            obj.keys().asSequence().toSet(),
        )
    }

    @Test fun everySentKey_isShown() {
        val s = submission()!!
        val shown = s.shownFields().map { it.jsonKey }.toSet() + "v"
        assertEquals(JSONObject(s.toJson()).keys().asSequence().toSet(), shown)
    }

    @Test fun v3Submission_emitsV3JsonAndShowsEveryKey() {
        val v3Result = result.copy(
            beforeMs = 1930,
            afterMs = 1290,
            beforeRunsMs = listOf(1890, 1910, 1920, 1930, 1940, 1960, 1980),
            afterRunsMs = listOf(1250, 1270, 1280, 1290, 1300, 1315, 1330),
            warmups = 1,
            compileMs = 18400,
            methodV = 2,
            thermalStatus = 0,
            lowMemory = false,
        )
        val s = benchmarkSubmission(
            result = v3Result,
            installedVersionCode = v3Result.versionCode,
            tvModel = "onn 4K Pro",
            api = 34,
            appVersion = "0.9.13",
            removalId = "0".repeat(32),
            socModel = " S905X4\u0007 ",
            ramGb = 3,
        )!!
        assertTrue(s.isV3)
        assertEquals("S905X4", s.socModel)
        assertEquals(3, s.ramGb)
        val obj = JSONObject(s.toJson())
        assertEquals(3, obj.getInt("v"))
        assertEquals(2, obj.getInt("method_v"))
        assertEquals(1, obj.getInt("warmups"))
        assertEquals(7, obj.getJSONArray("before_runs_ms").length())
        assertEquals(7, obj.getJSONArray("after_runs_ms").length())
        assertEquals(18400L, obj.getLong("compile_ms"))
        assertEquals(0, obj.getInt("thermal_status"))
        assertEquals(false, obj.getBoolean("low_memory"))
        assertEquals("S905X4", obj.getString("soc_model"))
        assertEquals(3, obj.getInt("ram_gb"))
        val shown = s.shownFields().map { it.jsonKey }.toSet() + "v"
        assertEquals(obj.keys().asSequence().toSet(), shown)
    }

    @Test fun removalId_is32LowercaseHex() = assertTrue(Regex("[0-9a-f]{32}").matches(newRemovalId()))
}
