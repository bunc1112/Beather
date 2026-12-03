# Radio HR+ for Windows

Desktop version of the Radio HR+ Android app (Electron). Uses the same verified station lists
(`../radiohr/app/src/main/assets`), so every weekly link check updates both apps.

- Tabs for favourites, Croatia, Slovenia, BiH, Serbia, Montenegro, Hungary; search across all.
- Built-in stream relay (`src/relay.js`): Shoutcast "ICY" replies, redirects, playlists and song titles.
- Backup links, automatic reconnect, sleep timer, always-on-top, dark / black / light theme.
- Keyboard media keys and the Windows media overlay work.

Build: push to GitHub; `.github/workflows/radiohr-windows.yml` makes `RadioHR.exe` (portable) and
`RadioHR-Setup.exe` (installer) and publishes them as a `radiohr-win-v1.0.N` release.

Locally: `npm install`, then `npm start`. Tests: `npm test`.
