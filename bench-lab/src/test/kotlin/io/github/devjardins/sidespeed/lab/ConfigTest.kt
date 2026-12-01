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
}
