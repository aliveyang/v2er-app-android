# Signing Configuration

This document describes how signing works for the V2er Android fork.

## Current Scheme: Committed Fork Signing Key

This fork uses a committed signing key so GitHub Releases can publish
installable APKs without repository secrets:

- **v4 branch (`me.ghui.v2er.v4`)**:
  - Keystore file: `app/keystore-v4.jks` (committed to the repository)
  - Alias and passwords: pinned in `app/build.gradle.kts` (`v2er-v4-release`)
  - Installs side-by-side with v2.x/v3.x builds without uninstalling them.
- **v2/v3 branches (`me.ghui.v2er` / `me.ghui.v2er.v3`)**:
  - Keystore file: `app/keystore.jks` (committed to the repository)
  - Release APK certificate SHA-256:
    `7e3825b9c4d9e314953216a99cf43f66ba65924e3ff414b659b86ac18dafdfe9`

The key and passwords are intentionally committed. Do not rely on environment
variables or repository secrets for release signing.

### Security Implications (read this)

- The keystore and its password are **public by design**. Anyone can build an
  APK signed with the same certificate.
- The signature does **not** provide tamper-evidence or publisher verification
  for fork builds. Only trust APKs taken from the official GitHub Releases page
  of this repository.
- The signing key was rotated for v2.3.19. Existing users of older fork builds
  must uninstall once before installing a new build; upgrades preserve the new
  key from then on.
- If a device has the upstream/Play Store app installed, uninstall it before
  installing this fork (same package name, different signing certificate).
- The `.gitignore` excludes `*.jks`/`*.keystore` except `app/keystore.jks`
  (`!app/keystore.jks`), which is intentional.

## CI/CD (GitHub Actions)

- `release.yml` builds signed APKs with the committed fork key and does not use
  signing secrets.

## Local Development

For local development, use the debug build variant which uses Android's
default debug keystore:

```bash
./gradlew assembleDebug
```

Release builds work out of the box with the committed key:

```bash
./gradlew assembleRelease
```