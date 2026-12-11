package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.apps.AppEntry
import io.github.devjardins.sidespeed.helper.SideSpeedPackages
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.updates.AppUpdateRequest
import io.github.devjardins.sidespeed.updates.AppUpdateUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private fun app(
    pkg: String = "com.example.app",
    label: String = "Example",
    versionName: String = "1.0",
    versionCode: Long = 10L,
) = AppEntry(pkg, label, null, 0L, false, versionName, versionCode)

private fun source(
    id: String = "a1b2c3d4e5f6",
    pkg: String? = "com.example.app",
) = AppSource(
    id = id,
    kind = SourceKind.GITHUB,
    url = "https://github.com/example/app",
    packageName = pkg,
    addedAtMs = 1L,
)

private fun release(versionName: String) = ResolvedRelease(
    versionName = versionName,
    assets = listOf(ResolvedAsset("app.apk", "https://example.com/$versionName/app.apk")),
    page = "https://example.com/releases",
)

private fun state(id: String, vararg versions: String) =
    SourceState(id, releases = versions.map(::release))

private data class AutoPost(val kind: AutoResult, val pkg: String, val label: String, val versionName: String)

private class RunnerHarness(
    var apps: List<AppEntry> = listOf(app()),
    var sources: List<AppSource> = listOf(source()),
    var states: Map<String, SourceState> = mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", "1.1")),
    var canNotify: Boolean = true,
    var helperUp: Boolean = true,
    var maxAutoPerRun: Int = 3,
    prefs: FakeNoticePrefs = FakeNoticePrefs(),
) {
    var checkBehavior: suspend () -> Int = { 0 }
    var checks = 0
    val posts = mutableListOf<Pair<SourceUpdate, String>>()
    val notices = SourceNotices(prefs)
    val runCalls = mutableListOf<AppUpdateRequest>()
    var runBehavior: suspend (AppUpdateRequest) -> AppUpdateUiState? =
        { AppUpdateUiState.Done(it.versionName) }
    val results = mutableListOf<AutoPost>()
    val runner = SourceUpdatesRunner(
        check = { checks++.let { checkBehavior() } },
        apps = { apps },
        sources = { sources },
        states = { states },
        supportedAbis = listOf("arm64-v8a"),
        notices = notices,
        canNotify = { canNotify },
        post = { update, label -> posts += update to label },
        helperUp = { helperUp },
        runUnattended = { request, onResult ->
            runCalls += request
            runBehavior(request)?.also(onResult)
        },
        postResult = { kind, pkg, label, versionName -> results += AutoPost(kind, pkg, label, versionName) },
        maxAutoPerRun = maxAutoPerRun,
    )
}

private fun autoApp(pkg: String, label: String = pkg) = app(pkg = pkg, label = label)

private fun autoSource(id: String, pkg: String, addedAtMs: Long) = AppSource(
    id = id,
    kind = SourceKind.GITHUB,
    url = "https://github.com/example/$pkg",
    packageName = pkg,
    autoUpdate = true,
    addedAtMs = addedAtMs,
)

class SourceUpdatesRunnerTest {
    @Test fun postsOncePerNewVersionAndRecordsIt() = runTest {
        val harness = RunnerHarness()
        assertTrue(harness.runner.runDaily())
        assertEquals(listOf("com.example.app" to "1.1"), harness.posts.map { it.first.packageName to it.first.versionName })
        assertEquals("Example", harness.posts.single().second)
        assertEquals(mapOf("com.example.app" to "1.1"), harness.notices.notified())
        // A second run posts nothing: the version is already recorded.
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.posts.size)
        assertEquals(2, harness.checks)
    }

    @Test fun newVersionPostsAgain() = runTest {
        val harness = RunnerHarness()
        assertTrue(harness.runner.runDaily())
        harness.states = mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", "2.0"))
        assertTrue(harness.runner.runDaily())
        assertEquals(listOf("1.1", "2.0"), harness.posts.map { it.first.versionName })
        assertEquals(mapOf("com.example.app" to "2.0"), harness.notices.notified())
    }

    @Test fun canNotifyFalsePostsAndRecordsNothing() = runTest {
        val harness = RunnerHarness(canNotify = false)
        assertTrue(harness.runner.runDaily())
        assertTrue(harness.posts.isEmpty())
        assertEquals(emptyMap<String, String>(), harness.notices.notified())
        // Once permission is given, the same version still notifies.
        harness.canNotify = true
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.posts.size)
        assertEquals(mapOf("com.example.app" to "1.1"), harness.notices.notified())
    }

    @Test fun failingCheckStillPostsStoredResults() = runTest {
        val harness = RunnerHarness()
        harness.checkBehavior = { throw RuntimeException("offline") }
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.posts.size)
        assertEquals(mapOf("com.example.app" to "1.1"), harness.notices.notified())
    }

    @Test fun concurrentSecondRunReturnsFalse() = runTest {
        val harness = RunnerHarness()
        val gate = CompletableDeferred<Unit>()
        harness.checkBehavior = { gate.await(); 0 }
        val first = async { harness.runner.runDaily() }
        runCurrent()
        assertFalse(harness.runner.runDaily())
        assertTrue(harness.posts.isEmpty())
        gate.complete(Unit)
        assertTrue(first.await())
        assertEquals(1, harness.posts.size)
    }

    @Test fun cancellationPropagatesAndRunnerRecovers() = runTest {
        val harness = RunnerHarness()
        harness.checkBehavior = { throw CancellationException("stop") }
        try {
            harness.runner.runDaily()
            fail("runDaily should rethrow CancellationException")
        } catch (_: CancellationException) {
        }
        // The guard resets: a later run still works.
        harness.checkBehavior = { 0 }
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.posts.size)
    }

    @Test fun prunesPackagesNoLongerFollowed() = runTest {
        val harness = RunnerHarness()
        harness.notices.record("com.example.gone", "5.0")
        assertTrue(harness.runner.runDaily())
        assertEquals(mapOf("com.example.app" to "1.1"), harness.notices.notified())
    }

    @Test fun onlyAutoUpdateSourcesRunTheRestOnlyNotify() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto"), autoApp("com.example.manual", "Manual")),
            sources = listOf(
                autoSource("a1b2c3d4e5f1", "com.example.auto", 1L),
                source(id = "a1b2c3d4e5f2", pkg = "com.example.manual"),
            ),
            states = mapOf(
                "a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1"),
                "a1b2c3d4e5f2" to state("a1b2c3d4e5f2", "1.1"),
            ),
        )
        assertTrue(harness.runner.runDaily())
        val call = harness.runCalls.single()
        assertEquals("com.example.auto", call.pkg)
        assertTrue(call.unattended)
        assertEquals(listOf(AutoPost(AutoResult.UPDATED, "com.example.auto", "Auto", "1.1")), harness.results)
        assertEquals(listOf("com.example.manual" to "1.1"), harness.posts.map { it.first.packageName to it.first.versionName })
    }

    @Test fun autoRequestCarriesSourceId() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto")),
            sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
            states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
        )
        assertTrue(harness.runner.runDaily())
        // The updater's pre-handoff re-read and cancelForSource key on this id.
        assertEquals("a1b2c3d4e5f1", harness.runCalls.single().sourceId)
    }

    @Test fun autoStepTakesAtMostThreeOldestFirst() = runTest {
        val ids = listOf("a1b2c3d4e5f1", "a1b2c3d4e5f2", "a1b2c3d4e5f3", "a1b2c3d4e5f4", "a1b2c3d4e5f5")
        val pkgs = ids.map { "com.example.app$it" }
        val harness = RunnerHarness(
            apps = pkgs.map { autoApp(it) },
            sources = ids.mapIndexed { i, id -> autoSource(id, pkgs[i], addedAtMs = (5 - i).toLong()) },
            states = ids.associateWith { state(it, "1.1") },
        )
        assertTrue(harness.runner.runDaily())
        assertEquals(
            listOf(pkgs[4], pkgs[3], pkgs[2]),
            harness.runCalls.map { it.pkg },
        )
        assertEquals(3, harness.results.size)
        assertTrue(harness.results.all { it.kind == AutoResult.UPDATED })
    }

    @Test fun restartedRunnerWithSpentDailyAllowanceOnlyNotifies() = runTest {
        val now = System.currentTimeMillis()
        val prefs = FakeNoticePrefs().apply {
            data["auto_install_times"] = listOf(now - 3_000L, now - 2_000L, now - 1_000L).joinToString(",")
        }
        val harness = RunnerHarness(sources = listOf(source().copy(autoUpdate = true)), prefs = prefs)

        assertTrue(harness.runner.runDaily())
        assertTrue(harness.runCalls.isEmpty())
        assertEquals(listOf("1.1"), harness.posts.map { it.first.versionName })
    }

    @Test fun helperDownSkipsAutoButStillNotifies() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto")),
            sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
            states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
            helperUp = false,
        )
        assertTrue(harness.runner.runDaily())
        assertTrue(harness.runCalls.isEmpty())
        assertTrue(harness.results.isEmpty())
        assertEquals(1, harness.posts.size)
        assertEquals(mapOf("com.example.auto" to "1.1"), harness.notices.notified())
    }

    @Test fun busyNullStopsAutoButRemainingStillNotify() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.one", "One"), autoApp("com.example.two", "Two")),
            sources = listOf(
                autoSource("a1b2c3d4e5f1", "com.example.one", 1L),
                autoSource("a1b2c3d4e5f2", "com.example.two", 2L),
            ),
            states = mapOf(
                "a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1"),
                "a1b2c3d4e5f2" to state("a1b2c3d4e5f2", "1.1"),
            ),
        )
        harness.runBehavior = { null }
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.runCalls.size)
        assertTrue(harness.results.isEmpty())
        assertEquals(
            setOf("com.example.one", "com.example.two"),
            harness.posts.map { it.first.packageName }.toSet(),
        )
    }

    @Test fun donePostsUpdatedAndSkipsLaterNotice() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto")),
            sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
            states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
        )
        assertTrue(harness.runner.runDaily())
        assertEquals(
            listOf(AutoPost(AutoResult.UPDATED, "com.example.auto", "Auto", "1.1")),
            harness.results,
        )
        assertTrue(harness.posts.isEmpty())
        assertEquals(mapOf("com.example.auto" to "1.1"), harness.notices.notified())
    }

    @Test fun failedPostsFailedSkipsSameVersionButRetriesNewer() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto")),
            sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
            states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
        )
        harness.runBehavior = { AppUpdateUiState.Failed(UiText.Raw("nope")) }
        assertTrue(harness.runner.runDaily())
        assertEquals(
            listOf(AutoPost(AutoResult.FAILED, "com.example.auto", "Auto", "1.1")),
            harness.results,
        )
        assertEquals(mapOf("com.example.auto" to "1.1"), harness.notices.autoFailed())
        // The same version still notifies as available, but is not retried.
        assertEquals(1, harness.posts.size)
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.runCalls.size)
        // A newer version runs again.
        harness.states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "2.0"))
        assertTrue(harness.runner.runDaily())
        assertEquals(2, harness.runCalls.size)
        assertEquals("2.0", harness.runCalls.last().versionName)
        assertEquals(2, harness.results.size)
    }

    @Test fun downloadFailureOrHelperDownIsRetriedNextRun() = runTest {
        for (reason in listOf(R.string.update_error_download_failed, R.string.auto_update_needs_person)) {
            val harness = RunnerHarness(
                apps = listOf(autoApp("com.example.auto", "Auto")),
                sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
                states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
            )
            harness.runBehavior = { AppUpdateUiState.Failed(UiText.Res(reason)) }
            assertTrue(harness.runner.runDaily())
            assertTrue(harness.results.isEmpty())
            assertTrue(harness.notices.autoFailed().isEmpty())
            assertTrue(harness.runner.runDaily())
            assertEquals(2, harness.runCalls.size)
        }
    }

    @Test fun idlePostsAndRecordsNothing() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto")),
            sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
            states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
        )
        harness.runBehavior = { AppUpdateUiState.Idle }
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.runCalls.size)
        assertTrue(harness.results.isEmpty())
        assertEquals(1, harness.posts.size)
        assertTrue(harness.notices.autoFailed().isEmpty())
    }

    @Test fun ownPackageAndDirectLinkNeverRun() = runTest {
        val own = SideSpeedPackages.RELEASE
        val harness = RunnerHarness(
            apps = listOf(autoApp(own, "SideSpeed"), autoApp("com.example.file", "File")),
            sources = listOf(
                autoSource("a1b2c3d4e5f1", own, 1L),
                AppSource(
                    id = "a1b2c3d4e5f2",
                    kind = SourceKind.DIRECT_URL,
                    url = "https://example.com/app.apk",
                    packageName = "com.example.file",
                    autoUpdate = true,
                    addedAtMs = 2L,
                ),
            ),
            states = mapOf(
                "a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "9.9"),
                "a1b2c3d4e5f2" to state("a1b2c3d4e5f2", "9.9"),
            ),
        )
        assertTrue(harness.runner.runDaily())
        assertTrue(harness.runCalls.isEmpty())
        assertTrue(harness.results.isEmpty())
        assertTrue(harness.posts.isEmpty())
    }

    @Test fun autoUpdateTurnedOffMidRunSkipsLaterInstall() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.one", "One"), autoApp("com.example.two", "Two")),
            sources = listOf(
                autoSource("a1b2c3d4e5f1", "com.example.one", 1L),
                autoSource("a1b2c3d4e5f2", "com.example.two", 2L),
            ),
            states = mapOf(
                "a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1"),
                "a1b2c3d4e5f2" to state("a1b2c3d4e5f2", "1.1"),
            ),
        )
        harness.runBehavior = { request ->
            // The person turns Auto-update off while the first APK downloads.
            harness.sources = harness.sources.map {
                if (it.id == "a1b2c3d4e5f2") it.copy(autoUpdate = false) else it
            }
            AppUpdateUiState.Done(request.versionName)
        }
        assertTrue(harness.runner.runDaily())
        assertEquals(listOf("com.example.one"), harness.runCalls.map { it.pkg })
    }

    @Test fun sourceRemovedMidRunSkipsLaterInstall() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.one", "One"), autoApp("com.example.two", "Two")),
            sources = listOf(
                autoSource("a1b2c3d4e5f1", "com.example.one", 1L),
                autoSource("a1b2c3d4e5f2", "com.example.two", 2L),
            ),
            states = mapOf(
                "a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1"),
                "a1b2c3d4e5f2" to state("a1b2c3d4e5f2", "1.1"),
            ),
        )
        harness.runBehavior = { request ->
            // The person removes the second source while the first APK downloads.
            harness.sources = harness.sources.filterNot { it.id == "a1b2c3d4e5f2" }
            AppUpdateUiState.Done(request.versionName)
        }
        assertTrue(harness.runner.runDaily())
        assertEquals(listOf("com.example.one"), harness.runCalls.map { it.pkg })
    }

    @Test fun optedInSourceWinsWhenHigherRankedSourceIsOff() = runTest {
        val off = autoSource("a1b2c3d4e5f1", "com.example.app", 1L).copy(autoUpdate = false)
        val on = autoSource("a1b2c3d4e5f2", "com.example.app", 2L)
            .copy(url = "https://github.com/other/app")
        val harness = RunnerHarness(
            sources = listOf(off, on),
            states = mapOf(
                "a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "2.0"),
                "a1b2c3d4e5f2" to state("a1b2c3d4e5f2", "1.1"),
            ),
        )
        assertTrue(harness.runner.runDaily())
        // The 2.0 offer has Auto-update off, so the run installs the opted-in 1.1 offer.
        assertEquals(listOf("com.example.app"), harness.runCalls.map { it.pkg })
        assertEquals("1.1", harness.runCalls.single().versionName)
    }

    @Test fun canNotifyFalseStillRunsAutoButPostsNothing() = runTest {
        val harness = RunnerHarness(
            apps = listOf(autoApp("com.example.auto", "Auto")),
            sources = listOf(autoSource("a1b2c3d4e5f1", "com.example.auto", 1L)),
            states = mapOf("a1b2c3d4e5f1" to state("a1b2c3d4e5f1", "1.1")),
            canNotify = false,
        )
        assertTrue(harness.runner.runDaily())
        assertEquals(1, harness.runCalls.size)
        assertTrue(harness.results.isEmpty())
        assertTrue(harness.posts.isEmpty())
    }
}
