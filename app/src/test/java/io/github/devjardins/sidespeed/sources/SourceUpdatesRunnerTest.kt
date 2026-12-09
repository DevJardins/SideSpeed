package io.github.devjardins.sidespeed.sources

import io.github.devjardins.sidespeed.apps.AppEntry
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

private class RunnerHarness(
    var apps: List<AppEntry> = listOf(app()),
    var sources: List<AppSource> = listOf(source()),
    var states: Map<String, SourceState> = mapOf("a1b2c3d4e5f6" to state("a1b2c3d4e5f6", "1.1")),
    var canNotify: Boolean = true,
) {
    var checkBehavior: suspend () -> Int = { 0 }
    var checks = 0
    val posts = mutableListOf<Pair<SourceUpdate, String>>()
    val notices = SourceNotices(FakeNoticePrefs())
    val runner = SourceUpdatesRunner(
        check = { checks++.let { checkBehavior() } },
        apps = { apps },
        sources = { sources },
        states = { states },
        supportedAbis = listOf("arm64-v8a"),
        notices = notices,
        canNotify = { canNotify },
        post = { update, label -> posts += update to label },
    )
}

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
}
