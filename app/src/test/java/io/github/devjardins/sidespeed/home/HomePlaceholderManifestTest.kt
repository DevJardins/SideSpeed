package io.github.devjardins.sidespeed.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class HomePlaceholderManifestTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun manifestFile(): File {
        val direct = File("src/main/AndroidManifest.xml")
        if (direct.isFile) return direct
        val fromRoot = File("app/src/main/AndroidManifest.xml")
        if (fromRoot.isFile) return fromRoot
        error("Could not find src/main/AndroidManifest.xml from ${File(".").absolutePath}")
    }

    @Test fun placeholderActivityIsDisabledByDefaultAndAnswersHome() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(manifestFile())
        val activities = doc.getElementsByTagName("activity")
        var placeholder: Element? = null
        for (i in 0 until activities.length) {
            val el = activities.item(i) as Element
            if (el.getAttributeNS(androidNs, "name") == ".home.HomePlaceholderActivity") {
                placeholder = el
                break
            }
        }
        assertNotNull("HomePlaceholderActivity must be declared in AndroidManifest.xml", placeholder)
        val activity = placeholder!!
        assertEquals("false", activity.getAttributeNS(androidNs, "enabled"))
        assertEquals("true", activity.getAttributeNS(androidNs, "exported"))
        assertEquals("true", activity.getAttributeNS(androidNs, "excludeFromRecents"))
        assertEquals("singleTask", activity.getAttributeNS(androidNs, "launchMode"))

        val filters = activity.getElementsByTagName("intent-filter")
        var hasHomeFilter = false
        for (i in 0 until filters.length) {
            val filter = filters.item(i) as Element
            val actions = (0 until filter.getElementsByTagName("action").length)
                .map { (filter.getElementsByTagName("action").item(it) as Element).getAttributeNS(androidNs, "name") }
            val categories = (0 until filter.getElementsByTagName("category").length)
                .map { (filter.getElementsByTagName("category").item(it) as Element).getAttributeNS(androidNs, "name") }
            if ("android.intent.action.MAIN" in actions &&
                "android.intent.category.HOME" in categories &&
                "android.intent.category.DEFAULT" in categories
            ) {
                hasHomeFilter = true
            }
        }
        assertTrue("HomePlaceholderActivity must declare a MAIN + HOME + DEFAULT intent-filter", hasHomeFilter)
    }
}
