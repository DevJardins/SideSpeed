package io.github.devjardins.sidespeed.companion.tv

/**
 * The Android 7 proof program, as a jar whose only entry is `classes.dex`.
 *
 * Built from `companion/src/tvsha/java/.../SsSha256.java`. The TV runs it with
 * `app_process` when it has no `sha256sum`. It calls `java.security.MessageDigest`
 * (`SHA-256`) and prints the same line toybox `sha256sum` prints for stdin.
 */
internal object Sha256Hasher {
    const val CLASS_NAME = "io.github.devjardins.sidespeed.tvsha.SsSha256"
    const val JAR_NAME = "ss-sha256.jar"

    /** Standard Base64, one line, of the jar bytes. No quotes or whitespace. */
    const val JAR_BASE64 =
        "UEsDBBQAAAAIALYthF0FrE4X2wQAAEQIAAALAAAAY2xhc3Nlcy5kZXhtlt9vFFUUx8+9Mzv7o2W7PwBLBdxOq1bc7SpSIS0qltXQdMlqShoSjMl059Id2J3d7syWEpUUEwOJwfgE8QHjgxhjQB8k/gGEV2PUxDQmPJjw5LNPPqjfe+eWbg2TfOacOefec885d3buumIt9cJLh+mfo6mfK9+8drp5bf+VH4fvHKudmD9Z6Tz4oZIg6hDR2uKhHOlrPU5UpsieB0VGtEOOgeSQO3HLQI5DwkRfQq7HiO5DfmISXQefgZvgC3ALfA1ug+/A9+AnQJgzAqbA26ARi+LcAN+Ce+A38CdIWkQ5MArGwQQogoPgMJgBb4HT4F0gQBu8Dy6Dj8DH4FNwHXwOvgJ3wF1wz4pqMaK0KAlSYAAMUlR/GgxRVHsW5HR/doJdYBjsA/sp6pO8KqhTlipjV6FY2ncKekLHe8eM5mb0nD1al3NHtO5C36v1Zp9dxnlS62GffR16XOcpr4TWr5qyvhg9TZF8lmR+phoj7+NKpugZJQfpOSXjVCKZu6XGxbVMoJIJ1SuTRpVMUFH1jZGt+hbFTWOdgqp1gJ5S0qAxJZN0QK+b1X2W1xPgNJI/FI+eOeLJnu3VPcujwpWCXCXFrmWHWAyajDGqezRCu2klk1YR84zYWDZLfiGOfUrxaZ6kV/jf/+YM/9gQZcYm/vIzcm8HzayJoWqfDug962QGVPaGXn9S99fmFi1JfyEG+0rGwH2Q2+jLEmOwWio/EzXn+EpmEN40KuUqxhRizMpc139HYRtYaAy1j17OcTY2ldtHJ8wE34gZ7A/LNB9Y1tBKhqHbKatmkbFhGPyBaSob9sismRTb4JxNPNxIGCzPClRjGMUNDpnAaCOfKFEN25RPpKQ0/EISWfqZBO5pqjBs1wSj9JXJGyfx1qZpFA9379IUMk1f/OXWr/PefOmo6gl/BFfPWf1O79Aypv1JeAzlj+pl+nfC1PtiHfV8L3yV2Czx2Tlix8k4Pgc5R3yuSqxKvFqlkarrNFe982XH99uhE3ptv3yq0W1fCGaoXPXa5WUvbPSWyq5YPed0Xc8PyoHniqAjhFsOV4OGU14IFhrOwamXZ2i4es5ZdcqY9abXFBUR1LteJ2x3Z2jPNs+c3+mFC2FXOK0ZZNDvqvXCPt+uR75tU3Y/Mj92eNPxl8vHG07XqYeiu938xlpddGSVM5TrM9eWzol6uN2GqJ6//D/bxSAUWGlfZAtEvdf1wovlkyIInGVR8ZZFgDDxhROvl9AS2rHZnEk5ntgi8UX0f7FK5mIVm2EsYg/4mVnKn3nMypar4pEp1ryQYmebvaBBibPtLtaBYWBZhHN+EDp+XZDREGvEPZ/MloO70e5hHtrikhWoDMjqdVwnFBRbdZo9iAvIXNCgEgu9VtXzBTUuXaocec9ecurnhe/a07Yr1uyiXW+3Ol5TvR2lVtsVcHRFUziBgLPhBKV6Q9TPB71WYE+fdZqBKNotzy85Hc+ePnioaK+KboC5mHZk8vDki0fsD4gb7Pm9bHhAvc0frpu3LZa6H2PJ+xZLPoS8Go/e46L+LsnLoM1vFM6fePQspanl5jed9cnNs5XT1vlq0NYZa9LWORujrbPWoq3zFj925ZNnrqF1+X1kmejskmcHL0RryTPZLPTlrnX5fTUykS5ztbRdfntJ2+V/gf8AUEsBAhQDFAAAAAgAti2EXQWsThfbBAAARAgAAAsAAAAAAAAAAAAAAIABAAAAAGNsYXNzZXMuZGV4UEsFBgAAAAABAAEAOQAAAAQFAAAAAA=="
}
