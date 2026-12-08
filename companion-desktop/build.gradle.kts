import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import sidespeed.l10n.includeLocalesArg
import sidespeed.l10n.resolveExecutable
import sidespeed.packaging.AppImageSpec

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.jetbrains.compose)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":companion"))
    implementation(libs.kadb.mdns)
    implementation(libs.bouncycastle.bctls.jdk18on)
    implementation(compose.desktop.currentOs)
    implementation(libs.jb.compose.runtime)
    implementation(libs.jb.compose.foundation)
    implementation(libs.jb.compose.ui)
    implementation(libs.kotlinx.coroutines.core)
    // Linux tray: StatusNotifierItem over D-Bus. Java's tray speaks only XEmbed there, whose menu KDE and GNOME do not open.
    implementation(libs.composenativetray)

    constraints {
        implementation(libs.bouncycastle.bcprov.jdk18on) {
            because("CVE fix: force BouncyCastle 1.85")
        }
        implementation(libs.bouncycastle.bcpkix.jdk18on) {
            because("CVE fix: force BouncyCastle 1.85")
        }
        implementation(libs.bouncycastle.bcutil.jdk18on) {
            because("CVE fix: force BouncyCastle 1.85")
        }
        implementation(libs.bouncycastle.bctls.jdk18on) {
            because("CVE fix: force BouncyCastle 1.85")
        }
    }

    testImplementation(libs.junit)
}

/** The user-visible app version, shared with the TV and Android Companion apps (gradle.properties). */
val appVersion: String = providers.gradleProperty("sidespeed.versionName").get()

/**
 * jpackage needs a major version of 1 or more on macOS and Windows, so this differs from the
 * app version: the package major is the app major plus one (0.7.0 ships as 1.7.0, 1.0.0 will
 * ship as 2.0.0), keeping every release above the previous one. The app itself reports
 * [appVersion] via the generated CompanionVersion below, never this jpackage number.
 * MSI caps each part (major.minor 255, build 65535), so the build fails early with a clear
 * message instead of producing a broken installer.
 */
val packageVersionValue = run {
    val raw = appVersion.trim().removePrefix("v")
    val parts = raw.split(".")
    fun fail(what: String): Nothing = error("$what (sidespeed.versionName=$appVersion)")
    if (parts.size != 3) fail("sidespeed.versionName must be three numeric parts (major.minor.patch)")
    val numbers = parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: fail("sidespeed.versionName must be three numeric parts (major.minor.patch)") }
    val (major, minor, patch) = numbers
    if (major + 1 > 255) fail("desktop package major ${major + 1} exceeds the MSI limit of 255")
    if (minor > 255) fail("desktop package minor $minor exceeds the MSI limit of 255")
    if (patch > 65535) fail("desktop package patch $patch exceeds the MSI limit of 65535")
    "${major + 1}.$minor.$patch"
}

/** Exposes the real app version to the UI as a generated constant, not the jpackage number. */
val generateCompanionVersion = tasks.register("generateCompanionVersion") {
    val outDir = layout.buildDirectory.dir("generated/companionVersion")
    outputs.dir(outDir)
    doLast {
        val pkgDir = outDir.get().asFile.resolve("io/github/devjardins/sidespeed/companion/desktop")
        pkgDir.mkdirs()
        pkgDir.resolve("CompanionVersion.kt").writeText(
            "package io.github.devjardins.sidespeed.companion.desktop\n\n" +
                "// Generated from sidespeed.versionName; do not edit.\n" +
                "object CompanionVersion {\n    const val APP_VERSION = \"$appVersion\"\n}\n",
        )
    }
}

kotlin {
    sourceSets.named("main") { kotlin.srcDir(generateCompanionVersion) }
}
tasks.named("compileKotlin") { dependsOn(generateCompanionVersion) }

compose.desktop {
    application {
        mainClass = "io.github.devjardins.sidespeed.companion.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "SideSpeed Companion"
            packageVersion = packageVersionValue
            description = "Keeps the SideSpeed helper running on your Fire TVs"
            vendor = "SideSpeed"
            licenseFile.set(rootProject.file("LICENSE"))
            // Kadb and Bouncy Castle JSSE need these JDK modules in the trimmed runtime.
            // jdeps on bctls-jdk18on 1.85 requires java.logging. bcprov also needs java.naming and java.sql.
            // jdk.localedata holds every locale but English: without it, language names in the picker
            // and numbers in sentences fall back to English in the packaged app.
            modules(
                "java.instrument",
                "java.logging",
                "java.naming",
                "java.sql",
                "jdk.crypto.ec",
                "jdk.localedata",
                "jdk.unsupported",
            )
            macOS {
                bundleID = "io.github.devjardins.sidespeed.companion"
                dockName = "SideSpeed Companion"
                iconFile.set(project.file("src/main/resources/icons/app.icns"))
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSLocalNetworkUsageDescription</key>
                        <string>SideSpeed Companion checks your TVs on your Trusted Networks.</string>
                    """.trimIndent()
                }
            }
            windows {
                menuGroup = "SideSpeed"
                iconFile.set(project.file("src/main/resources/icons/app.ico"))
                upgradeUuid = "6f7a3d3e-4c1b-4a55-9d0e-2b6c9f1a7d42"
            }
            linux {
                packageName = "sidespeed-companion"
                iconFile.set(project.file("src/main/resources/icons/app.png"))
            }
        }
    }
}

/**
 * The locale data jlink keeps in the desktop runtime: English plus every language the
 * :companion language gate ships (its own configuration-time result, so the bar and inputs
 * cannot drift). jdk.localedata stays in modules(...) above; this only trims the locales inside it.
 */
evaluationDependsOn(":companion")

@Suppress("UNCHECKED_CAST")
val shippedLocaleTags = project(":companion").extra["sidespeed.shippedLanguageTags"] as List<String>
logger.lifecycle("SideSpeed desktop locales: ${includeLocalesArg(shippedLocaleTags)}")

tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask>().configureEach {
    freeArgs.add(includeLocalesArg(shippedLocaleTags))
}

tasks.register("packageAppImage") {
    group = "compose desktop"
    description = "Packages the Linux distributable into a self-contained .AppImage."
    val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
    enabled = isLinux

    val appIconFile = layout.projectDirectory.file("src/main/resources/icons/app.png")
    val appDir = layout.buildDirectory.dir("compose/tmp/appimage/SideSpeedCompanion.AppDir")
    val outputDir = layout.buildDirectory.dir("compose/binaries/main/appimage")
    val appVer = appVersion
    val launcherName = "SideSpeed Companion"
    val osArch = System.getProperty("os.arch").orEmpty()
    val toolOverride = providers.gradleProperty("appimage.tool").orElse(providers.environmentVariable("APPIMAGETOOL"))
    val runtimeOverride = providers.gradleProperty("appimage.runtime").orElse(providers.environmentVariable("APPIMAGETOOL_RUNTIME_FILE"))

    inputs.file(appIconFile)
    inputs.property("appVersion", appVer)
    inputs.property("launcherName", launcherName)
    inputs.property("osArch", osArch)
    inputs.property("appimageTool", toolOverride).optional(true)
    inputs.property("appimageRuntime", runtimeOverride).optional(true)
    outputs.dir(outputDir)

    val distributableDir = if (isLinux) {
        val createDistributable = tasks.named<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>("createDistributable")
        dependsOn(createDistributable)
        createDistributable.flatMap { task -> task.destinationDir.dir(task.packageName) }.also {
            inputs.dir(it)
        }
    } else {
        null
    }

    doLast {
        val distDir = distributableDir?.get()?.asFile ?: return@doLast
        val arch = AppImageSpec.appImageArch(osArch)
        val appImageTool = resolveExecutable("appimagetool", toolOverride.orNull)
        val runtimeFile = AppImageSpec.resolveRuntimeFile(runtimeOverride.orNull)
        val stagedDir = appDir.get().asFile
        val outDir = outputDir.get().asFile
        outDir.mkdirs()
        outDir.listFiles().orEmpty()
            .filter { it.isFile && it.extension.equals("AppImage", ignoreCase = true) }
            .forEach { it.delete() }
        AppImageSpec.stageAppDir(
            distributableDir = distDir,
            iconFile = appIconFile.asFile,
            appDir = stagedDir,
            appVersion = appVer,
            launcherName = launcherName,
        )
        val outFile = outDir.resolve(AppImageSpec.outputFileName(appVer, arch))
        AppImageSpec.runAppImageTool(
            appImageTool = appImageTool,
            runtimeFile = runtimeFile,
            appDir = stagedDir,
            outputFile = outFile,
            arch = arch,
        )
    }
}

tasks.test {
    providers.gradleProperty("sidespeed.live").orNull?.let {
        systemProperty("sidespeed.live", it)
        providers.gradleProperty("sidespeed.live.ips").orNull?.let { ips -> systemProperty("sidespeed.live.ips", ips) }
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }
}
