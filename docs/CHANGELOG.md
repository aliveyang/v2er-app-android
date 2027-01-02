# Changelog

All notable changes to V2er Android app will be documented in this file.

## v4.0.2 (Build 402)
1. Security: Externalized v4 release signing (`app/keystore-v4.jks` gitignored, wired CI secrets, untracked legacy `app/keystore.jks`), added SSRF / privileged-port / octal-IPv4 / private proxy-host & image cookie path/origin guard (`ImageNetworkGuard`), blocked cross-origin 307/308 POST redirects, hardened WebView URL/SSL (main-frame aware)/iframe/external-intent boundaries, and added DataStore corruption handlers.
2. Reliability: Fixed logout/re-login race in `SiteSessionCoordinator`, `SiteCookieStore` delayed-hydration persistence & lock-scoped hydration checks, `MultiSiteDiskSnapshotCache` write-generation concurrency guard, Discourse cancellable HTTP execution / CSRF generation / path-traversal / deleted-chunk pagination / stale bookmark username / category cache isolation, V2EX reply dedupe hash / write-isolated `once` invalidation / tail-page pagination / locked-topic `once` extraction / user profile parsing, nested `<blockquote>` preservation, safe large-code clipboard copy, gallery share temp-file cleanup, and WebAuth configuration-change challenge preservation.
3. Architecture, UX & Build: Decoupled `:site:linuxdo` from `:core:data` via `SiteDataHooks` and `:feature:settings` from `:core:network`, replaced `material-icons-extended` with curated `V2erIcons`, narrowed `compose_compiler_config.conf`, disabled accidental avatar click-to-profile on the home feed list, added stable `@SerialName` on `PageCursor` with `v4_snapshots_v3` cache upgrade, enabled Lint `abortOnError = true`, added `testAllUnit` + R8 release shrink checks in CI, and synchronized `AGENTS.md` and `PRIVACY_POLICY.md`.

## v4.0.1 (Build 401)
1. Auth & Session: Fixed V2EX mobile login account detection, cookie sync, and auth completion flow; removed deprecated Discourse User-Api-Key browser auth flow.
2. Discourse Hardening: Hardened CSRF refresh singleflight, Cloudflare challenge circuit breaker, and cookie flush consistency.
3. WebView Fix: Fixed `WapBrowserScreen` layout clipping with `MATCH_PARENT` sizing and overlay progress bar.

## v4.0.0 (Build 400)
1. Architecture: Multi-site forum framework (`me.ghui.v2er.v4`, `minSdk = 34`, `targetSdk = 36`) supporting both **V2EX** and **Linux.do (Discourse)** under a protocol-agnostic `:core:forum-api` contract, `:engine:discourse` reusable engine, and independent `:site:*` adapters.
2. Native Content Rendering: Replaced topic WebView with pure Compose `ContentBlock` rendering (`:core:content`) featuring single-pass HTML parsing, code copy, collapsible blocks, link cards, tables with bounded rows/columns, and safe URL filtering.
3. Multi-Site Isolation & Security: Per-site isolated encrypted cookie persistence (fail-closed Keystore guard with retry), dual-generation session/clearance anti-resurrection, per-site proxy/DoH/mirror overrides, WebView challenge bridge, Discourse User API Key browser authorization, and hardened deep-link/browser scheme validation.
4. Performance & UX: Multi-site SWR memory + disk snapshot caching, traffic gating and in-flight deduplication, high screen-ratio reading typography, zero-recomposition collapsing home header, and preserved scroll positions across bottom tabs, channels, and sites.
5. Hardening & Fixes: Fixed V2EX path-segment validation, `once` write serialization and verification, SoV2ex numeric JSON decoding and error isolation, Discourse OTP/CSRF/timezone/member-summary edge cases, and global vs per-site network settings isolation.

## v3.0.1 (Build 301)
1. Fix: Render small emoji images in topics and replies at their natural size instead of upscaling them to full-width boxes, and support inline emoji mixing with surrounding text.
2. Improvement: Optimize UX, caching, rich-text rendering, and async concurrency across v3 screens.

## v3.0.0 (Build 300)
1. Architecture: Complete Android 14+ (`minSdk = 34`, `targetSdk = 36`) modernization rewrite in 100% Kotlin, Coroutines/Flow, Hilt (KSP), Jetpack Compose, Material 3, Coil 3, and 15-module Gradle Kotlin DSL + Version Catalog architecture.
2. Package Coexistence: Uses independent `applicationId` (`me.ghui.v2er.v3`) so v3 can be installed side-by-side with v2.x without legacy data migration overhead.
3. Visual & UX: Material 3 with Android 14 Dynamic Color (plus Classic Monochrome toggle), 4-level font scaling, follow-system/scheduled dark mode, Single-Activity Type-Safe Navigation Compose, native Edge-to-Edge, and Predictive Back.
4. Network & Parsing: Replaced legacy `Fruit`/RxJava2/Glide/EventBus/JitPack libraries with pure Kotlin + Jsoup typed parsers, OkHttp 5 (HTTP/SOCKS5 proxy with IPv6, DoH, custom HTTPS mirror with automatic cookie syncing, sensitive log redaction), and optional V2EX API v2 Bearer Token fallback.
5. Full v2.3.26 Parity: Home 4 tabs & drawer, 12 V2EX feed filters, VXNA/NodesNav, Topic detail with sandboxed `TopicHtmlWebView` & stale-cache mutation guard, `@member` conversation sheet, inline reply with `@` autocomplete & drafts, Create/Append topic, Imgur upload via Android Photo Picker & upload history, 2FA/Google OAuth/daily check-in, SoV2EX search, notifications, MediaStore image saving, Deep Links, and dynamic launcher shortcuts.

## v2.3.26 (Build 256)
1. Fix: Prevent topic detail pages from staying stuck on a loading spinner with blank content on slow networks by completing render on first paint (`onPageCommitVisible`), main-frame errors, and a 3-second render timeout fallback.
2. Fix: Rebind `TopicContentItemDelegate` when `RecyclerView` recycles or creates a new `ViewHolder` and clear full-screen placeholder height when content is unchanged or empty.
3. Improvement: Ensure all error actions in `ErrorUiDelegate` and empty topic content states consistently dismiss the loading indicator.

## v2.3.25 (Build 255)
1. Fix: Prevent gesture back navigation from leaving the app on a black screen that required force-stopping it.
2. Improvement: Disable legacy slide-back handling when the system gesture navigation is active and keep the window background aligned with the page theme.

## v2.3.24 (Build 254)
1. Feature: Add topic favorites to the home Favorites tab with a dropdown to switch between Favorited Topics and Favorited Nodes; default to Favorited Topics while keeping the tab title "收藏".
2. Improvement: Load the embedded Favorites page only when visible and preserve its state across configuration changes.

## v2.3.23 (Build 253)
1. Improvement: Add stale-while-revalidate feed cache (memory + disk), tab freshness throttling, anchor preservation on background refresh, and graceful weak-network fallback.
2. Improvement: Speed up topic opening with click-time in-flight prefetching, LRU topic cache, idle async WebView warmup, skeleton placeholders, and flash-free HTML re-rendering.
3. Feature: Add optional in-app HTTP/SOCKS proxy, custom HTTPS mirror endpoint, and DNS-over-HTTPS (DoH) settings with isolated cookie syncing and connection health eviction.
4. Improvement: Add bounded idempotent GET retries, classified network error messages, and per-account/per-config cache epoch isolation.
5. Security: Migrate WebView local assets/cache to WebViewAssetLoader, disable cleartext traffic globally, enforce image SSRF/redirect guards, and redact debug sign-in logs.

## v2.3.22 (Build 252)
1. Fix: Follow the system light/dark mode again when automatic theme switching is enabled.
2. Fix: Keep toolbars, search fields, and node headers usable when empty or error states are shown.
3. Fix: Restore topic, special-care, and node lists with scroll positions after configuration changes without refetching.
4. Improvement: Move home cache reads off the main thread, isolate tab requests, clear cache on account changes, and restore pagination retries.
5. Fix: Harden rich-text/GIF teardown, HTML image failure handling, and list diff animations.
6. Fix: Refresh predictive-back state for drawers, filters, reply editors, drafts, and WebView history.
7. Improvement: Improve dark-mode Custom Tabs, http deep links, inset handling, and saved-image MIME types.

## v2.3.21 (Build 251)
1. Improvement: Decouple base screen responsibilities and unify error, loading, empty-state, back-stack, and edge-to-edge inset handling.
2. Improvement: Modernize state restoration with ViewModel/SavedStateHandle and dependency-injected HTTP clients and image loading.
3. Improvement: Add pagination retry footers, local draft recovery, search history, and native image saving on modern Android.
4. Fix: Resolve the messages page null crash, profile badge overlap, stale loading overlays, and configuration-change duplication.
5. Improvement: Remove legacy ButterKnife/Jetifier/dead code and migrate settings to AndroidX Preference.

## v2.3.20 (Build 250)
1. Fix: Migrate sign-in, two-step verification, Google sign-in, and captcha requests to edge.v2ex.com.
2. Fix: Parse the current login form captcha fields and show V2EX error messages instead of a generic failure.
3. Fix: Mirror the edge login session to www so authenticated requests continue to work after sign-in.

## v2.3.19 (Build 249)
1. Security: Rotate the fork signing key and pin the signing credentials in the build configuration.
2. Distribution: Existing fork or upstream installs must be uninstalled once because the signing certificate changed.

## v2.3.18 (Build 248)
1. Security: Harden WebView content, deep links, exported components, debug logging, and image network access.
2. Feature: Replace static shortcut definitions with dynamic shortcuts targeting the shared route entry.
3. Improvement: Remove dead code, unused resources, obsolete dependencies, and stale repository files.
4. Improvement: Remove the legacy Fastlane/Play Store deployment chain, stale Copilot instructions, unused launcher PNGs, and remaining dead code.
5. Documentation: Refresh README, privacy policy, release notes guidance, and remediation status.
6. Improvement: Clear all Android lint findings and update AndroidX/Material/Dagger dependencies.
7. Improvement: Migrate back navigation to OnBackPressedDispatcher, extract 63 hardcoded strings, and validate core flows on an Android 16 device.
8. Feature: Replace the Nodes home tab with a VXNA aggregated feed, add VXNA/Nodes sub-tab switching, pull-to-refresh and pagination, and remove the login-only Nodes filter.
9. Fix: Parse the current V2EX node page markup so node links open without a false login prompt.

## v2.3.16 (Build 246)
1. Feature: Native VShare page for improved sharing experience
2. Fix: VShare update check cache issue
3. Improvement: General stability and dependency updates

## v2.3.15 (Build 245)
1. Improvement: General stability and maintenance updates

## v2.3.14 (Build 244)
1. Feature: Add reply sorting by popularity
2. Feature: Add built-in browser option for external links
3. Feature: Add Imgur image upload integration
4. Feature: Show app version in Settings
5. Feature: Include past 3 versions in Google Play release notes
6. Fix: Reduce splash screen logo size to prevent clipping
7. Fix: Status bar color inconsistency in Settings page
8. Fix: Simplify version display to show only version name
9. Improvement: Update feedback channel to v2er.app/help
10. Improvement: Move feedback item to first position in settings

## v2.3.13 (Build 243)
1. Feature: Add Android Adaptive Icons support
2. Feature: Add analytics tracking to VShare WebView
3. Improvement: Update Telegram group URL to new invite link

## v2.3.12 (Build 242)
1. Feature: Update splash screen logo to match launcher icon
2. Feature: Implement fullscreen WebView for vshare with theme auto-adaptation
3. Feature: Add vshare version checking and notification badge
4. Feature: Improve Vshare WebView with intent URL support and status bar padding
5. Fix: Posting navigation - handle successful responses in error handler
6. Improvement: Use BaseActivity's loading indicator for Vshare WebView

## v2.3.11 (Build 241)
1. Feature: Update app icon to match iOS design
2. Fix: Auto-collapse title bar not working
3. Fix: Main interface scrolling and layout issues

## v2.3.10 (Build 240)
1. Feature: Improve AppBar scrolling behavior with dynamic toolbar visibility
2. Fix: AppBar title bar overlapping status bar issue
3. Fix: Improve font size and layout for better accessibility

---

## How to Update Changelog

When updating the version in `app/build.gradle.kts`:

1. Add a new version section at the top of this file
2. List all changes since the last version:
   - Use "Feature:" for new features
   - Use "Fix:" for bug fixes
   - Use "Improvement:" for enhancements
   - Use "Breaking:" for breaking changes

Example format:
```
## v2.4.0 (Build 245)
1. Feature: Description of new feature
2. Fix: Description of bug fix
3. Improvement: Description of enhancement
```

The changelog will be automatically used in GitHub Release notes.
