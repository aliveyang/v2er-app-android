# V2er

A multi-site minimalist forum client for Android (supporting **V2EX** and **Linux.do / Discourse** on the `v4` branch).

This repository is a security-hardened fork of the original V2er project. Fork
APKs use the committed public signing key described in [SIGNING.md](docs/SIGNING.md).
The `v4` build uses applicationId `me.ghui.v2er.v4` (`minSdk = 34`, `targetSdk = 36`),
so it can be installed side-by-side with v2.x/v3.x builds.

## Build

Requirements: JDK 17, Android SDK 36, and build tools 36.0.0.

```bash
./gradlew assembleDebug
./gradlew :core:forum-api:test :core:model:test testDebugUnitTest
./gradlew lint
./gradlew assembleRelease
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Signing

Release builds on `v4` use `app/keystore-v4.jks` with the fork signing credentials configured
in `app/build.gradle.kts`. See [SIGNING.md](docs/SIGNING.md) before publishing.

## Documentation

- [AGENTS.md](AGENTS.md) - architecture, build commands, and repository rules
- [PRIVACY_POLICY.md](docs/PRIVACY_POLICY.md) - current fork data flows
- [CHANGELOG.md](docs/CHANGELOG.md) - release notes
- [docs/修复计划.md](docs/修复计划.md) - security remediation status

## Contributing

Contributions are welcome. Submit pull requests or open an issue with a clear
reproduction and the affected Android version.

## License

This project is licensed under the GNU General Public License v3. See
[LICENSE](LICENSE) for details.
