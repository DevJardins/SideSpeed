package io.github.devjardins.sidespeed.lab

import org.json.JSONArray

/** One TV the lab may drive: its `adb` address, a short nickname for reports, and whether restarts are allowed. */
data class LabDevice(val address: String, val nickname: String, val restart: Boolean)

/** One app under test: its package, an optional fixed launch activity, a category, and a D-pad scroll script. */
data class LabApp(val pkg: String, val activity: String?, val category: String, val scroll: List<String>)

/** Parses the lab's JSON config files (`lab-devices.json`, `apps.json`). */
object Config {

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

    fun apps(json: String): List<LabApp> =
        JSONArray(json).let { array ->
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                val scrollArray = o.getJSONArray("scroll")
                LabApp(
                    pkg = o.getString("pkg"),
                    activity = if (o.isNull("activity")) null else o.getString("activity"),
                    category = o.getString("category"),
                    scroll = List(scrollArray.length(), scrollArray::getString),
                )
            }
        }

    fun device(list: List<LabDevice>, nickname: String): LabDevice =
        list.firstOrNull { it.nickname == nickname }
            ?: throw IllegalArgumentException("Unknown device $nickname; add it to bench-lab/lab-devices.json")
}
