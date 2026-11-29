# Updates and mirrors

[← Back to README](../README.md) · [Privacy and data](PRIVACY.md)

Get new versions from **Settings → About → Check for updates**. The update page defaults to **Automatically choose fastest** under **Download mirror**.

**Automatically check for updates** is on by default and can be turned off on the update page. Checks are delayed after the app enters the foreground and run at most once every 24 hours; a failed check is silent, and you can retry manually at any time. Moving to the background cancels an unfinished automatic check, which can run again when you return. When a new version is found, a prompt appears; choosing **View update** opens the update page, while downloading and installing still require your action. The prompt is held back while the scanner, player, private space, or another action panel is open.

- Automatic mode reads the beginning of the installer from each source in parallel and picks the one with the best measured speed. If a download fails or the hash does not match, it restarts from another source instead of mixing partial files.
- Built-in sources are GitHub direct, `gh-proxy.com`, and `ghfast.top`. Unavailable sources show their status and can be retested. Mirror availability and speed change with your network, and speed results are kept only in memory.
- After you choose direct or a specific mirror manually, downloads use only that route.
- For a custom mirror, enter an HTTPS prefix such as `https://mirror.example/`. The app appends the original GitHub download URL to that prefix. Leaving it empty removes the custom entry after you confirm.
- Version information comes from the GitHub API first; if the API is unreachable, it is read from the `update.json` release asset according to the selected mode. No web or private-space session data is sent to mirrors.

Speed tests verify the response range and ZIP file header so error pages cannot be treated as working sources. A full download also checks length and SHA-256, and installation rechecks the package name, version, minimum system version, and a signature matching the installed app. Mirrors cannot bypass these checks.

A CDN that works for repository files does not necessarily serve Releases installers, so not every address visible in screenshots was added to the list. Built-in sources are verified against real asset requests, and user-configured prefixes get the same HTTPS and redirect checks.

With automatic checks enabled, foreground version checks also make an update request; when disabled, only manual checks, speed tests, and downloads remain. Automatic checks fetch only the version manifest and never run speed tests or download the installer on their own.
