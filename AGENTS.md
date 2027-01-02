# AGENTS.md

This file provides guidance for coding agents and contributors working on the `v4` branch of V2er Android.

## Build and Verification Commands

Requirements: **JDK 17**, Android SDK **36**, build-tools **36.0.0**. On Windows PowerShell, use `.\gradlew.bat`.

```bash
# Build debug APK
./gradlew assembleDebug

# Run all unit tests across JVM and Android modules
./gradlew testAllUnit

# Run Android Lint across all modules (abortOnError = true)
./gradlew lint

# Verify Release R8 shrinking without signing secrets
./gradlew :app:minifyReleaseWithR8

# Build signed release APK (requires external keystore env vars or local.properties)
./gradlew assembleRelease -PrequireReleaseSigning=true
```

### Device Testing
```bash
adb devices
./gradlew installDebug
```

When a physical Android device is connected through `adb devices`, prefer installing and smoke-testing after UI, navigation, or WebView changes.

## Architecture Overview (`v4`)

V2er `v4` is a **100% Kotlin + Jetpack Compose + Material 3 + Hilt (KSP)** multi-site forum client supporting **V2EX** and **Linux.do (Discourse)** under a single reading shell (`applicationId = "me.ghui.v2er.v4"`, `minSdk = 34`, `targetSdk = 36`, `compileSdk = 36`).

### Module Topology (13 Modules + `build-logic`)

- `:app` — Single-Activity Compose host, Type-Safe Navigation (`V4Route`), cross-site deep-link routing, Coil 3 setup.
- `:core:forum-api` *(pure JVM)* — Protocol-agnostic contracts (`ForumSite`, `SiteId`, `SiteCapabilities`, `PageCursor`, `ContentBlock`, `ForumError`, `SiteDataHooks`, `BoundedMapCache`).
- `:core:model` *(pure JVM)* — Shared settings/network models (`AppSettings`, `NetworkExitConfig`, `suspendRunCatching`) and legacy V2EX parser DTOs.
- `:core:content` — Single-pass Jsoup HTML → `ContentBlock` parser and pure Compose native renderer (no topic WebView).
- `:core:network` — Per-site isolated `OkHttpClient` / `SiteCookieStore` (AndroidKeyStore AES-256-GCM fail-closed persistence), `SiteSessionGeneration`, `SiteTrafficGate`, `ChallengeBridge`, `ImageNetworkGuard` (SSRF & image cookie guard), V2EX HTML parsers & SoV2EX client.
- `:core:data` — Per-site DataStore preferences (with `ReplaceFileCorruptionHandler`), `SiteSessionCoordinator`, SWR memory + `v4_snapshots_v3` disk snapshot cache, `SiteNetworkConfigSnapshotProvider`.
- `:core:ui` — Material 3 theme (Dynamic Color + scheduled/manual Dark Mode), shared state views, `V2erIcons` (curated vector icons without `material-icons-extended`), external link opener.
- `:engine:discourse` — Reusable Discourse JSON API engine (`DiscourseHttpClient`, `DiscourseForumSite`, `DiscourseLinkResolver`).
- `:site:linuxdo` — Linux.do site configuration & Hilt module backed by `:engine:discourse`.
- `:site:v2ex` — V2EX site adapter backed by HTML scraping + optional API v2 token & isolated SoV2EX search.
- `:feature:forum` — Unified feed, topic, boards, bookmarks, notifications, search, member profile, and `SiteWebAuthScreen` (login & Cloudflare challenge bridge).
- `:feature:gallery` — Zoomable image lightbox with streaming MediaStore save & FileProvider share.
- `:feature:settings` — Global/per-site network settings (HTTP/SOCKS5 proxy, DoH, HTTPS mirror, API token), theme/dark-mode settings, FAQ, and hardened `WapBrowserScreen`.

### Hard Architecture Guardrails (Enforced by `ArchitectureBoundaryTest`)

1. `:core:forum-api` MUST remain pure JVM — never add Android SDK, OkHttp, Jsoup, or Compose dependencies.
2. `:feature:*` MUST NOT depend on `:site:*` or `:engine:*`, and `:feature:gallery` / `:feature:settings` MUST NOT depend directly on `:core:network`.
3. `:site:*` MUST NOT depend on `:core:data` or other `:site:*` modules (use `SiteDataHooks` from `:core:forum-api`).
4. Screen Composables (`*Screen.kt`) MUST NOT import `SiteCookieStore` directly.
5. Never use `kotlin.runCatching` around `suspend` calls — always use `suspendRunCatching` so `CancellationException` propagates cleanly.
6. Never reintroduce `material-icons-extended`; add needed vectors to `:core:ui` (`V2erIcons`).

## Version Management & Release Signing

- App version (`versionCode` and `versionName`) lives in `app/build.gradle.kts`.
- SDK versions (`MIN_SDK = 34`, `COMPILE_SDK = 36`, `TARGET_SDK = 36`) live in `build-logic/convention/src/main/kotlin/me/ghui/v2er/v3/buildlogic/ProjectExtensions.kt`.
- **Signing**: `v4` uses an external, gitignored keystore (`app/keystore-v4.jks`) supplied via environment variables (`KEYSTORE_PATH`, `KEYSTORE_STORE_PASSWORD`, `KEYSTORE_KEY_ALIAS`, `KEYSTORE_KEY_PASSWORD`), `local.properties`, or GitHub Actions Secrets (`KEYSTORE_V4_BASE64`, etc.). **Never commit any `.jks`/`.keystore` file or credentials to `v4`.** See `docs/SIGNING.md`.

## CI/CD Workflows

- `.github/workflows/ci.yml` — Triggered on PRs to `main`, `v3`, `v4` and manual dispatch; runs `testAllUnit`, `lint` (with `abortOnError = true`), `assembleDebug`, and `:app:minifyReleaseWithR8`.
- `.github/workflows/release.yml` — Triggered on `v*` tags or manual dispatch; validates tag matches `app/build.gradle.kts` `versionName`, runs `testAllUnit` + `lintRelease`, builds signed release APK with `-PrequireReleaseSigning=true`, and publishes GitHub Release.
- `.github/dependabot.yml` — Quarterly grouped dependency checks (`kotlin-ksp`, `kotlinx`, `compose`, `androidx`, `networking-parsing`, `coil`, `hilt`, `testing`).

## Third-Party Services & Privacy

No analytics or crash reporting SDK (Sentry/Flurry/Bugly) is included. All cookies and API tokens are stored locally using Android Keystore AES-256-GCM encryption (`allowBackup = false`). See `docs/PRIVACY_POLICY.md`.

## License

Licensed under GPL-3.0 (`LICENSE`).
