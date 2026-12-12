# V2er

A V2EX client for Android.

This repository is a security-hardened fork of the original V2er project. Fork
APKs use the committed public signing key described in [SIGNING.md](docs/SIGNING.md).
The Google Play listing points to the upstream build, which has a different
signing certificate; install fork builds from GitHub Releases and uninstall an
upstream installation before switching.

## Build

Requirements: JDK 17, Android SDK 36, and build tools 36.0.0.

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lint
./gradlew assembleRelease
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Signing

Release builds use `app/keystore.jks` with the fork signing credentials configured
in `app/build.gradle`. See [SIGNING.md](docs/SIGNING.md) before publishing.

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
