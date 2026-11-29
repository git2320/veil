# Development and fork guide

[← Back to README](../README.md) · [Privacy and data](PRIVACY.md)

## 1. Prepare the environment

| Tool | Requirement |
| --- | --- |
| Git | For cloning and committing |
| JDK | 21; Gradle runs on it, while the app's Java source targets 17 |
| Android SDK | Platform **37.2**, Build Tools **37.0.0**, Platform Tools |
| Gradle | Use the bundled wrapper; no global install needed |
| Python | 3.11+ for locale checks, test fixtures, and the release script |
| Node.js | Needed by the bundled extension check scripts |
| GitHub CLI | Needed to publish to your own GitHub Releases; run `gh auth login` first |

Installing the SDK through Android Studio SDK Manager is recommended. From the command line, the packages are:

```bash
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0"
```

In Android Studio, point Gradle at JDK 21. On the command line, set `JAVA_HOME` and `ANDROID_HOME`; Android Studio can also write the SDK location to local `local.properties`. Do not commit `local.properties`.

`env.sh` is a path shortcut from the original development environment and contains machine-specific paths. Set up your own environment variables on a new machine.

## 2. Clone and first run

To work on upstream directly:

```bash
git clone https://github.com/xurdinge/veil.git
cd veil
```

If you plan to maintain your own version, [create a fork](https://github.com/xurdinge/veil/fork) on GitHub and clone your repository:

```bash
git clone https://github.com/<your-username>/veil.git
cd veil
git remote add upstream https://github.com/xurdinge/veil.git
```

Windows PowerShell:

```powershell
$env:JAVA_HOME = 'path\to\your\JDK 21'
$env:ANDROID_HOME = 'path\to\your\Android SDK'
.\gradlew.bat :app:assembleDebug
```

macOS / Linux:

```bash
export JAVA_HOME="/path/to/your/JDK 21"
export ANDROID_HOME="/path/to/your/Android SDK"
chmod +x gradlew
./gradlew :app:assembleDebug
```

The result is `app/build/outputs/apk/debug/app-debug.apk`. Create and start a dedicated x86_64 emulator in Android Studio's Device Manager and run the app, or install it by serial:

```bash
adb devices
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n app.veil/.BrowserActivity
```

Replace `emulator-5554` with your actual serial. UI automation runs on emulators only; a real device is used only for upgrade installs and read-only checks. A camera is not required; scanning also works through the gallery.

## 3. What to change after forking

In [`app/build.gradle.kts`](../app/build.gradle.kts), change the update repository:

```kotlin
buildConfigField("String", "UPDATE_REPOSITORY", "\"your-username/veil\"")
```

That repository must be public and provide the update assets produced by the publish script. In-app updates only accept APKs whose signature matches the installed app.

The package name is `app.veil`. You can maintain a fork with the same package by changing only the update repository and signing, but it cannot coexist with the upstream package and the two usually cannot overwrite each other. Changing the package name also requires rechecking update manifest verification, the publish script, tests, and component references. Commands in this guide assume the original package name.

The repository currently has no open-source license for its own code. Forking and local builds do not grant extra redistribution rights; confirm licensing before public distribution or reuse. Bundled third-party components follow their upstream licenses.

## 4. Release signing

This fork signs release APKs with `keystore/veil-release.jks` (alias `veil`), configured in `app/build.gradle.kts`. The store and key passwords are read from `VEIL_STORE_PASSWORD` and `VEIL_KEY_PASSWORD`, or from Gradle properties `-Pveil.storePassword=...` and `-Pveil.keyPassword=...`. A local fallback keeps ordinary builds working.

GitHub Actions supplies the passwords from repository Secrets with the same names. Set them with:

```bash
gh secret set VEIL_STORE_PASSWORD --body '<password>'
gh secret set VEIL_KEY_PASSWORD --body '<password>'
```

The keystore is committed so Actions can build signed APKs without extra setup. Because anyone with access to the repository can use that key, set up your own key and Secrets before publishing your own releases:

```bash
keytool -genkeypair -v -keystore /private/path/veil-release.jks -alias veil -keyalg RSA -keysize 3072 -validity 10000
```

Then point `storeFile` at your keystore, keep passwords out of shell history, and use the same key for every later version. Losing the key means your new APK cannot overwrite an installed release.

## 5. Checks and builds

Locale and extension checks:

```bash
python tools/check_locales.py
node tools/test_sniffer.cjs
node tools/test_identity.cjs
```

Gradle checks and the release build (PowerShell shown; use `./gradlew` on macOS / Linux):

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

| Variant | ABIs | Output |
| --- | --- | --- |
| debug | arm64-v8a, x86_64 | `app/build/outputs/apk/debug/app-debug.apk` |
| release | arm64-v8a | `app/build/outputs/apk/release/app-release.apk` |

Native verification for scanning, session isolation, downloads, export, and language switching lives in `app/src/androidTest`. Build the test APKs first:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
```

Then run only the tests you need on a dedicated emulator, for example the six-language switching, persistence, and tab session checks:

```bash
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e class app.veil.browser.LanguageSupportTest app.veil.test/app.veil.VeilTestRunner
```

Some tests clear downloads and private space in the test installation; never point them at a real device. For interface changes, also check light and dark themes, large fonts, and landscape. New UI text must be added to all six catalogs per [AGENTS.md](../AGENTS.md), using semantic resource names and `tr(R.string.…, args)`.

`VeilTestRunner` temporarily turns off real automatic checks during UI tests and restores the original preference afterwards, so routine regressions do not reach the internet. Automatic-check tests use isolated settings and local transport doubles; live checks require explicit test parameters.

Regenerate test fixtures only when needed:

```bash
python -m pip install Pillow qrcode imageio-ffmpeg
python tools/generate_scan_fixtures.py
python tools/generate_download_fixtures.py
```

The APK fixtures for update verification are generated by Gradle and do not contain the private release key.

GitHub Actions: `.github/workflows/build.yml` runs on pushes to `main` and on pull requests. It installs JDK 21 and the SDK packages, runs the locale check, builds the signed release APK with the Secrets above, and uploads `app-release.apk` as an artifact. You do not need to build locally to produce a signed APK.

## 6. Publish your own app update

1. Confirm `UPDATE_REPOSITORY` points to your own public repository and that you are logged in to GitHub CLI.
2. Change `versionName` and increment `versionCode`, keeping the release signature consistent.
3. Write the release notes in `release-notes.md`, then finish the checks and release build above.
4. Commit and push the source so the working tree is clean.

```bash
git add <files-changed-this-time>
git commit -m "Release the next version"
git push origin main
python tools/publish_release.py --notes-file release-notes.md --draft
```

The script reads the version and repository from the build configuration, checks the APK's package name, version, ARM64 ABI, and signature validity, then creates a `v<versionName>` draft with these assets:

| Asset | Purpose |
| --- | --- |
| `veil-arm64-v8a.apk` | Installable release APK |
| `update.json` | Version, minimum system version, download URL, size, and SHA-256 |
| `SHA256SUMS` | SHA-256 for manual APK verification |

Review the draft in GitHub Releases and publish it as the latest release. You can omit `--draft` to publish directly. Use a new tag for every version; the APK, update manifest, and source must all belong to the same version.

The script reads `ANDROID_HOME` or `local.properties` by default; you can also pass `--sdk <SDK directory>` and `--gh <gh executable>`. It verifies that the APK signature is valid, but keeping the same signer across versions remains the publisher's responsibility; the client checks the signature again.

## 7. Source tour

| Location | Contents |
| --- | --- |
| `app/src/main/java/app/veil/browser/` | Gecko sessions, tabs, resource discovery, and browser identity |
| `app/src/main/java/app/veil/core/` | Engine settings, search, menu model, and localization |
| `app/src/main/java/app/veil/ui/` | Compose UI and player controls |
| `app/src/main/java/app/veil/scan/` | Camera and image recognition |
| `app/src/main/java/app/veil/download/` | Encrypted storage, media planning, downloads, and export |
| `app/src/main/java/app/veil/vault/` | Private space and key protection |
| `app/src/main/java/app/veil/update/` | Releases updates and installation checks |
| `app/src/main/assets/extensions/` | Bundled uBlock Origin and Veil helper extension |
| `app/src/main/res/values*/` | Resources for six UI languages |
| `app/src/test/`, `app/src/androidTest/` | JVM and emulator verification |
| `tools/` | Local checks, fixture generation, and release tooling |

## 8. Dependency maintenance and FAQ

**First build is slow or downloads fail**: Gradle, AndroidX, GeckoView, and other dependencies are fetched on the first build. Check connectivity to Google Maven, Maven Central, Mozilla Maven, and the Wrapper download address; see `settings.gradle.kts` and `gradle/wrapper/gradle-wrapper.properties`. Never disable TLS verification to work around certificate problems.

**SDK not found or wrong Java version**: Check that `JAVA_HOME` points at JDK 21 and `ANDROID_HOME` at the SDK root, and that `platforms;android-37.2` is installed. Use `gradlew --version` to see which Java runs Gradle.

**Upgrade install fails**: Check package name, signature, version number, and ABI first. Release is ARM64 only; use debug on an x86_64 emulator. APKs with the same package but different keys cannot overwrite each other, so do not uninstall the original app from a real device just to test a fork.

**Upgrading the engine**: GeckoView security fixes require changing the dependency version in `app/build.gradle.kts`, then re-verifying and releasing. The version in this repository does not track upstream automatically.

**Upgrading uBlock Origin**: The assembled assets are already in the source, so the first build does not need to refetch them. To upgrade, run:

```bash
python -I tools/build_ublock.py --version 1.76.4
```

Replace the version with your target. The script fetches the source through jsDelivr, follows the upstream Firefox build flow, and keeps this project's local changes plus the default Chinese, mobile ad, and app banner rules. Review the diff and re-verify after generating.
