# Signing Configuration

This document describes how signing works for the V2er Android fork.

## Current Scheme: Committed Fork Signing Key

This fork uses a **committed public signing key** so that GitHub Releases can
publish installable APKs without repository secrets, and so that fork builds
can upgrade over earlier fork builds:

- Keystore file: `app/keystore.jks` (committed to the repository)
- Key alias: `v2er-fork`
- Store/key password fallback: `v2er-fork-signing` (see `app/build.gradle`)
- Release APK certificate SHA-256:
  `5e61dc7f6ff91f79f9cb5a7023800b8ab01c4cdb69b3f34988c73b3e1540af60`

`KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` environment variables may
override the fallback values, but do not change them for normal fork releases.

### Security Implications (read this)

- The keystore and its password are **public by design**. Anyone can build an
  APK signed with the same certificate.
- This means the signature does **not** provide tamper-evidence or publisher
  verification for fork builds. Only trust APKs taken from the official
  GitHub Releases page of this repository.
- Keeping the key stable is required so new fork builds can install over
  previous ones; rotating it would break upgrades for existing users.
- If a device has the upstream/Play Store app installed, uninstall it before
  installing this fork (same package name, different signing certificate).
- The `.gitignore` excludes `*.jks`/`*.keystore` except `app/keystore.jks`
  (`!app/keystore.jks`), which is intentional.

## CI/CD (GitHub Actions)

- `release.yml` builds signed APKs with the committed fork key (secrets, if
  present, override the fallback credentials).
- `fastlane-deploy.yml` (Google Play) additionally supports a
  `KEYSTORE_BASE64` secret: it decodes the keystore to a temporary location
  for the build and removes it afterwards. This is optional; without the
  secret the committed key is used.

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

Set `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` only if you need to
sign with a different key.
