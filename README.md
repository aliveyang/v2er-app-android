# V2er

A multi-site minimalist forum client for Android (supporting **V2EX** and **Linux.do / Discourse** on the `v4` branch).

This repository is a security-hardened fork of the original V2er project. The `v4` build uses applicationId `me.ghui.v2er.v4` (`minSdk = 34`, `targetSdk = 36`), so it can be installed side-by-side with v2.x/v3.x builds. Release signing for `v4` uses an external, gitignored keystore (`app/keystore-v4.jks`) configured via environment variables, `local.properties`, or GitHub Secrets as described in [SIGNING.md](docs/SIGNING.md).

## Build

Requirements: JDK 17, Android SDK 36, and build tools 36.0.0.

```bash
./gradlew assembleDebug
./gradlew testAllUnit
./gradlew lint
./gradlew :app:minifyReleaseWithR8
./gradlew assembleRelease -PrequireReleaseSigning=true
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Signing

Release builds on `v4` use an external, gitignored `app/keystore-v4.jks` supplied via environment variables (`KEYSTORE_PATH`, `KEYSTORE_STORE_PASSWORD`, `KEYSTORE_KEY_ALIAS`, `KEYSTORE_KEY_PASSWORD`), `local.properties`, or GitHub Secrets (`KEYSTORE_V4_BASE64`, `KEYSTORE_STORE_PASSWORD`, `KEYSTORE_KEY_ALIAS`, `KEYSTORE_KEY_PASSWORD`). See [SIGNING.md](docs/SIGNING.md) before publishing.

## Documentation

- [AGENTS.md](AGENTS.md) — `v4` architecture, module boundaries, build commands, and repository rules
- [v4-architecture.md](docs/v4-architecture.md) — multi-site framework architecture and contracts
- [SIGNING.md](docs/SIGNING.md) — external release signing guide
- [PRIVACY_POLICY.md](docs/PRIVACY_POLICY.md) — current `v4` data flows and local storage policy
- [CHANGELOG.md](docs/CHANGELOG.md) — release notes

## Contributing

Contributions are welcome. Submit pull requests or open an issue with a clear
reproduction and the affected Android version.

## License

This project is licensed under the GNU General Public License v3. See
[LICENSE](LICENSE) for details.
