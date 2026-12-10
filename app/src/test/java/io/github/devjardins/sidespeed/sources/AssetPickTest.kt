package io.github.devjardins.sidespeed.sources

import org.junit.Assert.assertEquals
import org.junit.Test

private fun asset(name: String) = ResolvedAsset(name, "https://example.com/$name")

class AssetPickTest {
    @Test fun singleApkIsPicked() {
        val out = pickAsset(
            listOf(asset("app.apk"), asset("checksums.txt")),
            filter = null,
            supportedAbis = listOf("arm64-v8a"),
        )
        assertEquals(AssetPick.One(asset("app.apk")), out)
    }

    @Test fun arm64PreferredOnArm64Tv() {
        val out = pickAsset(
            listOf(asset("app-armeabi-v7a.apk"), asset("app-arm64-v8a.apk"), asset("app-universal.apk")),
            filter = null,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        )
        assertEquals(AssetPick.One(asset("app-arm64-v8a.apk")), out)
    }

    @Test fun armv7PickedOn32BitTv() {
        val out = pickAsset(
            listOf(asset("app-arm64-v8a.apk"), asset("app-armeabi-v7a.apk")),
            filter = null,
            supportedAbis = listOf("armeabi-v7a"),
        )
        assertEquals(AssetPick.One(asset("app-armeabi-v7a.apk")), out)
    }

    @Test fun universalPickedWhenNoAbiMatch() {
        val out = pickAsset(
            listOf(asset("app-x86.apk"), asset("app-universal.apk")),
            filter = null,
            supportedAbis = listOf("arm64-v8a"),
        )
        assertEquals(AssetPick.One(asset("app-universal.apk")), out)
    }

    @Test fun twoArm64BuildsNeedFilter() {
        val out = pickAsset(
            listOf(asset("app-arm64-1.apk"), asset("app-arm64-2.apk")),
            filter = null,
            supportedAbis = listOf("arm64-v8a"),
        )
        assertEquals(AssetPick.NeedsFilter(listOf("app-arm64-1.apk", "app-arm64-2.apk")), out)
    }

    @Test fun filterNarrowsToOne() {
        val out = pickAsset(
            listOf(asset("app-arm64-v8a.apk"), asset("app-armeabi-v7a.apk")),
            filter = "*v7a*",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        )
        assertEquals(AssetPick.One(asset("app-armeabi-v7a.apk")), out)
    }

    @Test fun noApkIsNone() {
        val out = pickAsset(
            listOf(asset("checksums.txt"), asset("app.zip")),
            filter = null,
            supportedAbis = listOf("arm64-v8a"),
        )
        assertEquals(AssetPick.None, out)
    }

    @Test fun x86DoesNotMatchX86_64() {
        val out = pickAsset(
            listOf(asset("app-x86_64.apk"), asset("app-universal.apk")),
            filter = null,
            supportedAbis = listOf("x86"),
        )
        assertEquals(AssetPick.One(asset("app-universal.apk")), out)
    }

    @Test fun armAndArm64AreDistinctAbiAliases() {
        val arm = asset("app-arm.apk")
        val arm64 = asset("app-arm64.apk")
        val assets = listOf(arm64, arm, asset("app-universal.apk"))
        assertEquals(AssetPick.One(arm), pickAsset(assets, null, listOf("armeabi-v7a")))
        assertEquals(AssetPick.One(arm64), pickAsset(assets, null, listOf("arm64-v8a")))
    }

    @Test fun incompatibleSingleApksAreNeverPicked() {
        for (abi in listOf("x86", "x86_64", "arm64-v8a", "armeabi-v7a", "arm64", "arm", "aarch64")) {
            val incompatible = asset("sample-$abi.apk")
            assertEquals(abi, AssetPick.None, pickAsset(listOf(incompatible), null, listOf("riscv64")))
        }
        val incompatible = asset("app-x86_64.apk")
        assertEquals(AssetPick.None, pickAsset(listOf(incompatible, asset("app-x86.apk")), "*64.apk", listOf("x86")))
    }

    @Test fun shortAbiAliasRequiresANameBoundary() {
        val neutral = asset("warm-release.apk")
        assertEquals(AssetPick.One(neutral), pickAsset(listOf(neutral), null, listOf("x86")))
    }
}
