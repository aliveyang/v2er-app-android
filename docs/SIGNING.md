# Signing Configuration

This document describes how release signing works for the V2er Android fork.

## Current Scheme

- **v4 branch (`me.ghui.v2er.v4`)**:
  - Keystore file: `app/keystore-v4.jks` (**gitignored / external**, NOT committed to the repository).
  - Signing credentials are supplied at build time via environment variables, `local.properties`, or GitHub Actions Secrets.
  - Installs side-by-side with v2.x/v3.x builds without uninstalling them.
- **Legacy v2/v3 branches (`me.ghui.v2er` / `me.ghui.v2er.v3`)**:
  - Keystore file: `app/keystore.jks` (retained on legacy branches for backward compatibility).

### Configuration Precedence (`app/build.gradle.kts`)

For `v4` release builds, `app/build.gradle.kts` reads signing credentials in this order:

1. Environment variables:
   - `KEYSTORE_PATH`
   - `KEYSTORE_STORE_PASSWORD`
   - `KEYSTORE_KEY_ALIAS`
   - `KEYSTORE_KEY_PASSWORD`
2. `local.properties` (gitignored):
   - `keystore.path`
   - `keystore.storePassword`
   - `keystore.keyAlias`
   - `keystore.keyPassword`

If any value is missing or the keystore file does not exist, `signingConfigs.release` is left unconfigured so local/CI debug builds continue to work cleanly without exposing credentials.

### Never Commit Credentials

- Do **not** commit `app/keystore-v4.jks`, plaintext passwords, or `local.properties`.
- Do **not** rotate `keystore-v4.jks` unless you explicitly intend to break overwrite-install upgrades for existing devices.

## CI/CD (GitHub Actions)

`.github/workflows/release.yml` requires the following repository secrets to publish signed `v4.x` release APKs:

- `KEYSTORE_V4_BASE64` — base64-encoded contents of `keystore-v4.jks`
- `KEYSTORE_STORE_PASSWORD` — keystore password
- `KEYSTORE_KEY_ALIAS` — key alias
- `KEYSTORE_KEY_PASSWORD` — key password

During the release job, the workflow decodes the keystore to `$RUNNER_TEMP/keystore-v4.jks`, passes the four signing environment variables to `./gradlew assembleRelease --stacktrace`, fails loudly if any secret is missing, and deletes the temporary keystore in an `if: always()` cleanup step.

## Local Development

For local development, use the debug build variant (default Android debug keystore):

```bash
./gradlew assembleDebug
```

To build a signed release APK locally, provide the 4 environment variables or add the `keystore.*` entries to `local.properties`, then run:

```bash
./gradlew assembleRelease
```
