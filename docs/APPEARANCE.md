# Appearance and reading mode

[← Back to README](../README.md) · [Privacy and data](PRIVACY.md) · [UI adaptation](UI.md)

## Entry points and combinations

**Settings → Personalization** sets the theme, interface style, and e-ink mode separately:

| Setting | Options |
| --- | --- |
| Theme | Follow system, Light, Dark |
| Interface style | Classic, Glass |
| E-ink mode | On, Off |

E-ink mode takes priority over style, overriding colors, transparency, and motion. Turning it off restores the previously chosen Classic or Glass style. All styles use the same menu slots, 4dp spacing grid, and touch sizes.

**E-ink mode** appears on page two of the menu by default. Tap it to toggle, with an inverse highlight when on. It can be moved or removed in menu customization. Upgrades only fill empty slots and preserve the existing arrangement; a later manual removal is not re-added.

## E-ink

- Uses black-and-white backgrounds, darker secondary text, heavier glyphs, and card borders; the selected state uses inverse colors.
- Native animation durations are zeroed, the ripple is off, and waiting states show static text. Menus add no translucent scrim, and page loading progress is shown in four steps.
- **High-contrast web pages** and **Reduce web motion** are on by default. High contrast applies grayscale and contrast at the GPU drawing stage, preserving the site's original styles, transparent layers, and click areas without activating the site's forced-colors layout. Reduce motion sets the matching preference and disables smooth scrolling.
- On Android 12+, **Full-page black and white** in **E-ink settings** unifies web pages, images, canvases, cross-origin frames, and the app's own interface into black and white. It is independent of web high contrast and off by default. The system status bar, keyboard, and system pickers are drawn by the system.
- Web high contrast and two-color conversion happen at the GPU drawing stage. They do not change the page DOM or read or save web or camera pixels. When either is on, Gecko uses the texture backend; turning it off restores colors immediately while tabs, forms, and page script state are kept. The current view keeps the texture backend to avoid a black screen when switching back to SurfaceView; the next normal view restores the default backend.
- **E-ink settings** offer normal scrolling, volume keys, or top/bottom edge page turns. Volume keys are on by default and move 90% of a screen per step, keeping a 10% overlap. The preview player and fullscreen web video still use normal volume controls.
- Ghosting refresh can be off or run a black-and-white flash every 5 or 10 page turns. It does not rely on vendor APIs and is not guaranteed to match a device's native full refresh.
- Common e-ink devices see one dismissible prompt; settings are never changed automatically. Unrecognized devices can enable the mode manually.

An emulator can check grayscale, controls, and motion. Refresh delay, ghosting, and vendor refresh policies on a real panel need checking on the device itself.

## Glass

Uses system fonts and the existing Material icons. Glass material, rounded corners, the blue accent, green switches, and the floating bottom bar are enabled only after Glass style is selected.

- The bottom bar floats above the page; it collapses into a domain pill when scrolling down and expands on scroll up or when the pill is tapped.
- Short panels keep side margins; long panels expand edge to edge. Settings, downloads, and private space use large titles and grouped layouts.
- The opacity slider controls the tint of the native interface from 10% to 100%. Home controls and menu icons share the glass material, and a minimum tint above web content keeps text legible against the page.
- On Android 12+, Veil uses a GPU background blur for its own content; older systems use tinted material. Normal pages keep Gecko's SurfaceView by default. Glass never switches the backend: toolbars and panels use tinted glass and do not capture web pixels to build a blur.
- Buttons scale slightly on press and give light haptic feedback; system animation-off and e-ink settings take precedence over motion.

## Reading mode

When the article is ready and worth reading, a reading icon appears in the address bar without waiting for third-party scripts or other resources to finish. You can also drag **Reading mode** from the **Add** area of menu customization into the menu; upgrades never change an existing menu layout on their own.

Once inside, the article, site, title, author, and estimated reading time are shown. Tap **Aa** in the address bar to adjust:

| Layout | Options |
| --- | --- |
| Font size | 15–27, seven steps |
| Line spacing | 1.5, 1.75, 2.0 |
| Page width | max 560, 680, 800 |
| Font | system sans-serif, serif, monospace |
| Alignment | left, justified |
| Colors | follow interface, Light, Beige, Dark, E-ink |
| Images | show, hide |
| Page turning | scroll, paginated; paginated by default in E-ink mode |

When paginated, tap the left or right edge, the Previous/Next buttons, or use the volume keys. Tap an image to view it full screen with pinch zoom and panning. Tap exit or press Back to return to the original page; with an image full screen, Back closes the image first.

Article extraction uses the Mozilla Readability bundled with the current GeckoView. In emulator tests with GeckoView 160, the built-in `about:reader` reported an invalid URL, so Veil lays out the text in a separate shadow DOM over the original page without a second navigation.

The article is filtered through tag and attribute allowlists, and links are limited to HTTP/HTTPS. Images come only from images the page has already loaded, drawn into an in-memory canvas for the visible area; URLs are not re-requested and no recognition or reading cache is created. Exiting restores the original scroll position and scroll style; audio and video pause on entry and are not resumed without your action.

Layout preferences are saved globally, not per site. Private tabs use the same local layout while keeping their own container. To translate a page, translate it first and then enter reading mode.

## Development verification

New resources belong in `appearance.xml` in all six languages. Shared style parameters live in `ui/theme/VeilStyle.kt`; `D` still provides only common dimensions, and pages read the current style through `S`, `T`, and `C`.

JVM tests check Classic parameters, E-ink precedence, and the device prompt policy. The emulator's `AppearanceAndReaderTest` checks article filtering, zero new requests, restoring the original position, page-turn distance, the Glass bottom bar, and that 12 appearance combinations do not replace normal or private tab sessions.

### 1.1.0 verification record (2026-11-29)

- The Classic home screen is pixel-identical to pre-change screenshots in both light and dark themes.
- 38 JVM tests and 14 appearance/reading/language UI tests passed; switching six languages, saving preferences, and retaining normal and private tab sessions all passed.
- Russian, 1.6× system font size, and landscape were checked across Classic/Glass and E-ink combinations. Switching styles preserves orientation, and scrollable selectors still meet the 48dp touch target when expanded.
- Reading covered short Chinese paragraphs, legacy tables and font tags, strict CSP, slow-loading scripts, and forward/back navigation; entering and exiting added no image requests and executed no code from copied content.
- Real-page checks passed for an ITHome mobile article and Nikita Prokopov's personal blog. Wikipedia used Mozilla Readability's official `wikipedia` test sample replayed locally; a legacy Paul Graham blog source page was also replayed locally. A direct Wikipedia connection in this environment did not finish the TLS handshake and the legacy blog's external blocking script did not finish loading, so neither is counted as a live-network pass.
- E-ink page turning was checked with the emulator in grayscale and with system animations off. Ghosting and hardware refresh on a real e-ink panel still need device confirmation.

```bash
python tools/check_locales.py
```

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleDebug :app:assembleDebugAndroidTest
```

After installing on a dedicated emulator, run:

```bash
adb -s emulator-5554 shell am instrument -w -e class app.veil.browser.AppearanceAndReaderTest app.veil.test/app.veil.VeilTestRunner
```

Pass `capture_appearance=true` to save emulator screenshots and `probe_builtin_reader=true` to retest the built-in reader page. Live-network checks take a comma-separated list through `reader_live_urls`; the default tests use local assets and depend on no external site.

The Readability source comes from `moz-src/toolkit/components/reader/readability/Readability.js` inside `assets/omni.ja` of the current GeckoView AAR; the readability detection comes from the upstream `Readability-readerable.js` section of `modules/Readerable.sys.mjs` in the same archive. Both keep their upstream copyright headers, and the Apache-2.0 license ships with the helper extension. Re-check these files and the reading tests when upgrading the engine.
