package io.github.devjardins.sidespeed.sources

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemStore : SourceStore {
    val list = MutableStateFlow<List<AppSource>>(emptyList())
    override val sources = list
    override val states = MutableStateFlow<Map<String, SourceState>>(emptyMap())
    private var n = 0
    override suspend fun add(kind: SourceKind, url: String, packageName: String?, nowMs: Long): AddResult {
        if (list.value.any { it.kind == kind && it.url == url }) return AddResult.Duplicate
        if (list.value.size >= MAX_SOURCES) return AddResult.Full
        val s = AppSource("%012x".format(n++), kind, url, packageName, addedAtMs = nowMs)
        list.value = list.value + s
        return AddResult.Added(s)
    }
    override suspend fun remove(id: String): Boolean {
        val before = list.value.size
        list.value = list.value.filterNot { it.id == id }
        return list.value.size != before
    }
    override suspend fun update(id: String, change: (AppSource) -> AppSource): AppSource? {
        val old = list.value.find { it.id == id } ?: return null
        val new = change(old).copy(id = old.id, kind = old.kind, url = old.url)
        list.value = list.value.map { if (it.id == id) new else it }
        return new
    }
    override suspend fun putState(state: SourceState) {}
    private var budget = GithubBudget()

    override suspend fun updateGithubBudget(change: (GithubBudget) -> GithubBudget) {
        budget = change(budget)
    }

}

class SourceActionsTest {
    private val fp = "a".repeat(64)
    private val store = MemStore()
    private val checked = mutableListOf<String>()
    private val actions = SourceActions(
        store, check = { checked += it }, eligible = { it == "org.example.app" },
        ownPackage = "io.github.devjardins.sidespeed", clock = { 7L },
    )

    @Test fun addsAndChecksAtOnce() = runTest {
        val out = actions.add("github.com/acme/widget", "org.example.app")
        val source = (out as SourceAddOutcome.Added).source
        assertEquals("https://github.com/acme/widget", source.url)
        assertEquals("org.example.app", source.packageName)
        assertEquals(listOf(source.id), checked)
    }

    @Test fun badUrlIsInvalid() = runTest {
        assertEquals(SourceAddOutcome.Invalid(SourceUrlProblem.NOT_HTTPS), actions.add("http://github.com/a/b", "org.example.app"))
        assertTrue(checked.isEmpty())
    }

    @Test fun ineligibleAppRefused() = runTest {
        assertEquals(SourceAddOutcome.NotEligible, actions.add("github.com/a/b", "com.other"))
        assertEquals(SourceAddOutcome.NotEligible, actions.add("github.com/a/b", "io.github.devjardins.sidespeed"))
    }

    @Test fun fdroidRepoForAnotherAppRefused() = runTest {
        assertEquals(
            SourceAddOutcome.WrongPackage,
            actions.add("https://repo.example.com/fdroid/repo?fingerprint=$fp&pkg=com.other", "org.example.app"),
        )
    }

    @Test fun duplicateRefused() = runTest {
        actions.add("github.com/a/b", "org.example.app")
        assertEquals(SourceAddOutcome.Duplicate, actions.add("https://github.com/a/b/releases", "org.example.app"))
    }

    @Test fun invalidFilterRefusedAndNullClears() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertFalse(actions.setAssetFilter(id, "[x]"))
        assertTrue(actions.setAssetFilter(id, "*arm64*.apk"))
        assertEquals("*arm64*.apk", store.list.value.single().assetFilter)
        assertTrue(actions.setAssetFilter(id, null))
        assertEquals(null, store.list.value.single().assetFilter)
    }

    @Test fun prereleaseToggle() = runTest {
        val id = (actions.add("github.com/a/b", "org.example.app") as SourceAddOutcome.Added).source.id
        assertTrue(actions.setIncludePrereleases(id, true))
        assertTrue(store.list.value.single().includePrereleases)
        assertFalse(actions.setIncludePrereleases("ffffffffffff", true))
    }
}
