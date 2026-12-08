package io.github.devjardins.sidespeed.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceUrlTest {
    @Test fun githubRepoPageIsNormalised() {
        assertEquals(
            SourceUrlResult.Ok(
                SourceKind.GITHUB,
                "https://github.com/yuliskov/SmartTube",
                null,
            ),
            SourceUrl.parse("https://GitHub.com/yuliskov/SmartTube/releases/latest/"),
        )
    }

    @Test fun githubWithoutSchemeGetsHttps() {
        assertEquals(
            SourceUrlResult.Ok(SourceKind.GITHUB, "https://github.com/a/b", null),
            SourceUrl.parse("github.com/a/b.git"),
        )
    }

    @Test fun httpIsRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.NOT_HTTPS),
            SourceUrl.parse("http://github.com/a/b"),
        )
    }

    @Test fun credentialsAreRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.HAS_CREDENTIALS),
            SourceUrl.parse("https://u:p@github.com/a/b"),
        )
    }

    @Test fun githubOwnerOnlyIsUnsupported() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED),
            SourceUrl.parse("https://github.com/onlyowner"),
        )
    }

    @Test fun gitlabSubgroupKept() {
        assertEquals(
            SourceUrlResult.Ok(SourceKind.GITLAB, "https://gitlab.com/g/sub/proj", null),
            SourceUrl.parse("https://gitlab.com/g/sub/proj/-/releases"),
        )
    }

    @Test fun gitlabGitSuffixStripped() {
        assertEquals(
            SourceUrlResult.Ok(SourceKind.GITLAB, "https://gitlab.com/g/proj", null),
            SourceUrl.parse("https://gitlab.com/g/proj.git"),
        )
    }

    @Test fun dotSegmentsRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED),
            SourceUrl.parse("https://github.com/../.."),
        )
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED),
            SourceUrl.parse("https://gitlab.com/g/.."),
        )
    }

    @Test fun codebergIsForgejo() {
        assertEquals(
            SourceUrlResult.Ok(SourceKind.FORGEJO, "https://codeberg.org/a/b", null),
            SourceUrl.parse("https://codeberg.org/a/b/releases"),
        )
    }

    @Test fun fdroidRepoKeepsExplicitPackage() {
        val fp = "A1:B2:C3:D4:E5:F6:01:23:45:67:89:AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23"
        val lower = fp.replace(":", "").lowercase()
        assertEquals(
            SourceUrlResult.Ok(
                SourceKind.FDROID_REPO,
                "https://repo.example.com/fdroid?fingerprint=$lower&pkg=org.example.app",
                "org.example.app",
            ),
            SourceUrl.parse(
                "https://repo.example.com/fdroid/?fingerprint=$fp&pkg=org.example.app&other=1",
            ),
        )
    }

    @Test fun fdroidFingerprintAloneIsAccepted() {
        val fp = "a1b2c3d4e5f60123456789abcdef0123456789abcdef0123456789abcdef0123"
        assertEquals(
            SourceUrlResult.Ok(SourceKind.FDROID_REPO, "https://repo.example.com/fdroid?fingerprint=$fp", null),
            SourceUrl.parse("https://repo.example.com/fdroid?fingerprint=$fp"),
        )
    }

    @Test fun fdroidRepoShortFingerprintIsBad() {
        val fp = "a1b2c3d4e5f60123456789abcdef0123456789abcdef0123456789abcdef012"
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.BAD_FINGERPRINT),
            SourceUrl.parse("https://repo.example.com/f?fingerprint=$fp&pkg=org.example.app"),
        )
    }

    @Test fun directApkKeepsQuery() {
        val url = "https://files.example.com:8443/dir/app.apk?sig=1&dl=2"
        assertEquals(
            SourceUrlResult.Ok(SourceKind.DIRECT_URL, url, null),
            SourceUrl.parse(url),
        )
    }

    @Test fun portRefusedOnGithub() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST),
            SourceUrl.parse("https://github.com:8443/a/b"),
        )
    }

    @Test fun ipLiteralRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.BAD_HOST),
            SourceUrl.parse("https://192.168.1.1/app.apk"),
        )
    }

    @Test fun nonAsciiRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.NOT_ASCII),
            SourceUrl.parse("https://github.com/a/b\u00e9"),
        )
    }

    @Test fun tooLongRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.TOO_LONG),
            SourceUrl.parse("https://github.com/a/" + "b".repeat(2048)),
        )
    }

    @Test fun emptyRefused() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.EMPTY),
            SourceUrl.parse("   "),
        )
    }

    @Test fun fragmentDropped() {
        assertEquals(
            SourceUrlResult.Ok(SourceKind.GITHUB, "https://github.com/a/b", null),
            SourceUrl.parse("https://github.com/a/b#readme"),
        )
    }

    @Test fun otherPageUnsupported() {
        assertEquals(
            SourceUrlResult.Invalid(SourceUrlProblem.UNSUPPORTED),
            SourceUrl.parse("https://example.com/app"),
        )
    }

    @Test fun fdroidValidatesPackageWhenPresent() {
        val fp = "a".repeat(64)
        for (pkg in listOf("", "no-dot", "org.bad-package")) {
            assertEquals(
                SourceUrlResult.Invalid(SourceUrlProblem.BAD_PACKAGE),
                SourceUrl.parse("https://repo.example.com/fdroid?fingerprint=$fp&pkg=$pkg"),
            )
        }
    }

    @Test fun forgeDownloadLinksKeepTheWholeApkPath() {
        for (path in listOf(
            "github.com/o/r/releases/download/v1/app.apk",
            "gitlab.com/o/r/-/releases/v1/downloads/app.apk?download=1",
            "codeberg.org/o/r/releases/download/v1/app.APK",
        )) {
            assertEquals(
                SourceUrlResult.Ok(SourceKind.DIRECT_URL, "https://$path", null),
                SourceUrl.parse(path),
            )
        }
    }
}
