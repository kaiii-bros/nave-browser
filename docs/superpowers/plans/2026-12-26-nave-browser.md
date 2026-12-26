# Nave Browser Implementation Plan

**Goal:** Real Android browser (package com.nave.browser) with an HTML/CSS/JS interface and Kotlin + WebView engine.

**Architecture:** One trusted UI WebView (assets via WebViewAssetLoader) plus one WebView per tab, drawn over the
content area of the UI. UI and native talk only through `addWebMessageListener`, locked to the asset origin.
Native owns all state; the UI renders it.

**Tech:** Kotlin, AGP 9.4.0, Gradle 9.6.0, SDK 36, minSdk 26, androidx.webkit 1.18.0 (only dependency).
Storage: JSON files written atomically (no Room: small data, no queries that need it).

## Tasks
1. Core: UrlUtils, filter-list parsing, Store. Test: `./test.sh`.
2. Native: tabs, navigation, downloads, incognito (multi-profile), permissions, bridge.
3. Interface: home, browser, tabs, library, settings; dark/light/accent tokens.
4. CI: GitHub Actions runs tests and builds debug APK; release APK/AAB signed from env variables.

## Review focus
- Hostile address input (`javascript:`, `file:`) is searched, never opened.
- Hostile imported backup cannot inject bad URLs, engines or CSS.
- Corrupt storage file does not crash the app and is kept aside.
- Incognito leaves nothing in history, closed tabs or saved tabs.
- Websites can never reach the native bridge.
