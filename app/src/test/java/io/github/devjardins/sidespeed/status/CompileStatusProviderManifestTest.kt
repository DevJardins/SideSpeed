package io.github.devjardins.sidespeed.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class CompileStatusProviderManifestTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun manifestFile(): File {
        val direct = File("src/main/AndroidManifest.xml")
        if (direct.isFile) return direct
        val fromRoot = File("app/src/main/AndroidManifest.xml")
        if (fromRoot.isFile) return fromRoot
        error("Could not find src/main/AndroidManifest.xml from ${File(".").absolutePath}")
    }

    @Test fun statusProviderIsExportedAndRequiresDumpForReadAndWrite() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(manifestFile())
        val providers = doc.getElementsByTagName("provider")
        var status: Element? = null
        for (i in 0 until providers.length) {
            val el = providers.item(i) as Element
            if (el.getAttributeNS(androidNs, "name") == ".status.CompileStatusProvider") {
                status = el
                break
            }
        }
        assertNotNull("CompileStatusProvider must be declared", status)
        val provider = status!!
        assertEquals("true", provider.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.DUMP", provider.getAttributeNS(androidNs, "readPermission"))
        assertEquals("android.permission.DUMP", provider.getAttributeNS(androidNs, "writePermission"))
    }
}
