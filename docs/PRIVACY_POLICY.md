# Privacy Policy

Effective date: 2027-01-02

V2er (`me.ghui.v2er.v4`) is an open-source multi-site Android forum client
supporting **V2EX** (`v2ex.com`) and **Linux.do** (`linux.do`, powered by
Discourse). This policy describes the data flows of this repository's `v4`
build. It does not replace the privacy policies of the forums, search backends,
DNS/proxy providers, or external websites you choose to access.

## Data processed by the app

- **Account sessions & cookies**: Session cookies and optional site API tokens
  (such as a V2EX API v2 token) are stored locally on your device using
  Android Keystore AES-256-GCM encryption (`allowBackup = false`). Each forum
  site is isolated in its own cookie/session partition; cookies are sent only
  over HTTPS to the corresponding site (or your explicitly configured HTTPS
  mirror) and are never sent to the app developer.
- **Network requests**: Requests go directly to the forum sites you browse
  (V2EX, Linux.do), to SoV2EX (`sov2ex.com`, without cookies) when using V2EX
  search, and to image or external-link hosts referenced in forum posts. If you
  configure an optional HTTP/SOCKS5 proxy, DNS-over-HTTPS (DoH) endpoint, or
  HTTPS mirror, traffic is routed through those user-configured endpoints.
- **WebView login & security challenges**: When you sign in or complete a
  Cloudflare security challenge, Android System WebView loads the site's HTTPS
  authentication/challenge page and synchronizes session cookies back to the
  app's encrypted per-site store.
- **Local caches & preferences**: Theme/network settings, read history, image
  cache, and short-lived feed/topic disk snapshots are stored locally in app
  private storage. Clearing cache, clearing app storage, logging out, or
  uninstalling removes the corresponding local data.

## Analytics and crash reporting

This fork does not bundle Sentry, Flurry, Bugly, or any other analytics or
crash reporting SDK, and it does not operate a developer-owned data backend.

## Permissions

The app requests Internet access and network-state access. Saving images writes
only user-initiated downloads to the device gallery via Android Scoped Storage
(`MediaStore`).

## Third-party services

V2EX, Linux.do, SoV2EX, image CDNs, user-configured proxies/DoH/mirrors, and
external websites opened from the app are independent third parties governed by
their own privacy policies.

## Your choices

You can log out per site, clear per-site or global cached data, disable sites,
avoid opening external links, or uninstall the app at any time.

## Changes

Material changes to this policy will be documented in this repository. For
privacy questions, contact ghuiii.zhang@gmail.com.
