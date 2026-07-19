# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.4.2](https://github.com/Airsaid/kmp-toolkit/compare/v0.4.1...v0.4.2) (2026-07-19)


### Bug Fixes

* avoid eager Android clipboard reads ([a36da53](https://github.com/Airsaid/kmp-toolkit/commit/a36da5351cfaa9499cbf8f5d7d260ca98c547be9))

## [0.4.1](https://github.com/Airsaid/kmp-toolkit/compare/v0.4.0...v0.4.1) (2026-07-06)


### Bug Fixes

* preserve shared file display names ([#14](https://github.com/Airsaid/kmp-toolkit/issues/14)) ([d01dff0](https://github.com/Airsaid/kmp-toolkit/commit/d01dff0dd0c3278eb6cf97a43b58926c257efdac))

## [0.4.0](https://github.com/Airsaid/kmp-toolkit/compare/v0.3.0...v0.4.0) (2026-06-10)


### ⚠ BREAKING CHANGES

* ContentSource.FilePath, ContentSource.Uri, ContentSource.PlatformFile, and fileNameHint metadata were removed. Use ContentSource.File(PlatformFile(...)) and fileName instead.

### Features

* add content IO APIs ([964f937](https://github.com/Airsaid/kmp-toolkit/commit/964f937b9575d6279f359515681e6256b8fb5acf))
* add navigator and gallery file APIs ([#12](https://github.com/Airsaid/kmp-toolkit/issues/12)) ([9d1bede](https://github.com/Airsaid/kmp-toolkit/commit/9d1bedef7943382f90314e60d1ff6e419c16e733))


### Bug Fixes

* align content source platform integrations ([090b78b](https://github.com/Airsaid/kmp-toolkit/commit/090b78b06178543ed42f2e8e6e13b34a3fac15af))
* downgrade kotlin to 2.0.21 ([e1d6de9](https://github.com/Airsaid/kmp-toolkit/commit/e1d6de9339f6eb821de0b2578fc6934b8171ff58))

## [0.3.0](https://github.com/Airsaid/kmp-toolkit/compare/v0.2.0...v0.3.0) (2026-05-28)


### ⚠ BREAKING CHANGES

* ClipboardToolkit write methods now return ClipboardResult.

### Features

* add content source clipboard and share APIs ([8fdb5d8](https://github.com/Airsaid/kmp-toolkit/commit/8fdb5d8a0a3d14e7c6c79e86cff2ea848918bc09))


### Bug Fixes

* add release automation ([495a3df](https://github.com/Airsaid/kmp-toolkit/commit/495a3dfae2c683e5b69ae5f850213bd104b3d963))

## [Unreleased]

## [0.2.0]
- Add cross-platform app directory helpers for cache and documents paths.
- Add app configuration reading from Android manifest meta-data and iOS Info.plist values.
- Add CPU architecture and core count information to device metadata.
- Fix Android manifest provider merging conflicts when host apps declare their own `FileProvider`.

## [0.1.0]
- Initial extracted release of the toolkit library.
- Support Android and iOS app, device, clipboard, network, keyboard, haptics, sensors, sharing, navigation, and file APIs.
- Include a Compose Multiplatform demo app.
- Remove toolkit build metadata from `AppInfo` and make optional app metadata nullable.
- Remove deprecated manual network monitor start and stop APIs.
- Simplify keyboard monitoring to lifecycle-aware observation and snapshot access.
