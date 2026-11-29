# Demo assets

[← Back to README](../../README.md)

These assets are screenshots from the Android 16 (API 36) emulator running the Veil 1.0.1 debug build, captured on 2026-11-28. The app layout was not modified and the screenshot protection on resource previews was not disabled.

| File | Contents |
| --- | --- |
| `veil-mark.svg` | Project logo drawn from the app's existing V shape and veil vector path |
| `home.png` | Dark home screen with four sample bookmarks |
| `sniffer.png` | Resource sniffing of a local gallery, Standard depth, with image thumbnails |
| `downloads.png` | Downloads manager with sample video, image, and document files |
| `menu.png` | First page of the current default menu |
| `customize.png` | Editing screen of the current default menu |
| `personalization.png` | Personalization settings in light theme |
| `menu-demo.gif` | Continuous recording: paging the menu, entering edit mode, dragging to swap, undoing, and going back |

## Sample content and processing

- Bookmarks are sample entries for GitHub, Wikipedia, MDN, and Mozilla; they are not built-in recommendations or partnerships.
- The gallery loads over the emulator's loopback address. Landscapes are generated from shapes and gradients, the video is made from the same image, and the document is a short demo text. No browsing content or downloaded files were used.
- PNGs keep the full screen and are scaled proportionally to 540×1200. The GIF was converted from an Android `screenrecord` capture to 360×800 at 10 fps, with trailing idle time trimmed and the color palette compressed.
- The screenshots show the interface in Simplified Chinese; the app also provides five other UI languages.

## Updating these assets

Install the current debug build on a dedicated emulator and reproduce the screens with local sample resources. Allow screenshots of normal UI in the app settings, capture with `adb -s <emulator-serial> exec-out screencap -p`, record actions with `screenrecord`, then scale the assets down proportionally. Keep the original screenshot protection on the player and resource previews.

Keep the file names so README links stay valid. After an update, check small text, light and dark display, and the continuity of the GIF; never include personal pages, accounts, private space, notifications, or local paths in the assets.
