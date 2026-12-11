package io.github.devjardins.sidespeed.lab

/** Fake adb for tests: canned outputs keyed by exact argument list; never touches a device. */
class FakeAdb : Adb {
    /** Every call as `listOf("shell"|"host") + args`. */
    val calls = mutableListOf<List<String>>()
    private val stubs = mutableMapOf<List<String>, AdbResult>()
    private val queues = mutableMapOf<List<String>, ArrayDeque<AdbResult>>()

    /** Runs before stubs and may throw, to simulate a dropped connection mid-run. */
    var intercept: ((List<String>) -> AdbResult?) = { null }

    /** Runs before host stubs; returning null falls through to them. */
    var hostHandler: ((List<String>) -> AdbResult?)? = null

    /** Runs before pull stubs; returning null falls through to them. */
    var pullHandler: ((List<String>) -> AdbResult?)? = null

    /** Answers to hand out in call order, falling back to the [onShell] stub when exhausted. */
    fun onShellSequence(vararg args: String, results: List<AdbResult>) {
        queues[listOf("shell") + args.toList()] = ArrayDeque(results)
    }

    fun onShell(vararg args: String, out: String = "", exit: Int = 0, err: String = ""): FakeAdb {
        stubs[listOf("shell") + args.toList()] = AdbResult(exit, out, err)
        return this
    }

    fun onHost(vararg args: String, out: String = "", exit: Int = 0, err: String = ""): FakeAdb {
        stubs[listOf("host") + args.toList()] = AdbResult(exit, out, err)
        return this
    }

    fun onPull(remote: String, local: String, out: String = "", exit: Int = 0, err: String = ""): FakeAdb {
        stubs[listOf("pull", remote, local)] = AdbResult(exit, out, err)
        return this
    }

    override fun shell(vararg args: String, timeoutMs: Long): AdbResult {
        val key = listOf("shell") + args.toList()
        calls += key
        intercept(key)?.let { return it }
        queues[key]?.removeFirstOrNull()?.let { return it }
        return stubs[key] ?: AdbResult(1, "", "FakeAdb: no stub for ${key.joinToString(" ")}")
    }

    override fun host(vararg args: String, timeoutMs: Long): AdbResult {
        val key = listOf("host") + args.toList()
        calls += key
        hostHandler?.invoke(key)?.let { return it }
        return stubs[key] ?: AdbResult(1, "", "FakeAdb: no stub for ${key.joinToString(" ")}")
    }

    override fun pull(remote: String, local: String, timeoutMs: Long): AdbResult {
        val key = listOf("pull", remote, local)
        calls += key
        pullHandler?.invoke(key)?.let { return it }
        return stubs[key] ?: AdbResult(1, "", "FakeAdb: no stub for ${key.joinToString(" ")}")
    }

    override fun startShell(vararg args: String): Process =
        throw UnsupportedOperationException("FakeAdb does not start processes")

    /** Shell argument lists in call order, without the "shell" prefix. */
    fun shells(): List<List<String>> = calls.filter { it.firstOrNull() == "shell" }.map { it.drop(1) }

    fun countShell(vararg args: String): Int = shells().count { it == args.toList() }
}
