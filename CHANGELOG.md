# Changelog

All notable changes to this project will be documented in this file.

The format is a modified version of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

- `Added` - for new features.
- `Changed` - for changes in existing functionality.
- `Improved` - for enhancement or optimization in existing functionality.
- `Removed` - for now removed features.
- `Fixed` - for any bug fixes.
- `Other` - for technical stuff.

## [Unreleased]

### Added

- Enable right-to-left (RTL) layout support ([xMohnad](https://github.com/xMohnad)) ([#7](https://github.com/xMohnad/remuxa/pull/7))

### Changed

- Cap in-memory attachment size at 128 MiB ([xMohnad](https://github.com/xMohnad))
- Switch FFmpeg license configuration to LGPL-3.0+ ([xMohnad](https://github.com/xMohnad))

### Fixed

- Fix memory corruption after importing tracks or adding attachments ([xMohnad](https://github.com/xMohnad))
- Support files larger than 2 GiB on 32-bit builds ([xMohnad](https://github.com/xMohnad))
- Fix race conditions when opening files concurrently or resetting the modified state after saving ([xMohnad](https://github.com/xMohnad))
- Fix settings sidebar overlapping options on narrow screens in tablet mode ([xMohnad](https://github.com/xMohnad))

## [v0.0.1] - 2026-12-21

### Added

- Initial release of Remuxa for Android 8.0+ ([xMohnad](https://github.com/xMohnad))

[Unreleased]: https://github.com/xMohnad/remuxa/compare/v0.0.1...HEAD
[v0.0.1]: https://github.com/xMohnad/remuxa/releases/tag/v0.0.1
