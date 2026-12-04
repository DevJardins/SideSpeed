package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.AxmlSpec
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.buildAxml
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AxmlManifestParserTest {
    @Test
    fun parses_utf16_and_utf8_string_pools_and_64bit_version_code() {
        val utf16Bytes = buildAxml(
            AxmlSpec(
                packageName = "com.example.video",
                versionCode = 0x80000001u.toInt(),
                versionCodeMajor = 3,
                versionName = "4.2.0",
                splitName = "feature_tv.config.arm64_v8a",
                configForSplit = "feature_tv",
                isFeatureSplit = false,
                appLabelLiteral = "Café TV",
                nestedActivityLabel = "Wrong Activity Label",
                utf8 = false,
            ),
        )
        val utf16Parsed = AxmlManifestParser.parse(utf16Bytes)!!
        assertEquals("com.example.video", utf16Parsed.packageName)
        assertEquals((3L shl 32) or 0x80000001L, utf16Parsed.versionCode)
        assertEquals("4.2.0", utf16Parsed.versionName)
        assertEquals("feature_tv.config.arm64_v8a", utf16Parsed.splitName)
        assertEquals("feature_tv", utf16Parsed.configForSplit)
        assertFalse(utf16Parsed.isFeatureSplit)
        assertEquals("Café TV", utf16Parsed.literalLabel)

        val longVersionName = "1.0-" + "x".repeat(140)
        val utf8Bytes = buildAxml(
            AxmlSpec(
                packageName = "com.example.utf8",
                versionCode = 0xFFFFFFFEu.toInt(),
                versionCodeMajor = 1,
                versionName = longVersionName,
                splitName = "feature_tv",
                isFeatureSplit = true,
                appLabelResId = 0x7f0e0001,
                utf8 = true,
            ),
        )
        val utf8Parsed = AxmlManifestParser.parse(utf8Bytes)!!
        assertEquals("com.example.utf8", utf8Parsed.packageName)
        assertEquals((1L shl 32) or 0xFFFFFFFEL, utf8Parsed.versionCode)
        assertEquals(longVersionName, utf8Parsed.versionName)
        assertEquals("feature_tv", utf8Parsed.splitName)
        assertNull(utf8Parsed.configForSplit)
        assertTrue(utf8Parsed.isFeatureSplit)
        assertNull(utf8Parsed.literalLabel)

        val obfuscatedAttrNames = buildAxml(
            AxmlSpec(
                packageName = "org.example.shrunk",
                versionCode = 42,
                versionName = "2.0",
                isFeatureSplit = true,
                appLabelLiteral = "Shrunk App",
                utf8 = true,
                obfuscateResourceAttrNames = true,
            ),
        )
        val shrunkParsed = AxmlManifestParser.parse(obfuscatedAttrNames)!!
        assertEquals("org.example.shrunk", shrunkParsed.packageName)
        assertEquals(42L, shrunkParsed.versionCode)
        assertEquals("2.0", shrunkParsed.versionName)
        assertTrue(shrunkParsed.isFeatureSplit)
        assertEquals("Shrunk App", shrunkParsed.literalLabel)
    }

    @Test
    fun captures_label_resource_id_for_reference_labels() {
        val withRef = buildAxml(
            AxmlSpec(packageName = "com.example.app", versionCode = 1, appLabelResId = 0x7f010000),
        )
        val parsed = AxmlManifestParser.parse(withRef)!!
        assertNull(parsed.literalLabel)
        assertEquals(0x7f010000, parsed.labelResId)

        val withLiteral = buildAxml(
            AxmlSpec(packageName = "com.example.app", versionCode = 1, appLabelLiteral = "Literal App"),
        )
        val literalParsed = AxmlManifestParser.parse(withLiteral)!!
        assertEquals("Literal App", literalParsed.literalLabel)
        assertNull(literalParsed.labelResId)
    }

    @Test
    fun rejects_truncated_or_non_axml_bytes() {
        assertNull(AxmlManifestParser.parse(byteArrayOf()))
        assertNull(AxmlManifestParser.parse("<manifest package=\"com.example.app\"/>".encodeToByteArray()))
        assertNull(AxmlManifestParser.parse(byteArrayOf(0x03, 0x00, 0x08, 0x00, 0x08, 0x00, 0x00, 0x00)))

        val valid = buildAxml(AxmlSpec(packageName = "com.example.app", versionCode = 1))
        for (len in 1 until minOf(valid.size, 80)) {
            assertNull(AxmlManifestParser.parse(valid.copyOf(len)), "Should reject truncated AXML at $len bytes")
        }

        val missingVersion = buildAxml(AxmlSpec(packageName = "com.example.app", versionCode = null))
        assertNull(AxmlManifestParser.parse(missingVersion))

        val missingPackage = buildAxml(AxmlSpec(includePackage = false, versionCode = 1))
        assertNull(AxmlManifestParser.parse(missingPackage))
    }

    @Test
    fun parses_uses_sdk_min_sdk_version() {
        val withMin = buildAxml(AxmlSpec(packageName = "com.example.app", versionCode = 1, minSdkVersion = 28))
        assertEquals(28, AxmlManifestParser.parse(withMin)!!.minSdkVersion)

        val without = buildAxml(AxmlSpec(packageName = "com.example.app", versionCode = 1))
        assertNull(AxmlManifestParser.parse(without)!!.minSdkVersion)
    }

    @Test
    fun rejects_invalid_package_name() {
        val badPackages = listOf(
            "",
            "app",
            " com.example.app",
            "com.example.app ",
            "com..example",
            "com.1bad",
            "com.example;id",
            "a." + "b".repeat(255),
        )
        for (bad in badPackages) {
            val bytes = buildAxml(AxmlSpec(packageName = bad, versionCode = 1))
            assertNull(AxmlManifestParser.parse(bytes), "Should reject invalid package '$bad'")
        }
    }

    /**
     * A manifest with "package" and versionCode plus [junkCount] unknown attributes whose names are
     * pool indexes 4.. pointing into one blob of 0x7F bytes, so each decodes to a 32,639-char string.
     * [overlapping] gives each index its own offset (distinct, overlapping strings); otherwise all
     * point at the same offset.
     */
    private fun manifestWithJunkAttributeNames(junkCount: Int, overlapping: Boolean): ByteArray {
        val fixed = listOf("manifest", "package", "com.example.bomb", "versionCode")
        val data = java.io.ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        for (s in fixed) {
            offsets += data.size()
            data.write(s.length and 0xFF); data.write(0)
            data.write(s.toByteArray(Charsets.UTF_16LE))
            data.write(0); data.write(0)
        }
        val blobStart = data.size()
        repeat(junkCount) { i -> offsets += blobStart + if (overlapping) i * 2 else 0 }
        data.write(ByteArray(junkCount * 2 + 0x7F7F * 2 + 2) { 0x7F })
        while (data.size() % 4 != 0) data.write(0)
        val raw = data.toByteArray()
        val poolHeader = 28
        val poolSize = poolHeader + offsets.size * 4 + raw.size
        val pool = ByteBuffer.allocate(poolSize).order(ByteOrder.LITTLE_ENDIAN)
        pool.putShort(0x0001).putShort(poolHeader.toShort()).putInt(poolSize)
        pool.putInt(offsets.size).putInt(0).putInt(0).putInt(poolHeader + offsets.size * 4).putInt(0)
        offsets.forEach { pool.putInt(it) }
        pool.put(raw)

        val resMap = ByteBuffer.allocate(8 + 16).order(ByteOrder.LITTLE_ENDIAN)
        resMap.putShort(0x0180).putShort(8).putInt(24)
        resMap.putInt(0).putInt(0).putInt(0).putInt(0x0101021b)

        val attrCount = 2 + junkCount
        val startSize = 16 + 20 + attrCount * 20
        val start = ByteBuffer.allocate(startSize).order(ByteOrder.LITTLE_ENDIAN)
        start.putShort(0x0102).putShort(16).putInt(startSize).putInt(1).putInt(-1)
        start.putInt(-1).putInt(0).putShort(20).putShort(20).putShort(attrCount.toShort())
        start.putShort(0).putShort(0).putShort(0)
        fun attr(ns: Int, name: Int, raw: Int, type: Int, value: Int) {
            start.putInt(ns).putInt(name).putInt(raw).putShort(8).put(0).put(type.toByte()).putInt(value)
        }
        attr(-1, 1, 2, 0x03, 2)
        attr(-1, 3, -1, 0x10, 7)
        repeat(junkCount) { i -> attr(-1, 4 + i, -1, 0x10, 0) }

        val end = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        end.putShort(0x0103).putShort(16).putInt(24).putInt(1).putInt(-1).putInt(-1).putInt(0)

        val bodySize = poolSize + 24 + startSize + 24
        val out = ByteBuffer.allocate(8 + bodySize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0003).putShort(8).putInt(8 + bodySize)
        out.put(pool.array()).put(resMap.array()).put(start.array()).put(end.array())
        return out.array()
    }

    @Test
    fun many_indexes_sharing_one_string_decode_it_once_and_still_parse() {
        val parsed = AxmlManifestParser.parse(manifestWithJunkAttributeNames(junkCount = 2_000, overlapping = false))
        assertEquals("com.example.bomb", parsed?.packageName)
        assertEquals(7L, parsed?.versionCode)
    }

    @Test
    fun refuses_a_string_pool_that_decodes_to_more_than_its_own_size() {
        assertNull(AxmlManifestParser.parse(manifestWithJunkAttributeNames(junkCount = 200, overlapping = true)))
    }

    /**
     * A manifest whose string pool lists [stringCount] entries. The first four are the real
     * strings a manifest needs; every later offset points at the first string. [packageCharLen]
     * replaces the package string's character count (the following bytes are still the short name),
     * so a length past the pool or past the per-string cap is what the parser has to refuse.
     */
    private fun manifestWithStringPool(
        stringCount: Int,
        packageCharLen: Int? = null,
        resourceIdCount: Int = 4,
    ): ByteArray {
        val fixed = listOf("manifest", "package", "com.example.app", "versionCode")
        val data = java.io.ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        for ((index, s) in fixed.withIndex()) {
            offsets += data.size()
            val charLen = if (index == 2 && packageCharLen != null) packageCharLen else s.length
            if (charLen >= 0x8000) {
                val u0 = 0x8000 or (charLen ushr 16)
                val u1 = charLen and 0xFFFF
                data.write(u0 and 0xFF)
                data.write((u0 ushr 8) and 0xFF)
                data.write(u1 and 0xFF)
                data.write((u1 ushr 8) and 0xFF)
            } else {
                data.write(charLen and 0xFF)
                data.write((charLen ushr 8) and 0xFF)
            }
            data.write(s.toByteArray(Charsets.UTF_16LE))
            data.write(0)
            data.write(0)
        }
        val first = offsets.first()
        while (offsets.size < stringCount) offsets += first
        while (data.size() % 4 != 0) data.write(0)
        val raw = data.toByteArray()
        val poolHeader = 28
        val poolSize = poolHeader + offsets.size * 4 + raw.size
        val pool = ByteBuffer.allocate(poolSize).order(ByteOrder.LITTLE_ENDIAN)
        pool.putShort(0x0001).putShort(poolHeader.toShort()).putInt(poolSize)
        pool.putInt(offsets.size).putInt(0).putInt(0).putInt(poolHeader + offsets.size * 4).putInt(0)
        offsets.forEach { pool.putInt(it) }
        pool.put(raw)

        val mapSize = 8 + resourceIdCount * 4
        val resMap = ByteBuffer.allocate(mapSize).order(ByteOrder.LITTLE_ENDIAN)
        resMap.putShort(0x0180).putShort(8).putInt(mapSize)
        repeat(resourceIdCount) { i ->
            resMap.putInt(if (i == 3) 0x0101021b else 0)
        }

        val attrCount = 2
        val startSize = 16 + 20 + attrCount * 20
        val start = ByteBuffer.allocate(startSize).order(ByteOrder.LITTLE_ENDIAN)
        start.putShort(0x0102).putShort(16).putInt(startSize).putInt(1).putInt(-1)
        start.putInt(-1).putInt(0).putShort(20).putShort(20).putShort(attrCount.toShort())
        start.putShort(0).putShort(0).putShort(0)
        fun attr(ns: Int, name: Int, rawValue: Int, type: Int, value: Int) {
            start.putInt(ns).putInt(name).putInt(rawValue).putShort(8).put(0).put(type.toByte()).putInt(value)
        }
        attr(-1, 1, 2, 0x03, 2)
        attr(-1, 3, -1, 0x10, 7)

        val end = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        end.putShort(0x0103).putShort(16).putInt(24).putInt(1).putInt(-1).putInt(-1).putInt(0)

        val bodySize = poolSize + mapSize + startSize + 24
        val out = ByteBuffer.allocate(8 + bodySize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0003).putShort(8).putInt(8 + bodySize)
        out.put(pool.array()).put(resMap.array()).put(start.array()).put(end.array())
        return out.array()
    }

    @Test
    fun refuses_a_string_pool_with_more_strings_than_the_cap() {
        val within = AxmlManifestParser.parse(manifestWithStringPool(stringCount = 4))
        assertEquals("com.example.app", within?.packageName)
        assertNull(
            AxmlManifestParser.parse(
                manifestWithStringPool(stringCount = AxmlManifestParser.MAX_STRING_COUNT + 1),
            ),
        )
    }

    @Test
    fun refuses_a_string_longer_than_the_per_string_cap() {
        val overChars = AxmlManifestParser.MAX_STRING_BYTES / 2 + 1
        assertNull(AxmlManifestParser.parse(manifestWithStringPool(stringCount = 4, packageCharLen = overChars)))
    }

    @Test
    fun refuses_a_string_that_runs_past_the_bytes_left_in_the_pool() {
        // 10,000 characters is inside the per-string cap and past the short name that follows the length.
        assertNull(AxmlManifestParser.parse(manifestWithStringPool(stringCount = 4, packageCharLen = 10_000)))
    }

    @Test
    fun refuses_a_resource_map_bigger_than_the_cap() {
        assertNull(
            AxmlManifestParser.parse(
                manifestWithStringPool(
                    stringCount = 4,
                    resourceIdCount = AxmlManifestParser.MAX_RESOURCE_IDS + 1,
                ),
            ),
        )
    }
}
