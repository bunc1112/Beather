# Radio HR+ 2.0

Internet radio for car head units and phones, rebuilt from the original `hr.auto.radio` 1.6 APK.
It runs on **Android 4.1 and newer**, so it works on old Chinese car radios as well as current phones.

## Download
Every push to `radiohr/` (and every Monday) runs **Build Radio HR+ APK** in GitHub Actions. The run:
1. tests every bundled stream link and repairs or removes dead ones (`tools/check_links.py`, report in `LINK_REPORT.md`),
2. builds the APK,
3. publishes it as a release named `radiohr-v2.0.N` with `RadioHR.apk` attached.

The new APK is signed with a different key than the old 1.6 APK, so **uninstall the old Radio HR+ first**.
After that, the app updates itself from GitHub (Settings → About).

## What was fixed
| Problem in 1.6 | Fix |
|---|---|
| HTTPS streams fail on old Android ("SSL certifikat (stari Android)") | Bundled modern root certificates (Let's Encrypt, DigiCert G2, Google, Sectigo…), TLS 1.2 forced on Android 4.x |
| Every HTTPS stream fails when the head unit's clock is wrong (no RTC battery) | Certificates are checked against the app's build date when the clock is clearly wrong |
| Shoutcast servers (`ICY 200 OK`) reported as dead | Own HTTP client accepts ICY replies |
| `http → https` redirects not followed by the player | Built-in local stream relay (127.0.0.1) follows redirects and serves plain HTTP to the player |
| Dead links in the bundled lists | CI re-tests every link and replaces dead ones with working backups or fresh radio-browser.info links |
| Gives up after 5 retries in tunnels | Waits for the network and reconnects ("Never give up") |

## New features
- **Equalizer**: the device's bands, built-in presets (Car, Bass, Vocal, Rock, …) and device presets, bass boost, surround, loudness, left/right balance, radio volume
- **Song title** from the stream: on screen, in the notification and on the car display over Bluetooth. Croatian Windows-1250 titles are decoded
- **Navigation voice**: lower the volume, pause, or ignore. Resumes after phone calls
- **Start with the car**: plays the last station after power-on, with an optional delay and option to open the app
- **Steering-wheel and Bluetooth buttons**, plus a home-screen widget
- **Sleep timer** with fade-out
- **Internet search** across all of radio-browser.info, **My stations** (add any link), add your own backup link to any station, **test all links** of a station, hide stations, reorder favourites
- More countries (AT, DE, IT, MK, CH, SK, CZ, PL, GB, FR, ES, NL, US), chosen in Settings
- Themes (dark, black/OLED, light), 7 accent colours, tile and text size, keep screen on, full screen
- Croatian and English, either following the device or set in the app
- Backup and restore of settings and favourites, plus an in-app updater

## Build locally
Open `radiohr/` in Android Studio, or run `./gradlew assembleRelease` inside `radiohr/`.
