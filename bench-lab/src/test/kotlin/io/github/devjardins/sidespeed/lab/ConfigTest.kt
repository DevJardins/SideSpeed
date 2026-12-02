package io.github.devjardins.sidespeed.lab

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ConfigTest {

    private val devicesJson = """
        [
          {"address": "emulator-5554", "nickname": "emulator", "restart": false},
          {"address": "192.168.1.20:5555", "nickname": "onn", "restart": true}
        ]
    """.trimIndent()

    private val appsJson = """
        [
          {"pkg": "org.fdroid.fdroid", "activity": "org.fdroid.MainActivity",
           "category": "sideloaded-no-profile",
           "scroll": ["DPAD_DOWN", "DPAD_DOWN", "DPAD_DOWN"]},
          {"pkg": "com.google.android.youtube.tv", "activity": null,
           "category": "store-cloud-profile", "scroll": []}
        ]
    """.trimIndent()

    @Test
    fun parsesDevicesAndApps() {
        val devices = Config.devices(devicesJson)
        assertEquals(2, devices.size)
        assertEquals(LabDevice("emulator-5554", "emulator", false), devices[0])
        assertEquals(LabDevice("192.168.1.20:5555", "onn", true), devices[1])

        val apps = Config.apps(appsJson)
        assertEquals(2, apps.size)
        assertEquals(
            LabApp("org.fdroid.fdroid", "org.fdroid.MainActivity", "sideloaded-no-profile",
                listOf("DPAD_DOWN", "DPAD_DOWN", "DPAD_DOWN")),
            apps[0],
        )
        assertEquals(LabApp("com.google.android.youtube.tv", null, "store-cloud-profile", emptyList()), apps[1])

        assertEquals(devices[1], Config.device(devices, "onn"))
    }

    @Test
    fun unknownDeviceNamesTheFile() {
        val error = assertFailsWith<IllegalArgumentException> {
            Config.device(Config.devices(devicesJson), "cube")
        }
        assertEquals("Unknown device cube; add it to bench-lab/lab-devices.json", error.message)
    }

    @Test
    fun committedAppSetParses() {
        val apps = Config.apps(java.io.File("apps.json").readText())
        assertEquals("org.fdroid.fdroid", apps[0].pkg)
        assertEquals("org.fdroid.MainActivity", apps[0].activity)
        assertEquals(10, apps[0].scroll.size)
        assertEquals("com.google.android.youtube.tv", apps[1].pkg)
        assertNull(apps[1].activity)
        assertEquals(6, apps[1].scroll.size)
    }

    @Test
    fun refusesEmptyPackageName() {
        val error = assertFailsWith<IllegalArgumentException> {
            Config.apps("""[{"pkg": "", "activity": null, "category": "x", "scroll": []}]""")
        }
        assertEquals("apps.json entry 1 has a bad package name: \"\".", error.message)
    }

    @Test
    fun refusesSingleSegmentPackageName() {
        val error = assertFailsWith<IllegalArgumentException> {
            Config.apps("""[{"pkg": "fdroid", "activity": null, "category": "x", "scroll": []}]""")
        }
        assertEquals("apps.json entry 1 has a bad package name: \"fdroid\".", error.message)
    }

    @Test
    fun refusesPackageNameWithSpace() {
        val json = """
            [
              {"pkg": "org.fdroid.fdroid", "activity": null, "category": "x", "scroll": []},
              {"pkg": "org fdroid", "activity": null, "category": "y", "scroll": []}
            ]
        """.trimIndent()
        val error = assertFailsWith<IllegalArgumentException> { Config.apps(json) }
        assertEquals("apps.json entry 2 has a bad package name: \"org fdroid\".", error.message)
    }

    @Test
    fun refusesBadActivity() {
        val json = """[{"pkg": "org.fdroid.fdroid", "activity": "org.fdroid/Main", "category": "x", "scroll": []}]"""
        val error = assertFailsWith<IllegalArgumentException> { Config.apps(json) }
        assertEquals("apps.json entry 1 (org.fdroid.fdroid) has a bad activity: \"org.fdroid/Main\".", error.message)
    }

    @Test
    fun acceptsRelativeActivity() {
        val json = """[{"pkg": "org.fdroid.fdroid", "activity": ".MainActivity", "category": "x", "scroll": []}]"""
        val apps = Config.apps(json)
        assertEquals(".MainActivity", apps[0].activity)
    }

    @Test
    fun refusesBadScrollKey() {
        val json = """[{"pkg": "org.fdroid.fdroid", "activity": null, "category": "x", "scroll": ["DPAD_DOWN", "dpad down"]}]"""
        val error = assertFailsWith<IllegalArgumentException> { Config.apps(json) }
        assertEquals(
            "apps.json entry 1 (org.fdroid.fdroid) has a bad scroll key: \"dpad down\"; use key names like DPAD_DOWN.",
            error.message,
        )
    }

    @Test
    fun refusesDuplicatePackage() {
        val json = """
            [
              {"pkg": "org.fdroid.fdroid", "activity": null, "category": "x", "scroll": []},
              {"pkg": "org.fdroid.fdroid", "activity": null, "category": "y", "scroll": []}
            ]
        """.trimIndent()
        val error = assertFailsWith<IllegalArgumentException> { Config.apps(json) }
        assertEquals("apps.json lists org.fdroid.fdroid twice.", error.message)
    }
}
