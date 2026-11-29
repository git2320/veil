# UI adaptation

[← Back to README](../README.md) · [Appearance and reading mode](APPEARANCE.md)

The interface uses one set of appearance parameters; Classic, Glass, and E-ink colors and materials are resolved in shared components. E-ink takes priority over Glass and turns off transparent materials and motion.

## Pages and components

| Scope | Unified handling |
| --- | --- |
| Home screen, bottom bar, address editing | Background, input fields, bookmark tiles, quick-search chips, icon buttons |
| Menu and menu editor | Same-size slots, glass backing, grouped cards, drag preview, centered panel handle |
| Downloads and sniffer | Category chips, download cards, thumbnail backing, progress, depth slider, recording switch, multi-select, quality picker, export button |
| Settings and every subpage | Groups, preset selection, switches, sliders, language pack actions, icon choices, update state |
| Browser identity, translation, and reading layout | Panel material, selected state, input fields, action buttons, font-size and opacity sliders |
| Private space and code setup | Search field, bookmarks, cards, prompts, and actions; the entry stays hidden |
| Web prompts | Messages, inputs, authentication, permissions, choices, long-press menu, date and time pickers |
| Scanner, gallery recognition, and results | Dark preview controls, selected state, result panel; screenshot permission still follows the setting |
| Image, video, audio, and PDF preview | Dark content area retained, shared control panel, playback speed, volume, brightness, and progress colors; previews always block screenshots |
| Reading layer | Article keeps paper-like colors suited to reading; page-turn and image controls follow Glass or E-ink mode |

Web pages, the system photo picker, keyboards, and the system installer are drawn by their own providers. The app never captures camera, video, or Gecko web pixels for the glass effect.

## Development API

- `Modifier.styleSurface`: material for existing rows, columns, and tiles; the caller keeps layout, touch targets, and scroll behavior. `GlassSurface` uses the same implementation.
- `VeilSwitch`, `VeilSlider`, `VeilCheckbox`, `VeilRadioButton`: unified actions and accessibility semantics, keeping 48dp touch targets.
- `VeilButton`, `VeilOutlinedButton`, `VeilTextButton`: unified shape, press feedback, and disabled state; primary actions use the accent color.
- `VeilAlertDialog`, `VeilSheet`: unified dialogs and panels; calendar and clock use wide layouts to preserve the selection area.
- `Modifier.mediaSurface`: dark preview and playback controls, without applying light-theme text and backgrounds.

Cards no longer need another solid background and outer border stacked on them. Nested icons, thumbnails, and text actions keep a boundary only when it actually distinguishes them.

## Verification

`UiStyleCoverageTest` uses local assets in an emulator to walk through settings subpages and the main panels, checking that sessions and preferences are retained, and exercising shared controls for taps, selection, progress setting, and touch size. Date/time cases check initial values and return formats. Existing language, reading, menu, and player tests continue to cover their interactions.

Pass `capture_all_ui=true` to save UI inspection screenshots in the emulator's app-specific directory. Private space uses test data only, and screenshot protection on resource previews is never disabled by the tests.

### 1.1.2 verification (2026-11-29)

- 498 resources across six languages, 38 JVM tests, a Release build, and lint all passed.
- Shared-control and per-page tests cover Classic, Glass, and E-ink in both light and dark themes, verifying 48dp touch targets, slider edge dragging, accessibility actions, saved preferences, and retained tab sessions.
- 31 language, reading, menu editing, and player regressions passed with no failures; live-network reading cases were disabled and retested with local assets.
- Settings, controls, and date/time dialogs were checked at Russian language, 1.6× font size, and in landscape; actions avoid the keyboard and return values keep their original protocol format.
- This round installed and verified on an emulator only, not on a physical phone.

### 1.1.3 verification (2026-11-29)

- 509 resources across six languages, 40 JVM tests, a Release build, and lint all passed.
- 32 UI and update acceptance cases passed, covering the home search entry, full-page black-and-white pixel checks, switching among six languages, retained preferences and tab sessions, and update transfer, source selection, cancellation, and signature checks.
- Mirror settings also passed at 1.6× font size, in landscape, and across six languages; the system font size was restored afterwards.
- A live-network test with GitHub direct blocked passed: a full ~96 MB release archive was downloaded from a community mirror, with length and SHA-256 matching.
- With full-page two-color enabled, 9 player regressions passed, covering landscape ratio, seek bar, playback speed, volume, brightness, auto-hide, downloads, and protected previews; the size check excludes the background Gecko texture view.
- This round installed and verified on an emulator only, not on a physical phone.

### 1.1.4 verification (2026-11-29)

- 509 resources across six languages, 40 JVM tests, a Release build, and lint all passed.
- 30 UI regressions passed, covering the e-ink menu switch, menu migration and no re-add after removal, visibility of disabled icons in two-color mode, search and actual taps, and language switching with session retention.
- Web high contrast no longer activates a site's forced-colors layout; local pages verified style retention, canvas grayscale, color restoration, and touch actions. The two-color check waits for the texture backend to be ready before auditing final pixels, to avoid reading a stale frame while the build is busy.
- Bing live search passed as a separate opt-in network case; results rendered correctly in grayscale and the menu stayed usable.
- App icon previews were checked against real screenshots in Glass light/dark and E-ink, with consistent shapes, no duplicate outer ring or full selected background, and a thin border plus small check mark instead. All UI automation ran on an emulator and was not installed on a phone.

### 1.1.5 verification (2026-11-29)

- 513 resources across six languages, 40 JVM tests, a Release build, and lint all passed.
- 49 UI, update, and player regressions passed with no failures, covering theme switching, recent-task background color, the empty search bar and its accessibility tap, retained tab sessions, update transfer, and installation checks; live-network reading cases were disabled.
- Automatic checks were verified for the default-on state, the 24-hour limit, cancellation on background, manual checking after turning it off, no error prompt on failure, and prompts that never download the installer by themselves.
- Dialogs and switches in all six languages were walked through Classic, Glass, and E-ink, and retested at 1.6× font size and in landscape; emulator font size and orientation were restored.
- The test runner temporarily disables real automatic checks and restores the original preference afterwards. All UI automation ran on an emulator and was not installed on a phone.
