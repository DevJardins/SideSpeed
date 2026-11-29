package io.github.devjardins.sidespeed.tools

import io.github.devjardins.sidespeed.compile.CompileMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BenchmarkExportTest {
    private val result = LaunchResult("com.example.tv", 10, 123, 800, 1000, 456, CompileMode.SPEED)

    @Test fun portableResultIncludesSlowerLaunches() {
        val restored = parseLaunchResult(result.pkg, encodeLaunchResult(result))
        assertEquals(result, restored)
        assertEquals(
            "sidespeed-benchmark-v1\tExample TV\t34\tcom.example.tv\t10\tspeed\t800\t1000",
            benchmarkExport(result, "Example\nTV", 34),
        )
    }

    @Test fun missingProvenanceOrTimingCannotBeExported() {
        val legacy = parseLaunchResult(result.pkg, "10|123|800|1000|456")!!
        assertNull(benchmarkExport(legacy, "Example TV", 34))
        assertNull(benchmarkExport(result.copy(beforeMs = null), "Example TV", 34))
        assertNull(benchmarkExport(result.copy(afterMs = 0), "Example TV", 34))
    }
}
