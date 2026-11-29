<div align="center">

<img src="docs/assets/veil-mark.svg" width="96" height="96" alt="Veil logo">

# Veil

**Less noise, more control.**

A privacy-focused Android browser built on GeckoView with uBlock Origin included.<br>Offline QR scanning, web translation, resource sniffing, and encrypted downloads, all in one clean browsing experience.

[![GitHub Release](https://img.shields.io/github/v/release/xurdinge/veil?style=flat-square&color=8c95ff)](https://github.com/xurdinge/veil/releases/latest) ![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-8c95ff?style=flat-square) ![ARM64](https://img.shields.io/badge/APK-arm64--v8a-8c95ff?style=flat-square) ![UI Languages](https://img.shields.io/badge/UI%20Languages-6-8c95ff?style=flat-square)

**[Download](https://github.com/xurdinge/veil/releases/latest/download/veil-arm64-v8a.apk)** · [UI demos](#ui-demos) · [Quick start](#quick-start) · [Fork and build](#fork-and-build) · [Privacy](docs/PRIVACY.md)

</div>

## Why Veil

- **Block the noise**: Full uBlock Origin built in, with Chinese, mobile ad, and app banner rules preloaded. No extra extension needed.
- **Keep data on the device**: No browsing history and no tab restore. Scanning and translation run locally, and downloads are stored encrypted.
- **From discovery to storage**: Sniff images and media from the current tab, browse thumbnails, preview, pick a quality, then download and export.
- **Use it your way**: A draggable menu, search shortcuts, switchable browser identity, and six UI languages. No Google services required.

## UI demos

<table>
  <tr>
    <td align="center"><a href="docs/assets/home.png"><img src="docs/assets/home.png" width="240" alt="Dark home screen with a search bar and sample bookmarks"></a><br><b>Focused browsing</b><br>Search and bookmarks, straight to the point</td>
    <td align="center"><a href="docs/assets/sniffer.png"><img src="docs/assets/sniffer.png" width="240" alt="Sniffer panel with media thumbnails, categories, and a depth slider"></a><br><b>Discover resources</b><br>Thumbnails, previews, and three depth levels</td>
    <td align="center"><a href="docs/assets/downloads.png"><img src="docs/assets/downloads.png" width="240" alt="Downloads manager with category tabs and completed sample files"></a><br><b>Encrypted downloads</b><br>Sorted and exported on demand</td>
  </tr>
  <tr>
    <td align="center"><a href="docs/assets/menu.png"><img src="docs/assets/menu.png" width="240" alt="Paged menu with a fixed bottom row"></a><br><b>Tools within reach</b><br>Paged menu and fixed actions</td>
    <td align="center"><a href="docs/assets/customize.png"><img src="docs/assets/customize.png" width="240" alt="Menu customization with page slots, a fixed row, and an add area"></a><br><b>Arrange the menu yourself</b><br>Drag to swap, keep empty slots</td>
    <td align="center"><a href="docs/assets/personalization.png"><img src="docs/assets/personalization.png" width="240" alt="Personalization settings for language, theme, menu, and app icon"></a><br><b>Personalization in one place</b><br>Language, theme, menu, and icon</td>
  </tr>
</table>

<details open>
<summary><b>Demo · Move a menu item and undo</b></summary>

<p align="center">
  <img src="docs/assets/menu-demo.gif" width="300" alt="Recording: open page two of the menu, enter menu customization, drag to swap items, undo, and go back">
</p>

</details>

These are screenshots and screen recordings from the Android emulator using locally generated sample assets. Click an image to see it full size. [Asset notes](docs/assets/README.md)

## Features

| Feature | What it does |
| --- | --- |
| Browsing and blocking | GeckoView 160, uBlock Origin 1.76.4; HTTPS first, with optional strict HTTPS, Safe Browsing, and encrypted DNS. |
| Quick search | Several built-in search engines plus custom ones; type a shortcut and a space to switch temporarily, e.g. `b query` for Bing. |
| Offline QR scanning | CameraX + zxing-cpp; scan from the camera, gallery, or a web image, with multiple-code picking; review the result before opening or copying it. |
| Web translation | Local full-page translation through Gecko, including dynamic content; pick source and target languages, install language packs, and follow progress. |
| Reading mode | Extracts the article on the device, with seven font sizes, line spacing, page width, color schemes, pagination, and image zoom; exiting restores the original scroll position. |
| Resource sniffing | Images, video, audio, and files from the current tab and its iframes; Basic / Standard / Deep levels, automatic sniffing can be turned off; small images and icons are collapsed by default. |
| Downloads and export | Regular files, HLS, DASH, separate audio and video tracks, and live streams; encrypted storage, resume, categories, multi-select management, media remuxing, and export progress. |
| Media preview | Images, audio and video, plus PDFs on Android 11+; playback speed, press-and-hold acceleration, brightness on the left and volume on the right, and full landscape display. |
| Private space | Secret-code entry, a separate cookie container, encrypted bookmarks and downloads; locks when you leave the app, and never shows its entry in the normal menu. |
| Custom menu | 1–3 pages of 2×4 slots plus a fixed bottom row; drag or tap to rearrange, up to 20 undo steps, and restore defaults. |
| Browser identity | Mobile, desktop, and custom presets; a global default, a temporary per-tab switch, or remember a site; the page reloads after a switch. |
| Personalization | Classic and glass styles, e-ink mode, full-page two-color rendering on Android 12+, light and dark themes, menu and app icons; six UI languages. |
| App updates | Automatic foreground checks with prompts are on by default and can be turned off; mirrors are speed-tested with fallback, manual and custom mirrors are supported, and the APK is verified before the system installer opens. |

Translation requires downloading a language pack on first use. Whether media can be sniffed, previewed, or exported depends on the site, format, and licensing; DRM content cannot be downloaded or recorded. Changing the browser identity does not change the Gecko engine.

[Appearance, e-ink, and reading mode →](docs/APPEARANCE.md)

## Quick start

### Install and use

1. Download `veil-arm64-v8a.apk` from the [latest release](https://github.com/xurdinge/veil/releases/latest) and install it on an ARM64 device running Android 8.0 or newer.
2. Enter a URL or search term in the address bar. Common tools live in the bottom-right menu; long-press a tool to edit the menu.
3. Under **Settings → Personalization**, change the language and theme. Under **Settings → Downloads**, adjust sniffing, the export location, and whether to ask for a location each time.
4. Later, use **Settings → About → Check for updates** to get new versions. Grant the install permission when the system asks, then return to Veil to finish installing.

On mainland China networks, use the default **Automatically choose fastest** under **Download mirror** on the update page, or choose a direct connection or a custom HTTPS mirror prefix. [Updates and mirrors →](docs/UPDATES.md)

Downloads are first saved to the app's encrypted storage. Exporting uses a preset directory or asks where to save. **Exported files are no longer encrypted.** [Data and clearing rules →](docs/PRIVACY.md)

### Build from source

Prepare **JDK 21**, **Android SDK Platform 37.2**, and **Build Tools 37.0.0**. The bundled Gradle Wrapper downloads dependencies on its first build.

```bash
git clone https://github.com/xurdinge/veil.git
cd veil
```

In Android Studio, point Gradle at JDK 21, configure the SDK, sync the project, and run the **debug** variant. From the command line:

**Windows · PowerShell**

```powershell
$env:JAVA_HOME = 'path\to\your\JDK 21'
$env:ANDROID_HOME = 'path\to\your\Android SDK'
.\gradlew.bat :app:assembleDebug
```

**macOS / Linux**

```bash
export JAVA_HOME="/path/to/your/JDK 21"
export ANDROID_HOME="/path/to/your/Android SDK"
chmod +x gradlew
./gradlew :app:assembleDebug
```

The output is `app/build/outputs/apk/debug/app-debug.apk`, containing ARM64 and x86_64 for the Android emulator. [Environment, checks, and FAQ →](docs/DEVELOPMENT.md)

## Fork and build

1. Click [Fork](https://github.com/xurdinge/veil/fork) and clone your own repository: `git clone https://github.com/<your-username>/veil.git`.
2. Build the debug variant as above and confirm it runs in an emulator.
3. In [`app/build.gradle.kts`](app/build.gradle.kts), change `UPDATE_REPOSITORY` to your own `username/repo` so in-app updates point at your Releases.
4. Set up and safeguard your own signing key before publishing. This fork builds release APKs with the committed keystore and credentials from GitHub Secrets. Future versions must use the same key; an APK signed with a different key cannot overwrite an installed release.
5. Bump the version, run the checks, build the release, then use the publish script to generate the APK, update manifest, and checksum file.

For commands, signing setup, release steps, and a source tour, see the **[Development and fork guide](docs/DEVELOPMENT.md)**.

## Contributing

[Report an issue](https://github.com/xurdinge/veil/issues) · [Open a pull request](https://github.com/xurdinge/veil/pulls) · [Development guide](docs/DEVELOPMENT.md) · [UI adaptation](docs/UI.md) · [Interface and localization rules](AGENTS.md)

New UI features must be adapted to six languages, using the existing controls and visual style. Run `python tools/check_locales.py` and the relevant checks before committing; UI automation runs on an emulator only.

## Acknowledgements

Veil is built on these open-source components, each under its upstream license:

[GeckoView](https://mozilla.github.io/geckoview/) · [uBlock Origin](https://github.com/gorhill/uBlock) · [zxing-cpp](https://github.com/zxing-cpp/zxing-cpp) · [CameraX](https://developer.android.com/media/camera/camerax) · [AndroidX Media3](https://github.com/androidx/media) · [Jetpack Compose](https://developer.android.com/compose) · [Bouncy Castle](https://www.bouncycastle.org/)
