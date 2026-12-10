# F-Droid resolver test fixtures

Throwaway signed jars for `FdroidIndexJarTest` / `FdroidRepoResolverTest`.
The signing key is throwaway and test-only: the keystore was created in
`/tmp` and is NOT committed. Only the signed jars below are in git.

Test certificate SHA-256 (lowercase hex, the `fingerprint` the tests use):

```
a4236e8a40ccc74c89b586ba21b367bc7b9c347c8c1036618e9c7c0814d0eb1b
```

## `index-v1.json` content (inside every jar)

Package `org.example.app` with 6 entries:

| versionCode | versionName | apkName | note |
| --- | --- | --- | --- |
| 50 | 5.0-evil | `evil/app.apk` | dropped: `/` in name |
| 40 | 4.0 | `org.example.app_40.apk` | kept, has `signer` |
| 35 | 3.5 | `org.example.app_35.apk` | kept, `hashType: md5` so no checksum |
| 30 | 3.0 | `org.example.app_30.apk` | kept, `nativecode: ["arm64-v8a"]` |
| 20 | 2.0 | `org.example.app_20.apk` | dropped: `minSdkVersion: 99` |
| 10 | 1.0 | `org.example.app_10.apk` | dropped: `nativecode: ["x86"]` |

## How the fixtures were made

Run from an empty scratch dir (NOT this one). Store password `test-only`.

```sh
# 1. Throwaway key (never committed).
keytool -genkeypair -alias test -keyalg RSA -keysize 2048 -validity 3650 \
  -keystore /tmp/fdroid-test/test.jks -storepass test-only -keypass test-only \
  -dname "CN=SideSpeed Test Only" -storetype JKS

# 2. Jar the index and sign it -> good.jar.
mkdir -p build && cp index-v1.json build/
jar --create --file unsigned-content.jar -C build index-v1.json
jarsigner -keystore /tmp/fdroid-test/test.jks -storepass test-only \
  -keypass test-only -signedjar good.jar unsigned-content.jar test

# 3. Fingerprint for the tests (lowercase, no colons).
keytool -list -v -keystore /tmp/fdroid-test/test.jks -storepass test-only \
  -alias test | grep -i 'SHA256:'

# 4. tampered.jar: same signature files, changed index bytes.
mkdir work && cd work && unzip -q ../good.jar
python3 -c "import json; d=json.load(open('index-v1.json')); \
  d['packages']['org.example.app'][1]['versionName']='4.0-TAMPERED'; \
  json.dump(d, open('index-v1.json','w'))"
zip -q -X ../tampered.jar META-INF/MANIFEST.MF META-INF/TEST.SF \
  META-INF/TEST.RSA index-v1.json
cd ..

# 5. unsigned.jar: no signature files at all.
jar --create --file unsigned.jar -C build index-v1.json

# 6. extra-entry.jar: signed content plus one unsigned extra file.
mkdir work2 && cd work2 && unzip -q ../good.jar
echo "this file is not signed" > evil.txt
zip -q -X ../extra-entry.jar META-INF/MANIFEST.MF META-INF/TEST.SF \
  META-INF/TEST.RSA META-INF/ index-v1.json evil.txt
cd ..
```

Verify with `jarsigner -verify good.jar` (must say the jar is verified).
