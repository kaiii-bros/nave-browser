# Nave Browser

"Browse beyond limits." An Android browser: Kotlin + Android WebView, with an HTML/CSS/JS interface.
Package `com.nave.browser`, minSdk 26 (Android 8), target SDK 36 (Android 16).

## Status

**The APK has not been built or run on a device yet.** What was checked:

| Check | Result |
|---|---|
| Core logic tests (`test.sh`): addresses, search engines, block lists, storage, import | 49 pass |
| Interface in headless Chromium with a fake native side | pass |
| Kotlin type-check against the API 23 library with hand-written `androidx.webkit` stand-ins | clean after working around APIs newer than 23 |
| Gradle build, real device behaviour | **not done** |

The first GitHub Actions run is the first real build. Expect to fix something there.

## Build on GitHub (works from a phone)

1. Create a GitHub repository and push this folder. In Termux, inside the folder:
   ```
   pkg install git
   git init && git add . && git commit -m "Nave Browser"
   git branch -M main
   git remote add origin https://github.com/USER/nave-browser.git
   git push -u origin main
   ```
   (GitHub asks for a personal access token as the password.)
2. Open the repository's **Actions** tab, wait for "Build Nave", then download `nave-debug-apk`.
3. Unzip it and install `app-debug.apk`.

## Build on a computer

Needs JDK 17+ and the Android SDK (Android Studio includes both).

```
./gradlew assembleDebug     # app/build/outputs/apk/debug/
./gradlew assembleRelease   # app/build/outputs/apk/release/
./gradlew bundleRelease     # app/build/outputs/bundle/release/  (AAB for Play)
```

## Release signing

Create a key once, keep it and its password safe, and never commit it:

```
keytool -genkeypair -v -keystore nave.jks -alias nave -keyalg RSA -keysize 2048 -validity 10000
```

Set `NAVE_KEYSTORE` (full path), `NAVE_STORE_PASSWORD`, `NAVE_KEY_ALIAS`, `NAVE_KEY_PASSWORD` before the release
command. Without them the release output is unsigned. For GitHub Actions, add the last three as repository secrets
plus `NAVE_KEYSTORE_BASE64` (output of `base64 -w0 nave.jks`).

## Structure

```
app/src/main/java/com/nave/browser/
  MainActivity.kt      window, fullscreen, file picker, backup
  browser/             tabs, page events, downloads
  bridge/NaveBridge.kt the only UI <-> native channel
  privacy/             private profile, content blocking
  storage/Store.kt     JSON files, atomic writes
  utils/               address parsing, site permissions
app/src/main/assets/nave/   interface
```

## Security

- Websites get no JavaScript bridge. The bridge is a web message listener on the UI WebView, limited to the
  local asset origin.
- Certificate errors are always rejected. No mixed content. No `file:` access.
- Imported backups are validated: only http(s) links, safe search templates and known settings.
- Plain `http` sites are allowed (a browser needs that) and marked "not secure".

## Known limits

- **Private tabs** use a separate WebView profile. They need a recent Android System WebView and are disabled
  without it. They do not make you anonymous; downloaded files stay on the device.
- **Downloads** of `blob:` and `data:` links are not supported (Android's DownloadManager cannot fetch them).
- **Blocking** is by domain only, not full ad-block syntax, and does not cover service worker requests.
- **Suggestions** come from your bookmarks and history only; typing is never sent to a server.
- **File upload** opens the system file picker; there is no direct "take photo" shortcut.
- **Backups** are Nave's own JSON format, not browser HTML bookmark files.
- Pop-up sites that write into a blank window without navigating may show an empty tab.

## Device test checklist

- [ ] Open google.com and another HTTPS site; back, forward, reload, stop
- [ ] Search with a default engine; add, edit, delete, restore and use a custom engine
- [ ] Open, switch, close and reopen tabs; open more than five and go back to the first
- [ ] Add, edit, search and delete bookmarks; browse, search and clear history
- [ ] Download a file, open it from Library, download it twice (duplicate name)
- [ ] Private tab: log in somewhere, close it, open a new one (should be logged out); check history
- [ ] Dark, light, system theme; accent colour; keyboard does not cover inputs
- [ ] Upload a file on a website; try camera/microphone and location (allow and block)
- [ ] Type `javascript:alert(1)` (should search); turn on airplane mode; visit https://expired.badssl.com,
      also by tapping a link on https://badssl.com, then press back
- [ ] Fullscreen video, find in page, desktop mode, share, copy link, open in another app
- [ ] Pull to refresh; rotate the screen; switch apps and return; force stop and reopen (tabs restore)
- [ ] Export backup, reset, import backup
