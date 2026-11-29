# Interface and localization

- When you add or change user-visible text, hints, notifications, or accessibility labels, update all six language catalogs under `app/src/main/res`: `values` (English), `values-b+zh+Hans`, `values-b+zh+Hant`, `values-ja`, `values-ru`, and `values-ko`.
- Use semantic resource names and `tr(R.string.…, args)`; sentences with variables need a complete resource with positional placeholders. Use `plurals` where counts need grammatical variations.
- Read enum and preset display names in the current language. When caching display names, include the language in the cache key; leave user input, URLs, file names, browser identity strings, and protocol numbers unchanged.
- Follow the existing visual style and check long text, large fonts, light and dark themes, and landscape. Menus and edit pages share dimensions, and controls keep 48dp touch targets.
- Run `python tools/check_locales.py` and the relevant Gradle checks before committing; verify switching among all six languages, saved preferences, and retained tab sessions.
- Run UI automation on an emulator. Use a real device only for upgrade installs and read-only checks.
