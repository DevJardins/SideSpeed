package io.github.devjardins.sidespeed.lab

import org.json.JSONArray

/** One TV the lab may drive: its `adb` address, a short nickname for reports, and whether restarts are allowed. */
data class LabDevice(val address: String, val nickname: String, val restart: Boolean)

/** One app under test: its package, an optional fixed launch activity, a category, and a D-pad scroll script. */
data class LabApp(val pkg: String, val activity: String?, val category: String, val scroll: List<String>)

/** Parses the lab's JSON config files (`lab-devices.json`, `apps.json`). */
object Config {

    private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val activityName = Regex("^\\.?[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*$")
    private val scrollKey = Regex("^[A-Z][A-Z0-9_]*$")

    fun devices(json: String): List<LabDevice> =
        JSONArray(json).let { array ->
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                LabDevice(
                    address = o.getString("address"),
                    nickname = o.getString("nickname"),
                    restart = o.getBoolean("restart"),
                )
            }
        }

    fun apps(json: String): List<LabApp> {
        val array = JSONArray(json)
        val apps = List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val pkg = o.getString("pkg")
            require(packageName.matches(pkg)) { "apps.json entry ${i + 1} has a bad package name: \"$pkg\"." }
            val activity = if (o.isNull("activity")) null else o.getString("activity")
            if (activity != null) {
                require(activityName.matches(activity)) {
                    "apps.json entry ${i + 1} ($pkg) has a bad activity: \"$activity\"."
                }
            }
            val scrollArray = o.getJSONArray("scroll")
            val scroll = List(scrollArray.length(), scrollArray::getString)
            for (key in scroll) {
                require(scrollKey.matches(key)) {
                    "apps.json entry ${i + 1} ($pkg) has a bad scroll key: \"$key\"; use key names like DPAD_DOWN."
                }
            }
            LabApp(
                pkg = pkg,
                activity = activity,
                category = o.getString("category"),
                scroll = scroll,
            )
        }
        val seen = mutableSetOf<String>()
        for (app in apps) {
            require(seen.add(app.pkg)) { "apps.json lists ${app.pkg} twice." }
        }
        return apps
    }

    fun device(list: List<LabDevice>, nickname: String): LabDevice =
        list.firstOrNull { it.nickname == nickname }
            ?: throw IllegalArgumentException("Unknown device $nickname; add it to bench-lab/lab-devices.json")
}
