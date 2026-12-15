package io.github.devjardins.sidespeed.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompileStateTest {
    private fun sample(name: String) =
        checkNotNull(javaClass.classLoader!!.getResource("dumpsys/$name")) { name }.readText()

    private val nuvio = "com.nuvio.tv"

    private fun block(vararg abiLines: String) =
        "Dexopt state:\n  [a.b]\n    path: /data/app/a.b-1/base.apk\n" +
            abiLines.joinToString("") { "      $it\n" }

    // Real captures (Fire TV Cube 3rd gen, onn 4K Pro, AOSP N/P/S emulators).

    @Test fun fireTvCubeSpeedIsFull() =
        assertEquals(CompileState.FULL, DexoptParser.state(sample("firetv-cube3-dexopt.txt"), nuvio))

    @Test fun onnSpeedIsFull() =
        assertEquals(CompileState.FULL, DexoptParser.state(sample("onn4kpro-dexopt.txt"), nuvio))

    @Test fun onnBeforeIsProfileGuided() =
        assertEquals(CompileState.PROFILE_GUIDED, DexoptParser.state(sample("onn4kpro-dexopt-before.txt"), nuvio))

    @Test fun androidNLegacyFormatIsRead() =
        assertEquals(CompileState.FULL, DexoptParser.state(sample("aosp-n-dexopt.txt"), nuvio))

    @Test fun androidPProfile() =
        assertEquals(CompileState.PROFILE_GUIDED, DexoptParser.state(sample("aosp-p-dexopt.txt"), nuvio))

    @Test fun androidSVerifyIsVerifiedOnly() =
        assertEquals(CompileState.VERIFIED_ONLY, DexoptParser.state(sample("aosp-s-dexopt.txt"), "com.nuvio.tv.beta"))

    @Test fun onnPkgFallbackIsFull() =
        assertEquals(CompileState.FULL, DexoptParser.state(sample("onn4kpro-pkg.txt"), nuvio))

    // Synthetic blocks for filters the captures do not contain.

    @Test fun quickenIsVerifiedOnly() =
        assertEquals(CompileState.VERIFIED_ONLY, DexoptParser.state(block("arm: [status=quicken] [reason=install]"), "a.b"))

    @Test fun everythingIsFull() =
        assertEquals(CompileState.FULL, DexoptParser.state(block("arm64: [status=everything] [reason=cmdline]"), "a.b"))

    @Test fun runFromApkIsNotCompiled() =
        assertEquals(CompileState.NOT_COMPILED, DexoptParser.state(block("arm: [status=run-from-apk] [reason=unknown]"), "a.b"))

    @Test fun runFromVdexFallbackIsNotCompiled() =
        assertEquals(CompileState.NOT_COMPILED, DexoptParser.state(block("arm: [status=run-from-vdex-fallback]"), "a.b"))

    @Test fun androidNInterpretOnlyIsInterpreted() {
        val dump = "  [a.b]\n    Instruction Set: arm\n      path: /data/app/a.b-1/base.apk\n" +
            "      status: /data/app/a.b-1/oat/arm/base.odex[status=kOatUpToDate, compilation_filter=interpret-only]\n"
        assertEquals(CompileState.INTERPRETED, DexoptParser.state(dump, "a.b"))
    }

    @Test fun androidNVerifyAtRuntimeIsInterpreted() {
        val dump = "  [a.b]\n    Instruction Set: arm\n      path: /data/app/a.b-1/base.apk\n" +
            "      status: /data/app/a.b-1/oat/arm/base.odex[status=kOatUpToDate, compilation_filter=verify-at-runtime]\n"
        assertEquals(CompileState.INTERPRETED, DexoptParser.state(dump, "a.b"))
    }

    private fun androidN(status: String, filter: String) =
        "  [a.b]\n    Instruction Set: arm\n      path: /data/app/a.b-1/base.apk\n" +
            "      status: /data/app/a.b-1/oat/arm/base.odex[status=$status, compilation_filter=$filter]\n"

    // M4: Android 7 keeps the old filter name on an out-of-date file, but ART does not use that code.
    @Test fun androidNOutOfDateSpeedIsNotCompiled() =
        assertEquals(CompileState.NOT_COMPILED, DexoptParser.state(androidN("kOatOutOfDate", "speed"), "a.b"))

    @Test fun androidNOutOfDateSpeedBadgeNeedsRecompile() =
        assertEquals(StatusBadge.NEEDS_RECOMPILE, DexoptParser.badge(DexoptParser.parse(androidN("kOatOutOfDate", "speed"), "a.b")))

    @Test fun androidNNeedsRelocationIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(androidN("kOatNeedsRelocation", "speed"), "a.b"))

    @Test fun androidNUnfamiliarOatStatusIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(androidN("kOatSomethingNew", "speed"), "a.b"))

    @Test fun androidNUpToDateSpeedStaysFull() =
        assertEquals(CompileState.FULL, DexoptParser.state(androidN("kOatUpToDate", "speed"), "a.b"))

    // m1: a filter name is read whole, never by its prefix.
    @Test fun filterWithTrailingCharactersIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(block("arm: [status=speed2] [reason=x]"), "a.b"))

    @Test fun androidNFilterWithTrailingCharactersIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(androidN("kOatUpToDate", "speed2"), "a.b"))

    @Test fun filterAtEndOfLineIsRead() =
        assertEquals(CompileState.FULL, DexoptParser.state(block("arm: [status=speed]"), "a.b"))

    @Test fun twoAbisDifferentLevelsIsMixed() =
        assertEquals(
            CompileState.MIXED,
            DexoptParser.state(block("arm64: [status=speed] [reason=cmdline]", "arm: [status=verify] [reason=install]"), "a.b"),
        )

    @Test fun twoAbisSameLevelIsThatLevel() =
        assertEquals(
            CompileState.FULL,
            DexoptParser.state(block("arm64: [status=speed]", "arm: [status=everything]"), "a.b"),
        )

    @Test fun secondaryDexDoesNotMakeItMixed() {
        val dump = block("arm64: [status=verify]") +
            "    known secondary dex files:\n      /y.dex\n        arm64: [status=speed]\n"
        assertEquals(CompileState.VERIFIED_ONLY, DexoptParser.state(dump, "a.b"))
    }

    @Test fun unreadableLineIsUnknown() =
        assertEquals(
            CompileState.UNKNOWN,
            DexoptParser.state(block("arm64: [status=kOatNeedsRecompilation]", "arm: [status=speed]"), "a.b"),
        )

    @Test fun unfamiliarFilterIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(block("arm: [status=balanced]"), "a.b"))

    @Test fun errorStatusIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(block("arm: [status=error]"), "a.b"))

    @Test fun missingPackageIsUnknown() =
        assertEquals(CompileState.UNKNOWN, DexoptParser.state(sample("onn4kpro-dexopt.txt"), "not.installed.app"))

    @Test fun emptyDumpIsUnknown() = assertEquals(CompileState.UNKNOWN, DexoptParser.state("", "a.b"))

    @Test fun filtersListsEveryPrimaryAbi() =
        assertEquals(
            listOf("speed", "verify"),
            DexoptParser.filters(block("arm64: [status=speed]", "arm: [status=verify]").lines(), "a.b"),
        )

    @Test fun filtersNullWhenUnresolved() =
        assertNull(DexoptParser.filters(block("arm64: [status=kOatNeedsRecompilation]").lines(), "a.b"))

    @Test fun classifyDirect() {
        assertEquals(CompileState.UNKNOWN, CompileState.classify(null))
        assertEquals(CompileState.UNKNOWN, CompileState.classify(emptyList()))
        assertEquals(CompileState.PROFILE_GUIDED, CompileState.classify(listOf("speed-profile")))
        assertEquals(CompileState.VERIFIED_ONLY, CompileState.classify(listOf("verify-profile")))
        assertEquals(CompileState.INTERPRETED, CompileState.classify(listOf("verify-none")))
        assertEquals(CompileState.INTERPRETED, CompileState.classify(listOf("extract")))
        assertEquals(CompileState.UNKNOWN, CompileState.classify(listOf("speed", "balanced")))
    }

    @Test fun legacyBadgeUnchangedForMixedDump() {
        // The existing min-rank badge must not change: Mixed stays "needs recompile" there.
        val dump = block("arm64: [status=speed]", "arm: [status=verify]")
        assertEquals(StatusBadge.NEEDS_RECOMPILE, DexoptParser.badge(DexoptParser.parse(dump, "a.b")))
    }
}
