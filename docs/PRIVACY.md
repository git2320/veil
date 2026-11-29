# Privacy and data

[← Back to README](../README.md)

Veil reduces the data the app collects on its own and offers session isolation and local encryption. Visiting websites still exposes your IP address, request contents, and the device characteristics a site can read; these designs do not make Veil an anonymity network.

## Browsing and clearing

| Data | How it is handled |
| --- | --- |
| Browsing history, old tabs | No history storage is implemented, and the previous tab session is not restored. |
| Normal bookmarks | Added by you and stored on the device. |
| Cookies | Saved by default to keep you signed in; with **Save cookies** off, private sessions are used. Private space uses a separate container. |
| Cache, HTTP login credentials, site permissions | Cleared on every launch; the disk web cache is disabled. |
| Site localStorage | One-tap clear does not erase every site's localStorage, so uBlock Origin's storage is kept. Do not treat one-tap clear as wiping all site storage. |
| Browser identity site rules | Saved only when you explicitly choose **Remember this site**; removed by one-tap clear. Private space does not read or write this list. |
| Menu, language, appearance, and icon | App settings; one-tap clear does not reset them. |
| System cloud backup | App backup is disabled and the app directory is excluded through data extraction rules. |

With **Clear search engine cookies** enabled, search engine cookies and site storage are cleared on launch and exit. Yandex `my`, `yp`, and `yandex_gid` are kept as search settings; the same exception applies when **Save cookies** is off and during one-tap clear. Search settings from a private session are written back to local storage, and private space does not share them.

**Auto-clear** closes tabs and discards unfinished downloads when you leave the app, keeping completed files. **One-tap clear** also destroys download keys and downloaded files; files already exported to system folders must be deleted by you.

## What connects to the network

| Scenario | What it contacts and sends |
| --- | --- |
| Opening pages, searching, playing or downloading media | The sites you visit, search engines, and third-party services the page depends on. |
| Filter rule updates | uBlock Origin's rule sources. |
| Certificate and safety data | Mozilla's CRLite revocation list; with Safe Browsing enabled, the corresponding safety list update service. |
| Encrypted DNS | The selected DoH provider when enabled; opportunistic mode may fall back to system DNS. |
| Web translation | On active use, Mozilla's language list and the needed language packs; translation itself runs on the device. |
| Checking, speed-testing, and downloading app updates | A version check runs at most once a day in the foreground by default and can be turned off on the update page; manual checks are also available. Contacts GitHub Releases and, when needed, the selected mirror for the manifest. Automatic mode speed-tests by reading up to 64 KiB from the start of the installer; manual mode uses only the chosen route. No web cookies or GitHub login credentials are used. |

Gecko telemetry, health report uploads, push, network probing, web prefetching, and OCSP requests are disabled. Debug builds can check through `VeilEngine` in logcat that the engine accepted these settings. Re-verify after changes to the engine or upstream services.

## Scanning and gallery

- CameraX for the preview and zxing-cpp for on-device recognition; no recognition service, no model downloads, and no scan history stored.
- Camera permission is requested on first use only; you can still pick an image if denied. Devices without a camera can install the app.
- Uses the system photo picker, falling back to the system document picker on older versions. Only the selected image is read, and no storage permission is requested.
- Gallery images are decoded in memory, never copied into the app directory, and leave no recognition cache. It first tries a downscaled image, then as needed the full-resolution image, local crops, rotation, inversion, and denoising, within pixel and memory limits.
- Web images are read through the Gecko session of the document that contains them, using its cookies and container, including iframes; the read uses `no-store` and a 24 MiB image limit.
- Scanned links are shown first. HTTP/HTTPS links can open in a new tab; internationalized domains are shown as punycode with a warning. `intent:`, `javascript:`, `data:`, and `file:` links are copied as text only.
- The camera is unbound when paused. Screenshot permission on the scanner and result page follows the app setting; results always use the normal or private container they started in.

## Sniffing, downloads, and export

Sniffing collects resources from the current tab using that session's request information. Depth levels are Basic, Standard, and Deep; with **Sniff by default** off, sniffing for the current page starts only when you tap the menu action. Deep mode also extracts playlists from decoded plaintext already on the page and sends no extra probe requests.

Downloads go into the app's encrypted storage, with normal and private downloads kept separate. Files are encrypted in authenticated 64 KiB chunks, and file keys and indexes are protected by Android Keystore; the private download index lives inside private space. Background download notifications do not show file names or sources.

Both normal and private downloads are stored encrypted first. Export uses a preset directory, or you can ask for a location every time. **Exported files are plain files** and are no longer protected by the app's encryption; automatic or one-tap clear will not reclaim copies you already exported.

Media preview and remuxing leave no plaintext temp files on disk. Image, audio, video, and supported PDF previews always block screenshots. MSE recording saves only the part actually loaded and stops in the background; DRM content cannot be recorded.

## Private space

1. Tap the version seven times in a row under **Settings → About** to set a secret code; leave the current code empty when setting it for the first time.
2. Enter the code in the address bar and go to enter private space. The code is checked locally first and is not sent as a search once it passes.
3. Private tabs use a separate cookie container. Leaving Veil locks the space, closes those tabs, and clears their session data.

Data is encrypted with AES-256-GCM. The data key is wrapped by a key derived from your code and an Android Keystore key; the code derivation uses Argon2id (64 MiB, 2 iterations). Key protection depends on the device and its Android Keystore implementation, and hardware-level protection is not guaranteed everywhere.

**If the code is wrong, what you typed may be sent to a search engine as an ordinary search term.** Choose a code that cannot be confused with an everyday URL or search. There is no cloud recovery for the code or keys; uninstalling or losing a key can make encrypted files unrecoverable.

## System permissions and interface protection

- Website permissions are asked for each time and never remembered; unsupported web permissions such as notifications and persistent storage are denied.
- App input fields are flagged so the keyboard does not learn from them; web input fields are flagged by Gecko in private mode. Third-party keyboards may not honor the flag.
- On Android 13 and newer, recent-task screenshots are disabled, the system privacy placeholder follows the current theme, and the in-app background cover follows the current interface style. **Block screenshots** controls normal UI and the scanner; resource previews are always protected.
- On Android 13 and newer, copied content is marked sensitive so the system clipboard preview does not show it.
- A custom icon stores only the cropped and scaled 512×512 image, not the original; creating a home-screen shortcut requires your confirmation.

## Reading mode and appearance

Article extraction and filtering run locally in the current web process; the article text is not passed to native UI or external services, and no reading cache is saved. Images are drawn from content the original page has already loaded into an in-memory canvas, with no new requests. Closing the reading layer restores the original page; the site's own background scripts and network activity remain the site's behavior.

Only global layout and appearance preferences are saved, not per-site reading rules or reading history. The e-ink device prompt only checks local manufacturer and model information; the glass material's background layer is processed on the GPU and no screenshot file is saved.

Web high contrast applies grayscale and contrast on the local GPU; full-page two-color rendering processes the page, images, and app UI at the final drawing stage. Neither modifies page content, reads pixels into the CPU, or generates an image cache. Screenshot protection on native resource previews remains in effect.

## App updates

**Settings → About → Check for updates** offers an automatic check switch that is on by default. When on, it checks for a version at most once every 24 hours in the foreground and cancels an unfinished automatic check when the app goes to the background; when off, only your explicit actions use the network. Automatic checks neither speed-test nor download, and only show a prompt when a new version is found. The automatic route can speed-test and connect to configured community or custom mirrors, and can read the release manifest from a mirror if the direct connection fails. Update requests are separate from web sessions and carry no web cookies or GitHub login credentials. See [Updates and mirrors](UPDATES.md).

APKs are staged in the cached `updates` directory. Before installation, the app checks file size, SHA-256, package name, version, minimum system version, and the current app's signature. Damaged files, different signatures, and downgrades are rejected, and the system installer has the final say.
