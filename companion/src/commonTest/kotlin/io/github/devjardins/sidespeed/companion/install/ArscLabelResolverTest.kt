package io.github.devjardins.sidespeed.companion.install

import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.ArscEncoding
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.ArscEntrySpec
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.ArscValue
import io.github.devjardins.sidespeed.companion.install.InstallTestFixtures.buildArsc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArscLabelResolverTest {
    private fun labelArsc(vararg entries: ArscEntrySpec, utf8: Boolean = false): ByteArray =
        buildArsc(entries.toList(), utf8 = utf8)

    @Test
    fun resolves_default_config_label() {
        val arsc = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Str("Resolved App")),
        )
        assertEquals("Resolved App", ArscLabelResolver.resolve(arsc, 0x7f010000))
    }

    @Test
    fun prefers_default_over_english_and_other_configs() {
        val arsc = labelArsc(
            ArscEntrySpec(
                "app_name",
                default = ArscValue.Str("Default Name"),
                en = ArscValue.Str("English Name"),
                other = ArscValue.Str("Other Name"),
            ),
        )
        assertEquals("Default Name", ArscLabelResolver.resolve(arsc, 0x7f010000))
    }

    @Test
    fun falls_back_to_english_then_any_config() {
        val englishOnly = labelArsc(
            ArscEntrySpec(
                "app_name",
                en = ArscValue.Str("English Name"),
                other = ArscValue.Str("Other Name"),
            ),
        )
        assertEquals("English Name", ArscLabelResolver.resolve(englishOnly, 0x7f010000))

        val otherOnly = labelArsc(
            ArscEntrySpec("app_name", other = ArscValue.Str("Other Name")),
        )
        assertEquals("Other Name", ArscLabelResolver.resolve(otherOnly, 0x7f010000))
    }

    @Test
    fun follows_reference_to_reference() {
        val arsc = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Ref(1)),
            ArscEntrySpec("alias", default = ArscValue.Ref(2)),
            ArscEntrySpec("real", default = ArscValue.Str("Deep Name")),
        )
        assertEquals("Deep Name", ArscLabelResolver.resolve(arsc, 0x7f010000))

        val tooDeep = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Ref(1)),
            ArscEntrySpec("one", default = ArscValue.Ref(2)),
            ArscEntrySpec("two", default = ArscValue.Ref(3)),
            ArscEntrySpec("three", default = ArscValue.Str("Too Deep")),
        )
        assertNull(ArscLabelResolver.resolve(tooDeep, 0x7f010000))
    }

    @Test
    fun reference_lookups_share_one_budget() {
        val viaReference = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Ref(1)),
            ArscEntrySpec("real", default = ArscValue.Str("Real Name")),
        )
        assertEquals("Real Name", ArscLabelResolver.resolve(viaReference, 0x7f010000, maxLookups = 1))
        assertNull(ArscLabelResolver.resolve(viaReference, 0x7f010000, maxLookups = 0))

        // Plain strings need no table walk, so a spent budget still reaches them.
        val missingThenString = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Ref(7), en = ArscValue.Ref(8), other = ArscValue.Str("Other Name")),
        )
        assertEquals("Other Name", ArscLabelResolver.resolve(missingThenString, 0x7f010000, maxLookups = 1))
    }

    @Test
    fun many_chunks_with_missing_references_stay_bounded() {
        // One default-config type chunk whose label points at a missing entry, repeated with a
        // different missing target each time, then one plain-string config.
        val base = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Ref(9), other = ArscValue.Str("Other Name")),
        )
        val copies = 20_000
        val arsc = repeatFirstTypeChunk(base, copies)
        val started = System.nanoTime()
        assertEquals("Other Name", ArscLabelResolver.resolve(arsc, 0x7f010000))
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMs < 5_000, "resolve took $elapsedMs ms")
    }

    /**
     * Inserts [copies] copies of the package's first type chunk right after it, each one's first
     * entry pointing at a different missing entry, and fixes the package and table sizes.
     */
    private fun repeatFirstTypeChunk(arsc: ByteArray, copies: Int): ByteArray {
        fun u16(off: Int) = (arsc[off].toInt() and 0xFF) or ((arsc[off + 1].toInt() and 0xFF) shl 8)
        fun u32(b: ByteArray, off: Int) = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)
        val poolSize = u32(arsc, 12 + 4)
        val pkgStart = 12 + poolSize
        val pkgHeader = u16(pkgStart + 2)
        var pos = pkgStart + pkgHeader
        while (u16(pos) != 0x0201) pos += u32(arsc, pos + 4)
        val chunkSize = u32(arsc, pos + 4)
        val chunk = arsc.copyOfRange(pos, pos + chunkSize)
        val entriesStart = u32(chunk, 16)
        // First entry: 8-byte ResTable_entry, then Res_value (size, res0, type, data).
        val dataOffset = entriesStart + 12
        val out = java.io.ByteArrayOutputStream()
        out.write(arsc, 0, pos + chunkSize)
        repeat(copies) {
            val copy = chunk.copyOf()
            putU32Le(copy, dataOffset, 0x7f010000 or (100 + it))
            out.write(copy)
        }
        out.write(arsc, pos + chunkSize, arsc.size - pos - chunkSize)
        val result = out.toByteArray()
        putU32Le(result, 4, result.size)
        putU32Le(result, pkgStart + 4, u32(arsc, pkgStart + 4) + copies * chunkSize)
        return result
    }

    @Test
    fun resolves_labels_in_non_string_type_ids() {
        // Real apps keep the label outside type 1 (the debug companion APK uses type 10).
        val arsc = buildArsc(
            listOf(
                ArscEntrySpec("style", default = ArscValue.Raw(type = 0x10, data = 1)),
                ArscEntrySpec("app_name", default = ArscValue.Str("Typed Label")),
            ),
            typeId = 10,
        )
        assertEquals("Typed Label", ArscLabelResolver.resolve(arsc, 0x7f0a0001))
        assertNull(ArscLabelResolver.resolve(arsc, 0x7f010001))
    }

    @Test
    fun returns_null_for_unknown_or_non_string_values() {
        val arsc = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Str("Resolved App")),
            ArscEntrySpec("count", default = ArscValue.Raw(type = 0x10, data = 7)),
        )
        assertNull(ArscLabelResolver.resolve(arsc, 0x7f010005))
        assertNull(ArscLabelResolver.resolve(arsc, 0x7f010001))
        assertNull(ArscLabelResolver.resolve(arsc, 0x7f020000))
        assertNull(ArscLabelResolver.resolve(arsc, 0))
    }

    @Test
    fun resolves_utf8_string_pools() {
        val arsc = labelArsc(
            ArscEntrySpec("app_name", default = ArscValue.Str("Café App")),
            utf8 = true,
        )
        assertEquals("Café App", ArscLabelResolver.resolve(arsc, 0x7f010000))
    }

    @Test
    fun returns_null_for_truncated_or_garbage_arsc() {
        assertNull(ArscLabelResolver.resolve(byteArrayOf(), 0x7f010000))
        assertNull(ArscLabelResolver.resolve("not an arsc".encodeToByteArray(), 0x7f010000))

        val valid = labelArsc(ArscEntrySpec("app_name", default = ArscValue.Str("Resolved App")))
        assertNull(ArscLabelResolver.resolve(valid.copyOf(valid.size / 2), 0x7f010000))

        val badMagic = valid.copyOf()
        badMagic[0] = 0x05
        badMagic[1] = 0x00
        assertNull(ArscLabelResolver.resolve(badMagic, 0x7f010000))

        val hugePackageCount = valid.copyOf()
        putU32Le(hugePackageCount, 8, 99)
        assertNull(ArscLabelResolver.resolve(hugePackageCount, 0x7f010000))

        // First global-pool string offset points outside the pool.
        val badStringOffset = valid.copyOf()
        putU32Le(badStringOffset, 12 + 28, 0x7FFFFF00)
        assertNull(ArscLabelResolver.resolve(badStringOffset, 0x7f010000))
    }

    @Test
    fun returns_null_for_huge_entry_counts() {
        // One entry past the per-type cap. The target value is present, so only the
        // cap itself can explain the fallback.
        val manyEntries = (0 until 200_001).map {
            if (it == 0) ArscEntrySpec("app_name", default = ArscValue.Str("Resolved App"))
            else ArscEntrySpec("k$it")
        }
        assertNull(ArscLabelResolver.resolve(buildArsc(manyEntries), 0x7f010000))
    }

    private fun putU32Le(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    @Test
    fun resolves_sparse_offset16_and_compact_type_chunks() {
        val entries = listOf(
            ArscEntrySpec("other_one", default = ArscValue.Str("Wrong One")),
            ArscEntrySpec("other_two", en = ArscValue.Str("Wrong Two")),
            ArscEntrySpec("app_name", default = ArscValue.Str("Packed App")),
            ArscEntrySpec("alias", default = ArscValue.Ref(2)),
        )
        for (encoding in ArscEncoding.entries) {
            val arsc = buildArsc(entries, encoding = encoding)
            assertEquals("Packed App", ArscLabelResolver.resolve(arsc, 0x7f010002), "direct, $encoding")
            assertEquals("Packed App", ArscLabelResolver.resolve(arsc, 0x7f010003), "reference, $encoding")
            assertEquals("Wrong Two", ArscLabelResolver.resolve(arsc, 0x7f010001), "english only, $encoding")
            assertNull(ArscLabelResolver.resolve(arsc, 0x7f010009), "missing, $encoding")
        }
    }
}
